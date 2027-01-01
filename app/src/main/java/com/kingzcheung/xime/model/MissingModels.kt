package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.speech.SpeechModelCatalog

/**
 * 缺哪些模型（2.0.69 条 10/11/13 共用一份判定）：键盘上方一行短提示、设置首页每缺一个一行、
 * 导入备份后列清单，都读这里，不各算各的。
 *
 * 算「缺」的口径：
 * - 整句：生效组一档都没有。开关开着缺的是新引擎模型（推荐均衡档）；开关关着、轻量版缺的是
 *   现行整句模型（小档，Wi-Fi 下本来就会自动下载，提示只是让用户看得见、点得进）。
 *   完整版安装包自带现行整句模型，不算缺。
 * - 长句第二意见：开关开着、模型没下载才算缺（开关关着没下载是正常状态，不催）。
 * - 语音：一个语音识别模型都没下载才算缺，推荐下 X-ASR（与语音页推荐一致）；
 *   下过任意一款（Paraformer/SenseVoice/X-ASR/Zipformer）就不算缺。
 */
object MissingModels {
    enum class Kind { SENTENCE, NEW_ENGINE, SECOND_OPINION, VOICE }

    /** [shortText] 键盘上方一行短话（一行放得下、不盖按键）；[title] 首页/备份清单一行标题。 */
    data class Missing(val kind: Kind, val modelId: String, val title: String, val shortText: String)

    /** 语音识别模型全集：下过任意一款就不算缺语音模型。 */
    val VOICE_MODEL_IDS = listOf(
        SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.XASR,
        SpeechModelCatalog.ZIPFORMER, SpeechModelCatalog.ZIPFORMER_JA_INT8, SpeechModelCatalog.ZIPFORMER_JA,
    )

    internal fun missing(
        sentencePresent: Boolean, sentenceEngineV11: Boolean, v11Present: Boolean,
        secondOpinion: Boolean, secondOpinionPresent: Boolean,
        voicePresent: Boolean, bundledModels: Boolean,
    ): List<Missing> = buildList {
        if (sentenceEngineV11 && !v11Present) add(Missing(
            Kind.NEW_ENGINE, CandidateModelCatalog.NGRAM_V11_SMALL,
            "缺新引擎整句模型", "缺新引擎模型，点这里下载"))
        else if (!sentenceEngineV11 && !bundledModels && !sentencePresent) add(Missing(
            Kind.SENTENCE, CandidateModelCatalog.NGRAM_LITE,
            "缺整句模型", "缺整句模型，点这里下载"))
        if (secondOpinion && !secondOpinionPresent) add(Missing(
            Kind.SECOND_OPINION, CandidateModelCatalog.SECOND_OPINION,
            "缺第二意见模型", "缺第二意见模型，点这里下载"))
        if (!voicePresent) add(Missing(
            Kind.VOICE, SpeechModelCatalog.XASR,
            "缺语音模型", "缺语音模型，点这里下载"))
    }

    /** 按手机上实际文件判定（只看大小、不算哈希，主线程可调）。 */
    fun missing(context: Context): List<Missing> = missing(
        sentencePresent = CandidateModelAssets.hasSentenceModelFiles(context, sentenceEngineV11 = false),
        sentenceEngineV11 = SettingsPreferences.sentenceEngineV11(context),
        v11Present = CandidateModelAssets.hasSentenceModelFiles(context, sentenceEngineV11 = true),
        secondOpinion = SettingsPreferences.secondOpinionEnabled(context),
        secondOpinionPresent = CandidateModelAssets.hasSecondOpinionFiles(context),
        voicePresent = VOICE_MODEL_IDS.any { ModelManager.isModelDownloaded(context, it) },
        bundledModels = com.kingzcheung.xime.BuildConfig.BUNDLED_MODELS,
    )

    /**
     * 导入备份后开关对账（条 13）：开关开着但对应模型不在的先关掉，下好再打开，
     * 不留「开关开着、模型没有」的干等状态。返回 (关新引擎, 关第二意见)。
     */
    internal fun switchesToTurnOff(
        sentenceEngineV11: Boolean, v11Present: Boolean,
        secondOpinion: Boolean, secondOpinionPresent: Boolean,
    ): Pair<Boolean, Boolean> = Pair(
        sentenceEngineV11 && !v11Present,
        secondOpinion && !secondOpinionPresent,
    )

    /**
     * 导入备份成功后调用：先把缺模型的开关关掉并装卸到位，再返回缺失清单给界面弹窗
     * （现在下载 / 以后再说）。清单按关开关之前的状态算，用户看得到原来缺的是哪个。
     */
    fun reconcileAfterBackupImport(context: Context): List<Missing> {
        val before = missing(context)
        val (turnOffV11, turnOffSecond) = switchesToTurnOff(
            sentenceEngineV11 = SettingsPreferences.sentenceEngineV11(context),
            v11Present = CandidateModelAssets.hasSentenceModelFiles(context, sentenceEngineV11 = true),
            secondOpinion = SettingsPreferences.secondOpinionEnabled(context),
            secondOpinionPresent = CandidateModelAssets.hasSecondOpinionFiles(context),
        )
        if (turnOffV11) SettingsPreferences.setSentenceEngineV11(context, false)
        if (turnOffSecond) SettingsPreferences.setSecondOpinionEnabled(context, false)
        if (turnOffV11 || turnOffSecond) {
            runCatching { CandidateModelAssets.installAvailable(context) }
            ModelManager.notifyInstalledModelsChanged()
            SentenceModelGuarantee.ensure(context)
        }
        return before
    }
}
