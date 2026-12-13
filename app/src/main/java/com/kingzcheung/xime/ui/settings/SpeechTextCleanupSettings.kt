package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.service.VoiceFillerMode
import com.kingzcheung.xime.service.VoiceFillerWords
import com.kingzcheung.xime.service.VoiceParagraphMode
import com.kingzcheung.xime.settings.SettingsPreferences

/** 口水词去除（2026-12-13 对照豆包补）：开关默认关，打开后选正常/激进，可加自定义口水词。 */
@Composable
internal fun SpeechFillerSettings() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(SettingsPreferences.isSttFillerWords(context)) }
    var mode by remember { mutableStateOf(SettingsPreferences.getSttFillerMode(context)) }
    var custom by remember { mutableStateOf(SettingsPreferences.getSttFillerCustomText(context)) }
    Column(Modifier.fillMaxWidth().settingsSearchAnchor("口水词去除")) {
        Row(Modifier.fillMaxWidth().testTag("speech-filler-words")
            .toggleable(value = enabled, role = Role.Switch,
                onValueChange = { enabled = it; SettingsPreferences.setSttFillerWords(context, it) })
            .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("口水词去除", style = MaterialTheme.typography.bodyLarge)
                Text("口水词例如：嗯/呃/那个/然后等。激进模式可能误删。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = null, colors = settingsSwitchColors())
        }
        if (enabled) {
            SettingsChoiceRow("去除强度",
                if (mode == VoiceFillerMode.AGGRESSIVE) "连那个、然后、就是这类也删，只删孤立出现的"
                else "只删句首、逗号后、句末孤立的嗯、呃、额") {
                SettingsSegmented(VoiceFillerMode.entries, mode,
                    { if (it == VoiceFillerMode.AGGRESSIVE) "激进" else "正常" },
                    "speech-filler-mode", key = { it.id }) {
                    mode = it; SettingsPreferences.setSttFillerMode(context, it)
                }
            }
            val count = remember(custom) { VoiceFillerWords.parseCustom(custom).size }
            OutlinedTextField(
                value = custom,
                onValueChange = { custom = it; SettingsPreferences.setSttFillerCustomText(context, it) },
                label = { Text("自定义口水词") },
                placeholder = { Text("每行一个，可选") },
                supportingText = { Text("$count 个") },
                minLines = 2,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    .testTag("speech-filler-custom"),
            )
        }
    }
}

/** 分段方式（2026-12-13 对照豆包补）：长停顿后下一段另起一行或空一行，阈值 1.5～4 秒。 */
@Composable
internal fun SpeechParagraphSettings() {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(SettingsPreferences.getSttParagraphMode(context)) }
    var thresholdMs by remember { mutableStateOf(SettingsPreferences.getSttParagraphThresholdMs(context)) }
    Column(Modifier.fillMaxWidth().settingsSearchAnchor("分段方式").selectableGroup()) {
        listOf(
            VoiceParagraphMode.NONE to ("不分段" to "停顿多久都接着写在同一段"),
            VoiceParagraphMode.NEWLINE to ("长停顿换行" to "停顿够久，下一段另起一行"),
            VoiceParagraphMode.BLANK_LINE to ("长停顿换行并空一行" to "停顿够久，下一段空一行再写"),
        ).forEach { (option, texts) ->
            Row(Modifier.fillMaxWidth().testTag("speech-paragraph-mode:${option.id}")
                .selectable(mode == option, role = Role.RadioButton) {
                    mode = option; SettingsPreferences.setSttParagraphMode(context, option)
                }
                .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(mode == option, onClick = null)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(texts.first, style = MaterialTheme.typography.bodyLarge)
                    Text(texts.second, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (mode != VoiceParagraphMode.NONE) {
            val options = listOf(1500L, 2000L, 2500L, 3000L, 3500L, 4000L)
            SettingsChoiceRow("停顿多久算长停顿", "停顿超过这个时长，下一段才分段") {
                SettingsStepSlider(options, thresholdMs,
                    label = { "${it / 1000.0}秒" }, default = 2500L,
                    tag = "speech-paragraph-threshold",
                    onChange = { thresholdMs = it },
                    onCommit = { SettingsPreferences.setSttParagraphThresholdMs(context, it) })
            }
        }
    }
}

/** 说完即发（本地版，2026-12-13 对照豆包补）：开关默认关，打开后选等待时长。 */
@Composable
internal fun SpeechAutoSendSettings() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(SettingsPreferences.isSttAutoSend(context)) }
    var waitMs by remember { mutableStateOf(SettingsPreferences.getSttAutoSendWaitMs(context)) }
    Column(Modifier.fillMaxWidth().settingsSearchAnchor("说完即发")) {
        Row(Modifier.fillMaxWidth().testTag("speech-auto-send")
            .toggleable(value = enabled, role = Role.Switch,
                onValueChange = { enabled = it; SettingsPreferences.setSttAutoSend(context, it) })
            .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("说完即发", style = MaterialTheme.typography.bodyLarge)
                Text("说完停顿一会儿就自动发送；发送前有倒计时，点一下可取消。不能发送的输入框不会动作。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = null, colors = settingsSwitchColors())
        }
        if (enabled) {
            val options = listOf(1000L, 2000L, 3000L, 4000L, 5000L)
            SettingsChoiceRow("等待时长", "停顿超过这个时长、结果已上屏才发送") {
                SettingsStepSlider(options, waitMs,
                    label = { "${it / 1000}秒" }, default = 2000L,
                    tag = "speech-auto-send-wait",
                    onChange = { waitMs = it },
                    onCommit = { SettingsPreferences.setSttAutoSendWaitMs(context, it) })
            }
        }
    }
}
