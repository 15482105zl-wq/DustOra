package com.kingzcheung.xime.speech

import org.junit.Assert.*
import org.junit.Test

class SpeechModelSelectionTest {
    private val bases = SpeechModelSelection.primaryIds
    private val modes = bases + listOf(SpeechModelCatalog.TWO_PASS, SpeechModelCatalog.ZIPFORMER_TWO_PASS)

    @Test fun everyPrimaryCanBeSelectedFromEveryStoredMode() {
        modes.forEach { from -> bases.forEach { to ->
            val result = SpeechModelSelection.selectPrimary(from, to)
            assertEquals(to, SpeechModelSelection.primary(result))
            assertEquals(to in listOf(SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.ZIPFORMER) && SpeechModelSelection.hasCorrection(from),
                SpeechModelSelection.hasCorrection(result))
        } }
    }

    @Test fun correctionNeverChangesPrimaryOrPairsSenseVoiceWithItself() {
        modes.forEach { mode -> listOf(false, true).forEach { enabled ->
            val result = SpeechModelSelection.withCorrection(mode, enabled)
            assertEquals(SpeechModelSelection.primary(mode), SpeechModelSelection.primary(result))
            assertEquals(enabled && SpeechModelSelection.primary(mode) in listOf(SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.ZIPFORMER), SpeechModelSelection.hasCorrection(result))
        } }
    }

    @Test fun storedPairsRemainCompatible() {
        assertEquals(SpeechModelCatalog.ZIPFORMER_TWO_PASS, SpeechModelSelection.withCorrection(SpeechModelCatalog.ZIPFORMER, true))
        assertEquals(SpeechModelCatalog.TWO_PASS, SpeechModelSelection.withCorrection(SpeechModelCatalog.PARAFORMER, true))
        assertEquals(SpeechModelCatalog.SENSEVOICE, SpeechModelSelection.withCorrection(SpeechModelCatalog.SENSEVOICE, true))
    }

    @Test(expected = IllegalArgumentException::class) fun pairCannotBeSelectedAsPrimary() {
        SpeechModelSelection.selectPrimary(SpeechModelCatalog.ZIPFORMER, SpeechModelCatalog.TWO_PASS)
    }

    /** 2.0.55 删「SenseVoice + X-ASR」：旧选择自动转 X-ASR，初稿阶段不变；中英清单里不再有它。 */
    @Test fun senseVoicePlusXasrMigratesToXasrAndIsNoLongerOffered() {
        assertEquals(":xasr", SpeechModelSelection.migrateDictationChoice(":sensevoice,xasr"))
        assertEquals("paraformer:xasr", SpeechModelSelection.migrateDictationChoice("paraformer:sensevoice,xasr"))
        assertEquals("zipformer:xasr", SpeechModelSelection.migrateDictationChoice("zipformer:sensevoice,xasr"))
        // 其他选择和自动（null）原样不动，千问精修组合也不误伤。
        assertNull(SpeechModelSelection.migrateDictationChoice(null))
        listOf(":xasr", ":sensevoice", "paraformer:sensevoice", "paraformer:", "zipformer:sensevoice",
            "paraformer:sensevoice,qwen3").forEach {
            assertEquals(it, SpeechModelSelection.migrateDictationChoice(it))
        }
        for (language in listOf("zh", "en", "ja")) {
            val choices = SpeechModelSelection.dictationChoices(language)
            assertTrue(language, choices.none { "sensevoice,xasr" in it })
            // 迁移后的落点在中英清单里真能选（老用户转过去不落空）。
            if (language != "ja") assertTrue(language, ":xasr" in choices && "paraformer:xasr" in choices)
        }
        assertTrue("zipformer:xasr" in SpeechModelSelection.dictationChoices("zh"))
    }

    @Test fun removedDialectCorrectionFallsBackToSenseVoice() {
        assertEquals(SpeechModelCatalog.TWO_PASS, SpeechModelSelection.withoutRetiredCorrector("${SpeechModelCatalog.PARAFORMER}+dolphin-base-ctc-int8"))
        assertEquals(SpeechModelCatalog.ZIPFORMER_TWO_PASS, SpeechModelSelection.withoutRetiredCorrector("${SpeechModelCatalog.ZIPFORMER}+telespeech-ctc-int8"))
        modes.forEach { assertEquals(it, SpeechModelSelection.withoutRetiredCorrector(it)) }
    }

    /** One rule for the :asr service and the settings page: which model writes the final Chinese text. */
    @Test fun chineseFinalizerMatchesWhatTheServiceRuns() {
        val c = SpeechModelCatalog
        // 下面这组是「语音页选了 X-ASR」时；没选过的默认见 wholeSentenceFinalizerIsChosenAndDefaultsToSenseVoice。
        fun final(mode: String, whole: Boolean, xasr: Boolean, chinese: Boolean = true) =
            SpeechModelSelection.pipeline(mode, chinese, whole, xasr, wholeFinalizer = c.XASR).finalizer
        assertEquals(c.XASR, final(c.TWO_PASS, whole = true, xasr = true))
        assertEquals(c.XASR, final(c.ZIPFORMER_TWO_PASS, whole = true, xasr = true))
        assertEquals(c.SENSEVOICE, final(c.TWO_PASS, whole = false, xasr = true))
        assertEquals(c.SENSEVOICE, final(c.TWO_PASS, whole = true, xasr = false))
        // SenseVoice alone (public default): X-ASR, once downloaded, decodes Chinese whenever 整句定稿 is on.
        assertEquals(c.XASR, final(c.SENSEVOICE, whole = true, xasr = true))
        assertEquals(c.SENSEVOICE, final(c.SENSEVOICE, whole = false, xasr = true))
        assertEquals(c.SENSEVOICE, final(c.SENSEVOICE, whole = true, xasr = false))
        assertEquals(c.SENSEVOICE, final(c.SENSEVOICE, whole = true, xasr = true, chinese = false))
        // 没 SenseVoice 也能整句定稿（2.0.27）：Paraformer 预览后接 X-ASR、X-ASR 单独整句。
        assertEquals(c.XASR, final(c.PARAFORMER, whole = true, xasr = true))
        assertEquals(c.XASR, final(c.XASR, whole = true, xasr = true))
        assertEquals(c.XASR, final(c.XASR, whole = false, xasr = true))
        // 没选 X-ASR 定稿时 Paraformer 单独仍是它自己出字，显示与实际一致。
        assertEquals(c.PARAFORMER, SpeechModelSelection.pipeline(c.PARAFORMER, true, true, xasrReady = true,
            wholeFinalizer = c.SENSEVOICE).finalizer)
        // English corrects with SenseVoice; X-ASR is Chinese only.
        assertEquals(c.SENSEVOICE, final(c.TWO_PASS, whole = true, xasr = true, chinese = false))
    }

    @Test fun wholeSentenceAppliesOnlyWhereTheSessionUsesIt() {
        val c = SpeechModelCatalog
        listOf(c.TWO_PASS, c.ZIPFORMER_TWO_PASS, c.SENSEVOICE, c.PARAFORMER, c.ZIPFORMER, c.XASR).forEach {
            assertTrue(it, SpeechModelSelection.wholeSentenceApplies(it, chinese = true))
            assertFalse(it, SpeechModelSelection.wholeSentenceApplies(it, chinese = false))
        }
        listOf(c.ZIPFORMER_JA, c.ZIPFORMER_JA_INT8).forEach {
            assertFalse(it, SpeechModelSelection.wholeSentenceApplies(it, chinese = true))
        }
        assertFalse(SpeechModelSelection.pipeline(c.TWO_PASS, chinese = true, wholeSentenceOn = false, xasrReady = true).wholeSentence)
        assertEquals(c.PARAFORMER, SpeechModelSelection.pipeline(c.TWO_PASS, true, true, false).preview)
        assertNull(SpeechModelSelection.pipeline(c.SENSEVOICE, true, true, false).preview)
    }

    /** 定稿模型的退路值和 :asr 拼流程的规则（调度器给出的定稿模型经这里落到实际流程）。 */
    @Test fun wholeSentenceFinalizerIsChosenAndDefaultsToSenseVoice() {
        val c = SpeechModelCatalog
        assertEquals(c.SENSEVOICE, SpeechModelSelection.wholeFinalizer(null))
        assertEquals(c.SENSEVOICE, SpeechModelSelection.wholeFinalizer("whatever"))
        assertEquals(c.XASR, SpeechModelSelection.wholeFinalizer(c.XASR))
        assertEquals(c.SENSEVOICE, SpeechModelSelection.wholeFinalizer(c.SENSEVOICE))
        listOf(c.SENSEVOICE, c.TWO_PASS, c.ZIPFORMER_TWO_PASS).forEach { mode ->
            assertEquals(c.SENSEVOICE, SpeechModelSelection.pipeline(mode, true, true, xasrReady = true).finalizer)
            assertEquals(c.SENSEVOICE, SpeechModelSelection.pipeline(mode, true, true, xasrReady = true,
                wholeFinalizer = c.SENSEVOICE).finalizer)
            assertEquals(c.XASR, SpeechModelSelection.pipeline(mode, true, true, xasrReady = true,
                wholeFinalizer = c.XASR).finalizer)
            // 选了 X-ASR 但没下载：照旧 SenseVoice。
            assertEquals(c.SENSEVOICE, SpeechModelSelection.pipeline(mode, true, true, xasrReady = false,
                wholeFinalizer = c.XASR).finalizer)
        }
    }

}
