package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 过滤旁人声音声纹门：累计 0.75 秒人声认音量最大的人，之后按段比对，
 * 不像的置静音；提取失败/没认成人一律原样放行，绝不丢字。
 * 假声纹：正幅音频是「本人」[1,0]，负幅是「旁人」[0,1]。
 */
class SpeakerFilterGateTest {
    private fun own(samples: Int, amplitude: Float = 0.1f) = FloatArray(samples) { amplitude }
    private fun other(samples: Int, amplitude: Float = 0.1f) = FloatArray(samples) { -amplitude }
    private fun silence(samples: Int) = FloatArray(samples)
    private val signEmbed: (FloatArray) -> FloatArray = { samples ->
        if (samples.average() >= 0) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f)
    }

    private fun List<FloatArray>.total() = sumOf { it.size }
    private fun List<FloatArray>.allZero() = all { chunk -> chunk.all { it == 0f } }
    private fun List<FloatArray>.anyNonZero() = any { chunk -> chunk.any { it != 0f } }

    @Test fun `enrollment waits for 0_75s of voiced audio, silence does not count`() {
        val gate = SpeakerFilterGate(signEmbed)
        assertTrue(gate.accept(silence(16000)).isEmpty())
        assertTrue(gate.accept(own(8000)).isEmpty())
        val out = gate.accept(own(4000))
        assertEquals(16000 + 12000, out.total())
        assertTrue(out.anyNonZero())
    }

    @Test fun `other speaker segment is silenced, own passes, two rejects hint once`() {
        var hints = 0
        val similarities = mutableListOf<Float>()
        val gate = SpeakerFilterGate(signEmbed, onRejectedTwice = { hints++ },
            logSimilarity = { similarities.add(it) })
        gate.accept(own(SPEAKER_FILTER_ENROLL_VOICED_SAMPLES))
        val rejected1 = gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        assertEquals(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, rejected1.total())
        assertTrue(rejected1.allZero())
        assertEquals(0, hints)
        val rejected2 = gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        assertTrue(rejected2.allZero())
        assertEquals(1, hints)
        val passed = gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        assertTrue(passed.anyNonZero())
        // 日志只记相似度数字：旁人 0、本人 1。
        assertEquals(listOf(0f, 0f, 1f), similarities)
    }

    @Test fun `loudest speaker in enrollment is the target`() {
        val gate = SpeakerFilterGate(signEmbed)
        // 先轻声本人 0.25 秒，再大声旁人 0.5 秒：认音量最大的旁人（锁错的已知风险）。
        gate.accept(own(4000, amplitude = 0.02f))
        gate.accept(other(8000, amplitude = 0.2f))
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)).anyNonZero())
        assertTrue(gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)).allZero())
    }

    @Test fun `embed failure falls back to original audio and stays off`() {
        val gate = SpeakerFilterGate({ null })
        val out = gate.accept(own(SPEAKER_FILTER_ENROLL_VOICED_SAMPLES))
        assertTrue(out.anyNonZero())
        assertTrue(gate.accept(other(8000)).anyNonZero())
    }

    @Test fun `short utterance before enrollment flushes original`() {
        val gate = SpeakerFilterGate(signEmbed)
        assertTrue(gate.accept(own(4000)).isEmpty())
        val out = gate.flush()
        assertEquals(4000, out.total())
        assertTrue(out.anyNonZero())
    }

    @Test fun `disable flushes buffered original and passes through`() {
        val gate = SpeakerFilterGate(signEmbed)
        gate.accept(own(SPEAKER_FILTER_ENROLL_VOICED_SAMPLES))
        assertTrue(gate.accept(other(4000)).isEmpty())
        val flushed = gate.disable()
        assertEquals(4000, flushed.total())
        assertTrue(flushed.anyNonZero())
        assertTrue(gate.accept(other(8000)).anyNonZero())
    }

    @Test fun `confirmed segments slide the voiceprint toward the speaker`() {
        val prints = ArrayDeque(listOf(
            floatArrayOf(1f, 0f),
            floatArrayOf(0.6f, 0.8f),
            floatArrayOf(0.6f, 0.8f),
        ))
        val similarities = mutableListOf<Float>()
        val gate = SpeakerFilterGate({ prints.removeFirst() },
            logSimilarity = { similarities.add(it) })
        gate.accept(own(SPEAKER_FILTER_ENROLL_VOICED_SAMPLES))
        assertTrue(gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)).anyNonZero())
        assertTrue(gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)).anyNonZero())
        assertEquals(2, similarities.size)
        assertTrue(similarities[1] > similarities[0])
    }

    @Test fun `mostly silence segment passes without judging`() {
        var embeds = 0
        val gate = SpeakerFilterGate({ embeds++; signEmbed(it) })
        gate.accept(own(SPEAKER_FILTER_ENROLL_VOICED_SAMPLES))
        val out = gate.accept(silence(SPEAKER_FILTER_SEGMENT_MAX_SAMPLES))
        assertEquals(SPEAKER_FILTER_SEGMENT_MAX_SAMPLES, out.total())
        assertEquals(1, embeds)
    }
}
