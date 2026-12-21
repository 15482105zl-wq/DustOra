package com.kingzcheung.xime.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.CloudDownload
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.R
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.i18n.Text
import com.kingzcheung.xime.ui.theme.settingsLiquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置首页：搜索；启用/选择提示条只在没设置好时出现；
 * 按键震动、按键声音、键盘高度；入口顺序：快速设置、语音、键盘、皮肤、剪贴板、
 * 备份与同步、扩展管理、性能与省电、版本更新、官方网站。列表可滚动，搜索可达每一项。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsMainContent(
    onNavigateToSchema: () -> Unit,
    onNavigateToMarket: () -> Unit = {},
    onNavigateToTheme: () -> Unit,
    onNavigateToKeyEffect: () -> Unit,
    onNavigateToLayoutDisplay: () -> Unit,
    onNavigateToDictionary: () -> Unit,
    onNavigateToPlugins: () -> Unit,
    onNavigateToModelLocal: () -> Unit = {},
    onNavigateToSmartPrediction: () -> Unit,
    onNavigateToSpeechToText: () -> Unit,
    onNavigateToInputMode: () -> Unit = {},
    onNavigateToAbout: () -> Unit,
    onNavigateToClipboard: () -> Unit = {},
    onNavigateToBackup: () -> Unit = {},
    onNavigateToLanguages: () -> Unit = {},
    onNavigateToRoute: (String) -> Unit = {},
) {
    val context = LocalContext.current
    var searchQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var entryStatus by remember { mutableStateOf(readMainEntryStatus(context)) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) { entryStatus = readMainEntryStatus(context); kotlinx.coroutines.delay(500) }
        }
    }
    val waitingModelBytes by com.kingzcheung.xime.model.DefaultModelInstaller.waitingForWifiBytes.collectAsState()
    val updateState by com.kingzcheung.xime.update.AppUpdater.state.collectAsState()
    LaunchedEffect(Unit) { com.kingzcheung.xime.update.AppUpdater.checkIfDue(context) }
    val skippedUpdate by com.kingzcheung.xime.update.AppUpdater.skipped.collectAsState()
    val updatePrompt = rememberAppUpdatePrompt()
    AppUpdatePromptDialogs(updatePrompt)
    // 轻量版没装好整句模型时首页顶上一行进度（12-14 他：必定装上，不再问「以后再说」）。
    val sentenceModel by com.kingzcheung.xime.model.SentenceModelGuarantee.status.collectAsState()
    LaunchedEffect(Unit) { com.kingzcheung.xime.model.SentenceModelGuarantee.ensure(context) }
    var showReleaseNotesNotice by remember { mutableStateOf(false) }
    var modelUpdateCount by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        modelUpdateCount = withContext(Dispatchers.IO) {
            com.kingzcheung.xime.model.ModelManager.getAllModels().count { model ->
                val installed = com.kingzcheung.xime.model.ModelManager.installedVersionOf(context, model)?.version
                installed != null && model.resolvedVersion()?.version?.let { it != installed } == true
            }
        }
    }
    LaunchedEffect(Unit) {
        showReleaseNotesNotice = withContext(Dispatchers.IO) {
            com.kingzcheung.xime.update.ReleaseNotes.shouldPromptNow(context)
        }
    }
    val density = LocalDensity.current
    val imeBottomDp = with(density) { WindowInsets.ime.getBottom(density).toDp() }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.fillMaxSize().settingsGlassBackground(),
        containerColor = Color.Transparent,
        topBar = {
            MediumTopAppBar(
                title = { Text(stringResource(R.string.settings_title), fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface) },
                actions = { TypingStatsTitleEntry { onNavigateToRoute(SettingsRoutes.TypingStats) } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier.settingsGutterScroll(listState, scrollBehavior.nestedScrollConnection)
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .consumeWindowInsets(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = maxOf(innerPadding.calculateBottomPadding(), imeBottomDp) + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { SettingsSearchField(searchQuery, { searchQuery = it }) }
            com.kingzcheung.xime.model.SentenceModelGuarantee.noticeText(sentenceModel)?.let { notice ->
                item {
                    SettingsSection(title = stringResource(R.string.section_model_download), searchKey = "模型下载", content = {
                        SettingsItem(
                            icon = Icons.TwoTone.CloudDownload,
                            title = "整句模型还没装好", searchKey = "整句模型还没装好",
                            subtitle = notice,
                            status = when (val sm = sentenceModel) { is com.kingzcheung.xime.model.SentenceModelGuarantee.Status.Downloading -> "下载中"; is com.kingzcheung.xime.model.SentenceModelGuarantee.Status.Retrying -> if (sm.waitingWifi) "等 Wi-Fi" else "自动重试"; else -> "自动重试" },
                            statusTone = SettingsStatusTone.WARNING,
                            // 点进整句小模型详情页手动下载/看进度（已安装列表里没装好时没有下载入口）。
                            onClick = { onNavigateToRoute(SettingsRoutes.modelMarketDetail(
                                com.kingzcheung.xime.model.CandidateModelCatalog.NGRAM_LITE)) }
                        )
                    })
                }
            }
            if (waitingModelBytes > 0) item {
                SettingsGlassCard {
                    SimpleRow(
                        stringResource(R.string.item_wait_wifi_title),
                        subtitle = stringResource(
                            R.string.item_wait_wifi_summary, formatModelMegabytes(waitingModelBytes),
                        ),
                        status = stringResource(R.string.status_wait_wifi),
                        anchor = "等连上 Wi-Fi 再下载模型",
                    ) { com.kingzcheung.xime.model.DefaultModelInstaller.allowMeteredDownload(context) }
                }
            }
            pendingUpdate(updateState)
                ?.takeIf {
                    updateState !is com.kingzcheung.xime.update.AppUpdateState.Available ||
                        !com.kingzcheung.xime.update.AppUpdater.isSkipped(it, skippedUpdate)
                }
                ?.let { release ->
                    item {
                        val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                        AppUpdateHomeNotice(
                            updateState, release,
                            onShowNotes = { updatePrompt.notesFor = release },
                            onOpenAbout = onNavigateToAbout,
                            onRetry = { updatePrompt.startDownload(context, uriHandler, release) },
                            onOpenReleasePage = { uriHandler.openUri(release.pageUrl) },
                            onCloseFailure = { com.kingzcheung.xime.update.AppUpdater.dismissFailure() },
                        )
                    }
                }
            // 首页顶部更新提示把模型更新也算进去（B2）。
            if (modelUpdateCount > 0) item {
                SettingsSection(title = "模型更新") {
                    SettingsItem(
                        icon = Icons.TwoTone.CloudDownload,
                        title = "$modelUpdateCount 个模型有新版本",
                        subtitle = "点击前往「模型管理」更新",
                        status = "新版本",
                        statusTone = SettingsStatusTone.OK,
                        onClick = { onNavigateToRoute(SettingsRoutes.ModelLocal) },
                        showArrow = true,
                    )
                }
            }
            if (showReleaseNotesNotice) item {
                ReleaseNotesHomeNotice(
                    onOpen = {
                        showReleaseNotesNotice = false
                        onNavigateToRoute(SettingsRoutes.ReleaseNotes)
                    },
                    onDismiss = {
                        showReleaseNotesNotice = false
                        com.kingzcheung.xime.update.ReleaseNotes.markSeen(context)
                    },
                )
            }
            if (searchQuery.isNotBlank()) item {
                SettingsSearchResults(searchQuery) { entry ->
                    if (entry.target == SEARCH_TARGET_CUSTOM_LAYOUT) {
                        context.startActivity(Intent(context, com.kingzcheung.xime.CustomLayoutActivity::class.java))
                    } else if (isKeyEditorTarget(entry.target)) openKeyEditorTarget(context, entry.target)
                    else onNavigateToRoute(entry.target)
                }
            }
            // 启用/选择提示条：没设置好才显示，右侧写去开启/去选择。
            if (!entryStatus.imeEnabled || !entryStatus.imeSelected) item {
                val enable = !entryStatus.imeEnabled
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .settingsLiquidGlass(20.dp)
                        .clickable {
                            if (enable) {
                                context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                            } else {
                                val imm = context.getSystemService(
                                    android.content.Context.INPUT_METHOD_SERVICE,
                                ) as InputMethodManager
                                imm.showInputMethodPicker()
                            }
                        }
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                        .testTag(if (enable) "ime-enable-prompt" else "ime-select-prompt"),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (enable) "启用输入法" else "选择输入法",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (enable) "去开启" else "去选择",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
            item { HomeFeedbackCard() }
            item {
                SettingsGlassCard {
                    SimpleRow("快速设置", subtitle = "按手机性能推荐设置，常用选项一页看完；改之前先给你看", anchor = "快速设置") { onNavigateToRoute(SettingsRoutes.SetupGuide) }
                    SimpleDivider()
                    SimpleRow("语音", subtitle = "说话打字、高准确、标点都在里面", anchor = "语音") { onNavigateToRoute(SettingsRoutes.SimpleVoice) }
                    SimpleDivider()
                    SimpleRow("键盘", subtitle = "九键全键手写、简繁、模糊音", anchor = "键盘") { onNavigateToRoute(SettingsRoutes.SimpleKeyboard) }
                    SimpleDivider()
                    SimpleRow("皮肤", subtitle = "键盘颜色、深浅和字号", anchor = "皮肤") { onNavigateToRoute(SettingsRoutes.SimpleSkin) }
                    SimpleDivider()
                    SimpleRow("剪贴板", subtitle = "复制记录、验证码自动复制", anchor = "剪贴板") {
                        onNavigateToRoute(SettingsRoutes.SimpleClipboard)
                    }
                }
            }
            item {
                SettingsGlassCard {
                    SimpleRow("备份与同步", subtitle = "备份与恢复、网盘同步", anchor = "备份与同步") {
                        onNavigateToRoute(SettingsRoutes.BackupSync)
                    }
                    SimpleDivider()
                    SimpleRow("扩展管理", subtitle = "扩展、全部插件和已装插件的设置", anchor = "扩展管理") {
                        onNavigateToRoute(SettingsRoutes.Extensions)
                    }
                    SimpleDivider()
                    SimpleRow("性能与省电", subtitle = "卡不卡、耗不耗电，在这里调", anchor = "性能与省电") {
                        onNavigateToRoute(SettingsRoutes.Performance)
                    }
                    SimpleDivider()
                    SimpleRow("版本更新", subtitle = "看当前版本，有新版在这里更新", status = BuildConfig.VERSION_NAME, anchor = "版本更新") {
                        onNavigateToAbout()
                    }
                    SimpleDivider()
                    SimpleRow("官方网站", subtitle = "打开 Dustan 数字站", anchor = "官方网站") {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://dustan.lovable.app"))
                        )
                    }
                }
            }
        }
    }
}

/** 按键震动、按键声音、键盘高度：文字和滑条拉开，高度带数字。 */
@Composable
private fun HomeFeedbackCard() {
    val context = LocalContext.current
    var vibration by remember { mutableStateOf(SettingsPreferences.isVibrationEnabled(context)) }
    var sound by remember { mutableStateOf(SettingsPreferences.isSoundEnabled(context)) }
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val maxHeight = (screenHeightDp / 2).coerceAtLeast(280)
    var height by remember {
        mutableFloatStateOf(
            SettingsPreferences.getKeyboardHeightDp(context).toFloat().coerceIn(200f, maxHeight.toFloat())
        )
    }
    SettingsGlassCard {
        // 按键反馈四档滑杆（boss 模板）：静音/仅声音/仅震动/声音+震动，旧开关值迁移对应档。
        Column(Modifier.settingsSearchAnchor("按键反馈").fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp).testTag("key-feedback-slider")) {
            val levels = listOf("静音", "仅声音", "仅震动", "声音+震动")
            var level by remember {
                mutableFloatStateOf(when {
                    sound && vibration -> 3f; vibration -> 2f; sound -> 1f; else -> 0f })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("按键反馈", style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                    Text("左右滑选：静音、仅声音、仅震动、声音+震动",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(levels[level.toInt().coerceIn(0, 3)], style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            Slider(value = level, onValueChange = { level = it },
                onValueChangeFinished = {
                    val idx = level.toInt().coerceIn(0, 3)
                    sound = idx == 1 || idx == 3
                    vibration = idx == 2 || idx == 3
                    SettingsPreferences.setSoundEnabled(context, sound)
                    SettingsPreferences.setVibrationEnabled(context, vibration)
                }, valueRange = 0f..3f, steps = 2, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                levels.forEach { Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        SimpleDivider()
        Column(
            Modifier.settingsSearchAnchor("键盘高度").fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag("simple-slider:键盘高度"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "键盘高度", style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "拖动调整键盘占屏幕多高",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "${height.toInt()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            Slider(
                value = height,
                onValueChange = { height = it },
                onValueChangeFinished = {
                    SettingsPreferences.setKeyboardHeightDp(context, height.toInt())
                },
                valueRange = 200f..maxHeight.toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 首页入口右侧的状态：输入法启用/选中、实体键盘连接、当前主题。 */
internal data class MainEntryStatus(
    val imeEnabled: Boolean = false,
    val imeSelected: Boolean = false,
    val keyboardConnected: Boolean = false,
    val themeName: String = "",
    val sttEnabled: Boolean = false,
)

internal fun readMainEntryStatus(context: android.content.Context): MainEntryStatus {
    val input = context.getSystemService(android.content.Context.INPUT_SERVICE) as? android.hardware.input.InputManager
    val devices: List<android.view.InputDevice> =
        input?.let { manager -> manager.inputDeviceIds.map { id -> manager.getInputDevice(id) }.filterNotNull() }.orEmpty()
    val theme = com.kingzcheung.xime.ui.theme.KeyboardThemes.getThemeById(SettingsPreferences.getKeyboardTheme(context)).name
    val glass = com.kingzcheung.xime.settings.FrostedGlassPreferences.read(context).enabled
    return MainEntryStatus(
        imeEnabled = isCyimeEnabled(context),
        imeSelected = isCyimeSelected(context),
        keyboardConnected = com.kingzcheung.xime.service.hasPhysicalTextKeyboard(devices,
            com.kingzcheung.xime.settings.HardwareKeyboardPreferences.typedKeyboards(context)),
        themeName = if (glass) context.getString(R.string.status_glass_suffix, theme) else theme,
        sttEnabled = SettingsPreferences.isSttEnabled(context),
    )
}

/** 下载提示里的大小：和模型管理里写的 MB 一样按 1024 × 1024 字节算，取整。 */
internal fun formatModelMegabytes(bytes: Long): String = "${(bytes + 524_288) / 1_048_576} MB"

/** 首页上直接开关统计时让标题栏的小字跟着出现、消失（它平时只在回到前台时重读）。 */
internal val typingStatsSwitched = androidx.compose.runtime.mutableIntStateOf(0)

/** 标题栏右边一行小字：今天打了多少字，点进打字统计（11-02「标题栏右侧一个小字显示…不占空间」）。关掉统计后不显示。 */
@androidx.compose.runtime.Composable
private fun TypingStatsTitleEntry(onClick: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var summary by remember { mutableStateOf<com.kingzcheung.xime.stats.TypingStatsData?>(null) }
    LaunchedEffect(lifecycle, typingStatsSwitched.intValue) {
        // 从统计页关掉后回到首页要跟着变，所以每次回到前台都重读一次。
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            summary = if (!com.kingzcheung.xime.stats.TypingStats.isEnabled(context)) null
                else withContext(Dispatchers.IO) { com.kingzcheung.xime.stats.TypingStats.snapshot(context) }
        }
    }
    val stats = summary ?: return
    val today = com.kingzcheung.xime.stats.TypingStats.today()
    TextButton(onClick = onClick) {
        Text("今天 ${com.kingzcheung.xime.stats.TypingStatsText.count(stats.chars(today))} 字",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1)
    }
}
