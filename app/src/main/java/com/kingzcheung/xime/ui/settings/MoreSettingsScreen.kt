package com.kingzcheung.xime.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.ui.i18n.Text

/**
 * 高级设置（2.0.9）：语音、键盘、皮肤、剪贴板、词库与同步、其他六组，
 * 原地折叠，箭头上下。常用项在首页和四页里，这里放其余全部，功能不删。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedSettingsContent(onBack: () -> Unit, onNavigateToRoute: (String) -> Unit) {
    Scaffold(
        modifier = Modifier.settingsGlassBackground(),
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text("高级设置", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).settingsVerticalScroll()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(2.dp))
            AdvancedGroup("语音", subtitle = "识别方式、模型、屏蔽外放音", anchors = setOf("语音转文本", "屏蔽外放音方式", "本地模型")) {
                SimpleRow("语音转文本", subtitle = "识别方式、纠错词表、口水词都在里面", anchor = "语音转文本") {
                    onNavigateToRoute(SettingsRoutes.SpeechToText)
                }
                SimpleDivider()
                VoiceOtherAudioItem()
                SimpleDivider()
                SimpleRow("本地模型", subtitle = "下载和管理语音、手写等模型", anchor = "本地模型") {
                    onNavigateToRoute(SettingsRoutes.ModelLocal)
                }
            }
            AdvancedGroup("键盘", subtitle = "语言方案、中文英文、按键、工具栏、手写", anchors = setOf("输入模式", "中文输入", "英文输入", "按键反馈", "键盘大小", "工具栏", "手写", "实体键盘", "语言与方案")) {
                SimpleRow("语言与方案", subtitle = "拼音、双拼、五笔等输入方案，启用和排序", anchor = "语言与方案") { onNavigateToRoute("languages") }
                SimpleDivider()
                SimpleRow("输入模式", subtitle = "本地还是智能、要不要联网", anchor = "输入模式") { onNavigateToRoute(SettingsRoutes.InputMode) }
                SimpleDivider()
                SimpleRow("中文输入", subtitle = "简繁、模糊音、纠错、候选", anchor = "中文输入") { onNavigateToRoute(SettingsRoutes.ChineseInput) }
                SimpleDivider()
                SimpleRow("英文输入", subtitle = "自动空格、拼写纠正、邮箱后缀", anchor = "英文输入") { onNavigateToRoute(SettingsRoutes.EnglishInput) }
                SimpleDivider()
                SimpleRow("按键声音、振动和光效", subtitle = "按键音、振动强度、按下亮起", anchor = "按键反馈") { onNavigateToRoute(SettingsRoutes.KeyEffect) }
                SimpleDivider()
                SimpleRow("键盘尺寸与位置", subtitle = "键盘高低宽窄、单手靠边，首页高度滑条调的也是这里", anchor = "键盘大小") { onNavigateToRoute(SettingsRoutes.KeyboardResize) }
                SimpleDivider()
                SimpleRow("工具栏与菜单排列", subtitle = "键盘上方那排按钮和菜单放什么、怎么排", anchor = "工具栏") { onNavigateToRoute(SettingsRoutes.ToolbarArrange) }
                SimpleDivider()
                SimpleRow("手写", subtitle = "手写认字、笔画和速度", anchor = "手写") { onNavigateToRoute(SettingsRoutes.Handwriting) }
                SimpleDivider()
                SimpleRow("物理键盘", subtitle = "接外接键盘时的按键和布局", anchor = "实体键盘") {
                    onNavigateToRoute(SettingsRoutes.HardwareKeyboard)
                }
            }
            AdvancedGroup("皮肤", subtitle = "颜色深浅、布局、候选词", anchors = setOf("主题与外观", "布局与显示")) {
                SimpleRow("主题颜色、深浅色和玻璃", subtitle = "全部外观设置都在这一页", anchor = "主题与外观") { onNavigateToRoute(SettingsRoutes.Theme) }
                SimpleDivider()
                SimpleRow("键盘布局", subtitle = "候选词、按键与手势、底部留白都在里面", anchor = "布局与显示") {
                    onNavigateToRoute(SettingsRoutes.LayoutDisplay)
                }
            }
            AdvancedGroup("剪贴板", subtitle = "面板样子、分组、同步", anchors = setOf("剪贴板面板", "剪贴板分组", "剪贴板同步")) {
                SimpleRow("剪贴板面板", subtitle = "剪贴板打开时长什么样、怎么排", anchor = "剪贴板面板") {
                    onNavigateToRoute(SettingsRoutes.ClipboardPanel)
                }
                SimpleDivider()
                SimpleRow("剪贴板分组", subtitle = "复制记录按类分开，找起来快", anchor = "剪贴板分组") {
                    onNavigateToRoute(SettingsRoutes.ClipboardGroups)
                }
                SimpleDivider()
                SimpleRow("剪贴板同步", subtitle = "复制内容在设备之间同步", anchor = "剪贴板同步") {
                    onNavigateToRoute(SettingsRoutes.ClipboardSync)
                }
            }
            AdvancedGroup("词库与同步", subtitle = "词库、联想、备份、网盘", anchors = setOf("词库", "联想推荐", "备份与恢复", "网盘同步")) {
                SimpleRow("词库", subtitle = "自己加的词、删掉的词都在里面管", anchor = "词库") { onNavigateToRoute(SettingsRoutes.Dictionary) }
                SimpleDivider()
                SimpleRow("智能联想", subtitle = "打完一个词，候选栏猜下一个词", anchor = "联想推荐") {
                    onNavigateToRoute(SettingsRoutes.SmartPrediction)
                }
                SimpleDivider()
                SimpleRow("备份与恢复", subtitle = "把设置和词库存一份，换手机能恢复", anchor = "备份与恢复") { onNavigateToRoute(SettingsRoutes.Backup) }
                SimpleDivider()
                SimpleRow("网盘同步", subtitle = "备份自动存到网盘，多台设备共用", anchor = "网盘同步") { onNavigateToRoute(SettingsRoutes.WebDav) }
            }
            AdvancedGroup("其他", subtitle = "AI 改写、翻译、插件、界面语言、关于", anchors = setOf("AI 改写", "翻译", "扩展", "性能与省电", "其他设置", "关于")) {
                SimpleRow("AI 改写", subtitle = "润色、改错字，点开直接设置", anchor = "AI 改写") {
                    onNavigateToRoute(pluginPageRoute("com.kingzcheung.xime.plugin.ai_rewrite"))
                }
                SimpleDivider()
                SimpleRow("翻译", subtitle = "离线和在线翻译，点开直接设置", anchor = "翻译") {
                    onNavigateToRoute(pluginPageRoute("com.kingzcheung.xime.plugin.translate"))
                }
                SimpleDivider()
                SimpleRow("插件管理", subtitle = "全部插件，安装、启用、卸载", anchor = "扩展") { onNavigateToRoute(SettingsRoutes.Plugins) }
                SimpleDivider()
                SimpleRow("性能与省电", subtitle = "卡不卡、耗不耗电，在这里调", anchor = "性能与省电") {
                    onNavigateToRoute(SettingsRoutes.Performance)
                }
                SimpleDivider()
                SimpleRow("界面语言", subtitle = "设置页面显示中文还是英文", anchor = "其他设置") { onNavigateToRoute(SettingsRoutes.Other) }
                SimpleDivider()
                SimpleRow("关于", subtitle = "版本、更新和应用说明", anchor = "关于") { onNavigateToRoute(SettingsRoutes.About) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 一组：标题行点开原地展开，箭头上下。 */
@Composable
private fun AdvancedGroup(title: String, subtitle: String? = null, anchors: Set<String> = emptySet(), content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    // 搜索点开组里的某一项时自动展开这一组（2.0.10：以前折叠着，点进来什么都看不见）。
    val focusRequest = SettingsSearchFocus.request
    androidx.compose.runtime.LaunchedEffect(focusRequest) {
        if (focusRequest != null && focusRequest.keys.any { it in anchors }) open = true
    }
    SettingsGlassCard {
        Row(
            Modifier.settingsSearchAnchor("高级设置：$title").fillMaxWidth()
                .clickable { open = !open }
                .heightIn(min = 62.dp).padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag("advanced-group:$title"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (subtitle != null) Text(
                    subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (open) "收起" else "展开",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(open) { Column { content() } }
    }
}
