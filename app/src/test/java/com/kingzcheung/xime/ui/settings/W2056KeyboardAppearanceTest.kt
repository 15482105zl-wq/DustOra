package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.settings.FrostedGlassConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.0.56 第二批键盘与外观：显示值与实际值对齐的纯函数。 */
class W2056KeyboardAppearanceTest {
    @Test fun lightGlassSliderShowsBoostedOpacity() {
        val light = FrostedGlassConfig.defaults(isDark = false, enabled = true)
        // 存的默认 20%，白色玻璃实际补厚到 88%，滑条显示 88%。
        assertEquals(0.88f, frostedBackgroundOpacityShown(light, isDark = false, whiteGlass = true, ownImage = false), 0f)
        // 手动调过后设多少用多少。
        val custom = light.copy(backgroundOpacity = 0.2f, lightPanelCustom = true)
        assertEquals(0.2f, frostedBackgroundOpacityShown(custom, isDark = false, whiteGlass = true, ownImage = false), 0f)
        // 深色、非白色玻璃不补厚。
        val dark = FrostedGlassConfig.defaults(isDark = true, enabled = true)
        assertEquals(0.8f, frostedBackgroundOpacityShown(dark, isDark = true, whiteGlass = false, ownImage = false), 0f)
        assertEquals(0.2f, frostedBackgroundOpacityShown(light, isDark = false, whiteGlass = false, ownImage = false), 0f)
    }

    @Test fun ownImageBackgroundOpacityShownFixed() {
        val light = FrostedGlassConfig.defaults(isDark = false, enabled = true)
        assertEquals(1f, frostedBackgroundOpacityShown(light, isDark = false, whiteGlass = true, ownImage = true), 0f)
    }

    @Test fun mergeZeroScopeTextNamesSingleSide() {
        assertTrue(mergeZeroScopeText(t9 = true, stroke = false).contains("只有九键"))
        assertTrue(mergeZeroScopeText(t9 = false, stroke = true).contains("只有笔画"))
        assertTrue(mergeZeroScopeText(t9 = true, stroke = true).contains("都生效"))
        assertTrue(mergeZeroScopeText(t9 = false, stroke = false).contains("一起生效"))
    }

    @Test fun cornerHintOpacityNoteOnlyWhenHidden() {
        assertNull(cornerHintOpacityNote(upShown = true, downShown = false, symbolsOn = true))
        assertTrue(cornerHintOpacityNote(upShown = false, downShown = false, symbolsOn = true)!!.contains("都不显示"))
        assertTrue(cornerHintOpacityNote(upShown = true, downShown = true, symbolsOn = false)!!.contains("上下滑输入符号"))
    }
}
