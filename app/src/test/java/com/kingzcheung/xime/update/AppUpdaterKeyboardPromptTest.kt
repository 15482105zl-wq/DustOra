package com.kingzcheung.xime.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 键盘上方更新提示的判定：立即更新/稍后提示（1 天后再弹）/不再提示（同版永不弹，新版再弹）。 */
class AppUpdaterKeyboardPromptTest {

    private fun release(version: String) = AppRelease(
        version = version,
        tag = version,
        pageUrl = "https://github.com/15482105zl-wq/DustOra/releases/tag/$version",
        asset = null,
    )

    private fun should(
        version: String = "2.0.6",
        autoEnabled: Boolean = true,
        sensitiveEditor: Boolean = false,
        skipped: String? = null,
        neverPrompt: String? = null,
        snoozeVersion: String? = null,
        snoozeUntilMs: Long = 0L,
        nowMs: Long = 1_000_000L,
    ) = AppUpdater.shouldPromptOnKeyboard(
        release(version), autoEnabled, sensitiveEditor, skipped, neverPrompt, snoozeVersion, snoozeUntilMs, nowMs,
    )

    @Test
    fun promptsWhenNothingRecorded() {
        assertTrue(should())
    }

    @Test
    fun autoCheckOffNeverPrompts() {
        assertFalse(should(autoEnabled = false))
    }

    @Test
    fun neverPromptSameVersionStaysSilentNewerPrompts() {
        assertFalse(should(version = "2.0.6", neverPrompt = "2.0.6"))
        assertFalse(should(version = "2.0.5", neverPrompt = "2.0.6"))
        assertTrue(should(version = "2.0.7", neverPrompt = "2.0.6"))
    }

    @Test
    fun snoozeWaitsOneDayThenPromptsAgain() {
        val now = 1_000_000L
        assertFalse(should(snoozeVersion = "2.0.6", snoozeUntilMs = now + AppUpdater.SNOOZE_MS, nowMs = now))
        assertTrue(should(snoozeVersion = "2.0.6", snoozeUntilMs = now, nowMs = now))
        // 稍后的是旧版，新版不受影响。
        assertTrue(should(version = "2.0.7", snoozeVersion = "2.0.6", snoozeUntilMs = now + AppUpdater.SNOOZE_MS, nowMs = now))
    }

    @Test
    fun sensitiveEditorNeverPrompts() {
        // 密码/验证码/支付类输入框不弹提示。
        assertFalse(should(sensitiveEditor = true))
        assertTrue(should(sensitiveEditor = false))
    }

    @Test
    fun autoCheckIntervalIsOneDay() {
        assertTrue(AppUpdater.AUTO_INTERVAL_MS == 24L * 60 * 60 * 1000)
    }

    @Test
    fun immediatePromptOnlyBeforeTyping() {
        // boss 定版：键盘开着还没打字，当次直接弹；已打字等下次打开；键盘没开不弹。
        assertTrue(AppUpdater.shouldPromptImmediately(keyboardVisible = true, typedSinceShown = false))
        assertFalse(AppUpdater.shouldPromptImmediately(keyboardVisible = true, typedSinceShown = true))
        assertFalse(AppUpdater.shouldPromptImmediately(keyboardVisible = false, typedSinceShown = false))
    }

    @Test
    fun skippedVersionStaysSilent() {
        assertFalse(should(version = "2.0.6", skipped = "2.0.6"))
        assertTrue(should(version = "2.0.7", skipped = "2.0.6"))
    }
}
