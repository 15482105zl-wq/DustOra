package com.kingzcheung.xime.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置玻璃对比门禁（2.0.10 审计：iOS 蓝小字 3.01–3.88 不过 4.5，
 * 首页提示条浅 4.02 / 深 3.46，行首图标深色 2.67）。
 * 设置用的 primary 必须对卡片底色够 4.5，提示条上的字对 primary 也够 4.5。
 */
class SettingsGlassContrastTest {
    private val lightCard = Color(0xFFE3EEF6)
    private val darkCard = Color(0xFF2E2E33)

    @Test fun iosPrimaryIsReadableInSettings() {
        val light = readablePrimary(Color(0xFF007AFF), dark = false)
        assertTrue("iOS 浅色 primary 对比 ${contrastRatio(light, lightCard)}",
            contrastRatio(light, lightCard) >= 4.5f)
        val dark = readablePrimary(Color(0xFF0A84FF), dark = true)
        assertTrue("iOS 深色 primary 对比 ${contrastRatio(dark, darkCard)}",
            contrastRatio(dark, darkCard) >= 4.5f)
    }

    @Test fun promptBarTextIsReadableOnPrimary() {
        for ((seed, dark) in listOf(Color(0xFF007AFF) to false, Color(0xFF0A84FF) to true,
            Color(0xFF0B7D99) to false, Color(0xFF6FD3E7) to true)) {
            val primary = readablePrimary(seed, dark)
            val on = readableOnPrimary(primary)
            assertTrue("提示条文字对比 ${contrastRatio(on, primary)}",
                contrastRatio(on, primary) >= 4.5f)
        }
    }

    @Test fun alreadyReadablePrimaryIsUnchanged() {
        val seed = Color(0xFF454545)
        assertTrue(readablePrimary(seed, dark = false) == seed)
    }
}
