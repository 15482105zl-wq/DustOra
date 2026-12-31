package com.kingzcheung.xime.plugin.core.util

import android.content.Context

/**
 * 简单的版本号比较与插件兼容性判定。
 *
 * 版本号形如 "v2.6.0-beta3"：开头的 v 剥掉，构建后缀（+ 后面）丢掉，数字段不限段数、
 * 逐段比（缺段按 0，段值再大也不溢出）；预发布后缀排在同号正式版前面
 * （alpha < beta < rc < 正式版），同类预发布再比后面的数字。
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
        val major = parse(constraint)?.segments?.firstOrNull() ?: return UPSTREAM_BASE_VERSION
        return if (major >= java.math.BigInteger.TWO) dustoraVersion.orEmpty() else UPSTREAM_BASE_VERSION
    }

    private fun baselineFor(dustoraVersion: String?, constraint: Parsed): String =
        if (constraint.segments.first() >= java.math.BigInteger.TWO) dustoraVersion.orEmpty()
        else UPSTREAM_BASE_VERSION

    /** 比较两个版本号：a < b 返回负数，a > b 返回正数，相等返回 0；任一认不出按相等（fail-open）。 */
    fun compare(a: String, b: String): Int {
        val pa = parse(a) ?: return 0
        val pb = parse(b) ?: return 0
        return compare(pa, pb)
    }

    /** 解析后的版本：数字段（不限段数）+ 预发布档位（正式版最高）+ 预发布序号。 */
    private data class Parsed(
        val segments: List<java.math.BigInteger>,
        val prereleaseRank: Int,
        val prereleaseNumber: java.math.BigInteger,
    )

    private fun parse(v: String): Parsed? {
        // 剥开头的 v/V，丢构建后缀（+ 后面不参与比较）。
        val text = v.trim().removePrefix("v").removePrefix("V")
            .substringBefore('+').trim()
        if (text.isEmpty() || !text.first().isDigit()) return null
        // 数字段逐段读：段与段之间用 . 分隔；读到 - 或字母就是预发布后缀的开始。
        val segments = mutableListOf<java.math.BigInteger>()
        var index = 0
        while (index < text.length) {
            val start = index
            while (index < text.length && text[index].isDigit()) index++
            if (start == index) break
            segments += java.math.BigInteger(text.substring(start, index))
            if (index < text.length && text[index] == '.') {
                // 点后面还是数字才继续读下一段；点后面是字母（如 1.0.alpha）转后缀处理。
                if (index + 1 < text.length && text[index + 1].isDigit()) index++ else break
            } else break
        }
        if (segments.isEmpty()) return null
        val suffix = text.substring(index).trimStart('.', '-', '_', ' ').lowercase()
        if (suffix.isEmpty()) return Parsed(segments, FORMAL, java.math.BigInteger.ZERO)
        // 预发布档位：alpha/dev/snapshot < beta < rc/preview < 不认识的后缀 < 正式版。
        val word = suffix.takeWhile { it.isLetter() }
        val rank = when (word) {
            "alpha", "dev", "snapshot", "nightly", "milestone" -> 0
            "beta" -> 1
            "rc", "preview", "pre" -> 2
            else -> 3
        }
        val number = suffix.drop(word.length).trimStart('.', '-', '_')
            .takeWhile { it.isDigit() }
            .takeIf { it.isNotEmpty() }?.let { java.math.BigInteger(it) }
            ?: java.math.BigInteger.ZERO
        return Parsed(segments, rank, number)
    }

    private const val FORMAL = 4

    private fun compare(a: Parsed, b: Parsed): Int {
        for (i in 0 until maxOf(a.segments.size, b.segments.size)) {
            val x = a.segments.getOrElse(i) { java.math.BigInteger.ZERO }
            val y = b.segments.getOrElse(i) { java.math.BigInteger.ZERO }
            if (x != y) return x.compareTo(y)
        }
        if (a.prereleaseRank != b.prereleaseRank) return a.prereleaseRank.compareTo(b.prereleaseRank)
        return a.prereleaseNumber.compareTo(b.prereleaseNumber)
    }
}
