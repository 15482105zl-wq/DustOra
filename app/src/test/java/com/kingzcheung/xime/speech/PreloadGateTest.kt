package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** 提前加载收紧（2026-12-23）：七天/敏感/低配/低内存/省电/限流判定。 */
class PreloadGateTest {
    private val now = 1_800_000_000_000L
    private fun reason(
        stt: Boolean = true, lastVoice: Long = now - 1000, sensitive: Boolean = false,
        idle: Int = 30, lowMem: Boolean = false,
        avail: Long = AsrSupport.PRELOAD_REQUIRED_BYTES * 4,
        powerSave: Boolean = false, lastPreload: Long = 0, inFlight: Boolean = false,
    ) = AsrSupport.preloadSkipReason(stt, lastVoice, now, sensitive, idle, lowMem,
        avail, AsrSupport.PRELOAD_REQUIRED_BYTES, powerSave, lastPreload, inFlight)

    @Test fun recentVoiceUserPreloads() = assertEquals(0, reason())
    @Test fun neverUsedOrStaleVoiceSkips() {
        assertEquals(2, reason(lastVoice = 0))
        assertEquals(2, reason(lastVoice = now - AsrSupport.PRELOAD_RECENT_MS - 1))
        assertEquals(0, reason(lastVoice = now - AsrSupport.PRELOAD_RECENT_MS))
    }
    @Test fun passwordOrIncognitoSkips() = assertEquals(3, reason(sensitive = true))
    @Test fun lowTierSkips() = assertEquals(4, reason(idle = 1))
    @Test fun lowMemoryAndPowerSaveSkip() {
        assertEquals(5, reason(lowMem = true))
        assertEquals(6, reason(avail = AsrSupport.PRELOAD_REQUIRED_BYTES))
        assertEquals(7, reason(powerSave = true))
    }
    @Test fun throttledWithinFiveMinutesAndInFlight() {
        assertEquals(8, reason(lastPreload = now - 60_000))
        assertEquals(0, reason(lastPreload = now - AsrSupport.PRELOAD_MIN_INTERVAL_MS))
        assertEquals(9, reason(inFlight = true))
    }
    @Test fun voiceOffSkips() = assertEquals(1, reason(stt = false))
}
