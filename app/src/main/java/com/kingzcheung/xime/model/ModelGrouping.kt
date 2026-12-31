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

    /** 已装的这个现在是不是在用：整句看生效组（新引擎开关），第二意见两个开关都开，其余已装即在用。 */
    fun inUse(model: ModelInfo, sentenceEngineV11: Boolean, secondOpinion: Boolean): Boolean = when {
        model.id in CandidateModelCatalog.NGRAM_TIERS_V11 -> sentenceEngineV11
        model.id in CandidateModelCatalog.NGRAM_TIERS -> !sentenceEngineV11
        model.id == CandidateModelCatalog.SECOND_OPINION -> sentenceEngineV11 && secondOpinion
        else -> true
    }
}
