package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 12-14 他：轻量版必定装上整句模型。这里管纯规则；下载、重试、删除挡板的真机验收见补丁 README。 */
class SentenceModelGuaranteeTest {
    @Test fun onlyTheLiteEditionIsForced() {
        assertTrue(SentenceModelGuarantee.required(bundledModels = false))
        assertFalse(SentenceModelGuarantee.required(bundledModels = true))
    }

    @Test fun everySentenceTierIsKeptOnLiteAndNothingElse() {
        for (id in CandidateModelCatalog.NGRAM_TIERS) {
            assertTrue(id, SentenceModelGuarantee.keepsTier(required = true, id = id))
            assertFalse(id, SentenceModelGuarantee.keepsTier(required = false, id = id))
        }
        for (id in listOf("ochwpro", CandidateModelCatalog.GRAMMAR, CandidateModelCatalog.SENTENCE))
            assertFalse(id, SentenceModelGuarantee.keepsTier(required = true, id = id))
    }

    /** 2.0.64：新引擎四档和第二意见不自动下载；保底按生效组判定，开关关着只保现行三档。 */
    @Test fun newEngineTiersAreNeverAutoDownloaded() {
        val newIds = CandidateModelCatalog.NGRAM_TIERS_V11 + CandidateModelCatalog.SECOND_OPINION
        for (id in newIds) {
            assertFalse(id, id in CandidateModelCatalog.NGRAM_TIERS)
            assertFalse(id, SentenceModelGuarantee.keepsTier(required = true, id = id, sentenceEngineV11 = false))
            assertEquals(id, CandidateModelCatalog.NGRAM_LITE, SentenceModelGuarantee.pickTier(id, metered = false))
        }
        // 开关打开后改保 v11 四档，现行三档变成非生效组存档、不再必留；第二意见永远不算整句档。
        for (id in CandidateModelCatalog.NGRAM_TIERS_V11)
            assertTrue(id, SentenceModelGuarantee.keepsTier(required = true, id = id, sentenceEngineV11 = true))
        for (id in CandidateModelCatalog.NGRAM_TIERS + CandidateModelCatalog.SECOND_OPINION)
            assertFalse(id, SentenceModelGuarantee.keepsTier(required = true, id = id, sentenceEngineV11 = true))
        assertEquals(CandidateModelCatalog.NGRAM_TIERS + CandidateModelCatalog.NGRAM_TIERS_V11,
            CandidateModelCatalog.ALL_SENTENCE_TIERS)
    }

    /** 条3：删档保护按生效组——v11 唯一档受保护，非生效组存档可删，同组还有一档也可删。 */
    @Test fun deleteProtectionFollowsTheEffectiveGroup() {
        val v11Lite = CandidateModelCatalog.NGRAM_V11_LITE
        val v11Small = CandidateModelCatalog.NGRAM_V11_SMALL
        val lite = CandidateModelCatalog.NGRAM_LITE
        // 开关开、只有一档 v11（旧档存档也在）：v11 删不掉，旧档存档可删。
        assertTrue(SentenceModelGuarantee.blocksDelete(true, v11Lite, true, setOf(v11Lite)))
        assertFalse(SentenceModelGuarantee.blocksDelete(true, lite, true, setOf(v11Lite)))
        // 同组还有一档 v11：可删这一档。
        assertFalse(SentenceModelGuarantee.blocksDelete(true, v11Lite, true, setOf(v11Lite, v11Small)))
        // 开关关、只有现行小档：现行档受保护，v11 存档可删。
        assertTrue(SentenceModelGuarantee.blocksDelete(true, lite, false, setOf(lite)))
        assertFalse(SentenceModelGuarantee.blocksDelete(true, v11Lite, false, setOf(lite)))
        // 完整版不强制保底；没下载的档不挡删。
        assertFalse(SentenceModelGuarantee.blocksDelete(false, v11Lite, true, setOf(v11Lite)))
        assertFalse(SentenceModelGuarantee.blocksDelete(true, v11Lite, true, emptySet()))
    }

    /** 条3：开关开没下 v11 时明确提示没有模型，不报 Ready。 */
    @Test fun missingNewEngineNoticeSaysThereIsNoModel() {
        val notice = SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.MissingNewEngine)!!
        assertTrue(notice, "没有整句模型" in notice && "下载" in notice && "关掉新整句引擎" in notice)
    }

    @Test fun smallModelUnlessAnotherTierWasChosenOnWifi() {
        assertEquals(CandidateModelCatalog.NGRAM_LITE, SentenceModelGuarantee.pickTier(null, metered = false))
        assertEquals(CandidateModelCatalog.NGRAM_LITE, SentenceModelGuarantee.pickTier(null, metered = true))
        assertEquals(CandidateModelCatalog.NGRAM, SentenceModelGuarantee.pickTier(CandidateModelCatalog.NGRAM, metered = false))
        // pickTier 只在 Wi-Fi 下调用；移动数据根本不自动下载（见 autoDownloadAllowed）。
        assertEquals(CandidateModelCatalog.NGRAM_LITE, SentenceModelGuarantee.pickTier(CandidateModelCatalog.NGRAM, metered = true))
        assertEquals(CandidateModelCatalog.NGRAM_LITE, SentenceModelGuarantee.pickTier("ochwpro", metered = false))
    }

    @Test fun theSmallModelIsDownloadableFromTheBuiltInCatalog() {
        val lite = CandidateModelCatalog.models.single { it.id == CandidateModelCatalog.NGRAM_LITE }
        val version = lite.resolvedVersion()!!
        assertFalse(version.retired)
        assertTrue(version.files.any { it.name == "t9_ngram.lm" })
        assertTrue(version.files.all { it.downloadUrl.startsWith("https://") && it.sha256.length == 64 && it.sizeBytes > 0 })
        // 小模型是自动下载的那一档：不能悄悄变成上百 MB。
        assertTrue(version.files.sumOf { it.sizeBytes } < 40L * 1024 * 1024)
    }

    @Test fun retryWaitsLongerButNeverMoreThanTenMinutes() {
        val delays = (1..20).map(SentenceModelGuarantee::retryDelayMs)
        assertEquals(10_000L, delays.first())
        assertEquals(delays, delays.sorted())
        assertEquals(600_000L, delays.last())
        assertTrue(delays.all { it >= 10_000L })
    }

    @Test fun perFileDownloadShowsRealProgress() {
        val mb = 1024L * 1024
        // 12-15 模拟器：已下 3.4 MB，设置首页一直写 0%（这条路只报比例，字节数恒为 0、-1）。
        val status = SentenceModelGuarantee.downloading(ModelDownloadState.Downloading(0.25f, 0, -1), 24 * mb, metered = true)
        assertEquals(SentenceModelGuarantee.Status.Downloading(6 * mb, 24 * mb, true), status)
        assertTrue("25%" in SentenceModelGuarantee.noticeText(status)!!)
        assertEquals(SentenceModelGuarantee.Status.Downloading(5, 10, false),
            SentenceModelGuarantee.downloading(ModelDownloadState.Downloading(0.5f, 5, 10), 24 * mb, metered = false))
    }

    @Test fun waitingForWifiUsesLongestWaitNotThirtySecondPolling() {
        // 移动数据/没联网：固定最长档等网络回调叫醒，不每 30 秒轮询。
        assertEquals(600_000L, SentenceModelGuarantee.waitNetworkDelayMs())
        assertEquals(SentenceModelGuarantee.retryDelayMs(20), SentenceModelGuarantee.waitNetworkDelayMs())
    }

    @Test fun autoDownloadOnlyOnWifi() {
        // boss 2026-12-18 定：移动数据只提示不自动下载。
        assertTrue(SentenceModelGuarantee.autoDownloadAllowed(metered = false))
        assertFalse(SentenceModelGuarantee.autoDownloadAllowed(metered = true))
        assertTrue(ModelDownloader.client.readTimeoutMillis in 1..30_000)
    }

    @Test fun noticeSaysSizeNetworkAndThatItIsAutomatic() {
        assertNull(SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Ready))
        val mb = 1024L * 1024
        val metered = SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Downloading(12 * mb, 24 * mb, metered = true))!!
        assertTrue(metered, "50%" in metered && "移动数据" in metered && "24 MB" in metered && "自动" in metered)
        val wifi = SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Downloading(0, 24 * mb, metered = false))!!
        assertFalse(wifi, "移动数据" in wifi)
        // 下完前不显示 100%：装进词库还要一下。
        assertTrue(SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Downloading(24 * mb, 24 * mb, false))!!.contains("99%"))
        assertTrue("联网后自动下载" in SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Retrying(24 * mb, offline = true))!!)
        assertTrue("自动接着下" in SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Retrying(24 * mb, offline = false))!!)
        val waiting = SentenceModelGuarantee.noticeText(
            SentenceModelGuarantee.Status.Retrying(24 * mb, offline = false, waitingWifi = true))!!
        assertTrue(waiting, "缺少整句模型" in waiting && "连上 Wi-Fi 后自动下载" in waiting &&
            "移动数据下不自动下载" in waiting && "手动下载" in waiting)
    }
}
