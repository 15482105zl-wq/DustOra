package com.kingzcheung.xime.speech

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 过滤旁人声音（CAM++ 声纹门）核心重写（2.0.24 真机问题后）：
 * boss 真机现象是开关开了还不如以前——有声音就停在那儿、本人话记录不全。
 * 旧版三个毛病：提取声纹在音频线程上同步跑（卡住整条链路）、人声帧是写死的
 * RMS≥0.006（电影声也算人声，认人容易锁到电影/旁人）、认错人后本人被一段段
 * 静音没有自恢复。
 *
 * 最高原则：失败/不确定一律放行，不丢字优先于过滤。
 * - 提取在专用单线程上异步跑，音频线程只做分帧电平分析；判定没回来时音频先
 *   缓冲（不丢），超过 [SPEAKER_FILTER_EMBED_TIMEOUT_MS] 还没回来就原样放行
 *   并本次直通，绝不阻塞音频链路。
 * - 人声帧用底噪相对门限：底噪电平自适应跟踪，人声 = 高出底噪
 *   [VOICED_ABOVE_NOISE_DB] dB（门限钳在 -48..-32 dBFS）。
 * - 认人可信度：最响 0.75 秒窗口电平要比整段中位电平高 ≥8 dB 才认；不满足
 *   攒到 2 秒人声再判，仍不满足本次直通（多半只有电影/环境声，没有离手机
 *   最近的那个人）。
 * - 判定滑动窗：每新增 0.5 秒人声判一次，提取用最近 1.5 秒人声，只作用于
 *   新增的 0.5 秒；阈值 0.45，电平辅助：相似度 <0.30 拦，0.30–0.45 且电平
 *   比本人低 >6 dB 拦，其余放行；声纹/本人电平只用相似度 ≥0.55 的段更新。
 * - 自恢复：连续两段被拒，说明可能认错了人——这两段原样放行（第一段被拒时
 *   先扣住等下一段判定，不先送静音），本次直通并提示面板。
 * - 失败不静默：模型缺失/加载失败/提取失败/超时/认人不可信/连续拒绝都走
 *   [onFailed]（服务侧写日志 + SharedPreferences `speaker_filter_last_failed`）
 *   并经 [onNotice] 复用已有面板提示回调；认人成功走 [onRecognized] 清失败标记。
 * - 日志只记数字：每段一行相似度/电平/窗口，会话结束一行汇总
 *   `speaker_filter_summary recognized=1 passed=N blocked=N blocked_self_suspect=N fail_reason=none`，
 *   不记音频、不记文字。声纹只活在这一次按住的内存里，不写盘不备份不上传。
 */

/** 认人要累计的人声时长：0.75 秒（只数人声帧）。 */
internal const val SPEAKER_FILTER_ENROLL_VOICED_SAMPLES = 12_000

/** 认人可信度不满足时最多攒到这么多人声（2 秒），仍不满足本次直通。 */
internal const val SPEAKER_FILTER_ENROLL_MAX_VOICED_SAMPLES = 32_000

/** 认人可信度：最响窗口电平比中位电平至少高这么多 dB。 */
internal const val SPEAKER_FILTER_ENROLL_CREDIBLE_DB = 8f

/** 之后每新增这么多人声判一次：0.5 秒，判定只作用于新增的这一段。 */
internal const val SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES = 8_000

/** 提取声纹用的滑动窗：最近 1.5 秒人声。 */
internal const val SPEAKER_FILTER_WINDOW_VOICED_SAMPLES = 24_000

/** 一段最长攒这么多采样就先收尾（多半是停顿）：人声太少不提取、原样放行。 */
internal const val SPEAKER_FILTER_SEGMENT_MAX_SAMPLES = 24_000

/** 收尾/一段里人声至少这么多才判，太短判不准、原样放行（宁放过别人，不拦本人）。 */
internal const val SPEAKER_FILTER_FLUSH_MIN_VOICED_SAMPLES = 4_000

/**
 * 相似度主阈值（余弦）0.45：字幕声纹实测同一个人 0.43–0.86、不同人可到 0.49
 * （见 SpeakerTracker），单靠相似度分不开，所以 0.30–0.45 灰区用电平辅助：
 * 电平接近本人（离手机近）放行，明显更远（低 >6 dB）才拦；<0.30 直接拦。
 */
internal const val SPEAKER_FILTER_THRESHOLD = 0.45f
internal const val SPEAKER_FILTER_HARD_REJECT = 0.30f
internal const val SPEAKER_FILTER_LEVEL_MARGIN_DB = 6f

/** 声纹滑动更新只用相似度至少这么高的段，免得旁人/电影把声纹带偏。 */
internal const val SPEAKER_FILTER_UPDATE_MIN_SIMILARITY = 0.55f

/** 连续这么多段被拒就判定可能认错人：放行这两段、本次直通并提示。 */
internal const val SPEAKER_FILTER_REJECTS_BEFORE_BYPASS = 2

/** 提取超时：判定超过这么久没回来，音频原样放行、本次直通，绝不堵音频链路。 */
internal const val SPEAKER_FILTER_EMBED_TIMEOUT_MS = 700L

/** 松手收尾时等判定回来的宽限；过了就原样放行，不拖住出字。 */
internal const val SPEAKER_FILTER_FLUSH_GRACE_MS = 150L

/** 失败标记偏好键（设置页读它提示上次没生效）；成功认人清 false。 */
internal const val SPEAKER_FILTER_LAST_FAILED_KEY = "speaker_filter_last_failed"

/** 录音源 A/B 实验偏好键（默认关，设置页 UI 另一路接）：开 = VOICE_COMMUNICATION + 降噪 + 回声消除。 */
internal const val SPEAKER_FILTER_VOICE_COMM_EXPERIMENT_KEY = "stt_speaker_filter_voice_comm_experiment"

/** 人声帧：20 ms 一帧。底噪相对门限，见类注释。 */
private const val FRAME_SAMPLES = 320
private const val VOICED_ABOVE_NOISE_DB = 10f
private const val VOICED_THRESHOLD_MIN_DB = -48f
private const val VOICED_THRESHOLD_MAX_DB = -32f
private const val NOISE_FLOOR_INIT_DB = -55f
private const val LEVEL_FLOOR_DB = -90f

/** 认人阶段最多扣这么多帧（4 秒）等可信度；再久先把旧的原样放行，别拖住出字。 */
private const val ENROLL_MAX_FRAMES = 200
private const val ENROLL_KEEP_FRAMES = 100

/** 本人声纹滑动平均时已确认人声的权重上限（采样数）：攒够约 10 秒后新段仍有话语权。 */
private const val CENTROID_WEIGHT_CAP_SAMPLES = 160_000

internal fun speakerCosine(a: FloatArray, b: FloatArray): Float {
    if (a.isEmpty() || a.size != b.size) return 0f
    var dot = 0.0
    var na = 0.0
    var nb = 0.0
    for (i in a.indices) {
        dot += a[i].toDouble() * b[i]
        na += a[i].toDouble() * a[i]
        nb += b[i].toDouble() * b[i]
    }
    if (na <= 0.0 || nb <= 0.0) return 0f
    return (dot / (sqrt(na) * sqrt(nb))).toFloat()
}

private fun normalized(v: FloatArray): FloatArray? {
    var norm = 0.0
    for (x in v) {
        if (!x.isFinite()) return null
        norm += x.toDouble() * x
    }
    if (norm <= 0.0) return null
    val scale = (1.0 / sqrt(norm)).toFloat()
    return FloatArray(v.size) { v[it] * scale }
}

/** 一帧的电平（dBFS）与是否人声。 */
private class Frame(val samples: FloatArray, val levelDb: Float, val voiced: Boolean) {
    val energy: Double get() = samples.sumOf { it.toDouble() * it }
}

/** 一次异步提取：音频线程只查 [isDone]，绝不等它。 */
internal interface SpeakerEmbedJob {
    val isDone: Boolean
    /** 提取结果；没做完/做不了为 null，[failed] 区分抛错与模型返回空。 */
    val result: FloatArray?
    val failed: Boolean
}

private class FutureEmbedJob(private val future: Future<FloatArray?>) : SpeakerEmbedJob {
    @Volatile override var failed = false
        private set
    override val isDone: Boolean get() = future.isDone
    override val result: FloatArray?
        get() = if (!future.isDone) null else try {
            future.get()
        } catch (_: Exception) {
            failed = true
            null
        }
}

/**
 * 一次按住的声纹门。[embed] 在 :asr 进程用 CAM++ 提取声纹（16 kHz 单声道），
 * 做不了返回 null；它只在专用提取线程上跑（[submitEmbed] 可注入假的做单测）。
 * 其余方法只在录音线程调用（[disable] 经会话队列转到同一线程）。
 */
internal class SpeakerFilterGate(
    private val embed: (FloatArray) -> FloatArray?,
    /** 复用已有面板提示回调：过滤没生效/认错人自恢复时提示用户。 */
    private val onNotice: () -> Unit = {},
    /** 失败原因（model_missing 等由服务侧给，门内给 embed_failed 等）：写日志 + 失败标记。 */
    private val onFailed: (String) -> Unit = {},
    /** 认人成功：清失败标记。 */
    private val onRecognized: () -> Unit = {},
    /** 每段判定与会话汇总各一行，只记数字。 */
    private val logLine: (String) -> Unit = {},
    private val submitEmbed: (FloatArray) -> SpeakerEmbedJob = { samples -> defaultSubmit(embed, samples) },
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private enum class State { ENROLLING, ENROLL_WAIT, ACTIVE, BYPASSED, DISABLED }
    private enum class BlockState { AWAITING, PASS, SILENCE, HELD_REJECT }

    private class Block(
        val samples: FloatArray,
        val voicedSamples: Int,
        val levelDb: Float,
        val windowSamples: Int,
        var state: BlockState,
        var job: SpeakerEmbedJob? = null,
        var deadlineMs: Long = 0,
        var suspectCounted: Boolean = false,
    )

    private var state = State.ENROLLING
    // 分帧：不满一帧的尾巴先扣着，凑满再分析；直通/收尾时原样给出。
    private var frameTail = FloatArray(0)
    private var noiseFloorDb = NOISE_FLOOR_INIT_DB
    // 认人阶段攒的帧与人声量；判定中的认人任务与它扣住的音频。
    private val enrollFrames = ArrayList<Frame>()
    private var enrollVoiced = 0
    private var nextCredibilityCheckAt = SPEAKER_FILTER_ENROLL_VOICED_SAMPLES
    private var enrollJob: SpeakerEmbedJob? = null
    private var enrollDeadlineMs = 0L
    private var enrollWindowLevelDb = LEVEL_FLOOR_DB
    private var enrollWindowVoiced: List<Frame> = emptyList()
    // 判定阶段：当前在攒的段、已收尾等判定/等放行的段（严格按序给出）。
    private val segmentFrames = ArrayList<Frame>()
    private var segmentVoiced = 0
    private val pending = ArrayDeque<Block>()
    /** 最近人声帧（滑动窗提取用），总量钳在 1.5 秒。 */
    private val voicedHistory = ArrayDeque<Frame>()
    private var voicedHistorySamples = 0
    /** 本人声纹（归一化）与本人电平，只在本对象内存里，会话结束随对象丢弃。 */
    private var centroid: FloatArray? = null
    private var selfLevelDb = LEVEL_FLOOR_DB
    private var confirmedVoiced = 0
    private var consecutiveRejects = 0
    // 汇总计数：passed/blocked 按最终放行/静音的判定段计；suspect 按「被判拦但像本人」计。
    private var recognized = false
    private var passed = 0
    private var blocked = 0
    private var blockedSelfSuspect = 0
    private var failReason = "none"
    private var summaryLogged = false

    val isDisabled: Boolean get() = state == State.DISABLED || state == State.BYPASSED

    /**
     * 喂一截原始音频，返回现在可以往下送的音频（原样或置静音，顺序不乱、不丢采样；
     * 还在认人/等判定时返回空或先行放行的部分，判定超时一律原样放行）。
     */
    fun accept(samples: FloatArray): List<FloatArray> {
        if (state == State.BYPASSED || state == State.DISABLED) return listOf(samples)
        val out = ArrayList<FloatArray>()
        pollJobs(out)
        if (state == State.BYPASSED) { // 刚因超时/失败直通：这截也原样给
            out.add(samples)
            return out
        }
        val frames = framesOf(samples)
        for ((index, frame) in frames.withIndex()) {
            when (state) {
                State.ENROLLING -> enrollFrame(frame, out)
                State.ENROLL_WAIT -> segmentFrames.add(frame) // 认人判定中先攒着，认完接着分段
                State.ACTIVE -> activeFrame(frame)
                else -> out.add(frame.samples)
            }
            if (state == State.BYPASSED) {
                // 中途直通：这截剩下的帧与尾巴按序原样给出，一采样不丢。
                val rest = frames.drop(index + 1).map { it.samples } +
                    if (frameTail.isNotEmpty()) listOf(frameTail) else emptyList()
                frameTail = FloatArray(0)
                if (rest.isNotEmpty()) out.add(concat(rest))
                return out
            }
        }
        pollJobs(out)
        releaseReady(out)
        return out
    }

    /** 松手收尾：剩余音频判完（宽限内）再给；没认成人/判定没回来一律原样放行。 */
    fun flush(): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        if (state != State.BYPASSED && state != State.DISABLED) {
            // 尾巴不满一帧也当一帧收进来，不丢尾音。
            if (frameTail.isNotEmpty()) {
                val frame = analyze(frameTail)
                frameTail = FloatArray(0)
                when (state) {
                    State.ENROLLING -> enrollFrames.add(frame).also { if (frame.voiced) enrollVoiced += frame.samples.size }
                    State.ENROLL_WAIT, State.ACTIVE -> segmentFrames.add(frame).also { if (frame.voiced) segmentVoiced += frame.samples.size }
                    else -> out.add(frame.samples)
                }
            }
            // 最后一段先收尾提交判定，再在宽限内等它回来。
            if (state == State.ACTIVE) closeSegment()
            // 宽限内等判定回来；等不到就原样放行，绝不拖住出字。
            val graceEnd = System.nanoTime() + SPEAKER_FILTER_FLUSH_GRACE_MS * 1_000_000
            while (hasPendingJob() && System.nanoTime() < graceEnd) {
                pollJobs(out)
                if (!hasPendingJob()) break
                Thread.sleep(5)
            }
            pollJobs(out)
            when (state) {
                State.ENROLLING -> {
                    // 还没认成人就松手：太短/不可信都原样放行；太短不算失败不提示。
                    if (failReason == "none") failReason = "too_short"
                    drainEnroll(out)
                }
                State.ENROLL_WAIT -> {
                    // 认人判定没回来：不确定就放行，本次按普通方式输入。
                    fail("embed_timeout")
                    drainEnroll(out)
                    drainSegment(out)
                }
                State.ACTIVE -> {
                    closeSegment()
                    pollJobs(out)
                    // 还等判定的段与扣住的被拒段：不确定一律原样放行。
                    for (block in pending) {
                        if (block.state == BlockState.AWAITING) {
                            if (failReason == "none") failReason = "embed_timeout"
                            block.state = BlockState.PASS
                        } else if (block.state == BlockState.HELD_REJECT) {
                            block.state = BlockState.PASS
                        }
                    }
                    releaseReady(out)
                }
                else -> Unit
            }
            // 直通/失败路径下攒着的也全部原样给出，一采样不丢。
            drainEnroll(out)
            drainSegment(out)
            for (block in pending) if (block.state != BlockState.SILENCE) block.state = BlockState.PASS
            releaseReady(out)
            if (frameTail.isNotEmpty()) { out.add(frameTail); frameTail = FloatArray(0) }
        }
        logSummary()
        return out
    }

    /** 用户点面板提示关闭本次过滤：攒着的原样放行，之后全部直通。 */
    fun disable(): List<FloatArray> {
        if (state == State.DISABLED) return emptyList()
        val out = ArrayList<FloatArray>()
        if (failReason == "none") failReason = "disabled_by_user"
        state = State.DISABLED
        centroid = null
        drainEnroll(out)
        drainSegment(out)
        for (block in pending) block.state = BlockState.PASS
        releaseReady(out)
        if (frameTail.isNotEmpty()) { out.add(frameTail); frameTail = FloatArray(0) }
        return out
    }

    /** 会话被取消：不给音频，只把汇总记下来。 */
    fun abandon() = logSummary()

    // ---- 分帧与电平 ----

    private fun framesOf(samples: FloatArray): List<Frame> {
        val all = if (frameTail.isEmpty()) samples else frameTail + samples
        val frames = ArrayList<Frame>(all.size / FRAME_SAMPLES)
        var start = 0
        while (start + FRAME_SAMPLES <= all.size) {
            frames.add(analyze(all.copyOfRange(start, start + FRAME_SAMPLES)))
            start += FRAME_SAMPLES
        }
        frameTail = all.copyOfRange(start, all.size)
        return frames
    }

    private fun analyze(samples: FloatArray): Frame {
        var energy = 0.0
        for (s in samples) energy += s.toDouble() * s
        val rms = if (samples.isEmpty()) 0.0 else sqrt(energy / samples.size)
        val levelDb = if (rms > 0) (20 * log10(rms)).toFloat().coerceAtLeast(LEVEL_FLOOR_DB) else LEVEL_FLOOR_DB
        val threshold = (noiseFloorDb + VOICED_ABOVE_NOISE_DB)
            .coerceIn(VOICED_THRESHOLD_MIN_DB, VOICED_THRESHOLD_MAX_DB)
        val voiced = levelDb >= threshold
        // 底噪跟踪：安静帧把底噪快拉下去，响帧只让它极慢上爬，电影声不会把门限顶到本人头上。
        noiseFloorDb += if (levelDb < noiseFloorDb) 0.3f * (levelDb - noiseFloorDb)
            else 0.002f * (levelDb - noiseFloorDb)
        return Frame(samples, levelDb, voiced)
    }

    // ---- 认人 ----

    private fun enrollFrame(frame: Frame, out: MutableList<FloatArray>) {
        enrollFrames.add(frame)
        if (frame.voiced) enrollVoiced += frame.samples.size
        if (enrollVoiced >= nextCredibilityCheckAt ||
            enrollVoiced >= SPEAKER_FILTER_ENROLL_MAX_VOICED_SAMPLES
        ) {
            nextCredibilityCheckAt += SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES
            if (tryEnroll()) return
            if (enrollVoiced >= SPEAKER_FILTER_ENROLL_MAX_VOICED_SAMPLES) {
                // 攒满 2 秒人声仍分不出离手机最近的人：本次直通，不静默。
                fail("untrusted_enroll")
                drainEnroll(out)
                return
            }
        }
        if (enrollFrames.size > ENROLL_MAX_FRAMES && enrollVoiced < SPEAKER_FILTER_ENROLL_VOICED_SAMPLES) {
            // 一直没人说话（或只有轻声）：旧的先原样放行，只留最近 2 秒等认人，别拖住出字。
            val drop = enrollFrames.size - ENROLL_KEEP_FRAMES
            val dropped = enrollFrames.subList(0, drop).toList()
            enrollFrames.subList(0, drop).clear()
            enrollVoiced -= dropped.filter { it.voiced }.sumOf { it.samples.size }
            out.add(concat(dropped.map { it.samples }))
        }
    }

    /** 可信度够就提交认人提取；不够返回 false 继续攒。 */
    private fun tryEnroll(): Boolean {
        val windowFrames = SPEAKER_FILTER_ENROLL_VOICED_SAMPLES / FRAME_SAMPLES + 1 // 38 帧 ≈ 0.76 秒
        if (enrollFrames.size < windowFrames) return false
        // 帧能量前缀和找最响窗口；中位电平取全部帧。
        val prefix = DoubleArray(enrollFrames.size + 1)
        enrollFrames.forEachIndexed { i, f -> prefix[i + 1] = prefix[i] + f.energy }
        var bestStart = 0
        var bestEnergy = -1.0
        var start = 0
        while (start + windowFrames <= enrollFrames.size) {
            val energy = prefix[start + windowFrames] - prefix[start]
            if (energy > bestEnergy) { bestEnergy = energy; bestStart = start }
            start += 5
        }
        val windowSamples = windowFrames * FRAME_SAMPLES
        val windowLevelDb = levelDbOf(bestEnergy, windowSamples)
        val levels = enrollFrames.map { it.levelDb }.sorted()
        val medianDb = levels[levels.size / 2]
        if (windowLevelDb - medianDb < SPEAKER_FILTER_ENROLL_CREDIBLE_DB) return false
        val window = enrollFrames.subList(bestStart, bestStart + windowFrames)
        enrollWindowLevelDb = windowLevelDb
        enrollWindowVoiced = window.filter { it.voiced }
        enrollJob = submitEmbed(concat(window.map { it.samples }))
        enrollDeadlineMs = nowMs() + SPEAKER_FILTER_EMBED_TIMEOUT_MS
        state = State.ENROLL_WAIT
        return true
    }

    private fun finishEnroll(print: FloatArray?, out: MutableList<FloatArray>) {
        enrollJob = null
        if (print == null) {
            fail("embed_failed")
            drainEnroll(out)
            drainSegment(out)
            return
        }
        centroid = print
        recognized = true
        selfLevelDb = enrollWindowLevelDb
        confirmedVoiced = SPEAKER_FILTER_ENROLL_VOICED_SAMPLES
        state = State.ACTIVE
        onRecognized()
        // 认人这段就是本人的声音，原样送识别器；滑动窗历史只用最响窗口里的人声帧，
        // 免得窗口外的电影声掺进第一段判定。
        drainEnroll(out)
        enrollWindowVoiced.forEach(::pushHistory)
        enrollWindowVoiced = emptyList()
        // 认人判定期间攒的帧接着分段。
        segmentVoiced = segmentFrames.filter { it.voiced }.sumOf { it.samples.size }
        if (segmentVoiced >= SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES ||
            segmentFrames.sumOf { it.samples.size } >= SPEAKER_FILTER_SEGMENT_MAX_SAMPLES
        ) closeSegment()
    }

    // ---- 分段判定 ----

    private fun activeFrame(frame: Frame) {
        segmentFrames.add(frame)
        if (frame.voiced) segmentVoiced += frame.samples.size
        if (segmentVoiced >= SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES ||
            segmentFrames.sumOf { it.samples.size } >= SPEAKER_FILTER_SEGMENT_MAX_SAMPLES
        ) closeSegment()
    }

    private fun closeSegment() {
        if (segmentFrames.isEmpty()) return
        val frames = segmentFrames.toList()
        segmentFrames.clear()
        val voiced = segmentVoiced
        segmentVoiced = 0
        val samples = concat(frames.map { it.samples })
        val voicedFrames = frames.filter { it.voiced }
        voicedFrames.forEach(::pushHistory)
        if (voiced < SPEAKER_FILTER_FLUSH_MIN_VOICED_SAMPLES) {
            // 多半是停顿/轻声：不提取、原样放行，也不计入判定段数。
            pending.addLast(Block(samples, voiced, levelDbOf(voicedFrames), 0, BlockState.PASS))
            return
        }
        val window = concat(voicedHistory.map { it.samples })
        val block = Block(samples, voiced, levelDbOf(voicedFrames), window.size, BlockState.AWAITING)
        block.job = submitEmbed(window)
        block.deadlineMs = nowMs() + SPEAKER_FILTER_EMBED_TIMEOUT_MS
        pending.addLast(block)
    }

    private fun pushHistory(frame: Frame) {
        voicedHistory.addLast(frame)
        voicedHistorySamples += frame.samples.size
        while (voicedHistorySamples > SPEAKER_FILTER_WINDOW_VOICED_SAMPLES && voicedHistory.size > 1) {
            voicedHistorySamples -= voicedHistory.removeFirst().samples.size
        }
    }

    /** 查异步判定结果：认人/各段按序落判定；超时/失败一律放行并本次直通。 */
    private fun pollJobs(out: MutableList<FloatArray>) {
        if (state == State.ENROLL_WAIT) {
            val job = enrollJob ?: return
            when {
                job.isDone -> finishEnroll(job.result?.let(::normalized), out)
                nowMs() > enrollDeadlineMs -> {
                    enrollJob = null
                    fail("embed_timeout")
                    drainEnroll(out)
                    drainSegment(out)
                }
            }
            return
        }
        if (state != State.ACTIVE) return
        for (block in pending) {
            if (block.state != BlockState.AWAITING) continue
            val job = block.job ?: continue
            when {
                job.isDone -> {
                    val print = job.result?.let(::normalized)
                    if (print == null) {
                        bypassAll(out, "embed_failed")
                        return
                    }
                    judge(block, print, out)
                    if (state == State.BYPASSED) return
                }
                nowMs() > block.deadlineMs -> {
                    bypassAll(out, "embed_timeout")
                    return
                }
            }
        }
    }

    private fun judge(block: Block, print: FloatArray, out: MutableList<FloatArray>) {
        val similarity = speakerCosine(print, centroid ?: return)
        val levelGapDb = selfLevelDb - block.levelDb
        val decision = when {
            similarity >= SPEAKER_FILTER_THRESHOLD -> "pass"
            similarity >= SPEAKER_FILTER_HARD_REJECT && levelGapDb <= SPEAKER_FILTER_LEVEL_MARGIN_DB -> "pass_level"
            else -> "block"
        }
        logLine("speaker_filter_segment sim=%.3f level_db=%.1f self_db=%.1f window_ms=%d decision=%s".format(
            similarity, block.levelDb, selfLevelDb, block.windowSamples * 1000 / 16000, decision))
        if (decision != "block") {
            consecutiveRejects = 0
            block.state = BlockState.PASS
            // 前一段被拒扣着：这一段认出是本人，前一段多半是旁人，静音它。
            pending.firstOrNull { it.state == BlockState.HELD_REJECT }?.state = BlockState.SILENCE
            if (similarity >= SPEAKER_FILTER_UPDATE_MIN_SIMILARITY) updateSelf(print, block)
            return
        }
        // 被判拦但电平接近本人：像本人被拦，计入嫌疑段。
        if (levelGapDb <= SPEAKER_FILTER_LEVEL_MARGIN_DB && !block.suspectCounted) {
            block.suspectCounted = true
            blockedSelfSuspect++
        }
        consecutiveRejects++
        if (consecutiveRejects >= SPEAKER_FILTER_REJECTS_BEFORE_BYPASS) {
            // 连续被拒：多半认错了人。扣住的第一段和这一段都原样放行，本次直通并提示。
            for (held in pending) {
                if (held.state == BlockState.HELD_REJECT && !held.suspectCounted) {
                    held.suspectCounted = true
                    blockedSelfSuspect++
                }
            }
            if (!block.suspectCounted) {
                block.suspectCounted = true
                blockedSelfSuspect++
            }
            block.state = BlockState.PASS
            bypassAll(out, "consecutive_rejects")
        } else {
            // 第一段被拒先扣住等下一段：下一段认出本人它就静音，下一段也拒就一起放行自恢复。
            block.state = BlockState.HELD_REJECT
        }
    }

    /** 本人声纹/电平滑动更新，只用高相似度段（调用方已过滤 ≥0.55）。 */
    private fun updateSelf(print: FloatArray, block: Block) {
        val current = centroid ?: return
        val oldWeight = minOf(confirmedVoiced, CENTROID_WEIGHT_CAP_SAMPLES).toFloat()
        val newWeight = block.voicedSamples.toFloat()
        val merged = FloatArray(current.size) {
            (current[it] * oldWeight + print[it] * newWeight) / (oldWeight + newWeight)
        }
        centroid = normalized(merged) ?: current
        selfLevelDb = (selfLevelDb * oldWeight + block.levelDb * newWeight) / (oldWeight + newWeight)
        confirmedVoiced += block.voicedSamples
    }

    // ---- 直通/失败/放行 ----

    private fun fail(reason: String) {
        if (state == State.BYPASSED || state == State.DISABLED) return
        state = State.BYPASSED
        centroid = null
        if (failReason == "none") failReason = reason
        onFailed(reason)
        onNotice()
    }

    /** 本次直通：攒着的与等判定的全部原样放行（判定段计 passed），之后 accept 直接给。 */
    private fun bypassAll(out: MutableList<FloatArray>, reason: String) {
        fail(reason)
        drainEnroll(out)
        drainSegment(out)
        for (block in pending) if (block.state != BlockState.SILENCE) block.state = BlockState.PASS
        releaseReady(out)
        if (frameTail.isNotEmpty()) { out.add(frameTail); frameTail = FloatArray(0) }
    }

    private fun hasPendingJob(): Boolean =
        (state == State.ENROLL_WAIT && enrollJob?.isDone == false) ||
            pending.any { it.state == BlockState.AWAITING && it.job?.isDone == false }

    private fun releaseReady(out: MutableList<FloatArray>) {
        while (pending.isNotEmpty()) {
            val head = pending.first()
            when (head.state) {
                BlockState.PASS -> {
                    pending.removeFirst()
                    if (head.windowSamples > 0) passed++
                    out.add(head.samples)
                }
                BlockState.SILENCE -> {
                    pending.removeFirst()
                    blocked++
                    out.add(FloatArray(head.samples.size))
                }
                else -> return // 等判定/扣住的被拒段：后面的不许越过它，顺序不乱
            }
        }
    }

    private fun drainEnroll(out: MutableList<FloatArray>) {
        if (enrollFrames.isEmpty()) return
        out.add(concat(enrollFrames.map { it.samples }))
        enrollFrames.clear()
        enrollVoiced = 0
    }

    private fun drainSegment(out: MutableList<FloatArray>) {
        if (segmentFrames.isEmpty()) return
        out.add(concat(segmentFrames.map { it.samples }))
        segmentFrames.clear()
        segmentVoiced = 0
    }

    private fun logSummary() {
        if (summaryLogged) return
        summaryLogged = true
        logLine("speaker_filter_summary recognized=%d passed=%d blocked=%d blocked_self_suspect=%d fail_reason=%s"
            .format(if (recognized) 1 else 0, passed, blocked, blockedSelfSuspect, failReason))
    }

    private fun levelDbOf(frames: List<Frame>): Float =
        levelDbOf(frames.sumOf { it.energy }, frames.sumOf { it.samples.size })

    private fun levelDbOf(energy: Double, samples: Int): Float {
        if (samples <= 0 || energy <= 0) return LEVEL_FLOOR_DB
        return (10 * log10(energy / samples)).toFloat().coerceAtLeast(LEVEL_FLOOR_DB)
    }

    private fun concat(parts: List<FloatArray>): FloatArray {
        val all = FloatArray(parts.sumOf { it.size })
        var offset = 0
        parts.forEach { it.copyInto(all, offset); offset += it.size }
        return all
    }

    companion object {
        /** 全进程共用一条提取线程：提取卡住也只占这一条，判定超时后各会话自行直通。 */
        private val embedExecutor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "CyIME-SpeakerFilter").apply { isDaemon = true }
        }

        private fun defaultSubmit(
            embed: (FloatArray) -> FloatArray?,
            samples: FloatArray,
        ): SpeakerEmbedJob = FutureEmbedJob(embedExecutor.submit(Callable {
            try {
                embed(samples)
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            }
        }))
    }
}
