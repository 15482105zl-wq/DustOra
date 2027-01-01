package com.kingzcheung.xime.service

import org.junit.Assert.*
import org.junit.Test

class InputReadinessTest {
    @Test fun delayedSystemTouchCannotBecomeAKeyAfterStartup() {
        var clock = 10L
        val gate = InputReadiness { clock }
        clock = 100L
        gate.completeStartup()
        assertFalse(gate.acceptsEvent(20L))
        assertTrue(gate.acceptsEvent(101L))
        gate.deployment(false) // Repeated completion must not cancel a valid ongoing touch.
        assertTrue(gate.acceptsEvent(101L))
    }
    @Test fun nativeInitializationCompletionDoesNotEnableTyping() {
        val gate = InputReadiness()
        gate.deployment(true)
        gate.deployment(false)
        assertNull(gate.ticket())
        gate.completeStartup()
        assertNotNull(gate.ticket())
    }
    @Test fun keysTappedDuringDeploymentNeverAcquireTickets() {
        val gate = InputReadiness()
        val taps = List(100) { gate.ticket() }
        gate.completeStartup()
        assertTrue(taps.all { it == null })
        assertTrue(gate.accepts(gate.ticket()!!))
    }
    @Test fun redeploymentDiscardsOldQueueEntriesEvenAfterItFinishes() {
        val gate = InputReadiness()
        gate.completeStartup()
        val old = gate.ticket()!!
        gate.deployment(true)
        assertNull(gate.ticket())
        assertFalse(gate.accepts(old))
        gate.deployment(false)
        assertFalse(gate.accepts(old))
        assertTrue(gate.accepts(gate.ticket()!!))
    }
    @Test fun editorSwitchInvalidatesQueuedKeysWithoutDisablingNewInput() {
        val gate = InputReadiness()
        gate.completeStartup()
        val old = gate.ticket()!!
        gate.newEditorSession()
        assertFalse(gate.accepts(old))
        assertTrue(gate.accepts(gate.ticket()!!))
    }
    @Test fun destroyedServiceCannotBeReopenedByLateDeploymentCompletion() {
        val gate = InputReadiness()
        gate.completeStartup()
        val old = gate.ticket()!!
        gate.close()
        gate.completeStartup()
        gate.deployment(false)
        assertNull(gate.ticket())
        assertFalse(gate.accepts(old))
    }
    @Test fun downloadAndDeploymentBothMustFinishBeforeReady() {
        // 5.5：引用计数——下载和部署并发，一个先完不算 ready，两个都完才 ready。
        val gate = InputReadiness()
        gate.completeStartup()
        val download = gate.beginDeployment()
        val deploy = gate.beginDeployment()
        assertNull(gate.ticket())
        gate.endDeployment(download)
        assertNull(gate.ticket())
        gate.endDeployment(download) // 重复交回不重复计数
        assertNull(gate.ticket())
        gate.endDeployment(deploy)
        assertNotNull(gate.ticket())
    }
    @Test fun completeStartupDoesNotReleaseOpenDownloadToken() {
        val gate = InputReadiness()
        val download = gate.beginDeployment()
        gate.completeStartup()
        assertNull(gate.ticket())
        gate.deployment(false)
        assertNull(gate.ticket())
        gate.endDeployment(download)
        assertNotNull(gate.ticket())
    }
    @Test fun describeReportsTheGateWithoutInput() {
        var clock = 50L
        val gate = InputReadiness { clock }
        assertEquals("ready=false startup=false closed=false gen=0 deployments=0 readyAgoMs=-", gate.describe())
        gate.completeStartup()
        clock = 80L
        assertEquals("ready=true startup=true closed=false gen=0 deployments=0 readyAgoMs=30", gate.describe())
    }
}
