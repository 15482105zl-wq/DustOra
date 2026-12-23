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
 * - 认人期间音频不扣住：ENROLLING/ENROLL_WAIT 时 accept 立刻把全部输入原样
 *   下送，只留拷贝帧给声纹提取；认人成功后只判后面新到的段，前面已下送的
 *   不回头改。flush/disable 只给还没下送的音频，不重复给已下送的。
 * - 预热：[SpeakerFilterGate.warmUp] 在提取线程上先把模型加载好（与提取同一条
 *   线程、排在提取前面）；加载没完成时判定超时顺延，加载耗时不计入 0.7 秒。
 * - 人声帧用底噪相对门限：底噪电平自适应跟踪，人声 = 高出底噪
 *   [VOICED_ABOVE_NOISE_DB] dB（门限钳在 -48..-32 dBFS）。
 * - 认人可信度：最响 0.75 秒窗口电平要比整段中位电平高 ≥8 dB、且窗口里至少
 *   一半是人声帧才认。0.75 秒人声攒够时可信度不够不马上直通：认人期音频已
 *   原样下送不丢字，每多 0.25 秒音频用当前最响窗口重试一次，最多等 3 秒；
 *   3 秒仍不可信才本次直通（多半只有电影/环境声，没有离手机最近的那个人）。
 * - 判定滑动窗：每新增 0.5 秒人声判一次，提取用最近 1.5 秒人声，只作用于
 *   新增的 0.5 秒；阈值 0.45，电平辅助：相似度 <0.30 拦，0.30–0.45 且电平
 *   比本人低 >6 dB 拦，其余放行；声纹/本人电平只用相似度 ≥0.55 的段更新。
 * - 电平快速通道（不等声纹）：判定段电平比本人低 >15 dB 直接判拦
 *   （decision=block_level_fast），本人 ±4 dB 内直接放行
 *   （decision=pass_level_fast），中间才提交声纹判定。快速放行不更新声纹/
 *   本人电平（没验身份，不能让旁人把本人电平带偏）。
 * - 自恢复：连续两段被拒，说明可能认错了人——这两段原样放行（第一段被拒时
 *   先扣住等下一段判定，不先送静音），本次直通并提示面板。电平快速静音同样
 *   计入连续拒绝：认错人时本人可能一直比认到的声音低 >15 dB，只靠电平静音
 *   会把本人整段吞掉，按不丢字原则两段快速静音同样触发直通放行；代价是本人
 *   停顿时连续两段远处声音也会让本次直通，与声纹判定被拒的口径一致。
 * - 失败不静默：模型缺失/加载失败/提取失败/超时/认人不可信/连续拒绝都走
 *   [onFailed]（服务侧写日志 + SharedPreferences `speaker_filter_last_failed`）
 *   并经 [onNotice] 复用已有面板提示回调；认人成功走 [onRecognized] 清失败标记。
 * - 本人电平与判定段电平都用人声帧电平的中位数（不用最响窗口/能量平均，
 *   免得一两帧爆音把本人电平顶高、后面本人正常说话被当远处声音）。
 * - 日志只记数字：认人每次重试一行窗口/中位/差值/可信/已等毫秒，认人成功
 *   一行本人电平/窗口人声占比，每段一行相似度/电平/窗口，会话结束一行汇总
 *   `speaker_filter_summary recognized=1 passed=N blocked=N blocked_self_suspect=N fail_reason=none`，
 *   不记音频、不记文字。声纹只活在这一次按住的内存里，不写盘不备份不上传。
 */

/** 认人要累计的人声时长：0.75 秒（只数人声帧）；攒够先查可信度，不够多等重试。 */
internal const val SPEAKER_FILTER_ENROLL_VOICED_SAMPLES = 12_000

/** 认人可信度：最响窗口电平比中位电平至少高这么多 dB。 */
internal const val SPEAKER_FILTER_ENROLL_CREDIBLE_DB = 8f

/** 认人可信度：最响窗口里人声帧至少占这么多（一半），免得拿爆音/关门声认人。 */
internal const val SPEAKER_FILTER_ENROLL_MIN_VOICED_RATIO = 0.5f

/** 可信度不够时每多这么多音频重试一次：0.25 秒（认人期音频已下送，等不丢字）。 */
internal const val SPEAKER_FILTER_ENROLL_RETRY_SAMPLES = 4_000

/** 可信度最多等这么久：3 秒；仍不可信才本次直通 untrusted_enroll。 */
internal const val SPEAKER_FILTER_ENROLL_WAIT_SAMPLES = 48_000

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

/** 电平快速通道：判定段比本人低超过这么多 dB 直接判拦，不等声纹（2.0.27 由 12 放宽到 15）。 */
internal const val SPEAKER_FILTER_LEVEL_FAST_BLOCK_DB = 15f

/** 电平快速通道：判定段在本人 ±这么多 dB 内直接放行，不等声纹。 */
internal const val SPEAKER_FILTER_LEVEL_FAST_PASS_DB = 4f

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

/** 认人阶段拷贝帧上限（4 秒）：一直没人声时只留最近 2 秒拷贝，旧拷贝丢弃（音频已下送）。 */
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
 * [warmup] 是模型加载动作，[warmUp] 把它排到同一条提取线程上、排在所有提取
 * 前面（[submitWarmup] 可注入假的做单测）。其余方法只在录音线程调用
 * （[disable] 经会话队列转到同一线程）。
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
    /** 「测一测」面板的段数据：判定报一次、下场变了按同一 index 再报一次，只含数字。 */
    private val onSegment: (SpeakerFilterSegmentEvent) -> Unit = {},
    /** 「测一测」面板的认人进度与直通原因，只含数字。 */
    private val onStatus: (SpeakerFilterStatusEvent) -> Unit = {},
    /** 「测一测」面板的会话汇总，与日志 speaker_filter_summary 同一份计数。 */
    private val onFinished: (SpeakerFilterSummary) -> Unit = {},
    private val submitEmbed: (FloatArray) -> SpeakerEmbedJob = { samples -> defaultSubmit(embed, samples) },
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    /** 模型加载动作（服务侧传 loadSpeakerModel）；null = 不用预热。只在提取线程跑。 */
    private val warmup: (() -> Unit)? = null,
    private val submitWarmup: (() -> Unit) -> SpeakerEmbedJob = { task -> defaultSubmitWarmup(task) },
) {
    private enum class State { ENROLLING, ENROLL_WAIT, ACTIVE, BYPASSED, DISABLED }
    private enum class BlockState { AWAITING, PASS, SILENCE, HELD_REJECT }

    private class Block(
        val samples: FloatArray,
        val voicedSamples: Int,
        val levelDb: Float,
        /** 声纹提取窗口采样数；电平快速通道没提取时填人声量，只为汇总计数。 */
        val windowSamples: Int,
        var state: BlockState,
        var job: SpeakerEmbedJob? = null,
        var deadlineMs: Long = 0,
        var suspectCounted: Boolean = false,
        /** 直通自恢复时这段算不算「像本人被拦」：声纹判拦算，电平快速静音不算（电平差太远）。 */
        var suspectOnBypass: Boolean = true,
        /** 「测一测」段序号；-1 = 不是判定段（停顿/轻声原样放行），不报面板。 */
        val segmentIndex: Int = -1,
        /** 判定时的相似度；电平快速通道与等判定直通为 null。 */
        var similarity: Float? = null,
        /** 判定时的电平差（本人 − 这段，dB）；没判过为 NaN，直通放行时现算。 */
        var levelGapDb: Float = Float.NaN,
        /** 日志里的 decision 原词；没判过直通时填 bypass。 */
        var decisionCode: String = "",
        /** 这段是直通时原样放行的（面板记「直通」，不记「放行」）。 */
        var bypassReleased: Boolean = false,
    )

    private var state = State.ENROLLING
    // 分帧尾巴（不满一帧的拷贝）：ACTIVE 时是还没下送的音频；认人期只是分析拷贝，
    // 原样音频已随整块输入下送，转 ACTIVE/直通时丢弃拷贝，绝不重复给。
    private var frameTail = FloatArray(0)
    private var noiseFloorDb = NOISE_FLOOR_INIT_DB
    // 预热任务：没完成时判定超时顺延，模型加载耗时不计入 0.7 秒。
    private var warmupJob: SpeakerEmbedJob? = null
    private var warmupSubmitted = false
    // 认人阶段留的拷贝帧与人声量（音频已原样下送，拷贝只给声纹提取）；判定中的认人任务。
    private val enrollFrames = ArrayList<Frame>()
    private var enrollVoiced = 0
    private var enrollJob: SpeakerEmbedJob? = null
    private var enrollDeadlineMs = 0L
    private var enrollWindowLevelDb = LEVEL_FLOOR_DB
    private var enrollWindowVoiced: List<Frame> = emptyList()
    private var enrollWindowVoicedRatio = 0f
    // 可信度重试：第一次查不过时记下已喂采样数，之后每多 0.25 秒重试，最多等 3 秒。
    private var enrollFedSamples = 0L
    private var enrollWaitStartSamples = -1L
    private var enrollNextRetrySamples = Long.MAX_VALUE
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
    // 「测一测」段序号与最近一次认人可信度数字（只报面板，不参与判定）。
    private var nextSegmentIndex = 0
    private var lastEnrollWaitedMs = 0L
    private var lastEnrollGapDb: Float? = null

    val isDisabled: Boolean get() = state == State.DISABLED || state == State.BYPASSED

    /** 把一段的当前下场报给「测一测」面板；不是判定段不报。只读判定结果，不改判定。 */
    private fun emitSegment(block: Block, decision: SpeakerFilterDecision) {
        if (block.segmentIndex < 0) return
        if (block.levelGapDb.isNaN()) block.levelGapDb = selfLevelDb - block.levelDb
        if (block.decisionCode.isEmpty()) block.decisionCode = "bypass"
        onSegment(SpeakerFilterSegmentEvent(
            block.segmentIndex, block.similarity, block.levelGapDb, decision, block.decisionCode))
    }

    /** 把认人进度/直通原因报给「测一测」面板。 */
    private fun emitStatus(failReason: String? = null) {
        onStatus(SpeakerFilterStatusEvent(recognized, lastEnrollWaitedMs, lastEnrollGapDb, failReason))
    }

    /**
     * 预热：按住一开始就调，把模型加载排到提取线程上（与提取同一条线程，排在
     * 所有提取前面，认人提取真正跑时模型已加载好）。只提交一次；加载没完成时
     * 判定超时顺延（见 pollJobs），加载耗时不计入 0.7 秒。加载失败不静默：
     * pollJobs 里按 model_load_failed 本次直通并提示。没给 [warmup] 就什么都不做。
     */
    fun warmUp() {
        if (warmupSubmitted) return
        warmupSubmitted = true
        val task = warmup ?: return
        warmupJob = submitWarmup(task)
    }

    /**
     * 喂一截原始音频，返回现在可以往下送的音频（顺序不乱、不丢不重采样）：
     * 认人期（ENROLLING/ENROLL_WAIT）整块输入立刻原样下送，只留拷贝帧分析，
     * 输入多少输出多少；认人成功后只判后面新到的段。ACTIVE 时按段判定，
     * 等判定/扣住的被拒段先不给，判定超时一律原样放行并本次直通。
     */
    fun accept(samples: FloatArray): List<FloatArray> {
        if (state == State.BYPASSED || state == State.DISABLED) return listOf(samples)
        val out = ArrayList<FloatArray>()
        pollJobs(out)
        if (state == State.BYPASSED) { // 刚因超时/失败直通：这截也原样给
            out.add(samples)
            return out
        }
        if (state == State.ENROLLING || state == State.ENROLL_WAIT) {
            // 认人期不扣音频：拷贝帧只做电平/可信度分析，整块输入原样下送。
            for (frame in framesOf(samples)) {
                if (state == State.ENROLLING) enrollFrame(frame)
                // ENROLL_WAIT 的拷贝帧直接丢弃：已下送，不回头判；中途直通同理。
                if (state == State.BYPASSED) break
            }
            // 同步/刚完成的认人判定在这里落：转 ACTIVE 只影响下一截起的新段。
            pollJobs(out)
            out.add(samples)
            return out
        }
        val frames = framesOf(samples)
        for ((index, frame) in frames.withIndex()) {
            activeFrame(frame, out)
            if (state == State.BYPASSED) {
                // 中途直通（连续拒绝自恢复）：这截剩下的帧与尾巴按序原样给出。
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

    /**
     * 松手收尾：只给还没下送的音频。认人期音频已全部原样下送，这里不重复给，
     * 只把认人结果/失败原因落定记汇总；ACTIVE 时剩余段判完（宽限内）再给，
     * 判定没回来一律原样放行。
     */
    fun flush(): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        if (state != State.BYPASSED && state != State.DISABLED) {
            pollJobs(out) // 预热失败/刚完成的认人判定先落定
            if (state == State.ACTIVE && frameTail.isNotEmpty()) {
                // 尾巴不满一帧也当一帧收进来，不丢尾音（认人期尾巴是已下送的拷贝，丢弃）。
                val frame = analyze(frameTail)
                frameTail = FloatArray(0)
                segmentFrames.add(frame)
                if (frame.voiced) segmentVoiced += frame.samples.size
            }
            // 最后一段先收尾判定（电平快速通道当场落，声纹判定在宽限内等）。
            if (state == State.ACTIVE) closeSegment(out)
            val graceEnd = System.nanoTime() + SPEAKER_FILTER_FLUSH_GRACE_MS * 1_000_000
            while (hasPendingJob() && System.nanoTime() < graceEnd) {
                pollJobs(out)
                if (!hasPendingJob()) break
                Thread.sleep(5)
            }
            pollJobs(out)
            when (state) {
                State.ENROLLING -> {
                    // 还没认成人就松手：音频已原样下送；太短不算失败不提示。
                    if (failReason == "none") failReason = "too_short"
                    emitStatus()
                    clearEnrollCopies()
                }
                State.ENROLL_WAIT -> {
                    // 认人判定没回来：不确定就放行（音频已下送），本次按普通方式输入。
                    bypassFromEnroll("embed_timeout")
                }
                State.ACTIVE -> {
                    closeSegment(out)
                    pollJobs(out)
                    if (state == State.ACTIVE) {
                        // 还等判定的段与扣住的被拒段：不确定一律原样放行。
                        for (block in pending) {
                            if (block.state == BlockState.AWAITING) {
                                if (failReason == "none") failReason = "embed_timeout"
                                block.state = BlockState.PASS
                                block.bypassReleased = true
                            } else if (block.state == BlockState.HELD_REJECT) {
                                // 下一段没来证实是旁人：不确定原样放行，面板记直通。
                                block.state = BlockState.PASS
                                block.bypassReleased = true
                            }
                        }
                        releaseReady(out)
                    }
                }
                else -> Unit
            }
            // 直通/失败路径下还没下送的也全部原样给出（认人拷贝不在此列，已下送）。
            if (state == State.BYPASSED) {
                drainSegment(out)
                for (block in pending) if (block.state != BlockState.SILENCE) {
                    block.state = BlockState.PASS
                    block.bypassReleased = true
                }
                releaseReady(out)
                if (frameTail.isNotEmpty()) { out.add(frameTail); frameTail = FloatArray(0) }
            }
            clearEnrollCopies()
        }
        logSummary()
        return out
    }

    /**
     * 用户点面板提示关闭本次过滤：还没下送的攒着音频原样放行，之后全部直通。
     * 认人期音频已全部下送，这里不重复给，返回空。
     */
    fun disable(): List<FloatArray> {
        if (state == State.DISABLED) return emptyList()
        val out = ArrayList<FloatArray>()
        if (failReason == "none") failReason = "disabled_by_user"
        val wasActive = state == State.ACTIVE
        state = State.DISABLED
        centroid = null
        clearEnrollCopies()
        if (wasActive) {
            drainSegment(out)
            for (block in pending) {
                block.state = BlockState.PASS
                block.bypassReleased = true
            }
            releaseReady(out)
            if (frameTail.isNotEmpty()) { out.add(frameTail); frameTail = FloatArray(0) }
        } else {
            // 认人期/已直通：没有扣住的音频，尾巴只是已下送音频的拷贝。
            segmentFrames.clear()
            segmentVoiced = 0
            frameTail = FloatArray(0)
        }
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

    /** 认人期拷贝帧：只做可信度分析，音频已由 accept 整块原样下送，这里不给音频。 */
    private fun enrollFrame(frame: Frame) {
        enrollFrames.add(frame)
        enrollFedSamples += frame.samples.size
        if (frame.voiced) enrollVoiced += frame.samples.size
        // 等待重试期间拷贝封顶会丢旧人声帧、enrollVoiced 可能掉回门槛下，重试不能因此停。
        if (enrollVoiced >= SPEAKER_FILTER_ENROLL_VOICED_SAMPLES || enrollWaitStartSamples >= 0) {
            if (enrollWaitStartSamples < 0) {
                // 第一次查可信度：够就认，不够开始多等（音频已下送，等不丢字）。
                if (tryEnroll(waitedMs = 0)) return
                enrollWaitStartSamples = enrollFedSamples
                enrollNextRetrySamples = enrollFedSamples + SPEAKER_FILTER_ENROLL_RETRY_SAMPLES
                return
            }
            if (enrollFedSamples >= enrollNextRetrySamples) {
                val waitedSamples = enrollFedSamples - enrollWaitStartSamples
                if (tryEnroll(waitedMs = waitedSamples * 1000 / 16000)) return
                if (waitedSamples >= SPEAKER_FILTER_ENROLL_WAIT_SAMPLES) {
                    // 等满 3 秒仍分不出离手机最近的人：本次直通，不静默，提示面板。
                    bypassFromEnroll("untrusted_enroll")
                    return
                }
                enrollNextRetrySamples += SPEAKER_FILTER_ENROLL_RETRY_SAMPLES
            }
            // 等待期间拷贝照常封顶（下面统一处理），不无限攒。
        }
        if (enrollFrames.size > ENROLL_MAX_FRAMES) {
            // 一直没人说话（或只有轻声）：拷贝只留最近 2 秒等认人，旧拷贝直接丢弃
            //（音频早已下送，不重复给），免得拷贝无限攒。等待重试期间同理，
            // 中位电平按留下的拷贝算，最响窗口也在留下的里面找。
            val drop = enrollFrames.size - ENROLL_KEEP_FRAMES
            val dropped = enrollFrames.subList(0, drop).toList()
            enrollFrames.subList(0, drop).clear()
            enrollVoiced -= dropped.filter { it.voiced }.sumOf { it.samples.size }
        }
    }

    /**
     * 查一次可信度并记一行数字日志：最响窗口比中位电平高 ≥8 dB 且窗口至少一半
     * 人声帧才认。够就提交认人提取并转 ENROLL_WAIT；不够返回 false（调用方多等重试）。
     */
    private fun tryEnroll(waitedMs: Long): Boolean {
        val windowFrames = SPEAKER_FILTER_ENROLL_VOICED_SAMPLES / FRAME_SAMPLES + 1 // 38 帧 ≈ 0.76 秒
        if (enrollFrames.size < windowFrames) return false
        // 帧能量前缀和找最响窗口；中位电平取全部拷贝帧。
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
        val window = enrollFrames.subList(bestStart, bestStart + windowFrames)
        val voicedRatio = window.count { it.voiced }.toFloat() / windowFrames
        val credible = windowLevelDb - medianDb >= SPEAKER_FILTER_ENROLL_CREDIBLE_DB &&
            voicedRatio >= SPEAKER_FILTER_ENROLL_MIN_VOICED_RATIO
        logLine("speaker_filter_enroll_try window_db=%.1f median_db=%.1f gap_db=%.1f credible=%d waited_ms=%d voiced_ratio=%.2f"
            .format(windowLevelDb, medianDb, windowLevelDb - medianDb, if (credible) 1 else 0, waitedMs, voicedRatio))
        lastEnrollWaitedMs = waitedMs
        lastEnrollGapDb = windowLevelDb - medianDb
        emitStatus()
        if (!credible) return false
        // 本人电平用窗口人声帧电平中位数，不用最响窗口的能量电平。
        enrollWindowLevelDb = medianLevelDb(window.filter { it.voiced })
        enrollWindowVoiced = window.filter { it.voiced }
        enrollWindowVoicedRatio = voicedRatio
        enrollJob = submitEmbed(concat(window.map { it.samples }))
        enrollDeadlineMs = nowMs() + SPEAKER_FILTER_EMBED_TIMEOUT_MS
        state = State.ENROLL_WAIT
        return true
    }

    /** 人声帧电平中位数；没有人声帧给地板值。 */
    private fun medianLevelDb(frames: List<Frame>): Float {
        if (frames.isEmpty()) return LEVEL_FLOOR_DB
        val levels = frames.map { it.levelDb }.sorted()
        return levels[levels.size / 2]
    }

    private fun finishEnroll(print: FloatArray?) {
        enrollJob = null
        if (print == null) {
            bypassFromEnroll("embed_failed")
            return
        }
        centroid = print
        recognized = true
        selfLevelDb = enrollWindowLevelDb
        logLine("speaker_filter_enrolled self_db=%.1f voiced_ratio=%.2f"
            .format(selfLevelDb, enrollWindowVoicedRatio))
        confirmedVoiced = SPEAKER_FILTER_ENROLL_VOICED_SAMPLES
        state = State.ACTIVE
        emitStatus()
        onRecognized()
        // 认人期音频已原样下送，不回头改；只从现在起判新到的段。滑动窗历史只用
        // 最响窗口里的人声拷贝帧，免得窗口外的电影声掺进第一段判定。尾巴拷贝是
        // 已下送音频的一部分，丢弃，下一截从新帧开始分段，采样不重不丢。
        clearEnrollCopies()
        enrollWindowVoiced.forEach(::pushHistory)
        enrollWindowVoiced = emptyList()
        segmentFrames.clear()
        segmentVoiced = 0
        frameTail = FloatArray(0)
    }

    /** 认人期失败直通：音频已全部原样下送，只清拷贝与尾巴，不再给任何音频。 */
    private fun bypassFromEnroll(reason: String) {
        fail(reason)
        clearEnrollCopies()
        segmentFrames.clear()
        segmentVoiced = 0
        frameTail = FloatArray(0)
    }

    private fun clearEnrollCopies() {
        enrollFrames.clear()
        enrollVoiced = 0
        enrollWaitStartSamples = -1L
        enrollNextRetrySamples = Long.MAX_VALUE
    }

    // ---- 分段判定 ----

    private fun activeFrame(frame: Frame, out: MutableList<FloatArray>) {
        segmentFrames.add(frame)
        if (frame.voiced) segmentVoiced += frame.samples.size
        if (segmentVoiced >= SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES ||
            segmentFrames.sumOf { it.samples.size } >= SPEAKER_FILTER_SEGMENT_MAX_SAMPLES
        ) closeSegment(out)
    }

    private fun closeSegment(out: MutableList<FloatArray>) {
        if (segmentFrames.isEmpty()) return
        val frames = segmentFrames.toList()
        segmentFrames.clear()
        val voiced = segmentVoiced
        segmentVoiced = 0
        val samples = concat(frames.map { it.samples })
        val voicedFrames = frames.filter { it.voiced }
        voicedFrames.forEach(::pushHistory)
        // 判定段电平与本人电平同口径：人声帧电平中位数。
        val levelDb = medianLevelDb(voicedFrames)
        if (voiced < SPEAKER_FILTER_FLUSH_MIN_VOICED_SAMPLES) {
            // 多半是停顿/轻声：不提取、原样放行，也不计入判定段数。
            pending.addLast(Block(samples, voiced, levelDb, 0, BlockState.PASS))
            return
        }
        // 电平快速通道：两端不等声纹当场判定，中间才提交提取。
        val levelGapDb = selfLevelDb - levelDb
        when {
            levelGapDb > SPEAKER_FILTER_LEVEL_FAST_BLOCK_DB -> {
                // 比本人低 >15 dB：远处声音，直接判拦。仍走连续拒绝自恢复
                //（第一段先扣住，连续两段快速静音疑认错人、一起放行直通）。
                logLine("speaker_filter_segment sim=na level_db=%.1f self_db=%.1f window_ms=0 decision=block_level_fast"
                    .format(levelDb, selfLevelDb))
                val block = Block(samples, voiced, levelDb, voiced, BlockState.HELD_REJECT,
                    suspectOnBypass = false, segmentIndex = nextSegmentIndex++)
                block.levelGapDb = levelGapDb
                block.decisionCode = "block_level_fast"
                pending.addLast(block)
                emitSegment(block, SpeakerFilterDecision.BLOCK)
                rejectSegment(block, out, suspect = false, includeTailInBypass = false)
            }
            levelGapDb >= -SPEAKER_FILTER_LEVEL_FAST_PASS_DB &&
                levelGapDb <= SPEAKER_FILTER_LEVEL_FAST_PASS_DB -> {
                // 本人 ±4 dB 内：离手机的距离对得上，直接放行；没验身份，
                // 不更新声纹/本人电平，免得同电平旁人把本人电平带偏。
                logLine("speaker_filter_segment sim=na level_db=%.1f self_db=%.1f window_ms=0 decision=pass_level_fast"
                    .format(levelDb, selfLevelDb))
                val block = Block(samples, voiced, levelDb, voiced, BlockState.PASS,
                    segmentIndex = nextSegmentIndex++)
                block.levelGapDb = levelGapDb
                block.decisionCode = "pass_level_fast"
                pending.addLast(block)
                emitSegment(block, SpeakerFilterDecision.PASS)
                passSegment(block)
            }
            else -> {
                val window = concat(voicedHistory.map { it.samples })
                val block = Block(samples, voiced, levelDb, window.size, BlockState.AWAITING,
                    segmentIndex = nextSegmentIndex++)
                block.job = submitEmbed(window)
                block.deadlineMs = nowMs() + SPEAKER_FILTER_EMBED_TIMEOUT_MS
                pending.addLast(block)
            }
        }
    }

    private fun pushHistory(frame: Frame) {
        voicedHistory.addLast(frame)
        voicedHistorySamples += frame.samples.size
        while (voicedHistorySamples > SPEAKER_FILTER_WINDOW_VOICED_SAMPLES && voicedHistory.size > 1) {
            voicedHistorySamples -= voicedHistory.removeFirst().samples.size
        }
    }

    /** 预热还没完成：模型加载耗时不计入判定超时，截止时间顺延。 */
    private fun warmupPending(): Boolean = warmupJob?.isDone == false

    /** 预热已完成且加载抛错（FutureEmbedJob 读 result 时才置 failed，先读再判）。 */
    private fun warmupFailed(): Boolean {
        val job = warmupJob ?: return false
        if (!job.isDone) return false
        job.result
        return job.failed
    }

    /** 查异步判定结果：认人/各段按序落判定；超时/失败一律放行并本次直通。 */
    private fun pollJobs(out: MutableList<FloatArray>) {
        // 预热加载失败不静默：认人期直接本次直通并提示（音频已原样下送，不丢字）。
        // ACTIVE 后预热必然已完成（提取排在预热后面），不用再查。
        if ((state == State.ENROLLING || state == State.ENROLL_WAIT) && warmupFailed()) {
            bypassFromEnroll("model_load_failed")
            return
        }
        if (state == State.ENROLL_WAIT) {
            val job = enrollJob ?: return
            when {
                job.isDone -> finishEnroll(job.result?.let(::normalized))
                warmupPending() -> enrollDeadlineMs = nowMs() + SPEAKER_FILTER_EMBED_TIMEOUT_MS
                nowMs() > enrollDeadlineMs -> {
                    enrollJob = null
                    bypassFromEnroll("embed_timeout")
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
                warmupPending() -> block.deadlineMs = nowMs() + SPEAKER_FILTER_EMBED_TIMEOUT_MS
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
        block.similarity = similarity
        block.levelGapDb = levelGapDb
        block.decisionCode = decision
        emitSegment(block, if (decision == "block") SpeakerFilterDecision.BLOCK
            else SpeakerFilterDecision.PASS)
        if (decision != "block") {
            passSegment(block)
            if (similarity >= SPEAKER_FILTER_UPDATE_MIN_SIMILARITY) updateSelf(print, block)
            return
        }
        // 被判拦但电平接近本人：像本人被拦，计入嫌疑段。
        rejectSegment(block, out, suspect = levelGapDb <= SPEAKER_FILTER_LEVEL_MARGIN_DB,
            includeTailInBypass = true)
    }

    /** 一段放行（声纹/电平快速都走这里）：清连续拒绝，扣住的前一段判旁人静音。 */
    private fun passSegment(block: Block) {
        consecutiveRejects = 0
        block.state = BlockState.PASS
        pending.firstOrNull { it.state == BlockState.HELD_REJECT }?.state = BlockState.SILENCE
    }

    /**
     * 一段被拒（声纹判拦/电平快速静音都走这里）：第一段先扣住等下一段——下一段
     * 放行它就静音，下一段也拒就一起原样放行、本次直通并提示（疑认错人自恢复，
     * 不丢字优先）。[includeTailInBypass]：声纹判定在 accept 首尾落，尾巴是还没
     * 下送的旧音频要随直通给出；电平快速判定在分帧中途落，尾巴排在本截剩余帧
     * 之后，由 accept 的中途直通分支按序给出，这里不能先给。
     */
    private fun rejectSegment(
        block: Block,
        out: MutableList<FloatArray>,
        suspect: Boolean,
        includeTailInBypass: Boolean,
    ) {
        if (suspect && !block.suspectCounted) {
            block.suspectCounted = true
            blockedSelfSuspect++
        }
        consecutiveRejects++
        if (consecutiveRejects >= SPEAKER_FILTER_REJECTS_BEFORE_BYPASS) {
            for (held in pending) {
                if (held.state == BlockState.HELD_REJECT && held.suspectOnBypass && !held.suspectCounted) {
                    held.suspectCounted = true
                    blockedSelfSuspect++
                }
            }
            if (block.suspectOnBypass && !block.suspectCounted) {
                block.suspectCounted = true
                blockedSelfSuspect++
            }
            block.state = BlockState.PASS
            bypassAll(out, "consecutive_rejects", includeTail = includeTailInBypass)
        } else {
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
        emitStatus(reason)
        onFailed(reason)
        onNotice()
    }

    /**
     * 本次直通（ACTIVE 时）：还没下送的攒着段与等判定段全部原样放行（判定段计
     * passed），之后 accept 直接给。认人拷贝已下送，只清不给。
     * [includeTail] 为 false 时尾巴留给调用方按序给出（见 rejectSegment）。
     */
    private fun bypassAll(out: MutableList<FloatArray>, reason: String, includeTail: Boolean = true) {
        fail(reason)
        clearEnrollCopies()
        drainSegment(out)
        for (block in pending) if (block.state != BlockState.SILENCE) {
            block.state = BlockState.PASS
            block.bypassReleased = true
        }
        releaseReady(out)
        if (includeTail && frameTail.isNotEmpty()) { out.add(frameTail); frameTail = FloatArray(0) }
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
                    // 直通放行的段下场变了，按同一序号覆盖面板那一行。
                    if (head.bypassReleased) emitSegment(head, SpeakerFilterDecision.BYPASS)
                    out.add(head.samples)
                }
                BlockState.SILENCE -> {
                    pending.removeFirst()
                    blocked++
                    emitSegment(head, SpeakerFilterDecision.BLOCK)
                    out.add(FloatArray(head.samples.size))
                }
                else -> return // 等判定/扣住的被拒段：后面的不许越过它，顺序不乱
            }
        }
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
        onFinished(SpeakerFilterSummary(recognized, passed, blocked, blockedSelfSuspect, failReason))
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

        /** 预热与提取同一条线程：先提交先跑，模型加载完认人提取才开始。失败不吞，pollJobs 查 failed。 */
        private fun defaultSubmitWarmup(task: () -> Unit): SpeakerEmbedJob =
            FutureEmbedJob(embedExecutor.submit(Callable { task(); null }))
    }
}
