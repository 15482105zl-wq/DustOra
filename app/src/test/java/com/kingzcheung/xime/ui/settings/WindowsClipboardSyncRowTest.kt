package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 60、98：Windows 同步插件与内置扫码连接分开；装了进同步页并按状态写，没装才去市场。 */
class WindowsClipboardSyncRowTest {

    @Test fun notInstalledGoesToMarketAndMentionsBuiltin() {
        val row = windowsClipboardSyncRow(false, false, false, false)
        assertFalse(row.openSyncPage)
        assertEquals("去安装", row.status)
        assertTrue(row.subtitle.contains("内置的扫码连接"))
    }

    @Test fun installedStatesOpenSyncPage() {
        assertEquals("未启用", windowsClipboardSyncRow(true, false, false, false).status)
        assertEquals("未选用", windowsClipboardSyncRow(true, true, false, true).status)
        assertEquals("同步关着", windowsClipboardSyncRow(true, true, true, false).status)
        val on = windowsClipboardSyncRow(true, true, true, true)
        assertEquals("同步中", on.status)
        assertTrue(on.openSyncPage)
        assertTrue(windowsClipboardSyncRow(true, false, false, false).openSyncPage)
    }
}
