package com.kingzcheung.xime.plugin.core.util

import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.model.TrustLevel
import org.junit.Assert.assertEquals
import org.junit.Test

class PluginSignatureUtilTest {

    @Test
    fun `内置插件标记为官方`() {
        assertEquals(TrustLevel.TRUSTED, PluginSignatureUtil.classifyLuaPlugin(PluginSource.ASSET))
        assertEquals(TrustLevel.TRUSTED, PluginSignatureUtil.classifyLuaPlugin(PluginSource.SYSTEM))
    }

    @Test
    fun `市场官方插件标记为官方，市场第三方标记为第三方`() {
        assertEquals(TrustLevel.TRUSTED,
            PluginSignatureUtil.classifyLuaPlugin(PluginSource.REMOTE, "com.kingzcheung.xime.plugin.translate"))
        assertEquals(TrustLevel.THIRD_PARTY,
            PluginSignatureUtil.classifyLuaPlugin(PluginSource.REMOTE, "com.example.third_party"))
        assertEquals(TrustLevel.THIRD_PARTY, PluginSignatureUtil.classifyLuaPlugin(PluginSource.REMOTE))
    }

    @Test
    fun `用户导入的插件标记为第三方`() {
        assertEquals(TrustLevel.THIRD_PARTY, PluginSignatureUtil.classifyLuaPlugin(PluginSource.FILE))
        // 文件导入哪怕 id 和官方重名也不算官方。
        assertEquals(TrustLevel.THIRD_PARTY,
            PluginSignatureUtil.classifyLuaPlugin(PluginSource.FILE, "com.kingzcheung.xime.plugin.translate"))
    }
}
