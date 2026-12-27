package com.kingzcheung.xime.plugin.core.lua

/** 本地语言模型（智能整理同一个 Qwen3-0.6B）：manifest 声明 local_llm 才注入 host.llm。 */
interface LocalLlmHostApi {
    /**
     * host.llm 能力版本号（注入为 host.llm.capabilityVersion，旧宿主没有这个字段）。
     * 1 = 宿主系统提示带改写规则、宿主负责把原文用 <原文> 框起来，
     * 插件只传指令和原文；没有（旧宿主）时插件按 0.8.3 做法自己拼规则和标签。
     * 不借用 host.sdkVersion（写死的上游基线，分不出这个能力）。
     */
    val capabilityVersion: Int get() = CAPABILITY_VERSION
    fun status(): LocalLlmStatus
    /** 开始下载模型；null=已开始或已装好，字符串=不能下载的原因。 */
    fun download(): String?
    /** 同步改写（调用线程阻塞等待）；失败返回 null 并在 error 里给原因，
     *  原文超限时 error 是固定错误码 [ERROR_TOO_LONG]（不是给用户看的文案，插件自己显示说明）。 */
    fun rewrite(instruction: String, text: String, timeoutMs: Long): Pair<String?, String?>
    companion object {
        /** 当前宿主的 host.llm 能力版本号，见 [capabilityVersion]。 */
        const val CAPABILITY_VERSION = 1
        /** 原文超限的固定错误码：插件按这个码判断，不比对中文文案。 */
        const val ERROR_TOO_LONG = "too_long"
        const val STATE_READY = "ready"
        const val STATE_MISSING = "missing"
        const val STATE_DOWNLOADING = "downloading"
        const val STATE_UNSUPPORTED = "unsupported"
    }
}

/** [metered] = 当前是移动数据（计费网络）：面板下载前要先让用户确认，Wi-Fi 直接下。 */
data class LocalLlmStatus(val state: String, val progress: Int = -1, val sizeMb: Int = 0,
    val metered: Boolean = false)
