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

    /** 2.0.67 第一件：只有正在用的那一档不能卸，其余已装档都能卸，开关开、关同规矩。 */
    @Test fun onlyTheInUseTierIsKept() {
        val v11 = CandidateModelCatalog.NGRAM_TIERS_V11
        assertEquals(4, v11.size)
        val active = v11[1]
        // 四档全装：三档能删，在用档不能删。
        for (id in v11) {
            val d = SentenceModelGuarantee.deleteDecision(true, id, true, v11.toSet(), active)
            assertEquals(id, id == active, d.blocked)
            if (d.blocked) assertTrue(d.message.contains("正在用"))
        }
        // 开关关着，现行三档同规矩；v11 四档是非生效组，随时能卸。
        val tiers = CandidateModelCatalog.NGRAM_TIERS
        for (id in tiers)
            assertEquals(id, id == tiers[0],
                SentenceModelGuarantee.deleteDecision(true, id, false, tiers.toSet(), tiers[0]).blocked)
        for (id in v11)
            assertFalse(id, SentenceModelGuarantee.deleteDecision(true, id, false, v11.toSet(), tiers[0]).blocked)
        // 只装一档（认不出在用档）：不能删；装了两档认不出：都能删（删掉一档后剩下的成唯一档再受保护）。
        assertTrue(SentenceModelGuarantee.deleteDecision(true, v11[0], true, setOf(v11[0]), null).blocked)
        assertFalse(SentenceModelGuarantee.deleteDecision(true, v11[0], true, setOf(v11[0], v11[1]), null).blocked)
        // 非整句模型不归保底管；完整版同样只有在用档不能卸。
        for (id in listOf("ochwpro", CandidateModelCatalog.GRAMMAR, CandidateModelCatalog.SENTENCE))
            assertFalse(id, SentenceModelGuarantee.deleteDecision(true, id, true, v11.toSet(), active).blocked)
        assertTrue(SentenceModelGuarantee.deleteDecision(false, active, true, v11.toSet(), active).blocked)
        assertFalse(SentenceModelGuarantee.deleteDecision(false, v11[0], true, v11.toSet(), active).blocked)
    }

    /** 2.0.64：新引擎四档和第二意见不自动下载；保底按生效组判定。 */
    @Test fun newEngineTiersAreNeverAutoDownloaded() {
        val newIds = CandidateModelCatalog.NGRAM_TIERS_V11 + CandidateModelCatalog.SECOND_OPINION
        for (id in newIds) {
            assertFalse(id, id in CandidateModelCatalog.NGRAM_TIERS)
            assertEquals(id, CandidateModelCatalog.NGRAM_LITE, SentenceModelGuarantee.pickTier(id, metered = false))
        }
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
        // 完整版同样：唯一已装档不给卸；没下载的档不挡删。
        assertTrue(SentenceModelGuarantee.blocksDelete(false, v11Lite, true, setOf(v11Lite)))
        assertFalse(SentenceModelGuarantee.blocksDelete(true, v11Lite, true, emptySet()))
    }

    /** 条3+2.0.69条10：开关开没下 v11 时一行短提示说缺模型、点这里下载，不报 Ready、不再一大段。 */
    @Test fun missingNewEngineNoticeSaysThereIsNoModel() {
        val notice = SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.MissingNewEngine)!!
        assertEquals("缺新引擎模型，点这里下载", notice)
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

    /** 2.0.69 条 10：提示缩成一行短话（boss 真机长提示后半句看不到、盖按键），每条不超过 14 字。 */
    @Test fun noticeIsOneShortLine() {
        assertNull(SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Ready))
        val mb = 1024L * 1024
        val notices = listOf(
            SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Downloading(12 * mb, 24 * mb, metered = true))!!,
            SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Downloading(0, 24 * mb, metered = false))!!,
            SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Retrying(24 * mb, offline = true))!!,
            SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.Retrying(24 * mb, offline = false))!!,
            SentenceModelGuarantee.noticeText(
                SentenceModelGuarantee.Status.Retrying(24 * mb, offline = false, waitingWifi = true))!!,
            SentenceModelGuarantee.noticeText(SentenceModelGuarantee.Status.MissingNewEngine)!!,
        )
        notices.forEach { assertTrue(it, it.length <= 14 && "\n" !in it) }
        assertTrue("50%" in notices[0])
        // 下完前不显示 100%：装进词库还要一下。
        assertTrue(SentenceModelGuarantee.noticeText(
            SentenceModelGuarantee.Status.Downloading(24 * mb, 24 * mb, false))!!.contains("99%"))
        assertEquals("缺整句模型，联网后自动下载", notices[2])
        assertEquals("缺整句模型，点这里下载", notices[4])
    }
}
