package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 分段方式：三种模式、阈值上下、非多行不插、段首不插；停顿估算的迟滞。 */
class VoiceParagraphTest {
    private fun breakFor(
        mode: VoiceParagraphMode = VoiceParagraphMode.NEWLINE,
        pauseMs: Long = 3000,
        thresholdMs: Long = 2500,
        multiline: Boolean = true,
        hasPreviousText: Boolean = true,
    ) = voiceParagraphBreak(mode, pauseMs, thresholdMs, multiline, hasPreviousText)

    @Test fun `三种模式`() {
        assertEquals("", breakFor(mode = VoiceParagraphMode.NONE))
        assertEquals("\n", breakFor(mode = VoiceParagraphMode.NEWLINE))
        assertEquals("\n\n", breakFor(mode = VoiceParagraphMode.BLANK_LINE))
    }

    @Test fun `阈值上下`() {
        assertEquals("", breakFor(pauseMs = 2499))
        assertEquals("\n", breakFor(pauseMs = 2500))
        assertEquals("", breakFor(pauseMs = 1500, thresholdMs = 4000))
        assertEquals("\n", breakFor(pauseMs = 4000, thresholdMs = 4000))
    }

    @Test fun `非多行输入框不插`() {
        assertEquals("", breakFor(multiline = false))
        assertEquals("", breakFor(mode = VoiceParagraphMode.BLANK_LINE, multiline = false))
    }

    @Test fun `段首不插`() {
        assertEquals("", breakFor(hasPreviousText = false))
    }

    @Test fun `拼段默认空格 长停顿段边界改换行`() {
        assertEquals("第一段 第二段", joinVoiceSegments(listOf("第一段", "第二段"), emptyList()))
        assertEquals("第一段\n第二段",
            joinVoiceSegments(listOf("第一段", "第二段"), listOf(1 to "\n")))
        assertEquals("第一段\n\n第二段",
            joinVoiceSegments(listOf("第一段", "第二段"), listOf(1 to "\n\n")))
        // 只在记下的那个边界换行，其余段间照旧空格。
        assertEquals("一 二\n三",
            joinVoiceSegments(listOf("一", "二", "三"), listOf(2 to "\n")))
    }

    @Test fun `定稿比临时结果短时换行仍落在段与段之间`() {
        // 临时结果第一段很长，停顿记在第 1 段之后；定稿第一段改短了，
        // 按字符位置插会落到第二段中间或超出范围，按段边界仍在两段之间。
        val breaks = listOf(1 to "\n")
        assertEquals("嗯嗯嗯嗯第一段说了很多很多话\n第二段",
            joinVoiceSegments(listOf("嗯嗯嗯嗯第一段说了很多很多话", "第二段"), breaks))
        assertEquals("第一段\n第二段",
            joinVoiceSegments(listOf("第一段", "第二段"), breaks))
    }

    @Test fun `单段结果不插 边界超出段数不插`() {
        assertEquals("只有一段", joinVoiceSegments(listOf("只有一段"), listOf(1 to "\n")))
        assertEquals("一 二", joinVoiceSegments(listOf("一", "二"), listOf(5 to "\n")))
        assertEquals("一 二", joinVoiceSegments(listOf("一", "二"), listOf(0 to "\n")))
    }

    @Test fun `空段跳过 边界落在空段前后照样插在相邻段间`() {
        assertEquals("第一段\n第二段",
            joinVoiceSegments(listOf("第一段", "", "第二段"), listOf(1 to "\n")))
        assertEquals("第一段\n第二段",
            joinVoiceSegments(listOf("第一段", "", "第二段"), listOf(2 to "\n")))
        assertEquals("第一段 第二段",
            joinVoiceSegments(listOf("第一段", "", "第二段"), emptyList()))
    }

    @Test fun `停顿估算 重新开口时报安静时长`() {
        val tracker = VoiceSilenceTracker()
        assertNull(tracker.onAmplitude(0.001f, 0))       // 还没说过话，安静不算
        assertNull(tracker.onAmplitude(0.2f, 1000))      // 开口
        assertNull(tracker.onAmplitude(0.001f, 2000))    // 安静开始
        assertNull(tracker.onAmplitude(0.001f, 4000))    // 还安静着
        assertEquals(3000L, tracker.onAmplitude(0.2f, 5000)) // 重新开口，停了 3 秒
    }

    @Test fun `停顿估算 轻音不打断安静也不算开口`() {
        val tracker = VoiceSilenceTracker()
        tracker.onAmplitude(0.2f, 0)
        tracker.onAmplitude(0.001f, 1000)
        assertNull(tracker.onAmplitude(0.02f, 2000))     // 迟滞区：保持安静状态
        assertEquals(3000L, tracker.onAmplitude(0.2f, 4000))
    }

    @Test fun `停顿估算 短停顿照报 由阈值判定拦`() {
        val tracker = VoiceSilenceTracker()
        tracker.onAmplitude(0.2f, 0)
        tracker.onAmplitude(0.001f, 1000)
        assertEquals(500L, tracker.onAmplitude(0.2f, 1500))
        assertEquals("", breakFor(pauseMs = 500))
    }

    @Test fun `停顿估算 底噪0点02时自适应判出3秒停顿`() {
        // 底噪 0.02：固定安静阈值 0.015 永远达不到；自适应 quiet=max(0.015, 0.02×1.5)=0.03、
        // speech=0.06，0.02 的环境声算安静、0.2 算开口，3 秒停顿判得出来。
        val tracker = VoiceSilenceTracker()
        assertNull(tracker.onAmplitude(0.02f, 0))         // 环境底噪
        assertNull(tracker.onAmplitude(0.02f, 500))       // 还是底噪，没说过话不算停顿
        assertNull(tracker.onAmplitude(0.2f, 1000))       // 开口
        assertNull(tracker.onAmplitude(0.02f, 2000))      // 回到底噪，安静开始
        assertNull(tracker.onAmplitude(0.02f, 4000))      // 还安静着
        assertEquals(3000L, tracker.onAmplitude(0.2f, 5000)) // 重新开口，停了 3 秒
    }
}
