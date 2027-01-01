package com.kingzcheung.xime.rime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 5.1：部署整轮 try/finally 收尾，取消异常重新抛出；出错/取消后下一轮能跑。C：连续 2 次失败才回退。 */
class DeploymentRound2067Test {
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
}
