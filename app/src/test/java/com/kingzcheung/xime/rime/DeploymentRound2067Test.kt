package com.kingzcheung.xime.rime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 5.1：部署整轮 try/finally 收尾，取消异常重新抛出；出错/取消后下一轮能跑。C：连续 2 次失败才回退。 */
class DeploymentRound2067Test {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun cleanupRunsOnErrorAndNextRoundWorks() = runBlocking {
        var cleanups = 0
        try {
            RimeConfigHelper.deploymentRound(cleanup = { cleanups++ }) { error("boom") }
            fail("should throw")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        assertEquals(1, cleanups)
        val ok = RimeConfigHelper.deploymentRound(cleanup = { cleanups++ }) { 42 }
        assertEquals(42, ok)
        assertEquals(2, cleanups)
    }

    @Test fun cancellationIsRethrownAndNextRoundWorks() = runBlocking {
        var cleanups = 0
        try {
            RimeConfigHelper.deploymentRound(cleanup = { cleanups++ }) { throw CancellationException("stop") }
            fail("should throw")
        } catch (e: CancellationException) {
            assertEquals("stop", e.message)
        }
        assertEquals(1, cleanups)
        assertTrue(RimeConfigHelper.deploymentRound(cleanup = {}) { true })
    }

    @Test fun fallbackOnlyAfterTwoConsecutiveFailures() {
        assertFalse(DeploymentFallback.shouldRestore(0))
        assertFalse(DeploymentFallback.shouldRestore(1))
        assertTrue(DeploymentFallback.shouldRestore(2))
        assertTrue(DeploymentFallback.shouldRestore(3))
    }

    private fun customYamls(dir: File): Map<String, String> =
        dir.listFiles().orEmpty().filter { it.name.endsWith(".custom.yaml") }
            .associate { it.name to it.readText() }

    /** 回退后集合与副本一致：多的删、少的补、改过的换回，非 custom.yaml 不动。 */
    @Test fun restoreMakesCustomYamlSetMatchSnapshot() {
        val rime = temporary.newFolder("rime")
        val snapshot = temporary.newFolder("snapshot")
        File(snapshot, "a.custom.yaml").writeText("good-a")
        File(snapshot, "b.custom.yaml").writeText("good-b")
        File(rime, "a.custom.yaml").writeText("broken-a")
        File(rime, "extra.custom.yaml").writeText("extra")
        File(rime, "keep.schema.yaml").writeText("schema")
        assertTrue(DeploymentFallback.restoreSnapshot(rime, snapshot))
        assertEquals(mapOf("a.custom.yaml" to "good-a", "b.custom.yaml" to "good-b"), customYamls(rime))
        assertEquals("schema", File(rime, "keep.schema.yaml").readText())
    }

    /** 成功那轮一个 custom.yaml 都没有：空副本也有效，回退把现有的全删掉。 */
    @Test fun emptySnapshotRestoresToNoCustomYaml() {
        val rime = temporary.newFolder("rime")
        val snapshot = temporary.newFolder("snapshot")
        File(rime, "a.custom.yaml").writeText("broken")
        assertTrue(DeploymentFallback.restoreSnapshot(rime, snapshot))
        assertEquals(emptyMap<String, String>(), customYamls(rime))
    }

    /** 从没存过副本（目录不存在）不回退、也不动现有文件。 */
    @Test fun missingSnapshotDoesNotRestore() {
        val rime = temporary.newFolder("rime")
        File(rime, "a.custom.yaml").writeText("keep")
        assertFalse(DeploymentFallback.restoreSnapshot(rime, File(temporary.root, "no-snapshot")))
        assertEquals("keep", File(rime, "a.custom.yaml").readText())
    }

    /** 存副本同样对齐集合：副本里旧的多余文件删掉。 */
    @Test fun snapshotCurrentSyncsSet() {
        val rime = temporary.newFolder("rime")
        val snapshot = temporary.newFolder("snapshot")
        File(snapshot, "stale.custom.yaml").writeText("stale")
        File(rime, "a.custom.yaml").writeText("a")
        DeploymentFallback.snapshotCurrent(rime, snapshot)
        assertEquals(mapOf("a.custom.yaml" to "a"), customYamls(snapshot))
        // rime 里一个都没有时存出来是空副本（目录在），回退按空集合处理。
        File(rime, "a.custom.yaml").delete()
        DeploymentFallback.snapshotCurrent(rime, snapshot)
        assertTrue(snapshot.isDirectory)
        assertEquals(emptyMap<String, String>(), customYamls(snapshot))
    }
}
