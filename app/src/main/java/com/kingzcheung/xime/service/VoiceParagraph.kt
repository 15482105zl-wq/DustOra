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
 * 把识别的各段文字拼成整句：段与段之间默认一个空格，长停顿记下的段边界改用换行。
 *
 * [paragraphBreaks] 的坐标是段序号（停顿前已见的段数）：坐标为 1 表示换行插在第 1 段
 * 和第 2 段之间。按段边界记、不按字符位置记：定稿比临时结果短（口水词去除、纠错等）
 * 时换行仍落在段与段之间，不会跑到某一段中间或超出文字范围被丢掉。
 * 空段跳过，边界落在空段前后的照样插在相邻两段之间；单段结果没有段边界，不插。
 */
fun joinVoiceSegments(texts: List<String>, paragraphBreaks: List<Pair<Int, String>>): String {
    val breakByBoundary = paragraphBreaks.toMap()
    return buildString {
        var previousIndex = -1
        texts.forEachIndexed { index, text ->
            if (text.isEmpty()) return@forEachIndexed
            if (previousIndex >= 0) {
                // 边界坐标在上一段之后、这一段之前（含被跳过的空段）都算这一处段间。
                val paragraphBreak = (previousIndex + 1..index)
                    .lastOrNull { it in breakByBoundary }?.let { breakByBoundary[it] }
                append(paragraphBreak ?: " ")
            }
            append(text)
            previousIndex = index
        }
    }
}

/**
 * 从录音振幅估停顿时长：振幅是每块音频的峰值（0～1）。高于说话阈值算在说话，
 * 低于安静阈值算安静，中间保持原状态（迟滞，免得一句话中间的轻音被当成停顿）。
 * 安静持续一段时间后重新开口时，返回这段安静的时长（毫秒）；其余时候返回 null。
 * 还没说过话之前的安静不算（段首不分段）。
 *
 * 阈值随环境底噪自适应（2026-12-14 Cloud 检查）：最近 5 秒已见帧的最低振幅当底噪，
 * quiet = max([quietLevel]（默认 0.015）, 底噪×1.5)，speech = quiet×2。吵一点的环境
 * （底噪 0.02）里固定 0.015 的安静阈值永远达不到、停顿判不出来，自适应后 quiet=0.03
 * 就能判。当前帧不参与自身判定（先用已见帧估底噪再判这一帧），免得第一帧说话声
 * 把自己当底噪、阈值抬到自己头上判不出开口。
 */
class VoiceSilenceTracker(
    private val speechLevel: Float = 0.03f,
    private val quietLevel: Float = 0.015f,
) {
    private var heardSpeech = false
    private var silenceStartMs: Long? = null

    /** 最近 5 秒已见帧（时刻 to 振幅），估底噪用；振幅约每 100ms 一帧，最多约 50 条。 */
    private val recentLevels = ArrayDeque<Pair<Long, Float>>()

    fun reset() {
        heardSpeech = false
        silenceStartMs = null
        recentLevels.clear()
    }

    fun onAmplitude(level: Float, nowMs: Long): Long? {
        while (recentLevels.isNotEmpty() && nowMs - recentLevels.first().first > NOISE_WINDOW_MS) {
            recentLevels.removeFirst()
        }
        val noiseFloor = recentLevels.minOfOrNull { it.second }
        val quiet = if (noiseFloor == null) quietLevel else maxOf(quietLevel, noiseFloor * 1.5f)
        // 没估到底噪时用构造给的说话阈值（默认正好是 quietLevel×2）；估到了按 quiet×2，
        // 但不低于构造阈值，免得底噪极低时把轻音误判成开口。
        val speech = if (noiseFloor == null) speechLevel else maxOf(speechLevel, quiet * 2f)
        recentLevels.addLast(nowMs to level)
        if (level >= speech) {
            val start = silenceStartMs
            silenceStartMs = null
            val wasHeard = heardSpeech
            heardSpeech = true
            return if (wasHeard && start != null) nowMs - start else null
        }
        if (level < quiet && heardSpeech && silenceStartMs == null) {
            silenceStartMs = nowMs
        }
        return null
    }

    private companion object {
        const val NOISE_WINDOW_MS = 5_000L
    }
}
