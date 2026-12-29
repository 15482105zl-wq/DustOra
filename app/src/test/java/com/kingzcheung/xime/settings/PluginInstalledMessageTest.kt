package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.0.56 先修 3：非官方插件装好默认关闭，提示必须写明打开开关才能用；官方提示不变。 */
class PluginInstalledMessageTest {
    @Test fun `non-official plugin installed disabled says to turn it on`() {
        val message = ImportManager.pluginInstalledMessage("示例插件", isOfficial = false, startedDisabled = true)
        assertTrue(message.contains("已装好"))
        assertTrue(message.contains("默认关闭"))
        assertTrue(message.contains("打开它的开关后才能使用"))
    }

    @Test fun `official plugin message is unchanged`() {
        assertEquals("插件「字幕」安装成功",
            ImportManager.pluginInstalledMessage("字幕", isOfficial = true, startedDisabled = true))
        assertEquals("插件「字幕」安装成功",
            ImportManager.pluginInstalledMessage("字幕", isOfficial = true, startedDisabled = false))
    }
}
