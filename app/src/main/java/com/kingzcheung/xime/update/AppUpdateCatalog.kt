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
    /** jsDelivr 分块备用包（见 [MirrorManifest]）；有它时下载先走分块，失败再换 [url]。 */
    val mirror: MirrorManifest? = null,
)

/** 备用包的一块：[ref] 是这一块所在分片提交的完整 SHA，[name] 是分片里的路径，[sizeBytes] 与 [sha256] 逐块校验。 */
data class MirrorChunk(val name: String, val sizeBytes: Long, val sha256: String, val ref: String)

/**
 * 备用包分块清单（latest.json 的 assets[].mirror，旧版应用不认这个字段、解析时忽略）。
 * 安装包 86MB 超过 jsDelivr 对 GitHub 单文件 20MB 的上限，发版时切成每块
 * [chunkSize]（8MiB）；jsDelivr 对 GitHub 按提交 SHA 取的「包」还有 50MB 上限
 * （2.0.39 实测：整包放一个提交，部分域名回 403 Package size exceeded），
 * 所以分块再按每片至多 5 块（40MiB）分到几个独立孤儿分支 update-mirror-N
 * （每版强推覆盖只留当前版，main 历史不膨胀），每块记自己分片提交的完整 SHA：
 * jsDelivr 按 SHA 取文件不吃分支缓存，路径里再带版本号，双保险不拿旧块。
 * 应用逐块下、逐块验大小和 SHA-256、拼回整包再验整包 SHA-256，对不上就换
 * GitHub 直链。2.0.39 的旧清单把 ref 放在 mirror 顶层，解析时兼容（见 parseMirror）；
 * 新清单不写顶层 ref，2.0.39 及更旧的应用解析不出分块、直接走 GitHub 直链，不会下坏包。
 */
data class MirrorManifest(
    val chunkSize: Long,
    val chunks: List<MirrorChunk>,
) {
    /** 第 [index] 块在四个 jsDelivr 域名上的地址（轮换起点由调用方定）；[timestamp] 绕缓存。 */
    fun chunkUrls(index: Int, timestamp: Long): List<String> =
        AppUpdateCatalog.JSDELIVR_HOSTS.map {
            "https://$it/gh/15482105zl-wq/DustOra@${chunks[index].ref}/${chunks[index].name}?t=$timestamp"
        }
}

/**
 * 不需要自己的服务器：版本信息直接取咱们 fork 的 GitHub Releases。
 * 同一个仓库里还有 Windows 版（windows-日期）和模型（models）的发布，只认 x.y.z 标签；草稿和预发布不算。
 * 不走魔搭副本（那是上游的）。GitHub API 无令牌每 IP 每小时 60 次、共享 IP 易被限流，
 * 国内直连也不稳：检查时 API 与仓库里的静态版本清单 update/latest.json（经 jsDelivr 分发、
 * raw 直连，发布流程每次发版时自动更新）多地址并行查、取版本最大的，见 [resolveLatest]。
 * 下载先走清单里的 jsDelivr 分块备用包，失败再换 GitHub 直链，见 [MirrorManifest]。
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
    /** 四个 jsDelivr 域名：静态清单与分块备用包共用，缓存新旧互不一致，查清单必须全查取最大。 */
    val JSDELIVR_HOSTS: List<String> = listOf(
        "fastly.jsdelivr.net", "gcore.jsdelivr.net", "testingcf.jsdelivr.net", "cdn.jsdelivr.net",
    )

    val STATIC_LATEST_URLS: List<String> =
        JSDELIVR_HOSTS.map { "https://$it/gh/15482105zl-wq/DustOra@main/update/latest.json" }

    /** raw 直连同一份清单：不经 jsDelivr 缓存，四条都没查到新版（或全挂）时兜底核对。 */
    const val RAW_LATEST_URL = "https://raw.githubusercontent.com/15482105zl-wq/DustOra/main/update/latest.json"

    /**
     * 静态清单全查：[urls] 四条 jsDelivr 线路与 [rawUrl] 全部并行全查（单条失败不影响
     * 其他条，调用方给每条带时间戳绕缓存），取版本号最大的，单条旧缓存盖不住别条的新版。
     * 全失败才抛错，调用方据此报错、绝不报「已是最新」；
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
        // 四条 jsDelivr 与 raw 全部并行（raw 不再等四条结果，省一轮超时）；
        // awaitAll 保序：同版本留排在前面的线路。
        val all = if (rawUrl != null && rawUrl !in urls) urls + rawUrl else urls
        val results = coroutineScope { all.map { async { attempt(it) } }.awaitAll() }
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
     * 同版本两边信息合并：静态清单那份带分块备用包、GitHub API 那份带完整说明，
     * 取版本大的；同版本时资产优先带分块清单的那份，说明取长的那份。
     */
    fun mergeReleases(a: AppRelease?, b: AppRelease?): AppRelease? = when {
        a == null -> b
        b == null -> a
        compareVersions(a.version, b.version) > 0 -> a
        compareVersions(b.version, a.version) > 0 -> b
        else -> {
            fun pickAsset(x: AppReleaseAsset?, y: AppReleaseAsset?): AppReleaseAsset? =
                listOfNotNull(x, y).firstOrNull { it.mirror != null } ?: x ?: y
            a.copy(
                asset = pickAsset(a.asset, b.asset),
                otherEdition = pickAsset(a.otherEdition, b.otherEdition),
                notes = if (b.notes.size > a.notes.size) b.notes else a.notes,
            )
        }
    }

    /**
     * 更新检查多地址并行（boss 2026-12-24 定，借 DustSkip 骨架）：GitHub Releases API 与
     * 静态清单（四条 jsDelivr 加 raw，见 [newestFromStatic]）同时查、带时间戳绕缓存，
     * 两边都回来取版本最大的（同版本合并，见 [mergeReleases]），单条旧缓存或单边失败
     * 盖不住另一边的新版；两边都失败才把 GitHub 那次的错误抛出去，绝不拿失败当「已是最新」。
     * 一边查到空、另一边失败时抛失败那边的错（无据可依不报最新）；一边有结果另一边失败就用有结果的。
     * 两条线路都只指向 DustOra 仓库，不走魔搭副本（那是上游的）。
     */
    suspend fun resolveLatest(
        current: String,
        first: () -> AppRelease?,
        second: suspend () -> AppRelease?,
    ): AppRelease? {
        val (firstResult, secondResult) = coroutineScope {
            val a = async(Dispatchers.IO) { runCatching { first() } }
            val b = async { runCatching { second() } }
            a.await() to b.await()
        }
        val firstRelease = firstResult.getOrNull()
        val secondRelease = secondResult.getOrNull()
        mergeReleases(firstRelease, secondRelease)?.let { return it }
        // 两边都没给结果：有错抛错（GitHub 的优先），都空才返回空。
        firstResult.exceptionOrNull()?.let { throw it }
        secondResult.exceptionOrNull()?.let { throw it }
        return null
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
                val size = asset.number("size") ?: 0L
                Triple(match.groupValues[1] == "-full", match.groupValues[2],
                    AppReleaseAsset(name, githubAssetUrl(tag, name), size, sha,
                        mirror = parseMirror(asset["mirror"] as? JsonObject, size)))
            }
        fun pick(edition: Boolean): AppReleaseAsset? = (abis + "universal").firstNotNullOfOrNull { abi ->
            assets.firstOrNull { it.first == edition && it.second == abi }?.third
        }
        val note = root.text("notes")?.trim()?.takeIf { it.isNotEmpty() }
            ?.takeIf { current == null || isNewer(version, current) }
            ?.let { ReleaseNote(version, it) }
        return AppRelease(version, tag, "$RELEASES_PAGE/tag/$tag", pick(full), listOfNotNull(note), pick(!full))
    }

    /**
     * 解析 assets[].mirror 分块清单；任何一处对不上（块大小合计不等于整包、单块超
     * jsDelivr 20MB 上限、路径不安全、缺哈希）就整份作废返回 null，下载回退 GitHub 直链，
     * 绝不拿半份清单拼包。旧版应用没有这个字段的解析，靠 ignoreUnknownKeys 直接忽略。
     */
    internal fun parseMirror(mirror: JsonObject?, assetSize: Long): MirrorManifest? {
        if (mirror == null || assetSize <= 0) return null
        // 旧清单（2.0.39）ref 在顶层、新清单每块自带 ref；两种都认，缺了整份作废。
        val legacyRef = mirror.text("ref")?.takeIf { it.matches(Regex("[0-9a-f]{40}")) }
        val chunkSize = mirror.number("chunkSize")?.takeIf { it in 1..20_000_000L } ?: return null
        val chunks = runCatching { mirror["chunks"]?.jsonArray }.getOrNull().orEmpty()
            .map { it as? JsonObject ?: return null }
            .map { chunk ->
                val name = chunk.text("name")?.takeIf {
                    it.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+/part-[0-9]{3}\\.bin"))
                } ?: return null
                val size = chunk.number("size")?.takeIf { it in 1..20_000_000L } ?: return null
                val sha = chunk.text("sha256")?.lowercase()
                    ?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: return null
                val ref = chunk.text("ref")?.takeIf { it.matches(Regex("[0-9a-f]{40}")) }
                    ?: legacyRef ?: return null
                MirrorChunk(name, size, sha, ref)
            }
        if (chunks.isEmpty() || chunks.sumOf { it.sizeBytes } != assetSize) return null
        if (chunks.dropLast(1).any { it.sizeBytes != chunkSize }) return null
        // 同一分片（同一 ref）的块合计超 jsDelivr GitHub 包 50MB 上限会被部分域名 403，整份作废走直链。
        if (chunks.groupBy { it.ref }.values.any { shard -> shard.sumOf { it.sizeBytes } > 50_000_000L }) return null
        return MirrorManifest(chunkSize, chunks)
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
