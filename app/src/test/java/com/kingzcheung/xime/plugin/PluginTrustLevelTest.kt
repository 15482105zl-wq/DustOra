package com.kingzcheung.xime.plugin

import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.model.TrustLevel
import com.kingzcheung.xime.plugin.core.util.PluginSignatureUtil
import org.junit.Assert.assertEquals
import org.junit.Test

/** 插件管理里的「官方 / 第三方」：内置和已知官方插件是官方，市场第三方和自己导入的文件是第三方。 */
class PluginTrustLevelTest {
    @Test fun `内置和市场官方插件显示官方`() {
        listOf(PluginSource.SYSTEM, PluginSource.ASSET).forEach {
            assertEquals(it.name, TrustLevel.TRUSTED, PluginSignatureUtil.classifyLuaPlugin(it))
        }
        assertEquals(TrustLevel.TRUSTED, PluginSignatureUtil.classifyLuaPlugin(
            PluginSource.REMOTE, "com.kingzcheung.xime.plugin.ai_rewrite"))
    }

    @Test fun `市场第三方显示第三方`() {
        assertEquals(TrustLevel.THIRD_PARTY, PluginSignatureUtil.classifyLuaPlugin(
            PluginSource.REMOTE, "com.example.some_plugin"))
    }

    @Test fun `自己导入的文件显示第三方`() {
        assertEquals(TrustLevel.THIRD_PARTY, PluginSignatureUtil.classifyLuaPlugin(PluginSource.FILE))
    }
}
