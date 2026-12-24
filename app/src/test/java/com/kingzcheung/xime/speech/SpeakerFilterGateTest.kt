package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * 过滤旁人声音声纹门：认人期音频整块原样下送只留拷贝帧、认人不可信每 0.25 秒重试最多等 3 秒、
 * 电平快速放行（±4 dB 不等声纹；电平差再大也提取声纹，相似度<0.30才拦）、0.5 秒滑动窗声纹判定
 * + 电平辅助、连续拒绝自恢复（电平快速静音同样计入）、预热加载不计入判定超时、
 * 提取异步超时放行。最高原则：失败/不确定一律放行不丢字。
 * 假声纹：正幅是「本人」[1,0]，负幅是「旁人」[0,1]。本人电平为幅度 0.2
 *（约 -14 dBFS）；幅度 0.11 约低 5.2 dB、0.08 约低 8 dB（都走声纹判定），
 * 幅度 0.02 约低 20 dB（走声纹判定）。认人前先给 1.5 秒静音（按下后停顿
 * 再说话），中位电平才低、可信度才过。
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

    private class WarmupJob(private val task: () -> Unit) : SpeakerEmbedJob {
        override var isDone = false
        override val result: FloatArray? = null
        override val failed = false
        fun complete() { task(); isDone = true }
    }

    private class FailingJob : SpeakerEmbedJob {
        override val isDone = true
        override val result: FloatArray? = null
        override val failed = true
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
     * 按下停顿 1.5 秒再说本人：两截输入都整块原样下送（认人不扣音频），
     * 人声攒够 0.75 秒认人成功，之后只判新到的段。
     */
    private fun SpeakerFilterGate.enrollOwn(): List<FloatArray> {
        assertEquals(24_000, accept(silence(24_000)).total())
        return accept(own(12_800))
    }

    private fun List<FloatArray>.total() = sumOf { it.size }
    private fun List<FloatArray>.flatten() = FloatArray(total()).also { all ->
        var offset = 0
        forEach { it.copyInto(all, offset); offset += it.size }
    }
    private fun List<FloatArray>.anyNonZero() = any { chunk -> chunk.any { it != 0f } }
    private fun printForSimilarity(s: Float) = floatArrayOf(s, sqrt(1f - s * s))

    @Test fun `enrollment passes audio through immediately, input equals output`() {
        var recognized = 0
        val gate = gate(onRecognized = { recognized++ })
        // 认人期不扣音频：静音、本人声都整块原样下送，输入多少输出多少。
        assertEquals(24_000, gate.accept(silence(24_000)).total())
        assertEquals(8_000, gate.accept(own(8_000)).total())
        val out = gate.accept(own(4_800))
        assertEquals(4_800, out.total())
        assertTrue(out.anyNonZero())
        assertEquals(1, recognized)
        // 认人成功后没有扣住的旧音频，收尾不重复给。
        assertTrue(gate.flush().isEmpty())
    }

    @Test fun `enrollment wait passes through in order, disable and flush do not repeat`() {
        val jobs = ArrayDeque<ManualJob>()
        val gate = SpeakerFilterGate(signEmbed,
            submitEmbed = { ManualJob().also { jobs.addLast(it) } })
        val fed = ArrayList<Float>()
        val got = ArrayList<Float>()
        fun feed(samples: FloatArray) {
            fed.addAll(samples.toList())
            val out = gate.accept(samples)
            assertEquals(samples.size, out.total())
            got.addAll(out.flatten().toList())
        }
        feed(silence(24_000))
        feed(own(12_800)) // 认人提取提交，判定没回来
        feed(other(5_000)) // ENROLL_WAIT 期间同样整块原样下送，不回头判
        feed(own(3_333))
        assertEquals(fed, got)
        jobs.removeFirst().complete(floatArrayOf(1f, 0f))
        // 认人成功后的新段才判定：这截静音段还没下送，disable 只给这一截。
        assertTrue(gate.accept(silence(1_600)).isEmpty())
        assertEquals(1_600, gate.disable().total())
        assertTrue(gate.flush().isEmpty())
    }

    @Test fun `flush during enrollment wait gives nothing twice`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val jobs = ArrayDeque<ManualJob>()
        val gate = SpeakerFilterGate(signEmbed,
            onNotice = { notices++ }, onFailed = { failures.add(it) },
            logLine = { logs.add(it) },
            submitEmbed = { ManualJob().also { jobs.addLast(it) } })
        assertEquals(24_000, gate.accept(silence(24_000)).total())
        assertEquals(12_800, gate.accept(own(12_800)).total())
        // 松手时认人判定没回来：音频早已下送，flush 不重复给，只落失败提示。
        assertTrue(gate.flush().isEmpty())
        assertEquals(1, notices)
        assertEquals(listOf("embed_timeout"), failures)
        assertTrue(logs.last().startsWith("speaker_filter_summary recognized=0 passed=0 blocked=0 blocked_self_suspect=0 fail_reason=embed_timeout"))
    }

    @Test fun `other segment held then silenced when own passes, summary counts suspect`() {
        val logs = mutableListOf<String>()
        val gate = gate(logLine = { logs.add(it) })
        gate.enrollOwn()
        // 幅度 0.11 比本人低约 5.2 dB，走声纹判定；旁人被拒先扣住等下一段，
        // 不先送静音（认错人时还能原样放行）。
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.11f)).isEmpty())
        val out = gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.11f))
        assertEquals(2 * SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, out.total())
        assertTrue(out.first().all { it == 0f })
        assertTrue(out.last().any { it != 0f })
        // 每段日志只记数字：相似度/电平/窗口/判定；滑动窗为最近人声（上限 1.5 秒）。
        assertTrue(logs.any { it.startsWith("speaker_filter_segment sim=0.000") && it.contains("window_ms=1260") && it.contains("decision=block") })
        assertTrue(logs.any { it.startsWith("speaker_filter_segment sim=1.000") && it.contains("decision=pass") })
        assertTrue(gate.flush().isEmpty())
        // 旁人电平接近本人：被拦段计入 blocked_self_suspect。
        assertTrue(logs.last().startsWith("speaker_filter_summary recognized=1 passed=1 blocked=1 blocked_self_suspect=1 fail_reason=none"))
    }

    @Test fun `two consecutive rejects release both, bypass session and notify`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val gate = gate(onNotice = { notices++ }, onFailed = { failures.add(it) },
            logLine = { logs.add(it) })
        gate.enrollOwn()
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.11f)).isEmpty())
        val out = gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.11f))
        // 认错人自恢复：两段都原样放行，不丢字；本次直通并提示。
        assertEquals(2 * SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, out.total())
        assertTrue(out.anyNonZero())
        assertEquals(1, notices)
        assertEquals(listOf("consecutive_rejects"), failures)
        assertTrue(gate.accept(other(8_000)).anyNonZero())
        assertTrue(gate.flush().isEmpty())
        assertTrue(logs.last().startsWith("speaker_filter_summary recognized=1 passed=2 blocked=0 blocked_self_suspect=2 fail_reason=consecutive_rejects"))
    }

    @Test fun `far other judged by voiceprint and blocked, near own fast passes`() {
        var embeds = 0
        val logs = mutableListOf<String>()
        val gate = gate(embed = { embeds++; signEmbed(it) }, logLine = { logs.add(it) })
        gate.enrollOwn()
        assertEquals(1, embeds)
        // 旁人低约 20 dB：不再只按电平拦，提取声纹相似度 0 才拦，先扣住。
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.02f)).isEmpty())
        assertEquals(2, embeds)
        assertTrue(logs.none { it.contains("block_level_fast") })
        val out = gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        assertEquals(2 * SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, out.total())
        assertTrue(out.first().all { it == 0f })
        assertTrue(logs.any { it.contains("decision=pass_level_fast") })
        assertTrue(gate.flush().isEmpty())
        assertTrue(logs.last().startsWith("speaker_filter_summary recognized=1 passed=1 blocked=1"))
        assertTrue(logs.last().contains("blocked_details=gap"))
    }

    @Test fun `two consecutive far rejects release both and bypass`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val gate = gate(onNotice = { notices++ }, onFailed = { failures.add(it) })
        gate.enrollOwn()
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.02f)).isEmpty())
        val out = gate.accept(other(9_000, amplitude = 0.02f))
        assertEquals(17_000, out.total())
        assertEquals(1, notices)
        assertEquals(listOf("consecutive_rejects"), failures)
    }

    @Test fun `embed reject then far reject also bypasses`() {
        val failures = mutableListOf<String>()
        val gate = gate(onFailed = { failures.add(it) })
        gate.enrollOwn()
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.11f)).isEmpty())
        val out = gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.02f))
        assertEquals(2 * SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, out.total())
        assertEquals(listOf("consecutive_rejects"), failures)
    }

    @Test fun `constant movie level waits three seconds of retries before bypass`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val gate = gate(onNotice = { notices++ }, onFailed = { failures.add(it) },
            logLine = { logs.add(it) })
        // 电影声恒定电平：最响窗口比中位高不到 8 dB，不马上直通——认人期音频
        // 已原样下送，每 0.25 秒重试一次可信度，等满 3 秒仍不可信才直通。
        assertEquals(16_000, gate.accept(other(16_000, amplitude = 0.05f)).total())
        assertTrue(failures.isEmpty())
        assertEquals(0, notices)
        assertEquals(48_000, gate.accept(other(48_000, amplitude = 0.05f)).total())
        assertEquals(1, notices)
        assertEquals(listOf("untrusted_enroll"), failures)
        // 每次重试一行只记数字：窗口/中位/差值/是否可信/已等毫秒/人声占比。
        val tries = logs.filter { it.startsWith("speaker_filter_enroll_try ") }
        assertTrue(tries.size >= 10)
        assertTrue(tries.all { it.contains("credible=0") && it.contains("gap_db=0.0") })
        assertTrue(tries.first().contains("waited_ms=0"))
        assertTrue(tries.last().substringAfter("waited_ms=").substringBefore(' ').toLong() >= 3_000)
        assertTrue(gate.accept(own(8_000)).anyNonZero())
        assertTrue(gate.flush().isEmpty())
        assertTrue(logs.last().startsWith("speaker_filter_summary recognized=0 passed=0 blocked=0 blocked_self_suspect=0 fail_reason=untrusted_enroll"))
    }

    @Test fun `enrollment retry succeeds when the near speaker starts later`() {
        var recognized = 0
        val failures = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val gate = gate(onFailed = { failures.add(it) }, onRecognized = { recognized++ },
            logLine = { logs.add(it) })
        // 先只有恒定电影声（不可信、开始等），1 秒后本人凑近说话：重试时最响
        // 窗口是本人、比中位高够 8 dB 且人声占比够一半，认人成功不直通。
        gate.accept(other(16_000, amplitude = 0.05f))
        gate.accept(other(16_000, amplitude = 0.05f))
        assertEquals(0, recognized)
        gate.accept(own(16_000, amplitude = 0.4f))
        assertEquals(1, recognized)
        assertTrue(failures.isEmpty())
        val tries = logs.filter { it.startsWith("speaker_filter_enroll_try ") }
        assertTrue(tries.any { it.contains("credible=0") })
        assertTrue(tries.last().contains("credible=1"))
        assertTrue(tries.last().substringAfter("waited_ms=").substringBefore(' ').toLong() > 0)
        // 认人成功一行：本人电平（人声帧中位数）与窗口人声占比，只记数字。
        assertTrue(logs.any { it.startsWith("speaker_filter_enrolled self_db=") && it.contains("voiced_ratio=") })
    }

    @Test fun `self level is the median voiced frame level not the loudest window`() {
        val logs = mutableListOf<String>()
        val gate = gate(logLine = { logs.add(it) })
        gate.accept(silence(24_000))
        // 本人帧电平一半 -8 dB（幅度 0.4）、一半 -20 dB（幅度 0.1）交替：
        // 人声帧中位数是 -8.0，最响窗口能量电平约 -10.7，日志应记中位数。
        repeat(20) {
            gate.accept(own(320, amplitude = 0.4f))
            gate.accept(own(320, amplitude = 0.1f))
        }
        assertTrue(logs.any { it == "speaker_filter_enrolled self_db=-8.0 voiced_ratio=1.00" })
    }

    @Test fun `quiet own speech at minus 42 db still enrolls`() {
        var recognized = 0
        val gate = gate(onRecognized = { recognized++ })
        gate.accept(silence(24_000))
        // 幅度 0.008 约 -42 dBFS，0.006 约 -44.4 dBFS：整段小声仍算人声、能认人。
        gate.accept(own(12_800, amplitude = 0.008f))
        assertEquals(1, recognized)
    }

    @Test fun `loud then quiet own speech is not blocked and self level follows`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val gate = gate(onNotice = { notices++ }, onFailed = { failures.add(it) },
            logLine = { logs.add(it) })
        gate.enrollOwn() // 本人幅度 0.2 约 -14 dB
        // 先大后小降 20 dB：相似度 1 放行，不拦、不直通提示；本人电平跟随降低。
        assertTrue(gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.02f)).anyNonZero())
        assertTrue(gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.02f)).anyNonZero())
        assertEquals(0, notices)
        assertTrue(failures.isEmpty())
        val selfLevels = logs.filter { it.startsWith("speaker_filter_segment") }
            .map { it.substringAfter("self_db=").substringBefore(' ').toFloat() }
        assertTrue(selfLevels.last() < selfLevels.first() - 5f)
        gate.flush()
        assertTrue(logs.last().contains("blocked=0"))
        assertTrue(logs.last().contains("threshold_db="))
        assertTrue(logs.last().contains("enroll_window_db="))
    }

    @Test fun `movie sound ten db lower with similarity 0_2 is blocked`() {
        val prints = ArrayDeque(listOf(floatArrayOf(1f, 0f), printForSimilarity(0.2f)))
        val logs = mutableListOf<String>()
        val gate = gate(embed = { prints.removeFirst() }, logLine = { logs.add(it) })
        gate.enrollOwn()
        // 电影声幅度 0.063 约 -24 dB，低约 10 dB，相似度 0.2 < 0.30 拦下扣住。
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.063f)).isEmpty())
        val out = gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        assertTrue(out.first().all { it == 0f })
        assertTrue(logs.any { it.contains("sim=0.200") && it.contains("decision=block") })
    }

    @Test fun `embed failure falls back to original audio, notifies, stays off`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val gate = gate(embed = { null }, onNotice = { notices++ },
            onFailed = { failures.add(it) })
        val out = gate.enrollOwn()
        assertEquals(12_800, out.total()) // 认人期整块下送，失败也不重复给
        assertTrue(out.anyNonZero())
        assertEquals(1, notices)
        assertEquals(listOf("embed_failed"), failures)
        assertTrue(gate.accept(other(8_000)).anyNonZero())
        assertTrue(gate.flush().isEmpty())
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
        // 认人提取没回来：accept 整块原样下送，不阻塞音频链路。
        assertEquals(24_000, gate.accept(silence(24_000)).total())
        assertEquals(12_800, gate.accept(own(12_800)).total())
        jobs.removeFirst().complete(floatArrayOf(1f, 0f))
        // 认人后的新段走声纹判定（幅度 0.11），判定没回来先扣住这一段。
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.11f)).isEmpty())
        // 段判定提取卡住超过超时：扣住段原样放行、本次直通并提示，这截也原样给。
        clock += SPEAKER_FILTER_EMBED_TIMEOUT_MS + 1
        val out = gate.accept(silence(1_600))
        assertEquals(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES + 1_600, out.total())
        assertTrue(out.anyNonZero())
        assertEquals(1, notices)
        assertEquals(listOf("embed_timeout"), failures)
        assertTrue(gate.accept(other(8_000)).anyNonZero())
    }

    @Test fun `warmup load time does not count into embed timeout`() {
        var warmups = 0
        var notices = 0
        val failures = mutableListOf<String>()
        val embedJobs = ArrayDeque<ManualJob>()
        val warmupJobs = ArrayDeque<WarmupJob>()
        var clock = 0L
        val gate = SpeakerFilterGate(signEmbed,
            onNotice = { notices++ }, onFailed = { failures.add(it) },
            submitEmbed = { ManualJob().also { embedJobs.addLast(it) } },
            nowMs = { clock },
            warmup = { warmups++ },
            submitWarmup = { task -> WarmupJob(task).also { warmupJobs.addLast(it) } })
        gate.warmUp()
        gate.warmUp() // 只提交一次
        assertEquals(1, warmupJobs.size)
        assertEquals(24_000, gate.accept(silence(24_000)).total())
        assertEquals(12_800, gate.accept(own(12_800)).total())
        assertEquals(1, embedJobs.size)
        // 模型加载拖了很久：认人判定不超时，音频照常整块下送。
        clock += 60_000
        assertEquals(1_000, gate.accept(own(1_000)).total())
        assertTrue(failures.isEmpty())
        assertEquals(0, notices)
        // 加载完成后再等满 0.7 秒判定还没回来，才算超时直通。
        warmupJobs.removeFirst().complete()
        assertEquals(1, warmups)
        clock += SPEAKER_FILTER_EMBED_TIMEOUT_MS + 1
        assertEquals(1_000, gate.accept(own(1_000)).total())
        assertEquals(listOf("embed_timeout"), failures)
        assertEquals(1, notices)
    }

    @Test fun `enrollment succeeds after slow warmup, then judges new segments`() {
        var recognized = 0
        val failures = mutableListOf<String>()
        val embedJobs = ArrayDeque<ManualJob>()
        val warmupJobs = ArrayDeque<WarmupJob>()
        var clock = 0L
        val gate = SpeakerFilterGate(signEmbed,
            onFailed = { failures.add(it) }, onRecognized = { recognized++ },
            submitEmbed = { ManualJob().also { embedJobs.addLast(it) } },
            nowMs = { clock },
            warmup = {},
            submitWarmup = { task -> WarmupJob(task).also { warmupJobs.addLast(it) } })
        gate.warmUp()
        gate.accept(silence(24_000))
        gate.accept(own(12_800))
        clock += 60_000
        assertEquals(1_000, gate.accept(own(1_000)).total())
        assertTrue(failures.isEmpty())
        warmupJobs.removeFirst().complete()
        embedJobs.removeFirst().complete(floatArrayOf(1f, 0f))
        // 认人成功后的新段正常判定放行，前面下送的不回头改。
        val out = gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES))
        assertEquals(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, out.total())
        assertEquals(1, recognized)
        assertTrue(failures.isEmpty())
    }

    @Test fun `warmup failure bypasses with model load failed notice`() {
        var notices = 0
        val failures = mutableListOf<String>()
        val gate = SpeakerFilterGate(signEmbed,
            onNotice = { notices++ }, onFailed = { failures.add(it) },
            submitEmbed = { DoneJob(signEmbed(it)) },
            warmup = {},
            submitWarmup = { FailingJob() })
        gate.warmUp()
        assertEquals(24_000, gate.accept(silence(24_000)).total())
        assertEquals(1, notices)
        assertEquals(listOf("model_load_failed"), failures)
        assertTrue(gate.accept(own(8_000)).anyNonZero())
        assertTrue(gate.flush().isEmpty())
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
        // 幅度 0.11（低约 5.2 dB）与 0.08（低约 8 dB）都避开电平快速通道走声纹。
        assertTrue(gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.11f)).anyNonZero())
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.08f)).isEmpty())
        val out = gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.11f))
        assertEquals(2 * SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, out.total())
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
        // 幅度逐段变小避开电平快速放行（本人电平更新后 ±4 dB 内会快速放行）。
        listOf(0.11f, 0.11f, 0.08f, 0.05f).forEach { amplitude ->
            gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = amplitude))
        }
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
        assertEquals(24_000, gate.accept(silence(24_000)).total())
        // RMS 0.005（-46 dBFS）低于旧版写死门限 0.006；底噪相对门限下算人声。
        val out = gate.accept(own(12_800, amplitude = 0.005f))
        assertEquals(12_800, out.total())
        assertEquals(1, recognized)
    }

    @Test fun `loudest speaker in enrollment window is the target`() {
        val gate = gate()
        assertEquals(24_000, gate.accept(silence(24_000)).total())
        assertEquals(4_000, gate.accept(own(4_000, amplitude = 0.02f)).total())
        assertEquals(8_800, gate.accept(other(8_800, amplitude = 0.2f)).total())
        // 认到的是最响的旁人：旁人同电平快速放行；本人轻声段电平差大也走
        // 声纹判定，相似度低被拦扣住，松手不确定原样放行不丢字。
        assertTrue(gate.accept(other(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES)).anyNonZero())
        assertTrue(gate.accept(own(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, amplitude = 0.02f)).isEmpty())
        val flushed = gate.flush()
        assertEquals(SPEAKER_FILTER_SEGMENT_VOICED_SAMPLES, flushed.total())
        assertTrue(flushed.anyNonZero())
    }

    @Test fun `short utterance before enrollment flushes nothing twice, no failure notice`() {
        var notices = 0
        val logs = mutableListOf<String>()
        val gate = gate(onNotice = { notices++ }, logLine = { logs.add(it) })
        assertEquals(4_000, gate.accept(own(4_000)).total())
        assertTrue(gate.flush().isEmpty())
        assertEquals(0, notices)
        assertTrue(logs.last().startsWith("speaker_filter_summary recognized=0 passed=0 blocked=0 blocked_self_suspect=0 fail_reason=too_short"))
    }

    @Test fun `disable flushes only undelivered audio and passes through`() {
        val logs = mutableListOf<String>()
        val gate = gate(logLine = { logs.add(it) })
        gate.enrollOwn()
        assertTrue(gate.accept(other(4_000)).isEmpty())
        val flushed = gate.disable()
        assertEquals(4_000, flushed.total()) // 只给还没下送的这一截，认人期不重复给
        assertTrue(flushed.anyNonZero())
        assertTrue(gate.accept(other(8_000)).anyNonZero())
        assertTrue(gate.flush().isEmpty())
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

    @Test fun `no samples lost or duplicated across enrollment segments and flush`() {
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
