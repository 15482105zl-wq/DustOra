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
        assertEquals("1.7.20", skip.fallbackVersion)
        assertEquals("1.0.28", go.fallbackVersion)
        assertEquals("https://github.com/15482105zl-wq/DustSkip", skip.repoUrl)
        assertEquals("https://github.com/15482105zl-wq/DustGo", go.repoUrl)
        assertEquals(
            "https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.20/dustskip-v1.7.20.apk",
            skip.fallbackDownloadUrl)
        assertEquals(
            "https://github.com/15482105zl-wq/DustGo/releases/download/v1.0.28/DustGo-v1.0.28.apk",
            go.fallbackDownloadUrl)
        assertEquals(5_350_262L, skip.fallbackSizeBytes)
        assertEquals(1_734_920L, go.fallbackSizeBytes)
        assertTrue(isSha256Hex(skip.fallbackSha256) && isSha256Hex(go.fallbackSha256))
        assertTrue(skip.certSha256.isNotEmpty() && go.certSha256.isNotEmpty())
        assertEquals("dustskip-v1.7.20.apk", fallbackResolved(skip).apkFileName)
        assertEquals("DustGo-v1.0.28.apk", fallbackResolved(go).apkFileName)
        assertFalse(fallbackResolved(skip).fromLatest)
        assertEquals("com.dustan.speak", speak.packageName)
        assertEquals("1.0.18", speak.fallbackVersion)
        assertEquals("https://github.com/15482105zl-wq/DustSpeak", speak.repoUrl)
        assertEquals(
            "https://github.com/15482105zl-wq/DustSpeak/releases/download/v1.0.18/DustSpeak-1.0.18.apk",
            speak.fallbackDownloadUrl)
        assertEquals(6_681_859L, speak.fallbackSizeBytes)
        assertEquals("05974bc0a522f7c509d50a308d2bb3a9992127e274ca7e4dc324ea0d02ebac0c",
            speak.fallbackSha256)
        assertEquals(setOf("8526a9d3ef728d0952caf56f946a420be48e082cca55025f712a418f47c6af71"),
            speak.certSha256)
        assertEquals("DustSpeak-1.0.18.apk", fallbackResolved(speak).apkFileName)
        // 动态查最新版同套解析：正式版资产整段对版才认。
        val speakJson = """{"tag_name":"v1.0.19","draft":false,"prerelease":false,"assets":[""" +
            """{"name":"DustSpeak-1.0.19.apk","size":12345,"digest":"sha256:${"b".repeat(64)}",""" +
            """"browser_download_url":"https://github.com/15482105zl-wq/DustSpeak/releases/download/v1.0.19/DustSpeak-1.0.19.apk"}]}"""
        assertEquals("1.0.19", parseOurAppLatest(speak, speakJson)?.version)
    }

    @Test fun latestReleaseParsingAcceptsOnlyFormalBoundAssets() {
        val skip = OurOpenSourceApps[0]
        val sha = "a".repeat(64)
        fun json(tag: String, name: String, digest: String = "sha256:$sha",
                 draft: Boolean = false, prerelease: Boolean = false, size: Long = 12345) =
            """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"assets":[
              {"name":"$name","size":$size,"digest":"$digest",
               "browser_download_url":"https://github.com/15482105zl-wq/DustSkip/releases/download/$tag/$name"}]}"""
        val ok = parseOurAppLatest(skip, json("v1.7.20", "dustskip-v1.7.20.apk"))
        assertEquals("1.7.20", ok?.version)
        assertEquals(sha, ok?.sha256)
        assertTrue(ok!!.fromLatest)
        // 比兜底旧、草稿、预发布、测试包、没摘要、资产不绑版本都不认，退回兜底。
        assertNull(parseOurAppLatest(skip, json("v1.7.18", "dustskip-v1.7.18.apk")))
        assertNull(parseOurAppLatest(skip, json("v1.7.20", "dustskip-v1.7.20.apk", draft = true)))
        assertNull(parseOurAppLatest(skip, json("v1.7.20", "dustskip-v1.7.20.apk", prerelease = true)))
        assertNull(parseOurAppLatest(skip, json("v1.7.20-beta", "dustskip-v1.7.20-beta.apk")))
        assertNull(parseOurAppLatest(skip, json("v1.7.20", "dustskip-v1.7.20-test.apk")))
        assertNull(parseOurAppLatest(skip, json("v1.7.20", "dustskip-v1.7.20.apk", digest = "")))
        assertNull(parseOurAppLatest(skip, json("v1.7.20", "other-v1.7.20.apk")))
        assertNull(parseOurAppLatest(skip, "not json"))
    }

    @Test fun archiveVerificationAndCleanupAndSingleWriter() {
        val skip = OurOpenSourceApps[0]
        val resolved = fallbackResolved(skip)
        val cert = skip.certSha256.single()
        assertTrue(verifyOurAppArchive(resolved, "com.dustan.skipread", "1.7.20", listOf(cert)))
        assertFalse(verifyOurAppArchive(resolved, "com.evil", "1.7.19", listOf(cert)))
        assertFalse(verifyOurAppArchive(resolved, "com.dustan.skipread", "1.7.18", listOf(cert)))
        assertFalse(verifyOurAppArchive(resolved, "com.dustan.skipread", "1.7.20", listOf("b".repeat(64))))
        assertFalse(verifyOurAppArchive(resolved, "com.dustan.skipread", "1.7.20", emptyList()))

        val dir = java.nio.file.Files.createTempDirectory("our-apps").toFile()
        try {
            java.io.File(dir, "dustskip-v1.7.20.apk").writeText("keep")
            java.io.File(dir, "dustskip-v1.7.14.apk").writeText("old")
            java.io.File(dir, "DustGo-v1.0.28.apk.part").writeText("part")
            java.io.File(dir, "note.txt").writeText("keep")
            cleanupOurAppDir(dir, setOf("dustskip-v1.7.20.apk"))
            assertEquals(setOf("dustskip-v1.7.20.apk", "note.txt"),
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
        // 版本整段匹配：1.7.2 不能认成 1.7.20 的包。
        assertTrue(ourAppNameHasVersion("dustskip-v1.7.20.apk", "1.7.20"))
        assertFalse(ourAppNameHasVersion("dustskip-v1.7.20.apk", "1.7.2"))
        assertFalse(ourAppNameHasVersion("dustskip-v11.7.20.apk", "1.7.20"))
        assertEquals("arm64-v8a", ourAppNameArch("dustskip-v1.7.21-arm64-v8a.apk"))
        assertEquals("x86_64", ourAppNameArch("dustskip-v1.7.21-x86_64.apk"))
        assertNull(ourAppNameArch("dustskip-v1.7.21.apk"))

        val skip = OurOpenSourceApps[0]
        val sha = "a".repeat(64)
        fun asset(name: String) =
            """{"name":"$name","size":12345,"digest":"sha256:$sha",""" +
            """"browser_download_url":"https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.21/$name"}"""
        fun json(vararg names: String) =
            """{"tag_name":"v1.7.21","draft":false,"prerelease":false,"assets":[${names.joinToString(",") { asset(it) }}]}"""
        // 多变体选本机架构；只有不对的架构、或同档多个选不出，退回内置版（null）。
        assertEquals("dustskip-v1.7.21-arm64-v8a.apk",
            parseOurAppLatest(skip, json(
                "dustskip-v1.7.21-x86_64.apk", "dustskip-v1.7.21-arm64-v8a.apk"))?.apkFileName)
        assertNull(parseOurAppLatest(skip, json("dustskip-v1.7.21-x86_64.apk"),
            preferredAbis = listOf("arm64-v8a")))
        assertNull(parseOurAppLatest(skip, json(
            "dustskip-v1.7.21.apk", "dustskip-1.7.21.apk")))
        // 子串版本不认：标签 1.7.2 的包名里是 1.7.20。
        val substringJson = """{"tag_name":"v1.7.2","draft":false,"prerelease":false,"assets":[""" +
            """{"name":"dustskip-v1.7.20.apk","size":12345,"digest":"sha256:$sha",""" +
            """"browser_download_url":"https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.2/dustskip-v1.7.20.apk"}]}"""
        assertNull(parseOurAppLatest(skip.copy(fallbackVersion = "1.7.1"), substringJson))
    }

    @Test fun cleanupSkipsDownloadingPart() {
        val dir = java.nio.file.Files.createTempDirectory("our-apps-active").toFile()
        try {
            java.io.File(dir, "dustskip-v1.7.21.apk.part").writeText("downloading")
            java.io.File(dir, "DustGo-v1.0.29.apk.part").writeText("stale")
            cleanupOurAppDir(dir, emptySet(), activeIds = setOf("dustskip"))
            assertEquals(setOf("dustskip-v1.7.21.apk.part"),
                dir.listFiles().orEmpty().map { it.name }.toSet())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun dustSkipIntroCoversFourFunctionsAndIslandTesting() {
        val text = OurOpenSourceApps[0].paragraphs.joinToString("\n")
        for (feature in listOf("自动跳过开屏广告", "通知朗读", "来电免打扰", "运营商组件静默")) {
            assertTrue("DustSkip 介绍缺 $feature", feature in text)
        }
        // 运营商静默对外口径逐字用，不说全品牌通用。
        assertTrue(
            "支持部分品牌的运营商组件静默：vivo、OPPO、一加、realme、魅族，以及联通 SystemHelper；" +
                "另支持小米两个厂商数据组件。部分机型未实机验证，华为、荣耀专属组件暂不支持。" in text)
        // Dust 岛已进正式版，介绍里写清。
        assertTrue("五项功能" in text && "Dust 岛" in text && "岛形卡片" in text)
        assertTrue("安卓 8.0" in text && "无障碍" in text && "Shizuku" in text && "安卓 13" in text && "二选一" in text)
        assertTrue("开源免费，无广告、无内购" in text && "15482105zl-wq/DustSkip" in text)
    }

    @Test fun dustGoIntroCoversFrameworkDetectionAndBrands() {
        val text = OurOpenSourceApps[1].paragraphs.joinToString("\n")
        assertTrue("谷歌框架助手" in text)
        for (part in listOf("谷歌服务框架", "Google Play 服务", "Google Play 商店")) {
            assertTrue("DustGo 介绍缺 $part", part in text)
        }
        assertTrue("vivo、iQOO" in text && "华为" in text && "GBox" in text)
        assertTrue("安卓 12" in text)
        assertTrue("开源免费，无广告、无内购" in text && "Apache-2.0" in text && "15482105zl-wq/DustGo" in text && "GSpace" in text)
    }

    @Test fun dustSpeakIntroCoversNotificationReading() {
        val text = OurOpenSourceApps[2].paragraphs.joinToString("\n")
        assertTrue("通知朗读" in text && "只念勾选的应用" in text)
        assertTrue("通知读取权限" in text && "安卓 8.0" in text)
        assertTrue("开源免费，无广告、无内购" in text && "15482105zl-wq/DustSpeak" in text && "二选一" in text)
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
}
