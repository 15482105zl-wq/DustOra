package com.kingzcheung.xime.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.ui.settings.OfflineModelCard
import com.kingzcheung.xime.ui.theme.XimeTheme
import org.junit.Rule
import org.junit.Test

/** 语音设置说明怎么认；模型只显示状态，下载、删除、更新跳模型管理，这里不放下载按钮。 */
class OfflineSpeechSettingsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun screen() = rule.setContent { XimeTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { OfflineModelCard() }
    } } }

    @Test fun everyLanguageIsAutomaticWithoutModelPickers() {
        // 日语整套已砍（2026-12-10）：语音页只列中英，不再有 ja 行。
        screen()
        listOf("zh", "en").forEach { rule.onNodeWithTag("speech-language:$it").performScrollTo().assertIsDisplayed() }
        rule.onAllNodesWithTag("speech-language:ja").assertCountEquals(0)
        rule.onAllNodes(hasTestTag("speech-finish:zh:none")).assertCountEquals(0)
        rule.onAllNodes(hasTestTag("speech-choice:zh:paraformer-zh-en-int8")).assertCountEquals(0)
        listOf("Paraformer", "SenseVoice", "X-ASR", "Zipformer").forEach {
            rule.onAllNodes(hasText(it, substring = true)).assertCountEquals(0)
        }
        // 不再有直接下载按钮；「本地模型」一行跳模型管理。
        rule.onAllNodes(hasText("下载「", substring = true)).assertCountEquals(0)
        rule.onNodeWithText("去模型管理").performScrollTo().assertIsDisplayed()
    }
}
