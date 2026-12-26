package com.kingzcheung.xime.ui.render

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.settings.FrostedGlassConfig
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.menubar.ClipboardBoardView
import com.kingzcheung.xime.ui.menubar.ClipboardPhrasesHeader
import com.kingzcheung.xime.ui.menubar.ClipboardPhrasesPage
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 剪贴板/常用语面板头部与筛选行压缩（boss 真机截图：下面只能露一两个）。
 * 九键面板就是整屏宽，这里按 360dp 手机宽量：
 * - 正常字号头部 40dp（旧 56）、筛选行 30dp（旧 36），300dp 面板里整行露出的记录变多；
 * - 大字号 2.0 下头部、筛选片、固定一行记录都随字体长高，不截字、不出屏。
 * 密度钉死 1.0，量到的像素就是 dp。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w800dp-h1200dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClipboardPanelCompactRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    @Composable
    private fun Panel(
        fontScale: Float,
        page: ClipboardPhrasesPage,
        items: List<ClipboardItem>,
        pins: Set<String> = emptySet(),
        panelHeight: Int = 300,
    ) {
        CompositionLocalProvider(
            LocalDensity provides Density(1f, fontScale),
            LocalKeyboardInputPreferences provides KeyboardInputPreferences(
                frostedGlass = FrostedGlassConfig.defaults(isDark = false, enabled = false)),
        ) {
            MaterialTheme(colorScheme = lightColorScheme()) {
                Column(Modifier.width(360.dp).height(panelHeight.dp)) {
                    ClipboardPhrasesHeader(page, onBack = {}, onPage = {},
                        onManagePhrases = {}, onAddPhrase = {})
                    ClipboardBoardView(items, emptyList(), false, false, pins, false, null,
                        onBack = {}, onQuickSend = {}, onSelectText = {}, onSelectImage = {},
                        onSplit = { _, _ -> }, onAddQuick = {}, onPinsChange = {}, onRemove = {},
                        onPhotoAccess = {}, onPick = {}, onSystemPaste = {}, onShare = { _, _ -> },
                        onPullRemote = null, modifier = Modifier.weight(1f))
                }
            }
        }
    }

    @Test fun headerAndControlsLeaveMoreRecordsVisible() {
        KeyboardThemes.initFromConfig(ApplicationProvider.getApplicationContext<Context>())
        val items = (1L..20L).map { ClipboardItem(it, "示例记录 $it", timestamp = 1000 - it) }
        rule.setContent { Panel(1f, ClipboardPhrasesPage.Clipboard, items) }
        rule.waitForIdle()

        val header = bounds("clipboard-phrases-header")
        val controls = bounds("clipboard-controls")
        assertTrue("header ${header.height}dp, want about 40 (was 56)",
            header.height in 39f..41f)
        assertTrue("controls ${controls.height}dp, want about 30 (was 36)",
            controls.height in 29f..31f)
        assertTrue("header+controls ${header.height + controls.height}dp, want <= 71 (was 92)",
            header.height + controls.height <= 71f)
        // 返回按钮触摸区收紧到 40dp，不再是 48dp 最小值撑高整行。
        val back = bounds("clipboard-phrases-back")
        assertTrue("back touch ${back.width}x${back.height}, want 40x40",
            back.width in 39f..41f && back.height in 39f..41f)

        // 300dp 面板里整行露出的记录：新尺寸 5 行 x 2 列 = 10 条（旧尺寸只有 4 行 8 条）。
        val panelBottom = header.top + 300f
        val fullyVisible = items.count { item ->
            val nodes = rule.onAllNodesWithTag("clipboard-card:text:${item.id}", useUnmergedTree = true)
                .fetchSemanticsNodes()
            nodes.isNotEmpty() && nodes.first().boundsInRoot.bottom <= panelBottom + 1f &&
                nodes.first().boundsInRoot.top >= controls.bottom - 1f
        }
        assertTrue("fully visible records $fullyVisible, want >= 10", fullyVisible >= 10)
    }

    @Test fun largeFontScaleGrowsRowsInsteadOfClipping() {
        KeyboardThemes.initFromConfig(ApplicationProvider.getApplicationContext<Context>())
        val pinned = (1L..3L).map {
            ClipboardItem(it, "固定示例 $it", timestamp = 100 - it, isPinned = true)
        }
        val items = pinned + (11L..14L).map { ClipboardItem(it, "最近示例 $it", timestamp = 1000 - it) }
        val pins = pinned.mapTo(mutableSetOf()) { "text:${it.id}" }
        // 常用语页签侧按钮最多（管理 + 新增），大字号下最容易挤出屏。
        rule.setContent { Panel(2f, ClipboardPhrasesPage.Phrases, items, pins) }
        rule.waitForIdle()

        val header = bounds("clipboard-phrases-header")
        val tab = bounds("clipboard-page-phrases")
        val add = bounds("phrases-add")
        assertTrue("header ${header.height}dp at fontScale 2, want it grown past 40",
            header.height > 44f)
        assertTrue("tab ${tab.height}dp at fontScale 2, want >= 45 (20sp line x2 + padding)",
            tab.height >= 45f)
        assertTrue("add button right ${add.right} past 360dp width", add.right <= 361f)
        rule.onNodeWithTag("clipboard-page-clipboard").assertIsDisplayed()
        rule.onNodeWithTag("clipboard-page-phrases").assertIsDisplayed()

        val controls = bounds("clipboard-controls")
        val filter = bounds("clipboard-filter:ALL")
        assertTrue("controls ${controls.height}dp at fontScale 2, want it grown past 30",
            controls.height > 38f)
        assertTrue("filter chip ${filter.height}dp at fontScale 2, want >= 39 (18sp line x2 + padding)",
            filter.height >= 39f)

        // 固定一行记录：大字号下上下内边距留住，行高不低于 44dp、字不贴边不切字
        // （内边距砍掉时实测约 41dp，不许靠下调断言过关）。
        val card = bounds("clipboard-card:text:1")
        assertTrue("pinned card ${card.height}dp at fontScale 2, want >= 44",
            card.height >= 44f)
    }

    /** fontScale 2.0 固定行截图：只在 CYIME_RENDER_OUT=<目录> 时出图（平时跳过）。 */
    @Test fun renderPinnedRowAtFontScale2() {
        val out = System.getenv("CYIME_RENDER_OUT")
        org.junit.Assume.assumeTrue(!out.isNullOrEmpty())
        KeyboardThemes.initFromConfig(ApplicationProvider.getApplicationContext<Context>())
        val pinned = (1L..3L).map {
            ClipboardItem(it, "固定示例 $it", timestamp = 100 - it, isPinned = true)
        }
        val items = pinned + (11L..14L).map { ClipboardItem(it, "最近示例 $it", timestamp = 1000 - it) }
        val pins = pinned.mapTo(mutableSetOf()) { "text:${it.id}" }
        rule.setContent { Panel(2f, ClipboardPhrasesPage.Phrases, items, pins, panelHeight = 560) }
        rule.waitForIdle()
        val card = bounds("clipboard-card:text:1")
        assertTrue("pinned card ${card.height}dp at fontScale 2, want >= 44",
            card.height >= 44f)
        java.io.File(out!!).mkdirs()
        // Robolectric 下 captureToImage 等不到 PixelCopy；直接把整个窗口画到位图上
        // （同 ClipboardFoldRenderTest）。
        val root = rule.activity.window.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(
            root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        rule.runOnIdle { root.draw(android.graphics.Canvas(bitmap)) }
        java.io.File(out, "clipboard-pinned-fontscale2.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
