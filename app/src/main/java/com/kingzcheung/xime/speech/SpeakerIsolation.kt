package com.kingzcheung.xime.speech

import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 只听拿手机的人（VoxLock 目标说话人提取，真分离）：把离手机最近、声音最大的人
 * 从混合音频里分离出来再识别，不是把整段判给某个人后丢弃。不预录声纹，
 * 参考声每次由 offline 无样本模式自动选（输入前 15 秒里最响的 3 秒），
 * 换人拿手机自动换目标。方案与证据见 docs/voxlock-speaker-isolation.md。
 *
 * online 无样本首 3 秒原样透传会泄漏旁边人的话，故只走 offline：
 * 录音全程缓冲、压住预览，停顿/结束定稿前整段隔离再识别（[LocalSpeechSession]）。
 */
internal fun interface SpeakerIsolator {
    /**
     * 隔离 [samples]（16 kHz 单声道），返回只剩目标说话人的音频；
     * 做不了（模型没下载、加载失败）返回 null，调用方回退原音频。
     * 只在定稿线程/收尾线程调用；实现须自己保证串行。
     */
    fun isolate(samples: FloatArray): FloatArray?
}

/** 一次隔离走了哪条路（只记这个和耗时，绝不记文字）。 */
internal enum class IsolationOutcome {
    USED, TOO_SHORT, NO_ISOLATOR, FAILED, TIMEOUT, INVALID_OUTPUT,
}

internal class IsolationResult(val samples: FloatArray, val outcome: IsolationOutcome, val elapsedMs: Long)

/** offline 无样本不足 3 秒原样返回，隔离等于没开，直接跳过不白跑模型。 */
internal const val ISOLATION_MIN_SAMPLES = 3 * 16000

/**
 * 隔离的时间预算：手机 CPU 耗时未知（上游 Xeon 单线程 int8 RTF 约 0.6–1.1），
 * 按音频时长 2 倍给、至少 5 秒、至多 60 秒。超了就丢弃隔离结果回退原音频，
 * 绝不因为隔离慢丢字。原生调用没法中途打断，预算是事后判定。
 */
internal fun isolationBudgetMs(samples: Int): Long =
    (samples / 16L * 2).coerceIn(5_000L, 60_000L)

/**
 * 定稿前隔离，任何失败都回退原音频：没隔离器、太短、抛错、超时、
 * 输出为空/长度差太多/有 NaN/把目标声也抹没了（输出近乎静音而输入不静音）。
 */
internal fun isolateOrOriginal(
    isolator: SpeakerIsolator?,
    samples: FloatArray,
    budgetMs: Long = isolationBudgetMs(samples.size),
    nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
): IsolationResult {
    if (isolator == null) return IsolationResult(samples, IsolationOutcome.NO_ISOLATOR, 0)
    if (samples.size < ISOLATION_MIN_SAMPLES) return IsolationResult(samples, IsolationOutcome.TOO_SHORT, 0)
    val startedAt = nowMs()
    val isolated = try {
        isolator.isolate(samples)
    } catch (_: Exception) {
        return IsolationResult(samples, IsolationOutcome.FAILED, nowMs() - startedAt)
    } catch (_: LinkageError) {
        return IsolationResult(samples, IsolationOutcome.FAILED, nowMs() - startedAt)
    }
    val elapsed = nowMs() - startedAt
    if (isolated == null) return IsolationResult(samples, IsolationOutcome.FAILED, elapsed)
    if (elapsed > budgetMs) return IsolationResult(samples, IsolationOutcome.TIMEOUT, elapsed)
    if (!validIsolated(samples, isolated)) return IsolationResult(samples, IsolationOutcome.INVALID_OUTPUT, elapsed)
    return IsolationResult(isolated, IsolationOutcome.USED, elapsed)
}

private fun validIsolated(input: FloatArray, output: FloatArray): Boolean {
    if (output.isEmpty()) return false
    // 隔离不该改时长；差超过半秒说明输出对不上这段音频（停顿位置、整段切块都会错位）。
    if (abs(output.size - input.size) > 8000) return false
    var inEnergy = 0.0
    var outEnergy = 0.0
    for (v in input) inEnergy += v.toDouble() * v
    for (v in output) {
        if (!v.isFinite()) return false
        outEnergy += v.toDouble() * v
    }
    val inRms = sqrt(inEnergy / input.size)
    val outRms = sqrt(outEnergy / output.size)
    // 输入有人声、输出却近乎静音：多半选错目标或把目标声抹掉了，回退原音频别丢字。
    if (inRms > 0.005 && outRms < inRms * 0.02) return false
    return true
}

/**
 * VoxLock int8（Apache-2.0，模型按需下载到 filesDir/models/voxlock-int8/，
 * 见 BuiltinModelCatalog）。在 :asr 进程内懒加载，空闲随语音模型阶梯释放。
 * voiceSample 留空 = offline 无样本自动选最响 3 秒，不存任何个人声纹。
 */
internal class VoxLockSpeakerIsolator(private val modelDir: File) : SpeakerIsolator {
    private var denoiser: com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser? = null
    private var loadFailed = false

    @Synchronized
    override fun isolate(samples: FloatArray): FloatArray? {
        val engine = denoiser ?: load() ?: return null
        val result = engine.run(samples, 16000)
        if (result.sampleRate != 16000) return null
        return result.samples
    }

    private fun load(): com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser? {
        if (loadFailed) return null
        val enroll = File(modelDir, ENROLL_FILE)
        val chunk = File(modelDir, CHUNK_FILE)
        if (!enroll.isFile || !chunk.isFile) {
            loadFailed = true
            return null
        }
        return try {
            com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser(
                config = com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig(
                    model = com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig(
                        voxlock = com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserVoxLockModelConfig(
                            enrollModel = enroll.absolutePath,
                            chunkModel = chunk.absolutePath,
                            voiceSample = "",
                        ),
                        numThreads = 2,
                    ),
                ),
            ).also { denoiser = it }
        } catch (_: Exception) {
            loadFailed = true
            null
        } catch (_: LinkageError) {
            loadFailed = true
            null
        }
    }

    @Synchronized
    fun release() {
        try { denoiser?.release() } catch (_: Exception) { }
        denoiser = null
        loadFailed = false
    }

    companion object {
        const val ENROLL_FILE = "voxlock_enroll.onnx"
        const val CHUNK_FILE = "voxlock_chunk_int8.onnx"
    }
}
