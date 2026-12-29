package com.kingzcheung.xime.ui.settings

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import java.io.File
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
import androidx.compose.ui.draw.alpha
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
import com.kingzcheung.xime.settings.SchemaManager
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
 * 设置最简版：语音/键盘/皮肤/剪贴板四页常用项在上，
 * 对应组并入各页最下面「更多设置」（语音页叫「更多语音设置」），一个主题一个页面；
 * 高级设置层已删，词库、智能联想在键盘页「更多设置」。首页和所有子页同一套液态玻璃卡片（[settingsLiquidGlass]）加柔和渐变底；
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
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier.settingsSearchAnchor(anchor).fillMaxWidth().alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, onClick = onClick)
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
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.settingsSearchAnchor(anchor).fillMaxWidth().alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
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
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled, colors = settingsSwitchColors())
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

/** 页面最下面的「更多设置」：组标题加一张玻璃卡，里面是原高级设置对应组的行（文案、路由不变）。 */
@Composable
internal fun MoreSettingsCard(title: String = "更多设置", content: @Composable () -> Unit) {
    Column {
        SettingsGroupTitle(title)
        SettingsGlassCard { content() }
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

/** 简版键盘的三个选项：九键、全键（中文26键）、手写。双拼、五笔、注音等其他方案不在里面。 */
internal val SIMPLE_KEYBOARD_OPTIONS = listOf("t9_pinyin" to "九键", "rime_ice" to "全键", "handwriting" to "手写")

/**
 * 简版键盘行右边显示什么：只有真在用九键/全键/手写才显示这三个名字；
 * 用的是双拼、五笔、注音等其他方案时显示那个方案自己的名字（[schemaName]，读不到用 id），
 * 不许冒充「全键」。
 */
internal fun simpleKeyboardLabel(schema: String, schemaName: String?): String =
    SIMPLE_KEYBOARD_OPTIONS.firstOrNull { it.first == schema }?.second
        ?: schemaName?.takeIf { it.isNotBlank() } ?: schema

/**
 * 简版键盘弹框的选项：当前方案不在三个选项里时，把它自己加成选中项排在最前，
 * 这样点当前项就是点它自己、不会被换成 rime_ice；点九键/全键/手写才是真的换。
 */
internal fun simpleKeyboardOptions(schema: String, schemaName: String?): List<Pair<String, String>> =
    if (SIMPLE_KEYBOARD_OPTIONS.any { it.first == schema }) SIMPLE_KEYBOARD_OPTIONS
    else listOf(schema to simpleKeyboardLabel(schema, schemaName)) + SIMPLE_KEYBOARD_OPTIONS

/** 点了某个选项要不要真的换方案：点当前项不换（返回 null），点别的才换到那个。 */
internal fun simpleKeyboardPick(schema: String, picked: String): String? =
    picked.takeIf { it != schema }

/** 键盘页：九键/全键/手写一个选项，加简繁、模糊音。 */
@Composable
fun SimpleKeyboardContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit) {
    val context = LocalContext.current
    val jump = LocalSettingsJump.current
    val input = rememberKeyboardInputPreferences()
    var schema by remember { mutableStateOf(SettingsPreferences.getCurrentSchema(context)) }
    var pickingLayout by remember { mutableStateOf(false) }
    var pickingScript by remember { mutableStateOf(false) }
    // 双拼、五笔、注音等方案显示自己的名字，不冒充全键。
    val schemaName = remember(schema) { SchemaManager.getSchemaDisplayName(context, schema) }
    val layoutLabel = simpleKeyboardLabel(schema, schemaName)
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
        MoreSettingsCard {
            SimpleRow("语言与方案", subtitle = "拼音、双拼、五笔等输入方案，启用和排序", anchor = "语言与方案") { onNavigateToRoute("languages") }
            SimpleDivider()
            SimpleRow("输入模式", subtitle = "本地还是智能、要不要联网", anchor = "输入模式") { onNavigateToRoute(SettingsRoutes.InputMode) }
            SimpleDivider()
            SimpleRow("中文输入", subtitle = "简繁、模糊音、纠错、候选", anchor = "中文输入") { onNavigateToRoute(SettingsRoutes.ChineseInput) }
            SimpleDivider()
            SimpleRow("英文输入", subtitle = "自动空格、拼写纠正、邮箱后缀", anchor = "英文输入") { onNavigateToRoute(SettingsRoutes.EnglishInput) }
            SimpleDivider()
            SimpleRow("按键声音、振动和光效", subtitle = "按键音、振动强度、按下亮起", anchor = "按键反馈") { onNavigateToRoute(SettingsRoutes.KeyEffect) }
            SimpleDivider()
            SimpleRow("键盘尺寸与位置", subtitle = "键盘高低宽窄、单手靠边", anchor = "键盘大小") { onNavigateToRoute(SettingsRoutes.KeyboardResize) }
            SimpleDivider()
            SimpleRow("工具栏与菜单排列", subtitle = "键盘上方那排按钮和菜单放什么、怎么排", anchor = "工具栏") { onNavigateToRoute(SettingsRoutes.ToolbarArrange) }
            SimpleDivider()
            SimpleRow("手写", subtitle = "手写认字、笔画和速度", anchor = "手写") { onNavigateToRoute(SettingsRoutes.Handwriting) }
            SimpleDivider()
            SimpleRow("词库", subtitle = "自己加的词、删掉的词都在里面管", anchor = "词库") { onNavigateToRoute(SettingsRoutes.Dictionary) }
            SimpleDivider()
            SimpleRow("智能联想", subtitle = "打完一个词，候选栏猜下一个词", anchor = "联想推荐") {
                onNavigateToRoute(SettingsRoutes.SmartPrediction)
            }
        }
    }
    if (pickingLayout) SimpleChoiceDialog(
        title = "键盘",
        options = simpleKeyboardOptions(schema, schemaName),
        current = schema,
        onPick = { picked ->
            pickingLayout = false
            // 点当前项不换：双拼/五笔/注音时点它自己不会变成 rime_ice。
            simpleKeyboardPick(schema, picked)?.let { target ->
                schema = target
                SettingsPreferences.setCurrentSchema(context, target)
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
        // 原高级设置「皮肤」组的「主题颜色、深浅色和玻璃」和上面第一行是同一页，不再重复放一行。
        MoreSettingsCard {
            SimpleRow("键盘布局", subtitle = "各布局、按键与手势、候选词、分体与键宽、底部留白都在里面", anchor = "布局与显示") {
                onNavigateToRoute(SettingsRoutes.LayoutDisplay)
            }
        }
    }
}

/**
 * 「记录剪贴板」说明（2.0.55 第 9 项）：关掉只是本机不留历史。同步读的是系统剪贴板本身
 * （ClipboardSyncBridge.port / DeviceHost.readSystemClip 都不看这个开关），所以开着同步时
 * 新复制的内容照样发到电脑。功能不改，话说清，免得用户关了记录以为就不发了。
 */
internal const val CLIPBOARD_RECORD_SUBTITLE =
    "复制过的内容留着，之后能翻出来再粘贴。关掉只是不留历史；开着剪贴板同步时，新复制的内容仍会发到电脑"

/**
 * 「清空记录」说明（2.0.55 第 7 项）：文字和没固定的图片一起清，固定和分组的保留。
 * 图片走 ClipboardImages.clearUnkept()，和存储空间页「清空剪贴板历史」同一套（StorageStats）。
 */
internal const val CLIPBOARD_CLEAR_SUBTITLE = "没固定的文字和图片一起清掉；固定和分组里的保留"
internal const val CLIPBOARD_CLEAR_CONFIRM =
    "没固定的文字记录和图片都会清掉，清空后不能恢复。固定和分组里的保留。"

internal const val WINDOWS_CLIPBOARD_PLUGIN_ID = "com.cyime.plugin.windows_clipboard"

internal data class WindowsClipboardSyncRow(val subtitle: String, val status: String, val openSyncPage: Boolean)

/**
 * 「Windows 剪贴板同步插件」一行（60、98）：和内置扫码连接分开写；装了按启用、选用和同步开关写状态，
 * 点击进同步页；没装才去市场。
 */
internal fun windowsClipboardSyncRow(installed: Boolean, pluginEnabled: Boolean, selected: Boolean,
    syncEnabled: Boolean): WindowsClipboardSyncRow = when {
    !installed -> WindowsClipboardSyncRow(
        "这是可选插件，要填电脑地址和配对码。内置的扫码连接在上面的「剪贴板同步」里，不装插件也能连电脑；点击去市场安装",
        "去安装", openSyncPage = false)
    !pluginEnabled -> WindowsClipboardSyncRow(
        "插件已安装但没启用，还没在同步。点进去在同步页启用和配对；内置扫码连接也在那一页",
        "未启用", openSyncPage = true)
    !selected -> WindowsClipboardSyncRow(
        "插件已安装、已启用，但当前同步用的不是它。点进去在同步页选用它并配对",
        "未选用", openSyncPage = true)
    !syncEnabled -> WindowsClipboardSyncRow(
        "插件已安装、已选用，但剪贴板同步关着，现在没在同步。点进去打开同步并看配对状态",
        "同步关着", openSyncPage = true)
    else -> WindowsClipboardSyncRow(
        "插件已安装、已选用，剪贴板同步开着。点进去看配对和连接状态",
        "同步中", openSyncPage = true)
}

/** 剪贴板页：记录开关、验证码自动复制、清空记录。 */
@Composable
fun SimpleClipboardContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit = {}) {
    val context = LocalContext.current
    var record by remember { mutableStateOf(SettingsPreferences.isClipboardRecordEnabled(context)) }
    var confirmingClear by remember { mutableStateOf(false) }
    SimpleSettingsScaffold("剪贴板", onBack) {
        SettingsGlassCard {
            SimpleToggleRow("记录剪贴板", subtitle = CLIPBOARD_RECORD_SUBTITLE, checked = record, anchor = "记录剪贴板") {
                record = it
                SettingsPreferences.setClipboardRecordEnabled(context, it)
            }
            SimpleDivider()
            VerificationCodeSimpleRow()
            SimpleDivider()
            SimpleRow("清空记录", subtitle = CLIPBOARD_CLEAR_SUBTITLE, anchor = "清空记录") {
                confirmingClear = true
            }
        }
        MoreSettingsCard {
            SimpleRow("剪贴板面板", subtitle = "剪贴板打开时长什么样、怎么排", anchor = "剪贴板面板") {
                onNavigateToRoute(SettingsRoutes.ClipboardPanel)
            }
            SimpleDivider()
            SimpleRow("剪贴板分组", subtitle = "复制记录按类分开，找起来快", anchor = "剪贴板分组") {
                onNavigateToRoute(SettingsRoutes.ClipboardGroups)
            }
            SimpleDivider()
            SimpleRow("剪贴板同步", subtitle = "只同步当前一条文字，不同步全部历史；图片、敏感内容、无痕内容和通讯录联系人文本不发，验证码只在单独开关开着时发给已配对设备；单条超过 64 KB 不发", anchor = "剪贴板同步") {
                onNavigateToRoute(SettingsRoutes.ClipboardSync)
            }
            SimpleDivider()
            val windowsSync = remember {
                val installed = runCatching {
                    com.kingzcheung.xime.plugin.ExtensionManager.getAllInstalledPlugins()
                        .any { it.id == WINDOWS_CLIPBOARD_PLUGIN_ID }
                }.getOrDefault(false)
                windowsClipboardSyncRow(
                    installed = installed,
                    pluginEnabled = installed && SettingsPreferences.isPluginEnabled(context, WINDOWS_CLIPBOARD_PLUGIN_ID),
                    selected = SettingsPreferences.getClipboardSyncPluginId(context) == WINDOWS_CLIPBOARD_PLUGIN_ID,
                    syncEnabled = SettingsPreferences.isClipboardSyncEnabled(context),
                )
            }
            SimpleRow(
                "Windows 剪贴板同步插件",
                subtitle = windowsSync.subtitle,
                status = windowsSync.status,
                anchor = "Windows 剪贴板同步",
            ) {
                // 装了就进剪贴板同步页看启用、配对和连接状态；没装才去市场。内置扫码连接也在同步页里，不用这个插件。
                onNavigateToRoute(if (windowsSync.openSyncPage) SettingsRoutes.ClipboardSync else SettingsRoutes.MarketPlugins)
            }
        }
    }
    if (confirmingClear) AlertDialog(
        onDismissRequest = { confirmingClear = false },
        title = { Text("清空记录") },
        text = { Text(CLIPBOARD_CLEAR_CONFIRM) },
        confirmButton = {
            TextButton(onClick = {
                confirmingClear = false
                com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context).clearAll()
                // 没固定、没分组的图片一起清（第 7 项）；clearUnkept 自己留固定和分组的图片。
                com.kingzcheung.xime.clipboard.ClipboardImages.getInstance(context).clearUnkept()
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
            "验证码自动复制", subtitle = "只认带「验证码」等关键词附近的 4–8 位纯数字，自动复制后粘贴时直接用，10 分钟后删除，关开关马上清掉。需要短信权限", checked = enabled, anchor = "验证码自动复制",
        ) { checked ->
            denied = false
            if (checked && !hasPermission()) launcher.launch(Manifest.permission.RECEIVE_SMS)
            else {
                enabled = checked
                SettingsPreferences.setSmsCodeEnabled(context, checked)
                if (!checked) com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context)
                    .clearVerificationCode()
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

/** 过滤旁人声音：点了开、模型还没下好时记下的待打开标记（持久化，离开语音页/杀进程不丢）。 */
internal const val SPEAKER_FILTER_PENDING_KEY = "speaker_filter_pending_enable"
/** 待打开标记的写入时刻（毫秒）：超过 7 天没下好就清掉，用户可能已经改主意，不许以后下载好突然自动打开。 */
internal const val SPEAKER_FILTER_PENDING_AT_KEY = "speaker_filter_pending_enable_at"
internal const val SPEAKER_FILTER_PENDING_TTL_MS = 7L * 24 * 60 * 60 * 1000

/** 待打开标记还有效吗：没记时刻（老版本留下的）或超过 7 天都算过期。 */
internal fun speakerFilterPendingValid(pending: Boolean, pendingAtMs: Long, nowMs: Long): Boolean =
    pending && pendingAtMs > 0L && nowMs - pendingAtMs in 0..SPEAKER_FILTER_PENDING_TTL_MS
/** 过滤旁人声音上次没生效的标记（只读；写入方不在设置页，默认 false）。 */
internal const val SPEAKER_FILTER_LAST_FAILED_KEY = "speaker_filter_last_failed"

/**
 * 读上次没生效标记：现行标记是 filesDir 下同名文件（:asr 进程写，见 AsrInferenceService）。
 * 旧版写的是偏好键 [SPEAKER_FILTER_LAST_FAILED_KEY]，改写文件后旧键 true 没人清、
 * 会让「上次没生效」永留。读时旧键为 true 直接删掉、不转成文件（那是旧账，
 * 不代表上次真没生效）；提示只认标记文件在不在。
 */
internal fun readSpeakerFilterLastFailed(filesDir: File, prefs: SharedPreferences): Boolean {
    if (prefs.getBoolean(SPEAKER_FILTER_LAST_FAILED_KEY, false)) {
        prefs.edit().remove(SPEAKER_FILTER_LAST_FAILED_KEY).apply()
    }
    return File(filesDir, SPEAKER_FILTER_LAST_FAILED_KEY).exists()
}

/** 过滤旁人声音开关下的状态行：下载中 / 未下载 / 已就绪（上次没生效时写明）。 */
internal fun speakerFilterStatusText(modelReady: Boolean?, downloadingPercent: Int?, lastFailed: Boolean): String = when {
    downloadingPercent != null -> "声纹模型下载中 $downloadingPercent%，下好自动打开"
    modelReady == false -> "声纹模型未下载（约 27 MB），点开开关直达下载，下好自动打开"
    lastFailed -> "模型已就绪 · 上次没生效"
    else -> "模型已就绪"
}

/**
 * 语音页（一个主题一个页面）：常用在上——语音怎么出字、常说的词、标点、说完即发、智能整理、
 * 屏蔽外放音、蓝牙耳机麦克风；最下面「更多语音设置」——语音转文本（纠错/口水词/数字/方言都在里面）、
 * 屏蔽外放音方式、过滤旁人声音（实验）、本地模型。
 * 缺模型点哪项直达该模型详情页下载，不跳模型管理列表。
 * 过滤旁人声音默认关；没下载声纹模型时点开记下持久化 pending 并直达声纹模型详情，
 * 下载完成后回本页/重进本页自动打开；模型没下好不生效。
 * 「推荐 / 边说边出字 / 说完再出字」三项单选是唯一入口，中文、英文一起落；
 * 高级里把两种语言选得不一样时三项都不选并明说，点任意一项重新统一。
 * 整理默认关；Qwen3-0.6B 智能整理语言模型（约397MB）下载后本地整理，超时回退规则版。
 * 屏蔽外放音这里只开关，压低还是暂停在下面「更多语音设置」里选，老选择保持。
 */
@Composable
fun SimpleVoiceContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit = {}) {
    val context = LocalContext.current
    val manager = remember { AsrModelManager(context) }
    val downloads by ModelManager.downloadStates.collectAsState()
    var speakerFilter by remember { mutableStateOf(SettingsPreferences.isSttSpeakerFilter(context)) }
    var speakerModelReady by remember { mutableStateOf<Boolean?>(null) }
    // 点开开关、模型还没下好：pending 记进 SharedPreferences（离开页面/杀进程不丢），
    // 直达声纹模型详情下载，下好后回本页/重进本页自动打开，不用再点一次开关。
    val speakerPrefs = remember { context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE) }
    var speakerFilterPending by remember {
        mutableStateOf(speakerPrefs.getBoolean(SPEAKER_FILTER_PENDING_KEY, false))
    }
    fun setSpeakerFilterPending(pending: Boolean) {
        speakerFilterPending = pending
        speakerPrefs.edit().putBoolean(SPEAKER_FILTER_PENDING_KEY, pending)
            .apply {
                if (pending) putLong(SPEAKER_FILTER_PENDING_AT_KEY, System.currentTimeMillis())
                else remove(SPEAKER_FILTER_PENDING_AT_KEY)
            }.apply()
    }
    var speakerVoiceCommExperiment by remember {
        mutableStateOf(speakerPrefs.getBoolean("stt_speaker_filter_voice_comm_experiment", false))
    }
    val speakerFilterLastFailed = remember {
        // :asr writes a marker file, not prefs (its cached prefs would overwrite settings);
        // a legacy true in prefs is dropped on read, never migrated to the file.
        readSpeakerFilterLastFailed(context.filesDir, speakerPrefs)
    }
    var editingWords by remember { mutableStateOf(false) }
    // 过滤旁人声音「测一测（实验）」面板与没开过滤/没下模型时的提示。
    var speakerProbeOpen by remember { mutableStateOf(false) }
    var speakerProbeHint by remember { mutableStateOf(false) }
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
    var otherAudio by remember { mutableStateOf(SettingsPreferences.getSttOtherAudio(context)) }
    // 新用户傻瓜选项：推荐/边说边出字/说完再出字，选中态按现在的手动组合算。
    var simpleManual by remember {
        mutableStateOf(manager.manualDictation(com.kingzcheung.xime.settings.InputLanguage.CHINESE))
    }
    var simpleManualEn by remember {
        mutableStateOf(manager.manualDictation(com.kingzcheung.xime.settings.InputLanguage.ENGLISH))
    }
    var voiceReadyModels by remember { mutableStateOf(emptySet<String>()) }
    // 日语口径与引导页一致（SetupGuide）：启用了日语方案或系统语言日语。
    val voiceJapanese = com.kingzcheung.xime.settings.InputLanguage.JAPANESE in
        com.kingzcheung.xime.settings.LanguagePreferences.enabled(context) ||
        java.util.Locale.getDefault().language == "ja"
    var actualPlan by remember { mutableStateOf<com.kingzcheung.xime.speech.ActualVoicePlan?>(null) }
    var actualPlanEn by remember { mutableStateOf<com.kingzcheung.xime.speech.ActualVoicePlan?>(null) }
    LaunchedEffect(downloads) {
        voiceReadyModels = withContext(Dispatchers.IO) {
            listOf(SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.XASR)
                .filter { id ->
                    if (id == SpeechModelCatalog.XASR) runCatching { manager.isXasrReady() }.getOrDefault(false)
                    else runCatching { manager.selection(id).ready }.getOrDefault(false)
                }.toSet()
        }
        simpleManual = manager.manualDictation(com.kingzcheung.xime.settings.InputLanguage.CHINESE)
        simpleManualEn = manager.manualDictation(com.kingzcheung.xime.settings.InputLanguage.ENGLISH)
        // 状态卡读实际在用的计划；与 VoicePlan 推算不一致时以实际为准，日志记一行。
        actualPlan = withContext(Dispatchers.IO) { runCatching { manager.actualVoicePlan() }.getOrNull() }
        actualPlanEn = withContext(Dispatchers.IO) { runCatching {
            manager.actualVoicePlan(com.kingzcheung.xime.settings.InputLanguage.ENGLISH) }.getOrNull() }
        val expected = com.kingzcheung.xime.speech.VoicePlan.plan(
            voiceSimpleOf(simpleManual) ?: VoiceSimpleChoice.RECOMMENDED, voiceReadyModels,
            SettingsPreferences.getVoiceDialect(context), voiceJapanese)
        actualPlan?.let { actual ->
            if (actual.wayText != expected.wayText) runCatching {
                com.kingzcheung.xime.util.FileLogger.i("VoiceStatus",
                    "actual mode=${actual.mode} finalizer=${actual.finalizer} way=${actual.wayText} expected=${expected.wayText}")
            }
        }
    }
    var bluetoothMic by remember { mutableStateOf(SettingsPreferences.isSttBluetoothMic(context)) }
    var sttEnabled by remember { mutableStateOf(SettingsPreferences.isSttEnabled(context)) }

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
        // 待打开标记过期（7 天没下好）就清掉：以后无论怎么下载好都不自动打开。
        val pendingAt = speakerPrefs.getLong(SPEAKER_FILTER_PENDING_AT_KEY, 0L)
        if (!speakerFilterPendingValid(
                speakerPrefs.getBoolean(SPEAKER_FILTER_PENDING_KEY, false), pendingAt, System.currentTimeMillis())
            && speakerPrefs.getBoolean(SPEAKER_FILTER_PENDING_KEY, false)) {
            setSpeakerFilterPending(false)
        }
        // 每次进页/下载状态变化都读持久化 pending：下载时离开了页面，回来也自动打开。
        if (ready && speakerFilterPendingValid(
                speakerPrefs.getBoolean(SPEAKER_FILTER_PENDING_KEY, false),
                speakerPrefs.getLong(SPEAKER_FILTER_PENDING_AT_KEY, 0L), System.currentTimeMillis())) {
            setSpeakerFilterPending(false)
            speakerFilter = true
            SettingsPreferences.setSttSpeakerFilter(context, true)
        }
    }
    val speakerDownloadState = downloads[BuiltinModelCatalog.SPEAKER_MODEL]
    val speakerDownloading = speakerDownloadState is ModelDownloadState.Downloading
    val speakerFilterSubtitle =
        "按住说话时，只输入离手机最近的那个人的声音，旁边别人说话、电影声不输入。" +
            "前 0.75 秒会放行，多人同时说话不保证只留本人"
    val speakerFilterStatus = speakerFilterStatusText(
        modelReady = speakerModelReady,
        downloadingPercent = if (speakerDownloading)
            ((speakerDownloadState as ModelDownloadState.Downloading).progress * 100).toInt() else null,
        lastFailed = speakerFilterLastFailed,
    )
    val tidyDownloadState = downloads[BuiltinModelCatalog.TIDY_MODEL]

    SimpleSettingsScaffold("语音", onBack) {
        SettingsGlassCard {
            SimpleToggleRow(
                "语音输入", subtitle = "语音输入总开关，关了下面选项不能用",
                checked = sttEnabled, anchor = "语音输入",
            ) {
                sttEnabled = it
                SettingsPreferences.setSttEnabled(context, it)
            }
        }
        // 状态卡：读实际在用的计划（actualVoicePlan），不推算；缺模型标题明说、直达详情下载。
        run {
            val dialect = SettingsPreferences.getVoiceDialect(context)
            val choice = voiceSimpleOf(simpleManual) ?: VoiceSimpleChoice.RECOMMENDED
            val plan = com.kingzcheung.xime.speech.VoicePlan.plan(choice, voiceReadyModels, dialect, voiceJapanese)
            val actual = actualPlan
            val missing = actual?.missing?.takeIf { it.isNotEmpty() } ?: plan.missing
            val usable = actual?.usable == true
            val modelNames = (actual?.models?.takeIf { it.isNotEmpty() } ?: plan.needed).joinToString("、") {
                com.kingzcheung.xime.speech.SpeechModelSelection.displayName(it) ?: it }
            SettingsGlassCard {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
                    .testTag("voice-status-card")) {
                    // 状态卡读的是中文的实际计划（actualVoicePlan 只查中文），标明中文，
                    // 英文、日语自动选，不拿这张卡冒充它们的。
                    Text(if (usable) "中文现在：" + actual!!.wayText else "中文还没有可用的语音模型",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                    if (usable) Text("中文用的模型：" + modelNames + "（已齐）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    actualPlanEn?.let { en ->
                        Text(if (en.usable) "英文现在：" + en.wayText + "（" +
                            en.models.joinToString("、") {
                                com.kingzcheung.xime.speech.SpeechModelSelection.displayName(it) ?: it } + "）"
                            else "英文还没有可用的语音模型",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // 声纹模型状态还没查完先不显示这一行，免得短暂闪一下「关着」。
                    if (speakerModelReady != null) Text(
                        "过滤旁人声音：" + if (speakerFilter && speakerModelReady == true) "开着" else "关着",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!usable) missing.firstOrNull()?.let { miss ->
                        Text("中文缺 " + (com.kingzcheung.xime.speech.SpeechModelSelection.displayName(miss) ?: miss) +
                            "，点这里下载",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable(enabled = sttEnabled) {
                                onNavigateToRoute(SettingsRoutes.modelMarketDetail(miss))
                            }.padding(vertical = 6.dp).testTag("voice-status-download"))
                    }
                }
            }
        }
        SettingsGlassCard {
            Text(
                "语音怎么出字（中文、英文一起，日语自动选）", style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.settingsSearchAnchor("语音怎么出字").padding(horizontal = 20.dp, vertical = 12.dp),
            )
            if (com.kingzcheung.xime.speech.VoicePlan.simpleChoiceOf(simpleManual, simpleManualEn) == null &&
                simpleManual != simpleManualEn)
                Text("中文、英文现在选得不一样（在高级里分别选的）。点下面任意一项，两种语言重新统一。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            VoiceSimpleChoice.entries.forEach { choice ->
                val missing = voiceSimpleMissing(choice, voiceReadyModels, SettingsPreferences.getVoiceDialect(context), voiceJapanese)
                Row(
                    Modifier.fillMaxWidth().alpha(if (sttEnabled) 1f else 0.45f).clickable(enabled = sttEnabled) {
                        if (missing.isNotEmpty()) {
                            // 缺模型提示下载：直达该模型详情页，下完回来再点这一项。
                            onNavigateToRoute(SettingsRoutes.modelMarketDetail(missing.first()))
                        } else if (choice == VoiceSimpleChoice.STREAMING &&
                            SpeechModelCatalog.XASR !in voiceReadyModels &&
                            SpeechModelCatalog.SENSEVOICE !in voiceReadyModels &&
                            com.kingzcheung.xime.speech.VoicePlan.simpleChoiceOf(simpleManual, simpleManualEn) == VoiceSimpleChoice.STREAMING) {
                            onNavigateToRoute(SettingsRoutes.modelMarketDetail(SpeechModelCatalog.XASR))
                        } else {
                            val manual = voiceSimpleManual(choice, voiceReadyModels,
                                SettingsPreferences.getVoiceDialect(context), voiceJapanese)
                            // 中文、英文一起落，免得英文还留旧的实时组合。
                            manager.setManualDictation(
                                com.kingzcheung.xime.settings.InputLanguage.CHINESE, manual)
                            manager.setManualDictation(
                                com.kingzcheung.xime.settings.InputLanguage.ENGLISH, manual)
                            simpleManual = manual; simpleManualEn = manual
                            // 边说边出字有纠错模型（X-ASR/SenseVoice）时也开整句定稿，和说完再出字一致，
                            // 停顿后纠错带标点才生效；没纠错模型只边说边出字，不开。
                            if (choice != VoiceSimpleChoice.STREAMING ||
                                SpeechModelCatalog.XASR in voiceReadyModels ||
                                SpeechModelCatalog.SENSEVOICE in voiceReadyModels)
                                SettingsPreferences.setSttWholeSentence(context, true)
                        }
                    }.heightIn(min = 58.dp).padding(horizontal = 20.dp, vertical = 8.dp)
                        .testTag("voice-simple:${choice.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = com.kingzcheung.xime.speech.VoicePlan.simpleChoiceOf(simpleManual, simpleManualEn) == choice, onClick = null)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(choice.title, style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            (if (choice == VoiceSimpleChoice.RECOMMENDED)
                                com.kingzcheung.xime.speech.VoicePlan.recommendedSubtitle(
                                    voiceReadyModels, SettingsPreferences.getVoiceDialect(context), voiceJapanese)
                             else choice.subtitle) + when {
                                choice == VoiceSimpleChoice.RECOMMENDED -> ""
                                missing.isNotEmpty() -> "。还没下载，点这里去下载"
                                choice == VoiceSimpleChoice.STREAMING &&
                                    SpeechModelCatalog.XASR !in voiceReadyModels &&
                                    SpeechModelCatalog.SENSEVOICE !in voiceReadyModels ->
                                    "。没有纠错和标点，下载 X-ASR 可补上，点这里去下载"
                                choice == VoiceSimpleChoice.WHOLE &&
                                    SettingsPreferences.getVoiceDialect(context) == "yue" ->
                                    "。粤语用 SenseVoice"
                                else -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        SettingsGlassCard {
            SimpleRow("常说的词", subtitle = "人名、店名、英文名写进去，说的时候更容易认对。汉字 2 到 6 个，英文 2 到 24 个（英文只在 X-ASR 生效）。带数字的词暂时不能提高识别。需要 X-ASR 或 SenseVoice 才生效" +
                if (SpeechModelCatalog.XASR !in voiceReadyModels && SpeechModelCatalog.SENSEVOICE !in voiceReadyModels)
                    "。需先下载 X-ASR 或 SenseVoice" else "",
                anchor = "常说的词", enabled = sttEnabled) { editingWords = true }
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
            SimpleToggleRow("说完即发", subtitle = "说完倒数几秒自动发送，不用再点发送", checked = autoSend, anchor = "说完即发", enabled = sttEnabled) {
                autoSend = it
                SettingsPreferences.setSttAutoSend(context, it)
            }
            SimpleDivider()
            SimpleToggleRow(
                "智能整理",
                subtitle = "打完字点扩展栏或菜单栏的羽毛图标，删口水词、补标点，可撤回修改。" +
                    "需 Qwen3-0.6B 语言模型（约397MB），下载后本地整理，不联网。说完即发开着时不整理",
                checked = tidy, anchor = "智能整理", enabled = sttEnabled,
            ) {
                tidy = it
                SettingsPreferences.setSttTidyEnabled(context, it)
            }
            if (tidy && autoSend) Text(
                "说完即发开着，智能整理不会运行",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            // 整理模型状态行：已下载只显示状态不跳转（本地模型入口在下面，只留一个）；
            // 未下载直达该模型详情页下载。
            SimpleRow(
                when {
                    tidyDownloadState is ModelDownloadState.Downloading ->
                        "整理模型下载中 ${(tidyDownloadState.progress * 100).toInt()}%"
                    tidyModelReady == true -> "整理模型已下载"
                    else -> "整理模型未下载，点这里下载"
                },
                subtitle = if (tidyModelReady == true) "已就绪，管理在下面「本地模型」" else "约 397 MB，点这里直达下载",
                status = if (tidyModelReady == true) null else "去下载",
                arrow = tidyModelReady != true, anchor = "整理模型", enabled = sttEnabled,
            ) {
                if (tidyModelReady != true)
                    onNavigateToRoute(SettingsRoutes.modelMarketDetail(BuiltinModelCatalog.TIDY_MODEL))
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
                checked = otherAudio != VoiceOtherAudio.OFF, anchor = "屏蔽外放音", enabled = sttEnabled,
            ) { checked ->
                // 开：恢复老选择（压低/暂停在下面「更多语音设置」里选，没选过默认压低）；关：不屏蔽。
                val next = if (!checked) VoiceOtherAudio.OFF
                    else SettingsPreferences.getSttOtherAudioBeforeOff(context)
                otherAudio = next
                SettingsPreferences.setSttOtherAudio(context, next)
            }
            SimpleDivider()
            SimpleToggleRow("蓝牙耳机麦克风", subtitle = "连着蓝牙耳机时，用耳机上的麦克风说话", checked = bluetoothMic, anchor = "蓝牙耳机麦克风", enabled = sttEnabled) {
                bluetoothMic = it
                SettingsPreferences.setSttBluetoothMic(context, it)
            }
        }
        MoreSettingsCard("更多语音设置") {
            SimpleRow("语音转文本", subtitle = "识别方式、纠错词表、口水词、数字、方言都在里面", anchor = "语音转文本") {
                onNavigateToRoute(SettingsRoutes.SpeechToText)
            }
            SimpleDivider()
            VoiceOtherAudioItem()
            SimpleDivider()
            Column {
                SimpleToggleRow(
                    "过滤旁人声音（实验）", subtitle = speakerFilterSubtitle,
                    checked = speakerFilter && speakerModelReady == true, anchor = "过滤旁人声音", enabled = sttEnabled,
                ) { checked ->
                    if (!checked) {
                        speakerFilter = false
                        setSpeakerFilterPending(false)
                        SettingsPreferences.setSttSpeakerFilter(context, false)
                    } else if (speakerModelReady == true) {
                        speakerFilter = true
                        SettingsPreferences.setSttSpeakerFilter(context, true)
                    } else {
                        // 模型没下好：记下待打开，直达声纹模型详情页下载（约 27 MB），下好自动打开。
                        setSpeakerFilterPending(true)
                        onNavigateToRoute(SettingsRoutes.modelMarketDetail(BuiltinModelCatalog.SPEAKER_MODEL))
                    }
                }
                Text(
                    speakerFilterStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                        .testTag("speaker-filter-status"),
                )
                SimpleToggleRow(
                    "近场降噪（实验）",
                    subtitle = "用通话麦克风加降噪，旁边的声音可能会变小，部分手机效果不同。开着时小声说话可能收不到",
                    checked = speakerVoiceCommExperiment, anchor = "近场降噪",
                    enabled = sttEnabled && speakerFilter && speakerModelReady == true,
                ) { checked ->
                    speakerVoiceCommExperiment = checked
                    speakerPrefs.edit()
                        .putBoolean("stt_speaker_filter_voice_comm_experiment", checked).apply()
                }
            }
            SimpleDivider()
            SimpleRow("本地模型", subtitle = "下载和管理语音、手写等模型", anchor = "本地模型") {
                onNavigateToRoute(SettingsRoutes.ModelLocal)
            }
            SimpleDivider()
                SimpleRow(
                    "测一测（实验）",
                    subtitle = "按住说话，看每段相似度、电平差和放行还是拦下，只显示数字不保存",
                    anchor = "测一测",
                ) {
                    // 开关没开或声纹模型没下好：先提示，不进面板（面板里测的必须是正式那套判定）。
                    if (speakerFilter && speakerModelReady == true) speakerProbeOpen = true
                    else speakerProbeHint = true
                }
        }
    }

    // 常说的词小字按实际计划判：中英计划都只用 SenseVoice 时汉字生僻词不误标；
    // 计划还没加载完传 null，弹窗先不显编不进小字，免得闪一下再消失。
    val senseVoiceOnly = if (actualPlan == null || actualPlanEn == null) null else
        listOf(actualPlan!!.models, actualPlanEn!!.models).let { plans ->
            plans.none { SpeechModelCatalog.XASR in it } &&
                plans.any { SpeechModelCatalog.SENSEVOICE in it }
        }
    if (editingWords) ManualVoiceWordsDialog(senseVoiceOnly = senseVoiceOnly,
        onDismiss = { editingWords = false })
    if (speakerProbeOpen) SpeakerFilterProbeDialog(onDismiss = { speakerProbeOpen = false })
    if (speakerProbeHint) AlertDialog(
        onDismissRequest = { speakerProbeHint = false },
        title = { Text("测一测（实验）") },
        text = { Text("请先打开过滤旁人声音并下载声纹模型，再来测。") },
        confirmButton = {
            TextButton(onClick = { speakerProbeHint = false }) { Text("知道了") }
        },
    )
}

/** 常说的词：上方输入框加保存，下面已保存列表每行编辑/删除（boss 模板）。
 *  汉字 2 到 6 个；英文 2 到 24 个、字母开头，可带数字、空格、连字符，中英合计最多 200 个。
 *  带数字的词存得下但进不了热词，对话框说明和列表行内小字明说（不走红色错误槽）。
 *  老版本存的不支持词标出来让用户改或删。 */
@Composable
internal fun ManualVoiceWordsDialog(senseVoiceOnly: Boolean? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var words by remember {
        mutableStateOf(SettingsPreferences.getSttManualWords(context)
            .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList())
    }
    var input by remember { mutableStateOf("") }
    var editingIndex by remember { mutableStateOf(-1) }
    var error by remember { mutableStateOf<String?>(null) }
    // 生僻字编不进热词的小字判断：随包 bpe.model 异步读（119KB 不卡打开），
    // 与引擎同一份词表同一套剔除（BpeVocab.piecesFromModel）；读不到为空集、不提示。
    var hotwordPieces by remember { mutableStateOf<Set<String>>(emptySet()) }
    // 实际计划只用 SenseVoice 时汉字生僻词不显编不进小字；父级没传就自己异步查
    // 中英实际计划，查到前先不判编不进，免得小字闪现又消失。
    var resolvedSenseVoiceOnly by remember { mutableStateOf(senseVoiceOnly) }
    LaunchedEffect(Unit) {
        hotwordPieces = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open(com.kingzcheung.xime.speech.BpeVocab.ASSET)
                    .use { com.kingzcheung.xime.speech.BpeVocab.piecesFromModel(it.readBytes()) }
            }.getOrDefault(emptySet())
        }
        if (resolvedSenseVoiceOnly == null) resolvedSenseVoiceOnly = withContext(Dispatchers.IO) {
            runCatching {
                val manager = com.kingzcheung.xime.speech.AsrModelManager(context)
                val plans = listOf(manager.actualVoicePlan().models,
                    manager.actualVoicePlan(com.kingzcheung.xime.settings.InputLanguage.ENGLISH).models)
                plans.none { SpeechModelCatalog.XASR in it } &&
                    plans.any { SpeechModelCatalog.SENSEVOICE in it }
            }.getOrDefault(false)
        }
    }

    fun persist(next: List<String>) {
        words = next
        SettingsPreferences.setSttManualWords(context, next.joinToString("\n"))
        com.kingzcheung.xime.service.VoiceUserWords.refreshNow(context)
    }
    fun validate(word: String, excludeIndex: Int): String? = when {
        word.isEmpty() -> "先写一个词"
        !com.kingzcheung.xime.speech.VoiceWords.manualEligible(word) ->
            "汉字 2 到 6 个；英文 2 到 24 个、字母开头，可带数字、空格、连字符"
        words.withIndex().any { it.index != excludeIndex &&
            com.kingzcheung.xime.speech.VoiceWords.manualKey(it.value) ==
                com.kingzcheung.xime.speech.VoiceWords.manualKey(word) } -> "已存在"
        excludeIndex < 0 && words.count {
            com.kingzcheung.xime.speech.VoiceWords.manualEligible(it) } >=
            com.kingzcheung.xime.speech.VoiceWords.MAX_MANUAL -> "最多 200 个，先删几个"
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("常说的词") },
        text = {
            Column {
                Text("每行一个：汉字 2 到 6 个；英文 2 到 24 个、字母开头，可带数字、空格、连字符（如 GitHub）。中英合计最多 200 个，英文只在 X-ASR 生效。带数字的词暂时不能提高识别，可在识别错时点记住。保存后下一次说话生效。",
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
                                    when (com.kingzcheung.xime.speech.VoiceWords.hotwordHint(word,
                                        // 实际计划未加载完先不判编不进，免得小字闪现又消失。
                                        if (resolvedSenseVoiceOnly == null) emptySet() else hotwordPieces,
                                        resolvedSenseVoiceOnly == true)) {
                                        com.kingzcheung.xime.speech.VoiceWords.HotwordHint.UNSUPPORTED ->
                                            Text("不支持，请改或删",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error)
                                        com.kingzcheung.xime.speech.VoiceWords.HotwordHint.DIGIT ->
                                            Text("带数字，暂时不能提高识别，可在识别错时点记住",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        com.kingzcheung.xime.speech.VoiceWords.HotwordHint.UNENCODABLE ->
                                            Text("这个词暂时不能提高识别，可在识别错时点记住",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        com.kingzcheung.xime.speech.VoiceWords.HotwordHint.NONE -> Unit
                                    }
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
