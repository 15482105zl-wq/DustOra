package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.settings.MarketPlugin
import com.kingzcheung.xime.settings.PluginsDirectIndex
import com.kingzcheung.xime.viewmodel.PluginUpdateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件更新提醒：扩展管理行上写明、首页和模型同一行。
 * 判定和插件市场同一套（目录版本高于本机且兼容才算）。
 */
class PluginUpdateNoticeTest {

    private val aiRewrite = "com.kingzcheung.xime.plugin.ai_rewrite"

    private fun catalog(vararg plugins: MarketPlugin) = PluginsDirectIndex(plugins = plugins.toList())

    private fun plugin(
        id: String = aiRewrite,
        currentVersion: String = "0.8.1",
        appVersion: String = ">=1.16.12",
    ) = MarketPlugin(id = id, name = "AI 改写", appVersion = appVersion, currentVersion = currentVersion)

    private fun updateIds(
        index: PluginsDirectIndex,
        installed: Map<String, String>,
        hostVersion: String = "2.0.45",
    ) = PluginUpdateCheck.updateIds(PluginUpdateCheck.catalogItems(index, hostVersion, installed))

    @Test
    fun installedAiRewrite070SeesNewerCatalogVersion() {
        // 已装 0.7.0、目录 0.8.1：一眼能看到有新版本。
        assertEquals(setOf(aiRewrite), updateIds(catalog(plugin()), mapOf(aiRewrite to "0.7.0")))
    }

    @Test
    fun sameOrNewerInstalledVersionIsNotAnUpdate() {
        assertEquals(emptySet<String>(), updateIds(catalog(plugin()), mapOf(aiRewrite to "0.8.1")))
        assertEquals(emptySet<String>(), updateIds(catalog(plugin()), mapOf(aiRewrite to "0.9.0")))
    }

    @Test
    fun uninstalledPluginIsNotAnUpdate() {
        assertEquals(emptySet<String>(), updateIds(catalog(plugin()), emptyMap()))
    }

    @Test
    fun retiredPluginIsNotCounted() {
        val retired = "com.kingzcheung.xime.plugin.ai_reply"
        assertEquals(
            emptySet<String>(),
            updateIds(catalog(plugin(id = retired)), mapOf(retired to "0.1.0")),
        )
    }

    @Test
    fun incompatibleNewVersionIsNotOfferedAsUpdate() {
        // 新版要求更高的 DustOra 版本：点了也装不上，不算能更新。
        assertEquals(
            emptySet<String>(),
            updateIds(catalog(plugin(appVersion = ">=2.0.99")), mapOf(aiRewrite to "0.7.0")),
        )
    }

    @Test
    fun extensionRowSubtitleSaysUpdateOnlyWhenThereIsOne() {
        val row = EXTENSION_ROWS.first { it.pluginId == aiRewrite }
        assertEquals("有新版本，点击更新", extensionRowSubtitle(row, setOf(aiRewrite)))
        assertEquals(row.subtitle, extensionRowSubtitle(row, emptySet()))
        assertEquals(row.subtitle, extensionRowSubtitle(row, setOf("com.example.other")))
    }

    @Test
    fun homeNoticeCombinesModelsAndPluginsInOneRow() {
        assertNull(homeUpdateNotice(0, 0))

        val modelsOnly = homeUpdateNotice(2, 0)!!
        assertEquals("2 个模型有新版本", modelsOnly.title)
        assertEquals(SettingsRoutes.ModelLocal, modelsOnly.route)

        val pluginsOnly = homeUpdateNotice(0, 1)!!
        assertEquals("1 个插件有新版本", pluginsOnly.title)
        assertEquals(SettingsRoutes.Extensions, pluginsOnly.route)

        val both = homeUpdateNotice(2, 1)!!
        assertEquals("2 个模型、1 个插件有新版本", both.title)
        assertTrue("副标题要说清两边各去哪更新", "扩展管理" in both.subtitle && "模型管理" in both.subtitle)
        assertEquals(SettingsRoutes.Extensions, both.route)
    }
}
