package com.kingzcheung.xime.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.viewmodel.PluginUpdateCheck
import kotlinx.coroutines.launch

/**
 * 高级设置层已删，原来那十项分类归位：
 * 词库、智能联想进键盘页「更多设置」；备份与恢复、网盘同步合成首页「备份与同步」；
 * AI 改写、翻译、插件管理合成首页「扩展管理」；性能与省电上首页一行；
 * 界面语言进关于页；关于点首页「版本更新」进去，不再单独占行。
 * 这里只剩两个新入口页和旧深链的落点，页面本身和已存设置都不动。
 */

/** 首页「备份与同步」：备份与恢复、网盘同步两项都在。 */
@Composable
fun BackupSyncSettingsContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit) {
    SimpleSettingsScaffold("备份与同步", onBack) {
        SettingsGlassCard {
            SimpleRow("备份与恢复", subtitle = "把设置和词库存一份，换手机能恢复", anchor = "备份与恢复") {
                onNavigateToRoute(SettingsRoutes.Backup)
            }
            SimpleDivider()
            SimpleRow("网盘同步", subtitle = "备份自动存到网盘，多台设备共用", anchor = "网盘同步") {
                onNavigateToRoute(SettingsRoutes.WebDav)
            }
        }
    }
}

/** 扩展管理里单独占行的插件：装了才显示、点进它的设置；没装不显示（去「扩展」里装）。 */
internal data class ExtensionRow(val pluginId: String, val title: String, val subtitle: String)

internal val EXTENSION_ROWS = listOf(
    ExtensionRow("com.kingzcheung.xime.plugin.ai_rewrite", "AI 改写", "润色、改错字，点开直接设置"),
    ExtensionRow("com.kingzcheung.xime.plugin.translate", "翻译", "离线和在线翻译，点开直接设置"),
    ExtensionRow("com.kingzcheung.xime.plugin.caption", "字幕", "实时字幕，点开直接设置"),
)

/** 未安装的插件不在扩展管理显示：只留已安装的那几行（AI 改写未装不显示、翻译装了显示）。 */
internal fun visibleExtensionRows(installedIds: Set<String>): List<ExtensionRow> =
    EXTENSION_ROWS.filter { it.pluginId in installedIds }

/** 扩展管理插件行副标题：有新版本时一眼看到、点了去更新；没有照旧写干什么的。 */
internal fun extensionRowSubtitle(row: ExtensionRow, updateIds: Set<String>): String =
    if (row.pluginId in updateIds) "有新版本，点击更新" else row.subtitle

/**
 * 首页「扩展管理」：「扩展」入口（方案/模型/插件三页签市场）在最上面，
 * 已安装的 AI 改写、翻译点进各自设置，「全部插件」保留（安装、启用、卸载都在里面）。
 * 未安装的插件不在这里显示，想装去「扩展」。
 */
@Composable
fun ExtensionManagementContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var installedIds by remember {
        mutableStateOf(PluginManager.getAllInstallPlugins().map { it.id }.toSet())
    }
    // 已装插件有新版本时行上直接写明（和插件市场同一套查法，不用先进市场才知道）。
    var pluginUpdateIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var updateCheckJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        installedIds = PluginManager.getAllInstallPlugins().map { it.id }.toSet()
        // 重查先取消旧的，免得旧结果回来盖掉更新后的状态。
        updateCheckJob?.cancel()
        updateCheckJob = scope.launch { PluginUpdateCheck.check(context) { pluginUpdateIds = it } }
    }
    SimpleSettingsScaffold("扩展管理", onBack) {
        SettingsGlassCard {
            SimpleRow("扩展", subtitle = "方案、模型、插件都在这里下载", anchor = "扩展") {
                onNavigateToRoute(SettingsRoutes.Market)
            }
            SimpleDivider()
            // 模型管理只做这一个页面：语音、整句、手写等模型都在这里下载和管理。
            SimpleRow("模型", subtitle = "语音、整句、手写等模型下载和管理", anchor = "模型") {
                onNavigateToRoute(SettingsRoutes.ModelLocal)
            }
            visibleExtensionRows(installedIds).forEach { row ->
                SimpleDivider()
                val hasUpdate = row.pluginId in pluginUpdateIds
                SimpleRow(
                    row.title,
                    subtitle = extensionRowSubtitle(row, pluginUpdateIds),
                    status = if (hasUpdate) "新版本" else null,
                    anchor = row.title,
                ) {
                    // 有新版本点了直接去插件市场更新；没有照旧进它自己的设置页。
                    onNavigateToRoute(
                        if (hasUpdate) SettingsRoutes.pluginMarketUpdate(row.pluginId) else pluginPageRoute(row.pluginId)
                    )
                }
            }
            SimpleDivider()
            SimpleRow(
                "全部插件",
                subtitle = if (pluginUpdateIds.isEmpty()) "安装、启用、卸载"
                    else "${pluginUpdateIds.size} 个插件有新版本，点击查看",
                status = if (pluginUpdateIds.isEmpty()) null else "新版本",
                anchor = "全部插件",
            ) {
                onNavigateToRoute(SettingsRoutes.Plugins)
            }
        }
    }
}

/**
 * 旧「高级设置 / 更多设置」深链的落点：入口已删，旧跳转不失效，
 * 落到这一页按新位置指路。正常入口在设置首页，不从这里进。
 */
@Composable
fun AdvancedSettingsContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit) {
    SimpleSettingsScaffold("设置", onBack) {
        SettingsGlassCard {
            SimpleRow("更多键盘设置", subtitle = "键盘布局、按键与手势、候选词、手写设置", anchor = "更多键盘设置") {
                onNavigateToRoute(SettingsRoutes.MoreKeyboard)
            }
            SimpleDivider()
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
            SimpleRow("版本更新", subtitle = "版本更新、界面语言、存储空间、日志与反馈", anchor = "版本更新") {
                onNavigateToRoute(SettingsRoutes.About)
            }
        }
    }
}
