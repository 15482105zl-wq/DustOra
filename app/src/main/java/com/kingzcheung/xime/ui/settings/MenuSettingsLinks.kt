package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.keyboard.ToolbarButtonItem

/**
 * 键盘菜单长按打开的设置项，写设置搜索索引里的标题：跳转、定位和高亮与搜索点开同一条路。
 * 纯动作（编辑、翻译、扫码）、临时状态（全角/半角、无痕、假名提示只在菜单里开关，设置页没有对应行）、
 * 设置入口本身，以及表情、符号面板没有可设的东西，不在这里，长按不响应。
 */
internal val MenuSettingsTitles: Map<ToolbarButton, String> = mapOf(
    ToolbarButton.SCHEMA to "语言与方案",
    ToolbarButton.CLIPBOARD to "剪贴板面板",
    ToolbarButton.PHRASES to "剪贴板面板",
    ToolbarButton.FLOAT to "键盘尺寸与位置",
    ToolbarButton.FLOATING to "键盘尺寸与位置",
    ToolbarButton.ARRANGE to "工具栏与菜单排列",
    ToolbarButton.HANDWRITING_LOOKUP to "手写",
    ToolbarButton.VOICE to "语音转文本",
    ToolbarButton.CAPTION to "字幕",
    ToolbarButton.TRANSCRIBE to "录音转文字",
    ToolbarButton.SOUND to "按键反馈",
    ToolbarButton.GLASS to "玻璃效果",
    ToolbarButton.DAY_NIGHT to "深浅色",
    ToolbarButton.TRADITIONAL to "简繁",
    ToolbarButton.T9_FLICK to "拂动选字母",
    ToolbarButton.FLICK_DISC to "拂动时显示方向圆盘",
    ToolbarButton.FEEDBACK_LOG to "反馈给GitHub问题",
    // HELP 点开也是问题反馈页（KeyboardView.kt），长按同去。
    ToolbarButton.HELP to "反馈给GitHub问题",
    ToolbarButton.SMART_TIDY to "智能整理",
    // 合并 1.16.12 补回的入口：单手在键盘尺寸页，滑行/14 键滑选在「键上滑动」那几行。
    ToolbarButton.ONE_HANDED to "键盘尺寸与位置",
    ToolbarButton.GLIDE to "中文字母键盘滑动",
    ToolbarButton.FOURTEEN_SWIPE to "合并键键盘滑动",
)

/** [item] 长按要去的设置；插件按钮去这个插件的那一页（[pluginPageRoute]）。没有对应设置时为 null。 */
internal fun menuSettingsEntry(item: ToolbarButtonItem): SettingsSearchEntry? = when (item) {
    is ToolbarButtonItem.Builtin ->
        MenuSettingsTitles[item.button]?.let { label -> SettingsSearchIndex.firstOrNull { it.title == label } }
    is ToolbarButtonItem.Plugin -> SettingsSearchEntry(item.label, "", pluginPageRoute(item.pluginId), anchor = null)
    is ToolbarButtonItem.Blank -> null
}
