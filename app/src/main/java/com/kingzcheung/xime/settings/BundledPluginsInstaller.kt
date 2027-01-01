package com.kingzcheung.xime.settings

import android.content.Context
import android.util.Log
import com.kingzcheung.xime.plugin.core.runtime.PluginManager

/**
 * 随包预装插件（正式版）：装好就有，不用再去市场里点。
 * 仿内置 Windows 剪贴板同步的 (b) 通道：启动时从随包插件市场目录（assets/plugin-market/）
 * 经 [XimeIndexSource.installMarketPlugin] 装上并启用，不联网。
 * 只预装 translate（tool 类，装完自动启用）。
 * caption、contacts 跟上游一样不再内置预装（boss 令，并进 2.0.68）：
 * 已经装了的用户保留、不自动卸载（随包升级照旧，见 XimeIndexSource.updateBundledPlugins）；
 * 没装的入口不出现，想用的人去插件市场手动安装（字幕也可在按设备推荐配置里自己选用时装）。
 * Windows 剪贴板同步 2.0.27 起不再内置预装（已装保留），不在这里装。
 * 不含 japanese（会留半复活尾巴，见插件预装机制调查 §3），不含 ai-reply（已删）。
 * 不含 ai-rewrite（2026-12-13 起不再预装，也不随包；插件市场里仍可手动安装，
 * 已经装了的用户不受影响、不自动卸载）。
 * 每个插件只装一次（成功才记旗标）：用户后来自己卸载的，不再强行装回来；
 * 装失败的不记旗标，下次启动再试。
 */
object BundledPluginsInstaller {
    private const val TAG = "BundledPlugins"
    private const val PREFS = "bundled_plugins"

    internal val PREINSTALLED = listOf(
        "com.kingzcheung.xime.plugin.translate",
    )

    suspend fun installPreinstalled(context: Context) {
        val app = context.applicationContext ?: context
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bundled = runCatching { XimeIndexSource.bundledPlugins(app) }.getOrNull() ?: return
        for (pluginId in PREINSTALLED) {
            if (prefs.getBoolean("installed:$pluginId", false)) continue
            val version = bundled.plugins.firstOrNull { it.id == pluginId }?.resolvedVersion()
            if (version == null) {
                Log.w(TAG, "随包目录里没有 $pluginId，跳过预装")
                continue
            }
            val ok = runCatching {
                if (PluginManager.getAllInstallPlugins().none { it.id == pluginId }) {
                    XimeIndexSource.installMarketPlugin(app, pluginId, version)
                }
                // 市场第一次装 tool 类会自动启用；以前装过又停用的，这里是预装，打开。
                if (!SettingsPreferences.isPluginEnabled(app, pluginId)) {
                    SettingsPreferences.setPluginEnabled(app, pluginId, true)
                }
            }.onFailure { Log.e(TAG, "预装插件 $pluginId 失败", it) }.isSuccess
            if (ok) prefs.edit().putBoolean("installed:$pluginId", true).apply()
        }
    }
}
