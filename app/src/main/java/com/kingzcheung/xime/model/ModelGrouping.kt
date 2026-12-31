package com.kingzcheung.xime.model

/**
 * 模型中心分组（2026-12-31 boss：模型太多太乱、新模型找半天）：新整句引擎一组置顶标「新」，
 * 现行整句一组，语音、手写、语言、其他各一组。组内已装的排前面。
 */
object ModelGrouping {
    val GROUP_ORDER = listOf("新整句引擎 · 新", "现行整句引擎", "候选增强", "语音", "手写", "语言", "其他")

    fun groupLabel(model: ModelInfo): String = when {
        model.id in CandidateModelCatalog.NGRAM_TIERS_V11 ||
            model.id == CandidateModelCatalog.SECOND_OPINION -> "新整句引擎 · 新"
        model.id in CandidateModelCatalog.NGRAM_TIERS -> "现行整句引擎"
        model.category == ModelCategory.CANDIDATE -> "候选增强"
        model.category == ModelCategory.ASR || model.category == ModelCategory.SPEAKER -> "语音"
        model.category == ModelCategory.HANDWRITING -> "手写"
        model.category == ModelCategory.LANGUAGE -> "语言"
        else -> "其他"
    }

    /** 按组顺序分好，组内已装在前、其余保持目录顺序；空组不出现。 */
    fun <T> grouped(items: List<T>, model: (T) -> ModelInfo, installed: (T) -> Boolean): List<Pair<String, List<T>>> =
        GROUP_ORDER.mapNotNull { label ->
            val group = items.filter { groupLabel(model(it)) == label }
                .sortedByDescending { installed(it) }
            if (group.isEmpty()) null else label to group
        }

    /**
     * 已装的这个现在是不是真在用（2026-12-31 修假报：旧口径只看开关，生效组四档全报「在用」、
     * 语音装几个报几个，实际整句只装一档进 rime/、语音只跑选中组合）：
     * 整句只认真正生效的那一档 [activeSentenceTierId]（rime/ 里装着的那档，见 [ModelInUse]），
     * 第二意见认它真装进 rime/（[secondOpinionInUse]），语音（ASR）只认选中组合里的
     * [selectedVoiceIds]；声纹、手写、语言、候选增强等其余类别已装即在用。
     * 调用方只对已装的模型问这个；没装的不要拿它报「未生效」。
     */
    fun inUse(
        model: ModelInfo,
        activeSentenceTierId: String?,
        secondOpinionInUse: Boolean,
        selectedVoiceIds: Set<String>,
    ): Boolean = when {
        model.id in CandidateModelCatalog.ALL_SENTENCE_TIERS -> model.id == activeSentenceTierId
        model.id == CandidateModelCatalog.SECOND_OPINION -> secondOpinionInUse
        model.category == ModelCategory.ASR -> model.id in selectedVoiceIds
        else -> true
    }

    /**
     * 旧口径只看开关、会假报（生效组全档在用、语音全在用），只剩模型商店卡片还在用；
     * 商店那组改调用时换成上面传真正生效档位/选中 id 的口径，取值走 [ModelInUse.current]。
     */
    @Deprecated("只看开关会假报，改用传 activeSentenceTierId/selectedVoiceIds 的 inUse，取值走 ModelInUse.current")
    fun inUse(model: ModelInfo, sentenceEngineV11: Boolean, secondOpinion: Boolean): Boolean = when {
        model.id in CandidateModelCatalog.NGRAM_TIERS_V11 -> sentenceEngineV11
        model.id in CandidateModelCatalog.NGRAM_TIERS -> !sentenceEngineV11
        model.id == CandidateModelCatalog.SECOND_OPINION -> sentenceEngineV11 && secondOpinion
        else -> true
    }
}
