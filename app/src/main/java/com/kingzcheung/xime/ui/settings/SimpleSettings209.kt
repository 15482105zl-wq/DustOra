package com.kingzcheung.xime.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kingzcheung.xime.model.BuiltinModelCatalog
import com.kingzcheung.xime.model.ModelDownloadState
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.speech.AsrModelManager
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.speech.VoiceOtherAudio
import com.kingzcheung.xime.ui.i18n.Text
import com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences
import com.kingzcheung.xime.ui.theme.settingsLiquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 2.0.9 设置最简版：首页一屏，语音/键盘/皮肤/剪贴板四页只留常用项，其余全进高级设置。
 * 首页和所有子页同一套液态玻璃卡片（[settingsLiquidGlass]）加柔和渐变底；
 * Android 13 以下半透明降级，省电时关折射。功能不删、用户设置不变，搜索可达每一项。
 */

/** 清新薄荷渐变底：浅色薄荷底、深色深绿底，亮薄荷光晕；滚动只画一次背景。 */
@Composable
internal fun Modifier.settingsGlassBackground(): Modifier {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val top = scheme.background
    val bottom = if (dark) Color(0xFF081711) else Color(0xFFDCEFE3)
    val glow = scheme.tertiary.copy(alpha = if (dark) 0.10f else 0.12f)
    return background(Brush.verticalGradient(listOf(top, bottom)))
        .background(Brush.radialGradient(listOf(glow, Color.Transparent)))
}

/**
 * 液态玻璃卡片底色，首页卡片、子页分组卡、搜索框共用一份：
 * 浅色白卡（0.85 白压薄荷底），深色深绿卡 #123128（surfaceContainerHigh，0.92 压深绿底，
 * 接近模板实底，深色白字对比约 14）。
 */
@Composable
internal fun settingsGlassCardColor(): Color {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    return if (dark) scheme.surfaceContainerHigh.copy(alpha = 0.92f)
        else Color.White.copy(alpha = 0.85f)
}

/** 一张液态玻璃卡片：半透明底加亮边，内容在里面。 */
@Composable
internal fun SettingsGlassCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val fill = settingsGlassCardColor()
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(fill)
            .settingsLiquidGlass(20.dp)
    ) { Column { content() } }
}

@Composable
internal fun SimpleDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 20.dp, end = 20.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    )
}

/** 一行：左边标题加简单说明，右边状态字和箭头。标题下说明说清是干什么的。 */
@Composable
internal fun SimpleRow(
    title: String,
    subtitle: String? = null,
    status: String? = null,
    arrow: Boolean = true,
    anchor: String = title,
    onClick: () -> Unit,
) {
    Row(
        Modifier.settingsSearchAnchor(anchor).fillMaxWidth().clickable(onClick = onClick)
            .heightIn(min = 58.dp).padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("simple-row:$anchor"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) Text(
                subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (status != null) Text(
            status, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (arrow) {
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SimpleToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    anchor: String = title,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.settingsSearchAnchor(anchor).fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .heightIn(min = 58.dp).padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("simple-toggle:$anchor"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) Text(
                subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange, colors = settingsSwitchColors())
    }
}

/** 子页外壳：渐变底加标题栏，内容滚动。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SimpleSettingsScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        containerColor = Color.Transparent,
        modifier = Modifier.fillMaxSize().settingsGlassBackground(),
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) { content() }
    }
}

/** 单选弹框：选项短名，选中打点。 */
@Composable
internal fun <T> SimpleChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    current: T,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable { onPick(value) }
                            .testTag("simple-choice:$label"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == current, onClick = { onPick(value) })
                        Spacer(Modifier.width(8.dp))
                        Text(
                            label, style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (value == current) FontWeight.Medium else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** 键盘页：九键/全键/手写一个选项，加简繁、模糊音。 */
@Composable
fun SimpleKeyboardContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit) {
    val context = LocalContext.current
    val jump = LocalSettingsJump.current
    val input = rememberKeyboardInputPreferences()
    var schema by remember { mutableStateOf(SettingsPreferences.getCurrentSchema(context)) }
    var pickingLayout by remember { mutableStateOf(false) }
    var pickingScript by remember { mutableStateOf(false) }
    val layoutLabel = when (schema) {
        "t9_pinyin" -> "九键"
        "handwriting" -> "手写"
        else -> "全键"
    }
    SimpleSettingsScaffold("键盘", onBack) {
        SettingsGlassCard {
            SimpleRow("键盘", subtitle = "九键、全键还是手写，选一种打字方式", status = layoutLabel, anchor = "键盘") { pickingLayout = true }
            SimpleDivider()
            SimpleRow(
                "简繁", subtitle = "打出来是简体还是繁体", status = if (input.traditionalOutput) "繁体" else "简体", anchor = "简繁",
            ) { pickingScript = true }
            SimpleDivider()
            SimpleRow("模糊音", subtitle = "平翘舌、前后鼻音分不清时打开", anchor = "模糊音") {
                val entry = SettingsSearchEntry("模糊音", "键盘", SettingsRoutes.ChineseInput, anchor = "模糊音")
                if (jump != null) jump(entry) else onNavigateToRoute(entry.target)
            }
        }
    }
    if (pickingLayout) SimpleChoiceDialog(
        title = "键盘",
        options = listOf("t9_pinyin" to "九键", "rime_ice" to "全键", "handwriting" to "手写"),
        current = when (schema) { "t9_pinyin" -> "t9_pinyin"; "handwriting" -> "handwriting"; else -> "rime_ice" },
        onPick = { picked ->
            pickingLayout = false
            if (picked != schema) {
                schema = picked
                SettingsPreferences.setCurrentSchema(context, picked)
            }
        },
        onDismiss = { pickingLayout = false },
    )
    if (pickingScript) SimpleChoiceDialog(
        title = "简繁",
        options = listOf(false to "简体", true to "繁体"),
        current = input.traditionalOutput,
        onPick = { traditional ->
            pickingScript = false
            input.copy(traditionalOutput = traditional).save(context)
        },
        onDismiss = { pickingScript = false },
    )
}

/** 皮肤页：颜色深浅按键字号同页合成一个入口，候选字号单独一行。 */
@Composable
fun SimpleSkinContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit) {
    val context = LocalContext.current
    val jump = LocalSettingsJump.current
    val darkMode = SettingsPreferences.getDarkMode(context)
    val darkLabel = when (darkMode) { 0 -> "浅色"; 1 -> "深色"; else -> "跟随系统" }
    fun go(entry: SettingsSearchEntry) {
        if (jump != null) jump(entry) else onNavigateToRoute(entry.target)
    }
    SimpleSettingsScaffold("皮肤", onBack) {
        SettingsGlassCard {
            // 主题颜色、深浅色、按键字号都在同一页，合成一个入口，不再分三个标题点进去同页。
            SimpleRow(
                "键盘颜色、深浅和按键字号",
                subtitle = "选一套键盘颜色，浅色深色，按键上字母的大小都在里面",
                status = darkLabel, anchor = "主题颜色",
            ) {
                go(SettingsSearchEntry("主题颜色", "皮肤", SettingsRoutes.Theme, anchor = "主题颜色"))
            }
            SimpleDivider()
            SimpleRow("候选字号", subtitle = "候选栏里字的大小，太小看不清就调大", anchor = "候选字号") {
                go(
                    SettingsSearchEntry(
                        "候选字大小", "皮肤", "${SettingsRoutes.LayoutDisplay}?page=candidates",
                        anchor = "候选字大小",
                    )
                )
            }
        }
    }
}

/** 剪贴板页：记录开关、验证码自动复制、清空记录。 */
@Composable
fun SimpleClipboardContent(onBack: () -> Unit) {
    val context = LocalContext.current
    var record by remember { mutableStateOf(SettingsPreferences.isClipboardRecordEnabled(context)) }
    var confirmingClear by remember { mutableStateOf(false) }
    SimpleSettingsScaffold("剪贴板", onBack) {
        SettingsGlassCard {
            SimpleToggleRow("记录剪贴板", subtitle = "复制过的内容留着，之后能翻出来再粘贴", checked = record, anchor = "记录剪贴板") {
                record = it
                SettingsPreferences.setClipboardRecordEnabled(context, it)
            }
            SimpleDivider()
            VerificationCodeSimpleRow()
            SimpleDivider()
            SimpleRow("清空记录", subtitle = "清空后不能恢复", anchor = "清空记录") {
                confirmingClear = true
            }
        }
    }
    if (confirmingClear) AlertDialog(
        onDismissRequest = { confirmingClear = false },
        title = { Text("清空记录") },
        text = { Text("清空后不能恢复。") },
        confirmButton = {
            TextButton(onClick = {
                confirmingClear = false
                com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context).clearAll()
            }) { Text("清空") }
        },
        dismissButton = {
            TextButton(onClick = { confirmingClear = false }) { Text("取消") }
        },
    )
}

/** 验证码自动复制：打开才申请短信权限，下面写明需要短信权限。 */
@Composable
private fun VerificationCodeSimpleRow() {
    val context = LocalContext.current
    fun hasPermission() = ContextCompat.checkSelfPermission(
        context, Manifest.permission.RECEIVE_SMS,
    ) == PackageManager.PERMISSION_GRANTED
    var enabled by remember {
        mutableStateOf(SettingsPreferences.isSmsCodeEnabled(context) && hasPermission())
    }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        denied = !granted
        enabled = granted
        SettingsPreferences.setSmsCodeEnabled(context, granted)
    }
    Column {
        SimpleToggleRow(
            "验证码自动复制", subtitle = "收到验证码短信自动复制，粘贴时直接用。需要短信权限", checked = enabled, anchor = "验证码自动复制",
        ) { checked ->
            denied = false
            if (checked && !hasPermission()) launcher.launch(Manifest.permission.RECEIVE_SMS)
            else {
                enabled = checked
                SettingsPreferences.setSmsCodeEnabled(context, checked)
            }
        }
        if (denied) Text(
            "未获得短信权限。请在系统设置里允许 DustOra 接收短信，再回到这里。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
    }
}

/**
 * 语音页：高准确模式、过滤旁人声音、常说的词、标点、说完即发、整理、屏蔽外放音、蓝牙耳机麦克风。
 * 过滤旁人声音默认关；没下载声纹模型时开开关先弹下载确认（约 27 MB，移动数据写明流量），
 * 下好自动开；模型没下好不生效，行为同现在。
 * 高准确 = 中文说完后用 X-ASR 再认一遍；没下载时开开关先提示下载约 136MB，
 * 下载好默认启用，用户自己选过识别方式的不改。整理默认关，行下可直接下载
 * Qwen3-0.6B 智能整理语言模型（约397MB）；下载后本地模型整理，超时回退规则版。
 * 屏蔽外放音这里只开关，压低还是暂停在高级设置里选，老选择保持。
 */
@Composable
fun SimpleVoiceContent(onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { AsrModelManager(context) }
    val downloads by ModelManager.downloadStates.collectAsState()
    var xasrReady by remember { mutableStateOf<Boolean?>(null) }
    var finalizer by remember { mutableStateOf(SettingsPreferences.getSttWholeFinalizer(context)) }
    var wholeSentence by remember { mutableStateOf(SettingsPreferences.isSttWholeSentence(context)) }
    var confirmingDownload by remember { mutableStateOf(false) }
    var speakerFilter by remember { mutableStateOf(SettingsPreferences.isSttSpeakerFilter(context)) }
    var speakerModelReady by remember { mutableStateOf<Boolean?>(null) }
    var confirmingSpeakerDownload by remember { mutableStateOf(false) }
    // 点了下载确认等模型下好：下好就在这一页自动打开，不用再点一次开关。
    var speakerFilterPending by remember { mutableStateOf(false) }
    var editingWords by remember { mutableStateOf(false) }
    var punctuationOpen by remember { mutableStateOf(false) }
    val voiceFocus = SettingsSearchFocus.request
    LaunchedEffect(voiceFocus) {
        if (voiceFocus != null && voiceFocus.keys.any {
                it in setOf("标点", "标点方式", "自动加标点", "停顿处加空格",
                    "逗号、顿号、分号", "句号", "问号、感叹号", "末尾的标点")
            }) punctuationOpen = true
    }
    var autoSend by remember { mutableStateOf(SettingsPreferences.isSttAutoSend(context)) }
    var tidy by remember { mutableStateOf(SettingsPreferences.isSttTidyEnabled(context)) }
    var tidyUndoSeconds by remember { mutableStateOf(SettingsPreferences.getTidyUndoSeconds(context).toFloat()) }
    var tidyModelReady by remember { mutableStateOf<Boolean?>(null) }
    var confirmingTidyDownload by remember { mutableStateOf(false) }
    var otherAudio by remember { mutableStateOf(SettingsPreferences.getSttOtherAudio(context)) }
    var bluetoothMic by remember { mutableStateOf(SettingsPreferences.isSttBluetoothMic(context)) }

    // 上游 1.16.12 换了语音调度（speech-arch-1214）：定稿模型不再手选存 stt_whole_finalizer，
    // 由调度表按已下载模型定（AsrModelManager.plannedFinalizer），手动指定走中文听写组合
    // （高级设置 OfflineModelCard 同一条路）。高准确开关就落到这条手动组合上：
    // 开 = paraformer:sensevoice,xasr（组合里唯一带 X-ASR 定稿的）+ 整句定稿开；
    // 关 = paraformer:sensevoice（不带 X-ASR，自动调度也不会再把它选回来），整句开关不动，和旧版一样。
    fun applyHighAccuracy(on: Boolean) {
        manager.setManualDictation(
            com.kingzcheung.xime.settings.InputLanguage.CHINESE,
            if (on) "paraformer:sensevoice,xasr" else "paraformer:sensevoice",
        )
        if (on) {
            wholeSentence = true
            SettingsPreferences.setSttWholeSentence(context, true)
        }
        finalizer = SettingsPreferences.getSttWholeFinalizer(context)
    }

    LaunchedEffect(downloads) {
        val ready = withContext(Dispatchers.IO) {
            runCatching { manager.isXasrReady() }.getOrDefault(false)
        }
        xasrReady = ready
        // 下载状态变了，调度结果可能跟着变（自动时 X-ASR 下好就用它定稿），重读一遍开关状态。
        finalizer = SettingsPreferences.getSttWholeFinalizer(context)
        // 下载好默认启用：没手动指定过中文听写组合、且说完后再认一遍本来就开着的人才自动开，
        // 用户自己选过（含关过高准确）的不动。自动调度已经选了 X-ASR 时不用再钉手动组合。
        if (ready && manager.manualDictation(com.kingzcheung.xime.settings.InputLanguage.CHINESE) == null &&
            finalizer != SpeechModelCatalog.XASR && wholeSentence
        ) applyHighAccuracy(true)
    }
    // 整理模型下没下好：下载状态一变就重查（只查文件大小，不哈希整文件）。
    LaunchedEffect(downloads) {
        tidyModelReady = withContext(Dispatchers.IO) {
            runCatching { ModelManager.isModelDownloaded(context, BuiltinModelCatalog.TIDY_MODEL) }
                .getOrDefault(false)
        }
    }
    // 过滤旁人声音的声纹模型下没下好：下载状态一变就重查（只查文件大小，不哈希整文件）。
    LaunchedEffect(downloads) {
        val ready = withContext(Dispatchers.IO) {
            runCatching { ModelManager.isModelDownloaded(context, BuiltinModelCatalog.SPEAKER_MODEL) }
                .getOrDefault(false)
        }
        speakerModelReady = ready
        if (ready && speakerFilterPending) {
            speakerFilterPending = false
            speakerFilter = true
            SettingsPreferences.setSttSpeakerFilter(context, true)
        }
    }
    val speakerDownloadState = downloads[BuiltinModelCatalog.SPEAKER_MODEL]
    val speakerDownloading = speakerDownloadState is ModelDownloadState.Downloading
    val speakerFilterSubtitle = when {
        speakerDownloading -> "正在下载声纹模型 ${((speakerDownloadState as ModelDownloadState.Downloading).progress * 100).toInt()}%，下好自动打开"
        speakerModelReady == false -> "按住说话时，只输入离手机最近的那个人的声音，旁边别人说话、电影声不输入。需下载声纹模型约 27 MB"
        else -> "按住说话时，只输入离手机最近的那个人的声音，旁边别人说话、电影声不输入"
    }
    val tidyDownloadState = downloads[BuiltinModelCatalog.TIDY_MODEL]
    val downloadState = downloads[SpeechModelCatalog.XASR]
    val downloading = downloadState is ModelDownloadState.Downloading
    val highAccuracyOn = xasrReady == true && finalizer == SpeechModelCatalog.XASR && wholeSentence
    val highAccuracySubtitle = when {
        downloading -> {
            val percent = ((downloadState as ModelDownloadState.Downloading).progress * 100).toInt()
            "正在下载 $percent%"
        }
        xasrReady == false -> "说完再认一遍，更准。需下载约 136MB，建议 Wi-Fi"
        else -> "说完再认一遍，中文更准，就是慢一点"
    }

    SimpleSettingsScaffold("语音", onBack) {
        SettingsGlassCard {
            SimpleToggleRow(
                "高准确模式", subtitle = highAccuracySubtitle,
                checked = highAccuracyOn, anchor = "高准确模式",
            ) { checked ->
                if (!checked) applyHighAccuracy(false)
                else if (xasrReady == true) applyHighAccuracy(true)
                else confirmingDownload = true
            }
            SimpleDivider()
            SimpleToggleRow(
                "过滤旁人声音", subtitle = speakerFilterSubtitle,
                checked = speakerFilter && speakerModelReady == true, anchor = "过滤旁人声音",
            ) { checked ->
                if (!checked) {
                    speakerFilter = false
                    speakerFilterPending = false
                    SettingsPreferences.setSttSpeakerFilter(context, false)
                } else if (speakerModelReady == true) {
                    speakerFilter = true
                    SettingsPreferences.setSttSpeakerFilter(context, true)
                } else confirmingSpeakerDownload = true
            }
            SimpleDivider()
            SimpleRow("常说的词", subtitle = "人名、店名写进去，说的时候更容易认对。只收 2 到 6 个汉字", anchor = "常说的词") { editingWords = true }
            SimpleDivider()
            Row(
                Modifier.settingsSearchAnchor("标点").fillMaxWidth()
                    .clickable { punctuationOpen = !punctuationOpen }
                    .heightIn(min = 58.dp).padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("simple-row:标点"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "标点", style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "说话时标点怎么加，自动加还是不加",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    if (punctuationOpen) Icons.Filled.KeyboardArrowUp
                    else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (punctuationOpen) "收起" else "展开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (punctuationOpen) SpeechPunctuationSettings()
            SimpleDivider()
            SimpleToggleRow("说完即发", subtitle = "说完倒数几秒自动发送，不用再点发送", checked = autoSend, anchor = "说完即发") {
                autoSend = it
                SettingsPreferences.setSttAutoSend(context, it)
            }
            SimpleDivider()
            SimpleToggleRow(
                "智能整理",
                subtitle = "打完字点扩展栏或菜单栏的羽毛图标，删口水词、补标点，可撤回修改。" +
                    "需下载 Qwen3-0.6B 语言模型（约397MB），下载后本地整理，不联网",
                checked = tidy, anchor = "智能整理",
            ) {
                tidy = it
                SettingsPreferences.setSttTidyEnabled(context, it)
            }
            // 整理模型直接下载入口：走模型库同一套后台下载（ModelManager），
            // 进度、失败重试、已下载状态都在这一行看；模型库「其他」里也能看到它。
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
                    .testTag("tidy-model-download"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    tidyDownloadState is ModelDownloadState.Downloading -> {
                        Column(Modifier.weight(1f)) {
                            LinearProgressIndicator(
                                progress = { tidyDownloadState.progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "正在下载整理模型 ${(tidyDownloadState.progress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    tidyModelReady == true -> Text(
                        "整理模型已下载",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    else -> {
                        Column(Modifier.weight(1f)) {
                            if (tidyDownloadState is ModelDownloadState.Error) Text(
                                tidyDownloadState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        TextButton(onClick = { confirmingTidyDownload = true }) {
                            Text(
                                if (tidyDownloadState is ModelDownloadState.Error) "重试下载整理模型"
                                else "下载整理模型（约397MB）"
                            )
                        }
                    }
                }
            }
            Row(
                Modifier.settingsSearchAnchor("撤回修改显示时长").fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .testTag("tidy-undo-seconds"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("撤回修改显示时长", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text("整理完「撤回修改」停多久，拖动调整",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("${tidyUndoSeconds.toInt()} 秒", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Slider(
                value = tidyUndoSeconds,
                onValueChange = {
                    tidyUndoSeconds = it
                    SettingsPreferences.setTidyUndoSeconds(context, it.toInt())
                },
                valueRange = 2f..10f, steps = 7,
                modifier = Modifier.padding(horizontal = 20.dp).testTag("tidy-undo-slider"),
            )
            SimpleDivider()
            SimpleToggleRow(
                "屏蔽外放音", subtitle = "说话时把音乐视频的声音压低或暂停，免得吵着识别",
                checked = otherAudio != VoiceOtherAudio.OFF, anchor = "屏蔽外放音",
            ) { checked ->
                // 开：恢复老选择（压低/暂停在高级设置里选，没选过默认压低）；关：不屏蔽。
                val next = if (!checked) VoiceOtherAudio.OFF
                    else SettingsPreferences.getSttOtherAudioBeforeOff(context)
                otherAudio = next
                SettingsPreferences.setSttOtherAudio(context, next)
            }
            SimpleDivider()
            SimpleToggleRow("蓝牙耳机麦克风", subtitle = "连着蓝牙耳机时，用耳机上的麦克风说话", checked = bluetoothMic, anchor = "蓝牙耳机麦克风") {
                bluetoothMic = it
                SettingsPreferences.setSttBluetoothMic(context, it)
            }
        }
    }

    if (confirmingDownload) AlertDialog(
        onDismissRequest = { confirmingDownload = false },
        title = { Text("高准确模式") },
        text = { Text("需下载约 136MB，建议 Wi-Fi。") },
        confirmButton = {
            TextButton(onClick = {
                confirmingDownload = false
                ModelManager.getModel(SpeechModelCatalog.XASR)?.let {
                    ModelManager.downloadModelInBackground(context, it)
                }
            }) { Text("下载") }
        },
        dismissButton = {
            TextButton(onClick = { confirmingDownload = false }) { Text("取消") }
        },
    )
    if (confirmingSpeakerDownload) AlertDialog(
        onDismissRequest = { confirmingSpeakerDownload = false },
        title = { Text("过滤旁人声音") },
        text = {
            Text(
                if (com.kingzcheung.xime.update.AppUpdater.isMeteredNetwork(context))
                    "需下载声纹模型约 27 MB。当前使用移动数据，下载会消耗约 27 MB 流量。下好自动打开；没下好前不生效，和现在一样。"
                else
                    "需下载声纹模型约 27 MB，建议 Wi-Fi。下好自动打开；没下好前不生效，和现在一样。"
            )
        },
        confirmButton = {
            TextButton(onClick = {
                confirmingSpeakerDownload = false
                speakerFilterPending = true
                ModelManager.getModel(BuiltinModelCatalog.SPEAKER_MODEL)?.let {
                    ModelManager.downloadModelInBackground(context, it)
                }
            }) { Text("下载") }
        },
        dismissButton = {
            TextButton(onClick = { confirmingSpeakerDownload = false }) { Text("取消") }
        },
    )
    if (confirmingTidyDownload) AlertDialog(
        onDismissRequest = { confirmingTidyDownload = false },
        title = { Text("整理语言模型") },
        text = {
            Text("需下载 Qwen3-0.6B 语言模型（约397MB），建议 Wi-Fi。下载后本地整理，不联网。")
        },
        confirmButton = {
            TextButton(onClick = {
                confirmingTidyDownload = false
                ModelManager.getModel(BuiltinModelCatalog.TIDY_MODEL)?.let {
                    ModelManager.downloadModelInBackground(context, it)
                }
            }) { Text("下载") }
        },
        dismissButton = {
            TextButton(onClick = { confirmingTidyDownload = false }) { Text("取消") }
        },
    )
    if (editingWords) ManualVoiceWordsDialog(onDismiss = { editingWords = false })
}

/** 常说的词：上方输入框加保存，下面已保存列表每行编辑/删除（boss 模板）。
 *  只收 2 到 6 个汉字；英文当场提示走语音纠错，不悄悄丢。老版本存的不支持词标出来让用户改或删。 */
@Composable
internal fun ManualVoiceWordsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var words by remember {
        mutableStateOf(SettingsPreferences.getSttManualWords(context)
            .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList())
    }
    var input by remember { mutableStateOf("") }
    var editingIndex by remember { mutableStateOf(-1) }
    var error by remember { mutableStateOf<String?>(null) }

    fun persist(next: List<String>) {
        words = next
        SettingsPreferences.setSttManualWords(context, next.joinToString("\n"))
        com.kingzcheung.xime.service.VoiceUserWords.refreshNow(context)
    }
    fun validate(word: String, excludeIndex: Int): String? = when {
        word.isEmpty() -> "先写一个词"
        word.any { it.code < 128 && it.isLetter() } ->
            "英文词请在识别出错时，点弹出的『记住』来纠正"
        !com.kingzcheung.xime.speech.VoiceWords.eligible(word) ->
            "只收 2 到 6 个汉字"
        words.withIndex().any { it.index != excludeIndex && it.value == word } -> "已存在"
        excludeIndex < 0 && words.count {
            com.kingzcheung.xime.speech.VoiceWords.eligible(it) } >=
            com.kingzcheung.xime.speech.VoiceWords.MAX_MANUAL -> "最多 200 个，先删几个"
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("常说的词") },
        text = {
            Column {
                Text("每行一个，只收 2 到 6 个汉字。保存后下一次说话生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it; error = null },
                        placeholder = { Text(if (editingIndex >= 0) "改这个词" else "写一个词") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("manual-voice-words"),
                    )
                    if (editingIndex >= 0) TextButton(onClick = {
                        editingIndex = -1; input = ""; error = null
                    }) { Text("取消编辑") }
                    TextButton(onClick = {
                        val word = input.trim()
                        val problem = validate(word, editingIndex)
                        if (problem != null) { error = problem; return@TextButton }
                        persist(if (editingIndex >= 0)
                            words.toMutableList().also { it[editingIndex] = word }
                        else words + word)
                        input = ""; editingIndex = -1; error = null
                    }) { Text("保存") }
                }
                if (error != null) Text(error!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                if (words.isEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("还没有保存的词", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        words.forEachIndexed { index, word ->
                            Row(verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text(word, style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface)
                                    if (!com.kingzcheung.xime.speech.VoiceWords.eligible(word))
                                        Text("不支持，请改或删",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error)
                                }
                                TextButton(onClick = {
                                    editingIndex = index; input = word; error = null
                                }) { Text("编辑") }
                                TextButton(onClick = {
                                    error = null
                                    persist(words.filterIndexed { i, _ -> i != index })
                                    // 删的是正在编辑那行就退出编辑；删它前面的行，编辑下标跟着前移一位，
                                    // 不然保存会写到下一行头上。
                                    when {
                                        editingIndex == index -> { editingIndex = -1; input = "" }
                                        editingIndex > index -> editingIndex -= 1
                                    }
                                }) { Text("删除") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}
