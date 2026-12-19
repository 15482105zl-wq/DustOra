package com.kingzcheung.xime.ui

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.PreeditEditCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardView
import com.kingzcheung.xime.ui.keyboard.SymbolInputMode
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import kotlin.math.tan

/** Exercise the actual layouts AND KeyboardView's competing whole-keyboard cursor gesture. */
class KeyboardSwipeIntegrationTest {
    @get:Rule val rule = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = SettingsPreferences.getPrefsPublic(app)
    private val preferenceKeys = listOf("cursor_gesture_mode", "symbol_input_mode", "reverse_symbol_swipe",
        "neighbor_correction", "fourteen_letter_swipe", SettingsPreferences.KEY_SPLIT_KEYBOARD,
        SettingsPreferences.KEY_SHOW_PRESS_BUBBLE,
        // 键上滑动五选一（KeySlides）与它会 reconcile 的旧开关、角标长按时长、字母长按菜单：
        // 都要保存/恢复并显式写死，否则全量顺序或产品默认值一变整组红（2.0.23 实测）。
        "key_slide_chinese_letters", "key_slide_merged", "key_slide_t9", "key_slide_other_letters",
        "glide_typing_v2", "glide_typing_chinese", "t9_glide_typing", "t9_flick_letters",
        "stroke_assist_slide", "keyboard_handwriting",
        "symbol_long_press_seconds_v2", "letter_long_press_menu",
        "symbol_swipe_dp", "fourteen_letter_swipe_dp")
    private var originalPreferences: Map<String, Any?> = emptyMap()
    private val schema = mutableStateOf("rime_ice")
    private val commits = mutableListOf<String>()
    private val cursorMoves = mutableListOf<Int>()
    private data class Layout(val schema: String, val label: String, val symbol: String)
    private val layouts = listOf(Layout("rime_ice", "q", "1"), Layout("pinyin_14jian", "qw", "1"),
        Layout("t9_pinyin", "ABC", "2"))

    @Before fun before() {
        originalPreferences = preferenceKeys.associateWith { prefs.all[it] }
        // 12-13 起键上滑动按键盘五选一：角标滑动只在选 CORNER（合并键 KEY_LETTERS）时存在，
        // 选 CURSOR 时角标改长按。旧写法 cursor_gesture_mode=KEYBOARD 会被 reconcile 成
        // 所有键盘 CURSOR，斜向竖滑就不再出角标（2.0.23 三条同源）。这里显式选角标，
        // 旧开关写成与选择一致的样子，免得 reconcile 又把选择改回去；横滑移光标单独那条再切 CURSOR。
        prefs.edit().putString("cursor_gesture_mode", "NONE")
            .putString("key_slide_chinese_letters", "CORNER")
            .putString("key_slide_merged", "KEY_LETTERS")
            .putString("key_slide_t9", "CORNER")
            .putString("key_slide_other_letters", "CORNER")
            .putBoolean("glide_typing_v2", false).putBoolean("glide_typing_chinese", false)
            .putBoolean("t9_glide_typing", false).putBoolean("t9_flick_letters", false)
            .putBoolean("stroke_assist_slide", false).putBoolean("keyboard_handwriting", false)
            .putString("symbol_input_mode", SymbolInputMode.SWIPE_UP.name)
            .putBoolean("reverse_symbol_swipe", false).putBoolean("neighbor_correction", false)
            .putBoolean("fourteen_letter_swipe", true)
            // 角标长按显式 0.3 秒（产品默认已改 0.5 秒），320ms 到点断言不靠默认值。
            .putFloat("symbol_long_press_seconds_v2", 0.3f)
            // 字母长按菜单默认关，长按弹窗那条要显式开。
            .putBoolean("letter_long_press_menu", true)
            // 上下滑角标距离显式 50dp、14 键左右选字母 24dp：别的用例改过的值不能带进来，
            // 否则斜向竖滑够不着角标阈值、被左右选字母抢走。
            .putFloat("symbol_swipe_dp", 50f).putFloat("fourteen_letter_swipe_dp", 24f)
            .putBoolean(SettingsPreferences.KEY_SPLIT_KEYBOARD, false)
            .putBoolean(SettingsPreferences.KEY_SHOW_PRESS_BUBBLE, false).commit()
        KeysConfigHelper.loadConfig(app)
        KeysConfigHelper.setActiveKeyboardSchema("rime_ice")
    }

    @After fun after() {
        rule.mainClock.autoAdvance = true
        prefs.edit().also { edit -> originalPreferences.forEach { (name, value) ->
            when (value) {
                is String -> edit.putString(name, value)
                is Boolean -> edit.putBoolean(name, value)
                is Float -> edit.putFloat(name, value)
                else -> edit.remove(name)
            }
        } }.commit()
        KeysConfigHelper.setActiveKeyboardSchema("rime_ice")
    }

    private fun show() {
        rule.setContent {
            val configuration = Configuration(LocalConfiguration.current).apply {
                screenWidthDp = 600; screenHeightDp = 800
                orientation = Configuration.ORIENTATION_PORTRAIT
            }
            CompositionLocalProvider(LocalDensity provides Density(1f), LocalConfiguration provides configuration) {
                MaterialTheme {
                    Box(Modifier.requiredSize(600.dp, 700.dp).testTag("swipe-host"), contentAlignment = Alignment.Center) {
                        key(schema.value) {
                            val vm = remember { KeyboardViewModel(app) }
                            KeyboardView(vm,
                                KeyboardUiState(currentSchemaId = schema.value, keyboardHeightDp = 320,
                                    keyboardWidthDp = 360, fixedWidthDp = 360, isDarkTheme = true),
                                KeyboardCallbacks(onKeyPress = { text, _ -> commits += "key:$text" },
                                    onCandidateSelect = {}, onCommitText = { commits += "literal:$it" },
                                    onCursorMove = { cursorMoves += it },
                                    preeditEdit = PreeditEditCallbacks(
                                        // Do not invoke Rime if a failed T9 gesture becomes an ordinary digit tap.
                                        onPreeditKeyInput = { commits += "preedit:$it"; true },
                                    )),
                                modifier = Modifier.size(360.dp, 320.dp).testTag("swipe-keyboard"))
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun activate(layout: Layout, reverse: Boolean = false, mode: SymbolInputMode = SymbolInputMode.SWIPE_UP) {
        rule.runOnIdle {
            prefs.edit().putBoolean("reverse_symbol_swipe", reverse).putString("symbol_input_mode", mode.name).commit()
            KeysConfigHelper.setActiveKeyboardSchema(layout.schema)
            schema.value = layout.schema
        }
        rule.waitForIdle()
        rule.onNodeWithText(layout.label, ignoreCase = true, useUnmergedTree = true).assertIsDisplayed()
        rule.runOnIdle { commits.clear(); cursorMoves.clear() }
    }

    private fun startOf(layout: Layout): Offset {
        val host = rule.onNodeWithTag("swipe-host").fetchSemanticsNode().boundsInRoot
        return rule.onNodeWithText(layout.label, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center - host.topLeft
    }

    @Test fun diagonalVerticalSelectionSurvivesOtherKeysAndLeavingTheKeyboardForEveryLayout() {
        show()
        for (layout in layouts) for (reverse in listOf(false, true)) for (angle in listOf(0.0, 20.0, 40.0)) {
            activate(layout, reverse)
            val start = startOf(layout)
            val direction = if (reverse) -1f else 1f
            // The first move has a definite vertical intent; the second crosses the entire keyboard.
            val initial = Offset((tan(Math.toRadians(angle)) * 75f).toFloat(), direction * 75f)
            for (outsideX in listOf(580f, 20f)) {
                rule.runOnIdle { commits.clear(); cursorMoves.clear() }
                rule.onNodeWithTag("swipe-host").performTouchInput {
                    down(start); moveTo(start + initial)
                    moveTo(Offset(outsideX, start.y + direction * 80f)); up()
                }
                rule.runOnIdle {
                    val case = "${layout.schema} reverse=$reverse angle=$angle outside=$outsideX"
                    assertEquals(case, listOf("literal:${layout.symbol}"), commits)
                    assertTrue("$case must not move the application's cursor", cursorMoves.isEmpty())
                }
            }
        }
    }

    @Test fun verticalBacktrackingCancelsWithoutTypingOrMovingTheApplicationCursor() {
        show()
        for (layout in layouts) for (reverse in listOf(false, true)) {
            activate(layout, reverse)
            val start = startOf(layout)
            val dy = if (reverse) -80f else 80f
            rule.onNodeWithTag("swipe-host").performTouchInput {
                down(start); moveTo(start + Offset(20f, dy))
                moveTo(Offset(580f, start.y + dy)); moveTo(start); up()
            }
            rule.runOnIdle {
                assertTrue("${layout.schema} reversal must cancel, not type the centre key", commits.isEmpty())
                assertTrue(cursorMoves.isEmpty())
            }
        }
    }

    @Test fun deliberateHorizontalQwertyGestureStillMovesTheCursor() {
        // 横滑移光标是五选一里的 CURSOR，和角标滑动不能在同一键盘同时选：这条单独切过去。
        // cursor_gesture_mode 一并写 KEYBOARD，和选择一致，免得 reconcile 把 CURSOR 关回去。
        prefs.edit().putString("key_slide_chinese_letters", "CURSOR")
            .putString("cursor_gesture_mode", "KEYBOARD").commit()
        show(); activate(layouts.first())
        val start = startOf(layouts.first())
        rule.onNodeWithTag("swipe-host").performTouchInput {
            down(start); moveTo(start + Offset(90f, 0f)); moveTo(start + Offset(140f, 0f)); up()
        }
        rule.runOnIdle { assertTrue(commits.isEmpty()); assertTrue(cursorMoves.sum() > 0) }
    }

    @Test fun longPressSymbolModeCommitsOnceWithoutTheOldChoicePopup() {
        show()
        for (layout in layouts) {
            activate(layout, mode = SymbolInputMode.LONG_PRESS)
            val start = startOf(layout)
            rule.mainClock.autoAdvance = false
            rule.onNodeWithTag("swipe-host").performTouchInput { down(start) }
            rule.mainClock.advanceTimeBy(320L)
            rule.runOnIdle { assertEquals(listOf("literal:${layout.symbol}"), commits) }
            // 用户 11-08：到点已经输入，气泡显示输入的角标（不是松手才选的菜单），松手消失。
            rule.onNodeWithTag("key-choice-popup").assertExists()
            rule.onNodeWithTag("swipe-host").performTouchInput { moveTo(Offset(580f, start.y + 80f)); up() }
            rule.runOnIdle { assertEquals(listOf("literal:${layout.symbol}"), commits); assertTrue(cursorMoves.isEmpty()) }
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag("key-choice-popup").assertDoesNotExist()
            rule.mainClock.autoAdvance = true
        }
    }

    @Test fun actualLongPressPopupKeepsTheOriginalTouchStreamAndCommitsUppercaseExactlyOnce() {
        show(); activate(layouts.first())
        val start = startOf(layouts.first())
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("swipe-host").performTouchInput { down(start) }
        rule.mainClock.advanceTimeBy(450L)
        rule.onNodeWithTag("key-choice-popup").assertIsDisplayed()
        rule.runOnIdle { assertTrue(commits.isEmpty()) }
        // 11-24 菜单改版：默认项 Q 锚在手指下、每格约 34dp，不再是旧的「弹窗右侧 80% 处选大写」。
        // 横挪一格再挪回锚点松手，仍是同一根手指的原始触摸流，松手只提交一次大写。
        rule.onNodeWithTag("swipe-host").performTouchInput {
            moveTo(start + Offset(40f, 0f)); moveTo(start); up()
        }
        rule.runOnIdle { assertEquals(listOf("literal:Q"), commits); assertTrue(cursorMoves.isEmpty()) }
        // Release already cleared the bubble state; with the clock paused, removing the popup needs one frame.
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithTag("key-choice-popup").assertDoesNotExist()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("swipe-host").performTouchInput { down(start); up() }
        rule.runOnIdle { assertEquals(listOf("literal:Q", "key:q"), commits) }
    }
}
