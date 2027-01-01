package com.kingzcheung.xime.settings

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 5.4：并发写 custom.yaml 100 次不丢段（同一把部署锁 + 原子改名）。 */
class CustomYamlLockTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun hundredConcurrentWritesLoseNoSection() {
        val file = File(temporary.newFolder(), "t9_pinyin.custom.yaml")
        file.writeText("patch:\n")
        val pool = Executors.newFixedThreadPool(8)
        repeat(100) { i ->
            pool.submit {
                CustomYamlLock.update(file) { old -> old + "  section_$i: $i\n" }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        val lines = file.readLines()
        assertEquals(101, lines.size)
        for (i in 0 until 100) assertTrue("section_$i", lines.any { it.trim() == "section_$i: $i" })
    }

    /** 导入发布：临时文件原子改名成目标，旧内容整份换掉，临时文件不留。 */
    @Test fun publishAtomicReplacesTarget() {
        val dir = temporary.newFolder()
        val target = File(dir, "xime.custom.yaml").apply { writeText("old") }
        val temp = File.createTempFile(".import-", ".tmp", dir).apply { writeText("new") }
        CustomYamlLock.publishAtomic(temp, target)
        assertEquals("new", target.readText())
        assertEquals(false, temp.exists())
        // 目标不存在时照样发布。
        val fresh = File(dir, "fresh.custom.yaml")
        val temp2 = File.createTempFile(".import-", ".tmp", dir).apply { writeText("fresh") }
        CustomYamlLock.publishAtomic(temp2, fresh)
        assertEquals("fresh", fresh.readText())
    }

    @Test fun syncNeedsDeploymentWhenDirty() {
        // 5.3：上次部分写失败留下的脏标记，下次同步强制部署。
        assertTrue(SpellingPatches.syncNeedsDeployment(changed = false, failed = false, wasDirty = true))
        assertTrue(SpellingPatches.syncNeedsDeployment(changed = true, failed = false, wasDirty = false))
        assertTrue(SpellingPatches.syncNeedsDeployment(changed = false, failed = true, wasDirty = false))
        assertEquals(false, SpellingPatches.syncNeedsDeployment(changed = false, failed = false, wasDirty = false))
    }
}
