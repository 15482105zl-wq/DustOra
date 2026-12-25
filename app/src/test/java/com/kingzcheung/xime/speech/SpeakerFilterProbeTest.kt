package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 过滤旁人声音「测一测（实验）」：面板状态只吃声纹门报出的段数字，
 * 汇总按段最后下场计数（扣住段改直通时按同一序号覆盖），空状态不崩。
 * 声纹门集成部分用与 SpeakerFilterGateTest 相同的假声纹：
 * 正幅是本人 [1,0]，负幅是旁人 [0,1]；本人幅度 0.2，旁人 0.08 约低 8 dB 走声纹判定。
 */
class SpeakerFilterProbeTest {
    private fun segment(
        index: Int,
        decision: SpeakerFilterDecision,
        similarity: Float? = 0.5f,
        gapDb: Float = 0f,
        code: String = "pass",
    ) = SpeakerFilterSegmentEvent(index, similarity, gapDb, decision, code)

    @Test fun `empty state counts zero and texts do not crash`() {
        val state = SpeakerFilterProbeState()
        assertEquals(0, state.total)
        assertEquals(0, state.passed)
        assertEquals(0, state.blocked)
        assertEquals(0, state.bypassedSegments)
        assertEquals("一共测了 0 段：通过 0 段，拦下 0 段，没判断出来直接放过去 0 段", speakerFilterSummaryLine(state))
        assertEquals("还没开始，按住下面按钮说话",
            speakerFilterProbeStatusText(state, heldMs = 0, recording = false))
        assertEquals("认人中，已等 1.5 秒",
            speakerFilterProbeStatusText(state, heldMs = 1_500, recording = true))
    }

    @Test fun `summary counts final disposition, held block overwritten by bypass`() {
        var state = SpeakerFilterProbeState()
            .applySegment(segment(0, SpeakerFilterDecision.PASS))
            .applySegment(segment(1, SpeakerFilterDecision.BLOCK, code = "block"))
            .applySegment(segment(2, SpeakerFilterDecision.BLOCK, code = "block"))
        assertEquals(3, state.total)
        assertEquals(1, state.passed)
        assertEquals(2, state.blocked)
        assertEquals(0, state.bypassedSegments)
        // 连续两段被拒自恢复：两段下场改直通，按同一序号覆盖，不重复计数。
        state = state
            .applySegment(segment(1, SpeakerFilterDecision.BYPASS, code = "block"))
            .applySegment(segment(2, SpeakerFilterDecision.BYPASS, code = "block"))
        assertEquals(3, state.total)
        assertEquals(1, state.passed)
        assertEquals(0, state.blocked)
        assertEquals(2, state.bypassedSegments)
        assertEquals("一共测了 3 段：通过 1 段，拦下 0 段，没判断出来直接放过去 2 段", speakerFilterSummaryLine(state))
    }

    @Test fun `segments stay sorted by index whatever order events arrive`() {
        val state = SpeakerFilterProbeState()
            .applySegment(segment(2, SpeakerFilterDecision.PASS))
            .applySegment(segment(0, SpeakerFilterDecision.PASS))
            .applySegment(segment(1, SpeakerFilterDecision.BLOCK))
        assertEquals(listOf(0, 1, 2), state.segments.map { it.index })
        assertEquals(listOf(1, 2), state.segments.takeLast(2).map { it.index })
    }

    @Test fun `segment line says similarity and volume in everyday words`() {
        assertEquals("第 3 段：像你的声音 62%，音量比你低 8.0 分贝，拦下了",
            speakerFilterSegmentLine(segment(2, SpeakerFilterDecision.BLOCK, 0.623f, 8.04f, "block")))
        // 只看音量判的段没比声音；音量比本人高写「高」，不写带符号的电平差。
        assertEquals("第 1 段：没比声音，只看了音量，音量比你高 1.3 分贝，通过了",
            speakerFilterSegmentLine(segment(0, SpeakerFilterDecision.PASS, null, -1.26f, "pass_level_fast")))
        assertEquals("第 2 段：没比声音，只看了音量，音量比你低 20.0 分贝，没判断出来，直接放过去了",
            speakerFilterSegmentLine(segment(1, SpeakerFilterDecision.BYPASS, null, 20f, "bypass")))
        assertEquals("第 1 段：像你的声音 90%，音量和你差不多，通过了",
            speakerFilterSegmentLine(segment(0, SpeakerFilterDecision.PASS, 0.9f, 0f, "pass")))
    }

    @Test fun `status and fail reason texts cover recognized bypass and too short`() {
        val recognized = SpeakerFilterProbeState(recognized = true)
        assertEquals("已认到本人（按住 2.0 秒）",
            speakerFilterProbeStatusText(recognized, heldMs = 2_000, recording = true))
        val bypassed = recognized.applyStatus(
            SpeakerFilterStatusEvent(true, 0, null, "consecutive_rejects"))
        assertTrue(bypassed.bypassed)
        assertTrue(bypassed.recognized)
        assertTrue(speakerFilterProbeStatusText(bypassed, 3_000, true)
            .startsWith("没判断出来，后面的声音直接放过去了：连续两段没认出本人"))
        val tooShort = SpeakerFilterProbeState()
            .applyFinished(SpeakerFilterSummary(false, 0, 0, 0, "too_short"))
        assertFalse(tooShort.bypassed)
        assertTrue(speakerFilterProbeStatusText(tooShort, 1_000, false)
            .startsWith("没认到人：说话太短"))
        assertEquals("无", speakerFilterFailReasonText(null))
        assertEquals("分不出离手机最近的人（可能只有电影声或多人同时说话）",
            speakerFilterFailReasonText("untrusted_enroll"))
    }

    // ---- 声纹门集成：事件来自正式判定本身，不另做判定 ----

    private fun own(samples: Int, amplitude: Float = 0.2f) = FloatArray(samples) { amplitude }
    private fun other(samples: Int, amplitude: Float = 0.08f) = FloatArray(samples) { -amplitude }
    private fun silence(samples: Int) = FloatArray(samples)
    private val signEmbed: (FloatArray) -> FloatArray = { samples ->
        val recent = samples.copyOfRange(maxOf(0, samples.size - 8_000), samples.size)
        if (recent.average() >= 0) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f)
    }

    private class DoneJob(override val result: FloatArray?) : SpeakerEmbedJob {
        override val isDone = true
        override val failed = false
    }

    private class FailingJob : SpeakerEmbedJob {
        override val isDone = true
        override val result: FloatArray? = null
        override val failed = true
    }

    /** 同步假提取的门，段/状态/汇总事件喂进面板状态，和设置页同一条数据流。 */
    private inner class Probe {
        var state = SpeakerFilterProbeState()
        val gate = SpeakerFilterGate(
            embed = { samples -> signEmbed(samples) },
            onSegment = { state = state.applySegment(it) },
            onStatus = { state = state.applyStatus(it) },
            onFinished = { state = state.applyFinished(it) },
            submitEmbed = { samples -> DoneJob(signEmbed(samples)) },
        )

        fun enrollOwn() {
            gate.accept(silence(24_000))
            gate.accept(own(12_800))
        }
    }

    @Test fun `gate events count pass and blocked segments with similarity and gap`() {
        val probe = Probe()
        probe.enrollOwn()
        assertTrue(probe.state.recognized)
        probe.gate.accept(own(8_000)) // 本人电平对得上：电平快速放行，没相似度
        probe.gate.accept(other(8_000)) // 旁人低约 8 dB：声纹判拦，先扣住
        probe.gate.accept(own(8_000)) // 本人放行，扣住段证实旁人、静音下送
        probe.gate.flush()
        val state = probe.state
        assertTrue(state.finished)
        assertEquals(null, state.failReason)
        assertEquals(3, state.total)
        assertEquals(2, state.passed)
        assertEquals(1, state.blocked)
        assertEquals(0, state.bypassedSegments)
        assertEquals(null, state.segments[0].similarity)
        assertEquals("pass_level_fast", state.segments[0].code)
        assertEquals(0f, state.segments[1].similarity)
        assertTrue(state.segments[1].levelGapDb in 6f..10f)
        assertEquals(SpeakerFilterDecision.BLOCK, state.segments[1].decision)
    }

    @Test fun `gate consecutive rejects overwrite both segments to bypass with reason`() {
        val probe = Probe()
        probe.enrollOwn()
        probe.gate.accept(other(8_000))
        probe.gate.accept(other(8_000)) // 连续两段被拒：自恢复直通，两段原样放行
        probe.gate.accept(own(8_000)) // 直通之后不再分段判定
        probe.gate.flush()
        val state = probe.state
        assertTrue(state.recognized)
        assertTrue(state.bypassed)
        assertEquals("consecutive_rejects", state.failReason)
        assertEquals(2, state.total)
        assertEquals(0, state.passed)
        assertEquals(0, state.blocked)
        assertEquals(2, state.bypassedSegments)
    }

    @Test fun `gate too short finishes with zero segments and enroll failure reason`() {
        val probe = Probe()
        probe.gate.accept(silence(16_000))
        probe.gate.flush()
        val state = probe.state
        assertTrue(state.finished)
        assertFalse(state.recognized)
        assertEquals("too_short", state.failReason)
        assertEquals(0, state.total)
        assertEquals("一共测了 0 段：通过 0 段，拦下 0 段，没判断出来直接放过去 0 段", speakerFilterSummaryLine(state))
    }

    @Test fun `gate model load failure reports bypass reason before any segment`() {
        var state = SpeakerFilterProbeState()
        val gate = SpeakerFilterGate(
            embed = { samples -> signEmbed(samples) },
            onSegment = { state = state.applySegment(it) },
            onStatus = { state = state.applyStatus(it) },
            onFinished = { state = state.applyFinished(it) },
            submitEmbed = { samples -> DoneJob(signEmbed(samples)) },
            warmup = {},
            submitWarmup = { FailingJob() },
        )
        gate.warmUp()
        gate.accept(own(8_000))
        gate.flush()
        assertTrue(state.bypassed)
        assertFalse(state.recognized)
        assertEquals("model_load_failed", state.failReason)
        assertEquals(0, state.total)
    }

    @Test fun `plain lines say result in everyday words`() {
        var state = SpeakerFilterProbeState(recognized = true, finished = true)
        repeat(4) { state = state.applySegment(SpeakerFilterSegmentEvent(it, 0.8f, 0f, SpeakerFilterDecision.PASS, "pass")) }
        state = state.applySegment(SpeakerFilterSegmentEvent(4, 0.1f, 20f, SpeakerFilterDecision.BLOCK, "block"))
        assertEquals(listOf("一共测了 5 段：通过 4 段，拦下 1 段"),
            speakerFilterProbePlainLines(state))
        // 没判断出来直接放过去的段和拿不准的段都要写出来，四样对得上账。
        val bypassed = state.copy(blockedSelfSuspect = 1)
            .applySegment(SpeakerFilterSegmentEvent(5, null, 0f, SpeakerFilterDecision.BYPASS, "bypass"))
            .applySegment(SpeakerFilterSegmentEvent(6, null, 0f, SpeakerFilterDecision.BYPASS, "bypass"))
        assertEquals(listOf("一共测了 7 段：通过 4 段，拦下 1 段",
            "没判断出来、直接放过去 2 段；有 1 段拿不准是不是你自己"),
            speakerFilterProbePlainLines(bypassed))
        val notHeard = SpeakerFilterProbeState(finished = true, recognized = false)
        assertEquals(listOf("没听到你的声音，声音太小或太远，试着离手机近一点，或关掉近场降噪"),
            speakerFilterProbePlainLines(notHeard))
    }
}
