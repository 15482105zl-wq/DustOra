package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 门禁（2.0.10 剪贴板分组崩溃）：有入口跳的路由必须在 NavHost 里注册 destination。
 * 当时入口和搜索都跳 ClipboardGroups，NavHost 没注册，一点就崩。
 * 这里扫源码：搜索索引的每个 target、设置页里每次 navigate 的路由，
 * 都要能在 SettingsScreen 的 composable 注册里找到（带参数的按 ? 前的路径对）。
 */
class SettingsRouteDestinationTest {
    private val dir = File("src/main/java/com/kingzcheung/xime/ui/settings")
    private val screen by lazy { File(dir, "SettingsScreen.kt").readText() }
    private val routes by lazy {
        Regex("""const val (\w+) = "([^"]+)"""")
            .findAll(File(dir, "SettingsRoutes.kt").readText())
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    /** NavHost 里注册了的路径（? 前的部分；category.route 是布局分类，单独算）。 */
    private val destinations by lazy {
        val out = mutableSetOf<String>()
        Regex("""composable\(\s*(?:route\s*=\s*)?(?:"([^"]+)"|SettingsRoutes\.(\w+)|"\$\{SettingsRoutes\.(\w+)\}[^"]*")""")
            .findAll(screen).forEach { m ->
                val literal = m.groupValues[1]
                val constName = m.groupValues[2].ifEmpty { m.groupValues[3] }
                var value = if (literal.isNotEmpty()) literal else routes[constName].orEmpty()
                // composable("${SettingsRoutes.Market}?tab={tab}") 这种拼出来的注册。
                Regex("\\$\\{SettingsRoutes\\.(\\w+)\\}").find(value)?.let {
                    value = routes[it.groupValues[1]].orEmpty()
                }
                if (value.isNotEmpty()) out += value.substringBefore('?').substringBefore('/')
            }
        // 布局分类页（26 键 / 九键与 14 键）按 category.route 注册。
        LayoutInputCategory.entries.forEach { out += it.route.substringBefore('?') }
        out
    }

    private fun hasDestination(target: String): Boolean {
        if (target.startsWith("activity:")) return true
        // 外链结果（如官方网站，40）打开浏览器，不进 NavHost。
        if (target.startsWith(SEARCH_TARGET_EXTERNAL_PREFIX)) return true
        // 弹窗结果（如我们的开源应用）直接在设置首页弹介绍，不进 NavHost。
        if (target.startsWith(SEARCH_TARGET_DIALOG_PREFIX)) return true
        return target.substringBefore('?').substringBefore('/') in destinations
    }

    @Test fun everySearchTargetHasDestination() {
        val missing = SettingsSearchIndex.filter { !hasDestination(it.target) }
            .map { "${it.title} -> ${it.target}" }
        assertTrue("搜索跳过去没有页面（会崩）：\n" + missing.joinToString("\n"), missing.isEmpty())
    }

    @Test fun everyNavigatedRouteHasDestination() {
        val navigated = mutableSetOf<String>()
        dir.listFiles { f -> f.extension == "kt" }!!.forEach { file ->
            val text = file.readText()
            Regex("""(?:navigate|onNavigateToRoute|onOpenLayout|onOpenRoute)\(\s*(?:SettingsRoutes\.(\w+)|"([^"]+)")""")
                .findAll(text).forEach { m ->
                    var value = if (m.groupValues[2].isNotEmpty()) m.groupValues[2]
                        else routes[m.groupValues[1]].orEmpty()
                    // navigate("${SettingsRoutes.PluginSettings}/$id") 这种拼出来的路由。
                    Regex("\\$\\{SettingsRoutes\\.(\\w+)\\}").find(value)?.let {
                        value = routes[it.groupValues[1]].orEmpty()
                    }
                    if (value.isNotEmpty()) navigated += value
                }
            // pluginPageRoute(...) 跳插件设置/详情，两条都已注册。
            if ("pluginPageRoute(" in text) {
                navigated += SettingsRoutes.PluginSettings
                navigated += SettingsRoutes.PluginDetail
            }
        }
        val missing = navigated.filter { !hasDestination(it) }
        assertTrue("入口跳过去没有页面（会崩）：$missing", missing.isEmpty())
    }

    /** 搜索是捷径不是唯一入口：每个页面都要有正常点击入口（旧深链白名单除外）。 */
    @Test fun everyDestinationReachableByTapping() {
        val whitelist = setOf("main", "advanced_settings", "more_settings", "other_settings")
        val tapped = mutableSetOf<String>()
        File("src/main/java").walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            if (file.name in setOf("SettingsSearch.kt", "SettingsRoutes.kt")) return@forEach
            val text = file.readText()
            // SettingsScreen 里只算 navigate 跳转（行点击的落点），composable 注册不算入口。
            if (file.name == "SettingsScreen.kt") {
                Regex("""navigate\(\s*(?:SettingsRoutes\.(\w+)|"([^"]+)")""").findAll(text).forEach { m ->
                    val value = if (m.groupValues[2].isNotEmpty()) m.groupValues[2]
                        else routes[m.groupValues[1]].orEmpty()
                    if (value.isNotEmpty()) tapped += value.substringBefore('?').substringBefore('/')
                }
                return@forEach
            }
            Regex("""SettingsRoutes\.(\w+)""").findAll(text).forEach { m ->
                routes[m.groupValues[1]]?.let { tapped += it.substringBefore('?').substringBefore('/') }
            }
            if ("pluginPageRoute(" in text) {
                tapped += SettingsRoutes.PluginSettings.substringBefore('/')
                tapped += SettingsRoutes.PluginDetail.substringBefore('/')
            }
            LayoutInputCategory.entries.forEach { tapped += it.route.substringBefore('?') }
        }
        val unreachable = destinations - tapped - whitelist
        assertTrue("只能靠搜索/深链到达的页面：$unreachable", unreachable.isEmpty())
    }

    /** 搜索路径文字要和实际点击的行名一致，不许写旧名字。 */
    @Test fun searchPathsUseCurrentRowNames() {
        val stale = SettingsSearchIndex.filter {
            "主题与外观" in it.path || it.path.endsWith("更多语音设置") && it.target == SettingsRoutes.ModelLocal
        }.map { "${it.title} -> ${it.path}" }
        assertTrue("搜索路径是旧名字：\n" + stale.joinToString("\n"), stale.isEmpty())
    }

    @Test fun clipboardGroupsIsRegistered() {
        assertTrue(SettingsRoutes.ClipboardGroups in destinations)
    }
}
