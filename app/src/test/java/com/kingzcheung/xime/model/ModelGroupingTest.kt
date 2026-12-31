package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelGroupingTest {
    private fun m(id: String, cat: ModelCategory = ModelCategory.CANDIDATE) = ModelInfo(id, id, "", cat)

    @Test fun newEngineGroupFirst() {
        val items = listOf(
            m("asr", ModelCategory.ASR), m(CandidateModelCatalog.NGRAM),
            m(CandidateModelCatalog.NGRAM_V11_SMALL), m(CandidateModelCatalog.SECOND_OPINION),
            m("hw", ModelCategory.HANDWRITING),
        )
        val groups = ModelGrouping.grouped(items, { it }, { false })
        assertEquals(listOf("新整句引擎 · 新", "现行整句引擎", "语音", "手写"), groups.map { it.first })
        assertEquals(2, groups[0].second.size)
    }

    @Test fun installedFirstWithinGroup() {
        val items = listOf(m(CandidateModelCatalog.NGRAM_V11_LITE), m(CandidateModelCatalog.NGRAM_V11_SMALL))
        val groups = ModelGrouping.grouped(items, { it }, { it.id == CandidateModelCatalog.NGRAM_V11_SMALL })
        assertEquals(CandidateModelCatalog.NGRAM_V11_SMALL, groups[0].second[0].id)
    }

    @Test fun inUseFollowsEngineSwitch() {
        assertTrue(ModelGrouping.inUse(m(CandidateModelCatalog.NGRAM), false, false))
        assertFalse(ModelGrouping.inUse(m(CandidateModelCatalog.NGRAM), true, false))
        assertTrue(ModelGrouping.inUse(m(CandidateModelCatalog.NGRAM_V11_SMALL), true, false))
        assertFalse(ModelGrouping.inUse(m(CandidateModelCatalog.SECOND_OPINION), true, false))
        assertTrue(ModelGrouping.inUse(m(CandidateModelCatalog.SECOND_OPINION), true, true))
    }
}
