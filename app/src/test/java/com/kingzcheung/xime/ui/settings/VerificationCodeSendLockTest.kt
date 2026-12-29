package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 2.0.55 第 8 项：验证码设置放回剪贴板隐私组。老用户「验证码发到其他设备」
 * 以前打开过、入口被拿掉后一直开着在发；开关放回来后，已经开着的必须永远能关，
 * 不许因为验证码或同步关了就把开关锁死。
 */
class VerificationCodeSendLockTest {
    @Test fun oldUserWithSendOnCanAlwaysTurnItOff() {
        // 开着 + 验证码关了：能关。
        assertNull(verificationCodeSendToggleLock(sendOn = true, smsCodeOn = false, syncOn = true))
        // 开着 + 同步关了：能关。
        assertNull(verificationCodeSendToggleLock(sendOn = true, smsCodeOn = true, syncOn = false))
        // 开着 + 两个都关了：还是能关。
        assertNull(verificationCodeSendToggleLock(sendOn = true, smsCodeOn = false, syncOn = false))
        assertNull(verificationCodeSendToggleLock(sendOn = true, smsCodeOn = true, syncOn = true))
    }

    @Test fun turningOnStillNeedsSmsCodeAndSync() {
        assertNotNull(verificationCodeSendToggleLock(sendOn = false, smsCodeOn = false, syncOn = true))
        assertNotNull(verificationCodeSendToggleLock(sendOn = false, smsCodeOn = true, syncOn = false))
        assertNotNull(verificationCodeSendToggleLock(sendOn = false, smsCodeOn = false, syncOn = false))
        assertNull(verificationCodeSendToggleLock(sendOn = false, smsCodeOn = true, syncOn = true))
    }
}
