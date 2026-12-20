package com.kingzcheung.xime.ui.settings

import androidx.compose.runtime.Composable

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

/**
 * 首页「扩展管理」：AI 改写、翻译和全部插件都在这里，
 * 插件的安装、启用、卸载在「全部插件」里。AI 改写、翻译不在首页单独占行。
 */
@Composable
fun ExtensionManagementContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit) {
    SimpleSettingsScaffold("扩展管理", onBack) {
        SettingsGlassCard {
            SimpleRow("AI 改写", subtitle = "润色、改错字，点开直接设置", anchor = "AI 改写") {
                onNavigateToRoute(pluginPageRoute("com.kingzcheung.xime.plugin.ai_rewrite"))
            }
            SimpleDivider()
            SimpleRow("翻译", subtitle = "离线和在线翻译，点开直接设置", anchor = "翻译") {
                onNavigateToRoute(pluginPageRoute("com.kingzcheung.xime.plugin.translate"))
            }
            SimpleDivider()
            SimpleRow("全部插件", subtitle = "安装、启用、卸载", anchor = "全部插件") {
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
            SimpleRow("键盘", subtitle = "词库、智能联想在键盘页更多设置", anchor = "键盘") {
                onNavigateToRoute(SettingsRoutes.SimpleKeyboard)
            }
            SimpleDivider()
            SimpleRow("备份与同步", subtitle = "备份与恢复、网盘同步", anchor = "备份与同步") {
                onNavigateToRoute(SettingsRoutes.BackupSync)
            }
            SimpleDivider()
            SimpleRow("扩展管理", subtitle = "AI 改写、翻译、全部插件", anchor = "扩展管理") {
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
