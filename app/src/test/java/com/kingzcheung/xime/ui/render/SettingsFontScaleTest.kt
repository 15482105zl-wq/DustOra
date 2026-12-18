package com.kingzcheung.xime.ui.render

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.model.BuiltinModelCatalog
import com.kingzcheung.xime.model.CandidateModelCatalog
import com.kingzcheung.xime.model.DeviceModelTier
import com.kingzcheung.xime.model.SetupAnswers
import com.kingzcheung.xime.model.SetupFacts
import com.kingzcheung.xime.model.SetupGuidePlanner
import com.kingzcheung.xime.model.VoiceUse
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.ui.settings.AdvancedSettingsContent
import com.kingzcheung.xime.ui.settings.SettingsMainContent
import com.kingzcheung.xime.ui.settings.SetupGuideContent
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 设置页跟随系统字体：1.5 倍下首页与快速设置能渲染，关键入口仍在。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w880dp-h2600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsFontScaleTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun homeAtFontScale15() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeyboardThemes.initFromConfig(context)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                XimeTheme(darkTheme = false, settingsMint = true, followSystemFontScale = true) {
                    Box(Modifier.width(400.dp).fillMaxHeight()) {
                        SettingsMainContent(
                            onNavigateToSchema = {}, onNavigateToTheme = {}, onNavigateToKeyEffect = {},
                            onNavigateToLayoutDisplay = {}, onNavigateToDictionary = {}, onNavigateToPlugins = {},
                            onNavigateToSmartPrediction = {}, onNavigateToSpeechToText = {}, onNavigateToAbout = {},
                        )
                    }
                }
            }
        }
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithText("快速设置").performScrollTo().assertIsDisplayed()
    }

    @Test fun setupGuideAtFontScale15() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeyboardThemes.initFromConfig(context)
        val mb = 1024L * 1024
        val bundled = setOf(SpeechModelCatalog.SENSEVOICE, BuiltinModelCatalog.SPEAKER_MODEL,
            "ochwpro", CandidateModelCatalog.NGRAM)
        val sizes = mapOf(SpeechModelCatalog.SENSEVOICE to 228 * mb,
            BuiltinModelCatalog.SPEAKER_MODEL to 27 * mb, "ochwpro" to 7 * mb,
            CandidateModelCatalog.NGRAM to 203 * mb, CandidateModelCatalog.NGRAM_SMALL to 105 * mb,
            SpeechModelCatalog.PARAFORMER to 226 * mb, SpeechModelCatalog.XASR to 136 * mb)
        val facts = SetupFacts(DeviceModelTier.ENHANCED,
            performanceTier = com.kingzcheung.xime.runtime.adaptation.PerformanceTier.HIGH,
            memoryBytes = 8 * 1024 * mb, cores = 8, maxCpuKHz = 3_200_000,
            soc = "Qualcomm SM8550", freeBytes = 45 * 1024 * mb, metered = false, language = "中文",
            installed = bundled.associateWith { sizes.getValue(it) }, inPackage = bundled, sizes = sizes)
        rule.setContent {
            var answers by remember { mutableStateOf(SetupAnswers(VoiceUse.OFTEN, t9 = false, caption = false)) }
            val plan = SetupGuidePlanner.plan(facts, answers)
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                XimeTheme(darkTheme = false, settingsMint = true, followSystemFontScale = true) {
                    Box(Modifier.width(400.dp).fillMaxHeight()) {
                        SetupGuideContent(facts, plan, emptySet(), allowMetered = false, applying = false,
                            result = null, firstRun = false, onAnswers = { answers = it },
                            onToggleRemove = { _, _ -> }, onAllowMetered = {}, onApply = {}, onSkip = {}, onDone = {})
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("按推荐设置").performScrollTo().assertIsDisplayed()
    }

    @Test fun advancedAtFontScale15() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeyboardThemes.initFromConfig(context)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                XimeTheme(darkTheme = false, settingsMint = true, followSystemFontScale = true) {
                    Box(Modifier.width(400.dp).fillMaxHeight()) {
                        AdvancedSettingsContent(onBack = {}, onNavigateToRoute = {})
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("语音转文本、口水词、纠错、屏蔽外放音、本地模型").assertIsDisplayed()
        rule.onNodeWithText("AI 改写、翻译、插件、性能与省电、界面语言、关于").performScrollTo().assertIsDisplayed()
    }
}
