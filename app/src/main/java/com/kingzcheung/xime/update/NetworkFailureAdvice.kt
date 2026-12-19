package com.kingzcheung.xime.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** 当前网络类型，只用来给失败建议；判断不出（或开着 VPN）不给具体建议。 */
internal enum class UpdateNetworkKind { WIFI, CELLULAR, UNKNOWN }

internal enum class UpdateFailureStage { CHECK, DOWNLOAD }

/** 失败提示正文加一行技术详情（超时 / 连接被重置 / HTTP 状态码）。 */
internal data class UpdateFailureAdvice(val message: String, val detail: String?)

/**
 * 按传输类型判断，不用 isMeteredNetwork 代替：有的 Wi-Fi 被设成计费，
 * 但换移动数据试的建议照样成立。开着 VPN 时实际出口未知，按判断不出处理。
 */
internal fun updateNetworkKind(context: Context): UpdateNetworkKind = try {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val capabilities = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
    when {
        capabilities == null -> UpdateNetworkKind.UNKNOWN
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> UpdateNetworkKind.UNKNOWN
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> UpdateNetworkKind.WIFI
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> UpdateNetworkKind.CELLULAR
        else -> UpdateNetworkKind.UNKNOWN
    }
} catch (_: Exception) {
    UpdateNetworkKind.UNKNOWN
}

/**
 * 更新检查/下载失败时按当前网络给建议。安装包放在 GitHub，国内有时连得上、
 * 有时连不上；文案用「可能」，不断言具体原因。[sizeBytes] 是实际要下的包大小，
 * 读不到时不写大小。非网络类失败（存储不够、校验不过等）不在这里处理。
 */
internal fun updateFailureAdvice(
    kind: UpdateNetworkKind,
    stage: UpdateFailureStage,
    sizeBytes: Long,
    error: Throwable,
    subject: String = "DustOra 的安装包放在 GitHub 上",
    unreachable: String = "GitHub",
    /** 下载的东西叫什么（安装包/模型）：Wi-Fi 改移动数据时写清会用多少流量。 */
    itemLabel: String = "安装包",
): UpdateFailureAdvice {
    val verb = if (stage == UpdateFailureStage.CHECK) "检查" else "下载"
    val size = sizeBytes.takeIf { it > 0 }?.let { "约 ${(it + 524_288) / 1_048_576} MB" }
    val message = when (kind) {
        UpdateNetworkKind.WIFI ->
            "${verb}失败。$subject，国内网络有时连得上、有时连不上，" +
                "和当时的网络有关，可能不是手机或应用坏了。可以关掉 Wi-Fi 改用移动数据再试" +
                (if (stage == UpdateFailureStage.DOWNLOAD && size != null) "（$itemLabel$size，会用流量）" else "") +
                "，或者稍后再试。"
        UpdateNetworkKind.CELLULAR ->
            "${verb}失败。$subject，国内网络有时连得上、有时连不上，" +
                "和当时的网络有关。可以连上 Wi-Fi 再试，或者稍后再试。"
        UpdateNetworkKind.UNKNOWN ->
            "${verb}失败。网络有时连不上 $unreachable，稍后再试。"
    }
    return UpdateFailureAdvice(message, updateFailureDetail(error))
}

/** 一行技术信息：只写能确认的（超时、连接被重置、HTTP 状态码、限流）。 */
internal fun updateFailureDetail(error: Throwable): String? {
    val chain = generateSequence(error) { it.cause }.take(8).toList()
    val text = chain.mapNotNull { it.message }.joinToString(" ")
    val http = Regex("""HTTP (\d{3})""").find(text)?.groupValues?.get(1)
    return when {
        chain.any { it is java.net.SocketTimeoutException } -> "技术信息：连接超时"
        "Connection reset" in text || "connection reset" in text -> "技术信息：连接被重置"
        "rate-limited" in text -> "技术信息：GitHub 暂时限制了查询次数"
        http != null -> "技术信息：HTTP $http"
        chain.any { it is java.net.UnknownHostException } -> "技术信息：域名解析失败"
        else -> chain.firstNotNullOfOrNull { it.message }?.takeIf { it.isNotBlank() }
            ?.let { "技术信息：$it" }
    }
}
