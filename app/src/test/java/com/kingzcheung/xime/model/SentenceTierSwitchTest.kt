package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 2.0.68 整句档位切换判定：已下载给切换、在用标在用不给切换、没下载只给下载。 */
class SentenceTierSwitchTest {

    /** 新引擎四档 + 现行三档全覆盖：下载了没在用的一律给「使用这一档」。 */
    @Test fun downloadedTierNotInUseGetsSwitch() {
        val active = CandidateModelCatalog.NGRAM_V11_SMALL
        for (id in CandidateModelCatalog.ALL_SENTENCE_TIERS) {
            assertEquals(id,
                if (id == active) SentenceTierSwitch.Action.IN_USE else SentenceTierSwitch.Action.SWITCH,
                SentenceTierSwitch.actionFor(id, isDownloaded = true, activeTierId = active))
        }
        // 在用的是现行档时，新引擎四档已下载的照样能切过去（开关随之打开）。
        for (id in CandidateModelCatalog.NGRAM_TIERS_V11) {
            assertEquals(id, SentenceTierSwitch.Action.SWITCH,
                SentenceTierSwitch.actionFor(id, true, CandidateModelCatalog.NGRAM_LITE))
        }
        // 生效组一档都没装进 rime/（靠内置/认不出）：已下载的档都给切换，点了才生效。
        for (id in CandidateModelCatalog.ALL_SENTENCE_TIERS) {
            assertEquals(id, SentenceTierSwitch.Action.SWITCH,
                SentenceTierSwitch.actionFor(id, true, null))
        }
    }

    /** 没下载只给下载不给切换，哪怕它正好是「在用」id（文件没了就不能切）。 */
    @Test fun notDownloadedGetsDownloadOnly() {
        for (id in CandidateModelCatalog.ALL_SENTENCE_TIERS) {
            assertEquals(id, SentenceTierSwitch.Action.DOWNLOAD,
                SentenceTierSwitch.actionFor(id, isDownloaded = false, activeTierId = id))
            assertEquals(id, SentenceTierSwitch.Action.DOWNLOAD,
                SentenceTierSwitch.actionFor(id, isDownloaded = false, activeTierId = null))
        }
    }

    /** 第二意见和非整句模型不参与整句切换。 */
    @Test fun nonTierGetsNoSwitch() {
        for (id in listOf(CandidateModelCatalog.SECOND_OPINION, CandidateModelCatalog.GRAMMAR,
            CandidateModelCatalog.SENTENCE, "paraformer-zh-en-int8")) {
            assertEquals(id, SentenceTierSwitch.Action.NONE,
                SentenceTierSwitch.actionFor(id, isDownloaded = true, activeTierId = null))
            assertEquals(id, SentenceTierSwitch.Action.NONE,
                SentenceTierSwitch.actionFor(id, isDownloaded = false, activeTierId = null))
            assertNull(id, SentenceTierSwitch.targetEngineV11(id))
        }
    }

    /** 切到哪一代的档，新整句引擎开关就随之开/关。 */
    @Test fun targetEngineFollowsTierGeneration() {
        for (id in CandidateModelCatalog.NGRAM_TIERS_V11) {
            assertEquals(id, true, SentenceTierSwitch.targetEngineV11(id))
        }
        for (id in CandidateModelCatalog.NGRAM_TIERS) {
            assertEquals(id, false, SentenceTierSwitch.targetEngineV11(id))
        }
    }

    /** 装哪一档：选定档 > rime/ 里装着的 > 最近下载的；选定档被卸了就当没选过。 */
    @Test fun chooseTierPrefersSelectedThenActiveThenNewest() {
        val lite = CandidateModelCatalog.NGRAM_V11_LITE
        val small = CandidateModelCatalog.NGRAM_V11_SMALL
        val flagship = CandidateModelCatalog.NGRAM_V11_FLAGSHIP
        val downloaded = listOf(lite to 100L, small to 300L, flagship to 200L)
        // 点了「使用这一档」选轻量：哪怕均衡在用、均衡下载更新，也装轻量，切换不被顶回。
        assertEquals(lite, SentenceTierSwitch.chooseTier(downloaded, preferredId = lite, activeId = small))
        // 没选过：rime/ 里装着的优先于最近下载的，启动装卸不自己换档。
        assertEquals(flagship, SentenceTierSwitch.chooseTier(downloaded, preferredId = null, activeId = flagship))
        // 没选过也没装过（刚切组）：最近下载的那档。
        assertEquals(small, SentenceTierSwitch.chooseTier(downloaded, preferredId = null, activeId = null))
        // 选定档已卸载/不在生效组：忽略它，退回在用档。
        assertEquals(small, SentenceTierSwitch.chooseTier(downloaded,
            preferredId = CandidateModelCatalog.NGRAM_V11_ENHANCED, activeId = small))
        assertEquals(small, SentenceTierSwitch.chooseTier(downloaded,
            preferredId = CandidateModelCatalog.NGRAM_LITE, activeId = null))
        // 一档都没下载：不装。
        assertNull(SentenceTierSwitch.chooseTier(emptyList(), preferredId = lite, activeId = lite))
    }
}
