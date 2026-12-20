package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.speech.SpeechModelCatalog

/**
 * 新用户傻瓜选项（2.0.27）：推荐 / 边说边出字 / 说完再出字，不用懂模型名。
 * 专业模型组合列表收进语音转文本页「高级」里，老用户功能不丢。
 * 这里只管选择与手动组合的对应、缺哪个模型，界面在语音页与快速设置。
 */
internal enum class VoiceSimpleChoice(val title: String, val subtitle: String) {
    RECOMMENDED("推荐", "不用想，自动选最合适的：边说边出字，停顿后纠错带标点。模型都下好约 454 MB"),
    STREAMING("边说边出字", "说话时文字立刻出来，最快；停顿后自动纠错。约需 226 MB 起"),
    WHOLE("说完再出字", "说完整句才出字，带标点，最准，就是慢一点。约需 136 MB"),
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
    VoiceSimpleChoice.STREAMING -> when {
        SpeechModelCatalog.SENSEVOICE in ready -> "paraformer:sensevoice"
        SpeechModelCatalog.XASR in ready -> "paraformer:xasr"
        else -> "paraformer:"
    }
    VoiceSimpleChoice.WHOLE -> if (SpeechModelCatalog.XASR in ready) ":xasr" else ":sensevoice"
}

/** 选这一项还缺哪个模型（已下载集合里没有的）；缺了界面提示去下载，下完回来再点。 */
internal fun voiceSimpleMissing(choice: VoiceSimpleChoice, ready: Set<String>): List<String> = when (choice) {
    // 推荐：有任何一个能用的语音模型就能自动安排；一个都没有先推荐下 X-ASR（小、带标点）。
    VoiceSimpleChoice.RECOMMENDED ->
        if (ready.any { it in setOf(SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.XASR) })
            emptyList() else listOf(SpeechModelCatalog.XASR)
    // 边说边出字：Paraformer 是必需的，SenseVoice 纠错没下也不挡用。
    VoiceSimpleChoice.STREAMING ->
        listOf(SpeechModelCatalog.PARAFORMER).filter { it !in ready }
    VoiceSimpleChoice.WHOLE ->
        if (SpeechModelCatalog.XASR in ready || SpeechModelCatalog.SENSEVOICE in ready) emptyList()
        else listOf(SpeechModelCatalog.XASR)
}
