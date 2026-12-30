package com.kingzcheung.xime.plugin.core.lua.ws

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 插件网络访问策略（纯函数，可单测）。
 *
 * 放行条件（满足其一）：
 * 1. 目标域名 ∈ 宿主可信池（官方域名，静默放行）
 * 2. 目标域名 ∈ 插件 manifest 声明的域名（declaredHosts）
 *    或 ∈ 用户亲手填的自定义服务器域名（customHosts，只认带来源标记的填写；
 *    插件自己 configSet 写进配置的地址、无标记的存量配置不在此列）
 *    且 ∈ 用户已授权的域名集合（authorizedHosts）
 *
 * 否则拒绝——没声明也不是用户亲手填的域名直接阻止、无法授权（官方与第三方同口径）；
 * 声明或用户亲手填的域名经用户授权（或用户亲手填的地址受信任）才能联网。
 */
object NetworkPolicy {

    /** 校验 URL 是否允许访问。reason 为拒绝原因（null 表示放行）。 */
    fun check(
        url: String,
        trustedHosts: Set<String>,
        declaredHosts: List<String>,
        authorizedHosts: Set<String>,
        customHosts: Set<String> = emptySet()
    ): String? {
        val host = extractHost(url) ?: return "无法解析 URL: $url"
        if (host in trustedHosts) return null

        if (host !in declaredHosts && host !in customHosts) {
            return "插件未声明访问域名 $host，已阻止联网，未声明的域名无法授权"
        }
        if (host !in authorizedHosts) {
            return "访问 $host 没授权"
        }
        return null
    }

    /** 与实际请求共用 OkHttp 的规范解析；禁止 URL 内嵌凭据。 */
    fun extractHost(url: String): String? {
        val normalized = when {
            url.startsWith("wss://", ignoreCase = true) -> "https://" + url.substring(6)
            url.startsWith("ws://", ignoreCase = true) -> "http://" + url.substring(5)
            else -> url
        }
        val parsed = normalized.toHttpUrlOrNull() ?: return null
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
        return parsed.host
    }

    /** 从配置值文本提取 HTTP(S) URL 的域名（非 http/https 值返回 null，供 UI 展示授权候选）。 */
    fun extractHttpHost(value: String): String? {
        val trimmed = value.trim()
        if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return null
        return extractHost(trimmed)
    }

    /**
     * 从配置值提取全部 HTTP(S) 域名：多选预设把多个地址用逗号拼在一个值里，
     * 每个域名都要记来源标记，只记第一个其余会变成未声明且无授权入口。
     */
    fun extractHttpHosts(value: String): List<String> =
        value.split(',', ';', ' ', '\t', '\n', '\r')
            .mapNotNull { extractHttpHost(it) }
            .distinct()
}
