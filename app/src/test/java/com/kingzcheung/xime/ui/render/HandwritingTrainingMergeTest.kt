package com.kingzcheung.xime.ui.render

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.handwriting.training.TrainingPoint
import com.kingzcheung.xime.handwriting.training.TrainingPromptType
import com.kingzcheung.xime.handwriting.training.TrainingSample
import com.kingzcheung.xime.handwriting.training.TrainingSampleStore
import com.kingzcheung.xime.handwriting.training.TrainingStroke
import com.kingzcheung.xime.ui.settings.textPrompts
import com.kingzcheung.xime.ui.settings.HandwritingSettingsContent
import com.kingzcheung.xime.ui.settings.HandwritingTrainingScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 精简改版：手写训练与贡献手写样本入口已砍，手写页不再有这两个入口（自用包、公开包都一样）；
 * 贡献手写样本功能已整个下线（2026-12-13）。训练页本身保留，「自己的文字」题库逐字出题。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w400dp-h860dp-xhdpi")
class HandwritingTrainingMergeTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun selfBuildHasNoWritingEntry() {
        rule.setContent { MaterialTheme { HandwritingSettingsContent(onBack = {}, devTools = true) } }
        rule.onAllNodesWithText("手写训练").assertCountEquals(0)
        rule.onAllNodesWithText("手写数据采集").assertCountEquals(0)
        rule.onAllNodesWithText("贡献手写样本").assertCountEquals(0)
        rule.onAllNodesWithText("手写训练模式").assertCountEquals(0)
    }

    @Test fun publicBuildHasNoContributeEntry() {
        rule.setContent { MaterialTheme { HandwritingSettingsContent(onBack = {}, devTools = false) } }
        rule.onAllNodesWithText("贡献手写样本").assertCountEquals(0)
        rule.onAllNodesWithText("手写训练").assertCountEquals(0)
        rule.onAllNodesWithText("手写数据采集").assertCountEquals(0)
    }

    /** 训练页顶栏是题库分类按钮，菜单里只有训练题库，没有贡献题。 */
    @Test fun trainingEntryShowsBankCategories() {
        rule.setContent { MaterialTheme { HandwritingTrainingScreen(onBack = {}, devTools = true) } }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("切换题库").assertExists()
        rule.onAllNodesWithText("贡献手写样本").assertCountEquals(0)
        rule.onNodeWithContentDescription("切换题库").performClick()
        rule.waitForIdle()
        for (title in listOf("公式", "日语句子", "英语", "假名", "英文字母", "数学符号", "中文汉字", "自己的文字", "认错的字")) {
            assertTrue("分类菜单缺 $title", rule.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty())
        }
        rule.onAllNodesWithText("贡献手写样本").assertCountEquals(0)
    }

    @Test fun ownTextBankWritesCharByChar() {
        rule.setContent { MaterialTheme { HandwritingTrainingScreen(onBack = {}, devTools = true) } }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("切换题库").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("自己的文字").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("training-text-input").performTextInput("你好 你们")
        rule.onNodeWithText("开始").performClick()
        rule.waitForIdle()
        // 去掉空白、按出现顺序去重：你 好 们，从第一个字写起
        rule.onNodeWithText("1/3", substring = true).assertExists()
        rule.onNodeWithText("你").assertExists()
    }

    @Test fun textPromptsDedupeAndSkipSpaces() {
        val prompts = textPrompts("你好 a你\n好!")
        assertEquals(listOf("你", "好", "a", "!"), prompts.map { it.label })
        assertEquals(TrainingPromptType.Chinese, prompts[0].type)
        assertEquals(TrainingPromptType.Custom, prompts[2].type)
        assertTrue(prompts.all { it.id == "text:${it.label}" })
        assertTrue(textPrompts("  \n ").isEmpty())
    }

    @Test fun removeSamplesDropsOnlyThatPrompt() {
        val store = TrainingSampleStore(context, "handwriting_merge_test")
        val stroke = listOf(TrainingStroke(listOf(TrainingPoint(0f, 0f, 0L), TrainingPoint(1f, 1f, 10L))))
        fun sample(label: String) = TrainingSample(textPrompts(label).first(), 100f, 100f, 1f, stroke, 0L)
        store.append(sample("你"), "test", "test")
        store.append(sample("好"), "test", "test")
        store.append(sample("你"), "test", "test")
        assertEquals(2, store.removeSamples("text:你"))
        assertEquals(mapOf("text:好" to 1), store.countsByPrompt())
        assertEquals(0, store.removeSamples("text:你"))
    }
}
