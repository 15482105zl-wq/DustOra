package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.settings.FrostedGlassConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/** 毛玻璃重置默认：深色模糊10/背景80%/按键20%，浅色模糊10/背景20%/按键80%，开关不变。 */
class GlassActualOpacityTest {
    @Test fun resetDefaults() {
        val dark = FrostedGlassConfig.defaults(isDark = true, enabled = true)
        assertEquals(10f, dark.blurRadiusDp); assertEquals(0.8f, dark.backgroundOpacity)
        assertEquals(0.2f, dark.keyOpacity); assertEquals(true, dark.enabled)
        val light = FrostedGlassConfig.defaults(isDark = false, enabled = true)
        assertEquals(0.2f, light.backgroundOpacity); assertEquals(0.8f, light.keyOpacity)
    }
}
