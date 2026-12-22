package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.speech.VoicePlan

/** 傻瓜选项与选模型逻辑只有一份：speech/VoicePlan.kt，引导页、语音页、状态卡共用。 */
internal typealias VoiceSimpleChoice = com.kingzcheung.xime.speech.VoiceSimpleChoice

internal fun voiceSimpleOf(manual: String?) = VoicePlan.choiceOf(manual)

internal fun voiceSimpleManual(choice: VoiceSimpleChoice, ready: Set<String>, dialect: String? = null,
    japanese: Boolean = false): String? =
    VoicePlan.plan(choice, ready, dialect, japanese).manual

/** 缺哪个必需模型；方言=粤语或日语时三项缺的都是 SenseVoice（与引导页同一口径）。 */
internal fun voiceSimpleMissing(choice: VoiceSimpleChoice, ready: Set<String>, dialect: String? = null,
    japanese: Boolean = false): List<String> =
    VoicePlan.plan(choice, ready, dialect, japanese).missing
