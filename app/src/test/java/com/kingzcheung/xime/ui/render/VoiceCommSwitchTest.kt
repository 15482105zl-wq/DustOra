package com.kingzcheung.xime.ui.render

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.settings.SimpleVoiceContent
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 近场降噪（实验）开关在过滤旁人声音下面，过滤没开时点不动（2026-12-23）。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w880dp-h2600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceCommSwitchTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun nearFieldDenoiseSwitchUnderSpeakerFilterDisabledWhenFilterOff() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeyboardThemes.initFromConfig(context)
        val prefs = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        prefs.edit().remove("stt_speaker_filter_voice_comm_experiment").commit()
        rule.setContent {
            XimeTheme(darkTheme = false, settingsMint = true, followSystemFontScale = true) {
                Box(Modifier.width(400.dp).fillMaxHeight()) {
                    SimpleVoiceContent(onBack = {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("近场降噪（实验）").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("用通话麦克风加降噪，旁边的声音可能会变小，部分手机效果不同。开着时小声说话可能收不到")
            .assertIsDisplayed()
        // Filter is off by default: tapping must not flip the preference.
        rule.onNodeWithText("近场降噪（实验）").performClick()
        rule.waitForIdle()
        assertFalse(prefs.getBoolean("stt_speaker_filter_voice_comm_experiment", false))
    }
}
