package com.kingzcheung.xime.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** 一个已公开的 Android 正式版（来自 GitHub Releases，或备用线路的静态版本清单）。 */
data class AppRelease(
    val version: String,
    val tag: String,
    val pageUrl: String,
    /** 这台设备该装的安装包（同版本类型、同架构）；发布里没有时为 null，只能去发布页。 */
    val asset: AppReleaseAsset?,
    /**
     * 这一版和中间跳过的各版的发布说明（Release 正文，即 docs/<x.y.z>.md），新的在前；
     * 只收比现在装的新的版本，见 [AppUpdateCatalog.latest] 的 current。取不到时为空。
     */
    val notes: List<ReleaseNote> = emptyList(),
    /** 同架构的另一种版本：装着完整版时是轻量版，装着轻量版时是完整版；发布里没有时为 null。用户可以改下这一个。 */
    val otherEdition: AppReleaseAsset? = null,
) {
    /** 改下另一种版本（轻量版 ↔ 完整版）。 */
    fun switchEdition(): AppRelease = copy(asset = otherEdition, otherEdition = asset)
}

data class AppReleaseAsset(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String?,
    /** [url] 下不动时依次换的线路；只在有 sha256 时使用，下载后照样校验。 */
    val mirrors: List<String> = emptyList(),
)

/**
 * 不需要自己的服务器：版本信息直接取咱们 fork 的 GitHub Releases。
 * 同一个仓库里还有 Windows 版（windows-日期）和模型（models）的发布，只认 x.y.z 标签；草稿和预发布不算。
 * 不走魔搭副本（那是上游的）。GitHub API 无令牌每 IP 每小时 60 次、共享 IP 易被限流，
 * 国内直连也不稳：API 查不到时改读仓库里的静态版本清单 update/latest.json（经 jsDelivr 分发、
 * raw 直连兜底，发布流程每次发版时自动更新），见 [latestFromStatic] 与 [newestFromStatic]。
 */
object AppUpdateCatalog {
    const val RELEASES_API = "https://api.github.com/repos/15482105zl-wq/DustOra/releases?per_page=30"
    const val RELEASES_PAGE = "https://github.com/15482105zl-wq/DustOra/releases"

    /** 备用线路：仓库里的静态版本清单，经 jsDelivr 分发；GitHub API 查不到或不比已装的新时用（方案 A）。 */

    /**
     * 同一份清单的四个 jsDelivr 域名，全部只指向 DustOra 仓库。
     * 四条的缓存新旧互不一致（实测 fastly 还缓存着上一版、gcore 已是新版），
     * 绝不能第一条读到就用：必须四条全查、取版本号最大的，见 [newestFromStatic]。
     */
    val STATIC_LATEST_URLS: List<String> = listOf(
        "fastly.jsdelivr.net", "gcore.jsdelivr.net", "testingcf.jsdelivr.net", "cdn.jsdelivr.net",
    ).map { "https://$it/gh/15482105zl-wq/DustOra@main/update/latest.json" }

    /** raw 直连同一份清单：不经 jsDelivr 缓存，四条都没查到新版（或全挂）时兜底核对。 */
    const val RAW_LATEST_URL = "https://raw.githubusercontent.com/15482105zl-wq/DustOra/main/update/latest.json"

    /**
     * 静态清单全查：[urls] 四条 jsDelivr 线路并行全查（单条失败不影响其他条），取版本号最大的；
     * 单条旧缓存盖不住别条的新版。四条已查到比已装 [current] 新的就直接用，不再等 raw
     * （raw 国内常连不上，徒增超时）；四条都没查到新版或全挂时再查 [rawUrl] 兜底，
     * raw 查到新版照样触发更新。四条与 raw 全失败才抛错，调用方据此报错、绝不报「已是最新」；
     * 只要有一条成功（含全是旧版），就返回其中版本最大的，调用方按版本号判有没有更新。
     * [fetch] 是阻塞式单条请求（调用方给短超时），这里放到 IO 线程并行跑。
     */
    suspend fun newestFromStatic(
        current: String,
        urls: List<String> = STATIC_LATEST_URLS,
        rawUrl: String? = RAW_LATEST_URL,
        fetch: (String) -> AppRelease?,
    ): AppRelease {
        suspend fun attempt(url: String): Result<AppRelease> = withContext(Dispatchers.IO) {
            try {
                fetch(url)?.let { Result.success(it) }
                    ?: Result.failure(IllegalStateException("静态版本清单解析失败"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        // awaitAll 保序：同版本留排在前面的线路。
        val results = coroutineScope { urls.map { async { attempt(it) } }.awaitAll() }
        var best: AppRelease? = null
        var lastError: Throwable? = null
        fun consider(result: Result<AppRelease>) {
            result.onSuccess { release ->
                val currentBest = best
                if (currentBest == null || compareVersions(release.version, currentBest.version) > 0) {
                    best = release
                }
            }.onFailure { lastError = it }
        }
        results.forEach(::consider)
        best?.let { if (isNewer(it.version, current)) return it }
        if (rawUrl != null && rawUrl !in urls) consider(attempt(rawUrl))
        return best ?: throw (lastError as? Exception
            ?: IllegalStateException("没有可用的静态清单线路"))
    }

    fun releasesPage(): String = RELEASES_PAGE

    fun githubAssetUrl(tag: String, name: String) = "https://github.com/15482105zl-wq/DustOra/releases/download/$tag/$name"

    /** 安装包名带 -full 的是完整版（内置模型）。 */
    fun isFullEdition(asset: AppReleaseAsset): Boolean = apkName.find(asset.name)?.groupValues?.get(1) == "-full"

    /**
     * F-Droid 和用它仓库的客户端。从这些商店装的包由商店推送更新：F-Droid 收录规则不许应用绕过商店自己下载安装新版，
     * 应用里就不查也不下。
     */
    private val STORE_INSTALLERS = setOf(
        "org.fdroid.fdroid",
        "org.fdroid.basic",
        "org.fdroid.fdroid.privileged",
        "com.looker.droidify",
        "com.machiav3lli.fdroid",
    )

    fun isStoreInstaller(installer: String?): Boolean = installer in STORE_INSTALLERS

    private val androidTag = Regex("""^v?(\d+\.\d+\.\d+)$""")
    // DustOra-1.14.156-arm64-v8a.apk / DustOra-1.14.156-full-arm64-v8a.apk（1.14.72 里的完整版文件名是 1.14.73）。
    private val apkName = Regex("""^DustOra-\d+(?:\.\d+)*(-full)?-(.+)\.apk$""")
    private val json = Json { ignoreUnknownKeys = true }

    fun parseVersion(text: String): List<Int> =
        Regex("""^v?(\d+(?:\.\d+)*)""").find(text.trim())?.groupValues?.get(1)
            ?.split('.')?.map { it.toIntOrNull() ?: 0 } ?: emptyList()

    fun compareVersions(a: String, b: String): Int {
        val x = parseVersion(a)
        val y = parseVersion(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val diff = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }

    fun isNewer(candidate: String, current: String): Boolean =
        parseVersion(candidate).isNotEmpty() && compareVersions(candidate, current) > 0

    /**
     * 先查的那条线路（GitHub API 或静态清单，两条都只指 DustOra 仓库）给的最新版不比装着的新时，
     * 还要再查另一条：静态清单只在发版后同步，同步晚了或漏了不能就报「已是最新」。两边都查到时取版本大的。
     */
    fun needsOtherSource(found: AppRelease?, current: String): Boolean = found == null || !isNewer(found.version, current)

    /** 两边查到的里版本大的；同版本留先查的那边（它的线路对这台设备更快）。 */
    fun <T> newerOf(first: Pair<AppRelease, T>?, second: Pair<AppRelease, T>?): Pair<AppRelease, T>? = when {
        first == null -> second
        second == null -> first
        compareVersions(second.first.version, first.first.version) > 0 -> second
        else -> first
    }

    /**
     * 方案 A（boss 2026-12-18 定）：先查 [first]（GitHub API）；查成功但版本不比已装的新
     * （[needsOtherSource]）时再查 [second]（静态清单四条全查加 raw 兜底，见 [newestFromStatic]），
     * 两边取版本大的（[newerOf]）。[first] 失败时回退 [second]，静态查到新版照样触发更新；
     * 两边都失败才把 [first] 的错误抛出去，绝不拿失败当「已是最新」。
     * [first] 查到旧版、[second] 失败时留 [first] 的结果（GitHub 是源头，它说旧就是旧）；
     * [first] 查到空、[second] 又失败时无据可依，抛 [second] 的错误同样不报「已是最新」。
     * 两条线路都只指向 DustOra 仓库，不走魔搭副本（那是上游的）。
     */
    suspend fun resolveLatest(
        current: String,
        first: () -> AppRelease?,
        second: suspend () -> AppRelease?,
    ): AppRelease? {
        val firstResult = try {
            first()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return try {
                second()
            } catch (e2: CancellationException) {
                throw e2
            } catch (_: Exception) {
                throw e
            }
        }
        if (!needsOtherSource(firstResult, current)) return firstResult
        val secondResult = try {
            second()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return firstResult ?: throw e
        }
        return newerOf(firstResult?.let { it to Unit }, secondResult?.let { it to Unit })?.first
    }

    /**
     * 发布列表里版本号最大的 Android 正式版。[full] 是否完整版（内置模型），[abis] 设备支持的架构，按偏好排序；
     * 安装包按这两项挑，找不到时退到 universal，再没有就只给发布页。同架构的另一种版本放在 [AppRelease.otherEdition]，
     * 用户想换（完整版换轻量版省空间，或反过来）时可以改下它。
     * 给了 [current]（现在装的版本）时，[AppRelease.notes] 收齐比它新、到最新这一版为止的各版说明，让用户更新前先看改了什么。
     */
    fun latest(releasesJson: String, full: Boolean, abis: List<String>, current: String? = null): AppRelease? {
        val releases = json.parseToJsonElement(releasesJson) as? JsonArray ?: return null
        val parsed = releases.mapNotNull { (it as? JsonObject)?.let { release -> parseRelease(release, full, abis) } }
        val newest = parsed.maxWithOrNull { a, b -> compareVersions(a.version, b.version) } ?: return null
        if (current == null) return newest
        val notes = parsed
            .filter { isNewer(it.version, current) && compareVersions(it.version, newest.version) <= 0 }
            .flatMap { it.notes }
            .distinctBy { it.version }
            .sortedWith { a, b -> compareVersions(b.version, a.version) }
        return newest.copy(notes = notes)
    }

    /**
     * 备用线路的静态版本清单（update/latest.json）：只记最新一版，
     * 形如 {"version":"2.0.1","tag":"2.0.1","notes":"…","assets":[{"name":"DustOra-2.0.1-arm64-v8a.apk","size":1,"sha256":"…"}]}。
     * 安装包地址按 tag 与文件名拼 GitHub 下载链接，挑选规则与 [latest] 相同。
     * 清单过期（比已装的旧）时照样返回，调用方按版本号判断有没有更新。
     */
    fun latestFromStatic(staticJson: String, full: Boolean, abis: List<String>, current: String? = null): AppRelease? {
        val root = runCatching { json.parseToJsonElement(staticJson) as? JsonObject }.getOrNull() ?: return null
        val tag = root.text("tag") ?: return null
        val version = androidTag.find(tag)?.groupValues?.get(1) ?: return null
        val assets = runCatching { root["assets"]?.jsonArray }.getOrNull().orEmpty()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { asset ->
                val name = asset.text("name") ?: return@mapNotNull null
                val match = apkName.find(name) ?: return@mapNotNull null
                val sha = asset.text("sha256")?.lowercase()?.takeIf { it.isNotBlank() }
                Triple(match.groupValues[1] == "-full", match.groupValues[2],
                    AppReleaseAsset(name, githubAssetUrl(tag, name), asset.number("size") ?: 0L, sha))
            }
        fun pick(edition: Boolean): AppReleaseAsset? = (abis + "universal").firstNotNullOfOrNull { abi ->
            assets.firstOrNull { it.first == edition && it.second == abi }?.third
        }
        val note = root.text("notes")?.trim()?.takeIf { it.isNotEmpty() }
            ?.takeIf { current == null || isNewer(version, current) }
            ?.let { ReleaseNote(version, it) }
        return AppRelease(version, tag, "$RELEASES_PAGE/tag/$tag", pick(full), listOfNotNull(note), pick(!full))
    }

    private fun parseRelease(release: JsonObject, full: Boolean, abis: List<String>): AppRelease? {
        if (release.flag("draft") || release.flag("prerelease")) return null
        val tag = release.text("tag_name") ?: return null
        val version = androidTag.find(tag)?.groupValues?.get(1) ?: return null
        val page = release.text("html_url") ?: "$RELEASES_PAGE/tag/$tag"
        val assets = runCatching { release["assets"]?.jsonArray }.getOrNull().orEmpty()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { asset ->
                val name = asset.text("name") ?: return@mapNotNull null
                val match = apkName.find(name) ?: return@mapNotNull null
                val url = asset.text("browser_download_url") ?: return@mapNotNull null
                val sha = asset.text("digest")?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
                Triple(match.groupValues[1] == "-full", match.groupValues[2], AppReleaseAsset(name, url, asset.number("size") ?: 0L, sha))
            }
        fun pick(edition: Boolean): AppReleaseAsset? = (abis + "universal").firstNotNullOfOrNull { abi ->
            assets.firstOrNull { it.first == edition && it.second == abi }?.third
        }
        val note = release.text("body")?.trim()?.takeIf { it.isNotEmpty() }?.let { ReleaseNote(version, it) }
        return AppRelease(version, tag, page, pick(full), listOfNotNull(note), pick(!full))
    }

    private fun JsonObject.text(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun JsonObject.flag(key: String): Boolean =
        runCatching { this[key]?.jsonPrimitive?.booleanOrNull }.getOrNull() ?: false

    private fun JsonObject.number(key: String): Long? =
        runCatching { this[key]?.jsonPrimitive?.longOrNull }.getOrNull()

    /** 下载目录里留下的安装包名对应的版本；用来清掉已经装上的旧包。 */
    fun versionOfApk(fileName: String): String? =
        Regex("""^DustOra-(\d+(?:\.\d+)*)""").find(fileName)?.groupValues?.get(1)
}
