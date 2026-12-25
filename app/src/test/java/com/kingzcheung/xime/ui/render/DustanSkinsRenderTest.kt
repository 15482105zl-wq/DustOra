package com.kingzcheung.xime.ui.render

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.FrostedGlassConfig
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.ui.keyboard.CandidateBar
import com.kingzcheung.xime.ui.keyboard.CandidateBarCallbacks
import com.kingzcheung.xime.ui.keyboard.CandidateBarState
import com.kingzcheung.xime.ui.keyboard.CandidateBarVisuals
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardLayout
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardExplicitWidth
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.LocalKeyboardPalette
import com.kingzcheung.xime.ui.theme.keyboardBackground
import com.kingzcheung.xime.ui.theme.resolveKeyboardPalette
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 2.0.42 三套新皮肤渲染核对：液态玻璃/极光渐变/水墨国风 × 浅色/深色 ×
 * 九键/14键/26键，共 18 张，候选栏带上。只在设了 CYIME_RENDER_OUT 时出图，
 * 出完逐张看（模板 skin-*-v2.jpg 只画了九键一种深浅，其余照同色系核）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DustanSkinsRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun renderThreeSkinsDayNightAllLayouts() {
        val out = System.getenv("CYIME_RENDER_OUT")
        assumeTrue(!out.isNullOrEmpty())
        val app = ApplicationProvider.getApplicationContext<Application>()
        com.kingzcheung.xime.ui.keyboard.AppFonts.initialize(app)
        KeyboardThemes.reload(app)
        val vm = KeyboardViewModel(app)
        var theme by mutableStateOf("dustan_liquid_glass")
        var dark by mutableStateOf(false)
        var schema by mutableStateOf("t9_pinyin")
        var revision by mutableStateOf(0)
        rule.setContent {
            @Suppress("UNUSED_EXPRESSION") revision
            val palette = resolveKeyboardPalette(theme, dark)
            val config = FrostedGlassConfig.defaults(dark, enabled = false)
            CompositionLocalProvider(LocalKeyboardExplicitWidth provides true,
                LocalKeyboardPalette provides palette,
                LocalKeyboardInputPreferences provides KeyboardInputPreferences(frostedGlass = config)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(411.dp, 360.dp).testTag("layout-body")
                        .keyboardBackground(KeyboardThemes.getRenderingScheme(theme).keyboardBackground,
                            dark, palette.background, config)) {
                        Column(Modifier.requiredSize(411.dp, 360.dp)) {
                            CandidateBar(
                                state = CandidateBarState.ChineseCandidates(
                                    listOf("你好", "拟好", "你", "妮", "泥", "逆"),
                                    inputText = "nihao", hasMore = true),
                                visuals = CandidateBarVisuals(Color.Transparent, palette.candidateText,
                                    KeyboardThemes.getDividerColor(theme, dark), palette.accent,
                                    palette.selectedText, dark, palette.key),
                                callbacks = CandidateBarCallbacks(
                                    onCandidateSelect = {}, onShowMoreCandidates = {}),
                                showPreeditPreview = false,
                                modifier = Modifier.fillMaxWidth().height(44.dp))
                            KeyboardLayout({}, vm, KeyboardCallbacks(
                                onKeyPress = { _, _ -> }, onCandidateSelect = {}),
                                KeyboardUiState(currentSchemaId = schema, themeId = theme,
                                    isDarkTheme = dark),
                                false, Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                }
            }
        }
        File(out!!).mkdirs()
        fun shot(name: String) {
            val body = rule.onNodeWithTag("layout-body", true).fetchSemanticsNode().boundsInRoot
            val root = rule.activity.window.decorView
            val full = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            rule.runOnIdle { root.draw(android.graphics.Canvas(full)) }
            val crop = Bitmap.createBitmap(full, body.left.toInt().coerceAtLeast(0),
                body.top.toInt().coerceAtLeast(0),
                body.width.toInt().coerceAtMost(full.width),
                body.height.toInt().coerceAtMost(full.height))
            File(out, "$name.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val layouts = listOf("t9" to "t9_pinyin", "14" to "pinyin_14jian", "26" to "rime_ice")
        for (skin in listOf("dustan_liquid_glass", "dustan_aurora", "dustan_ink")) {
            for ((layoutName, schemaId) in layouts) {
                KeysConfigHelper.setActiveKeyboardSchema(schemaId)
                for (isDark in listOf(false, true)) {
                    rule.runOnIdle {
                        vm.resetKeyboard(false, schemaId)
                        theme = skin; schema = schemaId; dark = isDark; revision++
                    }
                    rule.waitForIdle()
                    shot("$skin-$layoutName-${if (isDark) "dark" else "light"}")
                }
            }
        }
    }
}
