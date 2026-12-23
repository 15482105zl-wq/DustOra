package com.kingzcheung.xime.ui.render

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.settings.SimpleVoiceContent
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 测一测（实验）行在近场降噪下面；过滤没开/模型没下好时点行提示先打开并下载。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w880dp-h2600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpeakerFilterProbeRowTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun probeRowUnderNearFieldShowsHintWhenFilterOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeyboardThemes.initFromConfig(context)
        val prefs = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        // 过滤默认关、声纹模型没下载：点测一测只提示，不进面板。
        prefs.edit().remove("stt_speaker_isolation").commit()
        rule.setContent {
            XimeTheme(darkTheme = false, settingsMint = true, followSystemFontScale = true) {
                Box(Modifier.width(400.dp).fillMaxHeight()) {
                    SimpleVoiceContent(onBack = {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("近场降噪（实验）").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("测一测（实验）").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("按住说话，看每段相似度、电平差和放行还是拦下，只显示数字不保存")
            .assertIsDisplayed()
        rule.onNodeWithText("测一测（实验）").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("请先打开过滤旁人声音并下载声纹模型，再来测。").assertIsDisplayed()
    }
}
