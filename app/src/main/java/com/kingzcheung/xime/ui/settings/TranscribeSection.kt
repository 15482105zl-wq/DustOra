package com.kingzcheung.xime.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Apps
import androidx.compose.material.icons.twotone.GraphicEq
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.kingzcheung.xime.transcribe.TranscribeActivity
import com.kingzcheung.xime.transcribe.TranscribePlugin
import com.kingzcheung.xime.ui.i18n.UiToast
import kotlinx.coroutines.launch

/** 录音转文字插件页内由宿主渲染的入口与桌面图标开关。 */
@Composable
internal fun TranscribePluginSection() {
    val context = LocalContext.current
    SettingsSection(title = "录音转文字") {
        SettingsItem(
            icon = Icons.TwoTone.GraphicEq,
            title = "打开录音转文字",
            subtitle = "录音或导入音频、视频，分段转成文字",
            onClick = { TranscribeActivity.open(context) },
            showArrow = true,
        )
        var icon by remember { mutableStateOf(TranscribePlugin.isLauncherIconOn(context)) }
        SettingsToggleItem(
            icon = Icons.TwoTone.Apps,
            title = "桌面显示“录音转文字”图标",
            subtitle = "在桌面添加快捷方式；关掉后，系统分享菜单里的「分享到录音转文字」也会一起消失",
            checked = icon,
            onCheckedChange = {
                TranscribePlugin.setLauncherIcon(context, it)
                // 插件未激活时图标开不起来：以系统实际状态为准，不让开关假开。
                icon = TranscribePlugin.isLauncherIconOn(context)
                if (it && !icon) {
                    UiToast.makeText(context, "录音转文字插件尚未激活，桌面图标没有开启", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}

/** 语音转文本设置页中的「录音转文字」快捷入口（已启用插件直接进入，未安装时一键启用随包能力插件）。 */
@Composable
internal fun TranscribeSettingsEntry() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf(TranscribePlugin.isActive(context)) }
    var installing by remember { mutableStateOf(false) }
    SettingsSection(title = "录音和音视频") {
        SettingsItem(
            icon = Icons.TwoTone.GraphicEq,
            title = "录音转文字",
            subtitle = when {
                installing -> "正在启用录音转文字…"
                active -> "会议、课堂边录边转，也能导入音频、视频文件。识别在本机完成、不上传录音；下载模型和读取云盘文件需要联网"
                else -> "会议、课堂边录边转，也能导入音频、视频文件。点一下启用：随包插件不在时需联网下载，首次使用还要下载初稿模型（推荐 X-ASR，下载约 136 MB、占用约 175 MB）"
            },
            onClick = {
                if (installing) return@SettingsItem
                if (active) {
                    TranscribeActivity.open(context)
                } else {
                    installing = true
                    scope.launch {
                        val installed = TranscribePlugin.install(context)
                        installing = false
                        if (installed) {
                            active = TranscribePlugin.isActive(context)
                            TranscribeActivity.open(context)
                        } else {
                            UiToast.makeText(
                                context,
                                "启用失败：随包插件不在时需要联网下载，请检查网络后重试",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            },
            showArrow = true,
        )
    }
}
