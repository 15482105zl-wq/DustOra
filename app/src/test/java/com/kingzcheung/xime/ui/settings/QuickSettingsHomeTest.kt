package com.kingzcheung.xime.ui.settings

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 首页第一行「快速设置」直达推荐配置页；搜索里旧说法也能找到这一行。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w420dp-h900dp-mdpi")
class QuickSettingsHomeTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun quickSettingsRowNavigatesToSetupGuide() {
        var route: String? = null
        rule.setContent {
            XimeTheme {
                SettingsMainContent(
                    onNavigateToSchema = {}, onNavigateToTheme = {}, onNavigateToKeyEffect = {},
                    onNavigateToLayoutDisplay = {}, onNavigateToDictionary = {},
                    onNavigateToPlugins = {}, onNavigateToSmartPrediction = {},
                    onNavigateToSpeechToText = {}, onNavigateToAbout = {},
                    onNavigateToRoute = { route = it },
                )
            }
        }
        // 首页有每 0.5 秒刷新状态的循环，手动推进时钟免得等不到空闲。
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1000)
        rule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("simple-row:快速设置"))
        rule.onNodeWithTag("simple-row:快速设置").performClick()
        assertEquals(SettingsRoutes.SetupGuide, route)
    }

    @Test fun quickSettingsSearchableByOldNames() {
        for (q in listOf("快速设置", "推荐配置", "更多配置", "按设备推荐配置")) {
            val entry = searchSettings(q).firstOrNull { it.title == "快速设置" }
            assertTrue(q, entry != null)
            assertEquals(q, SettingsRoutes.Main, entry!!.target)
            assertEquals(q, "快速设置", entry.anchor)
        }
        assertEquals(1, SettingsSearchIndex.count { it.title == "快速设置" })
    }
}
