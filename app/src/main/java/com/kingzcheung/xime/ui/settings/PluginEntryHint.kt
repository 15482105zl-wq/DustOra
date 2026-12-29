package com.kingzcheung.xime.ui.settings

import android.content.Context
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 插件页和插件设置页顶上的「入口：键盘菜单 › AI 改写」：下载了插件得知道去哪点（用户 2026-11-02）。
 * 只给在键盘上有按钮的插件；按钮在哪就写哪。
 */
internal fun pluginEntryHint(context: Context, info: PluginInfo?, enabled: Boolean): String? {
    // 字幕插件用内置的「字幕」按钮，manifest 里没有按钮。
    if (info?.id == com.kingzcheung.xime.ui.caption.CaptionPlugin.ID) return pluginEntryHintText("字幕",
        if (enabled) SettingsPreferences.pluginButtonPlace(context, com.kingzcheung.xime.ui.caption.CaptionPlugin.BUTTON_ID) else null)
    if (info?.id == com.kingzcheung.xime.transcribe.TranscribePlugin.ID) return pluginEntryHintText("录音转文字",
        if (enabled) SettingsPreferences.pluginButtonPlace(context, com.kingzcheung.xime.transcribe.TranscribePlugin.BUTTON_ID) else null)
    // 翻译插件用内置的「翻译」按钮，manifest 里没有按钮（同字幕、录音转文字）。
    if (info?.id == TRANSLATE_PLUGIN_ID) return pluginEntryHintText("翻译",
        if (enabled) SettingsPreferences.pluginButtonPlace(context, "translate") else null)
    val button = info?.toolbarButtons?.firstOrNull() ?: return null
    val place = if (enabled) SettingsPreferences.pluginButtonPlace(context, button.id) else null
    return pluginEntryHintText(button.label.ifBlank { info.name }, place)
}

/** [place]：toolbar / menu / bottom / unused；null = 插件没启用。 */
internal fun pluginEntryHintText(label: String, place: String?): String = when (place) {
    null -> "入口：打开开关后，按钮回到键盘菜单 › $label"
    "toolbar" -> "入口：键盘工具栏 › $label"
    "menu" -> "入口：键盘菜单 › $label"
    "bottom" -> "入口：键盘底部按钮 › $label"
    else -> "入口：键盘菜单 › 排列，把「$label」拖进工具栏或菜单"
}

/**
 * 插件设置页顶上的「启用」能直接拨的插件：工具类插件都在这页拨；
 * 非官方的打开时先弹确认（见 PluginConfigFormScreen），和「已安装」里的开关一样。
 */
internal fun canEnableFromSettings(info: PluginInfo): Boolean =
    info.type == "tool" || info.category == com.kingzcheung.xime.plugin.core.model.PluginCategory.BACKUP

/** 插件详情页「启用」开关的显示状态（88、89）：和列表页同一口径。 */
internal data class PluginEnableSwitchState(val checked: Boolean, val lockMessage: String?)

/**
 * 不兼容的插件开关置灰并说明（88）；通讯录插件权限被回收后显示关着，和列表页一致（89），
 * 拨开时走权限申请。兼容且有权限时照常显示启用记录。
 */
internal fun pluginEnableSwitchState(enabled: Boolean, hostCompatible: Boolean,
    contactsPlugin: Boolean, hasContactsPermission: Boolean, hostRange: String = ""): PluginEnableSwitchState = when {
    !hostCompatible -> PluginEnableSwitchState(false,
        "插件和当前版本不兼容，没有加载，不能启用" + if (hostRange.isNotEmpty()) "（要求 $hostRange）" else "。请更新 DustOra。")
    contactsPlugin && enabled && !hasContactsPermission -> PluginEnableSwitchState(false,
        "通讯录权限已被收回，插件现在没在工作。拨开开关重新允许权限")
    else -> PluginEnableSwitchState(enabled, null)
}


/** 打开：加载插件，按钮放进键盘菜单；关掉：卸载。和「已安装」里的开关做同样的事。 */
internal suspend fun setToolPluginEnabled(context: Context, pluginId: String, enabled: Boolean) =
    withContext(Dispatchers.IO) {
        SettingsPreferences.setPluginEnabled(context, pluginId, enabled)
        if (enabled) {
            PluginManager.launchPlugin(pluginId)
            PluginManager.getAllInstallPlugins().find { it.id == pluginId }?.toolbarButtons
                ?.let { buttons -> SettingsPreferences.restorePluginButtons(context, buttons.map { it.id }) }
        } else {
            PluginManager.unloadPlugin(pluginId)
        }
    }

/**
 * 卸载插件：停掉、删文件，再清掉它的开关、按钮、选用、自己的配置和联网授权
 * （「已安装」和插件详情页共用）。共用 AI 接口配置保留，见 SettingsPreferences.forgetUninstalledPlugin。
 */
internal suspend fun uninstallPluginCompletely(context: Context, pluginId: String) = withContext(Dispatchers.IO) {
    val buttons = PluginManager.getAllInstallPlugins().find { it.id == pluginId }?.toolbarButtons.orEmpty().map { it.id }
    PluginManager.unloadPlugin(pluginId)
    PluginManager.installerManager.uninstallPlugin(pluginId)
    SettingsPreferences.forgetUninstalledPlugin(context, pluginId, buttons)
    // 通讯录索引不再跟插件走（精简改版第三轮：只留给隐私过滤），卸载插件不再碰它。
}

/**
 * 一个插件只有一页：能用的进它的设置页（接口、测试、联网、卸载都在那里）；已下架的进详情页，
 * 那里写着功能去了哪里、可以卸载。扩展管理、键盘里长按、面板「设置」、联网被拦都走这里（11-03「界面跳转极其混乱」）。
 */
internal fun pluginPageRoute(pluginId: String): String =
    if (pluginId in com.kingzcheung.xime.settings.XimeIndexSource.RETIRED_PLUGIN_IDS) "plugin_detail/$pluginId"
    else "${SettingsRoutes.PluginSettings}/$pluginId"
