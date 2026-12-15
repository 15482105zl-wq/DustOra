package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置清新薄荷门禁：模板色值不漂移，深色行字必须是白字，
 * 小字（primary、onSurfaceVariant）对底和卡都够 4.5。
 */
class SettingsMintThemeTest {
    @Test fun lightMintMatchesTemplate() {
        val scheme = settingsMintColorScheme(dark = false)
        assertEquals(Color(0xFFE6F4EC), scheme.background)
        assertEquals(Color.White, scheme.surface)
        assertEquals(Color(0xFF123B2A), scheme.onSurface)
        assertEquals(Color(0xFF2FBF8F), scheme.tertiary)
        assertTrue(contrastRatio(scheme.primary, scheme.background) >= 4.5f)
        assertTrue(contrastRatio(scheme.primary, scheme.surface) >= 4.5f)
        assertTrue(contrastRatio(scheme.onSurfaceVariant, scheme.background) >= 4.5f)
        assertTrue(contrastRatio(scheme.onPrimary, scheme.primary) >= 4.5f)
    }

    @Test fun darkMintRowTextIsWhite() {
        val scheme = settingsMintColorScheme(dark = true)
        assertEquals(Color(0xFF0B1F18), scheme.background)
        assertEquals(Color(0xFF123128), scheme.surfaceContainerHigh)
        assertEquals(Color.White, scheme.onSurface)
        assertEquals(Color.White, scheme.onBackground)
        assertEquals(Color(0xFF2FBF8F), scheme.primary)
        assertTrue(contrastRatio(scheme.onSurface, scheme.surfaceContainerHigh) >= 4.5f)
        assertTrue(contrastRatio(scheme.onSurfaceVariant, scheme.surfaceContainerHigh) >= 4.5f)
        assertTrue(contrastRatio(scheme.primary, scheme.surfaceContainerHigh) >= 4.5f)
        assertTrue(contrastRatio(scheme.onPrimary, scheme.primary) >= 4.5f)
    }
}
