package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.speech.SpeechModelCatalog

/**
 * 新用户傻瓜选项（2.0.27）：推荐 / 边说边出字 / 说完再出字，不用懂模型名。
 * 专业模型组合列表收进语音转文本页「高级」里，老用户功能不丢。
 * 这里只管选择与手动组合的对应、缺哪个模型，界面在语音页与快速设置。
 */
internal enum class VoiceSimpleChoice(val title: String, val subtitle: String) {
    RECOMMENDED("推荐", "自动按已下载的模型挑最准的。没下载任何模型时先下 X-ASR（约 136 MB，只能说完再出字）；下载 Paraformer（约 226 MB）才有边说边出字"),
    STREAMING("边说边出字", "说话时文字立刻出来。需要 Paraformer（约 226 MB）；有 X-ASR 或 SenseVoice 时停顿后纠错带标点"),
    WHOLE("说完再出字", "说完整句才出字，带标点，最准。需要 X-ASR（约 136 MB）或 SenseVoice（约 228 MB）"),
}

/** 现在的手动组合对应哪个傻瓜选项；专业组合（Zipformer 等）返回 null，三项都不选。 */
internal fun voiceSimpleOf(manual: String?): VoiceSimpleChoice? = when (manual) {
    null -> VoiceSimpleChoice.RECOMMENDED
    "paraformer:sensevoice", "paraformer:", "paraformer:xasr", "paraformer:sensevoice,xasr" ->
        VoiceSimpleChoice.STREAMING
    ":xasr", ":sensevoice" -> VoiceSimpleChoice.WHOLE
    else -> null
}

/** 选这一项落到哪个手动组合；推荐 = 回到自动（null）。说完再出字优先 X-ASR（小、带标点）。 */
internal fun voiceSimpleManual(choice: VoiceSimpleChoice, ready: Set<String>): String? = when (choice) {
    VoiceSimpleChoice.RECOMMENDED -> null
    // 边说边出字：纠错用已下载的那个（SenseVoice 优先，其次 X-ASR），都没有就只边说边出字。
    // 双下用 paraformer:xasr（和自动口径一致），不再优先 SenseVoice。
    VoiceSimpleChoice.STREAMING -> when {
        SpeechModelCatalog.XASR in ready -> "paraformer:xasr"
        SpeechModelCatalog.SENSEVOICE in ready -> "paraformer:sensevoice"
        else -> "paraformer:"
    }
    VoiceSimpleChoice.WHOLE -> if (SpeechModelCatalog.XASR in ready) ":xasr" else ":sensevoice"
}

/** 选这一项还缺哪个模型（已下载集合里没有的）；缺了界面提示去下载，下完回来再点。 */
internal fun voiceSimpleMissing(choice: VoiceSimpleChoice, ready: Set<String>): List<String> = when (choice) {
    // 推荐：有任何一个能用的语音模型就能自动安排；一个都没有先推荐下 X-ASR（小、带标点）。
    // 推荐至少要一个定稿模型（X-ASR 或 SenseVoice）；只有 Paraformer 没有纠错标点，缺 X-ASR。
    VoiceSimpleChoice.RECOMMENDED ->
        if (SpeechModelCatalog.XASR in ready || SpeechModelCatalog.SENSEVOICE in ready)
            emptyList() else listOf(SpeechModelCatalog.XASR)
    // 边说边出字：Paraformer 是必需的，SenseVoice 纠错没下也不挡用。
    VoiceSimpleChoice.STREAMING ->
        listOf(SpeechModelCatalog.PARAFORMER).filter { it !in ready }
    VoiceSimpleChoice.WHOLE ->
        if (SpeechModelCatalog.XASR in ready || SpeechModelCatalog.SENSEVOICE in ready) emptyList()
        else listOf(SpeechModelCatalog.XASR)
}
