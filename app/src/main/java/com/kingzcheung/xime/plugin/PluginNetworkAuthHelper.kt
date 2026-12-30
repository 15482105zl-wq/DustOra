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
import com.kingzcheung.xime.ui.i18n.UiToast

/**
 * 插件联网授权引导：
 * - [ensureAuthorized]：使用前检测——插件声明/用户填了网络域名但未授权时，引导用户先授权；
 * - [onNetworkDenied]：运行时兜底——声明/用户填过但未授权被拒时记录待授权域名、Toast 提示，
 *   首次被拒自动打开这个插件的设置页（「联网」在那页），让用户当场授权；
 * - 没声明也不是用户亲手填的域名（官方、市场第三方、文件导入一律）：直接阻止，不记待授权、不跳页，
 *   提示未声明已阻止、无法授权。以前记成待授权、用户在设置页点了授权运行时照样拦，死循环。
 *   插件自己 configSet 写进配置的地址、没有来源标记的存量配置都算这一类，不祖父放行。
 *   唯一豁免是用户亲手填的接口地址（[trustsUserFilledHosts]，填本身就是同意）。
 * - 官方插件不接受自定义地址（allowCustomHosts=false）时，配置里的地址同样按未声明处理：
 *   官方声明域名已直接放行、设置页没有授权入口，记待授权或跳页只会死循环。
 */
object PluginNetworkAuthHelper {

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 市场装的和内置的插件、且声明接受自定义地址的：用户在它设置页里亲手填的接口地址直接算已授权，
     * 填完就能测试、就能用，不用再点「保存」或找授权入口——地址是用户自己填的，填本身就是同意。
     * 这只管带来源标记的用户填写地址（见 ExtensionManager.getUserFilledNetworkHosts）；
     * 插件自己声明的域名走 [trustsDeclaredHosts]，市场第三方仍要逐个授权。
     * 文件导入的非官方插件填的地址也仍要用户授权。
     */
    fun trustsUserFilledHosts(info: PluginInfo?): Boolean =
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
     * 这个域名是不是「未声明」：既不在 manifest 声明里，也不是用户亲手填的地址。
     * 未声明的直接阻止、无法授权（见 [onNetworkDenied]）；用户填的地址算已声明一类，
     * 受信任的直接放行（[trustsUserFilledHosts]），不受信任的走逐个授权。
     * 例外：官方插件不接受自定义地址时，用户填的也算未声明——设置页没有授权入口，
     * 不能记待授权、不能跳页让人白点（与未声明同一口径）。
     */
    fun isUndeclaredHost(
        info: PluginInfo?,
        host: String,
        userFilledHosts: Collection<String>,
        selectedHosts: Collection<String>,
    ): Boolean {
        if (host in (info?.declaredHosts ?: emptyList())) return false
        // 亲手填的和下拉选的都算「已声明一类」可授权；区别只在豁免：选的预设地址不豁免。
        if (host !in userFilledHosts && host !in selectedHosts) return true
        return trustsDeclaredHosts(info) && info?.allowCustomHosts != true
    }

    /**
     * 能授权的域名全集（详情页、配置页、使用前检测共用）：声明的 + 用户填的（受信任的已放行不列），
     * 待授权记录只认还在这两类里的——以前记下的未声明域名不再列出来让人白点授权。
     * 官方插件声明域名已放行、用户填的要么已放行要么无法授权，一律不列。
     */
    fun authorizableHosts(
        info: PluginInfo?,
        userFilledHosts: Collection<String>,
        pendingHosts: Collection<String>,
        selectedHosts: Collection<String>,
    ): List<String> {
        if (info == null) return emptyList()
        if (trustsDeclaredHosts(info)) {
            // 官方声明域名已放行；下拉选的预设地址不在声明里、又不豁免，仍要给授权入口，
            // 不接受自定义地址的官方插件则按未声明处理（不列，免得白点）。
            if (!info.allowCustomHosts) return emptyList()
            return selectedHosts.filter { it !in info.declaredHosts }.distinct()
        }
        val configured = if (trustsUserFilledHosts(info)) emptyList() else userFilledHosts.toList()
        val known = (info.declaredHosts + configured + selectedHosts).distinct()
        return (known + pendingHosts.filter { it in known }).distinct()
    }

    /**
     * 还有没有待授权域名（列表红标和详情页、配置页同一口径：[authorizableHosts] 里有未授权的才标）。
     * 未声明的旧待授权记录、官方插件配置里的地址都不标红标：点了也授权不了。
     * [userFilledHosts] 必须传（不给默认值，免得哪个入口漏传就和别的入口对不上）。
     */
    fun hasPendingNetwork(
        info: PluginInfo?,
        pendingHosts: Set<String>,
        authorizedHosts: Set<String>,
        userFilledHosts: Collection<String>,
        selectedHosts: Collection<String>,
    ): Boolean {
        if (info == null) return false
        return authorizableHosts(info, userFilledHosts, pendingHosts, selectedHosts)
            .any { it !in authorizedHosts }
    }

    /**
     * 联网时实际放行的「已授权」域名（纯逻辑）：用户授权过的，加上受信任的声明域名和亲手填地址。
     * 官方不接受自定义地址时与 [isUndeclaredHost]/[authorizableHosts] 同口径：
     * 以前授权过的选填地址也不放行，只认声明域名。
     */
    fun runtimeAuthorizedHosts(
        info: PluginInfo?,
        authorizedHosts: Set<String>,
        userFilledHosts: Set<String>
    ): Set<String> {
        if (trustsDeclaredHosts(info) && info?.allowCustomHosts != true) {
            return info!!.declaredHosts.toSet()
        }
        var authorized = authorizedHosts
        if (trustsDeclaredHosts(info)) authorized = authorized + info!!.declaredHosts
        return if (trustsUserFilledHosts(info)) authorized + userFilledHosts else authorized
    }

    fun runtimeAuthorizedHosts(
        context: Context,
        pluginId: String,
        info: PluginInfo?,
        userFilledHosts: Set<String>
    ): Set<String> = runtimeAuthorizedHosts(
        info, SettingsPreferences.getPluginAuthorizedHosts(context, pluginId), userFilledHosts)

    /** 使用前检测：返回 true 放行；false 表示存在未授权域名，已引导用户授权。 */
    fun ensureAuthorized(context: Context, pluginId: String): Boolean {
        val info = PluginManager.getAllInstallPlugins().firstOrNull { it.id == pluginId } ?: return true
        val userFilled = ExtensionManager.getUserFilledNetworkHosts(context, pluginId)
        val selected = ExtensionManager.getSelectedNetworkHosts(context, pluginId)
        val authorized = runtimeAuthorizedHosts(context, pluginId, info, userFilled.toSet())
        // 只看能授权的域名：未声明的旧待授权记录、官方插件配置里的地址不再挡住使用，
        // 运行时真连了按未声明直接阻止（不记待授权、不跳没有授权入口的设置页）。
        val pending = SettingsPreferences.getPluginPendingHosts(context, pluginId)
        val unauthorized = authorizableHosts(info, userFilled, pending, selected).filter { it !in authorized }
        if (unauthorized.isEmpty()) return true

        val host = unauthorized.first()
        val firstTime = SettingsPreferences.addPluginPendingHost(context, pluginId, host)
        mainHandler.post {
            UiToast.makeText(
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
        val userFilled = ExtensionManager.getUserFilledNetworkHosts(context, pluginId)
        val selected = ExtensionManager.getSelectedNetworkHosts(context, pluginId)
        if (isUndeclaredHost(info, host, userFilled, selected)) {
            // 未声明（含插件自写、存量无标记、官方不收自定义地址）：直接阻止，
            // 不记待授权、不跳设置页——授权了运行时也照样拦，不能让人白点。
            mainHandler.post {
                val name = pluginName ?: pluginId
                UiToast.makeText(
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
            UiToast.makeText(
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
