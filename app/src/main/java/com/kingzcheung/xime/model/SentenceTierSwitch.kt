package com.kingzcheung.xime.model

/**
 * 整句模型各档之间的切换判定（2.0.68，boss：新模型没有切换按钮）。
 *
 * 整句两代共七档（新引擎四档 + 现行三档）写同一套 rime/ 文件、只用一档：
 * 已下载的每一档都要能切过去生效，正在用的那档标「在用」不给切换键，
 * 没下载的只给下载不给切换。切换不重新下载：走现有装卸串行域把已下档装进 rime/，
 * 切到另一代的档时新整句引擎开关随之开/关（见 SentenceEngineSwitches.switchToTier）。
 * 这里只放纯判定，界面和装卸共用，单测直接测。
 */
object SentenceTierSwitch {
    /** 某一档在模型列表/详情/已安装列表里该给什么入口。 */
    enum class Action {
        /** 正在用的那一档：标「在用」，不给切换键。 */
        IN_USE,
        /** 已下载但没在用：给「使用这一档」，点后切到这一档生效。 */
        SWITCH,
        /** 还没下载：只给下载，不给切换。 */
        DOWNLOAD,
        /** 不是整句档位（第二意见、语音等）：不参与整句切换。 */
        NONE,
    }

    /**
     * [modelId] 该给什么入口。[activeTierId] 是真装进 rime/ 生效的那一档
     * （[ModelInUse] / CandidateModelAssets.activeSentenceTierId 的真值，认不出为 null）；
     * 还没查到真值时调用方不要拿 null 当「没在用」就给切换键，先只显示已装。
     */
    fun actionFor(modelId: String, isDownloaded: Boolean, activeTierId: String?): Action = when {
        modelId !in CandidateModelCatalog.ALL_SENTENCE_TIERS -> Action.NONE
        !isDownloaded -> Action.DOWNLOAD
        modelId == activeTierId -> Action.IN_USE
        else -> Action.SWITCH
    }

    /** 切到 [modelId] 这一档时新整句引擎开关该开还是关；不是整句档位返回 null。 */
    fun targetEngineV11(modelId: String): Boolean? = when (modelId) {
        in CandidateModelCatalog.NGRAM_TIERS_V11 -> true
        in CandidateModelCatalog.NGRAM_TIERS -> false
        else -> null
    }

    /**
     * 生效组里装哪一档：用户选定的那档（点「使用这一档」或刚下载的那档）优先，
     * 其次 rime/ 里已经装着的那档，最后最近下载的那档。
     * [downloaded] 是生效组里已下载的档位 id → 存档目录修改时间，按档位顺序排；
     * 选定档没下载了（被卸载）就当没选过，不挡着装别的档。
     */
    fun chooseTier(
        downloaded: List<Pair<String, Long>>,
        preferredId: String?,
        activeId: String?,
    ): String? = when {
        downloaded.isEmpty() -> null
        preferredId != null && downloaded.any { it.first == preferredId } -> preferredId
        activeId != null && downloaded.any { it.first == activeId } -> activeId
        else -> downloaded.maxByOrNull { it.second }?.first
    }
}
