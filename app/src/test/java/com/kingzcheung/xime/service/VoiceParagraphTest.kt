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
