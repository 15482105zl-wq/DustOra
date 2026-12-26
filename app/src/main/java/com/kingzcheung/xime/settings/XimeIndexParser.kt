package com.kingzcheung.xime.settings

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.kingzcheung.xime.plugin.core.util.VersionUtil

/**
 * 纯函数层：YAML 文本 → 模型；repo 相对路径解析；版本选择；appVersion 兼容性判定。
 * 不碰网络/Android，便于 100% 单测。
 */
object XimeIndexParser {

    private val yaml = Yaml(configuration = YamlConfiguration(strictMode = false))

    fun parseIndex(text: String): MarketIndex =
        yaml.decodeFromString(MarketIndex.serializer(), text)

    fun parseSubIndex(text: String): SchemesSubIndex =
        yaml.decodeFromString(SchemesSubIndex.serializer(), text)

    /** 解析扁平索引（rimes/index.yaml），其中 schemas 直接内联 MarketScheme 列表。 */
    fun parseDirectIndex(text: String): SchemasDirectIndex =
        yaml.decodeFromString(SchemasDirectIndex.serializer(), text)

    /** 解析插件扁平索引（plugins/index.yaml）。 */
    fun parsePluginsDirectIndex(text: String): PluginsDirectIndex =
        yaml.decodeFromString(PluginsDirectIndex.serializer(), text)

    fun parseScheme(text: String): MarketScheme =
        yaml.decodeFromString(MarketScheme.serializer(), migrateDownloadUrl(text))

    /**
     * 兼容旧格式 `downloadUrl: "..."` → 新格式 `downloadUrl:\n  - url: "..."`。
     * kaml 不支持在序列化器中做类型自适应，所以在文本层预处理。
     */
    private fun migrateDownloadUrl(yaml: String): String {
        return yaml.replace(Regex("""^(\s*)downloadUrl:\s+"([^"]*)"\s*$""", RegexOption.MULTILINE)) { match ->
            val indent = match.groupValues[1]
            val url = match.groupValues[2]
            "${indent}downloadUrl:\n${indent}  - url: \"$url\""
        }
    }

    /** 以 repo 相对路径为中心解析引用（去 ./、相对当前文件目录、折叠 ..、绝对 / 视为根）。 */
    fun resolveRepoPath(currentPath: String, ref: String): String {
        val r = ref.trim()
        val joined = when {
            r.startsWith("/") -> r.removePrefix("/")
            else -> {
                val base = currentPath.substringBeforeLast('/', "")
                if (base.isEmpty()) r else "$base/$r"
            }
        }
        val segs = ArrayDeque<String>()
        for (seg in joined.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (segs.isNotEmpty()) segs.removeLast()
                else -> segs.addLast(seg)
            }
        }
        return segs.joinToString("/")
    }

    /**
     * appVersion 兼容性（双体系）：空→true；>=X.Y.Z 取数值核心比较；无法解析→fail-open true。
     * 拿哪个版本比由 [VersionUtil.baselineFor] 定（与插件安装同一口径，不在这里再抄一份）：
     * 约束主版本 >=2 拿 DustOra 自身版本号 [dustoraVersion] 比，1.x 约束是上游体系、
     * 拿上游基线比，两边不能混比。[dustoraVersion] 为空时 baselineFor 给空串、
     * 数值核心解析不出 → fail-open。
     */
    fun isCompatible(dustoraVersion: String, constraint: String): Boolean {
        val c = constraint.trim()
        if (c.isEmpty()) return true
        if (!c.startsWith(">=")) return true // 不支持的操作符 → fail-open
        val minVersion = c.removePrefix(">=").trim()
        val min = numericCore(minVersion)
        val app = numericCore(VersionUtil.baselineFor(dustoraVersion, minVersion))
        // 任一无法解析（如 nightly-日期-commit、master 等非语义化版本号）→ fail-open
        if (min == null || app == null) return true
        for (i in 0..2) {
            if (app[i] != min[i]) return app[i] > min[i]
        }
        return true
    }

    /** 供"需 App ≥ x.y.z"文案。 */
    fun minAppVersionLabel(constraint: String): String {
        val c = constraint.trim()
        return when {
            c.startsWith(">=") -> c.removePrefix(">=").trim()
            c.startsWith(">") -> c.removePrefix(">").trim()
            else -> c
        }
    }

    fun toItem(
        scheme: MarketScheme,
        dustoraVersion: String,
        installedVersion: String? = null,
    ): MarketSchemeItem =
        MarketSchemeItem(
            scheme = scheme,
            compatible = isCompatible(dustoraVersion, scheme.appVersion),
            minAppVersion = minAppVersionLabel(scheme.appVersion),
            installedVersion = installedVersion,
        )

    /** 插件条目：兼容性判定与方案一致（appVersion 约束）。[installedVersions] 为本地已安装版本表（id → versionName）。 */
    fun toPluginItem(
        plugin: MarketPlugin,
        dustoraVersion: String,
        installedVersions: Map<String, String>,
    ): MarketPluginItem {
        val installedVersion = installedVersions[plugin.id]
        return MarketPluginItem(
            plugin = plugin,
            compatible = isCompatible(dustoraVersion, plugin.appVersion),
            minAppVersion = minAppVersionLabel(plugin.appVersion),
            installed = installedVersion != null,
            installedVersion = installedVersion,
        )
    }

    /** 取版本号的数值核心 major.minor.patch（忽略 -beta/+build 后缀，缺位补 0）；无法解析返回 null。 */
    private fun numericCore(v: String): List<Int>? {
        val core = v.trim().takeWhile { it != '-' && it != '+' }
        if (core.isEmpty()) return null
        val parts = core.split('.').map { it.toIntOrNull() ?: return null }
        return (parts + listOf(0, 0, 0)).take(3)
    }
}
