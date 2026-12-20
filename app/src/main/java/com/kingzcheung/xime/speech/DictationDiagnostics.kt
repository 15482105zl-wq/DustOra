package com.kingzcheung.xime.speech

/**
 * 听写诊断日志的纯函数：只拼一行数字/枚举，不记任何识别文字。
 *
 * 两种 dictation_end 用 scope 区分：
 * - scope=segment：:asr 里一段语音在停顿/时长上限/停止处定稿（LocalSpeechSession.endRegion），
 *   pause_detected、max_duration 只出现在这里——停顿只结束一段，工具栏听写本身还继续。
 * - scope=session：主进程里一次听写会话真正结束（VoiceRecognitionHandler），
 *   user_release、send_after_speech_wait（松手后等最终结果超时兜底）、engine_error、
 *   engine_released、other 出现在这里。
 * audio_focus_lost 与 filter_bypass 不结束听写（现行代码里焦点丢失不停录音、过滤旁路是直通），
 * 分别记 dictation_interrupt 与 filter_bypass 字段，不冒充结束原因。
 */
internal enum class DictationEndReason(val wire: String) {
    USER_RELEASE("user_release"),
    PAUSE_DETECTED("pause_detected"),
    MAX_DURATION("max_duration"),
    SEND_AFTER_SPEECH_WAIT("send_after_speech_wait"),
    ENGINE_ERROR("engine_error"),
    ENGINE_RELEASED("engine_released"),
    AUDIO_FOCUS_LOST("audio_focus_lost"),
    FILTER_BYPASS("filter_bypass"),
    OTHER("other"),
}

internal enum class DictationInterruptKind(val wire: String) {
    IDLE_RELEASE("idle_release"),
    MEMORY_RECLAIM("memory_reclaim"),
    AUDIO_SOURCE_STOLEN("audio_source_stolen"),
}

internal object DictationDiagnostics {

    /** 日志字段不许带空格：方案名/参数串里的空白换成下划线，空值记 unknown，不编。 */
    private fun token(value: String?): String =
        value?.trim()?.takeIf { it.isNotEmpty() }?.replace(Regex("\\s+"), "_") ?: "unknown"

    private fun flag(value: Boolean?): String = when (value) {
        true -> "1"
        false -> "0"
        null -> "-1"
    }

    /**
     * 一次听写（段或会话）结束一行。[lastVoicedAgoMs] 读不到记 -1；
     * [filter]/[sendAfter] 在记日志的进程里读不到记 -1（段级在 :asr 读不到说完即发）。
     */
    fun dictationEndLine(
        scope: String,
        reason: DictationEndReason,
        durationMs: Long,
        lastVoicedAgoMs: Long,
        pauseParams: String?,
        filter: Boolean?,
        filterBypass: Boolean?,
        sendAfter: Boolean?,
        scheme: String?,
    ): String = "dictation_end scope=${token(scope)} reason=${reason.wire} " +
        "duration_ms=$durationMs last_voiced_ago_ms=$lastVoicedAgoMs " +
        "pause_params=${token(pauseParams)} filter=${flag(filter)} " +
        "filter_bypass=${flag(filterBypass)} send_after=${flag(sendAfter)} scheme=${token(scheme)}"

    /** 智能整理（模型版）替换一行；超时没产出时 [outChars] 记 -1。 */
    fun smartTidyReplaceLine(
        elapsedMs: Long,
        inChars: Int,
        outChars: Int,
        timeout: Boolean,
        cancelledByTyping: Boolean,
    ): String = "smart_tidy_replace elapsed_ms=$elapsedMs in_chars=$inChars out_chars=$outChars " +
        "timeout=${flag(timeout)} cancelled_by_typing=${flag(cancelledByTyping)}"

    /** 整句/停顿后再认一遍一行；字数是有效字数（不算标点空格，见 LocalSpeechSession.spokenUnits）。 */
    fun finalRerecognizeLine(keptLonger: Boolean, prevChars: Int, newChars: Int): String =
        "final_rerecognize kept_longer=${flag(keptLonger)} prev_chars=$prevChars new_chars=$newChars"

    /** 听写中可能被打断的点一行；[detail] 只放数字/枚举，不放文字。 */
    fun dictationInterruptLine(kind: DictationInterruptKind, detail: String): String =
        "dictation_interrupt kind=${kind.wire} ${detail.trim().replace(Regex("\\s+"), " ")}"

    /**
     * 再认一遍的新结果比上一遍短一半以上（严格小于一半；正好一半不算）时保留较长那份。
     * [minPrevChars]：停顿段级传 4——上一遍不到 4 个字时照旧听第二遍，
     * 噪音里流式模型冒出的一两个字仍能被第二遍清掉（NoisySecondPassTest 的既有行为）；
     * 整句重识别传 1，整句字数再少也不被更短的新结果覆盖。
     */
    fun finalRerecognizeKeepsLonger(prevChars: Int, newChars: Int, minPrevChars: Int = 1): Boolean =
        prevChars >= minPrevChars && prevChars > 0 && newChars * 2 < prevChars

    /** 识别方案名：预览模型+定稿模型，如 Paraformer+SenseVoice、Paraformer+X-ASR、SenseVoice。 */
    fun schemeName(previewModelId: String?, finalizerModelId: String?): String {
        fun name(id: String?): String? = when (id) {
            null -> null
            SpeechModelCatalog.PARAFORMER -> "Paraformer"
            SpeechModelCatalog.SENSEVOICE -> "SenseVoice"
            SpeechModelCatalog.XASR -> "X-ASR"
            SpeechModelCatalog.ZIPFORMER -> "Zipformer"
            SpeechModelCatalog.ZIPFORMER_JA, SpeechModelCatalog.ZIPFORMER_JA_INT8 -> "Zipformer-ja"
            else -> token(id)
        }
        val preview = name(previewModelId)
        val finalizer = name(finalizerModelId)
        return when {
            preview == null -> finalizer ?: "unknown"
            finalizer == null || finalizer == preview -> preview
            else -> "$preview+$finalizer"
        }
    }

    /**
     * 停顿判定参数串（无空格）。数值口径与 SherpaSpeechEngine / LocalSpeechSession /
     * SpeechSegmenter 现行公式一致，改那边的公式时这里要同步：
     * - minimumPauseMs：日语 1000，流式 1000，非流式 600；
     * - maxSegmentMs：日语 20000，整句定稿流式 28000，其余有第二遍或非流式 6000、纯流式 12000；
     * - energy：非日语非 Paraformer 才用能量停顿；reset：Paraformer 停顿后重置检测器；
     * - adaptive：段内自适应停顿门槛 256/384/600 ms（SpeechSegmenter.frame），实际门槛取它与
     *   minimumPauseMs 的较大者，段级日志另记当次 threshold_ms。
     */
    fun pauseParams(
        japanese: Boolean,
        paraformer: Boolean,
        streaming: Boolean,
        hasRefinement: Boolean,
        wholeSentenceActive: Boolean,
    ): String {
        val minimumPauseMs = if (japanese || streaming) 1000 else 600
        val maxSegmentMs = when {
            japanese -> 20000
            wholeSentenceActive && streaming -> WHOLE_SENTENCE_MAX_SEGMENT_MS
            hasRefinement || !streaming -> 6000
            else -> 12000
        }
        val energy = !japanese && !paraformer
        return "min_pause_ms=$minimumPauseMs;max_segment_ms=$maxSegmentMs;" +
            "energy=${flag(energy)};reset=${flag(paraformer)};adaptive_ms=256/384/600"
    }
}
