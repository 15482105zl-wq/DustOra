package com.kingzcheung.xime.ui.render

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.settings.AboutContent
import com.kingzcheung.xime.ui.settings.SettingsMainContent
import com.kingzcheung.xime.ui.settings.SettingsRoutes
import com.kingzcheung.xime.ui.settings.SimpleKeyboardContent
import com.kingzcheung.xime.ui.settings.SimpleVoiceContent
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 最大字体 2.0 四页（首页/语音/键盘/关于）：2.0.26 撤下（Robolectric 节点找不到），
 * 2.0.27 按 Cloud 建议独立测试类 + createComposeRule + setContent 直接渲染，
 * 不套主题盒子，断言关键按钮存在可点、点了真跳转。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "zh-rCN-w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsFontScale20Test {
    @get:Rule val rule = createComposeRule()

    private fun render(content: @Composable () -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        KeyboardThemes.initFromConfig(context)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2.0f)) {
                MaterialTheme { content() }
            }
        }
        rule.waitForIdle()
        rule.onRoot().printToLog("FONT20")
    }

    @Test fun homeAtFontScale20() {
        var route: String? = null
        render {
            SettingsMainContent(
                onNavigateToSchema = {}, onNavigateToTheme = {}, onNavigateToKeyEffect = {},
                onNavigateToLayoutDisplay = {}, onNavigateToDictionary = {}, onNavigateToPlugins = {},
                onNavigateToSmartPrediction = {}, onNavigateToSpeechToText = {}, onNavigateToAbout = {},
                onNavigateToRoute = { route = it },
            )
        }
        rule.onNodeWithText("快速设置").assertExists()
        rule.onNodeWithTag("simple-row:快速设置")
            .assertExists().assertHasClickAction().performScrollTo().performClick()
        assertEquals(SettingsRoutes.SetupGuide, route)
    }

    @Test fun voiceAtFontScale20() {
        var route: String? = null
        render { SimpleVoiceContent(onBack = {}, onNavigateToRoute = { route = it }) }
        rule.onNodeWithText("语音怎么出字").assertExists()
        rule.onNodeWithTag("voice-simple:RECOMMENDED").assertExists().assertHasClickAction()
        rule.onNodeWithText("高准确模式").assertExists()
        rule.onNodeWithTag("simple-row:本地模型")
            .assertExists().assertHasClickAction().performScrollTo().performClick()
        assertEquals(SettingsRoutes.ModelLocal, route)
    }

    @Test fun keyboardAtFontScale20() {
        var route: String? = null
        render { SimpleKeyboardContent(onBack = {}, onNavigateToRoute = { route = it }) }
        rule.onNodeWithText("中文输入").assertExists()
        rule.onNodeWithTag("simple-row:中文输入")
            .assertExists().assertHasClickAction().performScrollTo().performClick()
        assertEquals(SettingsRoutes.ChineseInput, route)
    }

    @Test fun aboutAtFontScale20() {
        var storageOpens = 0
        render {
            AboutContent(onBack = {}, onNavigateToPrivacy = {}, onNavigateToLicenses = {},
                onNavigateToStorageSpace = { storageOpens++ })
        }
        rule.onNodeWithText("存储空间").assertExists().performScrollTo().performClick()
        assertEquals(1, storageOpens)
        rule.onNodeWithText("界面语言").assertExists().performScrollTo()
    }
}
