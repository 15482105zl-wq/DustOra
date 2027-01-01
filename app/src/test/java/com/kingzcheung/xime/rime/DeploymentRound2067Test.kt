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

    /**
     * 2.0.69 第 3 条：applyCellDictionaries 直接 deploy 也要 flush 编译产物，
     * redeploy 里 deploy 抛异常也不能跳过 flush。两处都走 withBuildFlush（try/finally）。
     */
    @Test fun redeployAndApplyCellDictionariesFlushBuildArtifacts() {
        val source = File("src/main/java/com/kingzcheung/xime/rime/RimeConfigHelper.kt").readText()
        val redeploy = source.substringAfter("suspend fun redeploy")
            .substringBefore("private fun deploymentUsable")
        val applyCell = source.substringAfter("suspend fun applyCellDictionaries")
            .substringBefore("suspend fun initializeRimeDataAsync")
        assertTrue("redeploy 应走 withBuildFlush", redeploy.contains("withBuildFlush"))
        assertTrue("redeploy 应 flush 产物", redeploy.contains("flushBuildArtifacts"))
        assertTrue("applyCellDictionaries 应走 withBuildFlush", applyCell.contains("withBuildFlush"))
        assertTrue("applyCellDictionaries 应 flush 产物", applyCell.contains("flushBuildArtifacts"))
    }

    /** withBuildFlush：成功、抛异常都 flush，异常照常往外抛。 */
    @Test fun withBuildFlushFlushesOnSuccessAndOnThrow() {
        var flushes = 0
        assertEquals(42, RimeConfigHelper.withBuildFlush({ flushes++ }) { 42 })
        assertEquals(1, flushes)
        try {
            RimeConfigHelper.withBuildFlush({ flushes++ }) { error("deploy boom") }
            fail("should throw")
        } catch (e: IllegalStateException) {
            assertEquals("deploy boom", e.message)
        }
        assertEquals(2, flushes)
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
