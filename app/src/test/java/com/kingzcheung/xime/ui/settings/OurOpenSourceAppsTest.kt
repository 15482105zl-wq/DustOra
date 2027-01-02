package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置首页「我们的开源应用」弹窗（2.0.59）：三款应用的版本、仓库与下载地址
 * 写对，介绍只写功能与开源说明、不带销售用语；Dust 岛如实写测试中、
 * 正式版已包含 Dust 岛。
 */
class OurOpenSourceAppsTest {

    @Test fun threeAppsWithFallbackVersionsAndRepoUrls() {
        assertEquals(listOf("DustSkip", "DustGo", "DustSpeak"), OurOpenSourceApps.map { it.name })
        val skip = OurOpenSourceApps[0]
        val go = OurOpenSourceApps[1]
        val speak = OurOpenSourceApps[2]
        assertEquals("com.dustan.skipread", skip.packageName)
        assertEquals("com.dustan.go", go.packageName)
        assertEquals("1.7.63", skip.fallbackVersion)
        assertEquals("1.0.33", go.fallbackVersion)
        assertEquals("https://github.com/15482105zl-wq/DustSkip", skip.repoUrl)
        assertEquals("https://github.com/15482105zl-wq/DustGo", go.repoUrl)
        assertEquals(
            "https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.63/dustskip-v1.7.63.apk",
            skip.fallbackDownloadUrl)
        assertEquals(
            "https://github.com/15482105zl-wq/DustGo/releases/download/v1.0.33/DustGo-v1.0.33.apk",
            go.fallbackDownloadUrl)
        assertEquals(5_528_642L, skip.fallbackSizeBytes)
        assertEquals(1_751_304L, go.fallbackSizeBytes)
        assertTrue(isSha256Hex(skip.fallbackSha256) && isSha256Hex(go.fallbackSha256))
        assertTrue(skip.certSha256.isNotEmpty() && go.certSha256.isNotEmpty())
        assertEquals("dustskip-v1.7.63.apk", fallbackResolved(skip).apkFileName)
        assertEquals("DustGo-v1.0.33.apk", fallbackResolved(go).apkFileName)
        assertFalse(fallbackResolved(skip).fromLatest)
        assertEquals("com.dustan.speak", speak.packageName)
        assertEquals("1.0.23", speak.fallbackVersion)
        assertEquals("https://github.com/15482105zl-wq/DustSpeak", speak.repoUrl)
        assertEquals(
            "https://github.com/15482105zl-wq/DustSpeak/releases/download/v1.0.23/DustSpeak-1.0.23.apk",
            speak.fallbackDownloadUrl)
        assertEquals(6_718_723L, speak.fallbackSizeBytes)
        assertEquals("6c6347c50137ac75a3a22a0d4528a42d9ef53d822478e455946c7a4b09df3976",
            speak.fallbackSha256)
        assertEquals(setOf("8526a9d3ef728d0952caf56f946a420be48e082cca55025f712a418f47c6af71"),
            speak.certSha256)
        assertEquals("DustSpeak-1.0.23.apk", fallbackResolved(speak).apkFileName)
        // 动态查最新版同套解析：正式版资产整段对版才认。
        val speakJson = """{"tag_name":"v1.0.24","draft":false,"prerelease":false,"assets":[""" +
            """{"name":"DustSpeak-1.0.24.apk","size":12345,"digest":"sha256:${"b".repeat(64)}",""" +
            """"browser_download_url":"https://github.com/15482105zl-wq/DustSpeak/releases/download/v1.0.24/DustSpeak-1.0.24.apk"}]}"""
        assertEquals("1.0.24", parseOurAppLatest(speak, speakJson)?.version)
    }

    @Test fun latestReleaseParsingAcceptsOnlyFormalBoundAssets() {
        val skip = OurOpenSourceApps[0]
        val sha = "a".repeat(64)
        fun json(tag: String, name: String, digest: String = "sha256:$sha",
                 draft: Boolean = false, prerelease: Boolean = false, size: Long = 12345) =
            """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"assets":[
              {"name":"$name","size":$size,"digest":"$digest",
               "browser_download_url":"https://github.com/15482105zl-wq/DustSkip/releases/download/$tag/$name"}]}"""
        val ok = parseOurAppLatest(skip, json("v1.7.63", "dustskip-v1.7.63.apk"))
        assertEquals("1.7.63", ok?.version)
        assertEquals(sha, ok?.sha256)
        assertTrue(ok!!.fromLatest)
        // 比兜底旧、草稿、预发布、测试包、没摘要、资产不绑版本都不认，退回兜底。
        assertNull(parseOurAppLatest(skip, json("v1.7.18", "dustskip-v1.7.18.apk")))
        assertNull(parseOurAppLatest(skip, json("v1.7.63", "dustskip-v1.7.63.apk", draft = true)))
        assertNull(parseOurAppLatest(skip, json("v1.7.63", "dustskip-v1.7.63.apk", prerelease = true)))
        assertNull(parseOurAppLatest(skip, json("v1.7.63-beta", "dustskip-v1.7.63-beta.apk")))
        assertNull(parseOurAppLatest(skip, json("v1.7.63", "dustskip-v1.7.63-test.apk")))
        assertNull(parseOurAppLatest(skip, json("v1.7.63", "dustskip-v1.7.63.apk", digest = "")))
        assertNull(parseOurAppLatest(skip, json("v1.7.63", "other-v1.7.63.apk")))
        assertNull(parseOurAppLatest(skip, "not json"))
    }

    @Test fun archiveVerificationAndCleanupAndSingleWriter() {
        val skip = OurOpenSourceApps[0]
        val resolved = fallbackResolved(skip)
        val cert = skip.certSha256.single()
        assertTrue(verifyOurAppArchive(resolved, "com.dustan.skipread", "1.7.63", listOf(cert)))
        assertFalse(verifyOurAppArchive(resolved, "com.evil", "1.7.19", listOf(cert)))
        assertFalse(verifyOurAppArchive(resolved, "com.dustan.skipread", "1.7.18", listOf(cert)))
        assertFalse(verifyOurAppArchive(resolved, "com.dustan.skipread", "1.7.63", listOf("b".repeat(64))))
        assertFalse(verifyOurAppArchive(resolved, "com.dustan.skipread", "1.7.63", emptyList()))

        val dir = java.nio.file.Files.createTempDirectory("our-apps").toFile()
        try {
            java.io.File(dir, "dustskip-v1.7.63.apk").writeText("keep")
            java.io.File(dir, "dustskip-v1.7.14.apk").writeText("old")
            java.io.File(dir, "DustGo-v1.0.33.apk.part").writeText("part")
            java.io.File(dir, "note.txt").writeText("keep")
            cleanupOurAppDir(dir, setOf("dustskip-v1.7.63.apk"))
            assertEquals(setOf("dustskip-v1.7.63.apk", "note.txt"),
                dir.listFiles().orEmpty().map { it.name }.toSet())
        } finally {
            dir.deleteRecursively()
        }

        assertTrue(tryClaimOurAppDownload("dustskip"))
        assertFalse(tryClaimOurAppDownload("dustskip"))
        releaseOurAppDownload("dustskip")
        assertTrue(tryClaimOurAppDownload("dustskip"))
        releaseOurAppDownload("dustskip")
    }

    @Test fun versionSegmentAndArchVariantSelection() {
        // 版本整段匹配：1.7.2 不能认成 1.7.63 的包。
        assertTrue(ourAppNameHasVersion("dustskip-v1.7.63.apk", "1.7.63"))
        assertFalse(ourAppNameHasVersion("dustskip-v1.7.63.apk", "1.7.2"))
        assertFalse(ourAppNameHasVersion("dustskip-v11.7.63.apk", "1.7.63"))
        assertEquals("arm64-v8a", ourAppNameArch("dustskip-v1.7.64-arm64-v8a.apk"))
        assertEquals("x86_64", ourAppNameArch("dustskip-v1.7.64-x86_64.apk"))
        assertNull(ourAppNameArch("dustskip-v1.7.64.apk"))

        val skip = OurOpenSourceApps[0]
        val sha = "a".repeat(64)
        fun asset(name: String) =
            """{"name":"$name","size":12345,"digest":"sha256:$sha",""" +
            """"browser_download_url":"https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.64/$name"}"""
        fun json(vararg names: String) =
            """{"tag_name":"v1.7.64","draft":false,"prerelease":false,"assets":[${names.joinToString(",") { asset(it) }}]}"""
        // 多变体选本机架构；只有不对的架构、或同档多个选不出，退回内置版（null）。
        assertEquals("dustskip-v1.7.64-arm64-v8a.apk",
            parseOurAppLatest(skip, json(
                "dustskip-v1.7.64-x86_64.apk", "dustskip-v1.7.64-arm64-v8a.apk"))?.apkFileName)
        assertNull(parseOurAppLatest(skip, json("dustskip-v1.7.64-x86_64.apk"),
            preferredAbis = listOf("arm64-v8a")))
        assertNull(parseOurAppLatest(skip, json(
            "dustskip-v1.7.64.apk", "dustskip-1.7.64.apk")))
        // 子串版本不认：标签 1.7.2 的包名里是 1.7.63。
        val substringJson = """{"tag_name":"v1.7.2","draft":false,"prerelease":false,"assets":[""" +
            """{"name":"dustskip-v1.7.63.apk","size":12345,"digest":"sha256:$sha",""" +
            """"browser_download_url":"https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.2/dustskip-v1.7.63.apk"}]}"""
        assertNull(parseOurAppLatest(skip.copy(fallbackVersion = "1.7.1"), substringJson))
    }

    @Test fun cleanupSkipsDownloadingPart() {
        val dir = java.nio.file.Files.createTempDirectory("our-apps-active").toFile()
        try {
            java.io.File(dir, "dustskip-v1.7.64.apk.part").writeText("downloading")
            java.io.File(dir, "DustGo-v1.0.29.apk.part").writeText("stale")
            cleanupOurAppDir(dir, emptySet(), activeIds = setOf("dustskip"))
            assertEquals(setOf("dustskip-v1.7.64.apk.part"),
                dir.listFiles().orEmpty().map { it.name }.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }

    /** 介绍照 DustSkip 现行弹窗版式：每款一段短介绍（boss 2026-12-31：太长了，照 DustSkip 改短），前提压缩保留。 */
    @Test fun introsAreShortSingleParagraphLikeDustSkip() {
        for (app in OurOpenSourceApps) {
            assertEquals("${app.name} 介绍应只有一段", 1, app.paragraphs.size)
            assertTrue("${app.name} 介绍太长：${app.paragraphs[0].length} 字",
                app.paragraphs[0].length <= 75)
            assertTrue("${app.name} 介绍应以开源免费收尾", app.paragraphs[0].endsWith("开源免费"))
        }
    }

    @Test fun dustSkipIntroCoversFiveFunctionsAndPrerequisites() {
        val text = OurOpenSourceApps[0].paragraphs.joinToString("\n")
        assertEquals(
            "跳广告、通知朗读、Dust岛、来电免打扰、运营商静默（部分品牌）安卓8.0+；跳广告无障碍，来电、运营商需Shizuku，运营商需安卓13+。开源免费",
            text)
        assertTrue("DustSkip 介绍超 75 字：${text.length}", text.length <= 75)
        for (feature in listOf("跳广告", "通知朗读", "来电免打扰", "运营商静默", "Dust岛")) {
            assertTrue("DustSkip 介绍缺 $feature", feature in text)
        }
        assertTrue("部分品牌" in text)
        assertTrue("安卓8.0+" in text && "无障碍" in text && "Shizuku" in text && "安卓13+" in text)
        // 指代写清：需 Shizuku 的是来电与运营商，安卓 13+ 只有运营商一项，不用「后两项」含糊带过。
        assertTrue("后两项" !in text)
        assertTrue("来电、运营商需Shizuku" in text && "运营商需安卓13+" in text)
    }

    @Test fun dustGoIntroCoversFrameworkDetectionAndPrerequisite() {
        val text = OurOpenSourceApps[1].paragraphs.joinToString("\n")
        assertTrue("谷歌框架助手" in text && "谷歌三件套" in text)
        assertTrue("华为" in text && "GBox" in text && "GSpace" in text)
        assertTrue("安卓 12" in text)
    }

    @Test fun dustSpeakIntroCoversNotificationReading() {
        val text = OurOpenSourceApps[2].paragraphs.joinToString("\n")
        assertTrue("通知朗读" in text && "只念勾选的应用" in text)
        assertTrue("通知读取权限" in text && "安卓 8.0" in text && "二选一" in text)
    }

    @Test fun introHasNoSalesWording() {
        val text = OurOpenSourceApps.joinToString("\n") { it.paragraphs.joinToString("\n") }
        for (word in listOf("免费订阅", "VIP", "购买", "返佣", "网络加速", "海外账号", "限时", "优惠")) {
            assertTrue("介绍里不该有销售词：$word", word !in text)
        }
    }

    @Test fun downloadPercentAndFailureMessages() {
        assertEquals(0, ourAppDownloadPercent(0, 100))
        assertEquals(50, ourAppDownloadPercent(50, 100))
        assertEquals(100, ourAppDownloadPercent(150, 100))
        assertEquals(0, ourAppDownloadPercent(10, 0))
        // 失败明说原因、可重试，不只报一句「失败」。
        assertTrue("网络连接不上" in ourAppDownloadFailureMessage(java.net.UnknownHostException()))
        assertTrue("不完整" in ourAppDownloadFailureMessage(java.io.IOException("下载不完整")))
        assertTrue("服务器返回 404" in ourAppDownloadFailureMessage(java.io.IOException("服务器返回 404")))
        assertTrue(ourAppDownloadFailureMessage(RuntimeException()).endsWith("请重试"))
    }

    @Test fun searchFindsOurOpenSourceAppsDialog() {
        val entry = searchSettings("开源应用").first { it.title == "我们的开源应用" }
        assertEquals(SEARCH_TARGET_OUR_OPEN_SOURCE_APPS, entry.target)
        assertTrue(searchSettings("DustSkip").any { it.title == "我们的开源应用" })
        assertTrue(searchSettings("DustGo").any { it.title == "我们的开源应用" })
        assertTrue(searchSettings("谷歌框架").any { it.title == "我们的开源应用" })
    }
    /** 取消下载时 disconnect 抛 IOException：按取消算，不显示下载失败；真失败原样。 */
    @Test fun cancelledDownloadErrorIsCancellationNotFailure() {
        val io = java.io.IOException("Socket closed")
        assertTrue(ourAppDownloadError(io, cancelled = true)
            is kotlinx.coroutines.CancellationException)
        assertEquals(io, ourAppDownloadError(io, cancelled = false))
        val cancelled = kotlinx.coroutines.CancellationException("已取消")
        assertEquals(cancelled, ourAppDownloadError(cancelled, cancelled = true))
    }

}
