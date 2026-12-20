package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * 过滤旁人声音声纹门（重写版）：底噪相对人声门限、认人可信度（最响窗口比中位
 * 高 ≥8 dB）、0.5 秒滑动窗判定 + 电平辅助、连续拒绝自恢复、提取异步超时放行。
 * 最高原则：失败/不确定一律放行不丢字。假声纹：正幅是「本人」[1,0]，负幅是「旁人」[0,1]。
 * 认人前先给 1.5 秒静音（按下后停顿再说话），中位电平才低、可信度才过。
 */
class SpeakerFilterGateTest {
    private fun own(samples: Int, amplitude: Float = 0.2f) = FloatArray(samples) { amplitude }
    private fun other(samples: Int, amplitude: Float = 0.2f) = FloatArray(samples) { -amplitude }
    private fun silence(samples: Int) = FloatArray(samples)
    // 按最近 0.5 秒判说话人：滑动窗里混着上一段时，以新增段为准。
    private val signEmbed: (FloatArray) -> FloatArray = { samples ->
        val recent = samples.copyOfRange(maxOf(0, samples.size - 8_000), samples.size)
        if (recent.average() >= 0) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f)
    }

    private class DoneJob(override val result: FloatArray?) : SpeakerEmbedJob {
        override val isDone = true
        override val failed = false
    }

    private class ManualJob : SpeakerEmbedJob {
        override var isDone = false
        override var result: FloatArray? = null
        override val failed = false
        fun complete(print: FloatArray) { result = print; isDone = true }
    }

    /** 同步假提取：提交即完成，判定在同一次 accept 里落。 */
    private fun gate(
        embed: (FloatArray) -> FloatArray? = signEmbed,
        onNotice: () -> Unit = {},
        onFailed: (String) -> Unit = {},
        onRecognized: () -> Unit = {},
        logLine: (String) -> Unit = {},
    ) = SpeakerFilterGate(embed, onNotice, onFailed, onRecognized, logLine,
        submitEmbed = { samples -> DoneJob(runCatching { embed(samples) }.getOrNull()) })

    /**
     * 按下停顿 1.5 秒再说本人：人声攒够 0.75 秒（按 20 ms 帧计 12_160 采样）认人成功，
     * 认人段 36_160 采样原样放行，多出的 640 采样进下一段。
     */
    private fun SpeakerFilterGate.enrollOwn(): List<FloatArray> {
        accept(silence(24_000))
        return accept(own(12_800))
    }

    private fun List<FloatArray>.total() = sumOf { it.size }
    private fun List<FloatArray>.allZero() = all { chunk -> chunk.all { it == 0f } }
    private fun List<FloatArray>.anyNonZero() = any { chunk -> chunk.any { it != 0f } }
    private fun printForSimilarity(s: Float) = floatArrayOf(s, sqrt(1f - s * s))

    @Test fun `enrollment waits for voiced audio, silence does not count`() {
        var recognized = 0
        val gate = gate(onRecognized = { recognized++ })
        assertTrue(gate.accept(silence(24_000)).isEmpty())
        assertTrue(gate.accept(own(8_000)).isEmpty())
        val out = gate.accept(own(4_800))
        assertEquals(36_160, out.total())
        assertTrue(out.anyNonZero())
        assertEquals(1, recognized)
    }

    @Test fun `other segment held then silenced when own passes, summary counts suspect`() {
        val logs = mutableListOf<String>()
        val gate = gate(logLine = { logs.add(it) })
        gate.enrollOwn()
        // 第一段旁人被拒先扣住等下一段，不先送静音（认错人时还能原样放行）。
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)).isEmpty())
        val out = gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        assertEquals(2 * SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, out.total())
        assertTrue(out.first().all { it == 0f })
        assertTrue(out.last().any { it != 0f })
        // 每段日志只记数字：相似度/电平/窗口/判定；滑动窗为最近人声（上限 1.5 秒）。
        assertTrue(logs.any { it.startsWith("speaker_filter_segment sim=0.000") && it.contains("window_ms=1260") && it.contains("decision=block") })
        assertTrue(logs.any { it.startsWith("speaker_filter_segment sim=1.000") && it.contains("decision=pass") })
        gate.flush()
        // 旁人电平与本人一样响：被拦段计入 blocked_self_suspect。
        assertEquals(
            "speaker_filter_summary recognized=1 passed=1 blocked=1 blocked_self_suspect=1 fail_reason=none",
            logs.last())
    }

    @Test fun `two consecutive rejects release both, bypass session and notify`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val gate = gate(onNotice = { notices++ }, onFailed = { failures.add(it) },
            logLine = { logs.add(it) })
        gate.enrollOwn()
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)).isEmpty())
        val out = gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        // 认错人自恢复：两段都原样放行（含段尾多出的 640），不丢字；本次直通并提示。
        assertEquals(2 * SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES + 640, out.total())
        assertTrue(out.anyNonZero())
        assertEquals(1, notices)
        assertEquals(listOf("consecutive_rejects"), failures)
        assertTrue(gate.accept(other(8_000)).anyNonZero())
        gate.flush()
        assertEquals(
            "speaker_filter_summary recognized=1 passed=2 blocked=0 blocked_self_suspect=2 fail_reason=consecutive_rejects",
            logs.last())
    }

    @Test fun `constant movie level never enrolls, bypasses with notice`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val gate = gate(onNotice = { notices++ }, onFailed = { failures.add(it) },
            logLine = { logs.add(it) })
        // 电影声恒定电平：最响窗口比中位高不到 8 dB，攒满 2 秒人声仍不可信。
        var total = 0
        repeat(4) { total += gate.accept(other(8_000, amplitude = 0.05f)).total() }
        assertEquals(32_000, total)
        assertEquals(1, notices)
        assertEquals(listOf("untrusted_enroll"), failures)
        assertTrue(gate.accept(own(8_000)).anyNonZero())
        gate.flush()
        assertEquals(
            "speaker_filter_summary recognized=0 passed=0 blocked=0 blocked_self_suspect=0 fail_reason=untrusted_enroll",
            logs.last())
    }

    @Test fun `embed failure falls back to original audio, notifies, stays off`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val gate = gate(embed = { null }, onNotice = { notices++ },
            onFailed = { failures.add(it) })
        val out = gate.enrollOwn()
        assertEquals(36_800, out.total()) // 认人段 + 多出的 640，失败全原样放行
        assertTrue(out.anyNonZero())
        assertEquals(1, notices)
        assertEquals(listOf("embed_failed"), failures)
        assertTrue(gate.accept(other(8_000)).anyNonZero())
    }

    @Test fun `async embed never blocks accept, timeout releases original and bypasses`() {
        val jobs = ArrayDeque<ManualJob>()
        var notices = 0
        val failures = mutableListOf<String>()
        var clock = 0L
        val gate = SpeakerFilterGate(signEmbed,
            onNotice = { notices++ }, onFailed = { failures.add(it) },
            submitEmbed = { ManualJob().also { jobs.addLast(it) } },
            nowMs = { clock })
        // 认人提取没回来：accept 立刻返回（音频缓冲不丢），不阻塞音频链路。
        gate.accept(silence(24_000))
        assertTrue(gate.accept(own(12_800)).isEmpty())
        jobs.removeFirst().complete(floatArrayOf(1f, 0f))
        val enrolled = gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        assertEquals(36_160, enrolled.total())
        // 段判定提取卡住超过超时：原样放行、本次直通并提示。
        clock += SPEAKER_FILTER_EMBED_TIMEOUT_MS + 1
        val out = gate.accept(silence(1_600))
        assertTrue(out.anyNonZero())
        assertEquals(1, notices)
        assertEquals(listOf("embed_timeout"), failures)
        assertTrue(gate.accept(other(8_000)).anyNonZero())
    }

    @Test fun `grey zone similarity passes at self level, blocks when much quieter`() {
        val prints = ArrayDeque(listOf(
            floatArrayOf(1f, 0f),
            printForSimilarity(0.375f), // 灰区 + 电平接近本人 → 放行
            printForSimilarity(0.375f), // 灰区 + 电平低很多 → 拦
            floatArrayOf(1f, 0f),
        ))
        val logs = mutableListOf<String>()
        val gate = gate(embed = { prints.removeFirst() }, logLine = { logs.add(it) })
        gate.enrollOwn()
        assertTrue(gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)).anyNonZero())
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.02f)).isEmpty())
        val out = gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        assertTrue(out.first().all { it == 0f })
        assertTrue(logs.any { it.contains("decision=pass_level") })
        assertTrue(logs.any { it.contains("decision=block") })
    }

    @Test fun `centroid updates only from high similarity segments`() {
        val prints = ArrayDeque(listOf(
            floatArrayOf(1f, 0f),
            printForSimilarity(0.5f),  // 过阈值放行，但 <0.55 不更新声纹
            printForSimilarity(0.5f),  // 声纹没动，相似度还是 0.5
            printForSimilarity(0.6f),  // ≥0.55 更新
            printForSimilarity(0.6f),  // 声纹靠过来，相似度高于 0.6
        ))
        val logs = mutableListOf<String>()
        val gate = gate(embed = { prints.removeFirst() }, logLine = { logs.add(it) })
        gate.enrollOwn()
        repeat(4) { gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)) }
        val sims = logs.filter { it.startsWith("speaker_filter_segment") }
            .map { it.substringAfter("sim=").substringBefore(' ').toFloat() }
        assertEquals(4, sims.size)
        assertEquals(0.5f, sims[0], 0.001f)
        assertEquals(0.5f, sims[1], 0.001f)
        assertEquals(0.6f, sims[2], 0.001f)
        assertTrue(sims[3] > 0.6f)
    }

    @Test fun `soft speech above noise floor counts as voiced`() {
        var recognized = 0
        val gate = gate(onRecognized = { recognized++ })
        gate.accept(silence(24_000))
        // RMS 0.005（-46 dBFS）低于旧版写死门限 0.006；底噪相对门限下算人声。
        val out = gate.accept(own(12_800, amplitude = 0.005f))
        assertEquals(1, recognized)
        assertTrue(out.anyNonZero())
    }

    @Test fun `loudest speaker in enrollment window is the target`() {
        val gate = gate()
        gate.accept(silence(24_000))
        gate.accept(own(4_000, amplitude = 0.02f))
        gate.accept(other(8_800, amplitude = 0.2f))
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)).anyNonZero())
        // 本人轻声段被拒先扣住；松手收尾不确定一律放行，不丢字。
        assertTrue(gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.02f)).isEmpty())
        assertTrue(gate.flush().anyNonZero())
    }

    @Test fun `short utterance before enrollment flushes original without failure notice`() {
        var notices = 0
        val logs = mutableListOf<String>()
        val gate = gate(onNotice = { notices++ }, logLine = { logs.add(it) })
        assertTrue(gate.accept(own(4_000)).isEmpty())
        val out = gate.flush()
        assertEquals(4_000, out.total())
        assertTrue(out.anyNonZero())
        assertEquals(0, notices)
        assertEquals(
            "speaker_filter_summary recognized=0 passed=0 blocked=0 blocked_self_suspect=0 fail_reason=too_short",
            logs.last())
    }

    @Test fun `disable flushes buffered original and passes through`() {
        val logs = mutableListOf<String>()
        val gate = gate(logLine = { logs.add(it) })
        gate.enrollOwn()
        assertTrue(gate.accept(other(4_000)).isEmpty())
        val flushed = gate.disable()
        assertEquals(4_640, flushed.total()) // 认人多出的 640 + 这截 4_000
        assertTrue(flushed.anyNonZero())
        assertTrue(gate.accept(other(8_000)).anyNonZero())
        gate.flush()
        assertTrue(logs.last().contains("fail_reason=disabled_by_user"))
    }

    @Test fun `mostly silence segment passes without judging`() {
        var embeds = 0
        val gate = gate(embed = { embeds++; signEmbed(it) })
        gate.enrollOwn()
        val out = gate.accept(silence(SPEAKER_FILTER_SEGMENT_MAX_SAMPLES))
        assertEquals(SPEAKER_FILTER_SEGMENT_MAX_SAMPLES, out.total())
        assertEquals(1, embeds)
    }

    @Test fun `no samples lost across enrollment segments and flush`() {
        val gate = gate()
        var fed = 0
        var got = 0
        fun feed(samples: FloatArray) { fed += samples.size; got += gate.accept(samples).total() }
        feed(silence(10_000))
        feed(own(20_000))
        feed(other(16_000))
        feed(own(9_999))
        feed(silence(3_333))
        got += gate.flush().total()
        assertEquals(fed, got)
    }
}
