package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * AI 改写本地模型三件事的纯逻辑测试：
 * 原文 800 字上限/指令 500 字截断/输出预算、整理与改写互不取消、
 * 改写 binder 执行器最多 2 条线程不累积。
 */
class RewriteLimitsTest {

    private val system = "你是文字改写助手。只输出改写后的文字，不要解释，不要思考，不要加引号。" +
        "数字、专有名词和原意必须保留。"
    private val instruction = "把下面这段话润色得更通顺自然，意思不变，长度和原文差不多。"

    @Test
    fun `原文 700 字和 800 字放行，801 字回明确原因`() {
        val plan700 = RewriteLimits.plan(system, instruction, "字".repeat(700))
        assertNull(plan700.error)
        // min(700×1.5+64, 2048−系统−指令−700−模板开销)：前者更小
        assertEquals(700 * 3 / 2 + 64, plan700.nPredict)

        val plan800 = RewriteLimits.plan(system, instruction, "字".repeat(800))
        assertNull(plan800.error)
        // 800 字时上下文剩余更小，预算被剩余封顶，不顶爆 2048
        val remaining = RewriteLimits.CONTEXT_TOKENS - system.length -
            instruction.length - 800 - 32
        assertEquals(remaining, plan800.nPredict)
        assertTrue(plan800.nPredict < 800 * 3 / 2 + 64)

        val plan801 = RewriteLimits.plan(system, instruction, "字".repeat(801))
        assertEquals("这段太长，请选短一点，最多约 800 字", plan801.error)
    }

    @Test
    fun `超限原因经 AIDL 标记协议往返，普通结果不误判`() {
        val wire = RewriteLimits.errorResult(RewriteLimits.TOO_LONG_REASON)
        assertEquals(RewriteLimits.TOO_LONG_REASON, RewriteLimits.parseError(wire))
        assertNull(RewriteLimits.parseError("改写后的文字"))
        assertNull(RewriteLimits.parseError(null))
    }

    @Test
    fun `指令 600 字截到 500 并标记截断，500 字不截`() {
        val plan = RewriteLimits.plan(system, "令".repeat(600), "原文")
        assertNull(plan.error)
        assertTrue(plan.instructionTruncated)
        assertEquals(500, plan.instruction.length)

        val exact = RewriteLimits.plan(system, "令".repeat(500), "原文")
        assertFalse(exact.instructionTruncated)
        assertEquals(500, exact.instruction.length)
    }

    @Test
    fun `输出预算下限 64，短原文也够用`() {
        assertEquals(64 + 15, RewriteLimits.nPredict(system, instruction, "字".repeat(10)))
        assertTrue(RewriteLimits.nPredict(system, "令".repeat(500), "字".repeat(800)) >= 64)
    }

    @Test
    fun `整理和改写互不取消，只顶掉自己上一条`() {
        val slots = ActiveRequestSlots()
        assertEquals(0L, slots.claimTidy(1L))
        // 新改写不取消正在跑的整理
        assertEquals(0L, slots.claimRewrite(2L))
        assertEquals(1L, slots.activeTidy())
        assertEquals(2L, slots.activeRewrite())
        // 新改写只顶掉旧改写，整理还在
        assertEquals(2L, slots.claimRewrite(3L))
        assertEquals(1L, slots.activeTidy())
        // 新整理只顶掉旧整理，改写还在
        assertEquals(1L, slots.claimTidy(4L))
        assertEquals(3L, slots.activeRewrite())
        // 清理只清自己的编号，旧编号清不掉新请求
        slots.clearRewrite(2L)
        assertEquals(3L, slots.activeRewrite())
        slots.clearRewrite(3L)
        assertEquals(0L, slots.activeRewrite())
        assertEquals(4L, slots.activeTidy())
    }

    @Test
    fun `连续 10 次改写不累积线程，线程名带请求号`() {
        val executor = RewriteBinderExecutor(maxThreads = 2)
        try {
            val threadIds = mutableSetOf<Int>()
            for (id in 1L..10L) {
                val out = executor.submit(id) {
                    threadIds += System.identityHashCode(Thread.currentThread())
                    assertEquals("rewrite-binder-$id", Thread.currentThread().name)
                    "ok-$id"
                }.get(5, TimeUnit.SECONDS)
                assertEquals("ok-$id", out)
            }
            assertTrue("线程数应封顶 2，实际 ${threadIds.size}", threadIds.size <= 2)
            assertTrue(executor.poolSize() <= 2)
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun `并发提交也最多 2 条线程同时跑`() {
        val executor = RewriteBinderExecutor(maxThreads = 2)
        try {
            val started = CountDownLatch(2)
            val release = CountDownLatch(1)
            val running = java.util.concurrent.atomic.AtomicInteger(0)
            val maxRunning = java.util.concurrent.atomic.AtomicInteger(0)
            val futures = (1L..4L).map { id ->
                executor.submit(id) {
                    val now = running.incrementAndGet()
                    maxRunning.updateAndGet { maxOf(it, now) }
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    running.decrementAndGet()
                    "ok-$id"
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            // 前 2 条占满，后 2 条在队列里等，不新建线程
            Thread.sleep(200)
            assertEquals(2, executor.poolSize())
            release.countDown()
            futures.forEach { assertTrue(it.get(5, TimeUnit.SECONDS)!!.startsWith("ok-")) }
            assertEquals(2, maxRunning.get())
        } finally {
            executor.shutdown()
        }
    }
}
