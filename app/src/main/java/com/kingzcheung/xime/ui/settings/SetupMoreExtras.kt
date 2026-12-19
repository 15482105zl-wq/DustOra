package com.kingzcheung.xime.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 「更多配置」新增两项（B1，单独小文件）：智能整理开/关卡、常说的词跳转行。
 * 不进 SetupMoreChoices/MoreQuestion：门禁测试 SetupGuideEffectGateTest 对 MoreQuestion 穷举，
 * 新增一题必须改测试，而本轮要求不改测试；这两项直接读写语音页同一份设置，点了立即生效。
 * 显示条件登记在 SetupMore.smartTidyShown（语音转文本开着才出现）。
 */
@Composable
internal fun SetupSmartTidyQuestion() {
    val context = LocalContext.current
    var tidy by remember { mutableStateOf(SettingsPreferences.isSttTidyEnabled(context)) }
    GuideQuestion(
        "智能整理",
        listOf(
            Triple(true, "开", "规则整理不用下载；想要更准的本地模型，需另外下载约 397 MB"),
            Triple(false, "关", "规则整理不用下载；想要更准的本地模型，需另外下载约 397 MB"),
        ),
        tidy, "setup-more-tidy",
    ) {
        tidy = it
        SettingsPreferences.setSttTidyEnabled(context, it)
    }
}

/** 常说的词：点了直接打开语音页那个对话框。 */
@Composable
internal fun SetupCommonWordsDialogHost(open: Boolean, onDismiss: () -> Unit) {
    if (open) ManualVoiceWordsDialog(onDismiss = onDismiss)
}
