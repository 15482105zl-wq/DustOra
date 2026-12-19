package com.kingzcheung.xime.settings

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.ui.theme.DynamicThemes
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test

class ForkThemeDefaultsTest {
    private val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("theme_test_$name", mode)
    }
    @Before fun before() { SettingsPreferences.getPrefsPublic(context).edit().clear().commit() }
    @After fun after() { SettingsPreferences.getPrefsPublic(context).edit().clear().commit() }

    @Test fun freshInstallUsesBlackWhiteFollowSystemWithoutPersonalConfiguration() {
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals("pure_black", SettingsPreferences.getKeyboardTheme(context))
        assertEquals(2, SettingsPreferences.getDarkMode(context))
        assertTrue(SettingsPreferences.shouldShowPressBubble(context))
        assertFalse(com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences.read(context).keyGlowEnabled)
        assertFalse(SettingsPreferences.isVerboseLoggingEnabled(context))
        // 皮肤只留 pure_black/ios/dustan_glow，莫奈取色旧 id 回落默认黑白。
        assertEquals(listOf("pure_black", "ios", "dustan_glow"), KeyboardThemes.themes.map { it.id })
        assertEquals("pure_black", KeyboardThemes.getThemeById("dynamic").id)
        assertFalse(KeyboardThemes.getThemeById("dynamic").isDynamic)
    }
    @Test fun existingPurpleAndLaterUserChoicesPersist() {
        SettingsPreferences.setKeyboardTheme(context, "lavender_purple")
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals("lavender_purple", SettingsPreferences.getKeyboardTheme(context))
        SettingsPreferences.setKeyboardTheme(context, "lavender_purple")
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals("lavender_purple", SettingsPreferences.getKeyboardTheme(context))
    }
    @Test fun unrelatedCustomThemeAndDarkModeRemainIntact() {
        SettingsPreferences.setKeyboardTheme(context, "user_blue")
        SettingsPreferences.setDarkMode(context, 0)
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals("user_blue", SettingsPreferences.getKeyboardTheme(context))
        assertEquals(0, SettingsPreferences.getDarkMode(context))
    }
    @Test fun olderAndroidFallbackRetainsDynamicEntryWithoutPurple() {
        val fallback = DynamicThemes.fallback()
        assertEquals("dynamic", fallback.id)
        assertFalse(fallback.isDynamic)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF191C22), fallback.keyboardBgDark)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF495A7D), fallback.specialKeyDark)
    }
    @Test fun existingDynamicThemeChoiceFollowsDynamicSupportFallback() {
        // 莫奈取色已不在皮肤列表里：不支持动态取色的系统上旧 dynamic 选择回落默认黑白，
        // 支持的系统上存的选择不被新装默认覆盖（渲染时回落黑白）。
        val expected = if (DynamicThemes.isSupported()) "dynamic" else "pure_black"
        SettingsPreferences.setKeyboardTheme(context, "dynamic")
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals(expected, SettingsPreferences.getKeyboardTheme(context))
        SettingsPreferences.setKeyboardTheme(context, "dynamic")
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals(expected, SettingsPreferences.getKeyboardTheme(context))
    }

}
