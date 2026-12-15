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

    @Test fun clipboardGroupsIsRegistered() {
        assertTrue(SettingsRoutes.ClipboardGroups in destinations)
    }
}
