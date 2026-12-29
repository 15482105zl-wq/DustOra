package com.kingzcheung.xime.clipboard.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2.0.55 第 10 项：同步暂停后，主机不许再给配对设备读写剪贴板。
 * 以前 DeviceHost.route 只认令牌，同步关了只要「允许其他设备连接」还开着，
 * 配对设备照样能 GET 读、PUT 写。这里锁住暂停即停，同时保住主机模式。
 */
class DeviceHostPauseTest {
    @Test fun pausedSyncStopsHostReadWriteEvenWhenHostToggleStaysOn() {
        // 用户暂停了本机同步，但「允许其他设备连接」还开着：不能读写。
        assertFalse(deviceHostClipboardAllowed(hostEnabled = true, receiving = false, syncPaused = true))
        // 桥还没来得及停（receiving 还没翻 false）时也一样，暂停优先。
        assertFalse(deviceHostClipboardAllowed(hostEnabled = true, receiving = true, syncPaused = true))
        assertFalse(deviceHostClipboardAllowed(hostEnabled = false, receiving = true, syncPaused = true))
    }

    @Test fun hostOnlyModeStillServesPairedDevices() {
        // 只开主机、从没开过本机同步（不算暂停）：手机配平板照常读写。
        assertTrue(deviceHostClipboardAllowed(hostEnabled = true, receiving = false, syncPaused = false))
    }

    @Test fun runningSyncStillReceivesPushes() {
        // 本机同步开着、桥在跑，没开主机开关也要能收对方推来的。
        assertTrue(deviceHostClipboardAllowed(hostEnabled = false, receiving = true, syncPaused = false))
        assertTrue(deviceHostClipboardAllowed(hostEnabled = true, receiving = true, syncPaused = false))
    }

    @Test fun everythingOffServesNothing() {
        assertFalse(deviceHostClipboardAllowed(hostEnabled = false, receiving = false, syncPaused = false))
        assertFalse(deviceHostClipboardAllowed(hostEnabled = false, receiving = false, syncPaused = true))
    }
}
