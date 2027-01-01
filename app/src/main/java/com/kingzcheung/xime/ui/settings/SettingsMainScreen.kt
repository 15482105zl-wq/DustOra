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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
 * 入口顺序：快速设置、语音、键盘、皮肤、剪贴板、
 * 备份与同步、扩展管理、性能与省电、版本更新、我们的开源应用、官方网站。列表可滚动，搜索可达每一项。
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
    var showOurOpenSourceApps by remember { mutableStateOf(false) }
    if (showOurOpenSourceApps) OurOpenSourceAppsDialog { showOurOpenSourceApps = false }
    var modelUpdateCount by remember { mutableStateOf(0) }
    // 缺哪些模型（条 11：整句、第二意见、语音都列，每缺一个一行）；回到首页重查，下完回来那行自己消失。
    var missingModels by remember { mutableStateOf<List<com.kingzcheung.xime.model.MissingModels.Missing>>(emptyList()) }
    // 插件更新和模型在同一小节提醒：和插件市场同一套查法（随包先报、远程再报）。
    var pluginUpdateCount by remember { mutableStateOf(0) }
    // 返回首页重查：模型/插件在子页更新完、更新内容看过之后，回到首页旧提醒
    // 要自己消失，所以每次回到前台都重查一遍，不只首页第一次出现时查。
    // 缺模型卡返回时刷新（条 14）：子页下载完返回首页 lifecycle 没变，光靠 RESUMED
    // 重查不够；模型装卸/下载状态一变就重算缺失清单，下完那行自己消失。
    val installedRevision by com.kingzcheung.xime.model.ModelManager.installedRevision.collectAsState()
    val downloadStates by com.kingzcheung.xime.model.ModelManager.downloadStates.collectAsState()
    LaunchedEffect(installedRevision, downloadStates) {
        missingModels = withContext(Dispatchers.IO) {
            runCatching { com.kingzcheung.xime.model.MissingModels.missing(context) }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            modelUpdateCount = withContext(Dispatchers.IO) {
                val models = com.kingzcheung.xime.model.ModelManager.getAllModels()
                homeModelUpdateCount(
                    models,
                    installedVersions = models.associate { model ->
                        model.id to com.kingzcheung.xime.model.ModelManager
                            .installedVersionOf(context, model)?.version
                    },
                    ignoredVersions = models.associate { model ->
                        model.id to com.kingzcheung.xime.model.ModelAutoUpdater
                            .ignoredVersion(context, model.id)
                    },
                )
            }
            missingModels = withContext(Dispatchers.IO) {
                runCatching { com.kingzcheung.xime.model.MissingModels.missing(context) }.getOrDefault(emptyList())
            }
            showReleaseNotesNotice = withContext(Dispatchers.IO) {
                com.kingzcheung.xime.update.ReleaseNotes.shouldPromptNow(context)
            }
            com.kingzcheung.xime.viewmodel.PluginUpdateCheck.check(context) { pluginUpdateCount = it.size }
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
            item {
                SettingsGlassCard {
                    SimpleRow("问题反馈", subtitle = "去互助专区发帖，人工客服跟进", anchor = "问题反馈") {
                        context.startActivity(Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://dustan.lovable.app/vip?forum=1")))
                    }
                }
            }
            if (missingModels.isNotEmpty()) {
                item {
                    SettingsSection(title = stringResource(R.string.section_model_download), searchKey = "模型下载", content = {
                        missingModels.forEachIndexed { index, missing ->
                            if (index > 0) SettingsRowDivider()
                            val downloading = sentenceModel as? com.kingzcheung.xime.model.SentenceModelGuarantee.Status.Downloading
                            SettingsItem(
                                icon = Icons.TwoTone.CloudDownload,
                                title = missing.title, searchKey = missing.title,
                                subtitle = if (missing.kind == com.kingzcheung.xime.model.MissingModels.Kind.SENTENCE && downloading != null)
                                    com.kingzcheung.xime.model.SentenceModelGuarantee.noticeText(downloading) ?: "点这里去下载"
                                else "点这里去下载，下完自动生效",
                                status = if (missing.kind == com.kingzcheung.xime.model.MissingModels.Kind.SENTENCE && downloading != null)
                                    "下载中" else "去下载",
                                statusTone = SettingsStatusTone.WARNING,
                                // 点了直达对应模型下载页（缺语音进语音模型页）。
                                onClick = { onNavigateToRoute(SettingsRoutes.modelMarketDetail(missing.modelId)) }
                            )
                        }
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
            // 首页顶部更新提示：模型和插件同时有更新时同一小节两行，各点各的；
            // 只有一边有更新时保持一行。
            homeUpdateNotice(modelUpdateCount, pluginUpdateCount)?.let { notice ->
                item {
                    SettingsSection(title = notice.sectionTitle) {
                        notice.rows.forEachIndexed { index, row ->
                            if (index > 0) SettingsRowDivider()
                            SettingsItem(
                                icon = Icons.TwoTone.CloudDownload,
                                title = row.title,
                                subtitle = row.subtitle,
                                status = "新版本",
                                statusTone = SettingsStatusTone.OK,
                                onClick = { onNavigateToRoute(row.route) },
                                showArrow = true,
                            )
                        }
                    }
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
                    if (entry.target == SEARCH_TARGET_OUR_OPEN_SOURCE_APPS) {
                        showOurOpenSourceApps = true
                    } else if (entry.target == SEARCH_TARGET_CUSTOM_LAYOUT) {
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
            item {
                SettingsGlassCard {
                    SimpleRow("快速设置", subtitle = "按手机性能推荐设置，常用选项一页看完；推荐项确认后才改，更多配置点选即生效", anchor = "快速设置") { onNavigateToRoute(SettingsRoutes.SetupGuide) }
                    SimpleDivider()
                    SimpleRow("语音", subtitle = "说话打字、高准确、标点都在里面", anchor = "语音") { onNavigateToRoute(SettingsRoutes.SimpleVoice) }
                    SimpleDivider()
                    SimpleRow("键盘", subtitle = "九键全键手写、简繁、模糊音", anchor = "键盘") { onNavigateToRoute(SettingsRoutes.SimpleKeyboard) }
                    SimpleDivider()
                    SimpleRow("皮肤", subtitle = "键盘颜色、深浅和字号", anchor = "皮肤") { onNavigateToRoute(SettingsRoutes.SimpleSkin) }
                    SimpleDivider()
                    SimpleRow("剪贴板", subtitle = "复制记录、面板、分组、验证码、同步与导出导入备份", anchor = "剪贴板") {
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
                    SimpleRow("打字统计", subtitle = "今天打了多少字，开关也在里面", anchor = "打字统计") {
                        onNavigateToRoute(SettingsRoutes.TypingStats)
                    }
                    SimpleDivider()
                    SimpleRow("我们的开源应用", subtitle = "DustSkip 与 DustGo，源码公开在 GitHub", anchor = "我们的开源应用") {
                        showOurOpenSourceApps = true
                    }
                    SimpleDivider()
                    SimpleRow("官方网站", subtitle = "打开 Dustan 数字站", anchor = "官方网站") {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(OFFICIAL_SITE_URL))
                        )
                    }
                }
            }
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

/**
 * 首页模型更新计数与详情页共用 [com.kingzcheung.xime.viewmodel.ModelItemState.hasUpdate]：
 * 同代变体互不算更新、装着比目录还新的不算、忽略后只剩被忽略版的不再提醒，
 * 不再按「和目录第一版不同」数（装了 8 层变体会永远报有更新）。
 */
internal fun homeModelUpdateCount(
    models: List<com.kingzcheung.xime.model.ModelInfo>,
    installedVersions: Map<String, String?>,
    ignoredVersions: Map<String, String?>,
): Int = models.count { model ->
    val installed = installedVersions[model.id]
    com.kingzcheung.xime.viewmodel.ModelItemState(
        model = model,
        isDownloaded = installed != null,
        installedVersion = installed,
        ignoredVersion = ignoredVersions[model.id],
    ).hasUpdate
}

/** 下载提示里的大小：和模型管理里写的 MB 一样按 1024 × 1024 字节算，取整。 */
internal fun formatModelMegabytes(bytes: Long): String = "${(bytes + 524_288) / 1_048_576} MB"

/**
 * 首页顶部更新提醒小节：模型和插件同时有更新时同一小节两行，
 * 模型行点进「模型管理」、插件行点进「扩展管理」；只有一边有更新时一行，
 * 都没有就不出现。
 */
internal data class HomeUpdateNoticeRow(
    val title: String,
    val subtitle: String,
    val route: String,
)

internal data class HomeUpdateNotice(
    val sectionTitle: String,
    val rows: List<HomeUpdateNoticeRow>,
)

internal fun homeUpdateNotice(modelCount: Int, pluginCount: Int): HomeUpdateNotice? {
    val modelRow = HomeUpdateNoticeRow(
        title = "$modelCount 个模型有新版本",
        subtitle = "点击前往「模型管理」更新",
        route = SettingsRoutes.ModelLocal,
    )
    val pluginRow = HomeUpdateNoticeRow(
        title = "$pluginCount 个插件有新版本",
        subtitle = "点击前往「扩展管理」更新",
        route = SettingsRoutes.Extensions,
    )
    return when {
        modelCount <= 0 && pluginCount <= 0 -> null
        pluginCount <= 0 -> HomeUpdateNotice(sectionTitle = "模型更新", rows = listOf(modelRow))
        modelCount <= 0 -> HomeUpdateNotice(sectionTitle = "插件更新", rows = listOf(pluginRow))
        else -> HomeUpdateNotice(
            sectionTitle = "模型与插件更新",
            rows = listOf(modelRow, pluginRow),
        )
    }
}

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
