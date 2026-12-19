package com.kingzcheung.xime.speech

import kotlin.math.sqrt

/**
 * 过滤旁人声音（CAM++ 声纹门）：按住说话时只输入离手机最近的那个人的声音，
 * 旁边别人说话、电影声置静音，不送识别器。
 *
 * 做法：按下后先累计 0.75 秒有人声的音频（只数人声帧），在其中挑音量最大的
 * 0.75 秒提取声纹当「本人」；之后每 0.5 秒人声为一段提取声纹与本人比对，
 * 相似的原样送识别器，不像的整段置静音。确认是本人的音频变多时，本人声纹
 * 按已确认人声时长滑动平均更新。
 *
 * 声纹只活在这一次按住的内存里：不写盘、不备份、不上传，每次按下重新认人。
 * 本类在 :asr 进程的录音线程上跑（[LocalSpeechSession] 写 sessionAudio 之前拦），
 * 整句重识别听到的也是过滤后的音频，不会把旁边人的话认回来。
 *
 * 提取失败（模型没下好、加载失败、提取抛错）一律回退原音频、行为同没开过滤，
 * 绝不因为过滤丢字。日志只记每段相似度数字，不记音频、不记文字。
 */

/** 认人要累计的人声时长：0.75 秒（只数人声帧，静音不算）。开头最多多等这么久。 */
internal const val SPEAKER_FILTER_ENROLL_VOICED_SAMPLES = 12_000

/** 之后每段比对的人声时长：0.5 秒。 */
internal const val SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES = 8_000

/** 一段最长攒这么多采样就先判（多半是停顿）：人声太少不提取、原样放行。 */
internal const val SPEAKER_FILTER_SEGMENT_MAX_SAMPLES = 24_000

/** 收尾时剩余人声至少这么多才判，太短判不准、原样放行（宁放过别人，不拦本人）。 */
internal const val SPEAKER_FILTER_FLUSH_MIN_VOICED_SAMPLES = 4_000

/**
 * 相似度门槛（余弦），保守取值：字幕声纹实测同一个人隔空说话 0.43–0.86
 * （2 秒窗，见 SpeakerTracker），不同人对白可到 0.49，两边有重叠，门槛取
 * 0.30 偏向放行——宁放过旁边人一段，不把本人拦在外面。真机数字没测过，
 * 这个值是按字幕实测区间定的保守常量，不是验收结论。
 */
internal const val SPEAKER_FILTER_THRESHOLD = 0.30f

/** 连续这么多段被拒就提示用户点面板关闭本次过滤。 */
internal const val SPEAKER_FILTER_REJECTS_BEFORE_HINT = 2

/** 人声帧：20 ms 一帧，RMS 过门槛算有人声。门槛低，轻声也算；电影声同样算人声。 */
private const val FRAME_SAMPLES = 320
private const val VOICED_RMS = 0.006f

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

/**
 * 一次按住的声纹门。[embed] 在 :asr 进程用 CAM++ 提取声纹（16 kHz 单声道），
 * 做不了返回 null。所有方法只在录音线程调用（[disable] 经会话队列转到同一线程）。
 */
internal class SpeakerFilterGate(
    private val embed: (FloatArray) -> FloatArray?,
    private val onRejectedTwice: () -> Unit = {},
    private val logSimilarity: (Float) -> Unit = {},
) {
    private enum class State { ENROLLING, ACTIVE, DISABLED, FAILED }

    private var state = State.ENROLLING
    private val buffer = ArrayList<FloatArray>()
    private var bufferedSamples = 0
    private var bufferedVoiced = 0
    /** 本人声纹（归一化），只在本对象内存里，会话结束随对象丢弃。 */
    private var centroid: FloatArray? = null
    private var confirmedVoiced = 0
    private var consecutiveRejects = 0

    val isDisabled: Boolean get() = state == State.DISABLED || state == State.FAILED

    /**
     * 喂一截原始音频，返回现在可以往下送的音频（原样或置静音，长度与输入对应；
     * 还在认人/攒段时返回空，攒够判完再整段给出）。
     */
    fun accept(samples: FloatArray): List<FloatArray> {
        if (state == State.DISABLED || state == State.FAILED) return listOf(samples)
        buffer.add(samples)
        bufferedSamples += samples.size
        bufferedVoiced += voicedSamples(samples)
        return when (state) {
            State.ENROLLING ->
                if (bufferedVoiced >= SPEAKER_FILTER_ENROLL_VOICED_SAMPLES) enroll() else emptyList()
            State.ACTIVE ->
                if (bufferedVoiced >= SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES ||
                    bufferedSamples >= SPEAKER_FILTER_SEGMENT_MAX_SAMPLES
                ) judgeSegment() else emptyList()
            else -> emptyList()
        }
    }

    /** 松手收尾：剩余音频判完再给；还没认成人（太短）原样放行，行为同没开过滤。 */
    fun flush(): List<FloatArray> {
        if (buffer.isEmpty()) return emptyList()
        return when (state) {
            State.ENROLLING -> drainOriginal()
            State.ACTIVE ->
                if (bufferedVoiced >= SPEAKER_FILTER_FLUSH_MIN_VOICED_SAMPLES) judgeSegment()
                else drainOriginal()
            else -> drainOriginal()
        }
    }

    /** 用户点面板提示关闭本次过滤：攒着的原样放行，之后全部直通。 */
    fun disable(): List<FloatArray> {
        if (state == State.DISABLED) return emptyList()
        state = State.DISABLED
        centroid = null
        return drainOriginal()
    }

    private fun enroll(): List<FloatArray> {
        val all = drainToArray()
        val window = loudestWindow(all, SPEAKER_FILTER_ENROLL_VOICED_SAMPLES)
        val print = extract(window)
        if (print == null) {
            // 模型没下好/提取失败：本次不生效，行为同现在。
            state = State.FAILED
            return listOf(all)
        }
        centroid = print
        confirmedVoiced = SPEAKER_FILTER_ENROLL_VOICED_SAMPLES
        state = State.ACTIVE
        // 认人这段就是本人的声音（音量最大的那个人），原样送识别器。
        return listOf(all)
    }

    private fun judgeSegment(): List<FloatArray> {
        val all = drainToArray()
        val voiced = voicedOnly(all)
        if (voiced.size < SPEAKER_FILTER_FLUSH_MIN_VOICED_SAMPLES) return listOf(all)
        val print = extract(voiced) ?: run {
            state = State.FAILED
            centroid = null
            return listOf(all)
        }
        val similarity = speakerCosine(print, centroid ?: return listOf(all))
        logSimilarity(similarity)
        return if (similarity >= SPEAKER_FILTER_THRESHOLD) {
            consecutiveRejects = 0
            updateCentroid(print, voiced.size)
            listOf(all)
        } else {
            consecutiveRejects++
            if (consecutiveRejects == SPEAKER_FILTER_REJECTS_BEFORE_HINT) onRejectedTwice()
            listOf(FloatArray(all.size))
        }
    }

    /** 本人音频变多时滑动平均：新段按人声时长加权，已确认权重封顶免得声纹僵死。 */
    private fun updateCentroid(print: FloatArray, voicedSamples: Int) {
        val current = centroid ?: return
        val oldWeight = minOf(confirmedVoiced, CENTROID_WEIGHT_CAP_SAMPLES).toFloat()
        val merged = FloatArray(current.size) {
            (current[it] * oldWeight + print[it] * voicedSamples) / (oldWeight + voicedSamples)
        }
        centroid = normalized(merged) ?: current
        confirmedVoiced += voicedSamples
    }

    private fun extract(samples: FloatArray): FloatArray? = try {
        embed(samples)?.let(::normalized)
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    private fun drainOriginal(): List<FloatArray> =
        if (buffer.isEmpty()) emptyList() else listOf(drainToArray())

    private fun drainToArray(): FloatArray {
        val all = FloatArray(bufferedSamples)
        var offset = 0
        buffer.forEach { it.copyInto(all, offset); offset += it.size }
        buffer.clear()
        bufferedSamples = 0
        bufferedVoiced = 0
        return all
    }

    companion object {
        /** [samples] 里人声帧的采样数（20 ms 帧 RMS 过门槛）。 */
        internal fun voicedSamples(samples: FloatArray): Int {
            var voiced = 0
            var start = 0
            while (start < samples.size) {
                val end = minOf(start + FRAME_SAMPLES, samples.size)
                if (frameVoiced(samples, start, end)) voiced += end - start
                start = end
            }
            return voiced
        }

        /** 只留人声帧拼起来提取声纹，静音帧不掺进去稀释。 */
        internal fun voicedOnly(samples: FloatArray): FloatArray {
            val out = FloatArray(voicedSamples(samples))
            var offset = 0
            var start = 0
            while (start < samples.size) {
                val end = minOf(start + FRAME_SAMPLES, samples.size)
                if (frameVoiced(samples, start, end)) {
                    samples.copyInto(out, offset, start, end)
                    offset += end - start
                }
                start = end
            }
            return out
        }

        /** 音量最大的 [window] 采样窗口（步长 0.1 秒）：离手机最近的人声音最大，认他。 */
        internal fun loudestWindow(samples: FloatArray, window: Int): FloatArray {
            if (samples.size <= window) return samples
            var bestStart = 0
            var bestEnergy = -1.0
            var start = 0
            while (start + window <= samples.size) {
                var energy = 0.0
                for (i in start until start + window) energy += samples[i].toDouble() * samples[i]
                if (energy > bestEnergy) {
                    bestEnergy = energy
                    bestStart = start
                }
                start += 1600
            }
            return samples.copyOfRange(bestStart, bestStart + window)
        }

        private fun frameVoiced(samples: FloatArray, start: Int, end: Int): Boolean {
            var energy = 0.0
            for (i in start until end) energy += samples[i].toDouble() * samples[i]
            return sqrt(energy / (end - start)) >= VOICED_RMS
        }
    }
}
