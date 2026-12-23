package com.kingzcheung.xime.ui.menubar

import androidx.compose.ui.geometry.Offset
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

    @Test fun dragEndSlidesBackWhenNoReorderOrNormalizedBack() {
        val pitch = 52f
        // 没拖过换位线（to==原位）：终点是原槽，图标从松手处滑回、不瞬跳。
        assertEquals(Offset.Zero, toolbarDragEndTarget(2, 2, 2, cols = 6, pitch))
        // 拖到了别处但重排被规整回原位（final 还是原位）：同样滑回原槽。
        assertEquals(Offset.Zero, toolbarDragEndTarget(0, 3, 0, cols = 6, pitch))
        // 真重排：终点是新槽相对原槽的偏移，含跨行折算（6 列，1 -> 8 是右一格下一行）。
        assertEquals(Offset(3 * pitch, 0f), toolbarDragEndTarget(0, 3, 3, cols = 6, pitch))
        assertEquals(Offset(pitch, pitch), toolbarDragEndTarget(1, 8, 8, cols = 6, pitch))
        assertEquals(Offset(-pitch, -pitch), toolbarSlotOffset(8, 1, cols = 6, pitch))
    }

    @Test fun hiddenToolCountExcludesBlanksAndCountsEachToolOnce() {
        // 空位不是工具不计；插件按钮 id 计入；集合已按 id 去重，
        // 已在工具栏／菜单的隐藏工具也只出现一次、只计一次。
        assertEquals(0, hiddenToolCount(emptySet()))
        assertEquals(0, hiddenToolCount(setOf("blank1", "blank12")))
        assertEquals(3, hiddenToolCount(
            setOf("caption", "transcribe", "plugin:demo", "blank1", "blank2")))
    }
}
