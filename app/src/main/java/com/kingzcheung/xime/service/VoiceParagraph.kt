package com.kingzcheung.xime.service

/** 分段方式（语音转文本页「分段方式」，2026-12-13 对照豆包补）。 */
enum class VoiceParagraphMode(val id: String) {
    NONE("none"),
    NEWLINE("newline"),
    BLANK_LINE("blank-line"),
    ;

    companion object {
        fun fromId(id: String?): VoiceParagraphMode = entries.firstOrNull { it.id == id } ?: NONE
    }
}

/**
 * 一次连续语音里段与段之间要不要插换行、插几个。
 *
 * 停顿时长信号：后端 VAD 切段的真实停顿没有传到上屏层（段文字在后端就拼成一整段了），
 * 这里用录音振幅的静音时长近似（见 [VoiceSilenceTracker]），阈值 1.5～4 秒、默认 2.5 秒。
 * 目标输入框不是多行时不插（单行框里换行多半是发送或被吞）；段首（前面还没字）不插。
 * 换行由调用方用 commitText 写进去，不走发送动作。
 */
fun voiceParagraphBreak(
    mode: VoiceParagraphMode,
    pauseMs: Long,
    thresholdMs: Long,
    multiline: Boolean,
    hasPreviousText: Boolean,
): String = when {
    mode == VoiceParagraphMode.NONE -> ""
    !multiline || !hasPreviousText -> ""
    pauseMs < thresholdMs -> ""
    mode == VoiceParagraphMode.BLANK_LINE -> "\n\n"
    else -> "\n"
}

/**
 * 从录音振幅估停顿时长：振幅是每块音频的峰值（0～1）。高于 [speechLevel] 算在说话，
 * 低于 [quietLevel] 算安静，中间保持原状态（迟滞，免得一句话中间的轻音被当成停顿）。
 * 安静持续一段时间后重新开口时，返回这段安静的时长（毫秒）；其余时候返回 null。
 * 还没说过话之前的安静不算（段首不分段）。
 */
class VoiceSilenceTracker(
    private val speechLevel: Float = 0.03f,
    private val quietLevel: Float = 0.015f,
) {
    private var heardSpeech = false
    private var silenceStartMs: Long? = null

    fun reset() {
        heardSpeech = false
        silenceStartMs = null
    }

    fun onAmplitude(level: Float, nowMs: Long): Long? {
        if (level >= speechLevel) {
            val start = silenceStartMs
            silenceStartMs = null
            val wasHeard = heardSpeech
            heardSpeech = true
            return if (wasHeard && start != null) nowMs - start else null
        }
        if (level < quietLevel && heardSpeech && silenceStartMs == null) {
            silenceStartMs = nowMs
        }
        return null
    }
}
