package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.service.VoiceCorrectionAutoRemember
import com.kingzcheung.xime.service.VoiceCorrections
import com.kingzcheung.xime.settings.SettingsPreferences

/** 语音纠错：别人提的需求，默认关(VoiceCorrections)。打开后下面出词表，每行一条。 */
@Composable
internal fun SpeechCorrectionSettings() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(SettingsPreferences.isSttCorrections(context)) }
    var rules by remember { mutableStateOf(SettingsPreferences.getSttCorrectionsText(context)) }
    // 手动删一条清它的自动记计数：不在每按键时比（删到一半的中间态会误清计数和
    // 拒绝标记），离开页面/失去焦点时拿编辑前后的两份词表比一次。词表照旧实时保存。
    // baseline 只 remember：配置变化（旋转等）重置、进程被杀不清，规格没要求，认下。
    var baseline by remember { mutableStateOf(rules) }
    val latestRules by rememberUpdatedState(rules)
    fun settleManualEdit() {
        val current = latestRules
        if (current == baseline) return
        SettingsPreferences.setSttCorrectionAutoCounts(context,
            VoiceCorrectionAutoRemember.onManualRulesEdit(
                SettingsPreferences.getSttCorrectionAutoCounts(context), baseline, current))
        baseline = current
    }
    // 组件移除时 onFocusChanged(false) 不保证触发，onDispose 兜底；
    // 闭包经 rememberUpdatedState 拿最新 rules，不拿进页面那份旧的。
    DisposableEffect(Unit) {
        onDispose { settleManualEdit() }
    }
    Column(Modifier.fillMaxWidth().settingsSearchAnchor("语音纠错")) {
        Row(Modifier.fillMaxWidth().testTag("speech-corrections")
            .toggleable(value = enabled, role = Role.Switch,
                onValueChange = { enabled = it; SettingsPreferences.setSttCorrections(context, it) })
            .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("语音纠错", style = MaterialTheme.typography.bodyLarge)
                Text("每行一条：错词 空格 正词；带空格的用 → 分开，如 apple store → Apple Store。语音上屏后改了词会问你要不要记住；提示超时没点，下次再改同一个词会自动记住并可撤销。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = enabled, onCheckedChange = null, colors = settingsSwitchColors())
        }
        if (enabled) {
            val count = remember(rules) { VoiceCorrections.of(rules).size }
            OutlinedTextField(
                value = rules,
                onValueChange = {
                    rules = it; SettingsPreferences.setSttCorrectionsText(context, it)
                },
                label = { Text("纠错词表") },
                placeholder = { Text("南崩 难绷\n塞伯朋克 赛博朋克") },
                supportingText = { Text("$count 条") },
                minLines = 3,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    .onFocusChanged { if (!it.isFocused) settleManualEdit() }
                    .testTag("speech-corrections-text"),
            )
        }
    }
}
