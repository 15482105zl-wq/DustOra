package com.kingzcheung.xime.ui.menubar

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.FrostedGlassConfig
import com.kingzcheung.xime.service.QuickSendFormCodeEditTextHolder
import com.kingzcheung.xime.service.QuickSendFormEditTextHolder
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.keyboard.QuickSendFormArea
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

/**
 * 常用语新增/编辑走剪贴板「新增固定」的悬浮表单（boss 真机：旧面板内编辑框分类框和
 * 取消/保存被裁、按键被面板盖住打不了字）。卡片色四种主题与文字的对比度都要 ≥ 4.5，
 * 新表单里分类框、取消、保存永远完整可见。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-rCN-w440dp-h760dp-hdpi")
class PhraseEditorGlassTest {
    @get:Rule val rule = createComposeRule()

    private fun assertReadable(name: String, card: Color, text: Color) {
        val hi = maxOf(card.luminance(), text.luminance())
        val lo = minOf(card.luminance(), text.luminance())
        val ratio = (hi + 0.05f) / (lo + 0.05f)
        assertTrue("$name 卡片 $card 文字 $text 对比度 $ratio < 4.5", ratio >= 4.5f)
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

    /** 常用语模式的悬浮表单：标题/提示/最小高度照定版，长文本框内滚动、按钮固定卡底。 */
    @androidx.compose.runtime.Composable
    private fun phraseForm(dark: Boolean, initialText: String, initialCategory: String,
                           errorText: String? = null, onSave: (String, String) -> Unit = { _, _ -> }) {
        val palette = if (dark) KeyboardPalette(
            background = Color(0xFF191C22), key = Color.White.copy(alpha = .2f), text = Color.White,
            accent = Color(0xFFB4CAFA), function = Color(0xFF495A7D), functionText = Color.White,
            enter = Color(0xFF495A7D), candidateText = Color(0xFFB4CAFA), selectedText = Color.White,
        ) else KeyboardPalette(
            background = Color(0xFFEAEEF5), key = Color.White, text = Color(0xFF20242C),
            accent = Color(0xFF2F6FED), function = Color(0xFFDCE2EC), functionText = Color(0xFF20242C),
            enter = Color(0xFF2F6FED), candidateText = Color(0xFF2F6FED), selectedText = Color.White,
        )
        MaterialTheme(colorScheme = if (dark) darkColorScheme(surface = Color(0xFF191C22))
            else lightColorScheme(surface = Color(0xFFEAEEF5))) {
            CompositionLocalProvider(
                LocalKeyboardPalette provides palette,
                LocalKeyboardInputPreferences provides KeyboardInputPreferences(
                    frostedGlass = FrostedGlassConfig(enabled = true),
                ),
            ) {
                Box(Modifier.size(360.dp, 300.dp)) {
                    QuickSendFormArea(
                        title = "新增常用语",
                        backgroundColor = Color.Transparent,
                        textColor = palette.text, accentColor = palette.accent,
                        isFocused = true, initialText = initialText, initialCode = initialCategory,
                        cardBgColor = palette.background, editingItemId = null,
                        draftKey = "phrase:new", showCode = true,
                        textHint = "常用语", codeHint = "分类（可不填）",
                        minEditorHeight = 96.dp, minEditorLines = 3, errorText = errorText,
                        onClose = onSave, onCancel = {}, onFocusChange = {}, onCodeFocusChange = {},
                    )
                }
            }
        }
    }

    @Test fun saveAndCategoryStayVisibleWithEightLinesOnGlassDark() {
        val eightLines = (1..8).joinToString("\n") { "第 $it 行经常要发的话" }
        rule.setContent { phraseForm(dark = true, initialText = eightLines, initialCategory = "") }
        rule.onNodeWithText("新增常用语").assertIsDisplayed()
        rule.onNodeWithTag("quick-send-text").assertIsDisplayed()
        rule.onNodeWithTag("quick-send-code").assertIsDisplayed()
        rule.onNodeWithTag("quick-send-cancel").assertIsDisplayed()
        rule.onNodeWithTag("quick-send-save").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals("常用语", QuickSendFormEditTextHolder.editText!!.hint.toString())
            assertEquals("分类（可不填）", QuickSendFormCodeEditTextHolder.editText!!.hint.toString())
            assertEquals(3, QuickSendFormEditTextHolder.editText!!.minLines)
            assertTrue(QuickSendFormCodeEditTextHolder.editText!!.isSingleLine)
        }
    }

    @Test fun categoryTakesChineseAndSaveReturnsBothFields() {
        var saved: Pair<String, String>? = null
        rule.setContent {
            phraseForm(dark = false, initialText = "", initialCategory = "") { text, category ->
                saved = text to category
            }
        }
        // 分类框和正文框一样收中文上屏（候选按焦点路由进第二框）。
        rule.runOnIdle {
            QuickSendFormEditTextHolder.editText!!.setText("在路上了，马上到")
            QuickSendFormCodeEditTextHolder.editText!!.setText("工作")
        }
        rule.onNodeWithTag("quick-send-save").performClick()
        rule.runOnIdle { assertEquals("在路上了，马上到" to "工作", saved) }
    }

    @Test fun saveFailureKeepsContentAndShowsError() {
        rule.setContent {
            phraseForm(dark = true, initialText = "保留这句话", initialCategory = "工作",
                errorText = "保存失败，请再试一次")
        }
        rule.onNodeWithTag("quick-send-error").assertIsDisplayed()
        rule.onNodeWithText("保存失败，请再试一次").assertIsDisplayed()
        rule.onNodeWithTag("quick-send-save").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals("保留这句话", QuickSendFormEditTextHolder.editText!!.text.toString())
            assertEquals("工作", QuickSendFormCodeEditTextHolder.editText!!.text.toString())
        }
    }
}
