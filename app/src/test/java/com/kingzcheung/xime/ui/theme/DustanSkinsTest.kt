package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.0.42 三套新皮肤照 boss 模板（skin-liquid-glass-v2 / skin-aurora-v2 / skin-ink-v2）：
 * 模板只画了九键一种深浅，另一半深浅按同色系补；日夜两套都要字看得清、
 * 选中候选和确定键分得出来。九键/14键/26键共用同一套色，渲染核对在
 * DustanSkinsRenderTest（出图逐张看）。
 */
class DustanSkinsTest {
    private fun skin(id: String) = TonalThemes.create().first { it.id == id }

    private fun contrast(first: Color, second: Color): Float {
        val a = first.luminance()
        val b = second.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }

    private fun checkReadable(theme: KeyboardColorScheme) {
        for (dark in listOf(false, true)) {
            val where = "${theme.name}${if (dark) "深色" else "浅色"}"
            val keyBg = if (dark) theme.keyBgDark else theme.keyBgLight
            val keyText = if (dark) theme.keyTextColorDark else theme.keyTextColorLight
            val barBg = if (dark) theme.candidateBarBgDark else theme.candidateBarBgLight
            val candidate = if (dark) theme.candidateTextColorDark else theme.candidateTextColorLight
            val selected = if (dark) theme.candidateSelectedTextColorDark
                else theme.candidateSelectedTextColorLight
            val specialBg = if (dark) theme.specialKeyDark else theme.specialKeyLight
            val specialText = if (dark) theme.specialKeyTextColorDark else theme.specialKeyTextColorLight
            val enterBg = if (dark) theme.enterKeyDark else theme.enterKeyLight
            val enterText = if (dark) theme.enterKeyTextColorDark else theme.enterKeyTextColorLight
            assertTrue("$where 按键字看得清", contrast(keyText, keyBg) >= 4.5f)
            assertTrue("$where 候选字看得清", contrast(candidate, barBg) >= 4.5f)
            // 候选栏选中是彩色字没有底色药丸：和底、和普通候选都要分得开。
            assertTrue("$where 选中候选看得清", contrast(selected, barBg) >= 3f)
            assertTrue("$where 选中候选和普通候选不是一个色", selected != candidate)
            assertTrue("$where 功能键字看得清", contrast(specialText!!, specialBg) >= 4.5f)
            assertTrue("$where 确定键图标看得清", contrast(enterText!!, enterBg!!) >= 3f)
            assertTrue("$where 按键和底分得开", keyBg != barBg)
        }
        assertTrue("${theme.name} 按完整主题取色", theme.useThemeColors)
    }

    @Test fun liquidGlassMatchesTemplate() {
        val theme = skin("dustan_liquid_glass")
        assertEquals("液态玻璃", theme.name)
        checkReadable(theme)
        // 模板：浅蓝玻璃键、亮蓝确定键；深色同色系压暗。
        assertTrue("浅色键是浅蓝", theme.keyBgLight.blue > theme.keyBgLight.red)
        assertEquals(Color(0xFF0F6FE0), theme.enterKeyLight)
        assertEquals(theme.enterKeyLight, theme.enterKeyDark)
        assertTrue("深色底比浅色底暗得多",
            theme.keyboardBgDark.luminance() < theme.keyboardBgLight.luminance() - 0.5f)
        assertEquals("gradient", theme.keyboardBackground?.type)
    }

    @Test fun auroraMatchesTemplate() {
        val theme = skin("dustan_aurora")
        assertEquals("极光渐变", theme.name)
        checkReadable(theme)
        // 模板是深色：深蓝黑底、白字、薄荷绿确定键；浅色补淡青紫底。
        assertTrue("深色底近黑蓝", theme.keyboardBgDark.luminance() < 0.02f)
        assertEquals(Color.White, theme.keyTextColorDark)
        assertEquals(Color(0xFF6FF5C8), theme.enterKeyDark)
        // 薄荷绿上用深绿字，模板的白字看不清。
        assertTrue(contrast(theme.enterKeyTextColorDark!!, theme.enterKeyDark!!) >= 4.5f)
        assertTrue("浅色底是淡的", theme.keyboardBgLight.luminance() > 0.7f)
        assertEquals("gradient", theme.keyboardBackground?.type)
    }

    @Test fun inkMatchesTemplate() {
        val theme = skin("dustan_ink")
        assertEquals("水墨国风", theme.name)
        checkReadable(theme)
        // 模板：宣纸底、米白键、墨字、朱红确定键；深色炭黑纸、米白字。
        assertTrue("浅色底是宣纸米色",
            theme.keyboardBgLight.red > theme.keyboardBgLight.blue + 0.05f)
        assertEquals(Color(0xFFB3261E), theme.enterKeyLight)
        assertEquals(theme.enterKeyLight, theme.enterKeyDark)
        assertTrue("深色底近炭黑", theme.keyboardBgDark.luminance() < 0.02f)
        assertTrue("深色字是米白", theme.keyTextColorDark.luminance() > 0.7f)
    }
}
