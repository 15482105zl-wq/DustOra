package com.kingzcheung.xime.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.SentimentSatisfiedAlt
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import com.kingzcheung.xime.ui.common.CompactDropdownMenu
import com.kingzcheung.xime.ui.common.CompactMenuRow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.model.ModelCategory
import com.kingzcheung.xime.model.ModelDownloadState
import com.kingzcheung.xime.model.ModelInfo
import com.kingzcheung.xime.model.ModelVersion
import com.kingzcheung.xime.plugin.ExtensionManager
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.settings.MarketScheme
import com.kingzcheung.xime.settings.MarketSchemeItem
import com.kingzcheung.xime.settings.SchemeVersion
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.viewmodel.ModelManagementUiState
import com.kingzcheung.xime.viewmodel.ModelManagementViewModel
import com.kingzcheung.xime.viewmodel.ModelItemState
import com.kingzcheung.xime.viewmodel.SchemaMarketUiState
import com.kingzcheung.xime.viewmodel.SchemaMarketViewModel

/**
 * 扩展：方案、模型、插件的统一入口，三页左右滑动。
 * 右上角按当前页进入对应的本地管理。
 *
 * 每页放什么按「它是什么」分，同一类只放一页（他 12-14：西班牙语词表在模型、日语在插件，找不到）：
 * - 方案：同一种语言的另一种打法（五笔、仓颉、导入的 Rime 方案）。
 * - 模型：要下载的数据。某种语言打字要的数据（补全词表、词库、转换引擎、手写模板）一律在「语言」一栏，
 *   登记在 [com.kingzcheung.xime.settings.LanguagePacks]。
 * - 插件：额外的功能（AI 改写、翻译、字幕…），有自己的按钮或界面。语言不是插件：开关语言只在「语言与方案」。
 * LanguagePackPlacementTest 把关，放错页测试就不过。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketHubContent(
    onBack: () -> Unit,
    onNavigateToDetail: (String) -> Unit = {},
    onNavigateToModelDetail: (String) -> Unit = {},
    onNavigateToPluginDetail: (String) -> Unit = {},
    onNavigateToPlugins: () -> Unit = {},
    onNavigateToLocal: () -> Unit = {},
    onNavigateToModelLocal: () -> Unit = {},
    /** 内置方案（全拼、双拼、九键、14 键）在「语言与方案」里选。 */
    onNavigateToLanguages: () -> Unit = {},
    initialTab: Int = 0,
    /** 直达更新的插件 id：打开插件页时直接弹出它的市场对话框。 */
    initialPluginId: String? = null,
) {
    // 三页可左右滑动切换，标签跟随；分页状态随返回栈保存，进详情再返回仍回到刚才那页。
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(initialPage = initialTab) { 3 }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val tabIndex = pagerState.currentPage

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("扩展") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(modifier = Modifier.testTag("market-installed"), onClick = when (tabIndex) {
                        0 -> onNavigateToLocal
                        1 -> onNavigateToModelLocal
                        else -> onNavigateToPlugins
                    }) {
                        Text("已安装", style = MaterialTheme.typography.labelMedium)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            PrimaryTabRow(selectedTabIndex = tabIndex) {
                Tab(
                    selected = tabIndex == 0,
                    onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                    text = { Text("方案") },
                )
                Tab(
                    selected = tabIndex == 1,
                    onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                    text = { Text("模型") },
                )
                Tab(
                    selected = tabIndex == 2,
                    onClick = { scope.launch { pagerState.animateScrollToPage(2) } },
                    text = { Text("插件") },
                )
            }
            androidx.compose.foundation.pager.HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize().testTag("market-pages"),
                beyondViewportPageCount = 0,
            ) { page ->
                when (page) {
                    0 -> SchemesMarketTab(
                        onNavigateToDetail = onNavigateToDetail,
                        onNavigateToLanguages = onNavigateToLanguages,
                    )
                    1 -> ModelsMarketTab(
                        onNavigateToDetail = onNavigateToModelDetail,
                    )
                    else -> PluginsMarketTab(onNavigateToPluginDetail, initialPluginId)
                }
            }
        }
    }
}

/* ------------------------------- 方案 Tab ------------------------------- */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SchemesMarketTab(
    onNavigateToDetail: (String) -> Unit,
    onNavigateToLanguages: () -> Unit,
) {
    val context = LocalContext.current
    val viewModel: SchemaMarketViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var isRefreshing by remember { mutableStateOf(false) }
    val pullRefreshState = rememberPullToRefreshState()

    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { message ->
            com.kingzcheung.xime.ui.i18n.UiToast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }
    LaunchedEffect(uiState.isLoading) {
        if (!uiState.isLoading) isRefreshing = false
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            isRefreshing = true
            viewModel.loadSchemes()
        },
        state = pullRefreshState,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (uiState.availableTags.isNotEmpty()) {
                CategoryChips(
                    categories = uiState.availableTags,
                    selected = uiState.selectedTag,
                    onSelect = { viewModel.selectTag(if (it == uiState.selectedTag) null else it) },
                )
            }

            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.settingsGutterScroll(listState).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 有人在市场里找双拼、14 键（B站评论 11-01）：内置的不用下载，这里写明并直接带过去选（用户 11-01 批准）。
                item(key = "builtin-schemes") { BuiltinSchemesCard(onNavigateToLanguages) }
                when {
                    uiState.isLoading && uiState.schemes.isEmpty() -> item {
                        MarketCenterBox(
                            modifier = Modifier.fillParentMaxSize(),
                            content = {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(12.dp))
                                    Text("正在加载方案市场…", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        )
                    }

                    uiState.errorMessage != null && uiState.schemes.isEmpty() -> item {
                        MarketCenterBox(
                            modifier = Modifier.fillParentMaxSize(),
                            content = {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        uiState.errorMessage ?: "加载失败",
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Button(onClick = { viewModel.loadSchemes() }) { Text("重试") }
                                }
                            }
                        )
                    }

                    uiState.filteredSchemes.isEmpty() -> item {
                        MarketCenterBox(
                            modifier = Modifier.fillParentMaxSize(),
                            content = {
                                Text("没有匹配的方案", style = MaterialTheme.typography.bodyMedium)
                            }
                        )
                    }

                    else -> {
                        // 同一页上面是已安装、下面是可安装；哪段为空就不显示。
                        val (installedGroup, availableGroup) = uiState.filteredSchemes.partition { it.installedVersion != null }
                        listOf("已安装" to installedGroup, "可安装" to availableGroup).forEach { (sectionLabel, group) ->
                            if (group.isNotEmpty()) {
                                item(key = "section:$sectionLabel") { MarketSectionLabel(sectionLabel) }
                                items(group, key = { it.scheme.id }) { item ->
                            val (iconContainer, iconContent) = schemeCategoryColors(item.scheme.tags.firstOrNull())
                            MarketStoreCard(
                                icon = schemeCategoryIcon(item.scheme.tags.firstOrNull()),
                                iconContainerColor = iconContainer,
                                iconContentColor = iconContent,
                                title = item.scheme.name.ifEmpty { item.scheme.id },
                                subtitle = item.scheme.description,
                                metaLine = buildString {
                                    if (item.scheme.author.isNotEmpty()) append("作者：${item.scheme.author}")
                                    val totalBytes = item.scheme.versions
                                        .firstOrNull { it.version == uiState.selectedVersions[item.scheme.id] }
                                        ?.downloadUrls?.sumOf { dl ->
                                            dl.size?.removeSuffix(" MB")?.trim()?.toDoubleOrNull()
                                                ?.let { (it * 1024.0 * 1024.0).toLong() } ?: 0L
                                        } ?: 0L
                                    if (totalBytes > 0) {
                                        if (item.scheme.author.isNotEmpty()) append("  ·  ")
                                        append("${"%.1f".format(totalBytes / (1024.0 * 1024.0))} MB")
                                    }
                                },
                                versions = item.scheme.versions.map { it.version },
                                selectedVersion = uiState.selectedVersions[item.scheme.id]
                                    ?: item.scheme.currentVersion,
                                onSelectVersion = { viewModel.selectVersion(item.scheme.id, it) },
                                onCardClick = { onNavigateToDetail(item.scheme.id) },
                                trailing = {
                                    SchemeTrailingButton(
                                        item = item,
                                        uiState = uiState,
                                        onDownload = { viewModel.downloadScheme(item) },
                                        onUpdate = { viewModel.updateScheme(item) },
                                    )
                                },
                            )
                        }
                            }
                        }
                        item {
                            Spacer(Modifier.height(8.dp))
                            val updatedAt = uiState.updatedAt.takeIf { it.isNotBlank() }
                            val sourceLabel = if (uiState.source.isNotBlank()) "来源：${uiState.source}" else "来自 DustOra 官方源"
                            val footerText = buildString {
                                append("共 ${uiState.filteredSchemes.size} 个方案($sourceLabel")
                                if (updatedAt != null) append(" · 更新于 $updatedAt")
                                append(")")
                            }
                            Text(
                                footerText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 方案市场顶部：内置方案不用下载，点「去选」到「语言与方案」。 */
@Composable
private fun BuiltinSchemesCard(onOpen: () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("market-builtin-schemes")) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("已内置，不用下载", style = MaterialTheme.typography.titleSmall)
                Text("全拼、九键、14 键，小鹤、自然码、微软等 6 种双拼", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilledTonalButton(onClick = onOpen) { Text("去选") }
        }
    }
}

@Composable
private fun SchemeTrailingButton(
    item: MarketSchemeItem,
    uiState: SchemaMarketUiState,
    onDownload: () -> Unit,
    onUpdate: () -> Unit = onDownload,
) {
    val scheme = item.scheme
    when {
        uiState.downloadingId == scheme.id -> {
            OutlinedButton(onClick = onDownload, enabled = false) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("${(uiState.downloadProgress * 100).toInt()}%")
                }
            }
        }

        !item.compatible -> OutlinedButton(onClick = {}, enabled = false) {
            Text("需 App ≥ ${item.minAppVersion}")
        }

        scheme.id in uiState.downloadedIds && item.hasUpdate -> Button(
            onClick = onUpdate,
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("更新")
        }

        scheme.id in uiState.downloadedIds -> {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "已安装",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
                item.installedVersion?.let { version ->
                    Text(
                        "$version",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }

        else -> Button(
            onClick = onDownload,
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("获取")
        }
    }
}

/* ------------------------------- 模型 Tab ------------------------------- */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelsMarketTab(
    onNavigateToDetail: (String) -> Unit,
) {
    val context = LocalContext.current
    val viewModel: ModelManagementViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val inUseState by androidx.compose.runtime.produceState<com.kingzcheung.xime.model.ModelInUse.State?>(null, context, uiState.filteredModels, uiState.installedRevision) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.kingzcheung.xime.model.ModelInUse.current(context) }.getOrNull()
        }
    }

    var isRefreshing by remember { mutableStateOf(false) }
    val pullRefreshState = rememberPullToRefreshState()

    // 从本地模型管理页删除后返回时，重新检查本地下载状态
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshDownloadedState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { message ->
            com.kingzcheung.xime.ui.i18n.UiToast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }
    LaunchedEffect(uiState.isLoading) {
        if (!uiState.isLoading) isRefreshing = false
    }

    uiState.pendingReplace?.let { pending ->
        ModelReplaceUnknownDialog(pending, onConfirm = viewModel::confirmReplace, onDismiss = viewModel::dismissReplace)
    }
    uiState.pendingMetered?.let { pending ->
        ModelMeteredDownloadDialog(pending, onConfirm = viewModel::confirmMeteredDownload,
            onDismiss = viewModel::dismissMeteredDownload)
    }

    val categories = listOf(
        null to "全部",
        ModelCategory.CANDIDATE to "候选增强",
        // 各语言打字要下载的东西（西班牙语等补全词表、日语词库和转换引擎）都在这一栏（他 12-14：同一类只放一个地方）。
        ModelCategory.LANGUAGE to "语言",
        ModelCategory.HANDWRITING to "手写",
        ModelCategory.ASR to "语音",
        ModelCategory.SPEAKER to "声纹",
        ModelCategory.OTHER to "其他",
    )

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            isRefreshing = true
            viewModel.refresh()
        },
        state = pullRefreshState,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            CategoryChips(
                categories = categories.map { it.second },
                selected = uiState.selectedCategory?.let { c ->
                    categories.firstOrNull { it.first == c }?.second
                },
                onSelect = { label ->
                    val target = categories.firstOrNull { it.second == label }?.first
                    viewModel.selectCategory(if (target == uiState.selectedCategory) null else target)
                },
            )

            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.settingsGutterScroll(listState).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    uiState.isLoading && uiState.models.isEmpty() -> item {
                        MarketCenterBox(
                            modifier = Modifier.fillParentMaxSize(),
                            content = {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.height(12.dp))
                                    Text("正在加载模型市场…", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        )
                    }

                    uiState.filteredModels.isEmpty() -> item {
                        MarketCenterBox(
                            modifier = Modifier.fillParentMaxSize(),
                            content = {
                                Text("暂无模型", style = MaterialTheme.typography.bodyMedium)
                            }
                        )
                    }

                    else -> {
                        // 分组清楚（boss 2026-12-31：太乱、新模型找半天）：新整句引擎置顶标新、现行整句一组、
                        // 语音/手写/语言/其他各一组，组内已装排前面。
                        com.kingzcheung.xime.model.ModelGrouping.grouped(
                            uiState.filteredModels, { it.model }, { it.isDownloaded },
                        ).forEach { (sectionLabel, group) ->
                            if (group.isNotEmpty()) {
                                item(key = "section:$sectionLabel") {
                                    MarketSectionLabel("$sectionLabel（${group.size}）")
                                }
                                items(group, key = { it.model.id }) { item ->
                            val (iconContainer, iconContent) = modelCategoryColors(item.model.category)
                            MarketStoreCard(
                                icon = modelCategoryIcon(item.model.category),
                                iconContainerColor = iconContainer,
                                iconContentColor = iconContent,
                                title = item.model.name,
                                subtitle = if (item.unknownFiles.isNotEmpty()) unknownFileNote(item.unknownFiles)
                                    else modelIntro(item.model),
                                metaLine = buildString {
                                    append(modelCategoryLabel(item.model.category))
                                    if (item.isDownloaded) {
                                        append(when (inUseState?.inUse(item.model)) {
                                            true -> "  ·  已装 · 在用"
                                            false -> "  ·  已装 · 未生效"
                                            null -> "  ·  已装"
                                        })
                                        item.installedVersion?.let { append("  ·  $it") }
                                    }
                                    val sizeLabel = if (item.isDownloaded && item.diskSize > 0) {
                                        modelFormatSize(item.diskSize)
                                    } else {
                                        item.model.size.ifEmpty { null }?.let { "约 $it" }
                                    }
                                    if (sizeLabel != null) {
                                        append("  ·  $sizeLabel")
                                    }
                                },
                                versions = item.model.downloadableVersions.map { it.version },
                                selectedVersion = uiState.selectedVersions[item.model.id]
                                    ?: shownModelVersion(item),
                                onSelectVersion = { viewModel.selectVersion(item.model.id, it) },
                                onCardClick = { onNavigateToDetail(item.model.id) },
                                trailing = {
                                    ModelTrailingButton(
                                        item = item,
                                        onDownload = { viewModel.downloadModel(item.model.id) },
                                        // 整句档位：已下载没在用的给「使用这一档」，在用的标「在用」；
                                        // 真值还没查到（inUseState 为 null）先不给切换键，免得给在用档也挂上。
                                        tierAction = inUseState?.let {
                                            com.kingzcheung.xime.model.SentenceTierSwitch.actionFor(
                                                item.model.id, item.isDownloaded, it.activeSentenceTierId)
                                        },
                                        switching = uiState.switchingTierId == item.model.id,
                                        switchEnabled = uiState.switchingTierId == null,
                                        onSwitchTier = { viewModel.switchSentenceTier(item.model.id) },
                                    )
                                },
                            )
                        }
                            }
                        }
                        item {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "共 ${uiState.filteredModels.size} 个模型 · 在本机运行，较耗电",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelTrailingButton(
    item: ModelItemState,
    onDownload: () -> Unit,
    /** 整句档位入口判定（SentenceTierSwitch）；null = 在用真值还没查到，先按已装显示。 */
    tierAction: com.kingzcheung.xime.model.SentenceTierSwitch.Action? = null,
    switching: Boolean = false,
    switchEnabled: Boolean = true,
    onSwitchTier: () -> Unit = {},
) {
    val downloadState = item.downloadState
    when {
        downloadState is ModelDownloadState.Downloading -> {
            Column(
                modifier = Modifier.width(96.dp),
                horizontalAlignment = Alignment.End,
            ) {
                Text(
                    "${(downloadState.progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { downloadState.progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
                )
            }
        }
        downloadState is ModelDownloadState.Error -> {
            TextButton(onClick = onDownload) {
                Text("下载失败，重试", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
        // 已下载的整句档位没在用：给「使用这一档」切过去生效（2.0.68），不重新下载；
        // 这一档同时有新版时更新入口保留在下面，不被切换键挤掉。
        tierAction == com.kingzcheung.xime.model.SentenceTierSwitch.Action.SWITCH -> {
            Column(horizontalAlignment = Alignment.End) {
                Button(
                    onClick = onSwitchTier,
                    enabled = switchEnabled,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("model-switch:${item.model.id}"),
                ) {
                    Text(if (switching) "切换中…" else "使用这一档")
                }
                if (item.hasUpdate) TextButton(onClick = onDownload) {
                    Text("更新", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item.isDownloaded && item.hasUpdate -> {
            Column(horizontalAlignment = Alignment.End) {
                Button(
                    onClick = onDownload,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("更新")
                }
                Text(
                    item.installedVersion.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        // 正在用的那一档标「在用」，不给切换键；其余已装照旧「已安装」。
        item.isDownloaded -> Text(
            if (tierAction == com.kingzcheung.xime.model.SentenceTierSwitch.Action.IN_USE) "在用" else "已安装",
            style = MaterialTheme.typography.labelSmall,
            color = if (tierAction == com.kingzcheung.xime.model.SentenceTierSwitch.Action.IN_USE)
                MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            modifier = Modifier.testTag("model-in-use:${item.model.id}"),
        )
        else -> Button(
            onClick = onDownload,
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("获取")
        }
    }
}

/* ------------------------- 通用商店卡片 & 组件 ------------------------- */

/**
 * 商店式卡片（M3）：surfaceContainerLow 分层 + 大圆角；图标块用容器色；
 * 标题/描述 + 右侧操作区；底部 meta 行 + 版本选择。
 */
@Composable
internal fun MarketStoreCard(
    icon: ImageVector,
    iconContainerColor: Color,
    iconContentColor: Color,
    title: String,
    subtitle: String,
    metaLine: String,
    versions: List<String>,
    selectedVersion: String,
    onSelectVersion: (String) -> Unit,
    onCardClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCardClick() }
                .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(iconContainerColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = iconContentColor,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        // 标题带档位和大小（如「整句模型·新引擎(均衡·推荐，48 MB)」），一行截断就看不出是哪档。
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                trailing()
            }

            if (metaLine.isNotEmpty() || versions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (metaLine.isNotEmpty()) {
                        Text(
                            metaLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (versions.isNotEmpty()) {
                        MarketVersionSelector(
                            versions = versions,
                            selectedVersion = selectedVersion,
                            onSelectVersion = onSelectVersion,
                        )
                    }
                }
            }
        }
    }
}

/** 版本选择：单版本直接展示文本，多版本提供下拉。 */
@Composable
internal fun MarketVersionSelector(
    versions: List<String>,
    selectedVersion: String,
    onSelectVersion: (String) -> Unit,
) {
    if (versions.size <= 1) {
        Text(
            "${versions.firstOrNull().orEmpty()}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )
        return
    }
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            modifier = Modifier.height(IntrinsicSize.Min),
        ) {
            Text(
                "版本 ${selectedVersion.ifEmpty { versions.first() }}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                Icons.Default.ArrowDropDown,
                contentDescription = "选择版本",
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        CompactDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            versions.forEach { v ->
                CompactMenuRow(
                    label = "$v", selected = v == selectedVersion.ifEmpty { versions.first() },
                    onClick = {
                        onSelectVersion(v)
                        expanded = false
                    },
                )
            }
        }
    }
}

/** 横向滚动的分类 FilterChip 行（二级分类导航）。 */
@Composable
private fun CategoryChips(
    categories: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(categories) { _, category ->
            FilterChip(
                selected = category == selected,
                onClick = { onSelect(category) },
                label = { Text(category, style = MaterialTheme.typography.labelMedium) },
            )
        }
    }
}

/** 居中容器：空态/加载/错误占位。 */
/** 扩展各页里「已安装」「可安装」两段的小标题。 */
@Composable
internal fun MarketSectionLabel(label: String) {
    Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp).testTag("market-section:$label"))
}

@Composable
private fun MarketCenterBox(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            content()
        }
    }
}

/** 详情页标签 chip。 */
@Composable
private fun MarketTag(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** 详情页元信息行（key: value）。 */
@Composable
private fun DetailMetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/* ------------------------------- 方案详情页 ------------------------------- */

/** 方案详情页。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketSchemeDetailContent(
    schemeId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val viewModel: SchemaMarketViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { message ->
            com.kingzcheung.xime.ui.i18n.UiToast.makeText(context, message, Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    val item = uiState.schemes.firstOrNull { it.scheme.id == schemeId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("方案详情") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        when {
            uiState.isLoading && item == null -> MarketCenterBox {
                CircularProgressIndicator()
            }

            item == null -> MarketCenterBox {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "未找到该方案",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { viewModel.loadSchemes() }) { Text("重新加载") }
                }
            }

            else -> SchemeDetailBody(
                item = item,
                uiState = uiState,
                viewModel = viewModel,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SchemeDetailBody(
    item: MarketSchemeItem,
    uiState: SchemaMarketUiState,
    viewModel: SchemaMarketViewModel,
    modifier: Modifier = Modifier,
) {
    val scheme = item.scheme
    val (iconContainer, iconContent) = schemeCategoryColors(scheme.tags.firstOrNull())
    val selectedVersion = uiState.selectedVersions[scheme.id] ?: scheme.currentVersion
    val selectedVersionObj = scheme.versions.firstOrNull { it.version == selectedVersion }

    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = modifier.settingsGutterScroll(listState).fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(iconContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        schemeCategoryIcon(scheme.tags.firstOrNull()),
                        contentDescription = null,
                        tint = iconContent,
                        modifier = Modifier.size(36.dp),
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        scheme.name.ifEmpty { scheme.id },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (scheme.author.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            scheme.author,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (scheme.description.isNotEmpty()) {
            item {
                Text(
                    scheme.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (scheme.tags.isNotEmpty()) {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    scheme.tags.forEach { tag -> MarketTag(tag) }
                }
            }
        }

        if (scheme.dependencies.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "依赖",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        scheme.dependencies.forEach { dep -> MarketTag(dep) }
                    }
                }
            }
        }

        if (scheme.warning.isNotEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                ) {
                    Text(
                        scheme.warning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }

        item {
            Text(
                "版本历史",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (scheme.versions.isEmpty()) {
            item {
                Text(
                    "暂无版本信息",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        } else {
            items(scheme.versions, key = { it.version }) { v ->
                SchemeVersionCard(
                    version = v,
                    selected = v.version == selectedVersion,
                    onClick = { viewModel.selectVersion(scheme.id, v.version) },
                    trailing = {
                        SchemeVersionDownloadButton(
                            item = item,
                            uiState = uiState,
                            version = v.version,
                            onDownload = { viewModel.downloadScheme(item, v.version) },
                        )
                    },
                )
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (scheme.appVersion.isNotEmpty()) {
                    DetailMetaRow("APP 版本要求", scheme.appVersion)
                }
                if (scheme.license.isNotEmpty()) {
                    DetailMetaRow("许可证", scheme.license)
                }
                if (scheme.homepage.isNotEmpty()) {
                    DetailMetaRow("主页", scheme.homepage)
                }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** 版本卡片内嵌下载按钮（Play Store 风格）。 */
@Composable
private fun SchemeVersionDownloadButton(
    item: MarketSchemeItem,
    uiState: SchemaMarketUiState,
    version: String,
    onDownload: () -> Unit,
) {
    val scheme = item.scheme
    when {
        uiState.downloadingId == scheme.id -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    "${(uiState.downloadProgress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        !item.compatible -> OutlinedButton(
            onClick = {},
            enabled = false,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Text("需 App ≥ ${item.minAppVersion}", style = MaterialTheme.typography.labelSmall)
        }

        scheme.id in uiState.downloadedIds -> OutlinedButton(
            onClick = onDownload,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Text("重新下载", style = MaterialTheme.typography.labelSmall)
        }

        else -> Button(
            onClick = onDownload,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        ) {
            Text("下载", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SchemeVersionCard(
    version: SchemeVersion,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${version.version}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = "当前版本",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                trailing()
            }
            if (version.date.isNotEmpty()) {
                Text(
                    version.date,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (version.changelog.isNotEmpty()) {
                Text(
                    version.changelog,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val totalBytes = version.downloadUrls.sumOf { dl ->
                dl.size?.removeSuffix(" MB")?.trim()?.toDoubleOrNull()
                    ?.let { (it * 1024.0 * 1024.0).toLong() } ?: 0L
            }
            if (totalBytes > 0) {
                Text(
                    "${"%.1f".format(totalBytes / (1024.0 * 1024.0))} MB",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

/* ------------------------------- 模型详情页 ------------------------------- */

/** 模型详情页。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketModelDetailContent(
    modelId: String,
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

    val item = uiState.models.firstOrNull { it.model.id == modelId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("模型详情") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        when {
            uiState.isLoading && item == null -> MarketCenterBox {
                CircularProgressIndicator()
            }

            item == null -> MarketCenterBox {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "未找到该模型",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { viewModel.refresh() }) { Text("重新加载") }
                }
            }

            else -> ModelDetailBody(
                item = item,
                uiState = uiState,
                viewModel = viewModel,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
private fun ModelDetailBody(
    item: ModelItemState,
    uiState: ModelManagementUiState,
    viewModel: ModelManagementViewModel,
    modifier: Modifier = Modifier,
) {
    val model = item.model
    val context = LocalContext.current
    // 「在用」真值（整句生效档位）：查到前不报在用也不给切换键，免得给在用档挂切换、或闪假状态。
    val inUseState by androidx.compose.runtime.produceState<com.kingzcheung.xime.model.ModelInUse.State?>(
        null, context, item.isDownloaded, item.installedVersion, uiState.installedRevision) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.kingzcheung.xime.model.ModelInUse.current(context) }.getOrNull()
        }
    }
    val tierAction = inUseState?.let {
        com.kingzcheung.xime.model.SentenceTierSwitch.actionFor(
            model.id, item.isDownloaded, it.activeSentenceTierId)
    }
    val (iconContainer, iconContent) = modelCategoryColors(model.category)
    val selectedVersion = uiState.selectedVersions[model.id] ?: shownModelVersion(item)
    val selectedVersionObj = model.downloadableVersions.firstOrNull { it.version == selectedVersion }
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete && (item.isDownloaded || item.hasLocalFiles)) ModelDeleteDialog(
        item = item,
        onConfirm = {
            confirmDelete = false
            viewModel.deleteModel(model.id)
        },
        onDismiss = { confirmDelete = false },
    )
    uiState.pendingReplace?.takeIf { it.modelId == model.id }?.let { pending ->
        ModelReplaceUnknownDialog(pending, onConfirm = viewModel::confirmReplace, onDismiss = viewModel::dismissReplace)
    }
    uiState.pendingMetered?.takeIf { it.modelId == model.id }?.let { pending ->
        ModelMeteredDownloadDialog(pending, onConfirm = viewModel::confirmMeteredDownload,
            onDismiss = viewModel::dismissMeteredDownload)
    }

    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = modifier.settingsGutterScroll(listState).fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(iconContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        modelCategoryIcon(model.category),
                        contentDescription = null,
                        tint = iconContent,
                        modifier = Modifier.size(36.dp),
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        model.name,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        modelPlainCategoryLabel(model),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (model.description.isNotEmpty()) {
            item {
                Text(
                    model.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 跨代新版不静默换：这里说清并给手动更新（下面版本卡的「更新」）和「忽略此版」两个入口。
        val crossVersion = com.kingzcheung.xime.model.ModelAutoUpdater.crossGenerationVersion(
            model, item.installedVersion, item.ignoredVersion)
        if (crossVersion != null && item.pinnedVersion != item.installedVersion) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "有跨代新版 ${crossVersion.version}，不自动更新，可在下面手动更新。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { viewModel.ignoreCrossGeneration(model.id) },
                        modifier = Modifier.testTag("model-detail-ignore"),
                    ) { Text("忽略此版") }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "模型在手机上运行，会耗电、发热。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }

        val detailSize = modelFormatSizeLabel(
            selectedVersionObj?.size.orEmpty(),
            selectedVersionObj?.files?.sumOf { it.sizeBytes } ?: 0L,
        ) ?: modelFormatSizeLabel(model.size)
        if (detailSize != null) {
            item {
                DetailMetaRow("大小", detailSize)
            }
        }

        val versionHashes = modelVersionHashes(selectedVersionObj)
        if (versionHashes.isNotEmpty()) {
            item {
                ModelHashRow(versionHashes)
            }
        }

        // 整句档位切换（2.0.68，boss：新模型没有切换按钮）：已下载没在用的给「使用这一档」，
        // 点后切到这一档生效、不重新下载；正在用的标「在用」不给切换键；没下载的只给下面版本卡的下载。
        when (tierAction) {
            com.kingzcheung.xime.model.SentenceTierSwitch.Action.SWITCH -> item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "这一档已下载，还没在用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { viewModel.switchSentenceTier(model.id) },
                        enabled = uiState.switchingTierId == null,
                        modifier = Modifier.testTag("model-detail-switch"),
                    ) {
                        Text(if (uiState.switchingTierId == model.id) "切换中…" else "使用这一档")
                    }
                }
            }
            com.kingzcheung.xime.model.SentenceTierSwitch.Action.IN_USE -> item {
                Text(
                    "在用：正在用这一档。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("model-detail-in-use"),
                )
            }
            com.kingzcheung.xime.model.SentenceTierSwitch.Action.DOWNLOAD -> item {
                Text(
                    "这一档还没下载，下载后可以切换到这一档。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> Unit
        }

        // 详情页以前只能下载，删除只在右上「已安装」里（11-03 截图）：装好的模型这里也能删，同插件详情的「卸载」。
        // 下载失败残留文件、认不出版本时也给卸载（boss 2026-12-24 声纹模型：只有重试、删不掉）。
        if ((item.isDownloaded || item.hasLocalFiles) && item.downloadState !is ModelDownloadState.Downloading) {
            // 只有正在用的那一档不给卸（2.0.67）：其余已装档都能卸，几档可以并存。
            val deleteDecision = com.kingzcheung.xime.model.SentenceModelGuarantee.deleteDecision(context, model.id)
            if (deleteDecision.blocked) item {
                Text(deleteDecision.message,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("model-detail-keep"))
            } else item {
                OutlinedButton(
                    modifier = Modifier.testTag("model-detail-delete"),
                    onClick = { confirmDelete = true },
                ) { Text("卸载") }
            }
        }

        item {
            Text(
                "版本历史",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }

        if (item.unknownFiles.isNotEmpty()) {
            item {
                Text(
                    unknownFileNote(item.unknownFiles),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        (item.downloadState as? ModelDownloadState.Error)?.let { failure ->
            item {
                Text(
                    failure.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        if (model.downloadableVersions.isEmpty()) {
            item {
                Text(
                    "暂无版本信息",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        } else {
            items(model.downloadableVersions, key = { it.version }) { v ->
                ModelVersionCard(
                    version = v,
                    selected = v.version == selectedVersion,
                    onClick = { viewModel.selectVersion(model.id, v.version) },
                    trailing = {
                        ModelVersionDownloadButton(
                            item = item,
                            version = v,
                            onDownload = { viewModel.downloadModel(model.id, v) },
                            tierInUse = when (tierAction) {
                                com.kingzcheung.xime.model.SentenceTierSwitch.Action.IN_USE -> true
                                com.kingzcheung.xime.model.SentenceTierSwitch.Action.SWITCH -> false
                                else -> null
                            },
                        )
                    },
                )
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * 详情页每个版本自己的按钮文字：按版本判已安装（以前装了任一版、所有版本都写「已安装」，
 * 手动更新跨代新版和装了新版回退旧版都没有入口）。比装着的新是「更新」，比装着的旧是「回退」；
 * 同代变体与默认版只是配置不同，互换标「切换」，不标「回退」。
 */
internal fun modelVersionActionLabel(
    model: ModelInfo,
    installedVersion: String?,
    isDownloaded: Boolean,
    version: ModelVersion,
    /** 整句档位真在用与否（2.0.68）：在用标「在用」，已下载没在用标「已下载」不冒充已生效；null 不区分。 */
    tierInUse: Boolean? = null,
): String {
    if (!isDownloaded || installedVersion == null) return "下载"
    if (installedVersion == version.version) return when (tierInUse) {
        true -> "在用"
        false -> "已下载"
        null -> "已安装"
    }
    val installed = model.versions.firstOrNull { it.version == installedVersion } ?: return "下载"
    if (com.kingzcheung.xime.model.ModelAutoUpdater.isVariantSibling(version, installed)) return "切换"
    return if (com.kingzcheung.xime.model.ModelAutoUpdater.isNewer(model, version, installed)) "更新" else "回退"
}

/** 模型版本卡片内嵌下载按钮（Play Store 风格）。 */
@Composable
private fun ModelVersionDownloadButton(
    item: ModelItemState,
    version: ModelVersion,
    onDownload: () -> Unit,
    tierInUse: Boolean? = null,
) {
    val downloadState = item.downloadState
    val label = modelVersionActionLabel(item.model, item.installedVersion, item.isDownloaded, version, tierInUse)
    // 进度只挂正在下的那一版：点 8 层下载，6 层卡片不再也显示百分比像一起下。
    val showsProgress = downloadState is ModelDownloadState.Downloading &&
        modelVersionShowsProgress(item.downloadingVersion, version.version,
            item.model.recommendedVersion()?.version)
    when {
        showsProgress -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    "${((downloadState as ModelDownloadState.Downloading).progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        // 另一版正在下：这一版不显示进度、也不能点，等下完再切，不两版一起下。
        downloadState is ModelDownloadState.Downloading -> Text(
            "另一版下载中",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )

        // 已装的那版只标状态不给按钮：整句档位在用标「在用」、已下载没在用标「已下载」
        // （切换走详情页上面的「使用这一档」，不在版本卡上重复下载）。
        label == "已安装" || label == "在用" || label == "已下载" -> Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (label == "在用") MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline,
        )

        downloadState is ModelDownloadState.Error -> {
            TextButton(onClick = onDownload) {
                Text("重试", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }

        else -> Button(
            onClick = onDownload,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            modifier = Modifier.testTag("model-version-action:${version.version}"),
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ModelVersionCard(
    version: ModelVersion,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // 新旧写清：变体标旧版，推荐版在更新说明里标最新推荐；只下打勾的这一版。
                    if (version.variantOf != null) "${version.version}（旧版）" else version.version,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = "当前版本",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                trailing()
            }
            if (version.date.isNotEmpty()) {
                Text(
                    version.date,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (version.changelog.isNotEmpty()) {
                Text(
                    version.changelog,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val sizeLabel = modelFormatSizeLabel(version.size, version.files.sumOf { it.sizeBytes })
            if (sizeLabel != null) {
                Text(
                    sizeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

/* ------------------------------- 图标映射 ------------------------------- */

private fun schemeCategoryIcon(tag: String?): ImageVector = Icons.Default.AutoAwesome

/** 方案分类色块：统一用 primaryContainer，随主题变化。 */
@Composable
private fun schemeCategoryColors(tag: String?): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return scheme.primaryContainer to scheme.onPrimaryContainer
}

/** 模型分类色块：按类别用 M3 分层容器色。 */
@Composable
private fun modelCategoryColors(category: ModelCategory): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (category) {
        ModelCategory.CANDIDATE -> scheme.primaryContainer to scheme.onPrimaryContainer
        ModelCategory.HANDWRITING ->
            scheme.secondaryContainer to scheme.onSecondaryContainer
        ModelCategory.ASR, ModelCategory.SPEAKER ->
            scheme.tertiaryContainer to scheme.onTertiaryContainer
        ModelCategory.LANGUAGE -> scheme.primaryContainer to scheme.onPrimaryContainer
        ModelCategory.OTHER ->
            scheme.surfaceContainerHighest to scheme.onSurfaceVariant
    }
}

private fun modelCategoryIcon(category: ModelCategory): ImageVector = when (category) {
    ModelCategory.CANDIDATE -> Icons.Default.AutoAwesome
    ModelCategory.ASR, ModelCategory.SPEAKER -> Icons.Default.GraphicEq
    ModelCategory.HANDWRITING -> Icons.Default.Draw
    ModelCategory.LANGUAGE -> Icons.Default.Language
    ModelCategory.OTHER -> Icons.Default.AutoAwesome
}

/** 插件分类图标（pluginType 用 PluginCategory 的 id：emoji/speech/prediction）。 */
internal fun pluginCategoryIcon(pluginType: String): ImageVector = when (pluginType) {
    "emoji" -> Icons.Default.SentimentSatisfiedAlt
    "speech" -> Icons.Default.GraphicEq
    "prediction" -> Icons.Default.AutoAwesome
    "clipboard_sync" -> Icons.Default.Sync
    "tool" -> Icons.Default.AutoFixHigh
    else -> Icons.Default.Extension
}

/** 插件分类色块。 */
@Composable
internal fun pluginCategoryColors(pluginType: String): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (pluginType) {
        "emoji" -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        "speech" -> scheme.primaryContainer to scheme.onPrimaryContainer
        "prediction" -> scheme.secondaryContainer to scheme.onSecondaryContainer
        else -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
    }
}

internal fun pluginCategoryLabel(pluginType: String): String = when (pluginType) {
    "emoji" -> "表情"
    "speech" -> "语音转文本"
    "prediction" -> "智能预测"
    "clipboard_sync" -> "剪贴板同步"
    "tool" -> "工具"
    else -> "其他"
}

internal fun modelCategoryLabel(category: ModelCategory): String = when (category) {
    ModelCategory.CANDIDATE -> "候选增强"
    ModelCategory.ASR -> "语音"
    ModelCategory.HANDWRITING -> "手写"
    ModelCategory.SPEAKER -> "声纹"
    ModelCategory.LANGUAGE -> "语言"
    ModelCategory.OTHER -> "其他"
}

/** 类别白话标签：整理/翻译/拍照识别等不再笼统叫「其他」（B2）。 */
internal fun modelPlainCategoryLabel(model: com.kingzcheung.xime.model.ModelInfo): String = when {
    model.id == com.kingzcheung.xime.model.BuiltinModelCatalog.TIDY_MODEL -> "智能整理"
    model.id.startsWith("translate-") -> "翻译"
    model.id.startsWith("ocr") || model.name.contains("拍照识别") -> "拍照识别"
    model.id.contains("handwriting") || model.name.contains("手写") -> "手写"
    model.id == "candidate-gloss" -> "词典"
    else -> modelCategoryLabel(model.category)
}

/** 全站同一个大小写法：约 X MB（整理模型约 397 MB 与此一致）。 */
internal fun modelFormatSize(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> "约 ${(bytes + 524_288) / 1_048_576} MB"
    }
}

/**
 * 目录里写死的大小字符串（「6.7 MB」「132.63MB」「约 397 MB」）也统一成 [modelFormatSize] 的写法；
 * 字符串没写或认不出时退回文件大小合计 [fallbackBytes]。都没有时为 null，不显示大小行。
 * 认不出的非空字符串原样保留，免得把已有的大小信息丢掉。
 */
internal fun modelFormatSizeLabel(size: String, fallbackBytes: Long = 0L): String? {
    val match = Regex("""([0-9]+(?:\.[0-9]+)?)\s*(B|KB|MB|GB)""", RegexOption.IGNORE_CASE).find(size)
    if (match != null) {
        val multiplier = when (match.groupValues[2].uppercase()) {
            "GB" -> 1024L * 1024 * 1024
            "MB" -> 1024L * 1024
            "KB" -> 1024L
            else -> 1L
        }
        val bytes = (match.groupValues[1].toDouble() * multiplier).toLong()
        if (bytes > 0) return modelFormatSize(bytes)
    }
    if (fallbackBytes > 0) return modelFormatSize(fallbackBytes)
    return size.trim().ifEmpty { null }
}

/**
 * 详情页要显示的版本哈希：归档版用版本自己的 sha256；逐文件下载的版本没有版本级哈希，
 * 就逐个文件列（文件名 to 哈希）。都没有时为空，详情页不显示这一行。
 */
internal fun modelVersionHashes(version: ModelVersion?): List<Pair<String, String>> = when {
    version == null -> emptyList()
    version.sha256.isNotBlank() -> listOf("" to version.sha256.trim())
    else -> version.files.filter { it.sha256.isNotBlank() }.map { it.name to it.sha256.trim() }
}

/** 哈希截断展示：至少前 12 位，完整值在详情页点开看。 */
internal fun modelHashShort(hash: String): String =
    if (hash.length > 12) hash.take(12) + "…" else hash

/** 详情页版本哈希行：先截断显示，点开看完整值（可长按选中复制）。 */
@Composable
private fun ModelHashRow(hashes: List<Pair<String, String>>) {
    var expanded by remember(hashes) { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().testTag("model-detail-sha256"),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            "SHA-256",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            hashes.forEach { (name, hash) ->
                val shown = if (expanded) hash else modelHashShort(hash)
                val text = if (name.isEmpty()) shown else "$name：$shown"
                if (expanded) {
                    SelectionContainer {
                        Text(
                            text,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                } else {
                    Text(
                        text,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            if (hashes.any { it.second.length > 12 }) {
                Text(
                    if (expanded) "收起" else "查看完整值",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable { expanded = !expanded }
                        .testTag("model-detail-sha256-toggle"),
                )
            }
        }
    }
}

/* ---------------------------- 插件详情页 ---------------------------- */

/** 已安装插件的详情：基本信息与网络权限。插件不再有商店，只从文件或浏览器导入。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginDetailContent(
    pluginId: String,
    onBack: () -> Unit,
    onOpenSettings: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val plugin = remember(pluginId) { PluginManager.getAllInstallPlugins().find { it.id == pluginId } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var confirmUninstall by remember { mutableStateOf(false) }
    if (confirmUninstall && plugin != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmUninstall = false },
        title = { Text("卸载插件") },
        text = { Text("确定要卸载「${plugin.name.ifEmpty { plugin.id }}」吗？插件文件和配置会删掉。") },
        confirmButton = {
            TextButton(onClick = {
                confirmUninstall = false
                scope.launch {
                    uninstallPluginCompletely(context, plugin.id)
                    onBack()
                }
            }) { Text("卸载", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmUninstall = false }) { Text("取消") } },
    )
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("插件详情") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
    ) { padding ->
        if (plugin == null) {
            MarketCenterBox {
                Text(
                    "未找到该插件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Scaffold
        }
        val pluginType = plugin.category.id
        val (iconContainer, iconContent) = pluginCategoryColors(pluginType)
        // 和配置页同一口径：官方插件声明域名是指定接口、直接放行，不列「未授权」；
        // 市场第三方和文件导入的声明域名逐个授权；用户自己填的地址已放行不列。
        val trustsDeclared = com.kingzcheung.xime.plugin.PluginNetworkAuthHelper.trustsDeclaredHosts(plugin)
        val networkHosts = remember(plugin.id) {
            // 未声明的旧待授权记录不列：授权了运行时照样拦，不能让人白点。
            com.kingzcheung.xime.plugin.PluginNetworkAuthHelper.authorizableHosts(
                plugin,
                ExtensionManager.getUserFilledNetworkHosts(context, plugin.id),
                SettingsPreferences.getPluginPendingHosts(context, plugin.id),
                ExtensionManager.getSelectedNetworkHosts(context, plugin.id),
            )
        }
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier.settingsGutterScroll(listState).fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(iconContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            pluginCategoryIcon(pluginType),
                            contentDescription = null,
                            tint = iconContent,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            plugin.name.ifEmpty { plugin.id },
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            pluginCategoryLabel(pluginType).ifEmpty { "插件" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (plugin.description.isNotEmpty()) {
                item {
                    Text(
                        plugin.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (plugin.versionName.isNotEmpty()) {
                item { DetailMetaRow("版本", plugin.versionName) }
            }
            // 详情页以前只有介绍，点进来什么都做不了（11-03 截图）：这里直接能进设置、能卸载。
            val retired = plugin.id in com.kingzcheung.xime.settings.XimeIndexSource.RETIRED_PLUGIN_IDS
            if (retired) item {
                Text(retiredPluginNote(plugin.id), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!retired) FilledTonalButton(onClick = { onOpenSettings(plugin.id) }) { Text("设置") }
                    OutlinedButton(onClick = { confirmUninstall = true }) { Text("卸载") }
                }
            }
            if (networkHosts.isNotEmpty() || (trustsDeclared && plugin.declaredHosts.isNotEmpty())) {
                item {
                    Text(
                        "网络权限",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            if (trustsDeclared) Text(
                                "仅连接指定的接口地址",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            ) else NetworkAccessSection(
                                pluginId = plugin.id,
                                pluginName = plugin.name.ifEmpty { plugin.id },
                                hosts = networkHosts,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 已下架插件在详情页的一句说明：功能去了哪里。 */
internal fun retiredPluginNote(id: String): String = when (id.substringAfterLast('.')) {
    "ai_translate" -> "已并入「AI 改写」，可以卸载。翻译栏是插件市场里的「翻译」"
    "ai_write" -> "已并入「AI 改写」，可以卸载"
    "online_asr" -> "在线语音已移除，可以卸载"
    "typing_stats" -> "已内置：打字统计，可以卸载"
    "kaomoji" -> "已内置：颜文字键盘，可以卸载"
    else -> "已不再提供，可以卸载"
}

/**
 * 模型卡片和详情页默认打勾的版本：默认推荐最新版（如完整档最新 8 层 v10d-r6pro，
 * 不是装着的 6 层旧版——用户只下打勾的，打勾旧版就下错）；用户亲手锁定了装着的
 * 旧版才打勾那一版。装着推荐版时打勾推荐版，退出重进不跳回旧版（#1007）。
 */
internal fun shownModelVersion(item: ModelItemState): String =
    item.model.defaultSelectedVersion(
        installedVersion = item.installedVersion?.takeIf { item.isDownloaded },
        pinnedVersion = item.pinnedVersion,
    )

/**
 * 这一版的卡片要不要显示下载进度：只显示正在下的那一版。以前下载状态只有模型一份，
 * 点 8 层下载，上面 6 层卡片也一起显示 6%，像两版一起下（boss 截图）。
 * [downloadingVersion] 不明（旧状态）时只在默认推荐版上显示，不每张卡都显示。
 */
internal fun modelVersionShowsProgress(
    downloadingVersion: String?,
    version: String,
    recommendedVersion: String?,
): Boolean = if (downloadingVersion != null) downloadingVersion == version
    else version == recommendedVersion
