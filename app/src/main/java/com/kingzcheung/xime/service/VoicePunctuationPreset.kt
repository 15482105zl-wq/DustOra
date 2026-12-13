package com.kingzcheung.xime.service

/**
 * 语音标点的六个开关（设置页「语音标点」）：自动加标点、逐项保留哪类标点、停顿处加空格。
 * 存储仍是 SettingsPreferences 里原有的六个键，这里只把组合抽出来做预设判定，方便单测。
 */
data class VoicePunctuationSwitches(
    val autoPunctuation: Boolean,
    val comma: Boolean,
    val period: Boolean,
    val question: Boolean,
    val trailing: Boolean,
    val pauseSpace: Boolean,
)

/**
 * 标点快捷选项（2026-12-13 对照豆包补）：选哪项就把对应组合写进现有开关；
 * 手动改开关后与任何预设对不上，显示「自定义」。
 *
 * 注意现状默认值：自动加标点默认关、停顿处加空格默认开、逐项默认全留（用户习惯，见
 * SettingsPreferences.isSttAutoPunctuation），正好等于「空格代替标点」那一组。所以没动过
 * 设置的用户进来看到选中的是空格代替，行为不变；点「智能添加标点」才打开自动加标点。
 * 若把智能项写成现状默认组合，它和空格代替会是同一组开关，分不出来。
 */
enum class VoicePunctuationPreset(val id: String, val switches: VoicePunctuationSwitches?) {
    SMART("smart", VoicePunctuationSwitches(
        autoPunctuation = true, comma = true, period = true, question = true,
        trailing = true, pauseSpace = true)),
    SPACE("space", VoicePunctuationSwitches(
        autoPunctuation = false, comma = true, period = true, question = true,
        trailing = true, pauseSpace = true)),
    NO_TRAILING("no-trailing", VoicePunctuationSwitches(
        autoPunctuation = true, comma = true, period = true, question = true,
        trailing = false, pauseSpace = false)),
    CUSTOM("custom", null),
    ;

    companion object {
        /** 当前开关组合对应哪项预设；哪项都对不上就是自定义。 */
        fun of(switches: VoicePunctuationSwitches): VoicePunctuationPreset =
            entries.firstOrNull { it.switches == switches } ?: CUSTOM
    }
}
