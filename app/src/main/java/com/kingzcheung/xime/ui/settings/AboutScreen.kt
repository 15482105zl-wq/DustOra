package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.twotone.OpenInNew
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.twotone.BugReport
import androidx.compose.material.icons.twotone.Code
import androidx.compose.material.icons.twotone.Description
import androidx.compose.material.icons.twotone.Feedback
import androidx.compose.material.icons.twotone.NewReleases
import androidx.compose.material.icons.twotone.PersonOutline
import androidx.compose.material.icons.twotone.PrivacyTip
import androidx.compose.material.icons.twotone.Storage
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.theme.MaterialLevel
import com.kingzcheung.xime.ui.theme.VisualStyles
import com.kingzcheung.xime.ui.theme.visualMaterial
import com.kingzcheung.xime.update.AppUpdateCatalog
import com.kingzcheung.xime.platform.AndroidPlatform

data class LicenseItem(
    val name: String,
    val license: String,
    val url: String
)

object AppInfo {
    val versionName: String = BuildConfig.VERSION_NAME
    val versionCode: Int = BuildConfig.VERSION_CODE
    val gitHash: String = BuildConfig.GIT_HASH
    
    val androidVersion: String = AndroidPlatform.versionLabel
    val deviceModel: String = AndroidPlatform.deviceLabel
    
    val dependencies = listOf(
        LicenseItem(
            name = "DustOra（基于 CyIME 修改）",
            license = "GPL-3.0",
            url = "https://github.com/15482105zl-wq/DustOra/blob/main/LICENSE"
        ),
        LicenseItem(
            name = "librime",
            license = "BSD-3-Clause",
            url = "https://github.com/rime/librime"
        ),
        LicenseItem(
            name = "AndroidX Core",
            license = "Apache-2.0",
            url = "https://developer.android.com/jetpack/androidx"
        ),
        LicenseItem(
            name = "Jetpack Compose",
            license = "Apache-2.0",
            url = "https://developer.android.com/jetpack/compose"
        ),
        LicenseItem(
            name = "Material Design Icons",
            license = "Apache-2.0",
            url = "https://fonts.google.com/icons"
        ),
        LicenseItem(
            name = "Kotlin",
            license = "Apache-2.0",
            url = "https://kotlinlang.org"
        ),
        LicenseItem(
            name = "Navigation Compose",
            license = "Apache-2.0",
            url = "https://developer.android.com/jetpack/compose/navigation"
        ),
        LicenseItem(
            name = "Lifecycle",
            license = "Apache-2.0",
            url = "https://developer.android.com/jetpack/androidx/releases/lifecycle"
        ),
        LicenseItem(
            name = "Boost",
            license = "BSL-1.0",
            url = "https://www.boost.org"
        ),
        LicenseItem(
            name = "OpenCC (Open Chinese Convert)",
            license = "Apache-2.0",
            url = "https://github.com/BYVoid/OpenCC"
        ),
        LicenseItem(
            name = "KaTeX",
            license = "MIT",
            url = "https://github.com/KaTeX/KaTeX"
        ),
        LicenseItem(
            name = "Xime（DustOra 基于它开发）",
            license = "GPL-3.0",
            url = "https://github.com/ximeiorg/Xime"
        ),
        LicenseItem(
            name = "ONNX Runtime",
            license = "MIT",
            url = "https://github.com/microsoft/onnxruntime"
        ),
        LicenseItem(
            name = "sherpa-onnx",
            license = "Apache-2.0",
            url = "https://github.com/k2-fsa/sherpa-onnx"
        ),
        LicenseItem(
            name = "X-ASR zh-en（GilgameshWind，高准确模式模型，sherpa-onnx 导出）",
            license = "Apache-2.0",
            url = "https://huggingface.co/GilgameshWind/X-ASR-zh-en"
        ),
        LicenseItem(
            name = "OpenCV",
            license = "Apache-2.0",
            url = "https://github.com/opencv/opencv"
        ),
        LicenseItem(
            name = "slimt（离线翻译引擎 libcytranslate）",
            license = "GPL-2.0",
            url = "https://github.com/jerinphilip/slimt"
        ),
        LicenseItem(
            name = "Sora Editor（方案文件编辑器，未修改使用）",
            license = "LGPL-2.1-or-later",
            url = "https://github.com/Rosemoe/sora-editor"
        ),
        LicenseItem(
            name = "luaj（插件脚本运行库）",
            license = "MIT",
            url = "https://github.com/luaj/luaj"
        ),
        LicenseItem(
            name = "OkHttp",
            license = "Apache-2.0",
            url = "https://github.com/square/okhttp"
        ),
        LicenseItem(
            name = "ZXing",
            license = "Apache-2.0",
            url = "https://github.com/zxing/zxing"
        ),
        LicenseItem(
            name = "AndroidX Room",
            license = "Apache-2.0",
            url = "https://developer.android.com/jetpack/androidx/releases/room"
        ),
        LicenseItem(
            name = "AndroidX CameraX",
            license = "Apache-2.0（原生代码含 BSD-3-Clause）",
            url = "https://developer.android.com/jetpack/androidx/releases/camera"
        ),
        LicenseItem(
            name = "Coil",
            license = "Apache-2.0",
            url = "https://github.com/coil-kt/coil"
        ),
        LicenseItem(
            name = "Apache Commons Compress",
            license = "Apache-2.0",
            url = "https://commons.apache.org/proper/commons-compress/"
        ),
        LicenseItem(
            name = "kotlinx.serialization / kotlinx.coroutines",
            license = "Apache-2.0",
            url = "https://github.com/Kotlin/kotlinx.serialization"
        ),
        LicenseItem(
            name = "kaml",
            license = "Apache-2.0",
            url = "https://github.com/charleskorn/kaml"
        ),
        LicenseItem(
            name = "exp4j",
            license = "Apache-2.0",
            url = "https://github.com/fasseg/exp4j"
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutContent(
    onBack: () -> Unit,
    onNavigateToPrivacy: () -> Unit,
    onNavigateToLicenses: () -> Unit,
    onNavigateToReleaseNotes: () -> Unit = {},
    onNavigateToLogViewer: () -> Unit = {},
    onNavigateToFeedback: () -> Unit = {},
    onNavigateToHandwritingCapture: () -> Unit = {},
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text("关于") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .settingsVerticalScroll()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // App 信息
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .visualMaterial(VisualStyles.current, 12.dp, level = MaterialLevel.RAISED)
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "DustOra",
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "DustOra 是一款开源 Android 输入法。拼音、九键、双拼、五笔、仓颉、注音、英文都能打；词库、手写、语音等模型都在手机上运行。轻量版首次使用语音、翻译、拍照识别、日语等功能前，需要联网下载对应的模型或词库，下载后即可离线使用。基于 Rime 引擎，遵循 GNU GPLv3 开源协议。",
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "版本 ${AppInfo.versionName} (${AppInfo.versionCode})",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "构建: ${AppInfo.gitHash}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                // 打开咱们 fork 的发布页。
                                .clickable { uriHandler.openUri(AppUpdateCatalog.releasesPage()) },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "查看最新版本",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            
            SettingsSection(title = "项目与开源") {
                AboutSettingsRow(
                    icon = Icons.TwoTone.Code,
                    title = "开源仓库",
                    subtitle = "github.com/15482105zl-wq/DustOra",
                    onClick = { uriHandler.openUri("https://github.com/15482105zl-wq/DustOra") },
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                AboutSettingsRow(
                    icon = Icons.TwoTone.BugReport,
                    title = "GitHub Issues",
                    subtitle = "公开缺陷追踪与功能建议",
                    onClick = { uriHandler.openUri("https://github.com/15482105zl-wq/DustOra/issues") },
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                AboutSettingsRow(
                    icon = Icons.TwoTone.PersonOutline,
                    title = "开发者主页",
                    subtitle = "15482105zl-wq · github.com/15482105zl-wq",
                    onClick = { uriHandler.openUri("https://github.com/15482105zl-wq") },
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }

            AppUpdateSection()

            SettingsSection(title = "更新与诊断") {
                AboutSettingsRow(
                    icon = Icons.TwoTone.NewReleases,
                    title = "更新内容",
                    subtitle = "本机内置各版本更新说明与提示开关",
                    onClick = onNavigateToReleaseNotes
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                AboutSettingsRow(
                    icon = Icons.TwoTone.Feedback,
                    title = "问题反馈",
                    subtitle = "提交 GitHub Issue 或导出脱敏诊断包",
                    onClick = onNavigateToFeedback
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                AboutSettingsRow(
                    icon = Icons.TwoTone.BugReport,
                    title = "日志查看器",
                    subtitle = "查看或导出本机运行与崩溃日志",
                    onClick = onNavigateToLogViewer
                )
            }

            SettingsSection(title = "许可与声明") {
                AboutSettingsRow(
                    icon = Icons.TwoTone.PrivacyTip,
                    title = "隐私策略",
                    subtitle = "本地处理边界、可选联网功能与数据同步说明",
                    onClick = onNavigateToPrivacy
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
                AboutSettingsRow(
                    icon = Icons.TwoTone.Description,
                    title = "开源许可证",
                    subtitle = "GNU GPLv3 及第三方开源组件许可清单",
                    onClick = onNavigateToLicenses
                )
            }
            
            // 设备信息
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .visualMaterial(VisualStyles.current, 12.dp, level = MaterialLevel.RAISED)
                            .padding(16.dp)
                    ) {
                        Text(
                            text = "设备信息",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        InfoRow(label = "系统版本", value = AppInfo.androidVersion)
                        InfoRow(label = "设备型号", value = AppInfo.deviceModel)
                    }
                }
        }
    }
}

@Composable
private fun AboutSettingsRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .settingsSearchAnchor(title)
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        if (trailing != null) {
            trailing()
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyPolicyContent(
    onBack: () -> Unit
) {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text("隐私策略") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { paddingValues ->
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier.settingsGutterScroll(listState)
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .visualMaterial(VisualStyles.current, 12.dp, level = MaterialLevel.RAISED)
                            .padding(16.dp)
                    ) {
                        Text(
                            text = "DustOra 隐私策略",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(16.dp))

                        PrivacySection(
                            title = "本地处理与存储",
                            content = "日常打字、词库、个人调频、手写识别、滑行输入与离线语音识别均在设备本地运行。设置、用户词库、短语与剪贴板历史默认仅保存在本机，备份文件仅导出至您手动选择的路径。"
                        )

                        PrivacySection(
                            title = "可选联网服务",
                            content = "网络权限仅用于以下几件事：下载离线模型与词库（目录来自上游 CyIME 仓库）、浏览与下载插件和输入方案（目录来自 DustOra 仓库）、检查与下载应用更新。除此之外，只有您主动开启的功能（如剪贴板跨设备同步）才会联网；未开启时不会外传任何输入音频或文本。"
                        )

                        PrivacySection(
                            title = "剪贴板与跨设备同步",
                            content = "剪贴板历史默认仅存于本机，密码与验证码等敏感记录按设置自动遮罩或定时清理。仅当您主动配置剪贴板同步时，数据才会在局域网配对设备间通过 TLS 加密直传，或经端到端加密后同步至您自行配置的 WebDAV 服务器，不经过任何第三方中转服务。"
                        )

                        PrivacySection(
                            title = "更新检查与下载源",
                            content = "仅当您点击「检查更新」或开启「自动检查更新」「自动更新模型」时，应用才会向发布仓库查询版本号并下载对应安装包或模型文件；GitHub 查不到时改读仓库里的静态版本清单（经 jsDelivr 分发）。查询过程不包含任何个人输入内容。"
                        )

                        PrivacySection(
                            title = "诊断反馈",
                            content = "「问题反馈」与「记录日志」仅在您手动开启时记录运行状态，按键与输入正文在落盘前即做脱敏替换；日志默认仅存于本机，只有在您主动分享诊断文件或跳转提交 GitHub Issue 时才会对外发出。日常输入原文绝不自动上传。"
                        )

                        PrivacySection(
                            title = "开源可审计",
                            content = "DustOra 基于 GNU GPLv3 协议开源，完整源代码公开于 GitHub，任何人均可通过源码核验上述本地存储与网络传输行为。"
                        )

                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "更新日期：2026年12月13日",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivacySection(title: String, content: String) {
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = content,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurface,
            lineHeight = 20.sp
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesContent(
    onBack: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text("开源许可证") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { paddingValues ->
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier.settingsGutterScroll(listState)
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(AppInfo.dependencies) { item ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            uriHandler.openUri(item.url)
                        },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .visualMaterial(VisualStyles.current, 12.dp, level = MaterialLevel.RAISED)
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.name,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = item.license,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}
@Composable
private fun AboutLinkCard(title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .visualMaterial(VisualStyles.current, 12.dp, level = MaterialLevel.RAISED)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}
