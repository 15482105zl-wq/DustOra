package com.kingzcheung.xime.plugin

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.kingzcheung.xime.MainActivity
import com.kingzcheung.xime.plugin.core.model.PluginInfo
import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.model.TrustLevel
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 插件联网授权引导：
 * - [ensureAuthorized]：使用前检测——插件声明/配置了网络域名但未授权时，引导用户先授权；
 * - [onNetworkDenied]：运行时兜底——声明/配置过但未授权被拒时记录待授权域名、Toast 提示，
 *   首次被拒自动打开这个插件的设置页（「联网」在那页），让用户当场授权；
 * - 没声明也没配置的域名（官方、市场第三方、文件导入一律）：直接阻止，不记待授权、不跳页，
 *   提示未声明已阻止、无法授权。以前记成待授权、用户在设置页点了授权运行时照样拦，死循环。
 *   唯一豁免是用户亲手填的接口地址（[trustsConfiguredHosts]，填本身就是同意）。
 */
object PluginNetworkAuthHelper {

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 市场装的和内置的插件、且声明接受自定义地址的：用户在它设置页里填的接口地址直接算已授权，
     * 填完就能测试、就能用，不用再点「保存」或找授权入口——地址是用户自己填的，填本身就是同意。
     * 这只管用户填的地址；插件自己声明的域名走 [trustsDeclaredHosts]，市场第三方仍要逐个授权。
     * 文件导入的非官方插件填的地址也仍要用户授权。
     */
    fun trustsConfiguredHosts(info: PluginInfo?): Boolean =
        info != null && info.allowCustomHosts &&
            (info.source == PluginSource.REMOTE || info.trustLevel == TrustLevel.TRUSTED)

    /**
     * 只有官方插件（内置、市场里已知官方 id，见 [PluginInfo.isOfficial]）manifest 里声明的域名
     * 才算它指定的接口地址，不再逐个要用户授权，列表不标待授权红标、详情页也不列「未授权」（87）。
     * 市场里的第三方插件和文件导入的插件，声明域名都要用户逐个授权——标着「第三方」
     * 就不能免授权直接联网（92）。
     */
    fun trustsDeclaredHosts(info: PluginInfo?): Boolean =
        info?.isOfficial == true

    /**
     * 这个域名是不是「未声明」：既不在 manifest 声明里，也不是用户在配置里填的地址。
     * 未声明的直接阻止、无法授权（见 [onNetworkDenied]）；填的地址算已声明一类，
     * 受信任的直接放行（[trustsConfiguredHosts]），不受信任的走逐个授权。
     */
    fun isUndeclaredHost(info: PluginInfo?, host: String, configuredHosts: Collection<String>): Boolean =
        host !in (info?.declaredHosts ?: emptyList()) && host !in configuredHosts

    /**
     * 能授权的域名全集（详情页、配置页、使用前检测共用）：声明的 + 用户填的（受信任的已放行不列），
     * 待授权记录只认还在这两类里的——以前记下的未声明域名不再列出来让人白点授权。
     */
    fun authorizableHosts(
        info: PluginInfo?,
        configuredHosts: Collection<String>,
        pendingHosts: Collection<String>,
    ): List<String> {
        if (info == null || trustsDeclaredHosts(info)) return emptyList()
        val configured = if (trustsConfiguredHosts(info)) emptyList() else configuredHosts.toList()
        val known = (info.declaredHosts + configured).distinct()
        return (known + pendingHosts.filter { it in known }).distinct()
    }

    /** 还有没有待授权域名（列表红标和详情页共用同一口径）。未声明的旧待授权记录不标红标：点了也授权不了。 */
    fun hasPendingNetwork(
        info: PluginInfo?,
        pendingHosts: Set<String>,
        authorizedHosts: Set<String>,
        configuredHosts: Collection<String> = emptyList(),
    ): Boolean {
        if (info == null) return false
        if (trustsDeclaredHosts(info)) return false
        val authorizable = authorizableHosts(info, configuredHosts, pendingHosts)
        return authorizable.any { it !in authorizedHosts }
    }

    /** 联网时实际放行的「已授权」域名：用户授权过的，加上受信任的声明域名和配置里填的地址。 */
    fun runtimeAuthorizedHosts(
        context: Context,
        pluginId: String,
        info: PluginInfo?,
        configuredHosts: Set<String>
    ): Set<String> {
        var authorized = SettingsPreferences.getPluginAuthorizedHosts(context, pluginId)
        if (trustsDeclaredHosts(info)) authorized = authorized + info!!.declaredHosts
        return if (trustsConfiguredHosts(info)) authorized + configuredHosts else authorized
    }

    /** 使用前检测：返回 true 放行；false 表示存在未授权域名，已引导用户授权。 */
    fun ensureAuthorized(context: Context, pluginId: String): Boolean {
        val info = PluginManager.getAllInstallPlugins().firstOrNull { it.id == pluginId } ?: return true
        val configured = ExtensionManager.getConfiguredNetworkHosts(context, pluginId)
        val authorized = runtimeAuthorizedHosts(context, pluginId, info, configured.toSet())
        // 只看能授权的域名：未声明的旧待授权记录不再挡住使用（点了授权运行时照样拦，死循环）。
        val pending = if (trustsConfiguredHosts(info) || trustsDeclaredHosts(info)) emptySet()
            else SettingsPreferences.getPluginPendingHosts(context, pluginId)
        // 官方声明域名已放行，但配置里填的地址若不受信任仍要授权，使用前照样拦下引导。
        val candidates = if (trustsDeclaredHosts(info)) (info.declaredHosts + configured).distinct()
            else authorizableHosts(info, configured, pending)
        val unauthorized = candidates.filter { it !in authorized }
        if (unauthorized.isEmpty()) return true

        val host = unauthorized.first()
        val firstTime = SettingsPreferences.addPluginPendingHost(context, pluginId, host)
        mainHandler.post {
            Toast.makeText(
                context,
                "插件「${info.name}」还不能连 $host\n已打开它的设置页，在「联网」里授权后再试",
                Toast.LENGTH_LONG
            ).show()
            if (firstTime) {
                runCatching {
                    context.startActivity(MainActivity.buildPluginAuthIntent(context, pluginId))
                }
            }
        }
        return false
    }

    fun onNetworkDenied(
        context: Context,
        pluginId: String,
        pluginName: String?,
        host: String?,
        reason: String
    ) {
        if (host == null) return
        val info = PluginManager.getAllInstallPlugins().firstOrNull { it.id == pluginId }
        val configured = ExtensionManager.getConfiguredNetworkHosts(context, pluginId)
        if (isUndeclaredHost(info, host, configured)) {
            // 未声明：直接阻止，不记待授权、不跳设置页——授权了运行时也照样拦，不能让人白点。
            mainHandler.post {
                val name = pluginName ?: pluginId
                Toast.makeText(
                    context,
                    "插件「$name」想连未声明的域名 $host，已阻止；未声明的域名无法授权",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }
        val firstTime = SettingsPreferences.addPluginPendingHost(context, pluginId, host)
        mainHandler.post {
            val name = pluginName ?: pluginId
            Toast.makeText(
                context,
                "插件「$name」联网被拒绝：$reason\n在它设置页的「联网」里授权后再试",
                Toast.LENGTH_LONG
            ).show()
            if (firstTime) {
                runCatching {
                    context.startActivity(MainActivity.buildPluginAuthIntent(context, pluginId))
                }
            }
        }
    }
}