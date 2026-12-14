package com.kingzcheung.xime.ui.render

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.keyboard.QuickActionLayout
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardView
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import com.kingzcheung.xime.rime.T9InputController
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.AppFonts
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.spy
import org.mockito.kotlin.whenever
import java.io.File

/**
 * 菜单排序（boss 2026-12-14 定）：「在菜单里直接编辑」开着时长按格子直接拖，松手保存；
 * 没有铅笔、没有勾号。关着时长按不拖。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InlineQuickActionRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    // 菜单内编辑默认关，这组测试测的是打开后的行为。
    @Before fun enableInlineEditing() {
        SettingsPreferences.setInlineQuickActionEditing(ApplicationProvider.getApplicationContext<Application>(), true)
    }

    private fun setKeyboard(
        menuButtons: List<String> = listOf("settings", "voice"),
        onSaved: (QuickActionLayout) -> Unit = {},
    ): () -> QuickActionLayout? {
        val app = ApplicationProvider.getApplicationContext<Application>()
        KeysConfigHelper.loadConfig(app)
        KeyboardThemes.initFromConfig(app)
        AppFonts.initialize(app)
        val vm = spy(KeyboardViewModel(app))
        vm.showOverlay(OverlayRoute.Menu)
        var state by mutableStateOf(KeyboardUiState(
            toolbarButtons = listOf("emoji", "clipboard"), menuButtons = menuButtons))
        var saved: QuickActionLayout? = null
        val callbacks = KeyboardCallbacks(onKeyPress = { _, _ -> }, onCandidateSelect = {},
            onUpdateQuickActions = { saved = it; onSaved(it)
                state = state.copy(toolbarButtons = it.toolbar, menuButtons = it.menu) })
        doReturn(mock<T9InputController>()).whenever(vm).bindT9Controller(callbacks)
        rule.setContent {
            MaterialTheme {
                KeyboardView(vm, state, callbacks, Modifier.width(360.dp).height(300.dp),
                    inputSessionManagedByHost = true)
            }
        }
        return { saved }
    }

    @Test fun noPencilOrSaveButtonAndHideSlotStaysPut() {
        setKeyboard()
        rule.onNodeWithContentDescription("编辑排列").assertDoesNotExist()
        rule.onNodeWithContentDescription("保存排列").assertDoesNotExist()
        rule.onNodeWithTag("toolbar-hide").assertIsDisplayed()
        rule.onNodeWithTag("menu-item:settings").assertIsDisplayed()
        rule.onNodeWithTag("menu-item:voice").assertIsDisplayed()
        // 不使用区和显隐角标都不出现，格子数不变。
        rule.onNodeWithTag("quick-action-visibility:voice", useUnmergedTree = true).assertDoesNotExist()
        val view = rule.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { view.draw(android.graphics.Canvas(image)) }
        val output = File("build/reports/inline-quick-action-menu.png")
        output.parentFile?.mkdirs()
        output.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun emptyMenuShowsNoEditEntry() {
        setKeyboard(menuButtons = emptyList())
        rule.onNodeWithContentDescription("编辑排列").assertDoesNotExist()
        rule.onNodeWithContentDescription("保存排列").assertDoesNotExist()
        rule.onNodeWithTag("toolbar-hide").assertIsDisplayed()
    }

    @Test fun longPressMenuCellDragReordersAndSavesOnDrop() {
        val saved = setKeyboard()
        val source = rule.onNodeWithTag("menu-item:settings").fetchSemanticsNode().boundsInRoot.center
        val target = rule.onNodeWithTag("menu-item:voice").fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { down(source); advanceEventTime(700); moveTo(target); up() }
        rule.runOnIdle {
            assertEquals(listOf("voice", "settings"), saved()?.menu)
            assertEquals(listOf("emoji", "clipboard"), saved()?.toolbar)
        }
        rule.onNodeWithTag("menu-item:voice").assertIsDisplayed()
        val voiceLeft = rule.onNodeWithTag("menu-item:voice").fetchSemanticsNode().boundsInRoot.left
        val settingsLeft = rule.onNodeWithTag("menu-item:settings").fetchSemanticsNode().boundsInRoot.left
        assertTrue("松手后语音应在设置前面", voiceLeft < settingsLeft)
    }

    @Test fun longPressDragMenuCellToToolbarSavesOnDrop() {
        val saved = setKeyboard()
        val source = rule.onNodeWithTag("menu-item:voice").fetchSemanticsNode().boundsInRoot.center
        val target = rule.onNodeWithContentDescription("剪贴板").fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { down(source); advanceEventTime(700); moveTo(target); up() }
        rule.runOnIdle {
            assertEquals(listOf("emoji", "voice", "clipboard"), saved()?.toolbar)
            assertEquals(listOf("settings"), saved()?.menu)
        }
    }

    @Test fun otherMenuCardsMoveThroughIntermediatePositionsWhileDragging() {
        val saved = setKeyboard()
        val source = rule.onNodeWithTag("menu-item:settings").fetchSemanticsNode().boundsInRoot.center
        val target = rule.onNodeWithTag("menu-item:voice").fetchSemanticsNode().boundsInRoot.center
        val voiceBefore = rule.onNodeWithTag("menu-visual:voice", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center.x
        rule.mainClock.autoAdvance = false
        rule.onRoot().performTouchInput { down(source); advanceEventTime(700); moveTo(target) }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(70)
        val voiceDuring = rule.onNodeWithTag("menu-visual:voice", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center.x
        rule.mainClock.advanceTimeBy(300)
        val voiceAfter = rule.onNodeWithTag("menu-visual:voice", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.center.x
        assertTrue("卡片应先从原位置滑出：$voiceBefore → $voiceDuring", voiceDuring < voiceBefore - 1f)
        assertTrue("卡片应经过中间位置：$voiceDuring → $voiceAfter", voiceDuring > voiceAfter + 1f)
        // 拖动中的预览跟随手指。
        val preview = rule.onNodeWithTag("quick-action-drag-preview").fetchSemanticsNode().boundsInRoot.center
        assertTrue("拖动中的卡片应跟随手指：$preview / $target", (preview - target).getDistance() < 40f)
        rule.onRoot().performTouchInput { up() }
        rule.mainClock.advanceTimeBy(300)
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { assertEquals(listOf("voice", "settings"), saved()?.menu) }
    }

    @Test fun switchOffLongPressDoesNotDrag() {
        SettingsPreferences.setInlineQuickActionEditing(
            ApplicationProvider.getApplicationContext<Application>(), false)
        val saved = setKeyboard()
        val source = rule.onNodeWithTag("menu-item:settings").fetchSemanticsNode().boundsInRoot.center
        val target = rule.onNodeWithTag("menu-item:voice").fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput { down(source); advanceEventTime(700); moveTo(target); up() }
        rule.runOnIdle { assertNull("开关关着长按不拖、不保存", saved()) }
    }
}
