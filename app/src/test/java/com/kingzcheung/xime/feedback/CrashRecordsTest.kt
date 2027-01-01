package com.kingzcheung.xime.feedback

import android.app.ApplicationExitInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.0.67 第二件 B：10 分钟内 2 次崩溃或 ANR 才触发连崩保护；划掉应用、系统清理不算。 */
class CrashRecordsTest {
    private fun exit(at: Long, reason: Int) = CrashRecords.Exit(at, reason)
    private val native = ApplicationExitInfo.REASON_CRASH_NATIVE
    private val anr = ApplicationExitInfo.REASON_ANR
    private val crash = ApplicationExitInfo.REASON_CRASH

    @Test fun twoCrashesWithinTenMinutesProtect() {
        assertTrue(CrashRecords.shouldProtect(listOf(exit(0, native), exit(60_000, anr)), 0))
        assertTrue(CrashRecords.shouldProtect(listOf(exit(0, crash), exit(CrashRecords.WINDOW_MS, native)), 0))
        assertFalse(CrashRecords.shouldProtect(listOf(exit(0, native), exit(CrashRecords.WINDOW_MS + 1, native)), 0))
        assertFalse(CrashRecords.shouldProtect(listOf(exit(0, native)), 0))
        assertFalse(CrashRecords.shouldProtect(emptyList(), 0))
    }

    @Test fun userSwipeAndMemoryCleanupDoNotCount() {
        val user = ApplicationExitInfo.REASON_USER_REQUESTED
        val lowMem = ApplicationExitInfo.REASON_LOW_MEMORY
        assertFalse(CrashRecords.shouldProtect(listOf(exit(0, user), exit(1_000, user)), 0))
        assertFalse(CrashRecords.shouldProtect(listOf(exit(0, lowMem), exit(1_000, native)), 0))
    }

    @Test fun sameBatchDoesNotRetriggerAfterHandling() {
        val exits = listOf(exit(0, native), exit(60_000, native))
        assertFalse(CrashRecords.shouldProtect(exits, lastHandledAt = 60_000))
        // 处理之后又崩一次、且与上次崩溃在 10 分钟内：再触发。
        assertTrue(CrashRecords.shouldProtect(exits + exit(120_000, anr), lastHandledAt = 60_000))
    }
}
