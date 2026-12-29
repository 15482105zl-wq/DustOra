package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.model.TrustLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginEntryHintTest {
    @Test fun hintNamesWhereTheButtonIs() {
        assertEquals("入口：键盘菜单 › AI 改写", pluginEntryHintText("AI 改写", "menu"))
        assertEquals("入口：键盘工具栏 › AI 改写", pluginEntryHintText("AI 改写", "toolbar"))
        assertEquals("入口：键盘菜单 › 排列，把「AI 改写」拖进工具栏或菜单", pluginEntryHintText("AI 改写", "unused"))
        assertEquals("入口：打开开关后，按钮回到键盘菜单 › AI 改写", pluginEntryHintText("AI 改写", null))
    }

    @Test fun toolPluginsCanBeToggledFromTheirOwnPageOfficialOrNot() {
        fun info(type: String, source: PluginSource, trust: TrustLevel) = PluginInfo(
            id = "p", name = "P", iconResId = 0, versionCode = 1, versionName = "1",
            path = "", description = "", type = type, source = source, trustLevel = trust,
        )
        // 非官方工具插件在自己那页也有开关，打开时弹确认（needsEnableConfirm）。
        val fileTool = info("tool", PluginSource.FILE, TrustLevel.THIRD_PARTY)
        assertTrue(canEnableFromSettings(fileTool))
        assertTrue(fileTool.needsEnableConfirm(turningOn = true))
        assertTrue(canEnableFromSettings(info("tool", PluginSource.REMOTE, TrustLevel.TRUSTED)))
        assertFalse(canEnableFromSettings(info("emoji", PluginSource.FILE, TrustLevel.THIRD_PARTY)))
        // 备份类没有别处可启用，详情页给开关（86）。
        assertTrue(canEnableFromSettings(info("backup", PluginSource.REMOTE, TrustLevel.THIRD_PARTY)))
    }

    @Test fun uninstallDeletesNetworkAuthKeys() {
        assertEquals(
            listOf("plugin_net_auth_com.example.p", "plugin_net_pending_com.example.p"),
            com.kingzcheung.xime.settings.SettingsPreferences.pluginNetworkAuthKeys("com.example.p"),
        )
    }
}
