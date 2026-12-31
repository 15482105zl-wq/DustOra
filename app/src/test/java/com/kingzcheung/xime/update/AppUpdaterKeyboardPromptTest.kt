package com.kingzcheung.xime.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private fun openPrompt(
        pending: AppRelease?,
        phase: AppUpdater.KeyboardPromptPhase = AppUpdater.KeyboardPromptPhase.AVAILABLE,
        sensitiveEditor: Boolean = false,
        neverPrompt: String? = null,
        snoozeVersion: String? = null,
        snoozeUntilMs: Long = 0L,
        nowMs: Long = 1_000_000L,
        alreadyShown: Boolean = false,
        skipped: String? = null,
    ) = AppUpdater.promptForKeyboardOpen(
        pending, phase, sensitiveEditor, skipped = skipped, neverPrompt = neverPrompt,
        snoozeVersion = snoozeVersion, snoozeUntilMs = snoozeUntilMs, nowMs = nowMs,
        alreadyShown = alreadyShown,
    )

    @Test
    fun checkResultWaitsForNextKeyboardOpen() {
        // boss 2026-12-14 改回：打开键盘只后台查，当次查到不弹；下次打开才弹。
        // 第一次打开时手头还没有已查到的新版，不弹，后台开始查。
        var prompt = openPrompt(pending = null)
        assertNull(prompt)
        // 检查在当次打开期间（哪怕还没打字）查到新版并落盘：不重新走打开判定，提示保持为空，打字中途绝不蹦。
        val foundDuringThisOpen = release("2.0.7")
        assertNull(prompt)
        // 下次打开键盘，读落盘的最新版，这才弹。
        prompt = openPrompt(pending = foundDuringThisOpen)
        assertEquals("2.0.7", prompt?.version)
    }

    @Test
    fun nextOpenStillHonoursSnoozeNeverAndSensitive() {
        val pending = release("2.0.7")
        val now = 1_000_000L
        // 稍后一天内下次打开也不弹，到期才弹；不再提示本版永不弹；敏感框不弹。
        assertNull(openPrompt(pending, snoozeVersion = "2.0.7", snoozeUntilMs = now + AppUpdater.SNOOZE_MS, nowMs = now))
        assertEquals(pending, openPrompt(pending, snoozeVersion = "2.0.7", snoozeUntilMs = now, nowMs = now))
        assertNull(openPrompt(pending, neverPrompt = "2.0.7"))
        assertNull(openPrompt(pending, sensitiveEditor = true))
    }

    @Test
    fun skippedVersionStaysSilent() {
        assertFalse(should(version = "2.0.6", skipped = "2.0.6"))
        assertTrue(should(version = "2.0.7", skipped = "2.0.6"))
    }
    @Test
    fun progressPhasesPromptOnceOnly() {
        val pending = release("2.0.61")
        val now = 1_000_000L
        // 下载中：第一次打开弹，弹过后每次打开都不再弹（boss 真机：每次开输入法都弹 28%）。
        assertEquals(pending, openPrompt(pending,
            phase = AppUpdater.KeyboardPromptPhase.DOWNLOADING))
        assertNull(openPrompt(pending,
            phase = AppUpdater.KeyboardPromptPhase.DOWNLOADING, alreadyShown = true))
        // 下好提示安装：只弹一次。
        assertEquals(pending, openPrompt(pending,
            phase = AppUpdater.KeyboardPromptPhase.READY))
        assertNull(openPrompt(pending,
            phase = AppUpdater.KeyboardPromptPhase.READY, alreadyShown = true))
        // 下载失败：只弹一次。
        assertEquals(pending, openPrompt(pending,
            phase = AppUpdater.KeyboardPromptPhase.FAILED))
        assertNull(openPrompt(pending,
            phase = AppUpdater.KeyboardPromptPhase.FAILED, alreadyShown = true))
        // 稍后/跳过挡不住已开始下载的下好/失败那一次；敏感框和不再提示全阶段都挡。
        for (phase in listOf(AppUpdater.KeyboardPromptPhase.DOWNLOADING,
            AppUpdater.KeyboardPromptPhase.READY, AppUpdater.KeyboardPromptPhase.FAILED)) {
            assertEquals(pending, openPrompt(pending, phase = phase,
                snoozeVersion = "2.0.61", snoozeUntilMs = now + AppUpdater.SNOOZE_MS, nowMs = now,
                skipped = "2.0.61"))
            assertNull(openPrompt(pending, phase = phase, sensitiveEditor = true))
            assertNull(openPrompt(pending, phase = phase, neverPrompt = "2.0.61"))
        }
        // 还没开始下：稍后/跳过/不再提示/敏感框照旧挡；取消下载后压下的也不弹。
        assertNull(openPrompt(pending, snoozeVersion = "2.0.61",
            snoozeUntilMs = now + AppUpdater.SNOOZE_MS, nowMs = now))
        assertNull(openPrompt(pending, skipped = "2.0.61"))
        assertNull(openPrompt(pending, alreadyShown = true))
    }

}
