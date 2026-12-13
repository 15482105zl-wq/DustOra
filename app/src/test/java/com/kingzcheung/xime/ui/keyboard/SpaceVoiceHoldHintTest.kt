package com.kingzcheung.xime.ui.keyboard

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import com.kingzcheung.xime.util.PermissionHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 长按空格说话：真开了麦，空格上就写「正在听…」并带麦克风；没开起来（总开关关着）就不假装在听。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class SpaceVoiceHoldHintTest {
    @get:Rule val rule = createComposeRule()

    private var listening by mutableStateOf(false)

    // 长按空格开语音前要过录音权限（清单第 1 项）：Robolectric 默认没给权限，
    // 不授权 onVoiceToggle 永远调不到，listening 恒为 false。每个用例先授权。
    private fun grantMic() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(PermissionHelper.PERMISSION_RECORD_AUDIO)
    }

    private fun setKey(micStarts: Boolean, swipeCancel: Boolean = false) {
        grantMic()
        rule.setContent {
            CompositionLocalProvider(
                LocalKeyboardInputPreferences provides KeyboardInputPreferences(spaceHold = SpaceHoldAction.VOICE_TOGGLE,
                    cursorGesture = CursorGestureMode.KEYBOARD, voiceSwipeCancel = swipeCancel),
                LocalKeyboardInputActions provides KeyboardInputActions(
                    onVoiceToggle = { if (micStarts) listening = true },
                    onVoiceHoldEnd = { listening = false },
                    isVoiceMode = listening, voiceSticky = listening),
            ) {
                Box(Modifier.size(240.dp, 64.dp)) {
                    SpaceKeyButton(onClick = {}, backgroundColor = Color.White, textColor = Color.Black,
                        modifier = Modifier.testTag("space"))
                }
            }
        }
    }

    /** 某个标签的节点上写着什么（没有这个节点就是空表）；不对时把整棵树带进失败信息，电脑上一眼看出键面是什么样。 */
    private fun texts(tag: String): List<String> = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes()
        .map { node -> node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty() }

    private fun tree(): String = rule.onRoot(useUnmergedTree = true).printToString()

    /**
     * 松手、滑回来这类「退回去」的变化：放开时钟，等手势协程跑完、动画走完再看（时钟停着时只推 500 ms，
     * 电脑上 11-20 两条在这里没等到；放开时钟后和别的键盘测试一样用 waitForIdle 等）。
     */
    private fun settle() {
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    @Test fun `holding space to talk shows that the microphone is listening until release`() {
        setKey(micStarts = true)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("space").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(100L)
        rule.onNodeWithTag("space-voice-hold-hint").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(500L)
        rule.onNodeWithTag("space-voice-hold-hint").assertTextEquals("正在听…")
        rule.onNodeWithTag("space-voice-hold-mic").assertExists()
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        // 松手就结束这次听写（onVoiceHoldEnd），键面回到空格。
        assertFalse("松手后还在听\n${tree()}", listening)
        assertEquals(tree(), emptyList<String>(), texts("space-voice-hold-hint"))
        assertEquals(tree(), 0, rule.onAllNodesWithTag("space-voice-hold-mic", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun `no listening look when the microphone did not start`() {
        setKey(micStarts = false)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("space").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(600L)
        rule.onNodeWithTag("space-voice-hold-mic").assertDoesNotExist()
        rule.onNodeWithTag("space").performTouchInput { up() }
    }

    @Test fun `swipe-to-cancel keeps its hint next to the microphone`() {
        setKey(micStarts = true, swipeCancel = true)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("space").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(600L)
        rule.onNodeWithTag("space-voice-cancel-hint").assertTextEquals("上滑取消")
        rule.onNodeWithTag("space-voice-hold-mic").assertExists()
        rule.onNodeWithTag("space").performTouchInput { up() }
    }

    @Test fun `sliding up warns gradually and only says release-to-cancel past the line`() {
        setKey(micStarts = true, swipeCancel = true)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("space").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(600L)
        // 往上走了半个键高：删除色只是透出来，字还是「上滑取消」。
        rule.onNodeWithTag("space").performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(centerX, -height * 0.5f)) }
        rule.mainClock.advanceTimeBy(100L)
        rule.onNodeWithTag("space-voice-cancel-hint").assertTextEquals("上滑取消")
        // 过了取消线：「松手取消」。
        rule.onNodeWithTag("space").performTouchInput { moveTo(androidx.compose.ui.geometry.Offset(centerX, -height * 1.5f)) }
        rule.mainClock.advanceTimeBy(200L)
        rule.onNodeWithTag("space-voice-cancel-hint").assertTextEquals("松手取消")
        // 滑回来：恢复，松手照常上屏。
        rule.onNodeWithTag("space").performTouchInput { moveTo(center) }
        settle()
        assertEquals(tree(), listOf("上滑取消"), texts("space-voice-cancel-hint"))
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        assertFalse("松手后还在听\n${tree()}", listening)
    }
    // ---- 滑到右上角发送或换行（SpaceVoiceLock） ----
    private var cancelled = false
    private var newlineCalled = false
    private val lock = SpaceVoiceLockState()

    /** 240×164dp 的「键区」，空格在最下面 64dp；锁按钮那一层铺满键区，两把锁在左右上角、取消按钮在中间。 */
    private fun setKeyWithBar(swipeCancel: Boolean, micStarts: Boolean = true) {
        grantMic()
        rule.setContent {
            CompositionLocalProvider(
                LocalKeyboardInputPreferences provides KeyboardInputPreferences(spaceHold = SpaceHoldAction.VOICE_TOGGLE,
                    cursorGesture = CursorGestureMode.KEYBOARD, voiceSwipeCancel = swipeCancel),
                LocalKeyboardInputActions provides KeyboardInputActions(
                    onVoiceToggle = { if (micStarts) listening = !listening },
                    onVoiceHoldEnd = { listening = false },
                    onVoiceHoldCancel = { listening = false; cancelled = true },
                    isVoiceMode = listening, voiceSticky = listening),
                LocalSpaceVoiceLock provides lock,
            ) {
                Box(Modifier.size(240.dp, 164.dp)) {
                    androidx.compose.foundation.layout.Column {
                        Box(Modifier.size(240.dp, 100.dp).testTag("keys"))
                        Box(Modifier.size(240.dp, 64.dp)) {
                            SpaceKeyButton(onClick = {}, backgroundColor = Color.White, textColor = Color.Black,
                                modifier = Modifier.testTag("space"))
                        }
                    }
                    SpaceVoiceLockLayer(lock, Color.Blue, Color.White, Modifier.matchParentSize())
                }
            }
        }
    }

    /** 空格上写的提示，不管挂在哪个标签上（开了上滑取消时挂在 cancel-hint 上）。 */
    private fun hint(): List<String> = texts("space-voice-hold-hint") + texts("space-voice-cancel-hint")

    private fun state(): String = "listening=$listening cancelled=$cancelled newline=$newlineCalled holdAction=${lock.holdAction} " +
        "armed=${lock.armed} side=${lock.side} locked=${lock.locked} " +
        "holding=${lock.holding} host=${lock.host} space=${lock.space}\n${tree()}"

    /**
     * 按住空格到开麦，再分几步滑到 [to]（空格自己的坐标），停稳再看。
     * 电脑上 11-21：时钟停着时一步跳过去，提示没跟上；改成先挪一点、再半路、再到位，最后放开时钟等手势和重组跑完。
     */
    private fun holdAndSlide(expectMic: Boolean = true, to: androidx.compose.ui.test.TouchInjectionScope.() -> androidx.compose.ui.geometry.Offset) {
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("space").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(600L)
        assertTrue("space hold did not start the microphone\n${state()}", listening || !expectMic)
        for (f in listOf(0.05f, 0.5f, 1f)) {
            rule.onNodeWithTag("space").performTouchInput { moveTo(center + (to() - center) * f) }
            rule.mainClock.advanceTimeBy(50L)
        }
        settle()
    }

    // ---- 按住说话面板（SpaceVoiceHoldPanel，2026-12-10 精简改版） ----
    /** 360×164dp 的「键区」，空格只占中间 144dp（真键盘上空格左右各留别的键）：滑出空格左右边、到了顶边以上，才到两边大按钮。 */
    private fun setKeyWithPanel(swipeCancel: Boolean, micStarts: Boolean = true) {
        grantMic()
        rule.setContent {
            CompositionLocalProvider(
                LocalKeyboardInputPreferences provides KeyboardInputPreferences(spaceHold = SpaceHoldAction.VOICE_TOGGLE,
                    cursorGesture = CursorGestureMode.KEYBOARD, voiceSwipeCancel = swipeCancel),
                LocalKeyboardInputActions provides KeyboardInputActions(
                    onVoiceToggle = { if (micStarts) listening = !listening },
                    onVoiceHoldEnd = { listening = false },
                    onVoiceHoldCancel = { listening = false; cancelled = true },
                    onVoiceHoldNewline = { listening = false; newlineCalled = true },
                    isVoiceMode = listening, voiceSticky = listening),
                LocalSpaceVoiceLock provides lock,
            ) {
                Box(Modifier.size(360.dp, 164.dp)) {
                    androidx.compose.foundation.layout.Column {
                        Box(Modifier.size(360.dp, 100.dp).testTag("keys"))
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(144.dp, 64.dp)) {
                                SpaceKeyButton(onClick = {}, backgroundColor = Color.White, textColor = Color.Black,
                                    modifier = Modifier.testTag("space"))
                            }
                        }
                    }
                    SpaceVoiceHoldPanel(lock, Color.Blue, Color.White, Color.Black, false, modifier = Modifier.matchParentSize())
                }
            }
        }
    }

    @Test fun `sliding to the top-right arms send-newline and letting go ends the session with a newline`() {
        setKeyWithPanel(swipeCancel = false)
        // 滑出空格右边、到了顶边以上：右“换行”按钮（boss 2026-12-11 11:24 定，右边改成发送或换行；测试里没有输入框，默认写“换行”）。
        holdAndSlide { androidx.compose.ui.geometry.Offset(width + 40f, -height * 0.4f) }
        assertEquals(state(), listOf("松手换行"), hint())
        rule.onNodeWithTag("space-voice-hold-lock").assertExists()
        rule.onNodeWithTag("space-voice-hold-release-hint").assertTextEquals("松手换行")
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        assertTrue("letting go on the right button ends the session with a newline\n${state()}",
            newlineCalled && !listening && !cancelled && !lock.locked)
    }

    @Test fun `after ending with a newline, tapping space leaves nothing locked`() {
        setKeyWithPanel(swipeCancel = false)
        holdAndSlide { androidx.compose.ui.geometry.Offset(width + 40f, -height * 0.4f) }
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        assertTrue("session ended with a newline\n${state()}", newlineCalled && !listening && !lock.locked)
        // 再点一下空格：没有锁可结束（endsLock 那条路走不到），也不会重新锁上。
        rule.onNodeWithTag("space").performTouchInput { down(center); up() }
        settle()
        assertTrue("tapping space after the session ended leaves nothing locked\n${state()}", !lock.locked)
    }

    @Test fun `the right button wins over swipe-up cancel even above the cancel line`() {
        setKeyWithPanel(swipeCancel = true)
        // 高过取消线（空格顶边以上一个键高），但在右“换行”按钮上：换行，不取消。
        // 空格上只有一个提示位，落在右按钮上就只写“松手换行”（面板底部的提示也是这句），不跟“松手取消”并列。
        holdAndSlide { androidx.compose.ui.geometry.Offset(width + 40f, -height * 1.3f) }
        assertEquals(state(), listOf("松手换行"), hint())
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        assertTrue("the button wins instead of cancelling\n${state()}", newlineCalled && !listening && !cancelled && !lock.locked)
    }

    // 用户 11-22：右上一把锁不对称，左右各一把、中间取消。
    @Test fun `sliding to the top-left arms retract and letting go discards the session`() {
        setKeyWithPanel(swipeCancel = false)
        // 滑出空格左边、到了顶边以上：左“撤回输入”按钮。
        holdAndSlide { androidx.compose.ui.geometry.Offset(-40f, -height * 0.4f) }
        assertEquals(state(), listOf("松手撤回"), hint())
        rule.onNodeWithTag("space-voice-hold-retract").assertExists()
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        assertTrue("letting go on the retract button discards the session\n${state()}", cancelled && !listening)
    }

    @Test fun `straight up past the line still cancels`() {
        setKeyWithBar(swipeCancel = true)
        holdAndSlide { androidx.compose.ui.geometry.Offset(centerX, -height * 1.3f) }
        assertEquals(state(), listOf("松手取消"), hint())
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        assertTrue("straight up past the line cancels\n${state()}", cancelled && !listening && !lock.locked)
    }

    @Test fun `the cancel button floats up between the locks only with swipe-up cancel on`() {
        setKeyWithBar(swipeCancel = true)
        holdAndSlide { androidx.compose.ui.geometry.Offset(centerX, -height * 0.1f) }
        assertEquals(state(), 1, rule.onAllNodesWithTag("space-voice-cancel-button", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(state(), 1, rule.onAllNodesWithTag("space-voice-lock-button", useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        assertTrue("letting go below the line just ends\n${state()}", !listening && !cancelled && !lock.locked)
        assertEquals(state(), 0, rule.onAllNodesWithTag("space-voice-cancel-button", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun `without swipe-up cancel there are only the two locks`() {
        setKeyWithBar(swipeCancel = false)
        holdAndSlide { androidx.compose.ui.geometry.Offset(centerX, -height * 1.3f) }
        assertEquals(state(), 0, rule.onAllNodesWithTag("space-voice-cancel-button", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(state(), 1, rule.onAllNodesWithTag("space-voice-lock-button", useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        assertTrue("the middle without cancel just ends\n${state()}", !listening && !cancelled && !lock.locked)
    }

    // ---- 面板重做（2026-12-13，boss 已批模板）：右药丸发送/换行、识别中收尾态 ----
    private var recognizing by mutableStateOf(false)
    private var rightIsSend by mutableStateOf(false)
    private var internalTarget by mutableStateOf(false)

    private fun setPanelOnly() {
        recognizing = false
        rightIsSend = false
        internalTarget = false
        lock.holding = false
        lock.holdAction = 0
        rule.setContent {
            Box(Modifier.size(360.dp, 300.dp)) {
                SpaceVoiceHoldPanel(lock, Color.Blue, Color.White, Color.Black, false,
                    rightIsSend = rightIsSend, internalTarget = internalTarget, recognizing = recognizing,
                    modifier = Modifier.matchParentSize())
            }
        }
        // 先让首帧组合跑完再翻状态：setContent 后立刻停时钟，面板根本不会组合出来。
        rule.waitForIdle()
    }

    @Test fun `right pill says send with the paper plane when the field can send, newline otherwise`() {
        setPanelOnly()
        rule.runOnIdle { lock.holding = true }
        rule.waitForIdle()
        rule.onNodeWithText("换行", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("space-voice-hold-release-hint").assertTextEquals("松手结束")
        rule.runOnIdle { rightIsSend = true }
        rule.waitForIdle()
        rule.onNodeWithText("发送", useUnmergedTree = true).assertExists()
        rule.runOnIdle { lock.holding = false }
        rule.waitForIdle()
    }

    @Test fun `internal target right pill says end and hint stays release to end`() {
        // 语音写进翻译栏、搜索框等键盘内置框：滑右只结束、不触发宿主发送/换行，药丸和提示都写结束。
        setPanelOnly()
        rule.runOnIdle { internalTarget = true; rightIsSend = true; lock.holding = true }
        rule.waitForIdle()
        rule.onNodeWithText("结束", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("发送", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("换行", useUnmergedTree = true).assertDoesNotExist()
        rule.runOnIdle { lock.holdAction = 1 }
        rule.waitForIdle()
        rule.onNodeWithTag("space-voice-hold-release-hint").assertTextEquals("松手结束")
        rule.runOnIdle { lock.holding = false; lock.holdAction = 0 }
        rule.waitForIdle()
    }

    @Test fun `recognizing shows after release until the result lands, and never on its own`() {
        setPanelOnly()
        // 没按住过（工具栏点按结束那条路）：识别中不自己冒出来。
        rule.runOnIdle { recognizing = true }
        rule.waitForIdle()
        rule.onNodeWithTag("space-voice-hold-recognizing").assertDoesNotExist()
        rule.runOnIdle { recognizing = false; lock.holding = true }
        rule.waitForIdle()
        rule.onNodeWithTag("space-voice-hold-retract").assertExists()
        // 松手后结果还没回来：识别中。
        rule.runOnIdle { lock.holding = false; recognizing = true }
        rule.waitForIdle()
        rule.onNodeWithTag("space-voice-hold-recognizing").assertExists()
        // 结果上屏或出错：识别中消失，面板收起。
        rule.runOnIdle { recognizing = false }
        rule.waitForIdle()
        rule.onNodeWithTag("space-voice-hold-recognizing").assertDoesNotExist()
        rule.onNodeWithTag("space-voice-hold-panel").assertDoesNotExist()
    }

    @Test fun `recognizing gives the keyboard back after about a second and a half`() {
        setPanelOnly()
        rule.runOnIdle { lock.holding = true }
        rule.waitForIdle()
        rule.runOnIdle { lock.holding = false; recognizing = true }
        rule.waitForIdle()
        rule.onNodeWithTag("space-voice-hold-recognizing").assertExists()
        // 结果一直不回来：约 1.5 秒后先收面板，不卡住（发送照旧等结果上屏后执行）。
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1600L)
        rule.mainClock.advanceTimeBy(300L)
        rule.onNodeWithTag("space-voice-hold-recognizing").assertDoesNotExist()
        rule.runOnIdle { recognizing = false }
        settle()
    }

    @Test fun `no lock button and no lock when the microphone did not start`() {
        setKeyWithBar(swipeCancel = false, micStarts = false)
        holdAndSlide(expectMic = false) { androidx.compose.ui.geometry.Offset(width - 4f, -height * 0.4f) }
        assertEquals(state(), 0, rule.onAllNodesWithTag("space-voice-lock-button", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertFalse(state(), lock.lockReady)
        rule.onNodeWithTag("space").performTouchInput { up() }
        settle()
        assertFalse("nothing to lock\n${state()}", lock.locked || listening)
    }
}
