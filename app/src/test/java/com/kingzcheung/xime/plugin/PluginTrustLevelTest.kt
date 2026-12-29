package com.kingzcheung.xime.plugin

import com.kingzcheung.xime.plugin.core.model.PluginSource
import com.kingzcheung.xime.plugin.core.model.TrustLevel
import com.kingzcheung.xime.plugin.core.util.PluginSignatureUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    /**
     * 92 门禁：自家市场目录（store/plugins/index.yaml）里的插件都得是官方，
     * id 必须都在 [PluginSignatureUtil.OFFICIAL_PLUGIN_IDS] 白名单里——
     * 漏加的装上会显示「第三方」、声明域名还要逐个授权。新官方插件上架时两边一起加。
     * 白名单直接读生产代码那份，不在这里复制。
     */
    @Test fun `市场目录里的插件 id 都在官方白名单里`() {
        val index = repoFile("store/plugins/index.yaml").readText()
        val ids = Regex("""(?m)^- id: (.+)$""").findAll(index)
            .map { it.groupValues[1].trim().trim('\'', '"') }.toList()
        assertTrue("市场目录读不到插件 id，门禁失效", ids.isNotEmpty())
        val missing = ids.filter { it !in PluginSignatureUtil.OFFICIAL_PLUGIN_IDS }
        assertTrue(
            "这些市场插件 id 不在官方白名单里，装上会显示「第三方」：" +
                "$missing。把它们加进 PluginSignatureUtil.OFFICIAL_PLUGIN_IDS",
            missing.isEmpty())
        // 目录里的每个插件按市场来源判定都得是官方，和上面同一口径。
        ids.forEach {
            assertEquals(it, TrustLevel.TRUSTED,
                PluginSignatureUtil.classifyLuaPlugin(PluginSource.REMOTE, it))
        }
    }

    /** Gradle 跑单元测试时工作目录是 app/；直接在仓库根跑也认（同 LanguagePackPlacementTest）。 */
    private fun repoFile(path: String): File =
        listOf(File("../$path"), File(path)).firstOrNull { it.exists() } ?: error("找不到 $path")
}
