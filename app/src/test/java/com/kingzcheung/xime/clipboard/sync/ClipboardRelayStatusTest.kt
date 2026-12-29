package com.kingzcheung.xime.clipboard.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 81：关剪贴板同步后跨网络同步状态不沿用旧的已连接/已上传。 */
class ClipboardRelayStatusTest {

    @Test fun detachSaysNotSyncingWhileRelaySwitchStaysOn() {
        assertTrue(relayStatusAfterDetach(true).contains("现在没在同步"))
        assertEquals("未开启", relayStatusAfterDetach(false))
    }

    @Test fun attachRestoresWaitingStatus() {
        assertEquals("已开启，等打开键盘时连接网盘", relayStatusAfterAttach(true, true))
        assertEquals("未开启", relayStatusAfterAttach(false, true))
        assertTrue(relayStatusAfterAttach(true, false).contains("失败"))
    }
}
