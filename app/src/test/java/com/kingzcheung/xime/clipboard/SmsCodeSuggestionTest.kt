package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.clipboard.ClipboardManager.Companion.SMS_CODE_LIFETIME_MS
import com.kingzcheung.xime.clipboard.ClipboardManager.Companion.SMS_CODE_SUGGESTION_MS
import org.junit.Assert.*
import org.junit.Test

class SmsCodeSuggestionTest {
    @Test fun pillOnlyShowsShortlyAfterArrivalWhileClipboardKeepsCodeLonger() {
        val arrived = 1_000_000L
        assertTrue(ClipboardManager.smsCodeSuggested(arrived, arrived))
        assertTrue(ClipboardManager.smsCodeSuggested(arrived, arrived + SMS_CODE_SUGGESTION_MS - 1))
        assertFalse(ClipboardManager.smsCodeSuggested(arrived, arrived + SMS_CODE_SUGGESTION_MS))
        assertFalse(ClipboardManager.smsCodeSuggested(arrived, arrived + 5 * 60_000L))
        assertTrue(SMS_CODE_SUGGESTION_MS < SMS_CODE_LIFETIME_MS)
    }

    /** 61：短信直达也排 10 分钟清理；清系统剪贴板只清验证码标签那条，用户后来复制的不动。 */
    @Test fun expiryDelayAndClipMatching() {
        val arrived = 1_000_000L
        assertEquals(SMS_CODE_LIFETIME_MS, ClipboardManager.smsCodeExpiryDelayMs(arrived, arrived))
        assertEquals(60_000L, ClipboardManager.smsCodeExpiryDelayMs(arrived, arrived + SMS_CODE_LIFETIME_MS - 60_000L))
        assertEquals(0L, ClipboardManager.smsCodeExpiryDelayMs(arrived, arrived + SMS_CODE_LIFETIME_MS + 1))
        assertTrue(ClipboardManager.smsCodeClipMatches(VerificationCodeSmsReceiver.CLIP_LABEL, "482916", "482916"))
        assertFalse(ClipboardManager.smsCodeClipMatches(VerificationCodeSmsReceiver.CLIP_LABEL, "123456", "482916"))
        assertFalse(ClipboardManager.smsCodeClipMatches("kime_clipboard", "482916", "482916"))
        assertTrue(ClipboardManager.smsCodeClipToClearOnDisable(VerificationCodeSmsReceiver.CLIP_LABEL))
        assertFalse(ClipboardManager.smsCodeClipToClearOnDisable("kime_clipboard"))
        assertFalse(ClipboardManager.smsCodeClipToClearOnDisable(null))
    }

    @Test fun codeBeforeCursorCountsAsEntered() {
        assertTrue(ClipboardManager.smsCodeEntered("012345", "012345"))
        assertTrue(ClipboardManager.smsCodeEntered("012345", "验证码012345"))
        assertFalse(ClipboardManager.smsCodeEntered("012345", "01234"))
        assertFalse(ClipboardManager.smsCodeEntered("012345", "0123456"))
        assertFalse(ClipboardManager.smsCodeEntered("012345", ""))
        assertFalse(ClipboardManager.smsCodeEntered("012345", null))
        assertFalse(ClipboardManager.smsCodeEntered("", "012345"))
    }
}
