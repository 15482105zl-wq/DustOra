package com.kingzcheung.xime.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.settings.MarketPluginItem
import com.kingzcheung.xime.settings.PluginsDirectIndex
import com.kingzcheung.xime.settings.PluginVersion
import com.kingzcheung.xime.settings.XimeIndexParser
import com.kingzcheung.xime.settings.XimeIndexSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PluginMarketState(
    val plugins: List<MarketPluginItem> = emptyList(),
    val source: String = "",
    val refreshing: Boolean = false,
    val installing: String? = null,
    val message: String? = null,
)

class PluginMarketViewModel(app: Application) : AndroidViewModel(app) {
    private val context = app.applicationContext
    private val state = MutableStateFlow(PluginMarketState())
    val uiState = state.asStateFlow()

    init { refresh() }

    fun refresh() {
        if (state.value.refreshing) return
        state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                val local = withContext(Dispatchers.IO) { XimeIndexSource.bundledPlugins(context) }
                if (state.value.plugins.isEmpty()) showCatalog("随包目录", local)
                val remote = XimeIndexSource.remotePlugins(context)
                if (remote != null) showCatalog(remote.first, XimeIndexSource.withBundledPlugins(remote.second, local))
            } catch (e: java.io.IOException) {
                state.update { it.copy(message = e.message) }
            } finally {
                state.update { it.copy(refreshing = false) }
            }
        }
    }

    private fun showCatalog(source: String, index: PluginsDirectIndex) {
        val items = PluginUpdateCheck.catalogItems(
            index,
            com.kingzcheung.xime.plugin.core.util.VersionUtil.getHostVersionName(context).orEmpty(),
            installedVersions(),
        )
        state.update { it.copy(plugins = items, source = source) }
    }

    private fun installedVersions() = PluginManager.getAllInstallPlugins().associate { it.id to it.versionName }

    fun refreshInstalled() {
        val installed = installedVersions()
        state.update { current ->
            current.copy(plugins = current.plugins.map { item ->
                item.copy(installed = item.plugin.id in installed, installedVersion = installed[item.plugin.id])
            })
        }
    }

    fun install(item: MarketPluginItem, version: PluginVersion) {
        if (state.value.installing != null || !item.compatible) return
        state.update { it.copy(installing = item.plugin.id) }
        viewModelScope.launch {
            try {
                XimeIndexSource.installMarketPlugin(context, item.plugin.id, version)
                refreshInstalled()
                val where = when {
                    item.plugin.id == "com.kingzcheung.xime.plugin.contacts" -> "，到「已安装」打开开关并允许通讯录权限"
                    item.plugin.pluginType == "tool" -> "，在键盘菜单里"
                    item.plugin.pluginType == "clipboard_sync" -> "，到「剪贴板同步」里选用并配对"
                    else -> "，到「已安装」里启用和设置"
                }
                // 直接弹 Toast，不靠市场页还在不在：切走页面装完也能看到结果（90）。
                withContext(Dispatchers.Main) {
                    com.kingzcheung.xime.ui.i18n.UiToast.makeText(context,
                        "「${item.plugin.name}」已装好$where", android.widget.Toast.LENGTH_LONG).show()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    com.kingzcheung.xime.ui.i18n.UiToast.makeText(context,
                        e.message ?: "安装失败", android.widget.Toast.LENGTH_LONG).show()
                }
            } finally {
                state.update { it.copy(installing = null) }
            }
        }
    }

    fun clearMessage() = state.update { it.copy(message = null) }
}

/**
 * 已装插件有没有新版本：和插件市场同一套查法（随包目录先报、远程目录再报，
 * AI 改写不在随包目录里，只能靠远程那份），判定也和市场行一致
 * （[MarketPluginItem.hasUpdate] 且与当前版本兼容才算能更新）。
 * 首页更新提醒、扩展管理、全部插件列表共用，不用先打开插件市场才知道。
 */
internal object PluginUpdateCheck {

    /** 目录条目 → 带已装版本的市场行（已下架的不列），与插件市场列表同一套。 */
    fun catalogItems(
        index: PluginsDirectIndex,
        hostVersion: String,
        installedVersions: Map<String, String>,
    ): List<MarketPluginItem> = index.plugins.distinctBy { it.id }
        .filter { it.id.isNotBlank() && it.id !in XimeIndexSource.RETIRED_PLUGIN_IDS }
        .map {
            // 双体系判定在 XimeIndexParser 里按约束主版本选基准，这里传 DustOra 自身版本号
            XimeIndexParser.toPluginItem(it, hostVersion, installedVersions)
        }

    /** 能点更新的已装插件 id：目录版本高于本机、且与当前版本兼容。 */
    fun updateIds(items: List<MarketPluginItem>): Set<String> =
        items.filter { it.hasUpdate && it.compatible }.mapTo(HashSet()) { it.plugin.id }

    /**
     * 查一遍：随包目录的结果先经 [onResult] 报一次（离线也能看到随包插件的更新），
     * 远程目录回来再报合并后的结果；远程读不到就停在随包那份，和插件市场一致。
     * 返回最后一份结果。调用方取消时随之取消，不吞取消。
     */
    suspend fun check(
        context: Context,
        onResult: (Set<String>) -> Unit = {},
    ): Set<String> {
        val hostVersion =
            com.kingzcheung.xime.plugin.core.util.VersionUtil.getHostVersionName(context).orEmpty()
        fun idsOf(index: PluginsDirectIndex): Set<String> {
            // 插件框架还没初始化（设置页先于键盘进程起来）时当没有已装插件，不抛错
            val installed = try {
                PluginManager.getAllInstallPlugins().associate { it.id to it.versionName }
            } catch (_: IllegalStateException) {
                return emptySet()
            }
            return updateIds(catalogItems(index, hostVersion, installed))
        }
        // 随包目录读不出不挡远程那份；提醒查不到就当没有，不往外抛错。
        val local = try {
            withContext(Dispatchers.IO) { XimeIndexSource.bundledPlugins(context) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            PluginsDirectIndex()
        }
        var ids = idsOf(local)
        onResult(ids)
        val remote = XimeIndexSource.remotePlugins(context) ?: return ids
        ids = idsOf(XimeIndexSource.withBundledPlugins(remote.second, local))
        onResult(ids)
        return ids
    }
}
