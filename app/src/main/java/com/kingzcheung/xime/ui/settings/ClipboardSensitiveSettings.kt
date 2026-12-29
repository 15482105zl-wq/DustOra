package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 「记录密码等敏感内容」(#95)：默认关。只认系统标记为敏感的复制，或复制时正开着密码框的复制；
 * 从备忘录等普通页面复制的密码认不出来，会当普通记录。打开后记进剪贴板历史，但显示成圆点、
 * 未固定未分组的 1 小时后删除、不同步不导出；固定或分组后不再按 1 小时删除。打开要确认。
 * 关掉时让用户选：删掉已记的未固定未分组敏感记录，或只关开关保留到 1 小时后（普通记录不动，
 * 免得误判的普通网页文字被一并删掉，用户 11-09）。
 */
@Composable
internal fun ClipboardSensitiveSetting(inSection: Boolean = true) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(SettingsPreferences.isClipboardSensitiveCaptureEnabled(context)) }
    var confirming by remember { mutableStateOf(false) }
    var confirmingOff by remember { mutableStateOf(false) }
    fun turnOff(deleteKept: Boolean) {
        confirmingOff = false
        enabled = false
        SettingsPreferences.setClipboardSensitiveCaptureEnabled(context, false)
        if (deleteKept) com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context)
            .deleteUnkeptSensitiveRecords()
    }
    ClipboardSensitiveSettingCard(enabled, inSection) { checked ->
        if (checked) confirming = true else confirmingOff = true
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("记录密码等敏感内容？") },
        text = { Text("只记录系统标记为敏感的复制，或在密码框里复制的内容；从备忘录等普通页面复制的密码认不出来，会当普通记录，可能同步和导出。已识别的敏感记录保存在本机剪贴板历史中，任何能解锁设备的人都可以长按查看；未固定、未分组的 1 小时后删除，固定或分组后长期保留。") },
        confirmButton = { Button(onClick = {
            confirming = false
            enabled = true
            SettingsPreferences.setClipboardSensitiveCaptureEnabled(context, true)
        }) { Text("打开") } },
        dismissButton = { OutlinedButton(onClick = { confirming = false }) { Text("取消") } },
    )
    if (confirmingOff) AlertDialog(
        onDismissRequest = { confirmingOff = false },
        title = { Text("关掉敏感内容记录？") },
        text = {
            Column {
                Text("关掉后不再记录新的敏感内容。已经记下的未固定、未分组敏感记录可以现在删掉，也可以保留到复制满 1 小时后自动删除；固定和分组里的敏感记录不会删，普通记录也不会动。")
                TextButton(onClick = { turnOff(deleteKept = false) }) { Text("只关开关，保留到 1 小时后") }
            }
        },
        confirmButton = { Button(onClick = { turnOff(deleteKept = true) }) { Text("关掉并删除已记敏感记录") } },
        dismissButton = { OutlinedButton(onClick = { confirmingOff = false }) { Text("取消") } },
    )
}

@Composable
internal fun ClipboardSensitiveSettingCard(enabled: Boolean, inSection: Boolean = true, onToggle: (Boolean) -> Unit) {
    val row = @Composable {
        SettingsToggleItem(Icons.TwoTone.Lock, "记录密码等敏感内容",
            "只认系统标记为敏感、或在密码框里复制的内容，显示成圆点；未固定未分组的 1 小时后删除，固定或分组后长期保留。从备忘录等普通页面复制的密码认不出来，会当普通记录，可能同步和导出",
            enabled, onToggle)
    }
    if (inSection) SettingsSection(title = "敏感内容", content = { row() }) else row()
}
