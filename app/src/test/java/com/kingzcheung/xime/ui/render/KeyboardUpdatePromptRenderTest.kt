package com.kingzcheung.xime.ui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ui.keyboard.KeyboardUpdatePromptOverlay
import com.kingzcheung.xime.ui.theme.XimeTheme
import com.kingzcheung.xime.update.AppRelease
import com.kingzcheung.xime.update.AppUpdateState
import com.kingzcheung.xime.update.ReleaseNote
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 更新提示卡高度封顶（2026-12-14 boss 真机：卡片太高，底下三个按钮被顶出去只露蓝边点不了）。
 * 长更新内容、矮键盘区、大字号下，三个按钮都必须完整落在卡片和键盘区里面；
 * 短更新内容时卡片跟着收矮，不占满键盘区。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardUpdatePromptRenderTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun release(notes: String) = AppRelease(
        version = "2.0.7",
        tag = "2.0.7",
        pageUrl = "https://github.com/15482105zl-wq/DustOra/releases/tag/2.0.7",
        asset = null,
        notes = listOf(ReleaseNote("2.0.7", notes)),
    )

    private val longNotes = buildString {
        appendLine("# DustOra 2.0.7")
        repeat(8) { i ->
            appendLine("- 第 ${i + 1} 条更新说明写得很长很长，长到一行放不下要折成好几行，专门用来把卡片撑高，看按钮会不会被顶出去。")
        }
    }

    private fun show(notes: String, widthDp: Int, heightDp: Int, fontScale: Float = 1f) {
        val rel = release(notes)
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                XimeTheme(darkTheme = true, themeId = "soft_blue") {
                    Box(Modifier.size(widthDp.dp, heightDp.dp)) {
                        KeyboardUpdatePromptOverlay(
                            release = rel,
                            state = AppUpdateState.Available(rel),
                            modifier = Modifier.size(widthDp.dp, heightDp.dp),
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun assertButtonsFullyVisible(label: String) {
        val overlay = bounds("keyboard-update-prompt")
        val card = bounds("keyboard-update-prompt-card")
        val dp = rule.density.density
        assertTrue("$label：卡片超出键盘区 card=$card overlay=$overlay",
            card.top >= overlay.top - 1f && card.bottom <= overlay.bottom + 1f &&
                card.left >= overlay.left - 1f && card.right <= overlay.right + 1f)
        for (tag in listOf(
            "keyboard-update-prompt-update",
            "keyboard-update-prompt-snooze",
            "keyboard-update-prompt-never",
        )) {
            val button = bounds(tag)
            assertTrue("$label：$tag 被顶出卡外 button=$button card=$card",
                button.top >= card.top - 1f && button.bottom <= card.bottom + 1f &&
                    button.left >= card.left - 1f && button.right <= card.right + 1f)
            assertTrue("$label：$tag 高度被压扁 height=${button.height / dp}dp",
                button.height >= 44f * dp)
            assertTrue("$label：$tag 宽度被压没 width=${button.width / dp}dp",
                button.width >= 40f * dp)
        }
        // 更新内容区在标题和按钮之间，不和按钮重叠。
        val notes = bounds("keyboard-update-prompt-notes")
        val buttons = bounds("keyboard-update-prompt-buttons")
        assertTrue("$label：更新内容压住按钮 notes=$notes buttons=$buttons",
            notes.bottom <= buttons.top + 1f)
    }

    @Test
    fun longNotesInShortKeyboardKeepButtonsVisible() {
        show(longNotes, widthDp = 360, heightDp = 240)
        assertButtonsFullyVisible("长说明/矮键盘")
    }

    @Test
    fun longNotesLargeFontKeepButtonsVisible() {
        show(longNotes, widthDp = 360, heightDp = 260, fontScale = 1.3f)
        assertButtonsFullyVisible("长说明/大字号")
    }

    @Test
    fun longNotesNarrowKeyboardKeepButtonsVisible() {
        show(longNotes, widthDp = 320, heightDp = 260)
        assertButtonsFullyVisible("长说明/窄键盘")
    }

    @Test
    fun shortNotesCardShrinksAndButtonsVisible() {
        show("# DustOra 2.0.7\n\n- 语音更好用了。\n- 更新提示不打断打字了。\n", widthDp = 360, heightDp = 480)
        assertButtonsFullyVisible("短说明")
        val card = bounds("keyboard-update-prompt-card")
        val dp = rule.density.density
        assertTrue("短说明卡片应收矮，实际 ${card.height / dp}dp", card.height < 300f * dp)
    }
}
