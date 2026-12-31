package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 2.0.66 键盘组：拼写补丁部署失败按会话可用性恢复，不只看就绪标记。
 * 可用有界退避重排；忙退避再判；不可用走初始化/基础键盘（服务层接线，判定在此测）。
 */
class SpellingDeployRecoveryTest {

    @Test fun usableSessionRetriesInsteadOfReinitializing() {
        assertEquals(SessionUsability.USABLE, sessionUsability(
            initialized = true, busy = false, hasSchema = true, hasAvailableSchemas = true))
    }

    @Test fun busySessionIsNotJudgedBroken() {
        // 维护中/引擎锁占用时探针读数不可靠：哪怕方案读不出来也先判忙，退避再判。
        assertEquals(SessionUsability.BUSY, sessionUsability(
            initialized = true, busy = true, hasSchema = false, hasAvailableSchemas = false))
        assertEquals(SessionUsability.BUSY, sessionUsability(
            initialized = true, busy = true, hasSchema = true, hasAvailableSchemas = true))
    }

    @Test fun deadSessionIsUnusableEvenIfReadyMarkerRemains() {
        // 就绪标记还在不算数：引擎没起、没当前方案、或一个可用方案都没有，都是不可用。
        assertEquals(SessionUsability.UNUSABLE, sessionUsability(
            initialized = false, busy = false, hasSchema = true, hasAvailableSchemas = true))
        assertEquals(SessionUsability.UNUSABLE, sessionUsability(
            initialized = true, busy = false, hasSchema = false, hasAvailableSchemas = true))
        assertEquals(SessionUsability.UNUSABLE, sessionUsability(
            initialized = true, busy = false, hasSchema = true, hasAvailableSchemas = false))
    }

    @Test fun retryBackoffIsBounded() {
        var now = 0L
        val policy = SpellingDeployRetryPolicy { now }
        assertEquals(2_000L, policy.nextDelayMs())
        now += 2_000L
        assertEquals(6_000L, policy.nextDelayMs())
        now += 6_000L
        assertEquals(18_000L, policy.nextDelayMs())
        now += 18_000L
        assertNull(policy.nextDelayMs())
        assertNull(policy.nextDelayMs())
        assertEquals(3, policy.attemptCount)
    }

    @Test fun newSettingsChangeResetsRetryBudget() {
        var now = 0L
        val policy = SpellingDeployRetryPolicy { now }
        repeat(3) { policy.nextDelayMs() }
        assertNull(policy.nextDelayMs())
        policy.reset()
        assertEquals(0, policy.attemptCount)
        assertEquals(2_000L, policy.nextDelayMs())
    }

    @Test fun failureLongAfterPreviousEpisodeStartsFresh() {
        var now = 0L
        val policy = SpellingDeployRetryPolicy { now }
        repeat(3) { policy.nextDelayMs() }
        assertNull(policy.nextDelayMs())
        // 上一轮早结束（部署成功、键盘正常用了很久），新失败重新退避，不带着旧次数直接放弃。
        now += SpellingDeployRetryPolicy.EPISODE_RESET_MS + 1
        assertEquals(2_000L, policy.nextDelayMs())
        assertEquals(1, policy.attemptCount)
    }

    @Test fun failuresWithinEpisodeKeepCounting() {
        var now = 0L
        val policy = SpellingDeployRetryPolicy { now }
        assertEquals(2_000L, policy.nextDelayMs())
        now += 60_000L
        assertEquals(6_000L, policy.nextDelayMs())
    }
}
