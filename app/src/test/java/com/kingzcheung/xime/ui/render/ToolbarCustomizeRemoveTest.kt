package com.kingzcheung.xime.ui.render

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import java.io.File
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.keyboard.QuickActionLayout
import com.kingzcheung.xime.ui.menubar.ToolbarCustomizeView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** boss 2026-12-22 真机：定制栏图标右上角减号点不动。命中区放大后点减号（包括偏一点）要能拿下来。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "sw390dp-w390dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolbarCustomizeRemoveTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun tappingTheMinusBadgeRemovesTheButton() {
        var layout by mutableStateOf(QuickActionLayout(
            listOf("settings", "translate", "emoji", "symbol"), listOf("settings", "emoji")))
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                ToolbarCustomizeView(
                    toolbarButtons = layout.toolbar,
                    menuButtons = layout.menu,
                    keyTextColor = Color.White,
                    backgroundColor = Color.Black,
                    accentColor = Color.Cyan,
                    keyBgColor = Color.DarkGray,
                    onUpdateQuickActions = { layout = it },
                    onDismiss = {},
                    modifier = Modifier.width(390.dp).height(600.dp),
                )
            }
        }
        rule.waitForIdle()
        // 减号命中区至少 36dp，手指点偏不落死区。
        val badge = rule.onNodeWithTag("quick-action-remove:emoji", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("minus hit area too small: $badge", badge.width >= 36f && badge.height >= 36f)
        rule.onNodeWithTag("quick-action-remove:emoji", useUnmergedTree = true).performTouchInput { click() }
        rule.runOnIdle {
            assertEquals(listOf("settings", "translate", "symbol"), layout.toolbar)
        }
    }

    @Test fun directHorizontalDragReordersTopRow() {
        var layout by mutableStateOf(QuickActionLayout(
            listOf("settings", "translate", "emoji", "symbol"), listOf("settings", "emoji")))
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                ToolbarCustomizeView(
                    toolbarButtons = layout.toolbar, menuButtons = layout.menu,
                    keyTextColor = Color.White, backgroundColor = Color.Black,
                    accentColor = Color.Cyan, keyBgColor = Color.DarkGray,
                    onUpdateQuickActions = { layout = it }, onDismiss = {},
                    modifier = Modifier.width(390.dp).height(600.dp))
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("quick-action-top:translate", useUnmergedTree = true)
            .performTouchInput { swipeRight(startX = centerX, endX = centerX + 120f, durationMillis = 300) }
        rule.runOnIdle {
            assertEquals(listOf("settings", "emoji", "symbol", "translate"), layout.toolbar)
        }
    }

    private val twelve = listOf("float", "emoji", "clipboard", "schema", "symbol", "edit",
        "voice", "settings", "translate", "help", "scan", "phrases")

    private fun setTwelve(fontScale: Float = 1f): () -> QuickActionLayout {
        var layout by mutableStateOf(QuickActionLayout(twelve, listOf("settings")))
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                Box(Modifier.fillMaxSize()) {
                    ToolbarCustomizeView(
                        toolbarButtons = layout.toolbar, menuButtons = layout.menu,
                        keyTextColor = Color.White, backgroundColor = Color.Black,
                        accentColor = Color.Cyan, keyBgColor = Color.DarkGray,
                        onUpdateQuickActions = { layout = it }, onDismiss = {},
                        modifier = Modifier.width(390.dp).height(640.dp))
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        return { layout }
    }

    @Test fun twelveIconsAllVisibleAndRemovableLastMiddleFirst() {
        val layout = setTwelve()
        twelve.forEach { id ->
            val b = rule.onNodeWithTag("quick-action-top:$id", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue("$id out of screen: $b", b.left >= 0f && b.right <= 390f && b.top >= 0f)
        }
        System.getenv("CYIME_RENDER_OUT")?.let { out ->
            rule.runOnIdle {
                val view = rule.activity.window.decorView
                val bitmap = android.graphics.Bitmap.createBitmap(
                    view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(bitmap))
                File(out).mkdirs()
                File(out, "toolbar-customize-12.png").outputStream()
                    .use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        // Last, middle, first all removable by tapping the icon.
        rule.onNodeWithTag("quick-action-top:phrases", useUnmergedTree = true)
            .performTouchInput { down(center); advanceEventTime(120); up() }
        rule.waitForIdle()
        rule.onNodeWithTag("quick-action-top:edit", useUnmergedTree = true)
            .performTouchInput { down(center); advanceEventTime(120); up() }
        rule.waitForIdle()
        rule.onNodeWithTag("quick-action-top:float", useUnmergedTree = true)
            .performTouchInput { down(center); advanceEventTime(120); up() }
        rule.runOnIdle {
            assertEquals(twelve - setOf("phrases", "edit", "float"), layout().toolbar)
        }
    }

    @Test fun removeThreeThenAddBackFromGridInOrder() {
        val layout = setTwelve()
        listOf("float", "emoji", "clipboard").forEach { id ->
            rule.onNodeWithTag("quick-action-top:$id", useUnmergedTree = true)
                .performTouchInput { down(center); advanceEventTime(120); up() }
            rule.waitForIdle()
        }
        rule.runOnIdle { assertEquals(twelve.drop(3), layout().toolbar) }
        listOf("float", "emoji", "clipboard").forEach { id ->
            rule.onNodeWithTag("quick-action:$id", useUnmergedTree = true)
                .performTouchInput { click() }
            rule.waitForIdle()
        }
        rule.runOnIdle { assertEquals(twelve.drop(3) + listOf("float", "emoji", "clipboard"), layout().toolbar) }
    }

    @Test fun dragFirstToLastAndLastToFirstAcrossRows() {
        val layout = setTwelve()
        val origin = rule.onNodeWithTag("quick-actions-top-row", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.topLeft
        val first = rule.onNodeWithTag("quick-action-top:float", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center - origin
        val last = rule.onNodeWithTag("quick-action-top:phrases", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center - origin
        rule.onNodeWithTag("quick-actions-top-row", useUnmergedTree = true)
            .performTouchInput { swipe(first, last, 600) }
        rule.runOnIdle { assertEquals(twelve.drop(1) + "float", layout().toolbar) }
    }

    @Test fun dragLastToFirstAcrossRows() {
        val layout = setTwelve()
        val origin = rule.onNodeWithTag("quick-actions-top-row", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.topLeft
        val first = rule.onNodeWithTag("quick-action-top:float", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center - origin
        val last = rule.onNodeWithTag("quick-action-top:phrases", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center - origin
        rule.onNodeWithTag("quick-actions-top-row", useUnmergedTree = true)
            .performTouchInput { swipe(last, first, 600) }
        rule.runOnIdle { assertEquals(listOf("phrases") + twelve.dropLast(1), layout().toolbar) }
    }

    @Test fun verticalSwipeDoesNotRemoveButTapAndSlowPressDo() {
        val layout = setTwelve()
        rule.onNodeWithTag("quick-action-top:emoji", useUnmergedTree = true)
            .performTouchInput { swipeDown(startY = centerY, endY = centerY + 160f, durationMillis = 300) }
        rule.runOnIdle { assertEquals(twelve, layout().toolbar) }
        // Slight slide under touchSlop still removes.
        rule.onNodeWithTag("quick-action-top:emoji", useUnmergedTree = true)
            .performTouchInput { down(center); moveBy(Offset(4f, 4f)); up() }
        rule.runOnIdle { assertEquals(twelve - "emoji", layout().toolbar) }
        // Slow press removes.
        rule.onNodeWithTag("quick-action-top:clipboard", useUnmergedTree = true)
            .performTouchInput { down(center); advanceEventTime(700); up() }
        rule.runOnIdle { assertEquals(twelve - setOf("emoji", "clipboard"), layout().toolbar) }
    }

    @Test fun twelveIconsVisibleAtFontScale15() {
        setTwelve(fontScale = 1.5f)
        twelve.forEach { id ->
            val b = rule.onNodeWithTag("quick-action-top:$id", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue("$id out of screen at 1.5: $b", b.left >= 0f && b.right <= 390f)
        }
    }

    @Test fun settingsRemovableAndGridListsEveryTool() {
        var layout by mutableStateOf(QuickActionLayout(
            listOf("settings", "emoji"), listOf("emoji")))
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                ToolbarCustomizeView(
                    toolbarButtons = layout.toolbar, menuButtons = layout.menu,
                    keyTextColor = Color.White, backgroundColor = Color.Black,
                    accentColor = Color.Cyan, keyBgColor = Color.DarkGray,
                    onUpdateQuickActions = { layout = it }, onDismiss = {},
                    isShown = { false },
                    modifier = Modifier.width(390.dp).height(640.dp))
            }
        }
        rule.waitForIdle()
        // Grid lists every tool even when conditionally hidden (caption/transcribe/voice...).
        // First grid page: mode entries pinned first; caption/transcribe/voice are
        // on later pages (pager only composes the current page).
        listOf("float", "one_handed", "floating", "emoji", "clipboard", "schema", "symbol", "handwriting_lookup")
            .forEach { id ->
                rule.onNodeWithTag("quick-action:$id", useUnmergedTree = true).assertExists()
            }
        // Page 2 carries caption/transcribe/voice even though isShown is false for all.
        rule.onNodeWithTag("quick-actions-grid", useUnmergedTree = true)
            .performTouchInput { swipeLeft(durationMillis = 300) }
        rule.waitForIdle()
        listOf("edit", "voice", "caption", "transcribe").forEach { id ->
            rule.onNodeWithTag("quick-action:$id", useUnmergedTree = true).assertExists()
        }
        rule.onNodeWithTag("quick-action-top:settings", useUnmergedTree = true)
            .performTouchInput { down(center); advanceEventTime(120); up() }
        rule.runOnIdle {
            assertEquals(listOf("emoji"), layout.toolbar)
            assertTrue("settings" in layout.menu)
        }
    }

    @Test fun quickVerticalSwipeWithSomeHorizontalCancelsButHeldVerticalDragReorders() {
        val layout = setTwelve()
        // Quick mainly-vertical swipe (panel pull): no remove, no reorder.
        rule.onNodeWithTag("quick-action-top:emoji", useUnmergedTree = true)
            .performTouchInput { swipe(center, center + Offset(30f, 160f), 200) }
        rule.runOnIdle { assertEquals(twelve, layout().toolbar) }
        // Hold first, then drag down one row: cross-row reorder still works.
        val origin = rule.onNodeWithTag("quick-actions-top-row", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.topLeft
        val first = rule.onNodeWithTag("quick-action-top:float", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center - origin
        rule.onNodeWithTag("quick-actions-top-row", useUnmergedTree = true)
            .performTouchInput {
                down(first); advanceEventTime(250)
                moveBy(Offset(0f, 26f)); advanceEventTime(50)
                moveBy(Offset(0f, 26f)); advanceEventTime(50)
                up()
            }
        rule.runOnIdle {
            assertTrue("held vertical drag should reorder: ${layout().toolbar}",
                layout().toolbar != twelve && layout().toolbar.containsAll(twelve))
        }
    }

    @Test fun previewClearedWhenReorderNormalizedBack() {
        // Parent ignores the reorder (normalized back to original): display must
        // return to saved order, preview must not stick.
        val ids = listOf("settings", "translate", "emoji", "symbol")
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                ToolbarCustomizeView(
                    toolbarButtons = ids, menuButtons = listOf("settings"),
                    keyTextColor = Color.White, backgroundColor = Color.Black,
                    accentColor = Color.Cyan, keyBgColor = Color.DarkGray,
                    onUpdateQuickActions = {}, onDismiss = {},
                    modifier = Modifier.width(390.dp).height(600.dp))
            }
        }
        rule.waitForIdle()
        val before = rule.onNodeWithTag("quick-action-top:settings", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left
        rule.onNodeWithTag("quick-action-top:settings", useUnmergedTree = true)
            .performTouchInput { swipeRight(startX = centerX, endX = centerX + 160f, durationMillis = 400) }
        rule.waitForIdle()
        val after = rule.onNodeWithTag("quick-action-top:settings", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left
        assertEquals(before, after, 1f)
    }

    @Test fun twelveIconsGridAndDotsVisibleAtDefaultHeightFontScale15() {
        var layout by mutableStateOf(QuickActionLayout(twelve, listOf("settings")))
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                Box(Modifier.fillMaxSize()) {
                    ToolbarCustomizeView(
                        toolbarButtons = layout.toolbar, menuButtons = layout.menu,
                        keyTextColor = Color.White, backgroundColor = Color.Black,
                        accentColor = Color.Cyan, keyBgColor = Color.DarkGray,
                        onUpdateQuickActions = { layout = it }, onDismiss = {},
                        modifier = Modifier.width(390.dp).height(360.dp))
                }
            }
        }
        rule.waitForIdle()
        val grid = rule.onNodeWithTag("quick-actions-grid", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val dots = rule.onNodeWithTag("quick-actions-dots", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val cell = rule.onNodeWithTag("quick-action:float", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        println("customize heights: grid=$grid dots=$dots cell=$cell")
        assertTrue("grid clipped: $grid", grid.bottom <= 360f)
        assertTrue("dots clipped: $dots", dots.bottom <= 360f && dots.height > 0f)
        assertTrue("grid cell clipped: $cell", cell.bottom <= dots.top + 1f)
    }
}
