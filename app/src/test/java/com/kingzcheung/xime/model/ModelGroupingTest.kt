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

    /** 生效组只一档在用：同组其他档、非生效组全档都不报在用（旧口径只看开关会全报）。 */
    @Test fun inUseOnlyActiveSentenceTier() {
        val active = CandidateModelCatalog.NGRAM_V11_SMALL
        for (id in CandidateModelCatalog.ALL_SENTENCE_TIERS) {
            assertEquals(id, id == active,
                ModelGrouping.inUse(m(id), active, secondOpinionInUse = false, selectedVoiceIds = emptySet()))
        }
        // 生效组一档都没下载（靠内置）：下载着的非生效组档位不报在用。
        assertFalse(ModelGrouping.inUse(m(CandidateModelCatalog.NGRAM), null, false, emptySet()))
        // 第二意见认真装进 rime/，不跟整句档位混。
        assertFalse(ModelGrouping.inUse(m(CandidateModelCatalog.SECOND_OPINION), active, false, emptySet()))
        assertTrue(ModelGrouping.inUse(m(CandidateModelCatalog.SECOND_OPINION), active, true, emptySet()))
    }

    /** 语音只选中组合在用；声纹、手写等其余类别已装即在用。 */
    @Test fun inUseOnlySelectedVoice() {
        val selected = setOf("paraformer-zh-en-int8", "sensevoice-multilingual-int8")
        assertTrue(ModelGrouping.inUse(m("paraformer-zh-en-int8", ModelCategory.ASR), null, false, selected))
        assertTrue(ModelGrouping.inUse(m("sensevoice-multilingual-int8", ModelCategory.ASR), null, false, selected))
        assertFalse(ModelGrouping.inUse(m("xasr-zh-en-punct-int8", ModelCategory.ASR), null, false, selected))
        assertFalse(ModelGrouping.inUse(m("paraformer-zh-en-int8", ModelCategory.ASR), null, false, emptySet()))
        assertTrue(ModelGrouping.inUse(m(BuiltinModelCatalog.SPEAKER_MODEL, ModelCategory.SPEAKER), null, false, emptySet()))
        assertTrue(ModelGrouping.inUse(m("ochwpro", ModelCategory.HANDWRITING), null, false, emptySet()))
    }

    /** 已安装列表同序：语音排在整句和候选增强之后，不排最前（目录里语音本来在最前）。 */
    @Test fun voiceGroupNotFirst() {
        val items = listOf(
            m("paraformer-zh-en-int8", ModelCategory.ASR),
            m(CandidateModelCatalog.GRAMMAR),
            m(CandidateModelCatalog.NGRAM),
            m(CandidateModelCatalog.NGRAM_V11_LITE),
        )
        val groups = ModelGrouping.grouped(items, { it }, { true })
        assertEquals(listOf("新整句引擎 · 新", "现行整句引擎", "候选增强", "语音"), groups.map { it.first })
    }
}
