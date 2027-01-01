package com.kingzcheung.xime.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 滑条来回拖连发部署请求时只跑一轮+合并重跑一次，不排队叠加（2026-12-31 真机卡加载词库）。 */
class DeployCoalescerTest {
    @Test fun `第一轮要跑，跑的过程中再来的合并`() {
        val c = DeployCoalescer()
        assertTrue(c.request())
        assertFalse(c.request())
        assertFalse(c.request())
        // 跑完发现期间有新请求：只重跑一次
        assertTrue(c.finish())
        assertFalse(c.finish())
    }
    @Test fun `没新请求跑完就收工，之后能再起一轮`() {
        val c = DeployCoalescer()
        assertTrue(c.request())
        assertFalse(c.finish())
        assertTrue(c.request())
        assertFalse(c.finish())
    }
    @Test fun `重跑期间再来请求再合并一轮`() {
        val c = DeployCoalescer()
        assertTrue(c.request()); assertFalse(c.request()); assertTrue(c.finish())
        assertFalse(c.request()); assertTrue(c.finish()); assertFalse(c.finish())
    }
    @Test fun `取消或Error时强制复位，之后能再起一轮`() {
        // 跑的过程中来了新请求（again=true）时被取消：finish() 会返回 true 却没人重跑，
        // running 卡死。abort() 必须把 running/again 一起清掉。
        val c = DeployCoalescer()
        assertTrue(c.request()); assertFalse(c.request())
        c.abort()
        assertTrue(c.request())
        assertFalse(c.finish())
        // 没在跑时 abort 也无碍。
        c.abort()
        assertTrue(c.request()); assertFalse(c.finish())
    }
}
