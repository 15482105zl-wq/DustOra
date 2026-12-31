package com.kingzcheung.xime.transcribe

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.twotone.AudioFile
import androidx.compose.material.icons.twotone.AutoAwesome
import androidx.compose.material.icons.twotone.Download
import androidx.compose.material.icons.twotone.FileDownload
import androidx.compose.material.icons.twotone.GraphicEq
import androidx.compose.material.icons.twotone.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kingzcheung.xime.model.ModelDownloadState
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.speech.AsrModelManager
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.ui.i18n.Text
import com.kingzcheung.xime.ui.i18n.UiToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TranscribeScreen(
    initialTaskId: String? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloads by ModelManager.downloadStates.collectAsState()
    val installedRev by ModelManager.installedRevision.collectAsState()

    var tasks by remember { mutableStateOf<List<TranscribeTask>>(emptyList()) }
    var selectedTaskId by remember(initialTaskId) { mutableStateOf(initialTaskId) }
    // 模型状态是异步查的：查完之前不许按「缺模型」显示或拦截点击（首帧闪错）。
    var modelsLoaded by remember { mutableStateOf(false) }
    var senseReady by remember { mutableStateOf(false) }
    var xasrReady by remember { mutableStateOf(false) }
    var paraReady by remember { mutableStateOf(false) }
    var qwenReady by remember { mutableStateOf(false) }

    var editingSegment by remember { mutableStateOf<TranscribeSegment?>(null) }
    var editingText by remember { mutableStateOf("") }
    var pendingExportContent by remember { mutableStateOf<String?>(null) }
    // 导出失败的完整错误：弹窗显示、点了才关（以前长 Toast 一闪而过，旧内容恢复了没有都看不清）。
    var exportFailure by remember { mutableStateOf<String?>(null) }
    var deleteConfirmTask by remember { mutableStateOf<TranscribeTask?>(null) }
    // 新任务会抢占正在转写的任务（之后自动续跑）：动手前先问一句，不一声不响地暂停人家。
    var pendingBusyConfirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    LaunchedEffect(installedRev, downloads) {
        withContext(Dispatchers.IO) {
            val mgr = AsrModelManager(context)
            senseReady = mgr.senseVoiceDir() != null
            xasrReady = mgr.isXasrReady()
            paraReady = mgr.paraformerDir() != null
            qwenReady = mgr.isQwen3Ready()
            modelsLoaded = true
        }
    }

    // 轮询本地任务文件刷新（在录音、初稿或深度精修进行中时 450 ms 刷新，静止时 2 s 刷新）
    LaunchedEffect(selectedTaskId) {
        while (true) {
            val loaded = withContext(Dispatchers.IO) { TranscribeStore.listTasks(context) }
            tasks = loaded
            if (selectedTaskId == null && initialTaskId != null && loaded.any { it.id == initialTaskId }) {
                selectedTaskId = initialTaskId
            }
            val activeRunning = loaded.any {
                it.phase == TaskPhase.RECORDING ||
                    it.phase == TaskPhase.DECODING ||
                    it.phase == TaskPhase.DRAFTING ||
                    it.phase == TaskPhase.REFINING ||
                    it.phase == TaskPhase.PAUSED_BY_KEYBOARD
            }
            delay(if (activeRunning) 450L else 1_800L)
        }
    }

    val selectedTask = remember(tasks, selectedTaskId) {
        selectedTaskId?.let { id -> tasks.firstOrNull { it.id == id } }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val name = resolveDisplayName(context, uri)
            selectedTaskId = TranscribeEngineService.startFileImport(context, uri, name)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            selectedTaskId = TranscribeEngineService.startLiveRecording(context)
        } else {
            UiToast.makeText(context, "需要麦克风权限才能开始现场录音", Toast.LENGTH_SHORT).show()
        }
    }

    val exportDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        val content = pendingExportContent
        pendingExportContent = null
        if (uri != null && content != null) {
            scope.launch(Dispatchers.IO) {
                val result = runCatching {
                    com.kingzcheung.xime.settings.BackupManager.writeExportedBytes(
                        context, uri, content.toByteArray(Charsets.UTF_8))
                }
                withContext(Dispatchers.Main) {
                    // 失败把完整错误弹窗说出来：旧内容恢复了没有、另存在哪里都在里面，点了才关。
                    result.fold(
                        onSuccess = {
                            UiToast.makeText(context, "导出成功", Toast.LENGTH_SHORT).show()
                        },
                        onFailure = {
                            exportFailure = "导出失败：${it.message ?: it.javaClass.simpleName}"
                        },
                    )
                }
            }
        }
    }

    fun doStartRecording() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            selectedTaskId = TranscribeEngineService.startLiveRecording(context)
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun startRecordingWithCheck() {
        if (!modelsLoaded) {
            UiToast.makeText(context, "正在检查模型，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        if (tasks.any { it.phase == TaskPhase.RECORDING }) {
            UiToast.makeText(context, "已经在录音了", Toast.LENGTH_SHORT).show()
            return
        }
        // 千问只精修、不出初稿：只下千问不能开始录（录完文字是空的），先提示下载初稿模型。
        if (!canStartLiveRecording(paraReady, senseReady, xasrReady)) {
            UiToast.makeText(context, "还缺初稿模型（Paraformer、SenseVoice、X-ASR 之一）：推荐下载 X-ASR（下载约 136 MB、占用约 175 MB），点下面「下载」，下完就能录", Toast.LENGTH_LONG).show()
            return
        }
        val busy = tasks.firstOrNull { it.isUnfinished }
        if (busy != null) {
            pendingBusyConfirm = "正在转写「${busy.title}」。开始录音会先暂停它，录音结束后自动续跑。继续吗？" to ::doStartRecording
        } else {
            doStartRecording()
        }
    }

    fun startImportWithCheck() {
        if (!modelsLoaded) {
            UiToast.makeText(context, "正在检查模型，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        // 录音中导入必失败：选文件之前就拦下，不留一条失败记录。
        if (tasks.any { it.phase == TaskPhase.RECORDING }) {
            UiToast.makeText(context, "正在录音，录完再导入文件", Toast.LENGTH_SHORT).show()
            return
        }
        if (!canImportAudioFile(senseReady, xasrReady, qwenReady)) {
            UiToast.makeText(context, "还缺初稿模型：推荐下载 X-ASR（下载约 136 MB、占用约 175 MB，中英带标点），点下面「下载」，下完就能用", Toast.LENGTH_LONG).show()
            return
        }
        val busy = tasks.firstOrNull { it.isUnfinished }
        if (busy != null) {
            pendingBusyConfirm = "正在转写「${busy.title}」。导入新文件会先暂停它，之后自动续跑。继续吗？" to {
                filePicker.launch(arrayOf("audio/*", "video/*"))
            }
        } else {
            filePicker.launch(arrayOf("audio/*", "video/*"))
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = selectedTask?.title ?: "录音转文字",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                !modelsLoaded -> "正在检查模型…"
                                qwenReady && (senseReady || xasrReady) -> "先出初稿，再用 Qwen3-ASR 0.6B 精修"
                                qwenReady && paraReady -> "Paraformer 边说边出字，录完用 Qwen3-ASR 0.6B 精修"
                                senseReady -> "SenseVoice 初稿（下载 Qwen3-ASR 0.6B 后错字更少）"
                                xasrReady -> "X-ASR 初稿带标点（下载 Qwen3-ASR 0.6B 后错字更少）"
                                paraReady -> "Paraformer 边说边出字，已可录音；下载初稿模型可在停顿后整句重认"
                                qwenReady -> "只有精修模型：导入文件可用，录音还缺初稿模型"
                                else -> "还缺初稿模型，推荐下载 X-ASR（下载约 136 MB、占用约 175 MB）"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (selectedTask != null) selectedTaskId = null else onBack()
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (selectedTask != null) {
                        IconButton(
                            onClick = { copyFullText(context, selectedTask) },
                            enabled = selectedTask.segments.any { it.text.isNotBlank() },
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = if (selectedTask.isUnfinished) "复制已出文字（还没转完）" else "复制全文",
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        if (selectedTask == null) {
            TranscribeHomeContent(
                modifier = Modifier.fillMaxSize().padding(padding),
                tasks = tasks,
                modelsLoaded = modelsLoaded,
                paraReady = paraReady,
                senseReady = senseReady,
                xasrReady = xasrReady,
                qwenReady = qwenReady,
                qwenDownloadState = downloads[SpeechModelCatalog.QWEN3_ASR_06B],
                senseDownloadState = downloads[SpeechModelCatalog.SENSEVOICE],
                xasrDownloadState = downloads[SpeechModelCatalog.XASR],
                onStartRecord = ::startRecordingWithCheck,
                onImportFile = ::startImportWithCheck,
                onDownloadModel = { id ->
                    ModelManager.getModel(id)?.let { ModelManager.downloadModelInBackground(context, it) }
                },
                onOpenTask = { selectedTaskId = it.id },
                onRequestDelete = { deleteConfirmTask = it },
            )
        } else {
            TranscribeDetailContent(
                modifier = Modifier.fillMaxSize().padding(padding),
                task = selectedTask,
                qwenReady = qwenReady,
                qwenDownloadState = downloads[SpeechModelCatalog.QWEN3_ASR_06B],
                onStopRecording = { TranscribeEngineService.stopLiveRecording(context, selectedTask.id) },
                onDownloadQwen = {
                    ModelManager.getModel(SpeechModelCatalog.QWEN3_ASR_06B)?.let {
                        ModelManager.downloadModelInBackground(context, it)
                    }
                },
                onRefineAgain = { TranscribeEngineService.refineTask(context, selectedTask.id) },
                onEditSegment = { seg ->
                    editingSegment = seg
                    editingText = seg.text
                },
                onCopyAll = { copyFullText(context, selectedTask) },
                onExportTxt = {
                    pendingExportContent = TranscribeStore.formatTxt(selectedTask)
                    exportDocLauncher.launch("${selectedTask.title}.txt")
                },
                onExportSrt = {
                    pendingExportContent = TranscribeStore.formatSrt(selectedTask)
                    exportDocLauncher.launch("${selectedTask.title}.srt")
                },
            )
        }
    }

    val segToEdit = editingSegment
    if (segToEdit != null && selectedTask != null) {
        AlertDialog(
            onDismissRequest = { editingSegment = null },
            title = { Text("编辑段落 [${TranscribeStore.formatTimestamp(segToEdit.startMs)}]") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editingText,
                        onValueChange = { editingText = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 8,
                    )
                    Text(
                        "手动修改后的段落会锁定为「已编辑」，后台 Qwen3-ASR 精修不会覆盖你的修改。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (editingText.isBlank()) {
                        Text(
                            "清空后这一段将不再显示，也不能恢复；想保留请点「取消」。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val taskId = selectedTask.id
                        val idx = segToEdit.index
                        val updatedText = editingText
                        editingSegment = null
                        scope.launch(Dispatchers.IO) {
                            TranscribeStore.updateSegmentText(context, taskId, idx, updatedText)
                            val refreshed = TranscribeStore.listTasks(context)
                            withContext(Dispatchers.Main) { tasks = refreshed }
                        }
                    },
                ) { Text(if (editingText.isBlank()) "确认清空" else "保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingSegment = null }) { Text("取消") }
            },
        )
    }

    val taskToDelete = deleteConfirmTask
    if (taskToDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteConfirmTask = null },
            title = { Text("删除转写记录？") },
            text = { Text("将从本机删除「${taskToDelete.title}」的转写文字与长期保存在本机的录音副本（约 115 MB/小时）。删除后不能恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = taskToDelete.id
                        deleteConfirmTask = null
                        // 先让服务停下这个任务，否则正在跑的录音或精修会把刚删的记录再写回来。
                        TranscribeEngineService.cancelTask(context, id)
                        scope.launch(Dispatchers.IO) {
                            TranscribeStore.deleteTask(context, id)
                            val refreshed = TranscribeStore.listTasks(context)
                            withContext(Dispatchers.Main) {
                                tasks = refreshed
                                if (selectedTaskId == id) selectedTaskId = null
                            }
                        }
                    },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmTask = null }) { Text("取消") }
            },
        )
    }

    exportFailure?.let { failure ->
        TranscribeExportFailureDialog(failure) { exportFailure = null }
    }

    val busyConfirm = pendingBusyConfirm
    if (busyConfirm != null) {
        AlertDialog(
            onDismissRequest = { pendingBusyConfirm = null },
            title = { Text("先暂停正在转写的任务？") },
            text = { Text(busyConfirm.first) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingBusyConfirm = null
                        busyConfirm.second()
                    },
                ) { Text("继续") }
            },
            dismissButton = {
                TextButton(onClick = { pendingBusyConfirm = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun TranscribeHomeContent(
    modifier: Modifier,
    tasks: List<TranscribeTask>,
    modelsLoaded: Boolean,
    paraReady: Boolean,
    senseReady: Boolean,
    xasrReady: Boolean,
    qwenReady: Boolean,
    qwenDownloadState: ModelDownloadState?,
    senseDownloadState: ModelDownloadState?,
    xasrDownloadState: ModelDownloadState?,
    onStartRecord: () -> Unit,
    onImportFile: () -> Unit,
    onDownloadModel: (String) -> Unit,
    onOpenTask: (TranscribeTask) -> Unit,
    onRequestDelete: (TranscribeTask) -> Unit,
) {
    LazyColumn(
        modifier = modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TranscribeActionHeroCard(
                    modifier = Modifier.weight(1f).testTag("transcribe-start-record"),
                    icon = Icons.TwoTone.Mic,
                    title = "开始录音",
                    subtitle = when {
                        !modelsLoaded -> "正在检查模型…"
                        paraReady && (senseReady || xasrReady) -> "边录边转写，停顿后整句重认修正"
                        paraReady -> "边说边出字，停顿分段（没有整句重认）"
                        senseReady || xasrReady -> "边录边转写，停顿后出整句"
                        else -> "还缺初稿模型，下完就能录"
                    },
                    modelCaption = if (!modelsLoaded) "正在检查模型…" else buildString {
                        if (paraReady) append("Paraformer")
                        if (senseReady || xasrReady) {
                            if (paraReady) append(" → ")
                            append(if (senseReady) "SenseVoice" else "X-ASR")
                        }
                        if (!paraReady && !senseReady && !xasrReady) append("待下载初稿模型")
                        if (qwenReady) append(" → Qwen3-ASR")
                    },
                    emphasized = true,
                    onClick = onStartRecord,
                )
                TranscribeActionHeroCard(
                    modifier = Modifier.weight(1f).testTag("transcribe-import-file"),
                    icon = Icons.TwoTone.AudioFile,
                    title = "导入音视频",
                    subtitle = "音频、视频文件分段转成文字；多音轨只转第一条音轨",
                    modelCaption = if (!modelsLoaded) "正在检查模型…" else
                        (if (senseReady) "SenseVoice" else if (xasrReady) "X-ASR" else if (qwenReady) "Qwen3-ASR 直接精修" else "待下载初稿模型") +
                        if (qwenReady && (senseReady || xasrReady)) " → Qwen3-ASR 0.6B" else if (!qwenReady) " · 可加装 Qwen3" else "",
                    emphasized = false,
                    onClick = onImportFile,
                )
            }
        }

        if (modelsLoaded && (!senseReady || !qwenReady)) {
            item {
                ModelReadinessBanner(
                    paraReady = paraReady,
                    senseReady = senseReady,
                    xasrReady = xasrReady,
                    qwenReady = qwenReady,
                    senseDownloadState = senseDownloadState,
                    xasrDownloadState = xasrDownloadState,
                    qwenDownloadState = qwenDownloadState,
                    onDownloadModel = onDownloadModel,
                )
            }
        }

        item {
            Text(
                text = "识别在本机完成、不上传录音；下载模型和读取云盘文件需要联网。录音会长期保存在本机（约 115 MB/小时），删除记录时一并删除。锁屏后可继续录，最长约 6 小时，系统超时可能停录，已录部分会保留。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "全部转写记录",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "识别在本机完成 · 不上传录音",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (tasks.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.TwoTone.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp),
                        )
                        Text("还没有转写记录", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            "点击上方「开始录音」记录课堂/会议，或「导入音视频」转写本地 MP3、M4A、WAV、MP4 文件。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(tasks, key = { it.id }) { task ->
                TranscribeTaskSummaryCard(
                    task = task,
                    onClick = { onOpenTask(task) },
                    onDelete = { onRequestDelete(task) },
                )
            }
        }
    }
}

@Composable
private fun TranscribeActionHeroCard(
    modifier: Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    modelCaption: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = if (emphasized) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val contentColor = if (emphasized) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Card(
        modifier = modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor, contentColor = contentColor),
        border = BorderStroke(
            width = 1.dp,
            color = if (emphasized) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (emphasized) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.secondaryContainer,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor.copy(alpha = 0.82f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                modelCaption,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.68f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ModelReadinessBanner(
    paraReady: Boolean,
    senseReady: Boolean,
    xasrReady: Boolean,
    qwenReady: Boolean,
    senseDownloadState: ModelDownloadState?,
    xasrDownloadState: ModelDownloadState?,
    qwenDownloadState: ModelDownloadState?,
    onDownloadModel: (String) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!senseReady && !xasrReady) {
                // 缺哪个说哪个、推荐哪个：中英用 X-ASR 更小带标点；日粤韩才需要 SenseVoice。
                // 只有 Paraformer 时已经能录音，这里是可选的整句重认，不说成「缺模型不能用」。
                SingleModelDownloadBar(
                    title = if (paraReady) "可选：停顿后整句重认（推荐 X-ASR）" else "初稿模型还没下载（推荐 X-ASR）",
                    modelSmall = "X-ASR · 中英整句带标点 · 下载约 136 MB、占用约 175 MB" +
                        if (paraReady) "；不下也能用 Paraformer 录音" else "，下完就能用",
                    state = xasrDownloadState,
                    onDownload = { onDownloadModel(SpeechModelCatalog.XASR) },
                )
            }
            if (!senseReady) {
                // 装了 X-ASR 也要留 SenseVoice 入口：日语、粤语、韩语只有它能认。
                SingleModelDownloadBar(
                    title = if (xasrReady) "可选：日语、粤语、韩语用这个" else "要用日语、粤语、韩语再下这个",
                    modelSmall = "SenseVoice · 中英日粤韩 · 下载约 240 MB、占用约 240 MB",
                    state = senseDownloadState,
                    onDownload = { onDownloadModel(SpeechModelCatalog.SENSEVOICE) },
                )
            }
            if (!senseReady && !qwenReady) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
            if (!qwenReady) {
                SingleModelDownloadBar(
                    title = "精修模型（中英推荐）",
                    modelSmall = "Qwen3-ASR 0.6B · 再听一遍改错字 · 下载约 838 MB、占用约 987 MB。主要转日语等非中英内容时可能不送精修，可先不下；内存不足或机身过热时录音中不精修，录完再精修",
                    state = qwenDownloadState,
                    onDownload = { onDownloadModel(SpeechModelCatalog.QWEN3_ASR_06B) },
                )
            }
        }
    }
}

@Composable
private fun SingleModelDownloadBar(
    title: String,
    modelSmall: String,
    state: ModelDownloadState?,
    onDownload: () -> Unit,
) {
    val progress = (state as? ModelDownloadState.Downloading)?.progress?.coerceIn(0f, 1f)
    val error = (state as? ModelDownloadState.Error)?.message
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.TwoTone.AutoAwesome,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Column(
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(modelSmall, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (error != null) {
                Text(error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (progress != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
            }
        } else {
            FilledTonalButton(
                onClick = onDownload,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Icon(Icons.TwoTone.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (error != null) "重试" else "下载", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun TranscribeTaskSummaryCard(
    task: TranscribeTask,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                PhaseStatusChip(task)
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.DeleteOutline,
                        contentDescription = "删除",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            val snippet = task.fullText.replace('\n', ' ').trim()
            if (snippet.isNotEmpty()) {
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = buildString {
                    append("时长 ").append(TranscribeStore.formatTimestamp(task.durationMs))
                    append(" · 共 ").append(task.visibleSegmentCount).append(" 段")
                    if (task.refinedSegmentCount > 0) {
                        append(" · Qwen3-ASR 精修 ").append(task.refinedSegmentCount).append(" 段")
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
        }
    }
}

@Composable
private fun PhaseStatusChip(task: TranscribeTask) {
    val label = when (task.phase) {
        TaskPhase.DRAFTING -> "初稿 ${task.completedDrafts}/${task.totalSegments.coerceAtLeast(1)}"
        TaskPhase.REFINING -> "精修进度 ${task.refinedCount}/${task.totalSegments.coerceAtLeast(1)}"
        else -> task.phase.label
    }
    val highlight = task.phase == TaskPhase.RECORDING || task.phase == TaskPhase.REFINING || task.phase == TaskPhase.DRAFTING
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (highlight) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranscribeDetailContent(
    modifier: Modifier,
    task: TranscribeTask,
    qwenReady: Boolean,
    qwenDownloadState: ModelDownloadState?,
    onStopRecording: () -> Unit,
    onDownloadQwen: () -> Unit,
    onRefineAgain: () -> Unit,
    onEditSegment: (TranscribeSegment) -> Unit,
    onCopyAll: () -> Unit,
    onExportTxt: () -> Unit,
    onExportSrt: () -> Unit,
) {
    val context = LocalContext.current
    val audioFile = remember(task.id, task.audioFileName) {
        task.audioFileName?.let { File(TranscribeStore.dir(context), it) }?.takeIf { it.isFile }
    }

    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var playPosMs by remember { mutableLongStateOf(0L) }
    var playDurMs by remember { mutableIntStateOf(0) }

    DisposableEffect(task.id, task.phase) {
        onDispose {
            runCatching { mediaPlayer?.release() }
            mediaPlayer = null
            isPlaying = false
        }
    }

    LaunchedEffect(isPlaying, mediaPlayer) {
        while (isPlaying && mediaPlayer != null) {
            playPosMs = runCatching { mediaPlayer?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
            delay(200L)
        }
    }

    fun ensurePlayer(): MediaPlayer? {
        if (task.phase == TaskPhase.RECORDING) return null
        val f = audioFile ?: return null
        mediaPlayer?.let { return it }
        return runCatching {
            MediaPlayer().apply {
                setDataSource(f.absolutePath)
                prepare()
                playDurMs = duration.coerceAtLeast(1)
                setOnCompletionListener {
                    isPlaying = false
                    playPosMs = 0L
                }
                setOnErrorListener { _, _, _ ->
                    isPlaying = false
                    UiToast.makeText(context, "录音播放失败，文件可能已损坏", Toast.LENGTH_SHORT).show()
                    true
                }
            }.also { mediaPlayer = it }
        }.getOrNull()
    }

    fun seekAndPlay(targetMs: Long) {
        val player = ensurePlayer() ?: run {
            UiToast.makeText(context, "录音文件打不开，无法播放", Toast.LENGTH_SHORT).show()
            return
        }
        val total = player.duration.coerceAtLeast(1)
        val clamped = targetMs.coerceIn(0L, total.toLong()).toInt()
        player.seekTo(clamped)
        playPosMs = clamped.toLong()
        if (!player.isPlaying) {
            player.start()
            isPlaying = true
        }
    }

    Column(modifier = modifier) {
        // 顶部状态进度与播放器卡片
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PhaseStatusChip(task)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when (task.phase) {
                            TaskPhase.RECORDING -> "边录边转写 · 时长 ${TranscribeStore.formatTimestamp(task.durationMs)}；锁屏后继续录，最长约 6 小时，系统超时可能停录，已录部分会保留"
                            TaskPhase.DRAFTING -> "正在出初稿，已出的文字可以看（还不是全文）"
                            TaskPhase.REFINING ->
                                if (task.visibleSegmentCount == 0) "正在精修，精修完一段显示一段"
                                else "正在精修，已出的文字可以看、可以复制（还不是全文）"
                            TaskPhase.PAUSED_BY_KEYBOARD -> "正在用键盘语音输入，精修先停一下"
                            TaskPhase.COMPLETED -> "时长 ${TranscribeStore.formatTimestamp(task.durationMs)} · 共 ${task.visibleSegmentCount} 段"
                            TaskPhase.DECODING -> "正在解析音轨…"
                            TaskPhase.FAILED -> task.errorMessage ?: "转写中断"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (task.phase == TaskPhase.FAILED) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (task.phase == TaskPhase.RECORDING) {
                        Button(
                            onClick = onStopRecording,
                            modifier = Modifier.testTag("transcribe-stop-record"),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("完成录音")
                        }
                    }
                }

                if (task.phase == TaskPhase.DRAFTING || task.phase == TaskPhase.REFINING || task.phase == TaskPhase.DECODING) {
                    val total = task.totalSegments.coerceAtLeast(1)
                    val frac = when (task.phase) {
                        TaskPhase.DECODING -> null
                        TaskPhase.DRAFTING -> (task.completedDrafts.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        TaskPhase.REFINING -> (task.refinedCount.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        else -> null
                    }
                    if (frac != null) {
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                if (audioFile != null && task.phase != TaskPhase.RECORDING && task.phase != TaskPhase.DECODING) {
                    val maxMs = maxOf(playDurMs.toLong(), task.durationMs, 1L)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {
                                val player = ensurePlayer() ?: run {
                                    UiToast.makeText(context, "录音文件打不开，无法播放", Toast.LENGTH_SHORT).show()
                                    return@IconButton
                                }
                                if (player.isPlaying) {
                                    player.pause()
                                    isPlaying = false
                                } else {
                                    player.start()
                                    isPlaying = true
                                }
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "暂停播放" else "播放录音",
                            )
                        }
                        Slider(
                            value = playPosMs.toFloat().coerceIn(0f, maxMs.toFloat()),
                            onValueChange = { next ->
                                val clamped = next.toLong().coerceIn(0L, maxMs)
                                playPosMs = clamped
                                mediaPlayer?.seekTo(clamped.toInt())
                            },
                            onValueChangeFinished = {
                                // 还没点过播放时播放器不存在：松手时建好并跳到拖到的位置，不静默丢弃。
                                val player = ensurePlayer()
                                if (player == null) {
                                    UiToast.makeText(context, "录音文件打不开，无法播放", Toast.LENGTH_SHORT).show()
                                } else {
                                    player.seekTo(playPosMs.coerceIn(0L, maxMs).toInt())
                                }
                            },
                            valueRange = 0f..maxMs.toFloat().coerceAtLeast(1f),
                            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                        )
                        Text(
                            text = "${TranscribeStore.formatTimestamp(playPosMs)} / ${TranscribeStore.formatTimestamp(maxMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = onCopyAll,
                        enabled = task.segments.any { it.text.isNotBlank() },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (task.isUnfinished) "复制已出文字" else "复制全文", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onExportTxt,
                        enabled = task.segments.any { it.text.isNotBlank() },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.TwoTone.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (task.isUnfinished) "导出已出文字 TXT" else "导出 TXT", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onExportSrt,
                        enabled = task.segments.any { it.text.isNotBlank() },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.TwoTone.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (task.isUnfinished) "导出已出文字 SRT（按段）" else "导出 SRT 字幕（按段）", style = MaterialTheme.typography.labelMedium)
                    }
                    if (qwenReady && audioFile != null &&
                        (task.phase == TaskPhase.COMPLETED || task.phase == TaskPhase.FAILED) &&
                        task.segments.any { it.stage != SegmentStage.EDITED && it.endMs > it.startMs }
                    ) {
                        FilledTonalButton(
                            onClick = onRefineAgain,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("用 Qwen3 重新精修", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    if (!qwenReady) {
                        val dlProgress = (qwenDownloadState as? ModelDownloadState.Downloading)?.progress
                        FilledTonalButton(
                            onClick = onDownloadQwen,
                            enabled = dlProgress == null,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                if (dlProgress != null) "Qwen3 下载 ${(dlProgress * 100).toInt()}%"
                                else "下载 Qwen3-ASR 精修（下载约 838 MB、占用约 987 MB）",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                Text(
                    text = buildString {
                        append("SRT 按转写段导出（每段约 6 到 22 秒），不是逐句字幕。")
                        if (!qwenReady && task.phase == TaskPhase.COMPLETED) {
                            append("下载 Qwen3-ASR 后，可点「用 Qwen3 重新精修」再精修这条记录；手改过的段不会被覆盖。")
                        }
                        if (task.isUnfinished) append("转写还没完成，复制和导出只有已出的文字。")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 分段转写时间轴
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 精修判为噪声、文字清空的段不显示（导出时同样跳过）。
            items(task.segments.filter { it.text.isNotBlank() }, key = { "${it.index}:${it.stage}" }) { seg ->
                TranscribeSegmentCard(
                    segment = seg,
                    canSeek = audioFile != null && task.phase != TaskPhase.RECORDING,
                    onSeek = { seekAndPlay(seg.startMs) },
                    onEdit = { onEditSegment(seg) },
                )
            }
        }
    }
}

@Composable
private fun TranscribeSegmentCard(
    segment: TranscribeSegment,
    canSeek: Boolean,
    onSeek: () -> Unit,
    onEdit: () -> Unit,
) {
    val isRefined = segment.stage == SegmentStage.REFINED
    val isEdited = segment.stage == SegmentStage.EDITED
    Card(
        modifier = Modifier.fillMaxWidth().testTag("transcribe-segment:${segment.index}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (isRefined) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = if (canSeek) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onSeek) else Modifier,
                ) {
                    Text(
                        text = "${TranscribeStore.formatTimestamp(segment.startMs)} - ${TranscribeStore.formatTimestamp(segment.endMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${segment.stage.label} · ${segment.modelBadge}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isRefined || isEdited) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (segment.stage != SegmentStage.STREAMING) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = "编辑此段",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Text(
                text = segment.text.ifBlank { "（无语音文本）" },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (isRefined && segment.draftText.isNotBlank() && segment.draftText != segment.text) {
                Text(
                    text = "初稿（${segment.draftModelBadge}）：${segment.draftText}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                )
            }
        }
    }
}

private fun copyFullText(context: Context, task: TranscribeTask) {
    val text = task.fullText
    if (text.isBlank()) return
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(task.title, text))
    UiToast.makeText(
        context,
        if (task.isUnfinished) "已复制已出的文字（转写还没完成）" else "已复制全文到剪贴板",
        Toast.LENGTH_SHORT,
    ).show()
}

/**
 * 转写导出失败弹窗：完整错误长文可滚动、可选中复制；点「知道了」才关，
 * 点弹窗外/返回不关，免得没看清就没了。
 */
@Composable
internal fun TranscribeExportFailureDialog(message: String, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("导出失败") },
        text = {
            SelectionContainer {
                Column(
                    Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())
                        .testTag("transcribe-export-failure"),
                ) {
                    Text(message, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose, modifier = Modifier.testTag("transcribe-export-failure-close")) {
                Text("知道了")
            }
        },
    )
}
