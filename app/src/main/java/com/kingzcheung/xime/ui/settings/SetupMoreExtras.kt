package com.kingzcheung.xime.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 「更多配置」立即生效的两项（B1，单独小文件）：智能整理开/关卡、常说的词跳转行。
 * 显示条件统一登记在 SetupMore.shown（只传 facts 的重载）；这两项不走 SetupMoreChoices 暂存，
 * 直接读写语音页同一份设置、打开语音页同一个对话框，点了立即生效。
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
