package com.kingzcheung.xime.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.kingzcheung.xime.rime.PreparationProgress
import com.kingzcheung.xime.ui.settings.PreparationStall
import com.kingzcheung.xime.ui.settings.SetupStatus
import com.kingzcheung.xime.ui.settings.SetupWizardContent
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SetupWizardTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @Test fun allStepsStayOnOnePageAndCompletionTracksRealState() {
        val state = mutableStateOf(SetupStatus())
        var finished = 0
        rule.setContent { MaterialTheme {
            SetupWizardContent(state.value, {}, {}, {}, { finished++ })
        } }
        // 豆包式两步：启用 + 切换；准备输入方案在后台自动进行，不占一张卡。
        listOf("启用 DustOra", "切换到 DustOra").forEach { rule.onNodeWithText(it).assertExists() }
        rule.onNodeWithText("准备输入方案").assertDoesNotExist()
        rule.onNodeWithText("选择 DustOra").assertIsNotEnabled()
        rule.onNodeWithText("完成两项后即可开始使用").assertIsNotEnabled()
        rule.runOnIdle { state.value = SetupStatus(imeEnabled = true, preparing = false, schemas = listOf("中文26键", "中文九键")) }
        rule.onNodeWithText("已启用").assertExists()
        rule.onNodeWithText("待切换").assertExists()
        rule.onNodeWithText("选择 DustOra").assertIsEnabled()
        rule.onNodeWithText("✓ 设置成功，可以开始输入了").assertDoesNotExist()
        rule.runOnIdle { state.value = state.value.copy(imeSelected = true) }
        rule.onNodeWithText("✓ 设置成功，可以开始输入了").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("开始使用").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, finished)
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "setup-wizard-complete.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
        rule.runOnIdle { state.value = state.value.copy(imeEnabled = false) }
        rule.onNodeWithText("✓ 设置成功，可以开始输入了").assertDoesNotExist()
        rule.onNodeWithText("完成两项后即可开始使用").assertIsNotEnabled()
    }
    @Test fun preparationFailureHasRetryAndCannotClaimSuccess() {
        var retries = 0
        rule.setContent { MaterialTheme {
            SetupWizardContent(SetupStatus(true, false, false, listOf("中文九键"), "词库准备失败，请重试"), {}, { retries++ }, {}, {})
        } }
        rule.onNodeWithText("词库准备失败，请重试").assertExists()
        rule.onNodeWithText("重试准备").performScrollTo().performClick()
        assertEquals(1, retries)
        rule.onNodeWithText("完成两项后即可开始使用").assertIsNotEnabled()
        rule.onNodeWithText("✓ 设置成功，可以开始输入了").assertDoesNotExist()
    }
    @Test fun pickerFallbackOpensSystemSettingsAndKeepsPickerAsSecondary() {
        var settings = 0
        var picker = 0
        rule.setContent { MaterialTheme {
            SetupWizardContent(SetupStatus(imeEnabled = true, preparing = false, schemas = listOf("中文九键")),
                {}, {}, { picker++ }, {}, pickerFallbackHint = "vivo 提示", onOpenImeSettings = { settings++ })
        } }
        rule.onNodeWithText("vivo 提示").assertExists()
        rule.onNodeWithText("去系统设置选择 DustOra").performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithText("仍用输入法选择框").performScrollTo().performClick()
        assertEquals(1, settings)
        assertEquals(1, picker)
    }
    /** 11-20：准备时显示第几步、在写哪个文件；超时后说停在哪、给日志和下一步，能导出日志。 */
    @Test fun preparationShowsTheStepAndATimeoutNotice() {
        var exports = 0
        var restarts = 0
        val stall = mutableStateOf<PreparationStall?>(null)
        rule.setContent { MaterialTheme {
            SetupWizardContent(SetupStatus(), {}, {}, {}, {},
                progress = PreparationProgress.State(PreparationProgress.Step.COMPILE, "正在写 rime_ice.table.bin（38 MB）", done = 1, total = 3),
                stepElapsedMs = 42_000L, stall = stall.value, onExportLog = { exports++ }, onRestart = { restarts++ })
        } }
        rule.onNodeWithText("正在准备词库…第 3/3 步：编译词库（42 秒）").assertExists()
        rule.onNodeWithText("导出日志").assertDoesNotExist()
        rule.runOnIdle { stall.value = PreparationStall(200, "编译词库", listOf("23:10:00 [W] RimeConfigHelper: full deploy"),
            listOf("别切到别的应用")) }
        rule.onNodeWithText("超时了：已经 3 分钟没有新进展").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("停在：编译词库").assertExists()
        rule.onNodeWithText("导出日志").performScrollTo().performClick()
        assertEquals(1, exports)
        rule.onNodeWithText("重新开始准备").performScrollTo().performClick()
        assertEquals(1, restarts)
    }
}
