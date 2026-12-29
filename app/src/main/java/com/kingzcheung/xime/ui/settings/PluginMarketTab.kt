package com.kingzcheung.xime.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.settings.MarketPluginItem
import com.kingzcheung.xime.viewmodel.PluginMarketViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginsMarketTab(onInstalledDetail: (String) -> Unit, initialPluginId: String? = null) {
    val model: PluginMarketViewModel = viewModel()
    val state by model.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.refreshInstalled() }
    LaunchedEffect(state.message) {
        state.message?.let {
            com.kingzcheung.xime.ui.i18n.UiToast.makeText(context, it, Toast.LENGTH_LONG).show()
            model.clearMessage()
        }
    }
    var selected by rememberSaveable { mutableStateOf(initialPluginId) }
    var version by rememberSaveable { mutableStateOf("") }
    // 直达更新：目录加载后把版本填成当前应安装的版本，对话框一打开就能点更新。
    LaunchedEffect(state.plugins, selected) {
        if (version.isEmpty()) state.plugins.find { it.plugin.id == selected }
            ?.plugin?.resolvedVersion()?.version?.let { version = it }
    }
    val listState = rememberLazyListState()
    PullToRefreshBox(isRefreshing = state.refreshing && state.plugins.isEmpty(), onRefresh = model::refresh) {
        LazyColumn(
            state = listState, modifier = Modifier.fillMaxSize().settingsGutterScroll(listState),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { MarketSectionLabel("插件市场") }
            if (state.plugins.isEmpty() && !state.refreshing) item {
                TextButton(onClick = model::refresh) { Text("目录暂不可用，点击重试") }
            }
            items(state.plugins, key = { it.plugin.id }) { item ->
                val plugin = item.plugin
                val current = plugin.resolvedVersion()
                val colors = pluginCategoryColors(plugin.pluginType)
                val open = {
                    selected = plugin.id
                    version = current?.version.orEmpty()
                }
                MarketStoreCard(
                    icon = pluginCategoryIcon(plugin.pluginType),
                    iconContainerColor = colors.first, iconContentColor = colors.second,
                    title = plugin.name.ifBlank { plugin.id }, subtitle = plugin.description,
                    metaLine = listOfNotNull(pluginCategoryLabel(plugin.pluginType), current?.version).joinToString(" · "),
                    versions = emptyList(), selectedVersion = "", onSelectVersion = {},
                    onCardClick = open,
                ) {
                    TextButton(onClick = open, enabled = state.installing != plugin.id) {
                        Text(when {
                            state.installing == plugin.id -> "安装中"
                            !item.compatible -> "不兼容"
                            item.hasUpdate -> "更新"
                            item.installed -> "已安装"
                            else -> "获取"
                        })
                    }
                }
            }
            if (state.source.isNotBlank()) item {
                Text("目录来源 · ${state.source}", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(8.dp))
            }
        }
    }
    state.plugins.find { it.plugin.id == selected }?.let { item ->
        PluginMarketDialog(item, version, state.installing != null, { version = it }, { selected = null },
            onInstall = {
                item.plugin.versions.find { it.version == version }?.let { model.install(item, it) }
                selected = null
            },
            onManage = {
                selected = null
                onInstalledDetail(item.plugin.id)
            })
    }
}

@Composable
private fun PluginMarketDialog(
    item: MarketPluginItem, version: String, busy: Boolean, select: (String) -> Unit,
    close: () -> Unit, onInstall: () -> Unit, onManage: () -> Unit,
) {
    val plugin = item.plugin
    val installed = item.installed && item.installedVersion == version
    AlertDialog(
        onDismissRequest = close, title = { Text(plugin.name.ifBlank { plugin.id }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(plugin.description)
                MarketVersionSelector(plugin.versions.map { it.version }, version, select)
                if (plugin.warning.isNotBlank()) Text(plugin.warning)
                if (!item.compatible) Text("当前版本不支持此插件，请更新 DustOra 后再试")
                // 字幕插件随安装包带着，装它不联网；它没有接口和密钥。
                else if (!item.installed && plugin.id == com.kingzcheung.xime.ui.caption.CaptionPlugin.ID) Text("装好后在键盘菜单里，不用联网。")
                else if (!item.installed && plugin.id == com.kingzcheung.xime.transcribe.TranscribePlugin.ID) {
                    Text("装好后在键盘菜单和「设置 › 语音转文本」里，用手机上的语音模型，不用联网。")
                }
                else if (!item.installed) Text(marketPluginInstallNote(plugin.id, plugin.pluginType))
            }
        },
        confirmButton = {
            TextButton(
                onClick = if (installed) onManage else onInstall,
                enabled = installed || (!busy && item.compatible && plugin.versions.any { it.version == version }),
            ) { Text(if (installed) "打开设置" else "安装此版本") }
        },
        dismissButton = { TextButton(onClick = close) { Text("关闭") } },
    )
}

/** 市场安装说明按插件类型写（90）：通讯录没有键盘按钮、不用配接口密钥，非工具类各去各的设置页。 */
internal fun marketPluginInstallNote(pluginId: String, pluginType: String): String = when {
    pluginId == "com.kingzcheung.xime.plugin.contacts" ->
        "装好后到「已安装」打开它的开关，并允许通讯录权限。它不在键盘菜单里，也不用配置接口和密钥。"
    pluginType == "tool" -> "安装后可从键盘菜单打开。如需接口和密钥，在插件设置中配置。"
    pluginType == "clipboard_sync" -> "装好后到「剪贴板同步」里选用它并完成配对，启用和连接状态都在那一页。"
    pluginType == "backup" -> "装好后到「已安装」点它，在那一页打开启用开关并设置。"
    pluginType == "speech" -> "在线语音已移除，这个插件装好后也不会被选用。"
    pluginType == "emoji" -> "装好后到「已安装」打开它的开关，在表情面板里使用。"
    pluginType == "prediction" -> "装好后到「已安装」打开它的开关，智能预测会用上它。"
    else -> "装好后到「已安装」点它，启用和设置都在那一页。"
}
