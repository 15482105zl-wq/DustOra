package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.speech.AsrModelManager
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.speech.SpeechScenario
import java.io.File

/**
 * 「在用」判定要的真值（2026-12-31 模型中心假报修复）：整句真正生效的是哪一档、
 * 第二意见真装进 rime/ 没有、语音选中组合里有哪几个。模型管理页和模型商店卡片共用，
 * 判定本身在 [ModelGrouping.inUse]。读盘和查语音计划都要时间，调用方放 IO 线程。
 */
object ModelInUse {
    data class State(
        /** 生效组里真装进 rime/ 的那一档 id；生效组一档都没下载（靠内置）时为 null。 */
        val activeSentenceTierId: String?,
        /** 第二意见两个开关都开且真装进 rime/。 */
        val secondOpinionInUse: Boolean,
        /** 各语音语言实际计划里真跑的识别模型 id（含录音/字幕精修的 Qwen3）。 */
        val selectedVoiceIds: Set<String>,
    ) {
        fun inUse(model: ModelInfo): Boolean =
            ModelGrouping.inUse(model, activeSentenceTierId, secondOpinionInUse, selectedVoiceIds)
    }

    fun current(context: Context): State {
        val runtime = File(context.filesDir, "rime")
        // existingDirectory 报 rime/ 的才是真装着生效的那份；只存了下载副本的报 models/<id>/，
        // 非生效组、生效组里没在用的那档、开关没开的第二意见都在后者里，一档都不会多报。
        fun installedInRuntime(id: String): Boolean {
            val model = ModelManager.getModel(id) ?: return false
            return CandidateModelAssets.existingDirectory(context, model) == runtime
        }
        val tiers = CandidateModelAssets.effectiveSentenceTiers(
            SettingsPreferences.sentenceEngineV11(context))
        val manager = AsrModelManager(context)
        val voiceIds = InputLanguage.speech
            .flatMap { language ->
                runCatching { manager.actualVoicePlan(language).models }.getOrDefault(emptyList())
            }
            .toMutableSet()
        // Qwen3 不在听写计划里，是录音转文字/字幕的精修模型：装完整且调度表/手动设置让它精修才算在用。
        if (runCatching { manager.isQwen3Ready() }.getOrDefault(false) &&
            (runCatching { manager.refinesWith("qwen3", SpeechScenario.FILE, "zh") }.getOrDefault(false) ||
                runCatching { manager.refinesWith("qwen3", SpeechScenario.CAPTION, "zh") }.getOrDefault(false))
        ) voiceIds += SpeechModelCatalog.QWEN3_ASR_06B
        return State(
            activeSentenceTierId = tiers.firstOrNull { installedInRuntime(it) },
            secondOpinionInUse = installedInRuntime(CandidateModelCatalog.SECOND_OPINION),
            selectedVoiceIds = voiceIds,
        )
    }
}
