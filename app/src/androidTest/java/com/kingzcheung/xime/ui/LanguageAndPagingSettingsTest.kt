package com.kingzcheung.xime.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.HardwareKeyboardPreferences
import com.kingzcheung.xime.settings.LanguageSwitchMode
import com.kingzcheung.xime.settings.LanguageSwitchPreferences
import com.kingzcheung.xime.ui.settings.LanguageSettingsContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LanguageAndPagingSettingsTest {
    @get:Rule val rule = createComposeRule()

    private fun isolatedContext(): Context {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val namespace = "language-paging-settings-${System.nanoTime()}"
        return object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences("$namespace-$name", mode)
        }
    }

    @Test fun commonLanguagePolicyIsEditableOutsideHardwareSettingsAndKeepsShortcuts() {
        val context = isolatedContext()
        val hardwareBefore = HardwareKeyboardPreferences.read(context)
        rule.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                MaterialTheme {
                    Box(Modifier.requiredSize(360.dp, 640.dp)) {
                        LanguageSettingsContent {}
                    }
                }
            }
        }
        rule.onNodeWithTag("language-settings-list").performScrollToKey("language-key-switch")
        rule.onNodeWithTag("language-switch-mode:cycle").assertDoesNotExist()
        rule.onNodeWithTag("settings-fold:语言键切换方式").performClick()
        // 默认是两种语言互切，循环切换未选。
        rule.onNodeWithTag("language-switch-mode:pair").performScrollTo().assertIsSelected()
        rule.onNodeWithTag("language-switch-mode:cycle").performScrollTo().assertIsNotSelected()
        // 用语义点击选行：行中心可能被键盘预览浮层盖住，坐标点击会落到浮层上。
        rule.onNodeWithTag("language-switch-mode:cycle")
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("language-switch-mode:cycle").assertIsSelected()
        rule.onNodeWithTag("language-switch-mode:pair").assertIsNotSelected()
        rule.onNodeWithTag("settings-fold:语言键切换方式").assertTextContains("按已启用语言顺序循环切换")
        assertEquals(LanguageSwitchMode.CYCLE, LanguageSwitchPreferences.read(context).mode)
        assertEquals(hardwareBefore, HardwareKeyboardPreferences.read(context))
        // 收起再展开，选择保持。
        rule.onNodeWithTag("language-settings-list").performScrollToKey("language-key-switch")
        rule.onNodeWithTag("settings-fold:语言键切换方式").performClick()
        rule.onNodeWithTag("language-switch-mode:cycle").assertDoesNotExist()
        rule.onNodeWithTag("settings-fold:语言键切换方式").performClick()
        rule.onNodeWithTag("language-switch-mode:cycle").performScrollTo().assertIsSelected()
    }

}
