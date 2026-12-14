package com.kingzcheung.xime.service

import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 说完即发（本地版）：能发送才倒计时，不能发送什么都不做；倒计时中打字/换框就取消。 */
class VoiceAutoSendTest {
    private val send = EditorInfo.IME_ACTION_SEND

    @Test fun waitClampedToOneToFiveSeconds() {
        assertEquals(1_000L, VoiceAutoSend.clampWaitMs(200L))
        assertEquals(2_000L, VoiceAutoSend.clampWaitMs(2_000L))
        assertEquals(5_000L, VoiceAutoSend.clampWaitMs(9_000L))
    }

    @Test fun startsOnlyWhenSendableWithText() {
        assertTrue(VoiceAutoSend.shouldStartCountdown(
            enabled = true, hasText = true, internalTarget = false, action = send, slideSendPending = false))
        // 开关关着不倒计时。
        assertFalse(VoiceAutoSend.shouldStartCountdown(
            enabled = false, hasText = true, internalTarget = false, action = send, slideSendPending = false))
        // 没识别出文字不发送。
        assertFalse(VoiceAutoSend.shouldStartCountdown(
            enabled = true, hasText = false, internalTarget = false, action = send, slideSendPending = false))
        // 内置输入框不触发宿主。
        assertFalse(VoiceAutoSend.shouldStartCountdown(
            enabled = true, hasText = true, internalTarget = true, action = send, slideSendPending = false))
        // 不能发送的框什么都不做，不补换行（action 为 null 就是换行情形）。
        assertFalse(VoiceAutoSend.shouldStartCountdown(
            enabled = true, hasText = true, internalTarget = false, action = null, slideSendPending = false))
        // 已经滑右松手、发送在路上，不叠倒计时免得发两次。
        assertFalse(VoiceAutoSend.shouldStartCountdown(
            enabled = true, hasText = true, internalTarget = false, action = send, slideSendPending = true))
    }

    @Test fun firesOnlyWhenNothingChanged() {
        assertTrue(VoiceAutoSend.shouldFire(
            enabled = true, internalTarget = false, action = send,
            sessionUnchanged = true, textUnchanged = true))
        // 倒计时里打了字/删了字/挪了光标：文字对不上，不发。
        assertFalse(VoiceAutoSend.shouldFire(
            enabled = true, internalTarget = false, action = send,
            sessionUnchanged = true, textUnchanged = false))
        // 切了输入框：会话变了，不发。
        assertFalse(VoiceAutoSend.shouldFire(
            enabled = true, internalTarget = false, action = send,
            sessionUnchanged = false, textUnchanged = true))
        // 中途关掉开关、或框变成不能发送：不发。
        assertFalse(VoiceAutoSend.shouldFire(
            enabled = false, internalTarget = false, action = send,
            sessionUnchanged = true, textUnchanged = true))
        assertFalse(VoiceAutoSend.shouldFire(
            enabled = true, internalTarget = false, action = null,
            sessionUnchanged = true, textUnchanged = true))
        assertFalse(VoiceAutoSend.shouldFire(
            enabled = true, internalTarget = true, action = send,
            sessionUnchanged = true, textUnchanged = true))
    }

    @Test fun speakingDuringCountdownCancelsThenNextFinalRestarts() {
        // 定稿上屏开始倒计时后接着说话（SenseVoice 说话中没有临时结果）：
        // 高音量帧取消倒计时，低音量帧不取消；下一句定稿再重新倒计时。
        var countdownMs: Long? = 2_000L
        assertFalse(VoiceAutoSend.shouldCancelCountdownOnAmplitude(0.01f, countdownMs != null))
        assertTrue(VoiceAutoSend.shouldCancelCountdownOnAmplitude(0.2f, countdownMs != null))
        if (VoiceAutoSend.shouldCancelCountdownOnAmplitude(0.2f, countdownMs != null)) countdownMs = null
        assertEquals(null, countdownMs)
        // 没在倒计时时高音量帧无事可取消。
        assertFalse(VoiceAutoSend.shouldCancelCountdownOnAmplitude(0.2f, countdownMs != null))
        // 下一句定稿上屏：重新开始倒计时。
        assertTrue(VoiceAutoSend.shouldStartCountdown(
            enabled = true, hasText = true, internalTarget = false, action = send, slideSendPending = false))
        countdownMs = VoiceAutoSend.clampWaitMs(2_000L)
        assertEquals(2_000L, countdownMs)
    }
}
