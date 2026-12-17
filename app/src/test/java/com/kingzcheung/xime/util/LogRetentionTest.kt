package com.kingzcheung.xime.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 普通日志留 24 小时、崩溃日志留 7 天：超过才删，正在写的（keep）不删。 */
class LogRetentionTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val hour = 60L * 60 * 1000

    private fun log(name: String, ageMs: Long): File =
        File(tmp.root, name).apply { writeText("x"); setLastModified(now - ageMs) }

    @Test fun `超过24小时的删，刚好24小时和没到的留`() {
        val fresh = log("kime_20261217.log", hour)
        val exactly = log("kime_20261216.log", LogRetention.RETENTION_MS)
        val expired = log("kime_20261216_120000.log", LogRetention.RETENTION_MS + 1)
        val old = log("kime_20261210-asr.log", 7 * 24 * hour)
        assertEquals(setOf(expired, old), LogRetention.expired(listOf(fresh, exactly, expired, old), now).toSet())
    }

    @Test fun `崩溃日志留7天，超过7天才删`() {
        val sixDays = log("crash1.log", 6 * 24 * hour)
        val exactly = log("crash2.log", LogRetention.CRASH_RETENTION_MS)
        val expired = log("crash3.log", LogRetention.CRASH_RETENTION_MS + 1)
        val deleted = LogRetention.expired(listOf(sixDays, exactly, expired), now,
            retentionMs = LogRetention.CRASH_RETENTION_MS)
        assertEquals(listOf(expired), deleted)
    }

    @Test fun `时间在未来的不删`() {
        val future = log("kime_20261218.log", -hour)
        assertEquals(emptyList<File>(), LogRetention.expired(listOf(future), now))
    }

    @Test fun `正在写的文件过期也不删`() {
        val active = log("main.log", 30 * hour)
        val oldRing = log("main.old.log", 30 * hour)
        val deleted = LogRetention.expired(listOf(active, oldRing), now, keep = { it == active })
        assertEquals(listOf(oldRing), deleted)
    }

    @Test fun `deleteExpired只删符合条件的过期文件`() {
        val expiredLog = log("main.old.log", 25 * hour)
        val freshLog = log("main.log", hour)
        val expiredOther = log("ACTIVE", 25 * hour)
        val dir = File(tmp.root, "sub.log").apply { mkdirs(); setLastModified(now - 25 * hour) }
        val count = LogRetention.deleteExpired(tmp.root, now, include = { it.name.endsWith(".log") })
        assertEquals(1, count)
        assertFalse(expiredLog.exists())
        assertTrue(freshLog.exists())
        assertTrue(expiredOther.exists())
        assertTrue(dir.exists())
    }
}
