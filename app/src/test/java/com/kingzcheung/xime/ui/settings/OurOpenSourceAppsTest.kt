package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置首页「我们的开源应用」弹窗（2.0.59）：两款应用的版本、仓库与下载地址
 * 写对，介绍只写功能与开源说明、不带销售用语；Dust 岛如实写测试中、
 * 未进正式版，不把测试功能写成 1.7.12 已有。
 */
class OurOpenSourceAppsTest {

    @Test fun twoAppsWithVersionsAndRepoUrls() {
        assertEquals(listOf("DustSkip", "DustGo"), OurOpenSourceApps.map { it.name })
        val skip = OurOpenSourceApps[0]
        val go = OurOpenSourceApps[1]
        assertEquals("1.7.12", skip.version)
        assertEquals("1.0.13", go.version)
        assertEquals("https://github.com/15482105zl-wq/DustSkip", skip.repoUrl)
        assertEquals("https://github.com/15482105zl-wq/DustGo", go.repoUrl)
        // 下载在应用内直连最新正式包，不跳浏览器、不跳发布页（boss 2026-12-30 令）。
        assertEquals(
            "https://github.com/15482105zl-wq/DustSkip/releases/download/v1.7.12/dustskip-v1.7.12.apk",
            skip.downloadUrl)
        assertEquals(
            "https://github.com/15482105zl-wq/DustGo/releases/download/v1.0.13/DustGo-v1.0.13.apk",
            go.downloadUrl)
        assertTrue(skip.downloadUrl.endsWith(".apk") && go.downloadUrl.endsWith(".apk"))
        // 包大小写死核对：下载完逐字节对不上算不完整。
        assertEquals(5_216_163L, skip.sizeBytes)
        assertEquals(1_653_000L, go.sizeBytes)
        assertEquals("dustskip-v1.7.12.apk", skip.apkFileName)
        assertEquals("DustGo-v1.0.13.apk", go.apkFileName)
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
        // Dust 岛是测试功能，正式版 1.7.12 不包含，介绍里必须写清。
        assertTrue("Dust 岛" in text && "正在测试中" in text && "正式版 1.7.12 不包含此功能" in text)
        assertTrue("开源说明" in text && "15482105zl-wq/DustSkip" in text)
    }

    @Test fun dustGoIntroCoversFrameworkDetectionAndBrands() {
        val text = OurOpenSourceApps[1].paragraphs.joinToString("\n")
        assertTrue("谷歌框架助手" in text)
        for (part in listOf("谷歌服务框架", "Google Play 服务", "Google Play 商店")) {
            assertTrue("DustGo 介绍缺 $part", part in text)
        }
        assertTrue("vivo、iQOO" in text && "华为" in text && "GBox" in text)
        assertTrue("开源说明" in text && "Apache-2.0" in text && "15482105zl-wq/DustGo" in text)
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
