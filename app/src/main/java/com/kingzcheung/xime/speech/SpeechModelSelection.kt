package com.kingzcheung.xime.speech

/** One primary recognizer, optionally followed by SenseVoice. Existing stored IDs remain valid. */
internal object SpeechModelSelection {
    val primaryIds = listOf(SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.ZIPFORMER, SpeechModelCatalog.ZIPFORMER_JA_INT8, SpeechModelCatalog.ZIPFORMER_JA)

    fun supportsCorrection(mode: String) = primary(mode) in setOf(SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.ZIPFORMER)

    fun primary(mode: String): String = when (mode) {
        SpeechModelCatalog.ZIPFORMER_TWO_PASS -> SpeechModelCatalog.ZIPFORMER
        SpeechModelCatalog.TWO_PASS -> SpeechModelCatalog.PARAFORMER
        else -> mode
    }

    /**
     * Dolphin / TeleSpeech dialect correction (1.14.25, stored as "primary+model") was removed after
     * Henan dialect tests: SenseVoice was better on both videos. Such a choice falls back to SenseVoice.
     */
    val retiredCorrectors = setOf("dolphin-base-ctc-int8", "telespeech-ctc-int8")
    fun withoutRetiredCorrector(mode: String): String {
        val at = mode.lastIndexOf('+')
        return if (at > 0 && mode.substring(at + 1) in retiredCorrectors) withCorrection(mode.substring(0, at), true) else mode
    }

    fun hasCorrection(mode: String): Boolean = mode == SpeechModelCatalog.ZIPFORMER_TWO_PASS || mode == SpeechModelCatalog.TWO_PASS

    fun selectPrimary(current: String, model: String): String {
        require(model in primaryIds)
        return withCorrection(model, hasCorrection(current))
    }

    fun withCorrection(mode: String, enabled: Boolean): String = when (val model = primary(mode)) {
        SpeechModelCatalog.ZIPFORMER -> if (enabled) SpeechModelCatalog.ZIPFORMER_TWO_PASS else model
        SpeechModelCatalog.PARAFORMER -> if (enabled) SpeechModelCatalog.TWO_PASS else model
        // SenseVoice is a complete standalone choice and never corrects itself.
        SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.ZIPFORMER_JA, SpeechModelCatalog.ZIPFORMER_JA_INT8 -> model
        else -> error("不支持的语音模型：$model")
    }

    /**
     * 整句定稿 really changes one language's dictation: Chinese, English and Japanese
     * (X-ASR is zh-en only, 日语只走 SenseVoice 单独那条；粤语/韩语不走)。没 SenseVoice 也能整句定稿
     * （2.0.27 打通 X-ASR）：流式预览（Paraformer/Zipformer）后接 X-ASR、X-ASR 单独整句、
     * SenseVoice 单独、流式+SenseVoice 都算；真正用哪个定稿由 finalizer 决定，没下载定稿
     * 模型时引擎照旧只出预览/初稿，显示与实际一致。其他语言不走这条。
     */
    fun wholeSentenceApplies(mode: String, chinese: Boolean): Boolean =
        chinese && (hasCorrection(mode) || primary(mode) in setOf(
            SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.PARAFORMER,
            SpeechModelCatalog.ZIPFORMER, SpeechModelCatalog.XASR))

    /**
     * Where 整句定稿 applies（流式预览后、SenseVoice 单独、X-ASR 单独都算，不要求先有 SenseVoice），
     * X-ASR writes the final Chinese text when it is downloaded AND chosen (see [wholeFinalizer]).
     * 2026-10-30 same-path test, 83 read clips: X-ASR whole 5.6 % CER, SenseVoice whole 8.1 %, 豆包 5.7 %;
     * but in the user's own dictation on the tablet (2026-11-22) X-ASR was clearly worse than SenseVoice.
     */
    fun xasrFinalizes(mode: String, chinese: Boolean, wholeSentenceOn: Boolean): Boolean =
        wholeSentenceOn && wholeSentenceApplies(mode, chinese)

    /**
     * 整句定稿用哪个模型由调度器定（[AsrModelManager.plannedFinalizer]，speech-arch-1214）：X-ASR 下载了就用它。
     * 依据：公开 600 段 X-ASR 整句 7.98% 对 SenseVoice 8.96%（区间不跨 0），他本人 26 段 7.59% 对 10.20%。
     * 2026-11-22 他在平板上真用觉得 X-ASR 不如 SenseVoice，与实测相反；以后用他真用后手改的记录重新定（调度表改一行）。
     * 这里只是读不到调度表时的退路。
     */
    val DEFAULT_WHOLE_FINALIZER = SpeechModelCatalog.SENSEVOICE

    fun wholeFinalizer(stored: String?): String = when (stored) {
        SpeechModelCatalog.XASR, SpeechModelCatalog.SENSEVOICE -> stored
        else -> DEFAULT_WHOLE_FINALIZER
    }

    /** What decodes one language's dictation; the :asr service and every line of the voice settings page use this. */
    data class Pipeline(
        /** Shows words while speaking (Paraformer / Zipformer); null = text appears at each pause. */
        val preview: String?,
        /** Writes the final text: [SpeechModelCatalog.XASR], SenseVoice, or the primary model itself. */
        val finalizer: String,
        val wholeSentence: Boolean,
    )

    fun pipeline(mode: String, chinese: Boolean, wholeSentenceOn: Boolean, xasrReady: Boolean,
        wholeFinalizer: String = DEFAULT_WHOLE_FINALIZER): Pipeline {
        val primary = primary(mode)
        val finalizer = when {
            primary == SpeechModelCatalog.XASR -> SpeechModelCatalog.XASR
            xasrReady && wholeFinalizer == SpeechModelCatalog.XASR && xasrFinalizes(mode, chinese, wholeSentenceOn) -> SpeechModelCatalog.XASR
            !hasCorrection(mode) -> primary
            else -> SpeechModelCatalog.SENSEVOICE
        }
        val streaming = primary == SpeechModelCatalog.PARAFORMER || primary == SpeechModelCatalog.ZIPFORMER
        return Pipeline(primary.takeIf { streaming }, finalizer, wholeSentenceOn && wholeSentenceApplies(mode, chinese))
    }

    /**
     * 旧的「SenseVoice + X-ASR」组合（2.0.55 删，中英两栏都不再提供）：两个不会先后都跑，
     * 留着只让人误会。老用户存的选择在读取/解析处自动转成只用 X-ASR 定稿，初稿阶段不变：
     * ":sensevoice,xasr" → ":xasr"、"paraformer:sensevoice,xasr" → "paraformer:xasr"、
     * "zipformer:sensevoice,xasr" → "zipformer:xasr"。其他组合原样返回，null 仍是自动。
     */
    fun migrateDictationChoice(stored: String?): String? =
        if (stored != null && stored.endsWith(":sensevoice,xasr"))
            stored.removeSuffix("sensevoice,xasr") + "xasr"
        else stored

    /**
     * 听写手动能选的组合（调度表写法）；中文含 X-ASR 单独与 Paraformer→X-ASR（没 SenseVoice 也能整句定稿）。
     * 高级两阶段能拼出的组合只要运行时真接得上就都列进来（zipformer:xasr 以前没列，点下去静默
     * 没反应）；接不上的由 VoicePlan.comboProblem 给提示，不静默拒绝。
     * 「SenseVoice + X-ASR」已删（见 [migrateDictationChoice]），这里不再列、自动/推荐也不生成。
     */
    fun dictationChoices(languageId: String): List<String> = when (languageId) {
        "zh" -> listOf("paraformer:sensevoice", "paraformer:xasr", ":xasr",
            "paraformer:", "zipformer:sensevoice", "zipformer:xasr",
            "zipformer:", ":sensevoice")
        "en" -> listOf("paraformer:sensevoice", "paraformer:xasr", ":xasr",
            "paraformer:", ":sensevoice")
        "ja" -> listOf("zipformer-ja-fp32:", "zipformer-ja-int8:", ":sensevoice")
        else -> emptyList()
    }

    /** 粤语运行时口径（2.0.29）：方言=yue 时识别与定稿只走 SenseVoice，X-ASR/Paraformer 不参与。 */
    fun cantonese(dialect: String?): Boolean = dialect == "yue"
    fun runtimeMode(planned: String?, dialect: String?): String? =
        if (cantonese(dialect)) SpeechModelCatalog.SENSEVOICE else planned
    fun runtimeFinalizer(planned: String, dialect: String?): String =
        if (cantonese(dialect)) SpeechModelCatalog.SENSEVOICE else planned

    fun displayName(model: String): String? = when (model) {
        SpeechModelCatalog.ZIPFORMER -> "Zipformer · 中文"
        SpeechModelCatalog.ZIPFORMER_JA -> "Zipformer · 日语原版"
        SpeechModelCatalog.ZIPFORMER_JA_INT8 -> "Zipformer · 日语轻量"
        SpeechModelCatalog.PARAFORMER -> "Paraformer · 中英"
        SpeechModelCatalog.SENSEVOICE -> "SenseVoice · 多语言"
        SpeechModelCatalog.XASR -> "X-ASR · 中英说完后再认一遍"
        else -> null
    }
}
