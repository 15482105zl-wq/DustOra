package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 按住说话滑到左右的判定：先判胶囊本身，手指落在画出来的胶囊形状内（含倾角）就算那一边；
 * 没落在胶囊上再按翼片范围判，x < 0.42W 且 y < 0.66H 算左“撤回输入”，x > 0.58W 同样条件
 * 算右“发送/换行”，中间缺口和面板下半截都不算（缺口往上走上滑取消）。
 * 胶囊高上限按密度 1 取 84px。
 */
class SpaceVoiceHoldActionTest {
    // 面板取根坐标 (0, 200) 起、宽 1000、高 800：左界 420、右界 580、y 门槛 200 + 528 = 728。
    private val panel = Rect(0f, 200f, 1000f, 1000f)
    private fun action(finger: Offset) = spaceVoiceHoldAction(panel, finger, 84f)

    @Test fun `finger in the left wing retracts, in the right wing sends or newlines`() {
        assertEquals(-1, action(Offset(200f, 600f)))
        assertEquals(1, action(Offset(800f, 600f)))
        // 冲过头（滑出面板顶边、侧边）照旧算那一边。
        assertEquals(-1, action(Offset(-100f, 100f)))
        assertEquals(1, action(Offset(1100f, 100f)))
    }

    @Test fun `the middle gap arms nothing, it stays swipe-up cancel territory`() {
        // 取胶囊上方（y=400）的点看缺口两条界，免得被胶囊命中盖掉。
        assertEquals(0, action(Offset(500f, 400f)))
        assertEquals(0, action(Offset(420f, 400f)))
        assertEquals(0, action(Offset(580f, 400f)))
        assertEquals(-1, action(Offset(419f, 400f)))
        assertEquals(1, action(Offset(581f, 400f)))
    }

    @Test fun `lower half of the panel arms nothing, however far sideways`() {
        // 还在空格附近、沿底排横滑：不误触撤回/发送。
        assertEquals(0, action(Offset(100f, 900f)))
        assertEquals(0, action(Offset(900f, 900f)))
        assertEquals(0, action(Offset(500f, 950f)))
        // y 门槛在 0.66H（200 + 528 = 728）：高过算、没高过不算（取胶囊外的点）。
        assertEquals(1, action(Offset(800f, 727f)))
        assertEquals(0, action(Offset(800f, 729f)))
        assertEquals(-1, action(Offset(200f, 727f)))
        assertEquals(0, action(Offset(200f, 729f)))
    }

    @Test fun `unmeasured panel arms nothing`() {
        assertEquals(0, spaceVoiceHoldAction(Rect.Zero, Offset(100f, 100f), 84f))
    }

    /**
     * 真实比例面板 360×300、密度 1：胶囊宽 185.4、高 81、中心 (86.4/273.6, 159)、倾角 14 度。
     * 内端伸进中间缺口（x 越过 0.42W/0.58W）、外端下角沉过 0.66H=198，落在画出来的形状内都算那一边；
     * 胶囊上方正中仍是取消区。
     */
    @Test fun `finger on the drawn capsule counts, inner end and sunken outer corner included`() {
        val real = Rect(0f, 0f, 360f, 300f)
        fun act(finger: Offset) = spaceVoiceHoldAction(real, finger, 84f)
        // 左右内端（中心线上、x 已进中间缺口）：算那一边，不再松手丢句。
        assertEquals(-1, act(Offset(164f, 140f)))
        assertEquals(1, act(Offset(196f, 140f)))
        // 左右外端下角（y 已沉过 0.66H 门槛 198）：算那一边。
        assertEquals(-1, act(Offset(20f, 204f)))
        assertEquals(1, act(Offset(340f, 204f)))
        // 胶囊上方正中、两只内端之间：仍判 0，走上滑取消。
        assertEquals(0, act(Offset(180f, 100f)))
        assertEquals(0, act(Offset(180f, 137f)))
    }

    /**
     * 液态玻璃八形面板（2026-12-20）：面板发布真实范围，y 门槛落在面板 0.66H（2026-12-28 滑动距离加大防误触），
     * 手指在空格上（面板 360×280、空格中心约 (180, 253)）小漂不触发、滑够距离才触发；
     * 沿底排横滑、中间缺口往上的语义不变。
     */
    @Test fun `real panel arms a slide from the space bar, small drift does not`() {
        val real = Rect(0f, 0f, 360f, 280f)
        fun act(finger: Offset) = spaceVoiceHoldAction(real, finger, 84f)
        // 还在空格上、沿底排横滑：都不触发。
        assertEquals(0, act(Offset(180f, 253f)))
        assertEquals(0, act(Offset(100f, 253f)))
        assertEquals(0, act(Offset(260f, 253f)))
        // 小漂（横移 17、上滑 30）：不触发，防误触。
        assertEquals(0, act(Offset(163f, 223f)))
        assertEquals(0, act(Offset(197f, 223f)))
        // 滑够距离（横移 40、上滑 73）：触发撤回/发送换行。
        assertEquals(-1, act(Offset(140f, 180f)))
        assertEquals(1, act(Offset(220f, 180f)))
        // 中间缺口往上：照旧不算左右，走上滑取消。
        assertEquals(0, act(Offset(180f, 150f)))
        // y 门槛正好在 0.66H = 184.8：高过算、没高过不算（取胶囊外的贴边点）。
        assertEquals(1, act(Offset(355f, 184f)))
        assertEquals(0, act(Offset(355f, 190f)))
        assertEquals(-1, act(Offset(5f, 184f)))
        assertEquals(0, act(Offset(5f, 190f)))
    }
}
