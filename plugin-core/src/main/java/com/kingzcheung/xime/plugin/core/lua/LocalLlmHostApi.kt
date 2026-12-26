package com.kingzcheung.xime.plugin.core.lua

/** 本地语言模型（智能整理同一个 Qwen3-0.6B）：manifest 声明 local_llm 才注入 host.llm。 */
interface LocalLlmHostApi {
    fun status(): LocalLlmStatus
    /** 开始下载模型；null=已开始或已装好，字符串=不能下载的原因。 */
    fun download(): String?
    /** 同步改写（调用线程阻塞等待）；失败返回 null 并在 error 里给原因。 */
    fun rewrite(instruction: String, text: String, timeoutMs: Long): Pair<String?, String?>
    companion object {
        const val STATE_READY = "ready"
        const val STATE_MISSING = "missing"
        const val STATE_DOWNLOADING = "downloading"
        const val STATE_UNSUPPORTED = "unsupported"
    }
}

/** [metered] = 当前是移动数据（计费网络）：面板下载前要先让用户确认，Wi-Fi 直接下。 */
data class LocalLlmStatus(val state: String, val progress: Int = -1, val sizeMb: Int = 0,
    val metered: Boolean = false)
