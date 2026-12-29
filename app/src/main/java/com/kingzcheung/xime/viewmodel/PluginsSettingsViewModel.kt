package com.kingzcheung.xime.viewmodel

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingzcheung.xime.plugin.ExtensionManager
import com.kingzcheung.xime.plugin.core.api.PluginIcon
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.settings.ImportManager
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PluginsUiState(
    val extensions: List<PluginInfo> = emptyList(),
    val icons: Map<String, PluginIcon> = emptyMap(),
    /** 有新版本、能点更新的已装插件 id（和插件市场同一套查法）。 */
    val pluginUpdateIds: Set<String> = emptySet(),
    val isLoading: Boolean = true,
    val errorMsg: String? = null
)

class PluginsSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val TAG = "PluginsSettingsViewModel"
    
    private val _uiState = MutableStateFlow(PluginsUiState())
    val uiState: StateFlow<PluginsUiState> = _uiState.asStateFlow()
    
    val loadedPlugins = PluginManager.loadedPluginsFlow

    private val _importMessage = MutableStateFlow<String?>(null)
    val importMessage: StateFlow<String?> = _importMessage.asStateFlow()

    private var updateCheckJob: kotlinx.coroutines.Job? = null

    init {
        refreshPlugins()
    }

    fun installPluginFromUri(uri: Uri) {
        viewModelScope.launch {
            val displayName = queryDisplayName(uri)
            if (displayName == null || !ImportManager.isPluginFile(displayName)) {
                _importMessage.value = "请选择有效的插件文件"
                return@launch
            }
            when (val result = ImportManager.import(context, uri)) {
                is ImportManager.ImportResult.Plugin -> {
                    PluginManager.loadEnabledPlugins()
                    refreshPlugins()
                    _importMessage.value = ImportManager.pluginInstalledMessage(
                        result.pluginInfo?.name ?: "", result.pluginInfo?.isOfficial == true, result.startedDisabled)
                }
                is ImportManager.ImportResult.Failed -> {
                    _importMessage.value = "安装失败：${result.reason}"
                }
                else -> {
                    _importMessage.value = "安装失败：未知错误"
                }
            }
        }
    }

    fun consumeImportMessage() {
        _importMessage.value = null
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "queryDisplayName failed", e)
            null
        }
    }
    
    fun refreshPlugins() {
        // 更新检查和列表加载分开跑：远程目录慢也不挡列表，查到哪份先标哪份。
        // 重查先取消旧的，免得旧结果回来盖掉更新后的状态。
        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch {
            PluginUpdateCheck.check(context) { ids ->
                _uiState.update { it.copy(pluginUpdateIds = ids) }
            }
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMsg = null) }
            
            try {
                withContext(Dispatchers.IO) {
                    PluginManager.loadEnabledPlugins()
                }
                
                val extensions = PluginManager.getAllInstallPlugins()

                // 解析每个已加载插件的图标（文字或已提取的资源文件）
                val instances = PluginManager.getAllPluginInstances()
                val icons = mutableMapOf<String, PluginIcon>()
                extensions.forEach { info ->
                    val instance = instances[info.id]
                    if (instance != null) {
                        try {
                            ExtensionManager.extractPluginIcon(context, info.id, instance, info)
                                ?.let { icons[info.id] = it }
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to resolve icon for ${info.name}", e)
                        }
                    }
                }

                _uiState.update { it.copy(
                    extensions = extensions,
                    icons = icons,
                    isLoading = false
                )}
            } catch (e: Exception) {
                Log.e(TAG, "Error loading plugins", e)
                _uiState.update { it.copy(
                    isLoading = false,
                    errorMsg = e.message
                )}
            }
        }
    }
    
    fun isPluginEnabled(pluginId: String): Boolean {
        return SettingsPreferences.isPluginEnabled(context, pluginId)
    }

    /** 插件是否兼容当前主应用版本。 */
    fun isHostCompatible(extension: PluginInfo): Boolean {
        return try {
            PluginManager.isPluginHostCompatible(extension)
        } catch (e: Exception) {
            true
        }
    }
    
    fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        SettingsPreferences.setPluginEnabled(context, pluginId, enabled)
        
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (enabled) {
                    PluginManager.launchPlugin(pluginId)
                    // 按钮放进键盘菜单，打开开关后键盘上就能找到
                    PluginManager.getAllInstallPlugins().find { it.id == pluginId }?.toolbarButtons
                        ?.let { buttons -> SettingsPreferences.restorePluginButtons(context, buttons.map { it.id }) }
                } else {
                    PluginManager.unloadPlugin(pluginId)
                }
            }
        }
    }
    
    fun uninstallPlugin(pluginId: String) {
        viewModelScope.launch {
            com.kingzcheung.xime.ui.settings.uninstallPluginCompletely(context, pluginId)
            
            _uiState.update { state ->
                state.copy(
                    extensions = state.extensions.filter { it.id != pluginId },
                    pluginUpdateIds = state.pluginUpdateIds - pluginId,
                )
            }
        }
    }
}