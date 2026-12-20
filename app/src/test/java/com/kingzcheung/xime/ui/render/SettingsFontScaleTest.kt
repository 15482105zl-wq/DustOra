package com.kingzcheung.xime.ui.render

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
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
import com.kingzcheung.xime.ui.settings.AboutContent
import com.kingzcheung.xime.ui.settings.AdvancedSettingsContent
import com.kingzcheung.xime.ui.settings.LogViewerScreen
import com.kingzcheung.xime.ui.settings.SettingsMainContent
import com.kingzcheung.xime.ui.settings.SettingsRoutes
import com.kingzcheung.xime.ui.settings.SetupGuideContent
import com.kingzcheung.xime.ui.settings.SimpleKeyboardContent
import com.kingzcheung.xime.ui.settings.SimpleVoiceContent
import com.kingzcheung.xime.ui.settings.StorageSpaceScreen
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 设置页跟随系统字体：1.5 倍下首页与快速设置能渲染，关键入口仍在；
 * 最大字体 2.0 倍下首页、语音、键盘、存储空间、日志查看器、关于六页
 * 关键按钮仍在、能滚动到、点了真跳转（不只看文字在不在）。
 */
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
        rule.onNodeWithText("词库、智能联想在键盘页更多设置").assertIsDisplayed()
        rule.onNodeWithText("扩展、全部插件和已装插件的设置").performScrollTo().assertIsDisplayed()
    }

    /** 最大字体 2.0：400dp 宽（普通手机）下渲染一页。 */
    private fun setContentAtFontScale20(content: @Composable () -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeyboardThemes.initFromConfig(context)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2.0f)) {
                XimeTheme(darkTheme = false, settingsMint = true, followSystemFontScale = true) {
                    Box(Modifier.width(400.dp).fillMaxHeight()) { content() }
                }
            }
        }
    }





    // 最大字体 2.0 四页（首页/语音/键盘/关于）：和下面存储/日志两页同一套写法
    // （createAndroidComposeRule + XimeTheme + 400dp 盒子），时钟手动推进
    // （首页 0.5 秒刷新循环、玻璃动画让自动推进等不到空闲，同 SettingsHomeRenderTest），
    // 节点在未合并语义树里找，找不到时把整棵树打进失败信息，不许假绿。
    private fun advanceClock() {
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1500)
    }

    private fun assertTextExists(text: String) {
        val nodes = rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue("找不到「$text」，语义树：\n" + rule.onRoot(useUnmergedTree = true).printToString(),
            nodes.isNotEmpty())
    }

    @Test fun homeAtFontScale20() {
        var route: String? = null
        setContentAtFontScale20 {
            SettingsMainContent(
                onNavigateToSchema = {}, onNavigateToTheme = {}, onNavigateToKeyEffect = {},
                onNavigateToLayoutDisplay = {}, onNavigateToDictionary = {}, onNavigateToPlugins = {},
                onNavigateToSmartPrediction = {}, onNavigateToSpeechToText = {}, onNavigateToAbout = {},
                onNavigateToRoute = { route = it },
            )
        }
        advanceClock()
        assertTextExists("快速设置")
        rule.onNodeWithTag("simple-row:快速设置", useUnmergedTree = true)
            .assertExists().assertHasClickAction().performScrollTo().performClick()
        assertEquals(SettingsRoutes.SetupGuide, route)
    }

    @Test fun voiceAtFontScale20() {
        var route: String? = null
        setContentAtFontScale20 {
            SimpleVoiceContent(onBack = {}, onNavigateToRoute = { route = it })
        }
        advanceClock()
        assertTextExists("语音怎么出字")
        rule.onNodeWithTag("voice-simple:RECOMMENDED", useUnmergedTree = true)
            .assertExists().assertHasClickAction()
        assertTextExists("高准确模式")
        rule.onNodeWithTag("simple-row:本地模型", useUnmergedTree = true)
            .assertExists().assertHasClickAction().performScrollTo().performClick()
        assertEquals(SettingsRoutes.ModelLocal, route)
    }

    @Test fun keyboardAtFontScale20() {
        var route: String? = null
        setContentAtFontScale20 {
            SimpleKeyboardContent(onBack = {}, onNavigateToRoute = { route = it })
        }
        advanceClock()
        assertTextExists("中文输入")
        rule.onNodeWithTag("simple-row:中文输入", useUnmergedTree = true)
            .assertExists().assertHasClickAction().performScrollTo().performClick()
        assertEquals(SettingsRoutes.ChineseInput, route)
    }

    @Test fun aboutAtFontScale20() {
        var storageOpens = 0
        setContentAtFontScale20 {
            AboutContent(onBack = {}, onNavigateToPrivacy = {}, onNavigateToLicenses = {},
                onNavigateToStorageSpace = { storageOpens++ })
        }
        advanceClock()
        assertTextExists("存储空间")
        rule.onNode(hasClickAction() and hasAnyDescendant(hasText("存储空间")), useUnmergedTree = true)
            .assertExists().performScrollTo().performClick()
        assertEquals(1, storageOpens)
        // 界面语言在关于页「显示」组（标题「界面语言 · Language」），最大字体下也要在。
        assertTextExists("界面语言")
    }

    @Test fun storageAtFontScale20() {
        var performanceOpens = 0
        setContentAtFontScale20 {
            StorageSpaceScreen(onBack = {}, onNavigateToPerformance = { performanceOpens++ })
        }
        rule.waitForIdle()
        rule.onNodeWithText("存储空间").assertExists()
        rule.onNodeWithContentDescription("返回").assertExists()
        // 首屏「语音模型空闲…」一行点跳性能与省电：不依赖异步扫描结果，2.0 倍下要能滚到、能点。
        rule.onNodeWithTag("storage-voice-idle-status")
            .assertExists().assertHasClickAction().performClick()
        assertEquals(1, performanceOpens)
    }

    @Test fun logViewerAtFontScale20() {
        var backs = 0
        setContentAtFontScale20 {
            LogViewerScreen(onBack = { backs++ })
        }
        rule.waitForIdle()
        rule.onNodeWithText("日志查看器").assertExists()
        rule.onNodeWithContentDescription("刷新").assertExists()
        rule.onNode(hasClickAction() and
            (hasContentDescription("返回") or hasAnyDescendant(hasContentDescription("返回"))))
            .assertExists().performClick()
        assertEquals(1, backs)
    }

}

private infix fun SemanticsMatcher.and(other: SemanticsMatcher): SemanticsMatcher =
    SemanticsMatcher("($description) and (${other.description})") { matches(it) && other.matches(it) }

private infix fun SemanticsMatcher.or(other: SemanticsMatcher): SemanticsMatcher =
    SemanticsMatcher("($description) or (${other.description})") { matches(it) || other.matches(it) }

