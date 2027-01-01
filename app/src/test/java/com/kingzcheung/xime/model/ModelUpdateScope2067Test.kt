package com.kingzcheung.xime.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.12：自动更新只处理生效组已装的在用档。5.15：下载卡片照实标注。 */
class ModelUpdateScope2067Test {
    @Test fun autoUpdateOnlyTouchesInUseSentenceTier() {
        val active = CandidateModelCatalog.NGRAM_V11_SMALL
        assertTrue(ModelAutoUpdater.autoUpdateEligible(active, active))
        for (id in CandidateModelCatalog.ALL_SENTENCE_TIERS - active)
            assertFalse(id, ModelAutoUpdater.autoUpdateEligible(id, active))
        // 认不出在用档时整句档一档都不自动更新；非整句模型照常。
        for (id in CandidateModelCatalog.ALL_SENTENCE_TIERS)
            assertFalse(id, ModelAutoUpdater.autoUpdateEligible(id, null))
        assertTrue(ModelAutoUpdater.autoUpdateEligible("ochwpro", null))
        assertTrue(ModelAutoUpdater.autoUpdateEligible(CandidateModelCatalog.SECOND_OPINION, active))
    }

    @Test fun downloadCardsStateTheCaveats() {
        fun desc(id: String) = CandidateModelCatalog.models.single { it.id == id }.description
        assertTrue(desc(CandidateModelCatalog.NGRAM_V11_FLAGSHIP).contains("未验收"))
        assertTrue(desc(CandidateModelCatalog.NGRAM_V11_ENHANCED).contains("280"))
        for (id in CandidateModelCatalog.NGRAM_TIERS_V11)
            assertTrue(id, desc(id).contains("电脑") && desc(id).contains("不是真机"))
    }
}
