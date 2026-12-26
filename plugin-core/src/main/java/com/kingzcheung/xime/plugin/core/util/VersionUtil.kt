package com.kingzcheung.xime.plugin.core.util

import android.content.Context

/**
 * 简单的版本号比较与插件兼容性判定。
 *
 * 版本号形如 "2.6.0-beta3"，比较时忽略预发布/构建后缀，仅取数字段（最多 4 段）逐位比较。
 */
object VersionUtil {

    /**
     * 当前代码对应的上游基线版本。
     *
     * DustOra 自己的版本号（2.x）与上游 CyIME 的版本号（1.x）是两套体系，
     * 兼容性约束（商店索引 appVersion、插件 min/maxHostVersion、方案 appVersion）
     * 按约束自己的主版本选基准，见 [isHostSupportedDual]：主版本 >=2 的约束是
     * DustOra 体系，拿 DustOra 的 versionName 比；1.x 约束是上游体系，拿这个
     * 基线比。两边不能混比——拿 2.0.x 比 1.x 约束会把要求上游 >=1.17.0 的插件
     * 误判兼容，拿 1.16.x 基线比 2.0.44 约束则永远判不兼容、装不上。
     * 合并上游新版本时手动更新这里。
     */
    const val UPSTREAM_BASE_VERSION = "1.16.12"

    /** 读取宿主 app 的 versionName（DustOra 自己的版本号；双体系判定里给 >=2 约束用）。 */
    fun getHostVersionName(context: Context): String? {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (e: Exception) {
            null
        }
    }

    /** 判断宿主版本 [hostVersion] 是否落在插件声明的 [min]/[max] 范围内。min/max 为 null 表示不限。 */
    fun isHostSupported(hostVersion: String, min: String?, max: String?): Boolean {
        if (min.isNullOrBlank() && max.isNullOrBlank()) return true
        val host = parse(hostVersion) ?: return true
        if (!min.isNullOrBlank()) {
            val m = parse(min) ?: return true
            if (compare(host, m) < 0) return false
        }
        if (!max.isNullOrBlank()) {
            val m = parse(max) ?: return true
            if (compare(host, m) > 0) return false
        }
        return true
    }

    /**
     * 双体系兼容性判定：[min]/[max] 各自按自己的主版本选基准——主版本 >=2 拿
     * DustOra 自身版本号 [dustoraVersion] 比，1.x（及更小）拿上游基线
     * [UPSTREAM_BASE_VERSION] 比；min/max 体系不一致时各自选，互不影响。
     * 约束或选中的基准无法解析时该条约束 fail-open（不拦），与 [isHostSupported] 一致。
     */
    fun isHostSupportedDual(dustoraVersion: String?, min: String?, max: String?): Boolean {
        if (!min.isNullOrBlank()) {
            val m = parse(min)
            val host = m?.let { parse(baselineFor(dustoraVersion, it)) }
            if (m != null && host != null && compare(host, m) < 0) return false
        }
        if (!max.isNullOrBlank()) {
            val m = parse(max)
            val host = m?.let { parse(baselineFor(dustoraVersion, it)) }
            if (m != null && host != null && compare(host, m) > 0) return false
        }
        return true
    }

    /** 约束 [constraint] 该拿哪个基准比：主版本 >=2 用 DustOra 自身版本，否则用上游基线。 */
    fun baselineFor(dustoraVersion: String?, constraint: String): String {
        val major = parse(constraint)?.get(0) ?: return UPSTREAM_BASE_VERSION
        return if (major >= 2) dustoraVersion.orEmpty() else UPSTREAM_BASE_VERSION
    }

    private fun baselineFor(dustoraVersion: String?, constraint: IntArray): String =
        if (constraint[0] >= 2) dustoraVersion.orEmpty() else UPSTREAM_BASE_VERSION

    /** 比较两个版本号：a < b 返回负数，a > b 返回正数，相等返回 0。 */
    fun compare(a: String, b: String): Int {
        val pa = parse(a) ?: return 0
        val pb = parse(b) ?: return 0
        return compare(pa, pb)
    }

    private fun parse(v: String): IntArray? {
        val digits = v.split(Regex("[.\\-+]"))
            .filter { it.isNotEmpty() && it.all(Char::isDigit) }
        if (digits.isEmpty()) return null
        return IntArray(4) { i -> digits.getOrNull(i)?.toIntOrNull() ?: 0 }
    }

    private fun compare(a: IntArray, b: IntArray): Int {
        for (i in 0 until 4) {
            if (a[i] != b[i]) return if (a[i] > b[i]) 1 else -1
        }
        return 0
    }
}
