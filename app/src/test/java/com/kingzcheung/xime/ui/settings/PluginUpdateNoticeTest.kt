package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.settings.MarketPlugin
import com.kingzcheung.xime.settings.PluginsDirectIndex
import com.kingzcheung.xime.update.AppRelease
import com.kingzcheung.xime.update.AppUpdateState
import com.kingzcheung.xime.viewmodel.PluginUpdateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 插件更新提醒：扩展管理行上写明、首页和模型同一小节。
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
    fun homeNoticeOnlyModelsKeepsSingleRow() {
        assertNull(homeUpdateNotice(0, 0))

        val modelsOnly = homeUpdateNotice(2, 0)!!
        assertEquals("模型更新", modelsOnly.sectionTitle)
        assertEquals(1, modelsOnly.rows.size)
        assertEquals("2 个模型有新版本", modelsOnly.rows[0].title)
        assertEquals("点击前往「模型管理」更新", modelsOnly.rows[0].subtitle)
        assertEquals(SettingsRoutes.ModelLocal, modelsOnly.rows[0].route)
    }

    @Test
    fun homeNoticeOnlyPluginsKeepsSingleRow() {
        val pluginsOnly = homeUpdateNotice(0, 1)!!
        assertEquals("插件更新", pluginsOnly.sectionTitle)
        assertEquals(1, pluginsOnly.rows.size)
        assertEquals("1 个插件有新版本", pluginsOnly.rows[0].title)
        assertEquals("点击前往「扩展管理」更新", pluginsOnly.rows[0].subtitle)
        assertEquals(SettingsRoutes.Extensions, pluginsOnly.rows[0].route)
    }

    @Test
    fun homeNoticeBothModelsAndPluginsTwoRowsInOneSection() {
        // 同时有更新：同一小节两行，模型行去模型管理、插件行去扩展管理，
        // 不能合并成一行只跳一边。
        val both = homeUpdateNotice(2, 3)!!
        assertEquals("模型与插件更新", both.sectionTitle)
        assertEquals(2, both.rows.size)

        assertEquals("2 个模型有新版本", both.rows[0].title)
        assertEquals("点击前往「模型管理」更新", both.rows[0].subtitle)
        assertEquals(SettingsRoutes.ModelLocal, both.rows[0].route)

        assertEquals("3 个插件有新版本", both.rows[1].title)
        assertEquals("点击前往「扩展管理」更新", both.rows[1].subtitle)
        assertEquals(SettingsRoutes.Extensions, both.rows[1].route)
    }

    @Test
    fun homeTwoUpdateRowsAreIndependent() {
        // 首页两行更新提示互不影响：第一行是应用新版本，第二行是模型/插件。
        val release = AppRelease(
            version = "2.0.47", tag = "v2.0.47",
            pageUrl = "https://example.invalid/releases/v2.0.47", asset = null,
        )
        assertEquals(release, pendingUpdate(AppUpdateState.Available(release)))
        assertEquals(release, pendingUpdate(AppUpdateState.Downloading(release, 1, 2)))
        assertEquals(release,
            pendingUpdate(AppUpdateState.ReadyToInstall(release, java.io.File("x.apk"))))
        assertEquals(release, pendingUpdate(AppUpdateState.Failed("失败", release)))
        assertNull(pendingUpdate(AppUpdateState.Idle))
        assertNull(pendingUpdate(AppUpdateState.Checking))
        assertNull(pendingUpdate(AppUpdateState.UpToDate("2.0.46")))
        assertNull(pendingUpdate(AppUpdateState.Failed("失败", null)))
        // 应用行没提示时模型/插件小节照常出，反过来也一样。
        assertNull(homeUpdateNotice(0, 0))
        assertEquals("1 个插件有新版本", homeUpdateNotice(0, 1)!!.rows[0].title)
    }

    @Test
    fun returningHomeRechecksUpdateCounts() {
        // 返回首页重查：模型数、插件数、更新后提示都挂在回到前台（RESUMED）上，
        // 不是只在首页第一次出现时查一次——在子页更新完回来，旧提醒要自己消失。
        val main = java.io.File(
            "src/main/java/com/kingzcheung/xime/ui/settings/SettingsMainScreen.kt").readText()
        val recheck = main.substringAfter("返回首页重查")
            .substringBefore("val density")
        assertTrue("重查没挂 RESUMED", "repeatOnLifecycle" in recheck &&
            "Lifecycle.State.RESUMED" in recheck)
        assertTrue("返回首页不重查模型更新数", "modelUpdateCount =" in recheck)
        assertTrue("返回首页不重查插件更新数", "PluginUpdateCheck.check" in recheck)
        assertTrue("返回首页不重查更新后提示", "ReleaseNotes.shouldPromptNow" in recheck)
    }
}
