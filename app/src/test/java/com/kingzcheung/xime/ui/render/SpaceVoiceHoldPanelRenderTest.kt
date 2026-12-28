package com.kingzcheung.xime.ui.render

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.keyboard.LocalKeyGapLightVoice
import com.kingzcheung.xime.ui.keyboard.SpaceVoiceHoldPanel
import com.kingzcheung.xime.ui.keyboard.SpaceVoiceLockState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 按住说话面板浅/深 x 静止/说话四态渲染（boss 2026-12-14 要图核对）：截图落 build/reports，
 * 断言翼片/波形/提示都在、底色明暗对、波形青蓝像素画出来了。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpaceVoiceHoldPanelRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun render(dark: Boolean, level: Float, name: String, holdAction: Int = 0,
        internalTarget: Boolean = false, speakerFilterRejected: Boolean = false,
        rightLabel: String = "发送", hint: String = "松手结束", cancelArmed: Boolean = false) {
        val state = SpaceVoiceLockState().apply { holding = true; this.holdAction = holdAction; this.cancelArmed = cancelArmed }
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalKeyGapLightVoice provides { level }) {
                    Box(Modifier.width(360.dp).height(300.dp)) {
                        SpaceVoiceHoldPanel(
                            state = state,
                            accent = if (dark) Color(0xFFE0E0E0) else Color(0xFF454545),
                            surface = if (dark) Color(0xFF1C1C1E) else Color.White,
                            textColor = if (dark) Color(0xFFE0E0E0) else Color(0xFF454545),
                            isDark = dark,
                            rightIsSend = true,
                            internalTarget = internalTarget,
                            speakerFilterRejected = speakerFilterRejected,
                            onDisableSpeakerFilter = {},
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(400)
        rule.onNodeWithTag("space-voice-hold-panel").assertIsDisplayed()
        rule.onNodeWithTag("space-voice-hold-waveform").assertIsDisplayed()
        // 2026-12-28 布局照模板第一版：胶囊中心上移到约 0.53H（300dp 面板约 159），
        // 声波缩小一圈（高约 0.11H=33），松手提示位置不动（约 0.895H）。
        val capsule = rule.onNodeWithTag("space-voice-hold-retract").fetchSemanticsNode().boundsInRoot
        assertTrue("胶囊应上移：centerY=${capsule.center.y}", capsule.center.y in 141f..177f)
        val wave = rule.onNodeWithTag("space-voice-hold-waveform").fetchSemanticsNode().boundsInRoot
        assertTrue("声波应缩小：height=${wave.height}", wave.height in 27f..39f)
        val hintBounds = rule.onNodeWithTag("space-voice-hold-release-hint").fetchSemanticsNode().boundsInRoot
        assertTrue("松手提示不动：top=${hintBounds.top}", hintBounds.top > 250f)
        rule.onNodeWithText("撤回输入").assertIsDisplayed()
        rule.onNodeWithText(rightLabel).assertIsDisplayed()
        rule.onNodeWithText(hint).assertIsDisplayed()
        if (speakerFilterRejected) {
            rule.onNodeWithTag("space-voice-disable-speaker-filter").assertIsDisplayed()
        }
        val view = rule.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { view.draw(android.graphics.Canvas(image)) }
        val output = File("build/reports/$name.png")
        output.parentFile?.mkdirs()
        output.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // 左上角是面板底：浅色亮、深色暗。
        val corner = image.getPixel(6, 6)
        val cornerLum = (android.graphics.Color.red(corner) + android.graphics.Color.green(corner) +
            android.graphics.Color.blue(corner)) / 3
        if (dark) assertTrue("深色面板底应暗：$cornerLum", cornerLum < 80)
        else assertTrue("浅色面板底应亮：$cornerLum", cornerLum > 200)
        // 波形青→蓝→靛：全图蓝主导像素够数。
        var blue = 0
        for (x in 0 until image.width) for (y in 0 until image.height) {
            val p = image.getPixel(x, y)
            if (android.graphics.Color.blue(p) >= 150 &&
                android.graphics.Color.blue(p) - android.graphics.Color.red(p) >= 60) blue++
        }
        assertTrue("波形应画出来：blue=$blue", blue > 50)
    }

    @Test fun lightIdle() = render(dark = false, level = 0f, name = "voice-panel-light-idle")
    @Test fun lightSpeaking() = render(dark = false, level = 0.85f, name = "voice-panel-light-speaking")
    @Test fun darkIdle() = render(dark = true, level = 0f, name = "voice-panel-dark-idle")
    @Test fun darkSpeaking() = render(dark = true, level = 0.85f, name = "voice-panel-dark-speaking")

    // 滑到左边变色提示、松手撤回；滑到右边（内部输入框写结束）松手结束。
    @Test fun lightArmedRetract() = render(dark = false, level = 0.85f,
        name = "voice-panel-light-armed-retract", holdAction = -1, hint = "松手撤回")
    @Test fun darkArmedInternalEnd() = render(dark = true, level = 0.85f,
        name = "voice-panel-dark-armed-internal", holdAction = 1,
        internalTarget = true, rightLabel = "结束", hint = "松手结束")
    // 中间缺口上滑取消已到位：底部写「松手取消」，与松手丢句的结算一致，不再写「松手结束」。
    @Test fun lightCancelArmedHint() = render(dark = false, level = 0.85f,
        name = "voice-panel-light-cancel-armed", cancelArmed = true, hint = "松手取消")
    // 滑到左右时取消提示让位：照旧写撤回/换行（结算优先级左右先于取消）。
    @Test fun lightCancelArmedButRetractHint() = render(dark = false, level = 0.85f,
        name = "voice-panel-light-cancel-retract", holdAction = -1,
        cancelArmed = true, hint = "松手撤回")
    @Test fun lightCancelArmedButNewlineHint() = render(dark = false, level = 0.85f,
        name = "voice-panel-light-cancel-newline", holdAction = 1,
        cancelArmed = true, hint = "松手发送")
    // 过滤没认出本人：可点的关闭过滤提示在。
    @Test fun lightFilterRejected() = render(dark = false, level = 0.85f,
        name = "voice-panel-light-filter-rejected", speakerFilterRejected = true)
}
