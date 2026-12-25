package com.kingzcheung.xime.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeIconColorsTest {
    @Test fun everyOfferedThemeHasAnIconColour() {
        val offered = listOf(PureBlackTheme.ID, "ios", "dustan_glow", "dustan_liquid_glass", "dustan_aurora", "dustan_ink")
        offered.forEach { assertTrue(it, ThemeIconColors.forTheme(it) in ThemeIconColors.ids) }
        // Each colourful theme gets its own colour; only the two neutral themes share one.
        assertEquals(offered.size, offered.map(ThemeIconColors::forTheme).toSet().size)
    }

    @Test fun neutralAndUnknownThemes() {
        assertEquals("mono", ThemeIconColors.forTheme(PureBlackTheme.ID))
        assertEquals("mono", ThemeIconColors.forTheme(TransparentGlassTheme.ID))
        assertEquals("lavender", ThemeIconColors.forTheme("no_such_theme"))
    }
}
