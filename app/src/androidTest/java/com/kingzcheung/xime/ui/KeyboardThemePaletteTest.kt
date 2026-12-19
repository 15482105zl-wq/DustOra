package com.kingzcheung.xime.ui

import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.ui.theme.DynamicThemes
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.PureBlackTheme
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class KeyboardThemePaletteTest {
    @Before fun reload() {
        KeyboardThemes.reload(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @Test fun fixedThemeUsesItsCompletePaletteInsteadOfOldGlobalDefaults() {
        val theme = KeyboardThemes.getThemeById(PureBlackTheme.ID)
        assertEquals(PureBlackTheme.ID, theme.id)
        assertFalse(theme.isDynamic)
        for (dark in listOf(false, true)) {
            assertEquals(KeyboardThemes.getKeyBackgroundColor(theme.id, dark), KeyboardThemes.getKeyBgColorOverride(theme.id, dark))
            assertEquals(KeyboardThemes.getKeyTextColor(theme.id, dark), KeyboardThemes.getKeyTextColorOverride(theme.id, dark))
            assertEquals(KeyboardThemes.getCandidateTextColor(theme.id, dark), KeyboardThemes.getCandidateTextColorOverride(theme.id, dark))
        }
    }

    @Test fun catalogueKeepsThreeSkinsAndRemovedThemesFallBackToPureBlack() {
        // 精简版皮肤只留 pure_black/ios/dustan_glow；已砍色系（樱花粉黛、柔和蓝、薰衣草紫、
        // 海洋蔚蓝、iOS 渐变）定义保留但不进列表，旧 id 一律回落默认黑白。
        assertEquals(listOf("pure_black", "ios", "dustan_glow"), KeyboardThemes.themes.map { it.id })
        for (id in listOf("sakura_pink", "soft_blue", "lavender_purple", "ocean_blue", "transparent_glass")) {
            assertEquals(id, PureBlackTheme.ID, KeyboardThemes.getThemeById(id).id)
        }
    }

    @Test fun removedDynamicThemeFallsBackToPureBlack() {
        // 莫奈取色不再进皮肤列表，旧 dynamic 选择回落默认黑白。
        val theme = KeyboardThemes.getThemeById(DynamicThemes.THEME_ID)
        assertEquals(PureBlackTheme.ID, theme.id)
        assertEquals(KeyboardThemes.getThemeById(PureBlackTheme.ID).name, theme.name)
        assertFalse(theme.isDynamic)
        assertTrue(KeyboardThemes.themes.none { it.isDynamic })
    }
}
