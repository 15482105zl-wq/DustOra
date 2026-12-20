package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 听写诊断日志：格式只记数字/枚举，保留较长判定抽纯函数测。 */
class DictationDiagnosticsTest {

    @Test fun `dictation end line format`() {
        assertEquals(
            "dictation_end scope=session reason=user_release duration_ms=4200 " +
                "last_voiced_ago_ms=850 pause_params=min_pause_ms=1000;max_segment_ms=28000 " +
                "filter=1 filter_bypass=0 send_after=1 scheme=Paraformer+SenseVoice",
            DictationDiagnostics.dictationEndLine(
                scope = "session", reason = DictationEndReason.USER_RELEASE,
                durationMs = 4200, lastVoicedAgoMs = 850,
                pauseParams = "min_pause_ms=1000;max_segment_ms=28000",
                filter = true, filterBypass = false, sendAfter = true,
                scheme = "Paraformer+SenseVoice",
            ))
        // 读不到的字段记 unknown / -1，不编。
        assertEquals(
            "dictation_end scope=segment reason=pause_detected duration_ms=3000 " +
                "last_voiced_ago_ms=1024 pause_params=unknown filter=0 filter_bypass=1 " +
                "send_after=-1 scheme=unknown",
            DictationDiagnostics.dictationEndLine(
                scope = "segment", reason = DictationEndReason.PAUSE_DETECTED,
                durationMs = 3000, lastVoicedAgoMs = 1024, pauseParams = null,
                filter = false, filterBypass = true, sendAfter = null, scheme = null,
            ))
    }

    @Test fun `smart tidy and interrupt line formats`() {
        assertEquals(
            "smart_tidy_replace elapsed_ms=1800 in_chars=42 out_chars=38 timeout=0 cancelled_by_typing=0",
            DictationDiagnostics.smartTidyReplaceLine(1800, 42, 38, timeout = false, cancelledByTyping = false))
        assertEquals(
            "smart_tidy_replace elapsed_ms=15000 in_chars=42 out_chars=-1 timeout=1 cancelled_by_typing=0",
            DictationDiagnostics.smartTidyReplaceLine(15000, 42, -1, timeout = true, cancelledByTyping = false))
        assertEquals(
            "smart_tidy_replace elapsed_ms=900 in_chars=42 out_chars=38 timeout=0 cancelled_by_typing=1",
            DictationDiagnostics.smartTidyReplaceLine(900, 42, 38, timeout = false, cancelledByTyping = true))
        assertEquals(
            "dictation_interrupt kind=idle_release detail=engine_idle active=1 caption=0 keep_alive=0",
            DictationDiagnostics.dictationInterruptLine(
                DictationInterruptKind.IDLE_RELEASE, "detail=engine_idle active=1 caption=0 keep_alive=0"))
        assertEquals(
            "dictation_interrupt kind=memory_reclaim detail=trim_memory level=80 active=1 caption=0",
            DictationDiagnostics.dictationInterruptLine(
                DictationInterruptKind.MEMORY_RECLAIM, "detail=trim_memory level=80 active=1 caption=0"))
        assertEquals(
            "dictation_interrupt kind=audio_source_stolen detail=audio_focus_lost change=-2",
            DictationDiagnostics.dictationInterruptLine(
                DictationInterruptKind.AUDIO_SOURCE_STOLEN, "detail=audio_focus_lost change=-2"))
    }

    @Test fun `final rerecognize keeps longer only when new is under half`() {
        // 短一半以上保留较长；正好一半、略短都用新结果。
        assertTrue(DictationDiagnostics.finalRerecognizeKeepsLonger(prevChars = 10, newChars = 4))
        assertTrue(DictationDiagnostics.finalRerecognizeKeepsLonger(prevChars = 10, newChars = 0))
        assertFalse(DictationDiagnostics.finalRerecognizeKeepsLonger(prevChars = 10, newChars = 5))
        assertFalse(DictationDiagnostics.finalRerecognizeKeepsLonger(prevChars = 10, newChars = 9))
        assertFalse(DictationDiagnostics.finalRerecognizeKeepsLonger(prevChars = 10, newChars = 12))
        assertFalse(DictationDiagnostics.finalRerecognizeKeepsLonger(prevChars = 0, newChars = 0))
        // 整句重识别：上一遍再短也不被更短的新结果覆盖。
        assertTrue(DictationDiagnostics.finalRerecognizeKeepsLonger(prevChars = 3, newChars = 1))
        // 停顿段级 minPrevChars=4：不到 4 字照旧听第二遍清噪音字，满 4 字才保留。
        assertFalse(DictationDiagnostics.finalRerecognizeKeepsLonger(2, 0, minPrevChars = 4))
        assertFalse(DictationDiagnostics.finalRerecognizeKeepsLonger(3, 1, minPrevChars = 4))
        assertTrue(DictationDiagnostics.finalRerecognizeKeepsLonger(4, 1, minPrevChars = 4))
        assertEquals("final_rerecognize kept_longer=1 prev_chars=10 new_chars=4",
            DictationDiagnostics.finalRerecognizeLine(keptLonger = true, prevChars = 10, newChars = 4))
        assertEquals("final_rerecognize kept_longer=0 prev_chars=10 new_chars=9",
            DictationDiagnostics.finalRerecognizeLine(keptLonger = false, prevChars = 10, newChars = 9))
    }

    @Test fun `scheme names use actual models`() {
        assertEquals("Paraformer+SenseVoice", DictationDiagnostics.schemeName(
            SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.SENSEVOICE))
        assertEquals("Paraformer+X-ASR", DictationDiagnostics.schemeName(
            SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.XASR))
        assertEquals("SenseVoice", DictationDiagnostics.schemeName(null, SpeechModelCatalog.SENSEVOICE))
        assertEquals("Paraformer", DictationDiagnostics.schemeName(
            SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.PARAFORMER))
        assertEquals("Zipformer-ja", DictationDiagnostics.schemeName(null, SpeechModelCatalog.ZIPFORMER_JA_INT8))
        assertEquals("unknown", DictationDiagnostics.schemeName(null, null))
    }

    @Test fun `pause params mirror engine formulas`() {
        // Paraformer+SenseVoice 整句定稿：流式停顿 1000，段上限 28000，不用能量停顿，停顿后重置。
        assertEquals("min_pause_ms=1000;max_segment_ms=28000;energy=0;reset=1;adaptive_ms=256/384/600",
            DictationDiagnostics.pauseParams(japanese = false, paraformer = true,
                streaming = true, hasRefinement = true, wholeSentenceActive = true))
        // SenseVoice 单独：非流式停顿 600，段上限 6000，用能量停顿。
        assertEquals("min_pause_ms=600;max_segment_ms=6000;energy=1;reset=0;adaptive_ms=256/384/600",
            DictationDiagnostics.pauseParams(japanese = false, paraformer = false,
                streaming = false, hasRefinement = false, wholeSentenceActive = true))
        // 日语 Zipformer：停顿 1000，段上限 20000。
        assertEquals("min_pause_ms=1000;max_segment_ms=20000;energy=0;reset=0;adaptive_ms=256/384/600",
            DictationDiagnostics.pauseParams(japanese = true, paraformer = false,
                streaming = false, hasRefinement = false, wholeSentenceActive = false))
    }

    /** 整句重识别新结果只剩一字、上一遍三字：保留较长那份（段级清噪音规则不适用于整句）。 */
    @Test fun `whole reread shorter than half keeps the longer shown text`() {
        val engine = object : LocalSpeechEngine {
            override val hasRefinement = true
            override val isStreaming = true
            override val lockedChinese = true
            override fun detector(): SpeechDetector = object : SpeechDetector {
                override fun speech(frame: FloatArray) = frame.any { kotlin.math.abs(it) > .03f }
                override fun reset() { }
            }
            override fun accept(samples: FloatArray) = "等着我"
            override fun finishStream() = "等着我"
            override fun refine(samples: FloatArray) = "等着我"
            override fun refinePunctuated(samples: FloatArray) =
                if (samples.size >= 48000) "等。" else "等着我"
            override fun reset() { }
            override fun close() { }
        }
        val s = LocalSpeechSession(engine, {}, {}, wholeSentence = true)
        val loud = ByteArray(48000 * 2) { if (it % 2 == 0) 1600.toByte() else (1600 shr 8).toByte() }
        s.acceptPcm(loud)
        assertEquals("等着我", s.finish())
    }
}
