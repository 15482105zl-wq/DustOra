package com.kingzcheung.xime.ui.caption

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 字幕是插件（11-05）且不内置（2.0.68）：没装就收起所有入口、启动不自动装；卸载时按钮一起拿掉。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class CaptionPluginTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before fun clean() {
        SettingsPreferences.getPrefsPublic(app).edit().clear().commit()
        app.getSharedPreferences("caption_mode", 0).edit().clear().commit()
    }

    private fun state(cls: Class<*>) = app.packageManager.getComponentEnabledSetting(ComponentName(app, cls))

    @Test fun `没装字幕插件：入口收起，下拉快捷开关和通话字幕停用`() {
        CaptionPlugin.sync(app)
        assertFalse(CaptionPlugin.isActive(app))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state(CaptionTileService::class.java))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state(CallCaptionService::class.java))
    }

    @Test fun `启动不自动装字幕：用过字幕、工具栏放了字幕，没装入口照样收起`() {
        // 以前「用过字幕就自动装」的迁移已取消（2.0.68 跟上游一样不内置）：
        // 有字幕设置、工具栏放了「字幕」，没装插件时启动也只收起入口，不装回来。
        app.getSharedPreferences("caption_mode", 0).edit().putBoolean("auto_save", true).commit()
        SettingsPreferences.setToolbarButtons(app, listOf("voice", CaptionPlugin.BUTTON_ID))
        kotlinx.coroutines.runBlocking { CaptionPlugin.migrateOnce(app) }
        assertFalse(CaptionPlugin.isActive(app))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state(CaptionTileService::class.java))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state(CallCaptionService::class.java))
    }

    @Test fun `卸载字幕插件：工具栏和菜单里的字幕按钮一起拿掉，再装上时重新放进菜单`() {
        SettingsPreferences.setQuickActions(app, com.kingzcheung.xime.keyboard.QuickActionLayout(listOf("voice", CaptionPlugin.BUTTON_ID),
            listOf("settings", "arrange")))
        SettingsPreferences.placeNewPluginButtons(app, listOf(CaptionPlugin.BUTTON_ID))
        SettingsPreferences.forgetUninstalledPlugin(app, CaptionPlugin.ID, emptyList())
        assertFalse(CaptionPlugin.BUTTON_ID in SettingsPreferences.getToolbarButtons(app))
        assertFalse(CaptionPlugin.BUTTON_ID in SettingsPreferences.getMenuButtons(app))
        assertFalse(CaptionPlugin.isActive(app))
        // 「已放过」的记录也清掉：再装上时放回菜单「排列」前。
        assertTrue(SettingsPreferences.placeNewPluginButtons(app, listOf(CaptionPlugin.BUTTON_ID)))
        val menu = SettingsPreferences.getMenuButtons(app)
        assertEquals(menu.indexOf("arrange") - 1, menu.indexOf(CaptionPlugin.BUTTON_ID))
    }

    @Test fun `别的插件卸载不动字幕按钮`() {
        SettingsPreferences.setQuickActions(app, com.kingzcheung.xime.keyboard.QuickActionLayout(listOf("voice", CaptionPlugin.BUTTON_ID),
            listOf("settings", "arrange")))
        SettingsPreferences.forgetUninstalledPlugin(app, "com.kingzcheung.xime.plugin.translate", listOf("com.kingzcheung.xime.plugin.translate:open"))
        assertTrue(CaptionPlugin.BUTTON_ID in SettingsPreferences.getToolbarButtons(app))
    }
}
