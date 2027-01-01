package com.kingzcheung.xime.feedback

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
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

    // 2.0.68 第 1 条：旧版原生处理器重发信号，系统只记 SIGNALED。
    // SIGNALED 且 native_crash.log 同一时段有新记录才算崩溃，单纯 SIGNALED 不算。
    @Test fun signaledWithNativeLogRecordCountsAsCrash() {
        val signaled = ApplicationExitInfo.REASON_SIGNALED
        val exits = listOf(exit(0, signaled), exit(60_000, signaled))
        // 没有原生日志佐证：不算。
        assertFalse(CrashRecords.shouldProtect(exits, 0, emptyList()))
        // 两条都有同一时段的原生日志：算两次崩溃，触发保护。
        assertTrue(CrashRecords.shouldProtect(exits, 0, listOf(1_000, 61_000)))
        // 只有一条有佐证：只算一次，不触发。
        assertFalse(CrashRecords.shouldProtect(exits, 0, listOf(1_000)))
        // 原生日志离得太远（超过配对时段）：不算同一时段。
        assertFalse(CrashRecords.shouldProtect(
            exits, 0, listOf(1_000, 60_000 + CrashRecords.SIGNALED_MATCH_WINDOW_MS + 1)))
    }

    @Test fun oneNativeLogRecordMatchesOnlyOneSignaledExit() {
        val signaled = ApplicationExitInfo.REASON_SIGNALED
        val exits = listOf(exit(0, signaled), exit(2_000, signaled))
        // 一条原生日志只能证明一次崩溃，不能把两次信号结束都算上。
        assertEquals(1, CrashRecords.crashExits(exits, listOf(1_000)).size)
        assertFalse(CrashRecords.shouldProtect(exits, 0, listOf(1_000)))
    }

    // 2.0.69 第 1 条：新处理器下系统记 CRASH_NATIVE，同一条 native_crash.log
    // 不能再配上附近一条无关 SIGNALED 把一次崩溃算两次。
    @Test fun nativeLogClaimedByCrashNativeDoesNotAlsoMatchSignaled() {
        val signaled = ApplicationExitInfo.REASON_SIGNALED
        // 一次原生崩溃（CRASH_NATIVE + 一条日志）加一次无关的信号结束：只算一次，不触发保护。
        val exits = listOf(exit(60_000, native), exit(61_000, signaled))
        assertEquals(1, CrashRecords.crashExits(exits, listOf(59_000)).size)
        assertFalse(CrashRecords.shouldProtect(exits, 0, listOf(59_000)))
        // 另有一条没被 CRASH_NATIVE 认领的日志配 SIGNALED：那是第二次崩溃，照常触发。
        assertEquals(2, CrashRecords.crashExits(exits, listOf(59_000, 61_500)).size)
        assertTrue(CrashRecords.shouldProtect(exits, 0, listOf(59_000, 61_500)))
    }

    @Test fun crashExitsExcludeNonCrashExitsForLatest() {
        // latest 只取崩溃类记录：非崩溃退出不进 crashExits。
        val user = ApplicationExitInfo.REASON_USER_REQUESTED
        val exits = listOf(exit(0, native), exit(60_000, native), exit(999_000, user))
        assertEquals(60_000L, CrashRecords.crashExits(exits, emptyList()).maxOf { it.timestamp })
    }

    @Test fun parseNativeCrashTimesReadsNewFormatOnly() {
        val log = """
            ==== NATIVE CRASH ====
            signal=0xb fault_addr=0x0
            ==== END ====

            ==== NATIVE CRASH ====
            time=1735689600000 version=2.0.68 pid=123 signal=11 fault_addr=0x10
            backtrace:
            time=1735689660000 version=2.0.68 pid=124 signal=6 fault_addr=0x0
        """.trimIndent()
        assertEquals(listOf(1735689600000L, 1735689660000L), CrashRecords.parseNativeCrashTimes(log))
        assertEquals(emptyList<Long>(), CrashRecords.parseNativeCrashTimes(""))
    }

    // 2.0.68 第 4 条：开关标记同步失败要重试，还失败要报出来（返回 false）。
    @Test fun syncMarkersRetriesAndReportsFailure() {
        var calls = 0
        assertTrue(CrashRecords.syncMarkersWithRetry(attempts = 3) { ++calls >= 3 })
        assertEquals(3, calls)
        calls = 0
        assertFalse(CrashRecords.syncMarkersWithRetry(attempts = 3) { calls++; false })
        assertEquals(3, calls)
        // 抛异常也算失败、继续重试。
        calls = 0
        assertTrue(CrashRecords.syncMarkersWithRetry(attempts = 3) {
            if (++calls < 2) throw IllegalStateException("boom") else true
        })
    }
}
