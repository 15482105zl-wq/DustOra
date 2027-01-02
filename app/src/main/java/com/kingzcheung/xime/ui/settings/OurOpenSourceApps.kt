package com.kingzcheung.xime.ui.settings

import android.content.Intent
import android.os.Build
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 设置首页「官方网站」上面一行的「我们的开源应用」：点开弹窗介绍同作者的
 * DustSkip、DustGo 与 DustSpeak。下载在应用内完成（带进度），下载完引导系统安装；
 * 查看源码指向各自的 GitHub 仓库。文案只写功能与开源说明，不写销售用语。
 *
 * 版本不写死：打开弹窗时向 GitHub 查最新正式版（照 DustGo 的做法），查到就下最新版；
 * 查不到明说，并退回内置的正式版兜底值，不拿旧版冒充最新版。包名与签名证书指纹钉死，
 * 下载完和复用缓存都逐项校验（大小、SHA-256、包名、版本、签名），对不上删掉重下。
 */
internal data class OurOpenSourceApp(
    val id: String,
    val name: String,
    val packageName: String,
    val paragraphs: List<String>,
    val repoUrl: String,
    /** 内置兜底正式版：查不到最新版时用，并明说未能确认最新版。 */
    val fallbackVersion: String,
    val fallbackDownloadUrl: String,
    val fallbackSizeBytes: Long,
    val fallbackSha256: String,
    /** 签名证书 SHA-256 指纹（小写十六进制）：换了签名就不认。 */
    val certSha256: Set<String>,
)

internal val OurOpenSourceApps: List<OurOpenSourceApp> = listOf(
    OurOpenSourceApp(
        id = "dustskip",
        name = "DustSkip",
        packageName = "com.dustan.skipread",
        paragraphs = listOf(
            "跳广告、通知朗读、Dust岛、来电免打扰、运营商静默（部分品牌）安卓8.0+；跳广告无障碍，来电、运营商需Shizuku，运营商需安卓13+。开源免费",
        ),
        repoUrl = "https://github.com/15482105zl-wq/DustSkip",
        fallbackVersion = "1.7.63",
        fallbackDownloadUrl = "https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.63/dustskip-v1.7.63.apk",
        fallbackSizeBytes = 5_528_642,
        fallbackSha256 = "59278bdf167b5e2b2682285380408e4ec43405fb8bef77c8d4db0d7b3f9c4853",
        certSha256 = setOf("a33024ce21dbac49fc7c23da9f1c7d1fbde188770b3bf24be6311c056fc6770e"),
    ),
    OurOpenSourceApp(
        id = "dustgo",
        name = "DustGo",
        packageName = "com.dustan.go",
        paragraphs = listOf(
            "谷歌框架助手：检测谷歌三件套缺哪个、装得对不对，引导安装并自检；华为鸿蒙有 GBox / GSpace。安卓 12 及以上。开源免费",
        ),
        repoUrl = "https://github.com/15482105zl-wq/DustGo",
        fallbackVersion = "1.0.33",
        fallbackDownloadUrl = "https://github.com/15482105zl-wq/DustGo/releases/download/v1.0.33/DustGo-v1.0.33.apk",
        fallbackSizeBytes = 1_751_304,
        fallbackSha256 = "5ea2f834003f7ff514912f6dd3f6857747218bdbf70aefa12cb90617d1da94e4",
        certSha256 = setOf("d869fc8a31bb996645310fe93855f2cb8a802254fcdf8f7b1d43ee0d44c06d49"),
    ),
    OurOpenSourceApp(
        id = "dustspeak",
        name = "DustSpeak",
        packageName = "com.dustan.speak",
        paragraphs = listOf(
            "通知朗读：来通知就念，只念勾选的应用，忙时不用看手机；记录只存本机。安卓 8.0+，需通知读取权限；与 DustSkip 朗读二选一。开源免费",
        ),
        repoUrl = "https://github.com/15482105zl-wq/DustSpeak",
        fallbackVersion = "1.0.23",
        fallbackDownloadUrl = "https://github.com/15482105zl-wq/DustSpeak/releases/download/v1.0.23/DustSpeak-1.0.23.apk",
        fallbackSizeBytes = 6_718_723,
        fallbackSha256 = "6c6347c50137ac75a3a22a0d4528a42d9ef53d822478e455946c7a4b09df3976",
        certSha256 = setOf("8526a9d3ef728d0952caf56f946a420be48e082cca55025f712a418f47c6af71"),
    ),
)

/** 这次弹窗里实际要下的那一版：动态查到的最新正式版，或查不到时的内置兜底版。 */
internal data class ResolvedOurApp(
    val app: OurOpenSourceApp,
    val version: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    /** true 是刚查到的最新正式版；false 是内置兜底（未能确认最新版，要明说）。 */
    val fromLatest: Boolean,
) {
    val apkFileName: String get() = downloadUrl.substringAfterLast('/')
}

internal fun fallbackResolved(app: OurOpenSourceApp): ResolvedOurApp = ResolvedOurApp(
    app, app.fallbackVersion, app.fallbackDownloadUrl, app.fallbackSizeBytes, app.fallbackSha256,
    fromLatest = false,
)

/** 卡底大小文字：MB 一位小数。 */
internal fun ourAppSizeText(sizeBytes: Long): String =
    if (sizeBytes <= 0) "" else String.format(java.util.Locale.US, "%.1f MB", sizeBytes / 1048576.0)

/** 正式版版本号：点分数字，不带 beta/rc 之类后缀。 */
internal fun isFormalOurAppVersion(v: String?): Boolean {
    if (v.isNullOrBlank() || v.length > 32) return false
    val parts = v.trim().split('.')
    return parts.size in 1..6 && parts.all { it.isNotEmpty() && it.length <= 9 && it.all { c -> c.isDigit() } }
}

/** 版本比较：逐段比数字，缺段按 0。 */
internal fun compareOurAppVersion(a: String, b: String): Int {
    val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
    val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val d = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
        if (d != 0) return d
    }
    return 0
}

internal fun isSha256Hex(s: String?): Boolean =
    s != null && s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

/**
 * 解析 GitHub releases/latest：只要正式版（非草稿、非预发布）、不比兜底旧、
 * 资产名带应用 id 与版本号且不是测试包、大小为正、带 sha256 摘要、
 * 下载地址正好是本仓库该标签下该资产。任何一项对不上返回 null，调用方退回兜底并明说。
 */
/** 文件名里版本号整段匹配：v1.7.2 不能匹配到 1.7.23 的包（子串匹配会误认）。 */
internal fun ourAppNameHasVersion(name: String, version: String): Boolean {
    val tokens = name.lowercase().split('-', '_', '.', ' ')
    val want = version.lowercase().split('.')
    if (want.isEmpty() || tokens.size < want.size) return false
    for (i in 0..tokens.size - want.size) {
        val first = tokens[i].removePrefix("v")
        if (first != want[0]) continue
        if ((1 until want.size).all { tokens[i + it] == want[it] }) return true
    }
    return false
}

/** 文件名带的架构（没有架构标记返回 null，按通用包算）。 */
internal fun ourAppNameArch(name: String): String? {
    val lower = name.lowercase()
    return listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "arm64", "armv7")
        .firstOrNull { arch ->
            Regex("(^|[-_.])" + Regex.escape(arch) + "([-_.]|$)").containsMatchIn(lower)
        }?.let { if (it == "arm64") "arm64-v8a" else if (it == "armv7") "armeabi-v7a" else it }
}

internal fun parseOurAppLatest(
    app: OurOpenSourceApp,
    json: String,
    preferredAbis: List<String> = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86"),
): ResolvedOurApp? = try {
    val o = JSONObject(json)
    if (o.optBoolean("draft") || o.optBoolean("prerelease")) null
    else {
        val tag = o.optString("tag_name").trim()
        val version = tag.removePrefix("v").trim()
        val assets = o.optJSONArray("assets")
        if (!isFormalOurAppVersion(version) ||
            compareOurAppVersion(version, app.fallbackVersion) < 0 || assets == null) null
        else {
            val candidates = mutableListOf<ResolvedOurApp>()
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name")
                val lower = name.lowercase()
                if (!lower.endsWith(".apk")) continue
                if (Regex("(^|[-_.])(test|debug|beta|rc|alpha|preview|snapshot|plugin|dev)\\d*([-_.]|$)")
                        .containsMatchIn(lower)) continue
                // 应用 id 与版本号都整段匹配，不用子串（v1.7.2 不能认成 1.7.23 的包）。
                val tokens = lower.split('-', '_', '.', ' ')
                if (app.id !in tokens || !ourAppNameHasVersion(name, version)) continue
                val size = a.optLong("size")
                val sha = a.optString("digest").removePrefix("sha256:").trim().lowercase()
                val url = a.optString("browser_download_url")
                if (size <= 0 || size > 512L * 1024 * 1024 || !isSha256Hex(sha)) continue
                if (url != app.repoUrl + "/releases/download/" + tag + "/" + name) continue
                candidates += ResolvedOurApp(app, version, url, size, sha, fromLatest = true)
            }
            // 多个变体选对架构：优先本机架构，其次通用包；选不出（架构都不对/同档多个）退回内置版。
            val ranked = candidates.mapNotNull { candidate ->
                val arch = ourAppNameArch(candidate.apkFileName)
                val rank = when {
                    arch == null -> preferredAbis.size
                    arch in preferredAbis -> preferredAbis.indexOf(arch)
                    else -> return@mapNotNull null
                }
                rank to candidate
            }
            val bestRank = ranked.minOfOrNull { it.first }
            val best = ranked.filter { it.first == bestRank }.map { it.second }.distinctBy { it.apkFileName }
            if (best.size == 1) best[0] else null
        }
    }
} catch (e: Exception) { null }

/** 向 GitHub 查最新正式版；查不到返回 null（调用方退回兜底并明说）。 */
internal suspend fun fetchOurAppLatest(app: OurOpenSourceApp): ResolvedOurApp? =
    withContext(Dispatchers.IO) {
        val api = "https://api.github.com/repos/" +
            app.repoUrl.removePrefix("https://github.com/") + "/releases/latest"
        val connection = URL(api).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("User-Agent", "DustOra")
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
            val json = connection.inputStream.bufferedReader().use { it.readText() }
            // 按本机架构选变体，不用默认顺序（x86 设备别下到 arm 包）。
            parseOurAppLatest(app, json, Build.SUPPORTED_ABIS.toList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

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
            "不完整" in detail || "校验" in detail -> "下载的安装包不完整或校验不通过，请重试"
            detail.isNotBlank() -> "下载失败：$detail，请重试"
            else -> "下载失败，请重试"
        }
    }
    else -> "下载失败，请重试"
}

/** 下载目录：缓存里单独一处，FileProvider 路径表里有对应条目，安装时能授权给系统安装程序。 */
internal fun ourAppDownloadDir(context: android.content.Context): File =
    File(context.cacheDir, "our_open_source_apps").apply { mkdirs() }

internal fun ourAppApkFile(context: android.content.Context, resolved: ResolvedOurApp): File =
    File(ourAppDownloadDir(context), resolved.apkFileName)

internal fun sha256HexOf(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** 包名、版本、签名指纹都对才算这个应用的正式包（纯逻辑，便于单测）。 */
internal fun verifyOurAppArchive(
    resolved: ResolvedOurApp,
    archivePackage: String?,
    archiveVersion: String?,
    certSha256: Collection<String>,
): Boolean =
    archivePackage == resolved.app.packageName &&
        archiveVersion == resolved.version &&
        certSha256.isNotEmpty() &&
        certSha256.all { it.lowercase() in resolved.app.certSha256 }

/** 校验本机安装包文件：大小、SHA-256、包名、版本、签名全对才 true。 */
internal fun verifyOurAppFile(context: android.content.Context, resolved: ResolvedOurApp, file: File): Boolean =
    // 快速关开弹窗时缓存文件可能正被删/被写，校验抛异常只算没通过，不许闪退。
    try {
        if (!file.isFile || file.length() != resolved.sizeBytes) false
        else if (!sha256HexOf(file).equals(resolved.sha256, ignoreCase = true)) false
        else {
            val archive = context.packageManager.getPackageArchiveInfo(
                file.path, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            if (archive == null) false
            else {
                val certs = archive.signingInfo?.apkContentsSigners?.map { signer ->
                    MessageDigest.getInstance("SHA-256").digest(signer.toByteArray())
                        .joinToString("") { "%02x".format(it) }
                } ?: emptyList()
                verifyOurAppArchive(resolved, archive.packageName, archive.versionName, certs)
            }
        }
    } catch (e: Exception) {
        false
    }

/**
 * 清理下载目录：删掉残留 .part 和不是当前要下版本的老安装包；
 * [keepNames] 是当前几款应用要下的文件名，正在下载的 .part 由调用方排除在外（弹窗打开时还没开始下）。
 */
internal fun cleanupOurAppDir(
    dir: File,
    keepNames: Set<String>,
    activeIds: Set<String> = synchronized(activeOurAppDownloads) { activeOurAppDownloads.toSet() },
) {
    dir.listFiles()?.forEach { file ->
        if (!file.isFile) return@forEach
        // 正在下载的 .part 不许删：快速关开弹窗时上一轮下载可能还在写。
        val downloading = file.name.endsWith(".part") &&
            activeIds.any { id -> file.name.lowercase().contains(id.lowercase()) }
        if (downloading) return@forEach
        if (file.name.endsWith(".part") || (file.name.endsWith(".apk") && file.name !in keepNames)) {
            file.delete()
        }
    }
}

/** 同一款应用同时只许一个下载在写 .part（重复点、重组都不许开第二个写者）。 */
private val activeOurAppDownloads = mutableSetOf<String>()

internal fun tryClaimOurAppDownload(id: String): Boolean =
    synchronized(activeOurAppDownloads) { activeOurAppDownloads.add(id) }

internal fun releaseOurAppDownload(id: String) {
    synchronized(activeOurAppDownloads) { activeOurAppDownloads.remove(id) }
}

/** 正在下载的连接：取消时立即 disconnect。invokeOnCompletion 要等协程结束才触发，
 *  读阻塞时协程结束不了，取消等于没取消，所以取消入口直接断这里登记的连接。 */
private val activeOurAppConnections = mutableMapOf<String, HttpURLConnection>()

/**
 * 下载抛错时按什么算（纯判定）：用户已取消时，disconnect 打断阻塞读抛的是 IOException，
 * 不是真失败，按取消算；没取消的真失败原样抛，照常显示下载失败。
 */
internal fun ourAppDownloadError(error: Throwable, cancelled: Boolean): Throwable =
    if (cancelled && error !is CancellationException) CancellationException("下载已取消") else error

internal fun disconnectOurAppDownload(id: String) {
    val connection = synchronized(activeOurAppConnections) { activeOurAppConnections[id] }
    runCatching { connection?.disconnect() }
}

/**
 * 应用内下载正式包：先写 .part，大小、SHA-256、包名、版本、签名全校验过
 * 才改名成正式文件；取消时断开连接、删掉 .part，进度回调不再把状态改回下载中；
 * 中途失败删掉半截文件，不留坏包。
 */
internal suspend fun downloadOurApp(
    context: android.content.Context,
    resolved: ResolvedOurApp,
    // 进度回调在 IO 线程被调：做成挂起函数，调用方切回主线程再改界面状态，
    // 顺序也保得住（不会下载完了迟到的进度又把状态改回下载中）。
    onProgress: suspend (downloaded: Long, total: Long) -> Unit,
): File = withContext(Dispatchers.IO) {
    if (!tryClaimOurAppDownload(resolved.app.id)) throw IOException("正在下载，请稍候")
    val job = currentCoroutineContext()[Job]
    val target = ourAppApkFile(context, resolved)
    val part = File(target.parentFile, target.name + ".part")
    try {
        val connection = URL(resolved.downloadUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 30_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "DustOra")
        // 登记连接，取消入口立即 disconnect（见 disconnectOurAppDownload）。
        synchronized(activeOurAppConnections) { activeOurAppConnections[resolved.app.id] = connection }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("服务器返回 ${connection.responseCode}")
            }
            if (connection.contentLengthLong > resolved.sizeBytes) {
                throw IOException("下载内容超过应有大小，已中止")
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: resolved.sizeBytes
            var downloaded = 0L
            var lastReported = -1L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        // 写入上限就是应有大小：超过立刻中止，不让坏源把存储写满。
                        if (downloaded + read > resolved.sizeBytes) {
                            throw IOException("下载内容超过应有大小，已中止")
                        }
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (downloaded - lastReported >= 64 * 1024 || downloaded == total) {
                            lastReported = downloaded
                            if (job?.isActive != false) onProgress(downloaded, total)
                        }
                    }
                }
            }
        } finally {
            synchronized(activeOurAppConnections) {
                if (activeOurAppConnections[resolved.app.id] === connection) {
                    activeOurAppConnections.remove(resolved.app.id)
                }
            }
            connection.disconnect()
        }
        ensureActive()
        if (!verifyOurAppFile(context, resolved, part)) throw IOException("安装包校验不通过")
        target.delete()
        if (!part.renameTo(target)) throw IOException("保存安装包失败")
        target
    } catch (error: Throwable) {
        part.delete()
        // 取消时 disconnect 抛的 IOException 按取消算，不显示成下载失败；真失败原样。
        throw ourAppDownloadError(error, cancelled = job?.isActive == false)
    } finally {
        releaseOurAppDownload(resolved.app.id)
    }
}

@Composable
internal fun OurOpenSourceAppsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val states = remember { mutableStateMapOf<String, OurAppDownloadState>() }
    val resolvedApps = remember { mutableStateMapOf<String, ResolvedOurApp>() }
    val jobs = remember { mutableMapOf<String, Job>() }
    var installHintFor by remember { mutableStateOf<String?>(null) }

    // 关弹窗取消所有下载：断开连接、删 .part，不在后台偷偷下完。
    DisposableEffect(Unit) {
        onDispose { jobs.values.forEach { it.cancel() }; OurOpenSourceApps.forEach { disconnectOurAppDownload(it.id) } }
    }

    // 打开弹窗先查最新正式版；查不到明说并退回内置兜底版。
    // 定下版本后清理老安装包与残留 .part；缓存包校验全过才直接给「安装」，不过删掉重下。
    LaunchedEffect(Unit) {
        val resolvedList = OurOpenSourceApps.map { app ->
            (fetchOurAppLatest(app) ?: fallbackResolved(app)).also { resolvedApps[app.id] = it }
        }
        // 清理/校验在 IO 线程，界面状态回主线程再写。
        val readyIds = withContext(Dispatchers.IO) {
            // 快速关开弹窗时清理/校验可能撞上正在写的文件，异常只算没缓存，不许闪退。
            runCatching {
                cleanupOurAppDir(ourAppDownloadDir(context), resolvedList.map { it.apkFileName }.toSet())
                resolvedList.mapNotNull { resolved ->
                    val file = ourAppApkFile(context, resolved)
                    when {
                        !file.isFile -> null
                        verifyOurAppFile(context, resolved, file) -> resolved.app.id
                        else -> { file.delete(); null }
                    }
                }
            }.getOrDefault(emptyList())
        }
        readyIds.forEach { states[it] = OurAppDownloadState.Ready }
    }

    fun startDownload(resolved: ResolvedOurApp) {
        if (jobs[resolved.app.id]?.isActive == true) return
        installHintFor = null
        states[resolved.app.id] = OurAppDownloadState.Downloading(0, resolved.sizeBytes)
        jobs[resolved.app.id] = scope.launch {
            try {
                downloadOurApp(context, resolved) { downloaded, total ->
                    // 回调在 IO 线程：切回主线程再改界面状态。
                    withContext(Dispatchers.Main) {
                        if (jobs[resolved.app.id]?.isActive == true) {
                            states[resolved.app.id] = OurAppDownloadState.Downloading(downloaded, total)
                        }
                    }
                }
                states[resolved.app.id] = OurAppDownloadState.Ready
            } catch (error: CancellationException) {
                states[resolved.app.id] = OurAppDownloadState.Idle
                throw error
            } catch (error: Throwable) {
                states[resolved.app.id] = OurAppDownloadState.Failed(ourAppDownloadFailureMessage(error))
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
                OurOpenSourceApps.forEachIndexed { index, app ->
                    val resolved = resolvedApps[app.id]
                    if (index > 0) Spacer(Modifier.height(12.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                    Column(Modifier.padding(16.dp)) {
                    Text(
                        app.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (resolved != null && !resolved.fromLatest) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "未能确认最新版，以下为内置的正式版 ${resolved.version}，可下载安装。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("our-app-fallback:${app.name}"),
                        )
                    }
                    app.paragraphs.forEach { paragraph ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            paragraph,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val state = states[app.id] ?: OurAppDownloadState.Idle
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
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (resolved == null) "正在确认最新版…"
                            else "${resolved.version} · ${ourAppSizeText(resolved.sizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).testTag("our-app-meta:${app.name}"),
                        )
                        when (state) {
                            is OurAppDownloadState.Downloading -> TextButton(
                                onClick = { jobs[app.id]?.cancel(); disconnectOurAppDownload(app.id) },
                                modifier = Modifier.testTag("our-app-cancel:${app.name}"),
                            ) { Text("取消下载") }
                            is OurAppDownloadState.Ready -> Button(
                                onClick = {
                                    // 安装走应用更新同一套：没允许「安装未知应用」先打开那一页，
                                    // 允许后回来再点；允许了经 FileProvider 交给系统安装程序。
                                    if (resolved != null) {
                                        val started = AppUpdater.install(context, ourAppApkFile(context, resolved))
                                        installHintFor = if (started) null else app.name
                                    }
                                },
                                modifier = Modifier.testTag("our-app-install:${app.name}"),
                            ) { Text("安装") }
                            is OurAppDownloadState.Failed -> Button(
                                onClick = { resolved?.let { startDownload(it) } },
                                enabled = resolved != null,
                                modifier = Modifier.testTag("our-app-retry:${app.name}"),
                            ) { Text("重试下载") }
                            OurAppDownloadState.Idle -> Button(
                                onClick = { resolved?.let { startDownload(it) } },
                                enabled = resolved != null,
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
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
