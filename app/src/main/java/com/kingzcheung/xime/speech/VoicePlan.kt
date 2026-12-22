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
        val models = when (mode) {
            SpeechModelCatalog.TWO_PASS -> listOf(p, s)
            SpeechModelCatalog.ZIPFORMER_TWO_PASS -> listOf(z, s)
            null -> emptyList()
            else -> listOf(mode)
        }
        val streaming = mode in setOf(p, SpeechModelCatalog.TWO_PASS, z, SpeechModelCatalog.ZIPFORMER_TWO_PASS)
        val finalizer = when {
            mode == x -> x.takeIf { it in ready }
            mode == s -> s.takeIf { it in ready }
            mode == SpeechModelCatalog.TWO_PASS || mode == SpeechModelCatalog.ZIPFORMER_TWO_PASS ->
                s.takeIf { it in ready }
            streaming && wholeSentence -> plannedFinalizer.takeIf { it in ready }
            else -> null
        }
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

    /** 现在的手动组合对应哪个傻瓜选项；专业组合返回 null，三项都不选。 */
    fun choiceOf(manual: String?): VoiceSimpleChoice? = when (manual) {
        null -> VoiceSimpleChoice.RECOMMENDED
        "paraformer:sensevoice", "paraformer:", "paraformer:xasr", "paraformer:sensevoice,xasr" ->
            VoiceSimpleChoice.STREAMING
        ":xasr", ":sensevoice" -> VoiceSimpleChoice.WHOLE
        else -> null
    }

    /** 高级两阶段：实时出字阶段选的模型（null=不用）。 */
    fun stagePreview(manual: String?): String? = when {
        manual == null -> null
        manual.startsWith("paraformer:") -> SpeechModelCatalog.PARAFORMER
        manual.startsWith("zipformer:") -> SpeechModelCatalog.ZIPFORMER
        manual.startsWith("zipformer-ja-fp32:") -> SpeechModelCatalog.ZIPFORMER_JA
        manual.startsWith("zipformer-ja-int8:") -> SpeechModelCatalog.ZIPFORMER_JA_INT8
        else -> null
    }

    /** 高级两阶段：说完整句纠错阶段（null=不用，"sensevoice+xasr"=先 SenseVoice 再 X-ASR）。 */
    fun stageFinal(manual: String?): String? = when {
        manual == null -> null
        manual.endsWith(",xasr") -> "sensevoice+xasr"
        manual.endsWith(":xasr") || manual == ":xasr" -> SpeechModelCatalog.XASR
        manual.endsWith(":sensevoice") || manual == ":sensevoice" -> SpeechModelCatalog.SENSEVOICE
        else -> null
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
            "sensevoice+xasr" -> "sensevoice,xasr"
            else -> return null
        }
        return "$pre:$fin"
    }

    /** 这个组合两阶段能不能表示；不能的旧组合显示「自定义（旧）」保持原样。 */
    fun representable(manual: String?, languageId: String): Boolean =
        manual != null && manual in SpeechModelSelection.dictationChoices(languageId) &&
            manualOf(stagePreview(manual), stageFinal(manual)) == manual
}
