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

    /**
     * 液态玻璃八形面板（2026-12-20）：面板发布的是换算过的判定范围，y 门槛落在面板 0.80H，
     * 手指在空格上（面板 360×280、空格中心约 (180, 253)）往左上/右上滑一小段就触发；
     * 沿底排横滑、中间缺口往上的语义不变。
     */
    @Test fun `published trigger rect arms a short slide from the space bar`() {
        val trigger = spaceVoiceHoldTriggerRect(Rect(0f, 0f, 360f, 280f))
        // 还在空格上、沿底排横滑：都不触发。
        assertEquals(0, spaceVoiceHoldAction(trigger, Offset(180f, 253f)))
        assertEquals(0, spaceVoiceHoldAction(trigger, Offset(100f, 253f)))
        assertEquals(0, spaceVoiceHoldAction(trigger, Offset(260f, 253f)))
        // 左上/右上滑一小段（横移 17、上滑 30）：触发撤回/发送换行。
        assertEquals(-1, spaceVoiceHoldAction(trigger, Offset(163f, 223f)))
        assertEquals(1, spaceVoiceHoldAction(trigger, Offset(197f, 223f)))
        // 中间缺口往上：照旧不算左右，走上滑取消。
        assertEquals(0, spaceVoiceHoldAction(trigger, Offset(180f, 150f)))
        // y 门槛正好在 0.80H = 224：高过算、没高过不算。
        assertEquals(1, spaceVoiceHoldAction(trigger, Offset(300f, 223f)))
        assertEquals(0, spaceVoiceHoldAction(trigger, Offset(300f, 225f)))
        assertEquals(-1, spaceVoiceHoldAction(trigger, Offset(60f, 223f)))
        assertEquals(0, spaceVoiceHoldAction(trigger, Offset(60f, 225f)))
    }

    @Test fun `trigger rect keeps the x bounds and passes an unmeasured panel through`() {
        val panel = Rect(10f, 200f, 1010f, 1000f)
        val trigger = spaceVoiceHoldTriggerRect(panel)
        assertEquals(panel.left, trigger.left, 0.001f)
        assertEquals(panel.top, trigger.top, 0.001f)
        assertEquals(panel.right, trigger.right, 0.001f)
        // 高度放大到 800 × 0.80 / 0.671，门槛落在 200 + 640。
        assertEquals(800f * 0.80f / 0.671f, trigger.height, 0.01f)
        assertEquals(Rect.Zero, spaceVoiceHoldTriggerRect(Rect.Zero))
    }
}
