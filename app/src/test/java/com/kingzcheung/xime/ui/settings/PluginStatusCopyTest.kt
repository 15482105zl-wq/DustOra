package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.plugin.core.model.PluginCategory
import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 86、88、89、90、91、93 的纯函数状态与文案。 */
class PluginStatusCopyTest {

    @Test fun singleChoiceStatusIsTruthful() {
        fun status(category: PluginCategory, selected: Boolean = false, enabled: Boolean = false,
            syncOn: Boolean = false, compatible: Boolean = true, contactsUnauthorized: Boolean = false) =
            pluginListStatusText(category, selected, enabled, syncOn, compatible, contactsUnauthorized)

        assertEquals("在线语音已移除，未使用", status(PluginCategory.ASR))
        assertEquals("未使用", status(PluginCategory.CLIPBOARD_SYNC))
        assertEquals("已选用但未启用", status(PluginCategory.CLIPBOARD_SYNC, selected = true))
        assertEquals("已选用，剪贴板同步关着",
            status(PluginCategory.CLIPBOARD_SYNC, selected = true, enabled = true))
        assertEquals("当前使用中",
            status(PluginCategory.CLIPBOARD_SYNC, selected = true, enabled = true, syncOn = true))
        assertEquals("已启用", status(PluginCategory.BACKUP, enabled = true))
        assertEquals("未启用", status(PluginCategory.BACKUP))
        assertEquals("未启用", status(PluginCategory.TOOL, enabled = true, contactsUnauthorized = true))
        assertEquals("与主应用版本不兼容", status(PluginCategory.TOOL, enabled = true, compatible = false))
    }

    @Test fun detailSwitchMatchesListForIncompatibleAndContacts() {
        val incompatible = pluginEnableSwitchState(true, hostCompatible = false,
            contactsPlugin = false, hasContactsPermission = true, hostRange = "2.0.0 - 2.1.0")
        assertFalse(incompatible.checked)
        assertTrue(incompatible.lockMessage!!.contains("不兼容"))
        assertTrue(incompatible.lockMessage!!.contains("2.0.0 - 2.1.0"))

        val revoked = pluginEnableSwitchState(true, hostCompatible = true,
            contactsPlugin = true, hasContactsPermission = false)
        assertFalse(revoked.checked)
        assertTrue(revoked.lockMessage!!.contains("通讯录权限已被收回"))

        val normal = pluginEnableSwitchState(true, hostCompatible = true,
            contactsPlugin = true, hasContactsPermission = true)
        assertTrue(normal.checked)
        assertEquals(null, normal.lockMessage)
    }

    @Test fun marketInstallNoteByType() {
        assertTrue(marketPluginInstallNote("com.kingzcheung.xime.plugin.contacts", "tool")
            .contains("不在键盘菜单里"))
        assertTrue(marketPluginInstallNote("x", "clipboard_sync").contains("剪贴板同步"))
        assertTrue(marketPluginInstallNote("x", "backup").contains("打开启用开关"))
        assertTrue(marketPluginInstallNote("x", "speech").contains("已移除"))
        assertTrue(marketPluginInstallNote("x", "tool").contains("键盘菜单"))
    }

    @Test fun removedButtonsRestoreOnlyWhenNowhere() {
        assertEquals(listOf("a:open"), SettingsPreferences.pluginButtonsToRestore(
            listOf("a:open", "b:open", "c:open", ""),
            toolbar = listOf("b:open"), menu = listOf("settings"), bottom = listOf("c:open")))
        assertEquals(emptyList<String>(), SettingsPreferences.pluginButtonsToRestore(
            listOf("b:open"), toolbar = listOf("b:open"), menu = emptyList(), bottom = emptyList()))
    }

    @Test fun errorStackEllipsisOnlyWhenTruncated() {
        assertEquals("short", pluginErrorStackText("short"))
        assertEquals("x".repeat(200), pluginErrorStackText("x".repeat(200)))
        assertEquals("x".repeat(200) + "...", pluginErrorStackText("x".repeat(201)))
    }
}
