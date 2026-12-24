package com.kingzcheung.xime.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue

class AppUpdateCatalogTest {

    private fun asset(name: String, size: Long = 100, digest: String? = "sha256:ABCDEF") =
        """{"name":"$name","size":$size,"browser_download_url":"https://github.com/15482105zl-wq/DustOra/releases/download/x/$name"${digest?.let { ",\"digest\":\"$it\"" } ?: ""}}"""

    private fun release(tag: String, vararg assets: String, draft: Boolean = false, prerelease: Boolean = false) =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"html_url":"https://github.com/15482105zl-wq/DustOra/releases/tag/$tag","assets":[${assets.joinToString(",")}]}"""

    // Same mix as the real list: a draft, a Windows release, the models release and older Android releases.
    private val releases = "[" + listOf(
        release("1.15.6", asset("DustOra-1.15.6-arm64-v8a.apk"), asset("DustOra-1.15.6-full-arm64-v8a.apk"), draft = true),
        release("windows-2026.10.30", asset("CyIME-Windows-Setup-2026.10.30-258D9681.exe")),
        release("1.14.156", asset("DustOra-1.14.156-arm64-v8a.apk", 121031364), asset("DustOra-1.14.156-full-arm64-v8a.apk", 708584112)),
        release("models", asset("cyime_gloss-v12.tsv")),
        release("1.14.72", asset("DustOra-1.14.72-arm64-v8a.apk"), asset("DustOra-1.14.73-full-arm64-v8a.apk")),
        release("1.20.0", asset("DustOra-1.20.0-arm64-v8a.apk"), prerelease = true),
    ).joinToString(",") + "]"

    @Test
    fun picksNewestPublishedAndroidRelease() {
        val latest = AppUpdateCatalog.latest(releases, full = false, abis = listOf("arm64-v8a", "armeabi-v7a"))!!
        assertEquals("1.14.156", latest.version)
        assertEquals("DustOra-1.14.156-arm64-v8a.apk", latest.asset!!.name)
        assertEquals(121031364L, latest.asset!!.sizeBytes)
        assertEquals("abcdef", latest.asset!!.sha256)
        assertEquals("https://github.com/15482105zl-wq/DustOra/releases/tag/1.14.156", latest.pageUrl)
    }

    @Test
    fun fullEditionGetsFullApk() {
        val latest = AppUpdateCatalog.latest(releases, full = true, abis = listOf("arm64-v8a"))!!
        assertEquals("DustOra-1.14.156-full-arm64-v8a.apk", latest.asset!!.name)
    }

    @Test
    fun otherEditionIsOfferedForTheSameAbi() {
        // 1.15.109 的真实资产：轻量 arm64、32 位、完整 arm64。
        val list = "[" + release("1.15.109", asset("DustOra-1.15.109-arm64-v8a.apk", 78303167),
            asset("DustOra-1.15.109-armeabi-v7a.apk", 75404995), asset("DustOra-1.15.109-full-arm64-v8a.apk", 520304978)) + "]"
        val full = AppUpdateCatalog.latest(list, full = true, abis = listOf("arm64-v8a", "armeabi-v7a", "armeabi"))!!
        assertEquals("DustOra-1.15.109-full-arm64-v8a.apk", full.asset!!.name)
        assertEquals("DustOra-1.15.109-arm64-v8a.apk", full.otherEdition!!.name)
        assertTrue(AppUpdateCatalog.isFullEdition(full.asset!!))
        assertFalse(AppUpdateCatalog.isFullEdition(full.otherEdition!!))
        val switched = full.switchEdition()
        assertEquals("DustOra-1.15.109-arm64-v8a.apk", switched.asset!!.name)
        assertEquals(78303167L, switched.asset!!.sizeBytes)
        assertEquals(full, switched.switchEdition())

        val lite = AppUpdateCatalog.latest(list, full = false, abis = listOf("arm64-v8a", "armeabi-v7a", "armeabi"))!!
        assertEquals("DustOra-1.15.109-arm64-v8a.apk", lite.asset!!.name)
        assertEquals("DustOra-1.15.109-full-arm64-v8a.apk", lite.otherEdition!!.name)

        // 32 位设备：只有轻量 32 位包，没有另一种可换。
        val armv7 = AppUpdateCatalog.latest(list, full = false, abis = listOf("armeabi-v7a", "armeabi"))!!
        assertEquals("DustOra-1.15.109-armeabi-v7a.apk", armv7.asset!!.name)
        assertNull(armv7.otherEdition)
    }

    @Test
    fun noMatchingAbiLeavesOnlyThePage() {
        val latest = AppUpdateCatalog.latest(releases, full = false, abis = listOf("x86_64"))!!
        assertEquals("1.14.156", latest.version)
        assertNull(latest.asset)
    }

    @Test
    fun universalIsTheFallback() {
        val list = "[" + release("1.3.12", asset("DustOra-1.3.12-arm64-v8a.apk"), asset("DustOra-1.3.12-universal.apk")) + "]"
        assertEquals("DustOra-1.3.12-universal.apk", AppUpdateCatalog.latest(list, false, listOf("x86_64"))!!.asset!!.name)
    }

    @Test
    fun debugApksAreNotOffered() {
        val list = "[" + release("1.16.1", asset("DustOra-1.16.1-debug-arm64-v8a.apk")) + "]"
        assertNull(AppUpdateCatalog.latest(list, false, listOf("arm64-v8a"))!!.asset)
    }

    @Test
    fun missingDigestStillOffersTheApk() {
        val list = "[" + release("1.16.1", asset("DustOra-1.16.1-arm64-v8a.apk", digest = null)) + "]"
        assertNull(AppUpdateCatalog.latest(list, false, listOf("arm64-v8a"))!!.asset!!.sha256)
    }

    @Test
    fun noReleasesAtAll() {
        assertNull(AppUpdateCatalog.latest("[]", false, listOf("arm64-v8a")))
        assertNull(AppUpdateCatalog.latest("""{"message":"Not Found"}""", false, listOf("arm64-v8a")))
    }

    @Test
    fun versionsCompareNumerically() {
        assertTrue(AppUpdateCatalog.isNewer("1.14.156", "1.14.95"))
        assertTrue(AppUpdateCatalog.isNewer("1.15.0", "1.14.156"))
        assertFalse(AppUpdateCatalog.isNewer("1.14.156", "1.15.10"))
        assertFalse(AppUpdateCatalog.isNewer("1.15.10", "1.15.10"))
        assertTrue(AppUpdateCatalog.isNewer("1.15.11", "1.15.10-nightly"))
        assertFalse(AppUpdateCatalog.isNewer("models", "1.0.0"))
    }

    @Test
    fun apkFileVersion() {
        assertEquals("1.14.156", AppUpdateCatalog.versionOfApk("DustOra-1.14.156-full-arm64-v8a.apk"))
        assertEquals("1.14.156", AppUpdateCatalog.versionOfApk("DustOra-1.14.156-arm64-v8a.apk.part"))
        assertNull(AppUpdateCatalog.versionOfApk("other.apk"))
    }

    @Test
    fun fdroidInstallsAreStoreManaged() {
        assertTrue(AppUpdateCatalog.isStoreInstaller("org.fdroid.fdroid"))
        assertTrue(AppUpdateCatalog.isStoreInstaller("org.fdroid.basic"))
        assertTrue(AppUpdateCatalog.isStoreInstaller("com.looker.droidify"))
        // GitHub 包手动装、adb 装（没有安装来源）、谷歌商店：照旧在应用里检查更新。
        assertFalse(AppUpdateCatalog.isStoreInstaller(null))
        assertFalse(AppUpdateCatalog.isStoreInstaller("com.google.android.packageinstaller"))
        assertFalse(AppUpdateCatalog.isStoreInstaller("com.android.shell"))
    }

    private fun noted(tag: String, body: String?, vararg assets: String, prerelease: Boolean = false) =
        """{"tag_name":"$tag","draft":false,"prerelease":$prerelease,"html_url":"https://github.com/15482105zl-wq/DustOra/releases/tag/$tag",""" +
            (body?.let { "\"body\":${kotlinx.serialization.json.JsonPrimitive(it)}," } ?: "") +
            """"assets":[${assets.joinToString(",")}]}"""

    // 1.15.103 has no note, 1.15.104 is a prerelease, the Windows release has its own note.
    private val notedReleases = "[" + listOf(
        noted("1.15.104", "# DustOra 1.15.104\n\n- pre", asset("DustOra-1.15.104-arm64-v8a.apk"), prerelease = true),
        noted("windows-2026.11.19", "Windows note"),
        noted("1.15.102", "# DustOra 1.15.102\r\n\r\n- **九键**。修好了。\r\n", asset("DustOra-1.15.102-arm64-v8a.apk")),
        noted("1.15.103", null, asset("DustOra-1.15.103-arm64-v8a.apk")),
        noted("1.15.101", "# DustOra 1.15.101\n\n- current", asset("DustOra-1.15.101-arm64-v8a.apk")),
        noted("1.15.100", "# DustOra 1.15.100\n\n- older", asset("DustOra-1.15.100-arm64-v8a.apk")),
    ).joinToString(",") + "]"

    @Test
    fun notesCoverEverySkippedVersionNewestFirst() {
        val latest = AppUpdateCatalog.latest(notedReleases, false, listOf("arm64-v8a"), current = "1.15.100")!!
        assertEquals("1.15.103", latest.version)
        // 1.15.103 has no body; 1.15.104 is a prerelease; 1.15.100 is the installed one.
        assertEquals(listOf("1.15.102", "1.15.101"), latest.notes.map { it.version })
        assertTrue(latest.notes.first().markdown.startsWith("# DustOra 1.15.102"))
    }

    @Test
    fun notesStopAtTheInstalledVersion() {
        val latest = AppUpdateCatalog.latest(notedReleases, false, listOf("arm64-v8a"), current = "1.15.102")!!
        assertTrue(latest.notes.isEmpty())
        assertEquals("1.15.103", latest.version)
    }

    @Test
    fun manifestWithoutBodiesGivesNoNotes() {
        val latest = AppUpdateCatalog.latest(releases, false, listOf("arm64-v8a"), current = "1.14.0")!!
        assertEquals("1.14.156", latest.version)
        assertTrue(latest.notes.isEmpty())
    }

    @Test
    fun noteEntriesWithoutApksDoNotChangeTheOfferedRelease() {
        // 发布列表里也可能有只有说明、没有安装包的旧版条目。
        val manifest = "[" + listOf(
            noted("1.15.102", "# DustOra 1.15.102\n\n- new", asset("DustOra-1.15.102-arm64-v8a.apk")),
            noted("1.15.101", "# DustOra 1.15.101\n\n- mid"),
        ).joinToString(",") + "]"
        val latest = AppUpdateCatalog.latest(manifest, false, listOf("arm64-v8a"), current = "1.15.100")!!
        assertEquals("DustOra-1.15.102-arm64-v8a.apk", latest.asset!!.name)
        assertEquals(listOf("1.15.102", "1.15.101"), latest.notes.map { it.version })
        assertEquals("1.15.102", AppUpdateCatalog.latest(manifest, false, listOf("arm64-v8a"))!!.version)
    }

    // 备用线路的静态版本清单（update/latest.json，经 jsDelivr 分发）。
    private val staticLatest = """{"version":"2.0.1","tag":"2.0.1","notes":"- 修了甲\n- 修了乙","assets":[
        {"name":"DustOra-2.0.1-arm64-v8a.apk","size":194323856,"sha256":"ABCDEF"},
        {"name":"DustOra-2.0.1-full-arm64-v8a.apk","size":700000000,"sha256":"123456"}]}"""

    @Test
    fun staticManifestPicksSameEditionAndBuildsGithubUrl() {
        val lite = AppUpdateCatalog.latestFromStatic(staticLatest, full = false, abis = listOf("arm64-v8a"), current = "2.0.0")!!
        assertEquals("2.0.1", lite.version)
        assertEquals("DustOra-2.0.1-arm64-v8a.apk", lite.asset!!.name)
        assertEquals("https://github.com/15482105zl-wq/DustOra/releases/download/2.0.1/DustOra-2.0.1-arm64-v8a.apk", lite.asset!!.url)
        assertEquals(194323856L, lite.asset!!.sizeBytes)
        assertEquals("abcdef", lite.asset!!.sha256)
        assertEquals("DustOra-2.0.1-full-arm64-v8a.apk", lite.otherEdition!!.name)
        assertEquals(listOf("2.0.1"), lite.notes.map { it.version })
        val full = AppUpdateCatalog.latestFromStatic(staticLatest, full = true, abis = listOf("arm64-v8a"))!!
        assertEquals("DustOra-2.0.1-full-arm64-v8a.apk", full.asset!!.name)
    }

    @Test
    fun staticManifestStaleOrBroken() {
        // 清单比已装的旧：照样解析，调用方靠版本号判断，不误报更新，说明也不收。
        val stale = AppUpdateCatalog.latestFromStatic(staticLatest, false, listOf("arm64-v8a"), current = "2.0.2")!!
        assertFalse(AppUpdateCatalog.isNewer(stale.version, "2.0.2"))
        assertTrue(stale.notes.isEmpty())
        // 坏清单返回 null，调用方据此把原始错误抛出去。
        assertNull(AppUpdateCatalog.latestFromStatic("not json", false, listOf("arm64-v8a")))
        assertNull(AppUpdateCatalog.latestFromStatic("""{"tag":"windows-2026.10.30","assets":[]}""", false, listOf("arm64-v8a")))
        // 没有对应架构的包时只给发布页。
        val noAbi = AppUpdateCatalog.latestFromStatic(staticLatest, false, listOf("x86_64"))!!
        assertNull(noAbi.asset)
        assertEquals("https://github.com/15482105zl-wq/DustOra/releases/tag/2.0.1", noAbi.pageUrl)
    }

    /** 多地址并行取版本最大的；同版本合并，资产优先带分块清单的那份。 */
    @Test
    fun mergeReleasesPicksNewerAndMergesMirror() {
        val stale = appRelease("2.0.8")
        val fresh = appRelease("2.0.11")
        assertEquals("2.0.11", AppUpdateCatalog.mergeReleases(stale, fresh)!!.version)
        assertEquals("2.0.11", AppUpdateCatalog.mergeReleases(fresh, stale)!!.version)
        assertEquals("2.0.8", AppUpdateCatalog.mergeReleases(stale, null)!!.version)
        assertNull(AppUpdateCatalog.mergeReleases(null, null))
        val mirror = MirrorManifest(8, listOf(
            MirrorChunk("2.0.11/part-000.bin", 8, "b".repeat(64), "a".repeat(40)),
            MirrorChunk("2.0.11/part-001.bin", 2, "c".repeat(64), "a".repeat(40))))
        val fromGithub = fresh.copy(asset = AppReleaseAsset(
            "DustOra-2.0.11-arm64-v8a.apk", "https://github.com/x", 10, "d".repeat(64)))
        val fromStatic = fresh.copy(asset = fromGithub.asset!!.copy(mirror = mirror))
        val merged = AppUpdateCatalog.mergeReleases(fromGithub, fromStatic)!!
        assertEquals(mirror, merged.asset!!.mirror)
        assertEquals(mirror, AppUpdateCatalog.mergeReleases(fromStatic, fromGithub)!!.asset!!.mirror)
    }

    /** latest.json 的 mirror 分块清单：解析、逐块地址带时间戳；对不上整份作废回退直链。 */
    @Test
    fun staticManifestMirrorChunks() {
        val ref = "0123456789abcdef0123456789abcdef01234567"
        val sha = "a".repeat(64)
        fun manifest(chunks: String, size: Long = 10) =
            """{"version":"2.0.39","tag":"2.0.39","notes":"x","assets":[{"name":"DustOra-2.0.39-arm64-v8a.apk","size":$size,"sha256":"$sha","mirror":{"ref":"$ref","chunkSize":8,"chunks":[$chunks]}}]}"""
        val good = manifest(
            """{"name":"2.0.39/part-000.bin","size":8,"sha256":"${"b".repeat(64)}"},""" +
            """{"name":"2.0.39/part-001.bin","size":2,"sha256":"${"c".repeat(64)}"}""")
        val parsed = AppUpdateCatalog.latestFromStatic(good, false, listOf("arm64-v8a"))!!
        val mirror = parsed.asset!!.mirror!!
        assertEquals(ref, mirror.chunks[0].ref)
        assertEquals(2, mirror.chunks.size)
        assertEquals(
            "https://cdn.jsdelivr.net/gh/15482105zl-wq/DustOra@$ref/2.0.39/part-001.bin?t=123",
            mirror.chunkUrls(1, 123).last())
        assertEquals(4, mirror.chunkUrls(0, 123).size)
        // 新清单每块自带分片 ref（分片合计压在 jsDelivr GitHub 包 50MB 上限内）
        val ref2 = "fedcba9876543210fedcba9876543210fedcba98"
        val sharded = """{"version":"2.0.40","tag":"2.0.40","notes":"x","assets":[{"name":"DustOra-2.0.40-arm64-v8a.apk","size":10,"sha256":"$sha","mirror":{"chunkSize":8,"chunks":[{"name":"2.0.40/part-000.bin","size":8,"sha256":"${"b".repeat(64)}","ref":"$ref"},{"name":"2.0.40/part-001.bin","size":2,"sha256":"${"c".repeat(64)}","ref":"$ref2"}]}}]}"""
        val shardedMirror = AppUpdateCatalog.latestFromStatic(sharded, false,
            listOf("arm64-v8a"))!!.asset!!.mirror!!
        assertEquals(ref2, shardedMirror.chunks[1].ref)
        assertEquals(
            "https://cdn.jsdelivr.net/gh/15482105zl-wq/DustOra@$ref2/2.0.40/part-001.bin?t=123",
            shardedMirror.chunkUrls(1, 123).last())
        // 块大小合计不等于整包：作废
        assertNull(AppUpdateCatalog.latestFromStatic(
            manifest("""{"name":"2.0.39/part-000.bin","size":8,"sha256":"${"b".repeat(64)}"}"""),
            false, listOf("arm64-v8a"))!!.asset!!.mirror)
        // 单块超 jsDelivr 20MB 上限：作废
        assertNull(AppUpdateCatalog.latestFromStatic(
            manifest("""{"name":"2.0.39/part-000.bin","size":20000001,"sha256":"${"b".repeat(64)}"}""",
                size = 20000001),
            false, listOf("arm64-v8a"))!!.asset!!.mirror)
        // 路径不安全：作废
        assertNull(AppUpdateCatalog.latestFromStatic(
            manifest("""{"name":"../part-000.bin","size":10,"sha256":"${"b".repeat(64)}"}"""),
            false, listOf("arm64-v8a"))!!.asset!!.mirror)
        // 没有 mirror 字段（旧清单）：照常解析，直链下载
        assertNull(AppUpdateCatalog.latestFromStatic(staticLatest, false,
            listOf("arm64-v8a"))!!.asset!!.mirror)
    }

    private fun appRelease(version: String) =
        AppRelease(version, version, AppUpdateCatalog.RELEASES_PAGE, null)

    /** 多地址并行：API 与静态同时查取版本大的；一边失败用另一边；两边失败抛 API 的错。 */
    @Test
    fun resolveLatestSchemeA() = runBlocking {
        fun rel(v: String) = AppUpdateCatalog.latest(
            "[" + release(v, asset("DustOra-$v-arm64-v8a.apk")) + "]",
            full = false, abis = listOf("arm64-v8a"))!!
        // API 旧（不比已装新）、静态新 -> 取静态
        assertEquals("2.0.17", AppUpdateCatalog.resolveLatest("2.0.16",
            first = { rel("2.0.16") }, second = { rel("2.0.17") })!!.version)
        // API 新、静态旧 -> 并行都查，取版本大的 API
        var secondCalled = false
        assertEquals("2.0.17", AppUpdateCatalog.resolveLatest("2.0.16",
            first = { rel("2.0.17") }, second = { secondCalled = true; rel("2.0.15") })!!.version)
        assertTrue(secondCalled)
        // API 查到空、静态有新版 -> 取静态
        assertEquals("2.0.17", AppUpdateCatalog.resolveLatest("2.0.16",
            first = { null }, second = { rel("2.0.17") })!!.version)
        // API 失败、静态可用 -> 取静态
        assertEquals("2.0.17", AppUpdateCatalog.resolveLatest("2.0.16",
            first = { throw java.io.IOException("rate-limited") }, second = { rel("2.0.17") })!!.version)
        // API 旧、静态失败 -> 留 API 的结果，不报错
        assertEquals("2.0.16", AppUpdateCatalog.resolveLatest("2.0.16",
            first = { rel("2.0.16") }, second = { throw java.io.IOException("cdn down") })!!.version)
        // 两边都失败 -> 抛 API 的错
        try {
            AppUpdateCatalog.resolveLatest("2.0.16",
                first = { throw java.io.IOException("rate-limited") },
                second = { throw java.io.IOException("cdn down") })
            org.junit.Assert.fail("should throw")
        } catch (e: java.io.IOException) {
            assertEquals("rate-limited", e.message)
        }
        // API 查到空、静态也失败 -> 抛错，不拿空结果当「已是最新」
        try {
            AppUpdateCatalog.resolveLatest("2.0.16",
                first = { null },
                second = { throw java.io.IOException("cdn down") })
            org.junit.Assert.fail("should throw")
        } catch (e: java.io.IOException) {
            assertEquals("cdn down", e.message)
        }
        // 两条线路都只指向 DustOra 仓库
        assertTrue(AppUpdateCatalog.RELEASES_API.contains("15482105zl-wq/DustOra"))
        assertTrue(AppUpdateCatalog.STATIC_LATEST_URLS.all { it.contains("15482105zl-wq/DustOra") })
        assertTrue(AppUpdateCatalog.RAW_LATEST_URL.contains("15482105zl-wq/DustOra"))
    }

    @Test
    fun staticUrlsAreTheFourJsDelivrHostsPlusRaw() {
        assertEquals(listOf("fastly.jsdelivr.net", "gcore.jsdelivr.net",
            "testingcf.jsdelivr.net", "cdn.jsdelivr.net"),
            AppUpdateCatalog.STATIC_LATEST_URLS.map { java.net.URI(it).host })
        assertTrue(AppUpdateCatalog.STATIC_LATEST_URLS.all {
            it.endsWith("/gh/15482105zl-wq/DustOra@main/update/latest.json") })
        assertEquals("https://raw.githubusercontent.com/15482105zl-wq/DustOra/main/update/latest.json",
            AppUpdateCatalog.RAW_LATEST_URL)
    }

    /**
     * 旧缓存加新线路（2.0.25 实测）：fastly 还缓存着已装的 2.0.24、gcore 已是 2.0.25。
     * 四条与 raw 必须全查取最大，单条旧缓存不能判「已是最新」。
     */
    @Test
    fun staleCacheLineDoesNotHideNewerLine() = runBlocking {
        val tried = ConcurrentLinkedQueue<String>()
        val got = AppUpdateCatalog.newestFromStatic("2.0.24") { url ->
            tried += url
            when {
                "fastly" in url -> appRelease("2.0.24")
                "gcore" in url -> appRelease("2.0.25")
                "testingcf" in url -> throw java.io.IOException("HTTP 403")
                "cdn.jsdelivr" in url -> appRelease("2.0.24")
                else -> appRelease("2.0.24")
            }
        }
        assertEquals("2.0.25", got.version)
        assertTrue(AppUpdateCatalog.isNewer(got.version, "2.0.24"))
        // raw 也并行查（不串行等四条结果），旧缓存盖不住 gcore 的新版
        assertEquals((AppUpdateCatalog.STATIC_LATEST_URLS + AppUpdateCatalog.RAW_LATEST_URL).toSet(),
            tried.toSet())
    }

    /** GitHub 失败时静态新版照样触发更新：fastly 旧缓存加 gcore 新版，经 resolveLatest 取到新版。 */
    @Test
    fun githubFailureStillFindsStaticNewer() = runBlocking {
        val got = AppUpdateCatalog.resolveLatest("2.0.24",
            first = { throw java.io.IOException("rate-limited") },
            second = {
                AppUpdateCatalog.newestFromStatic("2.0.24") { url ->
                    if ("gcore" in url) appRelease("2.0.25") else appRelease("2.0.24")
                }
            })!!
        assertEquals("2.0.25", got.version)
        assertTrue(AppUpdateCatalog.isNewer(got.version, "2.0.24"))
    }

    /** 全旧：四条与 raw 都不比已装新，返回其中最大的旧版，调用方这才判「已是最新」。 */
    @Test
    fun allStaticLinesOldReturnsNewestOld() = runBlocking {
        val tried = ConcurrentLinkedQueue<String>()
        val got = AppUpdateCatalog.newestFromStatic("2.0.25") { url ->
            tried += url
            if ("fastly" in url) appRelease("2.0.23") else appRelease("2.0.24")
        }
        assertEquals("2.0.24", got.version)
        assertFalse(AppUpdateCatalog.isNewer(got.version, "2.0.25"))
        // 没查到新版必须查 raw 兜底核对，不能只凭 jsDelivr 缓存判最新
        assertEquals((AppUpdateCatalog.STATIC_LATEST_URLS + AppUpdateCatalog.RAW_LATEST_URL).toSet(),
            tried.toSet())
        // raw 连不上但四条都成功给了旧版：照样返回旧版，不报错
        val rawDown = AppUpdateCatalog.newestFromStatic("2.0.25") { url ->
            if ("raw.githubusercontent" in url) throw java.io.IOException("timeout")
            appRelease("2.0.24")
        }
        assertEquals("2.0.24", rawDown.version)
    }

    /** raw 兜底救场：四条 jsDelivr 全是旧缓存或挂了，raw 直连查到新版照样触发更新。 */
    @Test
    fun rawFallbackFindsNewerWhenJsDelivrStaleOrDown() = runBlocking {
        val got = AppUpdateCatalog.newestFromStatic("2.0.24") { url ->
            when {
                "raw.githubusercontent" in url -> appRelease("2.0.25")
                "gcore" in url -> throw java.io.IOException("timeout")
                else -> appRelease("2.0.24")
            }
        }
        assertEquals("2.0.25", got.version)
        assertTrue(AppUpdateCatalog.isNewer(got.version, "2.0.24"))
    }

    /** 全失败：四条与 raw 全挂必须抛错；GitHub 也失败时同样抛错，绝不返回空冒充「已是最新」。 */
    @Test
    fun allStaticLinesFailThrows() = runBlocking {
        val tried = ConcurrentLinkedQueue<String>()
        try {
            AppUpdateCatalog.newestFromStatic("2.0.24") { url ->
                tried += url
                throw java.io.IOException("down")
            }
            org.junit.Assert.fail("should throw")
        } catch (e: java.io.IOException) {
            assertEquals("down", e.message)
        }
        assertEquals((AppUpdateCatalog.STATIC_LATEST_URLS + AppUpdateCatalog.RAW_LATEST_URL).toSet(),
            tried.toSet())
        try {
            AppUpdateCatalog.resolveLatest("2.0.24",
                first = { throw java.io.IOException("rate-limited") },
                second = {
                    AppUpdateCatalog.newestFromStatic("2.0.24") {
                        throw java.io.IOException("down")
                    }
                })
            org.junit.Assert.fail("should throw")
        } catch (e: java.io.IOException) {
            assertEquals("rate-limited", e.message)
        }
    }
}
