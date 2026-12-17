package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.kingzcheung.xime.ui.keyboard.crispShadowColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 夜光机械照 boss 2026-12-14 点头的模板（2026-12-17 改色）：浅色暖灰机身白键帽浅灰功能键
 * 深青确定键带侧壁，深色黑机身近黑键帽比底亮一档、青夜光键脚。 */
class NightMechThemeTest {
    private val theme = TonalThemes.create().first { it.id == "dustan_glow" }

    private fun contrast(first: Color, second: Color): Float {
        val a = first.luminance()
        val b = second.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }

    @Test fun lightIsGrayBodyWhiteCapsDarkFunctionCyanEnter() {
        assertNull("纯色底，不再用图片背景", theme.keyboardBackground)
        assertTrue("机身是灰的，不是白的", theme.keyboardBgLight.luminance() in 0.55f..0.85f)
        assertEquals(Color.White, theme.keyBgLight)
        assertTrue("白键帽比灰机身亮，分得清",
            theme.keyBgLight.luminance() - theme.keyboardBgLight.luminance() > 0.15f)
        assertEquals("功能键改灰（boss 2026-12-17 改色模板）", Color(0xFFBFC4CA), theme.specialKeyLight)
        assertTrue("确定键是青色", theme.enterKeyLight!!.green > theme.enterKeyLight!!.red + 0.2f &&
            theme.enterKeyLight!!.blue > theme.enterKeyLight!!.green)
        assertTrue(contrast(theme.keyTextColorLight, theme.keyBgLight) >= 4.5f)
        assertTrue(contrast(theme.specialKeyTextColorLight!!, theme.specialKeyLight!!) >= 2.8f)
        assertEquals(Color.White, theme.enterKeyTextColorLight)
        assertTrue(contrast(theme.candidateTextColorLight!!, theme.candidateBarBgLight) >= 2.8f)
    }

    @Test fun darkIsBlackBodyCapsOneNotchBrighter() {
        assertTrue("机身近黑", theme.keyboardBgDark.luminance() < 0.02f)
        assertTrue("键帽比底亮一档，不再全黑一片",
            theme.keyBgDark.luminance() > theme.keyboardBgDark.luminance())
        assertTrue("夜里功能键提亮分得清", theme.specialKeyDark!!.luminance() > theme.keyboardBgDark.luminance())
        assertTrue("确定键是青色", theme.enterKeyDark!!.green > theme.enterKeyDark!!.red + 0.15f)
        assertTrue(contrast(theme.keyTextColorDark, theme.keyBgDark) >= 4.5f)
        assertTrue(contrast(theme.specialKeyTextColorDark!!, theme.specialKeyDark!!) >= 4.5f)
        assertEquals(Color.White, theme.enterKeyTextColorDark)
        assertTrue(contrast(theme.candidateTextColorDark!!, theme.candidateBarBgDark) >= 4.5f)
        assertTrue("夜里选中候选比普通候选亮一档，分得清",
            theme.candidateSelectedTextColorDark!!.luminance() >
                theme.candidateTextColorDark!!.luminance() + 0.1f)
    }

    @Test fun keyCapSideWallAndNightGlow() {
        val light = theme.keyCapShadowLight
        val dark = theme.keyCapShadowDark
        assertNotNull(light)
        assertNotNull(dark)
        assertEquals(3f, light!!.elevationDp, 0f)
        assertEquals(3f, dark!!.elevationDp, 0f)
        val lightSide = crispShadowColor(theme.keyBgLight, light)
        assertTrue("浅色侧壁是灰的",
            kotlin.math.abs(lightSide.red - lightSide.green) < 0.08f &&
            kotlin.math.abs(lightSide.green - lightSide.blue) < 0.08f)
        val darkGlow = crispShadowColor(theme.keyBgDark, dark)
        assertTrue("深色键脚是青光", darkGlow.green > darkGlow.red + 0.15f &&
            darkGlow.blue > darkGlow.green)
        assertEquals(1f, darkGlow.alpha, 0.001f)
        // 没给侧壁的主题（黑白/iOS）阴影照旧派生，不受影响。
        val plain = crispShadowColor(Color.White, null)
        assertEquals(Color.Black.copy(alpha = 0.10f), plain)
    }
}
