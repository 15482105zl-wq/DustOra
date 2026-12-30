package com.kingzcheung.xime.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.ui.i18n.Text
import com.kingzcheung.xime.update.AppUpdater
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置首页「官方网站」上面一行的「我们的开源应用」：点开弹窗介绍同作者的
 * DustSkip 与 DustGo。下载在应用内完成（直连最新正式包、带进度），下载完
 * 引导系统安装；查看源码指向各自的 GitHub 仓库。文案只写功能与开源说明，
 * 不写销售用语；版本号、直链与包大小只在这一处维护，升版时一起改。
 */
internal data class OurOpenSourceApp(
    val name: String,
    val version: String,
    val paragraphs: List<String>,
    val repoUrl: String,
    /** 最新正式包安装包直链，应用内下载，不跳浏览器、不跳发布页。 */
    val downloadUrl: String,
    /** 正式包字节数：下载完逐字节核对大小，对不上算下载不完整。 */
    val sizeBytes: Long,
) {
    val apkFileName: String get() = downloadUrl.substringAfterLast('/')
}

internal val OurOpenSourceApps: List<OurOpenSourceApp> = listOf(
    OurOpenSourceApp(
        name = "DustSkip",
        version = "1.7.12",
        paragraphs = listOf(
            "DustSkip 是一款安卓辅助工具，包含四项功能：自动跳过开屏广告、通知朗读、来电免打扰、运营商组件静默。四项功能各自独立开关，可按需要分别启用。",
            "自动跳过开屏广告：应用启动出现开屏广告时，自动点击跳过按钮，规则持续维护。",
            "通知朗读：收到通知时朗读通知内容，只朗读用户勾选的应用，可随时停止。",
            "来电免打扰：来电时按设定处理，减少来电打扰。",
            "运营商组件静默：支持部分品牌的运营商组件静默：vivo、OPPO、一加、realme、魅族，以及联通 SystemHelper；另支持小米两个厂商数据组件。部分机型未实机验证，华为、荣耀专属组件暂不支持。",
            "Dust 岛：通知以岛形卡片呈现的效果正在测试中，尚未进入正式版，正式版 1.7.12 不包含此功能。",
            "开源说明：源码公开于 GitHub 仓库 15482105zl-wq/DustSkip，发布版本与更新说明在仓库的 Releases 页面。",
        ),
        repoUrl = "https://github.com/15482105zl-wq/DustSkip",
        downloadUrl = "https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.12/dustskip-v1.7.12.apk",
        sizeBytes = 5_216_163,
    ),
    OurOpenSourceApp(
        name = "DustGo",
        version = "1.0.13",
        paragraphs = listOf(
            "DustGo 是谷歌框架助手，用于检测手机上谷歌服务框架、Google Play 服务与 Google Play 商店的安装情况：缺少哪一项、安装是否可用，逐项显示，并按顺序引导安装，安装完成后重新检测确认。",
            "不同品牌处理方式不同：vivo、iQOO 机型先检查系统设置中的 Google 入口，有入口时只需安装 Google Play 商店；华为机型提供 GBox 方案；其他机型按服务框架、Google Play 服务、Google Play 商店的顺序安装。",
            "应用内提供安装包下载与进度显示，并可检测谷歌服务的连通情况。",
            "开源说明：源码公开于 GitHub 仓库 15482105zl-wq/DustGo，采用 Apache-2.0 许可证，发布版本与更新说明在仓库的 Releases 页面。",
        ),
        repoUrl = "https://github.com/15482105zl-wq/DustGo",
        downloadUrl = "https://github.com/15482105zl-wq/DustGo/releases/download/v1.0.13/DustGo-v1.0.13.apk",
        sizeBytes = 1_653_000,
    ),
)

/** 一款应用在弹窗里的下载状态：没下载、下载中（带进度）、下载完可安装、失败可重试。 */
internal sealed interface OurAppDownloadState {
    data object Idle : OurAppDownloadState
    data class Downloading(val downloaded: Long, val total: Long) : OurAppDownloadState
    data object Ready : OurAppDownloadState
    data class Failed(val message: String) : OurAppDownloadState
}

/** 下载进度百分比：总量未知或为零时返回 0，不超过 100。 */
internal fun ourAppDownloadPercent(downloaded: Long, total: Long): Int =
    if (total <= 0) 0 else (downloaded * 100 / total).toInt().coerceIn(0, 100)

/** 下载失败明说原因并给出重试说法，不只报一句「失败」。 */
internal fun ourAppDownloadFailureMessage(error: Throwable): String = when (error) {
    is UnknownHostException, is SocketTimeoutException ->
        "下载失败：网络连接不上，请检查网络后重试"
    is IOException -> {
        val detail = error.message.orEmpty()
        when {
            "不完整" in detail || "校验" in detail -> "下载的安装包不完整，请重试"
            detail.isNotBlank() -> "下载失败：$detail，请重试"
            else -> "下载失败，请重试"
        }
    }
    else -> "下载失败，请重试"
}

/** 下载目录：缓存里单独一处，FileProvider 路径表里有对应条目，安装时能授权给系统安装程序。 */
internal fun ourAppDownloadDir(context: android.content.Context): File =
    File(context.cacheDir, "our_open_source_apps").apply { mkdirs() }

internal fun ourAppApkFile(context: android.content.Context, app: OurOpenSourceApp): File =
    File(ourAppDownloadDir(context), app.apkFileName)

/**
 * 应用内下载正式包：先写 .part，大小与正式包逐字节对上、且系统能认出
 * 是对应版本安装包，才改名成正式文件；中途失败删掉半截文件，不留坏包。
 */
internal suspend fun downloadOurApp(
    context: android.content.Context,
    app: OurOpenSourceApp,
    onProgress: (downloaded: Long, total: Long) -> Unit,
): File = withContext(Dispatchers.IO) {
    val target = ourAppApkFile(context, app)
    val part = File(target.parentFile, target.name + ".part")
    try {
        val connection = URL(app.downloadUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 30_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "DustOra")
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("服务器返回 ${connection.responseCode}")
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: app.sizeBytes
            var downloaded = 0L
            var lastReported = -1L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastReported >= 64 * 1024 || downloaded == total) {
                            lastReported = downloaded
                            onProgress(downloaded, total)
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (part.length() != app.sizeBytes) throw IOException("下载不完整")
        val archive = context.packageManager.getPackageArchiveInfo(part.path, 0)
        if (archive == null || archive.versionName != app.version) {
            throw IOException("安装包校验不通过")
        }
        target.delete()
        if (!part.renameTo(target)) throw IOException("保存安装包失败")
        target
    } catch (error: Throwable) {
        part.delete()
        throw error
    }
}

@Composable
internal fun OurOpenSourceAppsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val states = remember { mutableStateMapOf<String, OurAppDownloadState>() }
    val jobs = remember { mutableMapOf<String, Job>() }
    var installHintFor by remember { mutableStateOf<String?>(null) }

    // 上次已下载好的正式包还在时，直接给「安装」，不重复下载。
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            for (app in OurOpenSourceApps) {
                val file = ourAppApkFile(context, app)
                if (file.isFile && file.length() == app.sizeBytes) {
                    states[app.name] = OurAppDownloadState.Ready
                }
            }
        }
    }

    fun startDownload(app: OurOpenSourceApp) {
        installHintFor = null
        states[app.name] = OurAppDownloadState.Downloading(0, app.sizeBytes)
        jobs[app.name] = scope.launch {
            try {
                downloadOurApp(context, app) { downloaded, total ->
                    states[app.name] = OurAppDownloadState.Downloading(downloaded, total)
                }
                states[app.name] = OurAppDownloadState.Ready
            } catch (error: CancellationException) {
                states[app.name] = OurAppDownloadState.Idle
                throw error
            } catch (error: Throwable) {
                states[app.name] = OurAppDownloadState.Failed(ourAppDownloadFailureMessage(error))
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("我们的开源应用") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                    .testTag("our-open-source-apps"),
            ) {
                Text(
                    "以下应用与 DustOra 由同一作者开发维护，源码公开在 GitHub，可查看源码、发布记录与更新说明。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OurOpenSourceApps.forEachIndexed { index, app ->
                    Spacer(Modifier.height(16.dp))
                    if (index > 0) {
                        HorizontalDivider()
                        Spacer(Modifier.height(16.dp))
                    }
                    Text(
                        "${app.name} ${app.version}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    app.paragraphs.forEach { paragraph ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            paragraph,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val state = states[app.name] ?: OurAppDownloadState.Idle
                    if (state is OurAppDownloadState.Downloading) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = {
                                if (state.total > 0) state.downloaded.toFloat() / state.total else 0f
                            },
                            modifier = Modifier.fillMaxWidth()
                                .testTag("our-app-progress:${app.name}"),
                        )
                        Text(
                            "下载中 ${ourAppDownloadPercent(state.downloaded, state.total)}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state is OurAppDownloadState.Failed) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("our-app-failed:${app.name}"),
                        )
                    }
                    if (installHintFor == app.name) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "已打开「安装未知应用」设置，允许 DustOra 安装应用后，回来再点「安装」。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row {
                        when (state) {
                            is OurAppDownloadState.Downloading -> TextButton(
                                onClick = { jobs[app.name]?.cancel() },
                                modifier = Modifier.testTag("our-app-cancel:${app.name}"),
                            ) { Text("取消下载") }
                            is OurAppDownloadState.Ready -> TextButton(
                                onClick = {
                                    // 安装走应用更新同一套：没允许「安装未知应用」先打开那一页，
                                    // 允许后回来再点；允许了经 FileProvider 交给系统安装程序。
                                    val started = AppUpdater.install(context, ourAppApkFile(context, app))
                                    installHintFor = if (started) null else app.name
                                },
                                modifier = Modifier.testTag("our-app-install:${app.name}"),
                            ) { Text("安装") }
                            is OurAppDownloadState.Failed -> TextButton(
                                onClick = { startDownload(app) },
                                modifier = Modifier.testTag("our-app-retry:${app.name}"),
                            ) { Text("重试下载") }
                            OurAppDownloadState.Idle -> TextButton(
                                onClick = { startDownload(app) },
                                modifier = Modifier.testTag("our-app-download:${app.name}"),
                            ) { Text("下载") }
                        }
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(app.repoUrl)))
                                }
                            },
                            modifier = Modifier.testTag("our-app-source:${app.name}"),
                        ) { Text("查看源码") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
