package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 按住说话滑到左右翼片的判定（2026-12-13 照豆包重做）：按面板上翼片的范围算，
 * 手指在面板坐标里 x < 0.455W 且 y < 0.61H×1.1 算左“撤回输入”，x > 0.545W 同样条件
 * 算右“发送/换行”，中间缺口和面板下半截都不算（缺口往上走上滑取消）。
 * 面板取根坐标 (0, 200) 起、宽 1000、高 800：左界 455、右界 545、上界 y < 200 + 536.8。
 */
class SpaceVoiceHoldActionTest {
    private val panel = Rect(0f, 200f, 1000f, 1000f)
    private fun action(finger: Offset) = spaceVoiceHoldAction(panel, finger)

    @Test fun `finger in the left wing retracts, in the right wing sends or newlines`() {
        assertEquals(-1, action(Offset(200f, 600f)))
        assertEquals(1, action(Offset(800f, 600f)))
        // 冲过头（滑出面板顶边、侧边）照旧算那一边。
        assertEquals(-1, action(Offset(-100f, 100f)))
        assertEquals(1, action(Offset(1100f, 100f)))
    }

    @Test fun `the middle gap arms nothing, it stays swipe-up cancel territory`() {
        assertEquals(0, action(Offset(500f, 400f)))
        assertEquals(0, action(Offset(455f, 600f)))
        assertEquals(0, action(Offset(545f, 600f)))
        assertEquals(-1, action(Offset(454f, 600f)))
        assertEquals(1, action(Offset(546f, 600f)))
    }

    @Test fun `lower half of the panel arms nothing, however far sideways`() {
        // 还在空格附近、沿底排横滑：不误触撤回/发送。
        assertEquals(0, action(Offset(100f, 900f)))
        assertEquals(0, action(Offset(900f, 900f)))
        assertEquals(0, action(Offset(500f, 950f)))
        // 高度刚过翼片上界（200 + 0.61×800×1.1 = 736.8）：算；差一点：不算。
        assertEquals(1, action(Offset(800f, 736f)))
        assertEquals(0, action(Offset(800f, 737f)))
        assertEquals(-1, action(Offset(200f, 736f)))
        assertEquals(0, action(Offset(200f, 737f)))
    }

    @Test fun `unmeasured panel arms nothing`() {
        assertEquals(0, spaceVoiceHoldAction(Rect.Zero, Offset(100f, 100f)))
    }
}
