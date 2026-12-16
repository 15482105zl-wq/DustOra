package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.keyboard.QuickActionLayout
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.settings.LayoutKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 布局手势开关是普通入口：可排列；只在适用的布局出现，状态取自当前设置。 */
class LayoutGestureMenuItemsTest {
    private val prefs = KeyboardInputPreferences(t9FlickLetters = true, fourteenLetterSwipe = false,
        kanaDirectionHints = true, flickDirectionDisc = false, glideTyping = true)

    private fun shown(kind: LayoutKind) = ToolbarButton.LAYOUT_GESTURES.filter { it.appliesTo(kind) }

    @Test fun eachLayoutShowsOnlyItsOwnToggles() {
        assertEquals(listOf(ToolbarButton.T9_FLICK, ToolbarButton.FLICK_DISC), shown(LayoutKind.T9))
        assertEquals(listOf(ToolbarButton.FLICK_DISC), shown(LayoutKind.MERGED))
        assertEquals(listOf(ToolbarButton.FLICK_DISC), shown(LayoutKind.KANA_KEYPAD))
        for (kind in listOf(LayoutKind.ALPHABETIC, LayoutKind.HANDWRITING, LayoutKind.NUMBER, LayoutKind.STROKE_KEYPAD))
            assertTrue(shown(kind).isEmpty())
    }

    @Test fun stateFollowsSettings() {
        assertEquals(listOf(true, false), ToolbarButton.LAYOUT_GESTURES.map { it.gestureOn(prefs) })
        assertEquals(listOf("flick_direction_disc_v2", "flick_direction_disc"), ToolbarButton.FLICK_DISC.gestureKeys())
    }

    @Test fun nineKeyGlideOwnsDirectionalDragsAndRestoresPreviousFlickSetting() {
        val glide = prefs.copy(t9GlideTyping = true, cursorGesture = CursorGestureMode.NONE)
        assertEquals(false, ToolbarButton.T9_FLICK.gestureOn(glide))
        assertEquals("九键滑行", InputGestureLocks.lockFor(glide, InputGestureLock.Option.T9_FLICK_LETTERS, true)?.by)
        assertTrue(ToolbarButton.T9_FLICK.gestureOn(glide.copy(t9GlideTyping = false)))
    }

    @Test fun arrangeableTogglesInDefaultMenuAfterTheDoubaoThirteen() {
        assertTrue(ToolbarButton.LAYOUT_GESTURES.all { it in ToolbarButton.CUSTOMIZABLE && it in ToolbarButton.TOGGLES })
        val menu = QuickActionLayout.defaultMenu(emptyList())
        assertEquals(ToolbarButton.LAYOUT_GESTURES.map { it.id }, menu.takeLast(2))
        // 豆包式「定制工具栏」在 13 项里排第 6（第一页末尾），布局手势开关跟在 13 项后面，不打断豆包顺序。
        assertEquals(ToolbarButton.ARRANGE.id, menu[6])
    }
}
