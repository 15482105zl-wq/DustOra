package com.kingzcheung.xime.speech

import org.junit.Assert.*
import org.junit.Test

/** 只听拿手机的人：定稿前隔离、压预览、失败/超时/异常一律回退原音频不丢字。 */
class SpeakerIsolationTest {
    private fun audio(seconds: Int, value: Float = 0.1f) = FloatArray(seconds * 16000) { value }

    @Test fun `no isolator and short audio skip isolation`() {
        val long = audio(4)
        assertEquals(IsolationOutcome.NO_ISOLATOR, isolateOrOriginal(null, long).outcome)
        var called = false
        val short = audio(2)
        val result = isolateOrOriginal({ called = true; it }, short)
        assertEquals(IsolationOutcome.TOO_SHORT, result.outcome)
        assertFalse("不足 3 秒不白跑模型", called)
        assertSame(short, result.samples)
    }

    @Test fun `valid isolated audio is used`() {
        val input = audio(4)
        val isolated = audio(4, 0.05f)
        val result = isolateOrOriginal({ isolated }, input)
        assertEquals(IsolationOutcome.USED, result.outcome)
        assertSame(isolated, result.samples)
    }

    @Test fun `exception null and invalid output fall back to original`() {
        val input = audio(4)
        assertEquals(IsolationOutcome.FAILED,
            isolateOrOriginal({ throw RuntimeException("boom") }, input).outcome)
        assertEquals(IsolationOutcome.FAILED,
            isolateOrOriginal({ null }, input).outcome)
        // 输出为空、长度差太多、有 NaN、把目标声抹没了，都回退原音频。
        for (bad in listOf(FloatArray(0), audio(2), audio(4).also { it[0] = Float.NaN }, audio(4, 0f))) {
            val result = isolateOrOriginal({ bad }, input)
            assertEquals(IsolationOutcome.INVALID_OUTPUT, result.outcome)
            assertSame(input, result.samples)
        }
    }

    @Test fun `timeout discards isolated audio and falls back`() {
        val input = audio(4)
        var now = 0L
        val result = isolateOrOriginal(
            { now = 10_000; audio(4, 0.05f) }, input, budgetMs = 5_000, nowMs = { now })
        assertEquals(IsolationOutcome.TIMEOUT, result.outcome)
        assertSame(input, result.samples)
    }

    @Test fun `budget scales with audio and is bounded`() {
        assertEquals(5_000L, isolationBudgetMs(1 * 16000))
        assertEquals(6_000L, isolationBudgetMs(3 * 16000))
        assertEquals(20_000L, isolationBudgetMs(10 * 16000))
        assertEquals(60_000L, isolationBudgetMs(5 * 60 * 16000))
    }

    /** 流式预览 + 离线定稿的假引擎：定稿收到什么音频就报什么标记。 */
    private open class Engine : LocalSpeechEngine {
        override val hasRefinement = true
        override val isStreaming = true
        val refinedSizes = java.util.Collections.synchronizedList(mutableListOf<Int>())
        @Volatile var refinedMarker = 0f
        override fun detector(): SpeechDetector = object : SpeechDetector {
            override fun speech(frame: FloatArray) = frame.any { kotlin.math.abs(it) > .03f }
            override fun reset() { }
        }
        override fun accept(samples: FloatArray) = "预"
        override fun finishStream() = "预"
        override fun refine(samples: FloatArray): String {
            refinedSizes.add(samples.size); refinedMarker = samples.firstOrNull() ?: 0f; return "定稿"
        }
        override fun refinePunctuated(samples: FloatArray): String {
            refinedSizes.add(samples.size); refinedMarker = samples.firstOrNull() ?: 0f; return "定稿。"
        }
        override fun reset() { }
        override fun close() { }
    }

    private fun pcm(samples: Int, value: Int) =
        ByteArray(samples * 2) { if (it % 2 == 0) value.toByte() else (value shr 8).toByte() }

    @Test fun `preview is suppressed and final decode hears isolated audio`() {
        val engine = Engine()
        val output = java.util.Collections.synchronizedList(mutableListOf<String>())
        // 隔离把音频换成标记值 0.05（原音频约 0.049），定稿收到标记才算隔离生效。
        val isolator = SpeakerIsolator { FloatArray(it.size) { 0.05f } }
        val s = LocalSpeechSession(engine, { output.add(it) }, {},
            wholeSentence = true, isolator = isolator)
        s.acceptPcm(pcm(4 * 16000, 1600))
        Thread.sleep(300)
        assertFalse("说话中预览不许上屏（里面可能有旁边人的话）", output.any { it.contains("预") })
        assertEquals("定稿。", s.finish())
        assertEquals(0.05f, engine.refinedMarker, 0.0001f)
        assertFalse(output.any { it.contains("预") })
    }

    @Test fun `isolation failure falls back to original audio and still finals`() {
        val engine = Engine()
        val s = LocalSpeechSession(engine, {}, {},
            wholeSentence = true, isolator = { throw RuntimeException("model broken") })
        s.acceptPcm(pcm(4 * 16000, 1600))
        assertEquals("定稿。", s.finish())
        assertTrue("回退原音频定稿，不丢字", engine.refinedSizes.isNotEmpty())
    }

    @Test fun `without isolator preview and final behave as before`() {
        val engine = Engine()
        val output = java.util.Collections.synchronizedList(mutableListOf<String>())
        val s = LocalSpeechSession(engine, { output.add(it) }, {}, wholeSentence = true)
        s.acceptPcm(pcm(4 * 16000, 1600))
        assertEquals("定稿。", s.finish())
        assertTrue(output.any { it.contains("预") })
    }
}
