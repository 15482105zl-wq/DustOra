package com.kingzcheung.xime.ui.render

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.speech.SpeakerFilterDecision
import com.kingzcheung.xime.speech.SpeakerFilterProbeState
import com.kingzcheung.xime.speech.SpeakerFilterSegmentEvent
import com.kingzcheung.xime.ui.settings.SpeakerFilterProbePanelContent
import com.kingzcheung.xime.ui.theme.XimeTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * boss 2026-12-24 真机：测一测按下后面板变矮、按钮上移，手指脱离按钮，
 * 稍微动一下就不好使。面板高度与按钮坐标在按下前、认人中、判定段出现、
 * 松手汇总四种状态必须一模一样；按住时手指滑动不取消，松手才结束。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-rCN-w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpeakerFilterProbePanelTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun segment(index: Int, decision: SpeakerFilterDecision) =
        SpeakerFilterSegmentEvent(index, 0.62f, 8.0f, decision, "test")

    private fun screenshot(name: String) {
        System.getenv("CYIME_RENDER_OUT")?.let { out ->
            rule.runOnIdle {
                val view = rule.activity.window.decorView
                val bitmap = android.graphics.Bitmap.createBitmap(
                    view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(bitmap))
                File(out).mkdirs()
                File(out, name).outputStream()
                    .use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    @Test fun panelHeightAndButtonPositionFixedAcrossStates() {
        var state by mutableStateOf(SpeakerFilterProbeState(
            finished = true, failReason = "too_short"))
        var running by mutableStateOf(false)
        var heldMs by mutableStateOf(400L)
        rule.setContent {
            XimeTheme(darkTheme = false, settingsMint = true, followSystemFontScale = true) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
                    .padding(16.dp)) {
                    Box(Modifier.width(360.dp)) {
                        SpeakerFilterProbePanelContent(
                            state = state, running = running, heldMs = heldMs,
                            voiceComm = true, permissionGranted = true,
                            permissionDenied = false, error = null,
                            onHoldStart = {}, onHoldEnd = {}, onRequestPermission = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        val panelBefore = rule.onNodeWithTag("speaker-filter-probe-panel")
            .fetchSemanticsNode().boundsInRoot
        val buttonBefore = rule.onNodeWithTag("speaker-filter-probe-hold")
            .fetchSemanticsNode().boundsInRoot
        screenshot("probe-before.png")

        // 按下认人中：状态行变一行、汇总消失，面板与按钮不许动。
        rule.runOnIdle {
            state = SpeakerFilterProbeState()
            running = true
            heldMs = 1800L
        }
        rule.waitForIdle()
        assertEquals(panelBefore, rule.onNodeWithTag("speaker-filter-probe-panel")
            .fetchSemanticsNode().boundsInRoot)
        assertEquals(buttonBefore, rule.onNodeWithTag("speaker-filter-probe-hold")
            .fetchSemanticsNode().boundsInRoot)
        screenshot("probe-during.png")

        // 判定段逐段出现（十段）：段区内部滚动，面板与按钮不许动。
        rule.runOnIdle {
            state = SpeakerFilterProbeState(
                segments = (0 until 10).map {
                    segment(it, if (it % 3 == 0) SpeakerFilterDecision.BLOCK
                        else SpeakerFilterDecision.PASS)
                },
                recognized = true,
            )
            heldMs = 6800L
        }
        rule.waitForIdle()
        assertEquals(panelBefore, rule.onNodeWithTag("speaker-filter-probe-panel")
            .fetchSemanticsNode().boundsInRoot)
        assertEquals(buttonBefore, rule.onNodeWithTag("speaker-filter-probe-hold")
            .fetchSemanticsNode().boundsInRoot)

        // 松手汇总出现：汇总区预留高填上，面板与按钮不许动。
        rule.runOnIdle {
            state = state.copy(finished = true)
            running = false
        }
        rule.waitForIdle()
        assertEquals(panelBefore, rule.onNodeWithTag("speaker-filter-probe-panel")
            .fetchSemanticsNode().boundsInRoot)
        assertEquals(buttonBefore, rule.onNodeWithTag("speaker-filter-probe-hold")
            .fetchSemanticsNode().boundsInRoot)
        screenshot("probe-after.png")
    }

    @Test fun holdToleratesFingerMovementUntilRelease() {
        var starts = 0
        var ends = 0
        rule.setContent {
            XimeTheme(darkTheme = false, settingsMint = true, followSystemFontScale = true) {
                Box(Modifier.fillMaxSize().padding(16.dp)) {
                    Box(Modifier.width(360.dp)) {
                        SpeakerFilterProbePanelContent(
                            state = SpeakerFilterProbeState(), running = false, heldMs = 0L,
                            voiceComm = false, permissionGranted = true,
                            permissionDenied = false, error = null,
                            onHoldStart = { starts++ }, onHoldEnd = { ends++ },
                            onRequestPermission = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        val node = rule.onNodeWithTag("speaker-filter-probe-hold")
        node.performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(300)
        assertEquals("starts=$starts ends=$ends", 1, starts)
        assertEquals("starts=$starts ends=$ends", 0, ends)
        // 手指滑动、滑出按钮范围都不取消，只有松手结束。
        node.performTouchInput { moveBy(Offset(60f, -40f)) }
        rule.mainClock.advanceTimeBy(300)
        node.performTouchInput { moveBy(Offset(-120f, 90f)) }
        rule.mainClock.advanceTimeBy(300)
        node.performTouchInput { moveBy(Offset(200f, -200f)) }
        rule.mainClock.advanceTimeBy(300)
        assertEquals("starts=$starts ends=$ends", 1, starts)
        assertEquals("starts=$starts ends=$ends", 0, ends)
        node.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(300)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals("starts=$starts ends=$ends", 1, starts)
        assertEquals("starts=$starts ends=$ends", 1, ends)
    }
}
