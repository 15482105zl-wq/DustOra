package com.kingzcheung.xime.ui.render

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.settings.AdvancedSettingsContent
import com.kingzcheung.xime.ui.settings.SimpleClipboardContent
import com.kingzcheung.xime.ui.settings.SimpleKeyboardContent
import com.kingzcheung.xime.ui.settings.SimpleSkinContent
import com.kingzcheung.xime.ui.settings.SimpleVoiceContent
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 2.0.9 最简设置四页+高级设置浅/深渲染，截图落 build/reports 核对。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h740dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SimpleSettings209RenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String, dark: Boolean, vararg texts: String, content: @Composable () -> Unit) {
        rule.setContent { XimeTheme(darkTheme = dark) { content() } }
        rule.mainClock.advanceTimeBy(300)
        texts.forEach { rule.onNodeWithText(it).assertIsDisplayed() }
        val view = rule.activity.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { view.draw(android.graphics.Canvas(image)) }
        val output = File("build/reports/$name.png")
        output.parentFile?.mkdirs()
        output.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun voiceLight() = shot("simple209-voice-light", false, "高准确模式", "常说的词", "屏蔽外放音") {
        SimpleVoiceContent(onBack = {})
    }
    @Test fun voiceDark() = shot("simple209-voice-dark", true, "高准确模式", "蓝牙耳机麦克风") {
        SimpleVoiceContent(onBack = {})
    }
    @Test fun keyboardLight() = shot("simple209-keyboard-light", false, "简繁", "模糊音") {
        SimpleKeyboardContent(onBack = {}, onNavigateToRoute = {})
    }
    @Test fun skinDark() = shot("simple209-skin-dark", true, "主题颜色", "候选字号") {
        SimpleSkinContent(onBack = {}, onNavigateToRoute = {})
    }
    @Test fun clipboardLight() = shot("simple209-clipboard-light", false, "记录剪贴板", "需要短信权限", "清空记录") {
        SimpleClipboardContent(onBack = {})
    }
    @Test fun advancedDark() = shot("simple209-advanced-dark", true, "高级设置", "词库与同步") {
        AdvancedSettingsContent(onBack = {}, onNavigateToRoute = {})
    }
}
