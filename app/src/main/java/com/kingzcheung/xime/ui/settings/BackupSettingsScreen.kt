package com.kingzcheung.xime.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.twotone.ContentPaste
import androidx.compose.material.icons.twotone.Download
import androidx.compose.material.icons.twotone.Person
import androidx.compose.material.icons.twotone.Palette
import androidx.compose.material.icons.twotone.Keyboard
import androidx.compose.material.icons.twotone.Sync
import androidx.compose.material.icons.twotone.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.settings.BackupManager
import com.kingzcheung.xime.settings.KeySettingsBackup
import com.kingzcheung.xime.settings.PortableBackup
import com.kingzcheung.xime.settings.PortableBackupIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 备份与恢复：把设置导出为本地 zip，或从 zip 恢复。
 *
 * 文件位置完全由系统文件选择器决定，备份包不上传、不发送到其他地方。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupSettingsContent(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 和其他开关一样记住选择（以前只存在页面状态里，退出再进来就变回关）。
    var includePersonal by remember { mutableStateOf(BackupChoices.includePersonal(context)) }
    var includeClipboardHistory by remember { mutableStateOf(BackupChoices.includeClipboardHistory(context)) }
    // 当前操作（"export"/"import"）：loading 只出现在触发它的按钮上，其余按钮仅禁用
    var busyOp by remember { mutableStateOf<String?>(null) }
    val busy = busyOp != null
    var message by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<ByteArray?>(null) }
    // 条 9/11：导入备份后缺模型对账结果（importBackup 里已做，弹窗列出，现在下载逐个下完 / 以后再说）。
    var missingAfterImport by remember {
        mutableStateOf<com.kingzcheung.xime.model.MissingModels.ReconcileResult?>(null)
    }
    var downloadingMissing by remember { mutableStateOf(false) }
    var pendingKeyImport by remember { mutableStateOf<KeySettingsBackup.Plan?>(null) }
    var keyMessage by remember { mutableStateOf<String?>(null) }
    var pendingPortable by remember { mutableStateOf<PortableBackup.Plan?>(null) }
    // 导出留底残留清单的刷新计数：提升到顶层，每次导出（ZIP/JSON）结束都刷新，
    // 不只删除后刷新——导出失败新留的底要立刻出现在清单里，成功清掉的也要立刻消失。
    var residualTick by remember { mutableStateOf(0) }
    var portableMessage by remember { mutableStateOf<String?>(null) }

    pendingKeyImport?.let { plan ->
        AlertDialog(
            onDismissRequest = { pendingKeyImport = null },
            title = { Text("恢复自定义按键") },
            text = { Text("将覆盖当前的自定义按键符号、滑动动作、符号栏及符号预设。词库、主题和其他设置不会改变。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingKeyImport = null
                    busyOp = "importKeys"
                    keyMessage = null
                    scope.launch {
                        keyMessage = runCatching { withContext(Dispatchers.IO) { KeySettingsBackup.apply(context, plan) } }
                            .fold(
                                onSuccess = { "自定义按键已恢复" },
                                onFailure = { "恢复失败：${it.message ?: "未知错误"}" },
                            )
                        busyOp = null
                    }
                }) { Text("覆盖并恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingKeyImport = null }) { Text("取消") } },
        )
    }

    fun portableOperation(operation: String, work: suspend () -> String?) {
        busyOp = operation
        portableMessage = null
        scope.launch {
            try {
                portableMessage = work()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val reason = e.message ?: "请检查文件后重试"
                portableMessage = if (operation == "merge") "未全部合并，已导入的内容会保留。$reason" else reason
            } finally {
                busyOp = null
                if (operation == "writeJson") residualTick++
            }
        }
    }

    val portableExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) portableOperation("writeJson") {
            withContext(Dispatchers.IO) { PortableBackupIO.export(context, uri, includePersonal) }
        }
    }
    val portableImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) portableOperation("readJson") {
            pendingPortable = withContext(Dispatchers.IO) { PortableBackupIO.read(context, uri) }
            null
        }
    }

    pendingPortable?.let { plan ->
        PortableMergeDialog(plan, onDismiss = { pendingPortable = null }) { selected ->
            pendingPortable = null
            portableOperation("merge") { withContext(Dispatchers.IO) { PortableBackupIO.merge(context, selected) } }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyOp = "export"
        message = null
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) { BackupManager.exportTo(context, uri, includePersonal, includeClipboardHistory) }
            } finally {
                busyOp = null
                residualTick++
            }
            message = result.fold(
                onSuccess = { "备份已导出" + if (includePersonal) "(含个人词库与学习数据)" else "" },
                onFailure = { "导出失败：${it.message ?: "未知错误"}" }
            )
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busyOp = "import"
        message = null
        scope.launch {
            // 先认是不是那两种 JSON 备份：循环读满，不限 64 KB（12-13 P0 排查：大一点的按键/跨端备份以前认不出）。
            val jsonKind = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input -> BackupManager.probeJsonBackupKind(input) }
                }.getOrNull()
            }
            if (jsonKind == KeySettingsBackup.FORMAT) {
                val keyResult = runCatching { withContext(Dispatchers.IO) { KeySettingsBackup.readFrom(context, uri) } }
                busyOp = null
                keyResult.fold(
                    onSuccess = {
                        pendingKeyImport = it
                        message = "已识别为「自定义按键备份」，确认后将仅恢复按键配置"
                    },
                    onFailure = {
                        message = "所选文件是「自定义按键备份」，但无法导入：${it.message ?: "请检查文件后重试"}"
                    }
                )
                return@launch
            }
            if (jsonKind == BackupManager.PORTABLE_JSON_KIND) {
                val portableResult = runCatching { withContext(Dispatchers.IO) { PortableBackupIO.read(context, uri) } }
                busyOp = null
                portableResult.fold(
                    onSuccess = {
                        pendingPortable = it
                        message = "已识别为「跨端备份（JSON）」，请选择要合并的项"
                    },
                    onFailure = {
                        message = "所选文件是「跨端备份（JSON）」，但无法导入：${it.message ?: "请检查文件后重试"}"
                    }
                )
                return@launch
            }
            val result = withContext(Dispatchers.IO) { BackupManager.readBackup(context, uri) }
            busyOp = null
            result.fold(
                onSuccess = { pendingImport = it },
                onFailure = { message = "无法导入：${it.message ?: "未知错误"}" }
            )
        }
    }

    pendingImport?.let { bytes ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("从备份恢复") },
            text = { Text("备份里的设置和词库会覆盖现在的，剪贴板记录和打字统计会合并。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    busyOp = "import"
                    message = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { BackupManager.importBackup(context, bytes) }
                        busyOp = null
                        message = result.fold(
                            onSuccess = { "恢复完成，设置已生效" },
                            onFailure = { "恢复失败：${it.message ?: "未知错误"}" }
                        )
                        // 对账已在 importBackup 里做完（条 9）：缺模型就弹窗列清单，
                        // 现在下载逐个下完，以后再说记下待下载清单继续提醒（条 10/11）。
                        missingAfterImport = result.getOrNull()?.takeIf { it.missing.isNotEmpty() }
                    }
                }) { Text("覆盖并恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("取消") } }
        )
    }

    missingAfterImport?.let { result ->
        MissingModelsAfterImportDialog(
            result = result,
            downloading = downloadingMissing,
            onDownload = {
                downloadingMissing = true
                scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        com.kingzcheung.xime.model.MissingModels.downloadMissing(context, result.missing)
                    }
                    downloadingMissing = false
                    missingAfterImport = null
                    message = outcome.message()
                }
            },
            onLater = { missingAfterImport = null },
        )
    }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text("备份与恢复") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .settingsVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsSection(
                title = "备份内容",
                content = {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Person,
                        title = "包含词库和学习记录",
                        subtitle = "联想学习、自造词、词频、个人词库、手写学习（默认包含）",
                        checked = includePersonal,
                        onCheckedChange = { includePersonal = it; BackupChoices.setIncludePersonal(context, it) }
                    )
                    SettingsToggleItem(
                        icon = Icons.TwoTone.ContentPaste,
                        title = "包含剪贴板历史",
                        subtitle = "没固定的剪贴板记录也备份",
                        checked = includeClipboardHistory,
                        onCheckedChange = { includeClipboardHistory = it; BackupChoices.setIncludeClipboardHistory(context, it) }
                    )
                    Text(
                        text = "一个备份包含整个输入法的数据：设置、按键、主题、布局、常用语、常说的词、语音纠错规则、语音出字方式和手动组合、打字统计和固定的剪贴板记录；“包含词库和学习记录”开着（默认）再带联想学习、自造词、词频、个人词库和手写学习。不含插件、模型、图片和密码。旧的按键单独备份仍可在「从备份恢复」里选入。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    )
                }
            )

            SettingsSection(
                title = "备份（ZIP）",
                content = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Button(
                                onClick = {
                                    val date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                                    exportLauncher.launch("DustOra备份-$date.zip")
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                enabled = !busy
                            ) {
                                BusyIcon(busyOp == "export") {
                                    Icon(Icons.TwoTone.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Text("导出备份", modifier = Modifier.padding(start = 6.dp))
                            }
                            OutlinedButton(
                                // 不按类型过滤：别处传来的 zip 可能被标成 application/x-zip-compressed 等别的类型，
                                // 在选择器里会变灰选不了；是不是 CyIME 备份由 readBackup 看内容判断。
                                onClick = { importLauncher.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                enabled = !busy
                            ) {
                                BusyIcon(busyOp == "import") {
                                    Icon(Icons.TwoTone.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Text("从备份恢复", modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                        Text(
                            text = "备份包含设置、按键、常用语、剪贴板固定和分组条目，其中常用语里可能有手机号和地址，分享备份文件前请留意。词库与剪贴板历史按上面开关。传到网盘走上一页「网盘同步」。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                        message?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        val residuals = remember(residualTick) {
                            BackupManager.residualExportSnapshots(context)
                        }
                        if (residuals.isNotEmpty()) {
                            Text(
                                text = "上次导出被中断或失败，有 ${residuals.size} 份旧内容留底在应用里" +
                                    "（${residuals.joinToString("、") { it.name }}）。" +
                                    "确认所选文件没问题、或重新导出成功后，再删除留底。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            OutlinedButton(onClick = {
                                residuals.forEach { it.delete() }
                                residualTick++
                            }) { Text("删除留底") }
                        }
                    }
                }
            )

            SettingsSection(
                title = "跨端备份（JSON）",
                content = {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "与其他设备共享输入偏好、配色和候选显示。开启「包含词库和学习记录」后，还会导出拼音词库、短语、联想和兼容的 Rime 选词记录。导入时可分项选择，保留本机布局。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { portableExport.launch("DustOra-Android.json") },
                                modifier = Modifier.weight(1f), enabled = !busy) {
                                Text(if (busyOp == "writeJson") "导出中…" else "导出 JSON")
                            }
                            OutlinedButton(onClick = { portableImport.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f), enabled = !busy) {
                                Text(if (busyOp == "readJson" || busyOp == "merge") "处理中…" else "导入 JSON")
                            }
                        }
                        portableMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            )

        }
    }
}

@Composable
internal fun PortableMergeDialog(plan: PortableBackup.Plan, onDismiss: () -> Unit, onMerge: (PortableBackup.Plan) -> Unit) {
    var input by remember(plan) { mutableStateOf(plan.hasInput) }
    var display by remember(plan) { mutableStateOf(plan.hasDisplay) }
    var personal by remember(plan) { mutableStateOf(plan.hasPersonal) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("合并跨端备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("只更新选中的项目。本机布局、账号和剪贴板保持不变。")
                if (plan.hasInput) SettingsToggleItem(
                    icon = Icons.TwoTone.Keyboard, title = "输入偏好",
                    subtitle = "应用备份中兼容的输入设置", checked = input, onCheckedChange = { input = it })
                if (plan.hasDisplay) SettingsToggleItem(
                    icon = Icons.TwoTone.Palette, title = "外观与显示",
                    subtitle = "应用兼容的主题和候选样式", checked = display, onCheckedChange = { display = it })
                if (plan.hasPersonal) {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Person, title = "个人数据",
                        subtitle = "合并词库、短语和记忆", checked = personal, onCheckedChange = { personal = it })
                    Text("拼音词库 ${plan.cells.size} 个，短语 ${plan.phrases.size} 条，选词库 ${plan.databases.size} 个。")
                    if (plan.learning != null) Text("重复的联想记录取较高次数。")
                }
                if (plan.skipped > 0) Text("将跳过 ${plan.skipped} 项不兼容或已停用的内容。")
            }
        },
        confirmButton = {
            TextButton(enabled = input || display || personal, onClick = { onMerge(plan.select(input, display, personal)) }) {
                Text("合并")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun BusyIcon(busy: Boolean, icon: @Composable () -> Unit) {
    if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp) else icon()
}

/** 备份页记住的选项。 */
internal object BackupChoices {
    const val KEY_INCLUDE_PERSONAL = "backup_include_personal"
    // 默认包含：备份就是备份整个输入法，学习资料不靠用户去别处单独导出（boss 2026-12-24）。
    // 用户自己关过就记住他的选择。
    fun includePersonal(context: android.content.Context): Boolean =
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).getBoolean(KEY_INCLUDE_PERSONAL, true)
    fun setIncludePersonal(context: android.content.Context, include: Boolean) {
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).edit()
            .putBoolean(KEY_INCLUDE_PERSONAL, include).apply()
    }

    /** 「包含剪贴板历史」，默认关（用户 11-11 转述）；固定和分组的记录不看它，总会备份。 */
    const val KEY_INCLUDE_CLIPBOARD_HISTORY = "backup_include_clipboard_history"
    fun includeClipboardHistory(context: android.content.Context): Boolean =
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).getBoolean(KEY_INCLUDE_CLIPBOARD_HISTORY, false)
    fun setIncludeClipboardHistory(context: android.content.Context, include: Boolean) {
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context).edit()
            .putBoolean(KEY_INCLUDE_CLIPBOARD_HISTORY, include).apply()
    }
}

/**
 * 导入备份后缺模型弹窗（条 11，本地/网盘恢复共用）：缺什么、关了什么按对账结果写，
 * 「现在下载」逐个下完（下载中按钮禁用），「以后再说」关掉弹窗——待下载清单已记下，
 * 首页和键盘继续提醒（条 10），不重复追问。
 */
@Composable
internal fun MissingModelsAfterImportDialog(
    result: com.kingzcheung.xime.model.MissingModels.ReconcileResult,
    downloading: Boolean,
    onDownload: () -> Unit,
    onLater: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // 移动数据下先弹流量确认并写总大小（2.0.71 条 2）：以前点「现在下载」直接
    // 连续下载全部缺的模型，几百 MB 流量不问就走。
    var confirmMetered by remember { mutableStateOf(false) }
    if (confirmMetered) {
        val totalBytes = com.kingzcheung.xime.model.MissingModels.totalDownloadBytes(result.missing)
        val totalText = android.text.format.Formatter.formatShortFileSize(context, totalBytes)
        AlertDialog(
            onDismissRequest = { confirmMetered = false },
            title = { Text("用移动数据下载？") },
            text = { Text("当前是移动数据，下载缺的 ${result.missing.size} 个模型一共约 $totalText，会用流量。也可以点「以后再说」，连上 Wi-Fi 后在设置首页下载。") },
            confirmButton = {
                TextButton(onClick = { confirmMetered = false; onDownload() },
                    modifier = Modifier.testTag("missing-models-metered-confirm")) { Text("用流量下载") }
            },
            dismissButton = {
                TextButton(onClick = { confirmMetered = false },
                    modifier = Modifier.testTag("missing-models-metered-cancel")) { Text("先不下") }
            },
        )
        return
    }
    AlertDialog(
        onDismissRequest = { if (!downloading) onLater() },
        title = { Text("还缺这些模型") },
        text = {
            Text(
                if (downloading) "正在逐个下载缺的模型，下完自动生效…"
                else com.kingzcheung.xime.model.MissingModels.importDialogText(result)
            )
        },
        confirmButton = {
            TextButton(enabled = !downloading, onClick = {
                if (com.kingzcheung.xime.model.MissingModels.needsMeteredConfirm(
                        com.kingzcheung.xime.update.AppUpdater.isMeteredNetwork(context), result.missing))
                    confirmMetered = true
                else onDownload()
            }) { Text("现在下载") }
        },
        dismissButton = {
            TextButton(enabled = !downloading, onClick = onLater) { Text("以后再说") }
        },
    )
}
