package com.kingzcheung.xime.ui.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import com.kingzcheung.xime.model.DownloadRegion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.twotone.Download
import androidx.compose.material.icons.twotone.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.viewmodel.ModelItemState
import com.kingzcheung.xime.viewmodel.PendingReplace
import com.kingzcheung.xime.viewmodel.ModelManagementViewModel

/** 本地模型管理：列出已下载模型并提供删除入口（对齐本地方案页）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelLocalContent(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val viewModel: ModelManagementViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { message ->
            com.kingzcheung.xime.ui.i18n.UiToast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    // 「在用」真值（整句生效档位/语音选中组合）：读盘查计划放 IO，查到前不报在用也不报未生效，免得闪假状态。
    var inUseState by remember { mutableStateOf<com.kingzcheung.xime.model.ModelInUse.State?>(null) }
    val installedKey = uiState.models.filter { it.isDownloaded }
        .joinToString(",") { "${it.model.id}:${it.installedVersion}" }
    // 切档不改变已下载清单，靠 installedRevision 触发重算「在用」。
    LaunchedEffect(installedKey, uiState.installedRevision) {
        inUseState = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.kingzcheung.xime.model.ModelInUse.current(context) }.getOrNull()
        }
    }

    var pendingDelete by remember { mutableStateOf<ModelItemState?>(null) }
    var pendingUnknownDelete by remember { mutableStateOf<ModelItemState?>(null) }
    var autoUpdate by remember { mutableStateOf(com.kingzcheung.xime.model.ModelAutoUpdater.isEnabled(context)) }

    pendingDelete?.let { model ->
        ModelDeleteDialog(
            item = model,
            onConfirm = {
                pendingDelete = null
                viewModel.deleteModel(model.model.id)
            },
            onDismiss = { pendingDelete = null },
        )
    }
    // 移动数据确认和替换同名文件确认：商店/详情页都有，这里以前漏了渲染，点了更新只会静默等确认。
    uiState.pendingMetered?.let { pending ->
        ModelMeteredDownloadDialog(pending, onConfirm = viewModel::confirmMeteredDownload,
            onDismiss = viewModel::dismissMeteredDownload)
    }
    uiState.pendingReplace?.let { pending ->
        ModelReplaceUnknownDialog(pending, onConfirm = viewModel::confirmReplace,
            onDismiss = viewModel::dismissReplace)
    }
    pendingUnknownDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingUnknownDelete = null },
            title = { Text("删除文件") },
            text = { Text("删除 ${item.unknownFiles.joinToString("、")}？它不是 DustOra 认得的版本，删除后不能恢复。") },
            confirmButton = {
                TextButton(modifier = Modifier.testTag("model-unknown-delete-confirm"), onClick = {
                    pendingUnknownDelete = null
                    viewModel.deleteUnknownFiles(item.model.id)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingUnknownDelete = null }) { Text("取消") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("模型管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "检查更新")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        val localModels = uiState.models.filter { it.isDownloaded || it.hasLocalFiles }
        // 目录里认不出版本的同名文件也列出来，能删（11-28：以前不显示，删也删不掉）。两档词组模型同名，只列一次。
        val unknownItems = uiState.models.filter { it.unknownFiles.isNotEmpty() }.distinctBy { it.unknownFiles }
        // 带模型的安装包内置拍照识别模型（没有删除按钮）；轻量版下载后和其他模型一样列在下面。
        val builtinOcr = remember(localModels) {
            com.kingzcheung.xime.ocr.OcrModelFiles.bundled(context) &&
                localModels.none { it.model.id == com.kingzcheung.xime.model.BuiltinModelCatalog.OCR_MODEL }
        }
        // 三段都用设置页统一的分组样式：标题 + 一个圆角面板，行样式一致，说明文字只放在所属分组里。
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier.settingsGutterScroll(listState)
                .fillMaxSize()
                .padding(padding)
                .testTag("model-local-list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "model-check") {
                ModelCheckSection(
                    checking = uiState.checkState is com.kingzcheung.xime.viewmodel.ModelCheckState.Checking,
                    failed = (uiState.checkState as? com.kingzcheung.xime.viewmodel.ModelCheckState.Failed)?.message,
                    lastCheckMs = uiState.lastCheckMs,
                    hasUpdates = localModels.any { it.hasUpdate },
                    onRefresh = { viewModel.refresh() },
                    onUpdateAll = { viewModel.updateAll() },
                )
            }
            item(key = "models") {
                SettingsSection(title = "已安装模型(${localModels.size + if (builtinOcr) 1 else 0})") {
                    // 与模型商店同一套分组（2026-12-31）：新整句/现行整句/候选增强在前，语音不再排最前，
                    // 手写、语言、其他随后；组内保持目录顺序。内置拍照识别归「其他」组。
                    val groups = com.kingzcheung.xime.model.ModelGrouping.grouped(
                        localModels, { it.model }, { it.isDownloaded })
                    var firstGroup = true
                    groups.forEach { (label, group) ->
                        if (!firstGroup) ModelRowDivider()
                        firstGroup = false
                        ModelGroupHeader(label, group.size + if (builtinOcr && label == "其他") 1 else 0)
                        if (builtinOcr && label == "其他") {
                            ModelRowDivider()
                            BuiltinOcrModelRow(checkState = uiState.checkState)
                        }
                        group.forEach { item ->
                            ModelRowDivider()
                            ModelLocalRow(item = item, autoUpdate = autoUpdate, checkState = uiState.checkState,
                                inUse = inUseState?.takeIf { item.isDownloaded }?.inUse(item.model),
                                // 整句档位已下载没在用的给「使用这一档」（2.0.68）；真值没查到先不给。
                                tierAction = inUseState?.let {
                                    com.kingzcheung.xime.model.SentenceTierSwitch.actionFor(
                                        item.model.id, item.isDownloaded, it.activeSentenceTierId)
                                },
                                switching = uiState.switchingTierId == item.model.id,
                                switchEnabled = uiState.switchingTierId == null,
                                onSwitchTier = { viewModel.switchSentenceTier(item.model.id) },
                                onUpdate = { viewModel.downloadModel(item.model.id) }, onIgnore = { viewModel.ignoreCrossGeneration(item.model.id) }, onDelete = { pendingDelete = item })
                        }
                    }
                    if (builtinOcr && groups.none { it.first == "其他" }) {
                        if (!firstGroup) ModelRowDivider()
                        firstGroup = false
                        ModelGroupHeader("其他", 1)
                        ModelRowDivider()
                        BuiltinOcrModelRow(checkState = uiState.checkState)
                    }
                    if (unknownItems.isNotEmpty()) {
                        if (!firstGroup) ModelRowDivider()
                        firstGroup = false
                        ModelGroupHeader("认不出版本", unknownItems.size)
                        unknownItems.forEach { item ->
                            ModelRowDivider()
                            UnknownFileRow(item = item, onDelete = { pendingUnknownDelete = item })
                        }
                    }
                    if (localModels.isEmpty() && uiState.isLoading) {
                        ModelRowDivider()
                        ModelSectionNote("正在检查已下载的模型…")
                    }
                    ModelRowDivider()
                    ModelSectionNote("模型在手机上运行，会耗电、发热。")
                }
            }
            item(key = "model-auto-update") {
                SettingsSection(title = "自动更新") {
                    SettingsToggleItem(
                        icon = Icons.TwoTone.Update,
                        title = "自动更新模型",
                        subtitle = "有新版本时连着 Wi-Fi 自动更新；下载中切到移动网络或关掉开关会停下，自己装的旧版本不会被覆盖",
                        checked = autoUpdate,
                        onCheckedChange = { enabled ->
                            autoUpdate = enabled
                            com.kingzcheung.xime.model.ModelAutoUpdater.setEnabled(context, enabled)
                        },
                    )
                }
            }
            item(key = "model-source") {
                DownloadRegionSection(
                    region = uiState.downloadRegion,
                    detectedChina = uiState.detectedChina,
                    onRegion = viewModel::setDownloadRegion,
                    testEnabled = uiState.testEnabled,
                    testAddress = uiState.testAddress,
                    onTestEnabled = viewModel::setTestEnabled,
                    onTestAddress = viewModel::setTestAddress,
                )
            }
            item(key = "model-import") {
                ModelImportSection(
                    isImporting = uiState.isImporting,
                    onImportFiles = viewModel::importDocuments,
                    onImportFolder = viewModel::importTree,
                )
            }
        }
    }
}

/** 模型管理页顶部「模型更新」：检查失败只说失败原因和重试入口，绝不写已是最新。 */
@Composable
internal fun ModelCheckSection(
    checking: Boolean,
    failed: String?,
    lastCheckMs: Long,
    hasUpdates: Boolean,
    onRefresh: () -> Unit,
    onUpdateAll: () -> Unit,
) {
    SettingsSection(title = "模型更新") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when {
                    checking -> "正在检查更新…"
                    failed != null -> failed
                    lastCheckMs > 0 -> "上次检查：" + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                        .format(java.util.Date(lastCheckMs))
                    else -> "还没检查过更新"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (failed != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("model-check-status"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onRefresh, enabled = !checking,
                    modifier = Modifier.testTag("model-check-update")) {
                    Text(if (checking) "检查中" else "检查更新")
                }
                if (hasUpdates) OutlinedButton(onClick = onUpdateAll,
                    modifier = Modifier.testTag("model-update-all")) { Text("全部更新") }
            }
        }
    }
}

/** 模型页上说明认不出版本的同名文件：模型商店的卡片和模型详情页共用。 */
internal fun unknownFileNote(files: List<String>): String =
    "输入法目录里有一份认不出版本的 ${files.joinToString("、")}，点获取可以替换"

/** 点获取时目录里有认不出版本的同名文件：说清楚再替换。模型商店和模型详情页共用。 */
@Composable
internal fun ModelReplaceUnknownDialog(
    pending: PendingReplace,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("替换同名文件") },
        text = {
            val files = pending.files.joinToString("、")
            Text("输入法目录里已有一份 $files，认不出是哪一版（可能是自己放进去的，或从别处拷来的）。替换会删掉它，换成下载的「${pending.modelName}」。")
        },
        confirmButton = {
            TextButton(modifier = Modifier.testTag("model-replace-confirm"), onClick = onConfirm) {
                Text("替换", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 移动数据下手动下载整句模型前的流量确认：模型商店和模型详情页共用。 */
@Composable
internal fun ModelMeteredDownloadDialog(
    pending: com.kingzcheung.xime.viewmodel.PendingMeteredDownload,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val mb = if (pending.bytes > 0) modelFormatSize(pending.bytes) else ""
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("用移动数据下载？") },
        text = { Text("当前使用移动数据，将下载「${pending.modelName}」$mb，继续吗？连上 Wi-Fi 后会自动下载。") },
        confirmButton = {
            TextButton(modifier = Modifier.testTag("model-metered-confirm"), onClick = onConfirm) { Text("继续下载") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("等 Wi-Fi") }
        },
    )
}

/** 删除模型的确认框：模型管理页和模型详情页共用。 */
@Composable
internal fun ModelDeleteDialog(
    item: ModelItemState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val note = remember(item.model.id) { modelDeleteNote(context, item.model.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除模型") },
        text = {
            Text("删除「${item.model.name}」？删除后不能恢复。" +
                (note?.let { "\n$it" } ?: ""))
        },
        confirmButton = {
            TextButton(modifier = Modifier.testTag("model-delete-confirm"), onClick = onConfirm) {
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/**
 * 补全词表跟着语言走：语言开着时，打这门语言发现词表不在就会在后台重新下载。
 * 删之前说清楚，免得以为没删掉；语言没开时不提示。
 */
internal fun modelDeleteNote(context: android.content.Context, modelId: String): String? {
    val letters = com.kingzcheung.xime.settings.LetterLanguage.entries
        .firstOrNull { it.wordsModel == modelId } ?: return null
    if (letters.language !in com.kingzcheung.xime.settings.LanguagePreferences.enabled(context)) return null
    val name = letters.language.displayName
    return "${name}还开着，打${name}时会重新下载。"
}

/** 下载线路：网络慢或无法访问时换线路。 */
@Composable
private fun DownloadRegionSection(
    region: DownloadRegion,
    detectedChina: Boolean,
    onRegion: (DownloadRegion) -> Unit,
    testEnabled: Boolean,
    testAddress: String,
    onTestEnabled: (Boolean) -> Unit,
    onTestAddress: (String) -> Unit,
) {
    var address by androidx.compose.runtime.remember(testAddress) {
        androidx.compose.runtime.mutableStateOf(testAddress)
    }
    SettingsSection(title = "下载线路") {
        Column(Modifier.selectableGroup().testTag("model-source")) {
            DownloadRegion.entries.forEachIndexed { index, option ->
                if (index > 0) ModelRowDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .testTag("model-source:${option.name}")
                    .selectable(region == option, role = Role.RadioButton) { onRegion(option) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (option == DownloadRegion.AUTO)
                            "${option.label}(当前：${if (detectedChina) "中国大陆" else "海外"})" else option.label,
                            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(option.description, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    RadioButton(selected = region == option, onClick = null)
                }
            }
            ModelRowDivider()
            ModelSectionNote("下载失败会自动换线路。")
            ModelRowDivider()
            // 测试下载渠道（2026-12-10 精简改版第三轮）：开着时模型先从测试地址下，sha256 校验照常。
            SettingsToggleItem(
                icon = Icons.TwoTone.Download,
                title = "测试下载渠道",
                subtitle = "开着时模型先从测试地址下载，失败再走正常线路",
                checked = testEnabled,
                onCheckedChange = onTestEnabled,
            )
            if (testEnabled) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = address,
                        onValueChange = { address = it; onTestAddress(it) },
                        label = { Text("测试地址") },
                        placeholder = { Text("https://测试服务器地址/模型目录/") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("model-test-address"),
                    )
                    Text("测试服务器的模型目录，以 / 结尾，按文件名取文件；下载后仍按 sha256 校验。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 从本机导入：把自己下好的文件导进来。 */
@Composable
private fun ModelImportSection(
    isImporting: Boolean,
    onImportFiles: (List<Uri>) -> Unit,
    onImportFolder: (Uri) -> Unit,
) {
    val filesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onImportFiles(uris)
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(onImportFolder)
    }
    SettingsSection(title = "从本机导入") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("选模型文件、压缩包或文件夹，自动识别是哪个模型。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { filesLauncher.launch(arrayOf("*/*")) }, enabled = !isImporting,
                    modifier = Modifier.testTag("model-import-files")) { Text("选择文件") }
                OutlinedButton(onClick = { folderLauncher.launch(null) }, enabled = !isImporting,
                    modifier = Modifier.testTag("model-import-folder")) { Text("选择文件夹") }
                if (isImporting) Text("正在导入…", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 模型行状态标签的文字：检查中/检查失败/有新版本/最新，失败时绝不写最新。 */
internal fun modelStatusLabel(
    checkState: com.kingzcheung.xime.viewmodel.ModelCheckState,
    hasUpdate: Boolean,
): String = when {
    checkState is com.kingzcheung.xime.viewmodel.ModelCheckState.Checking -> "检查中"
    checkState is com.kingzcheung.xime.viewmodel.ModelCheckState.Failed -> "检查失败"
    hasUpdate -> "有新版本"
    else -> "最新"
}

/**
 * 内置拍照识别与下载的模型用同一种行样式，只是没有删除按钮。
 * 大小是安装包里三份文件的真实大小（读不到时用目录登记大小），日期是这个安装包的更新日期
 * （模型随包来，包更新它就更新），状态和别的行一样走检查状态标签。
 */
@Composable
internal fun BuiltinOcrModelRow(
    checkState: com.kingzcheung.xime.viewmodel.ModelCheckState =
        com.kingzcheung.xime.viewmodel.ModelCheckState.Idle,
) {
    val context = LocalContext.current
    val model = com.kingzcheung.xime.model.ModelManager
        .getModel(com.kingzcheung.xime.model.BuiltinModelCatalog.OCR_MODEL)
    val detail = remember(context) {
        val catalogBytes = model?.resolvedVersion()?.files?.sumOf { it.sizeBytes } ?: 0L
        val assetBytes = runCatching {
            listOf(
                com.kingzcheung.xime.ocr.OcrModelFiles.DETECTION,
                com.kingzcheung.xime.ocr.OcrModelFiles.RECOGNITION,
                com.kingzcheung.xime.ocr.OcrModelFiles.CHARACTERS,
            ).sumOf { name ->
                context.assets.openFd("ocr/ppocr-v5/$name").use { it.declaredLength }
            }
        }.getOrDefault(0L)
        val bytes = if (assetBytes > 0) assetBytes else catalogBytes
        val dateMs = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (info.lastUpdateTime > 0) info.lastUpdateTime else info.firstInstallTime
        }.getOrDefault(0L)
        // 与下载模型同一口径的 meta：已装 · 在用 · 版本号 · 大小 · 日期 · 说明。
        modelLocalMeta(
            isDownloaded = true,
            inUse = true,
            installedVersion = model?.resolvedVersion()?.version,
            sizeLabel = bytes.takeIf { it > 0 }?.let(::modelFormatSize),
            dateText = dateMs.takeIf { it > 0 }?.let {
                java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
                    .format(java.util.Date(it))
            },
            notes = listOf("中文、英文", "完整版内置，无需下载"),
        )
    }
    ModelRow(
        name = model?.name ?: "拍照识别模型",
        intro = model?.let(::modelIntro).orEmpty(),
        tag = model?.let(::modelPlainCategoryLabel) ?: "拍照识别",
        status = modelStatusLabel(checkState, hasUpdate = false),
        statusTag = "model-status:builtin-ocr",
        detail = detail,
        modifier = Modifier.testTag("builtin-ocr-model"),
    )
}

/** 已安装列表的分组小标题：与模型商店同一套组名，带本组个数。 */
@Composable
private fun ModelGroupHeader(label: String, count: Int) {
    Text(
        "$label（$count）",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp)
            .testTag("model-group:$label"),
    )
}

/**
 * 已安装行的 meta，与模型商店卡片同一口径：「已装 · 在用/未生效 · 版本号 · 大小」，
 * 后面再接日期和补充说明。[inUse] 为 null 是真值还没查到，只写已装不猜在用与否；
 * 没装完整（只有残留文件）明说，不报已装。
 */
internal fun modelLocalMeta(
    isDownloaded: Boolean,
    inUse: Boolean?,
    installedVersion: String?,
    sizeLabel: String?,
    dateText: String?,
    notes: List<String>,
): String = buildList {
    if (isDownloaded) {
        add("已装")
        inUse?.let { add(if (it) "在用" else "未生效") }
        installedVersion?.takeIf { it.isNotBlank() }?.let(::add)
    } else {
        add("未装完整")
    }
    sizeLabel?.let(::add)
    dateText?.let(::add)
    addAll(notes)
}.joinToString(" · ")

@Composable
internal fun ModelLocalRow(
    item: ModelItemState,
    autoUpdate: Boolean,
    checkState: com.kingzcheung.xime.viewmodel.ModelCheckState =
        com.kingzcheung.xime.viewmodel.ModelCheckState.Idle,
    /** 真在用与否（[com.kingzcheung.xime.model.ModelInUse]）；null 为还没查到，不显示。 */
    inUse: Boolean? = null,
    /** 整句档位入口判定（SentenceTierSwitch）；SWITCH 时给「使用这一档」，IN_USE 只标在用不给切换键。 */
    tierAction: com.kingzcheung.xime.model.SentenceTierSwitch.Action? = null,
    switching: Boolean = false,
    switchEnabled: Boolean = true,
    onSwitchTier: () -> Unit = {},
    onUpdate: () -> Unit = {},
    onIgnore: () -> Unit = {},
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val updateNote = remember(item.model.id, item.installedVersion, item.pinnedVersion, item.ignoredVersion, autoUpdate) {
        com.kingzcheung.xime.model.ModelAutoUpdater.updateNote(context, item.model, item.installedVersion)
    }
    // 跨代提示（没锁定、没忽略过这一版）给「忽略此版」：忽略后不再提示这一版，同代小更新照常。
    val crossVersion = remember(item.model.id, item.installedVersion, item.ignoredVersion) {
        com.kingzcheung.xime.model.ModelAutoUpdater.crossGenerationVersion(
            item.model, item.installedVersion, item.ignoredVersion)
    }
    val keeps = com.kingzcheung.xime.model.SentenceModelGuarantee.deleteDecision(context, item.model.id).blocked
    // 名称、大小、日期（发布日期优先，没有用安装日期）、状态；版本哈希只在详情页（B2）。
    val releaseDate = item.model.versions.firstOrNull { it.version == item.installedVersion }?.date
        ?.takeIf { it.isNotBlank() }
    val dateText = releaseDate ?: item.installedAtMs.takeIf { it > 0 }?.let {
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).format(java.util.Date(it))
    }
    // 更新状态走标签 chip（B2）；详情行是与商店卡片同一口径的 meta：已装/在用与否/版本号/大小/日期/补充。
    val detail = modelLocalMeta(
        isDownloaded = item.isDownloaded,
        inUse = inUse,
        installedVersion = item.installedVersion,
        sizeLabel = item.diskSize.takeIf { it > 0 }?.let(::modelFormatSize),
        dateText = dateText,
        notes = listOfNotNull(
            updateNote,
            "正在用，不能卸载；其余档可卸载".takeIf { keeps },
        ),
    )
    ModelRow(
        name = item.model.name,
        intro = modelIntro(item.model),
        tag = modelPlainCategoryLabel(item.model),
        status = modelStatusLabel(checkState, item.hasUpdate),
        statusTag = "model-status:${item.model.id}",
        detail = detail,
    ) {
        if (tierAction == com.kingzcheung.xime.model.SentenceTierSwitch.Action.SWITCH) {
            TextButton(onClick = onSwitchTier, enabled = switchEnabled,
                modifier = Modifier.testTag("model-switch:${item.model.id}")) {
                Text(if (switching) "切换中…" else "使用这一档")
            }
        }
        if (crossVersion != null && item.pinnedVersion != item.installedVersion) {
            TextButton(onClick = onIgnore,
                modifier = Modifier.testTag("model-ignore:${item.model.id}")) { Text("忽略此版") }
        }
        if (item.hasUpdate) TextButton(onClick = onUpdate,
            modifier = Modifier.testTag("model-update:${item.model.id}")) { Text("更新") }
        // 只有正在用的那一档没有删除键（2.0.67），其余已装档都能删。
        if (!keeps) IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = "删除${item.model.name}",
                tint = MaterialTheme.colorScheme.error)
        }
    }
}

/** 输入法目录里认不出版本的同名文件：不是 CyIME 装的，只给删除。 */
@Composable
private fun UnknownFileRow(
    item: ModelItemState,
    onDelete: () -> Unit,
) {
    val files = item.unknownFiles.joinToString("、")
    ModelRow(
        name = files,
        tag = modelPlainCategoryLabel(item.model),
        status = "认不出版本",
        statusTag = "model-status:unknown:${item.model.id}",
        detail = "和「${item.model.name}」同名，挡着它安装",
        modifier = Modifier.testTag("model-unknown-file"),
    ) {
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = "删除$files",
                tint = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun ModelRow(
    name: String,
    tag: String,
    detail: String,
    /** 名字下面的一句介绍：干什么、谁需要下载（[modelIntro]）。 */
    intro: String = "",
    modifier: Modifier = Modifier,
    /** 状态标签 chip（最新/有新版本/检查中/检查失败…）；为空不显示。 */
    status: String? = null,
    statusTag: String? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    // 长模型名给两行（2026-12-31：一行截断认不出是哪档），再长才省略。
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                TagText(tag, MaterialTheme.colorScheme.primary)
                if (status != null) {
                    Spacer(Modifier.width(6.dp))
                    TagText(
                        status,
                        when (status) {
                            "检查失败", "认不出版本" -> MaterialTheme.colorScheme.error
                            "有新版本" -> MaterialTheme.colorScheme.tertiary
                            "检查中" -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.primary
                        },
                        modifier = if (statusTag != null) Modifier.testTag(statusTag) else Modifier,
                    )
                }
            }
            if (intro.isNotEmpty()) {
                Text(intro, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) { trailing() }
    }
}

@Composable
private fun ModelSectionNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
}

@Composable
private fun ModelRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}


@Composable
private fun TagText(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.12f),
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
