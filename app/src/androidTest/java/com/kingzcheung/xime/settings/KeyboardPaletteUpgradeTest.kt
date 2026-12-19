package com.kingzcheung.xime.settings

import android.content.ContextWrapper
import androidx.compose.ui.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.SharedPreferencesTestRule
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Rule
import java.io.File

class KeyboardPaletteUpgradeTest {
    @get:Rule val preferences = SharedPreferencesTestRule()
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(base.cacheDir, "palette-upgrade-test")
    private val context = object : ContextWrapper(base) {
        override fun getFilesDir(): File = folder
        override fun getSharedPreferences(name: String, mode: Int) = preferences.getSharedPreferences()
    }
    @Before fun before() { File(folder, "rime").mkdirs() }
    @After fun after() {
        File(folder, "rime/xime.yaml").delete()
        File(folder, "rime/xime.custom.yaml").delete()
        KeysConfigHelper.loadConfig(base)
        KeyboardThemes.reload(base)
    }

    @Test fun removedLavenderInOldDeployedConfigDoesNotReturn() {
        // 薰衣草紫已不在皮肤列表里（只留 pure_black/ios/dustan_glow），旧部署配置带它也不回来，
        // 旧 id 回落默认黑白的完整调色板。
        File(folder, "rime/xime.yaml").writeText("""
            color_schemes:
              lavender_purple:
                keyboard_background: {type: solid, color_dark: 0xFF1E1838}
        """.trimIndent())
        KeysConfigHelper.loadConfig(context)
        KeyboardThemes.reload(context)
        assertEquals(listOf("pure_black", "ios", "dustan_glow"), KeyboardThemes.themes.map { it.id })
        val theme = KeyboardThemes.getThemeById("lavender_purple")
        assertEquals("pure_black", theme.id)
        assertEquals(Color.Black, theme.keyboardBgDark)
        assertEquals(Color(0xFF1C1C1E), theme.keyBgDark)
        assertEquals(1f, theme.keyBgDark.alpha, 0f)
    }

    @Test fun explicitCustomPaletteStillWinsOverPackagedDefaultsForRetainedTheme() {
        File(folder, "rime/xime.custom.yaml").writeText("""
            color_schemes:
              ios:
                keyboard_background: {type: solid, color_dark: 0xFF102030}
                key_background: {type: solid, color_dark: 0xFF304050}
        """.trimIndent())
        KeysConfigHelper.loadConfig(context)
        KeyboardThemes.reload(context)
        val theme = KeyboardThemes.getThemeById("ios")
        assertEquals(Color(0xFF102030), theme.keyboardBgDark)
        assertEquals(Color(0xFF304050), theme.keyBgDark)
    }
    @Test fun removedThemeCannotReturnFromOldDeployedConfig() {
        File(folder, "rime/xime.custom.yaml").writeText("""
            color_schemes:
              858AdvanceColor:
                name: "858AdvanceColor"
                primary_color: 0xC3CDDF
        """.trimIndent())
        KeysConfigHelper.loadConfig(context)
        KeyboardThemes.reload(context)
        assertFalse(KeyboardThemes.themes.any { it.id == "858AdvanceColor" })
        assertEquals("pure_black", KeyboardThemes.getThemeById("858AdvanceColor").id)
    }

    @Test fun customEnterColorOverridesOnlyEnterRole() {
        KeysConfigHelper.loadConfig(context)
        KeyboardThemes.reload(context)
        val before = KeyboardThemes.getSpecialKeyColor("pure_black", true)
        File(folder, "rime/xime.custom.yaml").writeText("""
            color_schemes:
              pure_black:
                enter_key_bg_color_dark: 0xFF112233
        """.trimIndent())
        KeysConfigHelper.loadConfig(context)
        KeyboardThemes.reload(context)
        assertEquals(Color(0xFF112233), KeyboardThemes.getEnterKeyColor("pure_black", true))
        assertEquals(before, KeyboardThemes.getSpecialKeyColor("pure_black", true))
    }

    @Test fun customPaletteForRetainedThemeStaysIndependentFromPureBlackAndFrostedSwitch() {
        File(folder, "rime/xime.custom.yaml").writeText("""
            color_schemes:
              transparent_glass:
                keyboard_background: {type: solid, color_dark: 0xFF123456}
                key_background: {type: solid, color_dark: 0xFF345678}
              ios:
                keyboard_background: {type: solid, color_dark: 0xFF123456}
                key_background: {type: solid, color_dark: 0xFF345678}
              pure_black:
                keyboard_background: {type: solid, color_dark: 0xFF010203}
        """.trimIndent())
        KeysConfigHelper.loadConfig(context)
        KeyboardThemes.reload(context)
        // 已砍的 transparent_glass 自定义条目不进皮肤列表，旧 id 回落默认黑白。
        assertFalse(KeyboardThemes.themes.any { it.id == "transparent_glass" })
        assertEquals("pure_black", KeyboardThemes.getThemeById("transparent_glass").id)
        preferences.getSharedPreferences().edit().putString("keyboard_theme", "ios").commit()
        assertEquals("ios", SettingsPreferences.getKeyboardTheme(context))
        assertFalse(FrostedGlassPreferences.read(context, true).enabled)
        assertTrue(KeyboardThemes.themes.any { it.id == "ios" })
        assertEquals(Color(0xFF123456), KeyboardThemes.getKeyboardBackgroundColor("ios", true))
        assertEquals(Color(0xFF345678), KeyboardThemes.getKeyBgColorOverride("ios", true))
        assertEquals(Color(0xFF010203), KeyboardThemes.getKeyboardBackgroundColor("pure_black", true))
        FrostedGlassPreferences.save(context, FrostedGlassConfig.defaults(true, false), true)
        SettingsPreferences.setKeyboardTheme(context, "ios")
        assertFalse(FrostedGlassPreferences.read(context, true).enabled)
        assertEquals("ios", SettingsPreferences.getKeyboardTheme(context))
    }
}
