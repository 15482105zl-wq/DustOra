package com.kingzcheung.xime.ui.menubar

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.FrostedGlassConfig
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.LocalKeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.keyboardCardColorsFor
import com.kingzcheung.xime.ui.theme.KeyboardPalette
import com.kingzcheung.xime.ui.theme.LocalKeyboardPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * 常用语编辑框在玻璃主题下白底白字、长文本把保存键顶出面板（boss 真机实测）。
 * 卡片色四种主题都要和文字拉开亮度差，编辑框里保存键永远可见。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class PhraseEditorGlassTest {
    @get:Rule val rule = createComposeRule()

    private fun assertReadable(name: String, card: Color, text: Color) {
        val diff = abs(card.luminance() - text.luminance())
        assertTrue("$name 卡片 $card 文字 $text 亮度差 $diff < .35", diff >= .35f)
    }

    @Test fun cardColorsReadableInFourThemes() {
        // 玻璃深色：按键色半透明白、文字白，旧算法 copy(alpha=1f) 变纯白底白字。
        val glassDark = keyboardCardColorsFor(
            surface = Color(0xFF191C22), surfaceContainerHigh = Color(0xFF2A2E36),
            onSurface = Color(0xFFE9EDF5), scrim = Color.Black,
            key = Color.White.copy(alpha = .2f), paletteText = Color.White, glassEnabled = true,
        )
        assertReadable("玻璃深色", glassDark.card, glassDark.text)

        // 玻璃浅色：按键色半透明白叠浅底，文字深色。
        val glassLight = keyboardCardColorsFor(
            surface = Color(0xFFEAEEF5), surfaceContainerHigh = Color(0xFFDCE2EC),
            onSurface = Color(0xFF20242C), scrim = Color.Black,
            key = Color.White.copy(alpha = .35f), paletteText = Color(0xFF20242C), glassEnabled = true,
        )
        assertReadable("玻璃浅色", glassLight.card, glassLight.text)

        // 普通深色：按键色不透明，原样用。
        val dark = keyboardCardColorsFor(
            surface = Color(0xFF191C22), surfaceContainerHigh = Color(0xFF2A2E36),
            onSurface = Color(0xFFE9EDF5), scrim = Color.Black,
            key = Color(0xFF2E323A), paletteText = Color(0xFFE9EDF5), glassEnabled = false,
        )
        assertEquals(Color(0xFF2E323A), dark.card)
        assertReadable("普通深色", dark.card, dark.text)

        // 普通浅色：白键深字。
        val light = keyboardCardColorsFor(
            surface = Color(0xFFEAEEF5), surfaceContainerHigh = Color(0xFFDCE2EC),
            onSurface = Color(0xFF20242C), scrim = Color.Black,
            key = Color.White, paletteText = Color(0xFF20242C), glassEnabled = false,
        )
        assertEquals(Color.White, light.card)
        assertReadable("普通浅色", light.card, light.text)

        // 没有调色板时走 Material 底色，玻璃开/关都可读。
        for (glass in listOf(true, false)) {
            val noPaletteDark = keyboardCardColorsFor(
                surface = Color(0xFF191C22), surfaceContainerHigh = Color(0xFF2A2E36),
                onSurface = Color(0xFFE9EDF5), scrim = Color.Black,
                key = null, paletteText = null, glassEnabled = glass,
            )
            assertReadable("无调色板深色 glass=$glass", noPaletteDark.card, noPaletteDark.text)
            val noPaletteLight = keyboardCardColorsFor(
                surface = Color(0xFFEAEEF5), surfaceContainerHigh = Color(0xFFDCE2EC),
                onSurface = Color(0xFF20242C), scrim = Color.Black,
                key = null, paletteText = null, glassEnabled = glass,
            )
            assertReadable("无调色板浅色 glass=$glass", noPaletteLight.card, noPaletteLight.text)
        }
    }

    @Test fun saveStaysVisibleWithEightLinesOnGlassDark() {
        val palette = KeyboardPalette(
            background = Color(0xFF191C22), key = Color.White.copy(alpha = .2f), text = Color.White,
            accent = Color(0xFFB4CAFA), function = Color(0xFF495A7D), functionText = Color.White,
            enter = Color(0xFF495A7D), candidateText = Color(0xFFB4CAFA), selectedText = Color.White,
        )
        val eightLines = (1..8).joinToString("\n") { "第 $it 行经常要发的话" }
        rule.setContent {
            MaterialTheme(colorScheme = darkColorScheme(surface = Color(0xFF191C22))) {
                CompositionLocalProvider(
                    LocalKeyboardPalette provides palette,
                    LocalKeyboardInputPreferences provides KeyboardInputPreferences(
                        frostedGlass = FrostedGlassConfig(enabled = true),
                    ),
                ) {
                    Box(Modifier.size(360.dp, 300.dp)) {
                        PhraseEditor(
                            draft = PhraseDraft(null, eightLines, ""),
                            onDismiss = {}, onSave = { _, _ -> true },
                        )
                    }
                }
            }
        }
        rule.onNodeWithTag("phrase-editor-save").assertIsDisplayed()
        rule.onNodeWithTag("phrase-editor-text").assertIsDisplayed()
    }
}
