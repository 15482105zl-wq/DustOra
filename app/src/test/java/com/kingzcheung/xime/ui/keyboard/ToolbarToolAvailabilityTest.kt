package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.settings.LayoutKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * boss 2026-12-24：装了、当前键盘能用的工具才显示，没装、用不了的不显示；
 * 上了工具栏必须能用。全部工具 × 全部布局逐个对。
 */
class ToolbarToolAvailabilityTest {
    private fun ctx(
        kind: LayoutKind,
        caption: Boolean = false,
        transcribe: Boolean = false,
        translate: Boolean = false,
        stt: Boolean = true,
        ascii: Boolean = false,
        chineseGlide: Boolean = false,
        fullShape: Boolean = true,
        traditional: Boolean = true,
    ) = ToolbarToolContext(kind, caption, transcribe, translate, stt, ascii, chineseGlide,
        kind == LayoutKind.T9, fullShape, traditional)

    @Test fun uninstalledPluginToolsHiddenInstalledShownEveryLayout() {
        for (kind in LayoutKind.entries) {
            assertFalse("$kind caption uninstalled", ToolbarButton.CAPTION.usableIn(ctx(kind)))
            assertFalse("$kind transcribe uninstalled", ToolbarButton.TRANSCRIBE.usableIn(ctx(kind)))
            assertTrue("$kind caption installed", ToolbarButton.CAPTION.usableIn(ctx(kind, caption = true)))
            assertTrue("$kind transcribe installed", ToolbarButton.TRANSCRIBE.usableIn(ctx(kind, transcribe = true)))
            // 翻译没装/停用不显示，装着开着才显示（所有布局一样）。
            assertFalse("$kind translate uninstalled", ToolbarButton.TRANSLATE.usableIn(ctx(kind)))
            assertTrue("$kind translate installed", ToolbarButton.TRANSLATE.usableIn(ctx(kind, translate = true)))
            assertTrue(ToolbarButton.TRANSLATE in CONDITIONAL_TOOL_BUTTONS)
        }
    }

    @Test fun layoutGestureToolsOnlyOnTheirLayout() {
        val expected = mapOf(
            ToolbarButton.T9_FLICK to setOf(LayoutKind.T9),
            ToolbarButton.FOURTEEN_SWIPE to setOf(LayoutKind.MERGED),
            ToolbarButton.KANA_HINTS to setOf(LayoutKind.KANA_KEYPAD),
            ToolbarButton.FLICK_DISC to setOf(LayoutKind.T9, LayoutKind.MERGED, LayoutKind.KANA_KEYPAD),
        )
        for ((button, kinds) in expected) for (kind in LayoutKind.entries) {
            assertEquals("$button on $kind", kind in kinds, button.usableIn(ctx(kind)))
        }
        // 滑行：九键、英文 26 键、中文滑行支持的 26 键可用；14 键和中文不支持滑行时不可用。
        assertTrue(ToolbarButton.GLIDE.usableIn(ctx(LayoutKind.T9)))
        assertTrue(ToolbarButton.GLIDE.usableIn(ctx(LayoutKind.ALPHABETIC, ascii = true)))
        assertTrue(ToolbarButton.GLIDE.usableIn(ctx(LayoutKind.ALPHABETIC, chineseGlide = true)))
        assertFalse(ToolbarButton.GLIDE.usableIn(ctx(LayoutKind.ALPHABETIC)))
        assertFalse(ToolbarButton.GLIDE.usableIn(ctx(LayoutKind.MERGED, ascii = true)))
    }

    @Test fun conditionalToolsFollowTheirCondition() {
        for (kind in LayoutKind.entries) {
            assertFalse("$kind voice off", ToolbarButton.VOICE.usableIn(ctx(kind, stt = false)))
            assertTrue("$kind voice on", ToolbarButton.VOICE.usableIn(ctx(kind, stt = true)))
            assertFalse("$kind full shape n/a", ToolbarButton.FULL_SHAPE.usableIn(ctx(kind, fullShape = false)))
            assertFalse("$kind traditional n/a", ToolbarButton.TRADITIONAL.usableIn(ctx(kind, traditional = false)))
        }
    }

    @Test fun ordinaryToolsUsableOnEveryLayout() {
        val conditional = setOf(ToolbarButton.CAPTION, ToolbarButton.TRANSCRIBE, ToolbarButton.TRANSLATE, ToolbarButton.VOICE,
            ToolbarButton.FULL_SHAPE, ToolbarButton.TRADITIONAL) + ToolbarButton.LAYOUT_GESTURES
        for (button in ToolbarButton.CUSTOMIZABLE - conditional) for (kind in LayoutKind.entries) {
            assertTrue("$button on $kind", button.usableIn(ctx(kind)))
        }
    }
}
