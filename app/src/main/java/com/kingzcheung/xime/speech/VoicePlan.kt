package com.kingzcheung.xime.speech

/**
 * 语音选模型唯一口径（2.0.30）：引导页、语音页三项、语音页状态卡、高级两阶段都读这一份。
 * 推荐默认 X-ASR（约 136 MB，说完再出字带标点）；边说边出字才需要 Paraformer；
 * 粤语、日语默认 SenseVoice。字幕的保留规则在引导页另加，不在这里改。
 */
enum class VoiceSimpleChoice(val title: String, val subtitle: String) {
    RECOMMENDED("推荐", "自动按已下载的模型挑最准的。没下载任何模型时先下 X-ASR（约 136.4 MB，只能说完再出字）；下载 Paraformer（约 226.2 MB）才有边说边出字"),
    STREAMING("边说边出字", "说话时文字立刻出来。需要 Paraformer（约 226 MB）；有 X-ASR 或 SenseVoice 时停顿后纠错带标点"),
    WHOLE("说完再出字", "说完整句才出字，带标点，最准。需要 X-ASR（约 136 MB）或 SenseVoice（约 228 MB）"),
}

data class VoiceModelPlan(
    val choice: VoiceSimpleChoice,
    /** 落到的手动组合；推荐为 null（自动）。 */
    val manual: String?,
    /** 这一项要用的模型（已下载的保留、没下载的要下）。 */
    val needed: List<String>,
    /** needed 里还没下载的。 */
    val missing: List<String>,
    val streaming: Boolean,
    /** 定稿模型；没有纠错模型时为 null。 */
    val finalizer: String?,
) {
    /** 状态卡白话：当前出字方式。 */
    val wayText: String get() = when {
        streaming && finalizer != null -> "边说边出字，停顿后纠错带标点"
        streaming -> "边说边出字，没有纠错和标点"
        finalizer != null -> "说完再出字，带标点"
        else -> "还没有可用的语音模型"
    }
}

/** 实际在用的计划（2.0.31）：读 AsrModelManager.plannedMode/plannedFinalizer 的结果，不推算。 */
data class ActualVoicePlan(
    val mode: String?,
    val models: List<String>,
    val missing: List<String>,
    val streaming: Boolean,
    val finalizer: String?,
) {
    val usable: Boolean get() = mode != null && missing.isEmpty()
    val wayText: String get() = when {
        !usable -> "还没有可用的语音模型"
        streaming && finalizer != null -> "边说边出字，停顿后纠错带标点"
        streaming -> "边说边出字，没有纠错和标点"
        else -> "说完再出字，带标点"
    }
}

object VoicePlan {
    /** 实际计划：[mode]/[plannedFinalizer] 是运行时真读到的，[ready] 是已下载完整的目录 id。 */
    fun actual(mode: String?, plannedFinalizer: String, ready: Set<String>,
        wholeSentence: Boolean): ActualVoicePlan {
        val p = SpeechModelCatalog.PARAFORMER; val s = SpeechModelCatalog.SENSEVOICE
        val x = SpeechModelCatalog.XASR; val z = SpeechModelCatalog.ZIPFORMER
        val streaming = mode in setOf(p, SpeechModelCatalog.TWO_PASS, z, SpeechModelCatalog.ZIPFORMER_TWO_PASS)
        // 定稿真用哪个：调度器排 X-ASR 且已下载、整句定稿开着才用 X-ASR（它代替 SenseVoice，
        // 不是两个先后都跑）；X-ASR 没下载时两阶段组合照旧用 SenseVoice 定稿。
        val finalizer = when {
            mode == x -> x.takeIf { it in ready }
            mode == s -> if (plannedFinalizer == x && wholeSentence && x in ready) x
                else s.takeIf { it in ready }
            mode == SpeechModelCatalog.TWO_PASS || mode == SpeechModelCatalog.ZIPFORMER_TWO_PASS ->
                if (plannedFinalizer == x && wholeSentence && x in ready) x else s.takeIf { it in ready }
            streaming && wholeSentence -> plannedFinalizer.takeIf { it in ready }
            else -> null
        }
        // 状态卡列的模型照实际跑的列：定稿用 X-ASR 时 SenseVoice 不跑，不列它；
        // SenseVoice 单独但定稿换成 X-ASR 时只列 X-ASR。
        val models = when (mode) {
            SpeechModelCatalog.TWO_PASS -> listOfNotNull(p, finalizer)
            SpeechModelCatalog.ZIPFORMER_TWO_PASS -> listOfNotNull(z, finalizer)
            null -> emptyList()
            s -> listOf(finalizer ?: s)
            else -> listOfNotNull(mode, finalizer.takeIf { streaming })
        }.distinct()
        return ActualVoicePlan(mode, models, models.filter { it !in ready }, streaming, finalizer)
    }

    /** 「推荐」说明按实际已下载写；大小是目录实际数字（Paraformer 226.2 / X-ASR 136.4 / SenseVoice 228.5 MB）。 */
    fun recommendedSubtitle(ready: Set<String>, dialect: String? = null, japanese: Boolean = false): String {
        val x = SpeechModelCatalog.XASR; val s = SpeechModelCatalog.SENSEVOICE; val p = SpeechModelCatalog.PARAFORMER
        return when {
            senseVoiceDefault(dialect, japanese) ->
                if (s in ready) "已在用 SenseVoice（说完再出字，带标点）"
                else "先下 SenseVoice（约 228.5 MB，说完再出字，带标点）"
            p in ready && (x in ready || s in ready) -> "已在边说边出字，停顿后纠错带标点"
            x in ready -> "已在用 X-ASR（说完再出字，带标点）；下载 Paraformer（约 226.2 MB）可以边说边出字"
            s in ready -> "已在用 SenseVoice（说完再出字，带标点）；下载 Paraformer（约 226.2 MB）可以边说边出字"
            p in ready -> "已在边说边出字，没有纠错和标点；下载 X-ASR（约 136.4 MB）可停顿后纠错带标点"
            else -> "先下 X-ASR（约 136.4 MB，说完再出字，带标点）；下载 Paraformer（约 226.2 MB）才有边说边出字"
        }
    }

    fun senseVoiceDefault(dialect: String?, japanese: Boolean): Boolean =
        SpeechModelSelection.cantonese(dialect) || japanese

    fun plan(choice: VoiceSimpleChoice, ready: Set<String>, dialect: String? = null,
        japanese: Boolean = false): VoiceModelPlan {
        val senseDefault = senseVoiceDefault(dialect, japanese)
        val x = SpeechModelCatalog.XASR; val s = SpeechModelCatalog.SENSEVOICE; val p = SpeechModelCatalog.PARAFORMER
        // 定稿模型：粤语/日语只认 SenseVoice；其余优先已下载的 X-ASR，其次 SenseVoice，都没有默认下 X-ASR。
        val finalizer = when {
            senseDefault -> s
            x in ready -> x
            s in ready -> s
            else -> x
        }
        val needed = when (choice) {
            VoiceSimpleChoice.RECOMMENDED -> buildList {
                // 已下载的语音模型都留着（不因推荐把人家的模型删了）；一个都没有只下定稿模型。
                if (p in ready) add(p)
                if (x in ready) add(x)
                if (s in ready) add(s)
                if (isEmpty()) add(finalizer)
                // 粤语/日语没 SenseVoice 时必须补它，哪怕装了 X-ASR。
                if (senseDefault && s !in this) add(s)
            }
            VoiceSimpleChoice.STREAMING -> listOf(p, finalizer).distinct()
            VoiceSimpleChoice.WHOLE -> listOf(finalizer)
        }
        val manual = when (choice) {
            VoiceSimpleChoice.RECOMMENDED -> null
            VoiceSimpleChoice.STREAMING -> when {
                senseDefault -> if (s in ready) "paraformer:sensevoice" else "paraformer:"
                x in ready -> "paraformer:xasr"
                s in ready -> "paraformer:sensevoice"
                else -> "paraformer:"
            }
            VoiceSimpleChoice.WHOLE -> if (finalizer == x) ":xasr" else ":sensevoice"
        }
        // 必需缺失：边说边出字只必需 Paraformer（纠错没下不挡用，粤语除外必需 SenseVoice）。
        val missing = when {
            senseDefault -> listOf(s).filter { it !in ready } +
                if (choice == VoiceSimpleChoice.STREAMING) listOf(p).filter { it !in ready } else emptyList()
            choice == VoiceSimpleChoice.STREAMING -> listOf(p).filter { it !in ready }
            else -> listOf(finalizer).filter { it !in ready }
        }
        return VoiceModelPlan(choice, manual, needed, missing,
            streaming = choice == VoiceSimpleChoice.STREAMING ||
                (choice == VoiceSimpleChoice.RECOMMENDED && p in ready && (x in ready || s in ready)),
            finalizer = finalizer.takeIf { it in ready || choice != VoiceSimpleChoice.STREAMING || x in ready || s in ready })
    }

    /** 现在的手动组合对应哪个傻瓜选项；专业组合返回 null，三项都不选。旧的 SenseVoice+X-ASR 先迁移再判。 */
    fun choiceOf(manual: String?): VoiceSimpleChoice? =
        when (SpeechModelSelection.migrateDictationChoice(manual)) {
            null -> VoiceSimpleChoice.RECOMMENDED
            "paraformer:sensevoice", "paraformer:", "paraformer:xasr",
            "zipformer:sensevoice", "zipformer:", "zipformer:xasr" ->
                VoiceSimpleChoice.STREAMING
            ":xasr", ":sensevoice" -> VoiceSimpleChoice.WHOLE
            else -> null
        }

    /** 中文、英文手动组合一致时才对应一个傻瓜选项；不一致返回 null（高级里分别选的）。旧组合先迁移再比。 */
    fun simpleChoiceOf(chineseManual: String?, englishManual: String?): VoiceSimpleChoice? {
        val zh = SpeechModelSelection.migrateDictationChoice(chineseManual)
        val en = SpeechModelSelection.migrateDictationChoice(englishManual)
        return if (zh == en) choiceOf(zh) else null
    }

    /** 自动（没手动指定）时高级两阶段照实际在用的模式显示，不留空让人以为没选。 */
    fun stagePreviewActual(mode: String?): String? = when (mode) {
        SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.TWO_PASS -> SpeechModelCatalog.PARAFORMER
        SpeechModelCatalog.ZIPFORMER, SpeechModelCatalog.ZIPFORMER_TWO_PASS -> SpeechModelCatalog.ZIPFORMER
        SpeechModelCatalog.ZIPFORMER_JA -> SpeechModelCatalog.ZIPFORMER_JA
        SpeechModelCatalog.ZIPFORMER_JA_INT8 -> SpeechModelCatalog.ZIPFORMER_JA_INT8
        else -> null
    }

    fun stageFinalActual(actual: ActualVoicePlan?): String? = actual?.finalizer

    /** 高级两阶段：实时出字阶段选的模型（null=不用）。 */
    fun stagePreview(manual: String?): String? = when {
        manual == null -> null
        manual.startsWith("paraformer:") -> SpeechModelCatalog.PARAFORMER
        manual.startsWith("zipformer:") -> SpeechModelCatalog.ZIPFORMER
        manual.startsWith("zipformer-ja-fp32:") -> SpeechModelCatalog.ZIPFORMER_JA
        manual.startsWith("zipformer-ja-int8:") -> SpeechModelCatalog.ZIPFORMER_JA_INT8
        else -> null
    }

    /** 高级两阶段：说完整句纠错阶段（null=不用）。旧的 SenseVoice+X-ASR 迁移后只剩 X-ASR。 */
    fun stageFinal(manual: String?): String? {
        val migrated = SpeechModelSelection.migrateDictationChoice(manual) ?: return null
        return when {
            migrated.endsWith(":xasr") -> SpeechModelCatalog.XASR
            migrated.endsWith(":sensevoice") -> SpeechModelCatalog.SENSEVOICE
            else -> null
        }
    }

    /** 两阶段选择写回现有手动组合字符串；表示不了的旧组合原样保留（调用方显示「自定义（旧）」）。 */
    fun manualOf(preview: String?, final: String?): String? {
        val pre = when (preview) {
            null -> ""
            SpeechModelCatalog.PARAFORMER -> "paraformer"
            SpeechModelCatalog.ZIPFORMER -> "zipformer"
            SpeechModelCatalog.ZIPFORMER_JA -> "zipformer-ja-fp32"
            SpeechModelCatalog.ZIPFORMER_JA_INT8 -> "zipformer-ja-int8"
            else -> return null
        }
        val fin = when (final) {
            null -> ""
            SpeechModelCatalog.XASR -> "xasr"
            SpeechModelCatalog.SENSEVOICE -> "sensevoice"
            // 「SenseVoice + X-ASR」已删：拼不出来，comboProblem 会明说用不了，不静默。
            else -> return null
        }
        return "$pre:$fin"
    }

    /** 这个组合两阶段能不能表示；不能的旧组合显示「自定义（旧）」保持原样。旧的 SenseVoice+X-ASR 按迁移后的判。 */
    fun representable(manual: String?, languageId: String): Boolean {
        val migrated = SpeechModelSelection.migrateDictationChoice(manual)
        return migrated != null && migrated in SpeechModelSelection.dictationChoices(languageId) &&
            manualOf(stagePreview(migrated), stageFinal(migrated)) == migrated
    }

    /**
     * 高级两阶段拼出的组合用不了时给人看的提示；能用返回 null。
     * 以前拼出清单外的组合点下去静默没反应，人不知道为什么没选上；现在要么真接上
     * （见 dictationChoices），要么明说为什么不行、原来的选择没动。
     */
    fun comboProblem(languageId: String, preview: String?, final: String?): String? {
        val manual = manualOf(preview, final)
        if (manual != null && manual in SpeechModelSelection.dictationChoices(languageId)) return null
        return when {
            preview == null && final == null ->
                "实时出字和说完整句纠错不能都不选，这样没有模型认字。先选一边，另一边才能选「不用」。原来的选择没动。"
            preview == SpeechModelCatalog.ZIPFORMER && languageId != "zh" ->
                "Zipformer（旧版）只认中文，这种语言用不了。原来的选择没动。"
            languageId == "ja" && final != null && final != SpeechModelCatalog.SENSEVOICE ->
                "日语纠错只能用 SenseVoice，X-ASR 只认中英。原来的选择没动。"
            languageId == "ja" &&
                (preview == SpeechModelCatalog.ZIPFORMER_JA || preview == SpeechModelCatalog.ZIPFORMER_JA_INT8) &&
                final != null ->
                "日语 Zipformer 后面接不了 SenseVoice 纠错。要用 SenseVoice，请把实时出字选「不用」；" +
                    "要说话中先出预览，就把纠错选「不用」。原来的选择没动。"
            preview != null && languageId == "ja" ->
                "这种语言的实时出字只能用日语 Zipformer。原来的选择没动。"
            else -> "这个组合现在用不了，原来的选择没动。"
        }
    }
}
