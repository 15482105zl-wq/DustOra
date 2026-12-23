package com.kingzcheung.xime.ui.menubar

import org.junit.Assert.assertEquals
import org.junit.Test

/** 定制栏拖动不抖：目标步数带迟滞，边界附近小幅来回不翻转；让位槽位一一对应。 */
class ToolbarDragStepsTest {
    @Test fun stepsNeedPastHalfPlusHysteresis() {
        val pitch = 100f
        assertEquals(0, toolbarDragSteps(0, 60f, pitch))   // 过半格但没过迟滞，不换
        assertEquals(1, toolbarDragSteps(0, 70f, pitch))
        assertEquals(1, toolbarDragSteps(1, 45f, pitch))   // 退回半格内小幅，不翻回
        assertEquals(0, toolbarDragSteps(1, 30f, pitch))
        assertEquals(-1, toolbarDragSteps(0, -70f, pitch))
        assertEquals(3, toolbarDragSteps(0, 320f, pitch))  // 快拖多格一次到位
    }

    @Test fun slotsAreAPermutation() {
        for (start in 0..11) for (target in 0..11) {
            val slots = (0..11).map { toolbarSlotFor(it, start, target) }
            assertEquals("start=$start target=$target", (0..11).toList(), slots.sorted())
            assertEquals(target, toolbarSlotFor(start, start, target))
        }
    }
}
