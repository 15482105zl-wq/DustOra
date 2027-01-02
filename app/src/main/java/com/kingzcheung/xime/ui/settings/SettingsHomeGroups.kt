package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.model.MissingModels
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SpellingPatches
import com.kingzcheung.xime.settings.TypoStrength
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.ui.keyboard.rememberKeyboardInputPreferences
import com.kingzcheung.xime.viewmodel.SmartPredictionSettingsViewModel

/** 首页分组标题。 */
@Composable
internal fun HomeGroupTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

/** 「语音模型」行状态：装好任一语音识别模型就是已装好；一个都没有明说还没下载。 */
internal fun voiceModelStatusText(installed: Boolean): String =
    if (installed) "已装好" else "还没下载"

internal fun voiceModelSubtitle(installed: Boolean): String =
    if (installed) "已装好，说话打字能用；管理在「扩展管理 › 模型」"
    else "还没下载，点这里去下载，下好就能说话打字"

/**
 * 设置首页六组（2.0.73）：语音输入、联想与整句、键盘打字、辅助工具、隐私与权限、更多。
 * 首页直接放的开关在这里拨、真生效；子页不再重复同一开关。没直接放的最多点两下能到。
 */
@Composable
internal fun SettingsHomeGroups(
    onNavigateToRoute: (String) -> Unit,
    onShowOurOpenSourceApps: () -> Unit,
) {
    val context = LocalContext.current
    val jump = LocalSettingsJump.current
    fun goJump(title: String, target: String, anchor: String = title) {
        val entry = SettingsSearchEntry(title, "设置", target, anchor = anchor)
        if (jump != null) jump(entry) else onNavigateToRoute(target)
    }

    // ---- 语音输入 ----
    HomeGroupTitle("语音输入")
    var sttEnabled by remember { mutableStateOf(SettingsPreferences.isSttEnabled(context)) }
    var continuous by remember { mutableStateOf(SettingsPreferences.isSttPillResume(context)) }
    var autoSend by remember { mutableStateOf(SettingsPreferences.isSttAutoSend(context)) }
    var editingWords by remember { mutableStateOf(false) }
    val installedRevision by ModelManager.installedRevision.collectAsState()
    val voiceInstalled = remember(installedRevision) {
        MissingModels.VOICE_MODEL_IDS.any { ModelManager.isModelDownloaded(context, it) }
    }
    SettingsGlassCard {
        SimpleRow(
            "语音模型", subtitle = voiceModelSubtitle(voiceInstalled),
            status = voiceModelStatusText(voiceInstalled), anchor = "语音模型",
        ) {
            if (voiceInstalled) onNavigateToRoute(SettingsRoutes.ModelLocal)
            else onNavigateToRoute(SettingsRoutes.modelMarketDetail(SpeechModelCatalog.XASR))
        }
        SimpleDivider()
        SimpleToggleRow(
            "语音转文本", subtitle = "说话变成字，关了下面几项不能用",
            checked = sttEnabled, anchor = "语音转文本",
        ) {
            sttEnabled = it
            SettingsPreferences.setSttEnabled(context, it)
        }
        if (sttEnabled) {
            SimpleDivider()
            SimpleToggleRow(
                "连续语音", subtitle = "发完消息后在同一个输入框里接着听",
                checked = continuous, anchor = "连续语音",
            ) {
                continuous = it
                SettingsPreferences.setSttPillResume(context, it)
            }
            SimpleDivider()
            SimpleToggleRow(
                "说完即发", subtitle = "说完倒数几秒自动发送，不用再点发送",
                checked = autoSend, anchor = "说完即发",
            ) {
                autoSend = it
                SettingsPreferences.setSttAutoSend(context, it)
            }
            SimpleDivider()
            VoiceOtherAudioItem()
            SimpleDivider()
            SimpleRow(
                "常说的词",
                subtitle = "人名、店名、英文名写进去，说的时候更容易认对",
                anchor = "常说的词",
            ) { editingWords = true }
        }
        SimpleDivider()
        SimpleRow(
            "更多语音设置",
            subtitle = "方言、口水词、数字、纠错、说完即发等待、转写都在里面",
            anchor = "更多语音设置",
        ) { onNavigateToRoute(SettingsRoutes.SimpleVoice) }
    }
    if (editingWords) ManualVoiceWordsDialog(onDismiss = { editingWords = false })

    // ---- 联想与整句 ----
    HomeGroupTitle("联想与整句")
    val predictionViewModel: SmartPredictionSettingsViewModel = viewModel()
    val predictionState by predictionViewModel.uiState.collectAsState()
    SettingsGlassCard {
        SimpleToggleRow(
            "智能联想", subtitle = "打完一个词，接着猜下一个词",
            checked = predictionState.isEnabled, anchor = "智能联想",
            enabled = !predictionState.isLoading,
        ) { predictionViewModel.setEnabled(it) }
        SimpleDivider()
        SentenceEngineHomeRows(onNavigateToRoute)
        SimpleDivider()
        SimpleRow(
            "联想与整句设置",
            subtitle = "智能联想细项和整句模型下载都从这里进",
            anchor = "联想与整句设置",
        ) { onNavigateToRoute(SettingsRoutes.SmartPrediction) }
    }

    // ---- 键盘打字 ----
    HomeGroupTitle("键盘打字")
    val inputPrefs = rememberKeyboardInputPreferences()
    var schema by remember { mutableStateOf(SettingsPreferences.getCurrentSchema(context)) }
    var keyboardOpen by remember { mutableStateOf(false) }
    val schemaName = remember(schema) {
        com.kingzcheung.xime.settings.SchemaManager.getSchemaDisplayName(context, schema)
    }
    val keyboardChoice = simpleKeyboardLabel(schema, schemaName)
    val fuzzyCount = remember(installedRevision) { SpellingPatches.fuzzy(context).size }
    SettingsGlassCard {
        SimpleRow(
            "九键 / 26 键 / 手写", subtitle = "现在用：$keyboardChoice；简繁也在这里选",
            status = keyboardChoice, anchor = "九键 / 26 键 / 手写",
        ) { keyboardOpen = true }
        SimpleDivider()
        SimpleRow(
            "语言与方案", subtitle = "中文、英文及其他语言的输入方案",
            anchor = "语言与方案",
        ) { onNavigateToRoute("languages") }
        SimpleDivider()
        SimpleRow(
            "模糊音", subtitle = "z/zh、n/l 等分不清时也能打出来",
            status = if (fuzzyCount == 0) "未开" else "已开 $fuzzyCount 项", anchor = "模糊音",
        ) { goJump("模糊音", SettingsRoutes.ChineseInput) }
        SimpleDivider()
        SimpleRow(
            "纠错强度", subtitle = "打错时纠正的词排多靠前",
            status = TypoStrength.lead(context).title, anchor = "纠错强度",
        ) { goJump("纠错强度", SettingsRoutes.ChineseInput, anchor = "拼音纠错") }
        SimpleDivider()
        SimpleRow(
            "按键声音与振动", subtitle = "按键音、振动、光效",
            anchor = "按键声音与振动",
        ) { onNavigateToRoute(SettingsRoutes.KeyEffect) }
        SimpleDivider()
        SimpleRow(
            "皮肤与字号", subtitle = "主题颜色、深浅、玻璃、按键字号",
            anchor = "皮肤与字号",
        ) { onNavigateToRoute(SettingsRoutes.Theme) }
        SimpleDivider()
        SimpleRow(
            "布局尺寸", subtitle = "键盘高度、宽度和位置",
            anchor = "布局尺寸",
        ) { onNavigateToRoute(SettingsRoutes.KeyboardResize) }
        SimpleDivider()
        SimpleRow(
            "工具栏", subtitle = "键盘上方工具栏放什么、怎么排",
            anchor = "工具栏",
        ) { onNavigateToRoute(SettingsRoutes.ToolbarArrange) }
        SimpleDivider()
        SimpleRow(
            "更多键盘设置",
            subtitle = "键盘布局、按键与手势、候选词、手写设置",
            anchor = "更多键盘设置",
        ) { onNavigateToRoute(SettingsRoutes.MoreKeyboard) }
    }
    if (keyboardOpen) {
        AlertDialog(
            onDismissRequest = { keyboardOpen = false },
            title = { Text("九键 / 26 键 / 手写") },
            text = {
                Column {
                    simpleKeyboardOptions(schema, schemaName).forEach { (id, label) ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = schema == id,
                                onClick = {
                                    simpleKeyboardPick(schema, id)?.let { target ->
                                        schema = target
                                        SettingsPreferences.setCurrentSchema(context, target)
                                    }
                                },
                            )
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("简繁", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (inputPrefs.traditionalOutput) "现在输出繁体" else "现在输出简体",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = inputPrefs.traditionalOutput,
                            onCheckedChange = {
                                inputPrefs.copy(traditionalOutput = it).save(context)
                            },
                            colors = settingsSwitchColors(),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { keyboardOpen = false }) { Text("完成") }
            },
        )
    }

    // ---- 辅助工具 ----
    HomeGroupTitle("辅助工具")
    SettingsGlassCard {
        SimpleRow(
            "剪贴板", subtitle = "复制记录、面板、分组、验证码、同步",
            anchor = "剪贴板",
        ) { onNavigateToRoute(SettingsRoutes.SimpleClipboard) }
        SimpleDivider()
        SimpleRow(
            "词库管理", subtitle = "用户词库、错词反馈、导入导出",
            anchor = "词库管理",
        ) { onNavigateToRoute(SettingsRoutes.Dictionary) }
        SimpleDivider()
        SimpleRow(
            "备份与同步", subtitle = "备份与恢复、网盘同步",
            anchor = "备份与同步",
        ) { onNavigateToRoute(SettingsRoutes.BackupSync) }
        SimpleDivider()
        SimpleRow(
            "扩展管理", subtitle = "扩展、模型、全部插件和已装插件的设置",
            anchor = "扩展管理",
        ) { onNavigateToRoute(SettingsRoutes.Extensions) }
    }

    // ---- 隐私与权限 ----
    HomeGroupTitle("隐私与权限")
    SettingsGlassCard {
        SimpleRow(
            "输入模式", subtitle = "普通、隐私、无痕等输入方式",
            anchor = "输入模式",
        ) { onNavigateToRoute(SettingsRoutes.InputMode) }
        SimpleDivider()
        SimpleRow(
            "权限状态", subtitle = "麦克风、短信等权限给没给",
            anchor = "权限状态",
        ) { onNavigateToRoute(SettingsRoutes.Permissions) }
        SimpleDivider()
        SimpleRow(
            "隐私说明", subtitle = "数据存在哪里、什么会联网",
            anchor = "隐私说明",
        ) { onNavigateToRoute(SettingsRoutes.Privacy) }
    }

    // ---- 更多 ----
    HomeGroupTitle("更多")
    SettingsGlassCard {
        SimpleRow(
            "快速设置", subtitle = "一键推荐，改动前先确认",
            anchor = "快速设置",
        ) { onNavigateToRoute(SettingsRoutes.SetupGuide) }
        SimpleDivider()
        SimpleRow(
            "版本更新", subtitle = "看当前版本，有新版在这里更新",
            status = BuildConfig.VERSION_NAME, anchor = "版本更新",
        ) { onNavigateToRoute(SettingsRoutes.VersionUpdate) }
        SimpleDivider()
        SimpleRow(
            "性能与省电", subtitle = "卡不卡、耗不耗电，在这里调",
            anchor = "性能与省电",
        ) { onNavigateToRoute(SettingsRoutes.Performance) }
        SimpleDivider()
        SimpleRow(
            "打字统计", subtitle = "今天打了多少字，开关也在里面",
            anchor = "打字统计",
        ) { onNavigateToRoute(SettingsRoutes.TypingStats) }
        SimpleDivider()
        SimpleRow(
            "我们的开源应用", subtitle = "DustSkip、DustGo 与 DustSpeak",
            anchor = "我们的开源应用",
        ) { onShowOurOpenSourceApps() }
        SimpleDivider()
        SimpleRow(
            "官方网站", subtitle = "打开 Dustan 数字站",
            anchor = "官方网站",
        ) {
            context.startActivity(
                android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(OFFICIAL_SITE_URL),
                )
            )
        }
        SimpleDivider()
        SimpleRow(
            "关于", subtitle = "版本、开源仓库、日志和存储",
            anchor = "关于",
        ) { onNavigateToRoute(SettingsRoutes.About) }
    }
}
