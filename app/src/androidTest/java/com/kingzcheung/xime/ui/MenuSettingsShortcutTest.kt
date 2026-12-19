package com.kingzcheung.xime.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.ui.keyboard.*
import com.kingzcheung.xime.ui.settings.SettingsRoutes
import com.kingzcheung.xime.ui.settings.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MenuSettingsShortcutTest {
    @get:Rule val rule = createComposeRule()

    @Test fun translateAndSettingsAreOnTheSecondPage() {
        val opened = mutableListOf<ToolbarButton>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                Box(Modifier.requiredSize(320.dp, 144.dp).testTag("menu-host")) {
                    MenuBar(MenuBarState(true, true, backgroundColor = Color.Black),
                        quickActions(ToolbarButton.DEFAULT_MENU) { opened += it })
                }
            }
        }
        // 豆包式默认菜单第一页 8 项（语音…手写找字），翻译排第 9、在第二页。
        rule.onNodeWithTag("menu-item:phrases").assertIsDisplayed()
        rule.onNodeWithTag("menu-pages").performTouchInput { swipeLeft() }
        rule.onNodeWithTag("menu-item:translate").assertIsDisplayed().performClick()
        rule.onNodeWithTag("menu-item:settings").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(listOf(ToolbarButton.TRANSLATE, ToolbarButton.SETTINGS), opened) }
        rule.assertGeometry("menu-host", "翻译第二页入口")
    }

    @Test fun thirteenDefaultItemsPageByEightAtMinimumNormalFontHeight() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                Box(Modifier.requiredSize(320.dp, 144.dp).testTag("menu-host")) {
                    MenuBar(MenuBarState(true, true, backgroundColor = Color.Black), quickActions(ToolbarButton.DEFAULT_MENU))
                }
            }
        }
        ToolbarButton.DEFAULT_MENU.take(8).forEach { rule.onNodeWithTag("menu-item:${it.id}").assertIsDisplayed() }
        rule.onNodeWithTag("menu-pages").performTouchInput { swipeLeft() }
        ToolbarButton.DEFAULT_MENU.drop(8).forEach { rule.onNodeWithTag("menu-item:${it.id}").assertIsDisplayed() }
        rule.assertGeometry("menu-host", "十三项菜单两页")
    }

    @Test fun themeShortcutOpensRealPageAndBackReturnsToSettingsHome() {
        rule.setContent {
            androidx.compose.material3.MaterialTheme { SettingsScreen(initialRoute = SettingsRoutes.Theme) }
        }
        rule.onNodeWithText("主题与外观").assertIsDisplayed()
        rule.onNodeWithContentDescription("返回").performClick()
        // 首页标题走字符串资源，英文 locale 下是 DustOra Settings。
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("DustOra 设置").fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodesWithText("DustOra Settings").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun everyEntryStaysReachableAcrossMinimumPhoneAndTabletPanels() {
        val viewport = mutableStateOf(Triple(320, 144, 1f))
        val opened = mutableListOf<ToolbarButton>()
        rule.setContent {
            val (width, height, font) = viewport.value
            CompositionLocalProvider(LocalDensity provides Density(1f, font)) {
                Box(Modifier.requiredSize(width.dp, height.dp).testTag("menu-host")) {
                    MenuBar(MenuBarState(true, true, backgroundColor = Color.Black),
                        quickActions(ToolbarButton.DEFAULT_MENU) { opened += it })
                }
            }
        }
        for (size in listOf(Triple(320, 144, 1f), Triple(280, 180, 2f), Triple(640, 140, 1f))) {
            rule.runOnIdle { viewport.value = size }
            for (button in ToolbarButton.DEFAULT_MENU) {
                // A compact panel paginates instead of squeezing or dropping entries.
                // Pager 预排下一页：屏外项 bounds 也有宽高，要按是否落在面板内判断。
                val host = rule.onNodeWithTag("menu-host").fetchSemanticsNode().boundsInRoot
                fun shown() = rule.onAllNodesWithTag("menu-item:${button.id}").fetchSemanticsNodes()
                    .any { it.boundsInRoot.width > 0 && it.boundsInRoot.left >= host.left - 1f &&
                        it.boundsInRoot.right <= host.right + 1f }
                rule.onNodeWithTag("menu-pages").performScrollToIndex(0)
                var page = 0
                while (!shown() && page < 20) {
                    rule.onNodeWithTag("menu-pages").performScrollToIndex(++page)
                }
                rule.onNodeWithTag("menu-item:${button.id}").assertIsDisplayed().performClick()
                rule.runOnIdle { assertEquals(button, opened.last()) }
            }
            rule.assertGeometry("menu-host", "menu $size")
        }
    }
}
