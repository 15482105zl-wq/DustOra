package com.kingzcheung.xime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.settings.SchemaMeta
import com.kingzcheung.xime.ui.keyboard.*
import com.kingzcheung.xime.ui.menubar.ClipboardBoardView
import com.kingzcheung.xime.ui.settings.SchemaToggleItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ResourceAndCategoryConsistencyTest {
    @get:Rule val rule = createComposeRule()

    @Test fun clipboardCategoryBarIsCompactAndEmojiBarKeepsItsHeight() {
        val scale = mutableFloatStateOf(1f)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, scale.floatValue)) {
                MaterialTheme(darkColorScheme()) {
                    Column(Modifier.requiredSize(360.dp, 260.dp).background(MaterialTheme.colorScheme.surface).testTag("category-comparison")) {
                        ExpressionPanelBar(Color.White) {
                            ExpressionTab("Emoji", true, Color.White, Color.Cyan, onClick = {})
                        }
                        ClipboardBoardView(textItems = emptyList(), images = emptyList(), initialImages = false,
                            expanded = false, pins = emptySet(), photoAccess = false, failure = null,
                            onBack = {}, onQuickSend = {}, onSelectText = {}, onSelectImage = {}, onSplit = { _, _ -> },
                            onAddQuick = {}, onPinsChange = {}, onRemove = {}, onPhotoAccess = {}, onPick = {},
                            onSystemPaste = {}, onShare = { _, _ -> }, onPullRemote = null)
                    }
                }
            }
        }
        for (font in listOf(1f, 1.3f, 2f)) {
            rule.runOnIdle { scale.floatValue = font }
            val expression = rule.onNodeWithTag("expression-controls", true).fetchSemanticsNode().boundsInRoot
            val clipboard = rule.onNodeWithTag("clipboard-controls", true).fetchSemanticsNode().boundsInRoot
            // Clipboard controls are deliberately 6dp shorter than the expression bar
            // (28dp local height vs the shared 32dp, tighter row padding) so more
            // records show; both still grow with the font instead of clipping.
            assertEquals("Clipboard menu 6dp shorter at font scale $font",
                expression.height - 6f, clipboard.height, 1f)
            if (font == 1f) saveUiEvidence("clipboard-expression-compact-height", rule.onNodeWithTag("category-comparison"))
        }
    }

    @Test fun sameNamedResourcesShowTheirLayoutOrOrigin() {
        rule.setContent { CompositionLocalProvider(LocalDensity provides Density(1f)) {
            MaterialTheme(darkColorScheme()) {
                Column(Modifier.width(360.dp).background(MaterialTheme.colorScheme.surface).testTag("resource-comparison")) {
                    listOf("double_pinyin_flypy" to "小鹤双拼", "double_pinyin_flypy_14jian" to "小鹤双拼",
                        "custom_pinyin_fixture" to "Cyletix10", "pinyin_cyletix10" to "Cyletix10（实验）")
                        .forEachIndexed { index, (id, name) ->
                            SchemaToggleItem(SchemaMeta(id, name), enabled = index % 2 == 0,
                                isCompiled = true, isCurrent = false, onToggle = {}, onSelect = {})
                        }
                }
            }
        } }
        for (name in listOf("小鹤双拼 · 26键", "小鹤双拼 · 14键", "Cyletix10 · 自定义", "Cyletix10（实验） · 内置"))
            rule.onNodeWithText(name).assertIsDisplayed()
        saveUiEvidence("resources-distinct-layout-source", rule.onNodeWithTag("resource-comparison"))
    }

    @Test fun cornerKeysFollowCommonDirectionWithoutCallerOptIn() {
        val reversed = mutableStateOf(false)
        val commits = mutableListOf<String>()
        rule.setContent { CompositionLocalProvider(LocalDensity provides Density(1f),
            LocalKeyboardInputPreferences provides KeyboardInputPreferences(reverseSymbolSwipe = reversed.value)) {
            Box(Modifier.requiredSize(240.dp)) {
                SwipeableKeyButton("ABC", { commits += "tap" }, Color.DarkGray, Color.White,
                    Modifier.fillMaxSize().testTag("common-symbol-key"), swipeText = "2", swipeDownText = "!",
                    onSwipe = { commits += it }, onSwipeDown = { commits += it })
            }
        } }
        for (reverse in listOf(false, true)) {
            rule.runOnIdle { reversed.value = reverse }
            rule.onNodeWithTag("common-symbol-key").performTouchInput {
                down(center); moveTo(center.copy(y = center.y - 80f)); up()
            }
            rule.onNodeWithTag("common-symbol-key").performTouchInput {
                down(center); moveTo(center.copy(y = center.y + 80f)); up()
            }
        }
        rule.runOnIdle { assertEquals(listOf("!", "2", "2", "!"), commits) }
    }
    @Test fun quickActionEditorShowsOneClipboardAndTogglesToolbarOnly() {
        val layout = mutableStateOf(com.kingzcheung.xime.keyboard.QuickActionLayout(
            listOf("clipboard", "copy", "voice"), listOf("settings", "sound")))
        rule.setContent { CompositionLocalProvider(LocalDensity provides Density(1f)) {
            MaterialTheme(darkColorScheme()) {
                Box(Modifier.requiredSize(360.dp, 520.dp).testTag("toolbar-customize")) {
                    com.kingzcheung.xime.ui.menubar.ToolbarCustomizeView(layout.value.toolbar, layout.value.menu,
                        keyTextColor = Color.White, backgroundColor = Color(0xFF202028),
                        accentColor = Color(0xFFCEC0FF), keyBgColor = Color(0xFF303038),
                        onUpdateQuickActions = { layout.value = it }, onDismiss = {})
                }
            }
        } }
        // 豆包式点选：顶部是现在的工具栏，下面网格点一下上/下工具栏；菜单原样留着。
        rule.onNodeWithText("固定内容").assertDoesNotExist()
        rule.onAllNodesWithText("剪贴板").assertCountEquals(1)
        rule.onNodeWithTag("quick-action-top:clipboard").assertIsDisplayed()
        rule.onNodeWithTag("quick-action-top:voice").assertIsDisplayed()
        saveUiEvidence("quick-action-editor", rule.onNodeWithTag("toolbar-customize"))
        rule.onNodeWithTag("quick-action:voice").performClick()
        rule.runOnIdle {
            assertEquals(listOf("clipboard", "edit"), layout.value.toolbar)
            assertEquals(listOf("settings", "sound"), layout.value.menu)
        }
        rule.onNodeWithTag("quick-action:voice").performClick()
        rule.runOnIdle {
            assertEquals(listOf("clipboard", "edit", "voice"), layout.value.toolbar)
            assertEquals(listOf("settings", "sound"), layout.value.menu)
        }
    }

    @Test fun fourteenPreviewShowsSingleLettersAsFullKeys() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        com.kingzcheung.xime.settings.KeysConfigHelper.loadConfig(context)
        rule.setContent { CompositionLocalProvider(LocalDensity provides Density(1f)) {
            MaterialTheme(darkColorScheme()) {
                Box(Modifier.requiredSize(360.dp, 180.dp).background(Color(0xFF202028)).testTag("fourteen-preview")) {
                    com.kingzcheung.xime.ui.settings.LayoutPreviewChoices(
                        listOf(com.kingzcheung.xime.settings.InputLayout.MERGED14),
                        com.kingzcheung.xime.settings.InputLanguage.CHINESE, "qwerty_14", "fourteen-list",
                        Color(0xFF303038), Color.White, Color(0xFFCEC0FF), rowHeight = 160.dp, onSelect = {})
                }
            }
        } }
        rule.onNodeWithTag("layout-preview:qwerty_14", true).assertContentDescriptionContains(
            "按键排列：qw er ty ui op / as df gh jk l / zx cv bn m")
        saveUiEvidence("fourteen-preview-balanced", rule.onNodeWithTag("fourteen-preview"))
    }

}
