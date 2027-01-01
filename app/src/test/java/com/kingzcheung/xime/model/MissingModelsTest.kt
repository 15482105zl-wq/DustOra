package com.kingzcheung.xime.model

import com.kingzcheung.xime.speech.SpeechModelCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.0.69 条 10/11/13：缺模型判定一份，键盘一行、首页每缺一行、导入备份列清单共用。 */
class MissingModelsTest {
    private fun missing(
        sentencePresent: Boolean = true, v11: Boolean = false, v11Present: Boolean = true,
        second: Boolean = false, secondPresent: Boolean = true,
        voicePresent: Boolean = true, bundled: Boolean = false,
    ) = MissingModels.missing(sentencePresent, v11, v11Present, second, secondPresent, voicePresent, bundled)

    /** 条 11：每个缺的模型一行，语音也列；点哪行下哪个（modelId 直达对应下载页）。 */
    @Test fun everyMissingModelGetsItsOwnRowIncludingVoice() {
        val all = missing(sentencePresent = false, v11 = true, v11Present = false,
            second = true, secondPresent = false, voicePresent = false)
        assertEquals(
            listOf(MissingModels.Kind.NEW_ENGINE, MissingModels.Kind.SECOND_OPINION, MissingModels.Kind.VOICE),
            all.map { it.kind })
        assertEquals(CandidateModelCatalog.NGRAM_V11_SMALL, all[0].modelId)
        assertEquals(CandidateModelCatalog.SECOND_OPINION, all[1].modelId)
        assertEquals(SpeechModelCatalog.XASR, all[2].modelId)
        // 开关关着缺现行整句（轻量版）；完整版自带不算缺。
        assertEquals(listOf(MissingModels.Kind.SENTENCE),
            missing(sentencePresent = false).map { it.kind })
        assertTrue(missing(sentencePresent = false, bundled = true).isEmpty())
        // 第二意见开关关着没下载不算缺，不催；都齐了清单为空。
        assertTrue(missing(second = false, secondPresent = false).isEmpty())
        assertTrue(missing().isEmpty())
    }

    /** 条 10：键盘上方一行短话，一行放得下（不超过 14 字），缺哪个说哪个。 */
    @Test fun keyboardNoticeIsOneShortLine() {
        val all = missing(sentencePresent = false, voicePresent = false) +
            missing(v11 = true, v11Present = false, second = true, secondPresent = false)
        assertEquals(
            listOf("缺整句模型，点这里下载", "缺语音模型，点这里下载",
                "缺新引擎模型，点这里下载", "缺第二意见模型，点这里下载"),
            all.map { it.shortText })
        all.forEach { assertTrue(it.shortText, it.shortText.length <= 14) }
    }

    /** 条 13：导入备份后开关开着但模型不在的先关掉；模型在、或开关本就关着的不动。 */
    @Test fun backupImportTurnsOffSwitchesWhoseModelIsMissing() {
        assertEquals(true to true, MissingModels.switchesToTurnOff(
            sentenceEngineV11 = true, v11Present = false, secondOpinion = true, secondOpinionPresent = false))
        assertEquals(false to false, MissingModels.switchesToTurnOff(
            sentenceEngineV11 = true, v11Present = true, secondOpinion = true, secondOpinionPresent = true))
        assertEquals(true to false, MissingModels.switchesToTurnOff(
            sentenceEngineV11 = true, v11Present = false, secondOpinion = true, secondOpinionPresent = true))
        assertEquals(false to false, MissingModels.switchesToTurnOff(
            sentenceEngineV11 = false, v11Present = false, secondOpinion = false, secondOpinionPresent = false))
    }

    /** 条 9 的判定底座：打开开关没模型时引导下哪一档（弹窗去下载跳这一档，取消不应用、开关保持关）。 */
    @Test fun turningOnWithoutModelGuidesToTheMissingDownload() {
        assertEquals(CandidateModelCatalog.NGRAM_V11_SMALL,
            SentenceEngineSwitches.missingDownloadTarget(true, false, v11Present = false, secondOpinionPresent = false))
        assertEquals(CandidateModelCatalog.SECOND_OPINION,
            SentenceEngineSwitches.missingDownloadTarget(true, true, v11Present = true, secondOpinionPresent = false))
    }
}
