package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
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
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w420dp-h2600dp-mdpi")
class QuickSettingsHomeTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun quickSettingsRowNavigatesToSetupGuide() {
        var route: String? = null
        rule.setContent {
            XimeTheme {
                Box(Modifier.size(420.dp, 2600.dp)) {
                    SettingsMainContent(
                        onNavigateToSchema = {}, onNavigateToTheme = {}, onNavigateToKeyEffect = {},
                        onNavigateToLayoutDisplay = {}, onNavigateToDictionary = {},
                        onNavigateToPlugins = {}, onNavigateToSmartPrediction = {},
                        onNavigateToSpeechToText = {}, onNavigateToAbout = {},
                        onNavigateToRoute = { route = it },
                    )
                }
            }
        }
        // 首页有每 0.5 秒刷新状态的循环，手动推进时钟免得等不到空闲。
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1000)
        // SimpleRow 的 testTag 被搜索定位的 anchor tag 盖住，实际 tag 是这个。
        rule.onNodeWithTag("settings-search-anchor:快速设置", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action?.invoke()
        assertEquals(SettingsRoutes.SetupGuide, route)
    }

    @Test fun quickSettingsSearchableByOldNames() {
        for (q in listOf("快速设置", "推荐设置", "推荐配置", "更多配置", "按设备推荐配置")) {
            val entry = searchSettings(q).firstOrNull { it.title == "快速设置" }
            assertTrue(q, entry != null)
            assertEquals(q, SettingsRoutes.SetupGuide, entry!!.target)
            assertEquals(q, "快速设置", entry.anchor)
        }
        assertEquals(1, SettingsSearchIndex.count { it.title == "快速设置" })
    }
}
