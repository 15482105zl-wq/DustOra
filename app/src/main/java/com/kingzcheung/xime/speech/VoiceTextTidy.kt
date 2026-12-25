package com.kingzcheung.xime.speech

/**
 * 语音上屏后的「整理」：纯本地规则，不联网。去口水词、折连续重复、补句末标点、
 * 数字格式统一。拿不准就原样返回，宁可不整理也不改错意思。
 */
/**
 * 整理条要显示的内容（2.0.10）：点之前就把改前、改后都给键盘，条上直接对比。
 * phase：1=可整理（显示改前→改后），2=已整理（对比+撤回），3=没变化（明说不用整理）。
 */
data class VoiceCleanupUi(val phase: Int, val original: String, val tidied: String,
    val message: String? = null)

object VoiceTextTidy {
    private val fillers = listOf("嗯嗯", "嗯", "啊啊", "啊", "呃呃", "呃", "那个那个", "就是说", "然后然后")
    private val digitMap = mapOf(
        '零' to '0', '一' to '1', '二' to '2', '两' to '2', '三' to '3', '四' to '4',
        '五' to '5', '六' to '6', '七' to '7', '八' to '8', '九' to '9',
    )

    fun tidy(original: String): String {
        if (original.isBlank() || original.length < 4) return original
        var text = original.trim()
        // 去口水词：只删句首和标点后的，句中的「啊」可能是语气，不动。
        for (filler in fillers) {
            text = text.replace(Regex("^$filler[，,、\\s]*"), "")
            text = text.replace(Regex("([，。！？；])$filler[，,、\\s]*"), "$1")
        }
        // 连续重复的词折成一个（我我我、今天今天）；单字叠词（看看、想想）是正常说法，不动。
        text = text.replace(Regex("([\\u4e00-\\u9fff]{2,4})\\1+"), "$1")
        text = text.replace(Regex("([我你他她它])\\1{2,}"), "$1")
        // 数字格式：连续三位以上中文数字串转阿拉伯数字（电话、年份这类）；一位两位可能是量词，不动。
        text = text.replace(Regex("[零一二两三四五六七八九]{3,}")) { match ->
            match.value.map { digitMap[it] ?: it }.joinToString("")
        }
        // 全角数字转半角。
        text = text.map { if (it in '０'..'９') '0' + (it - '０') else it }.joinToString("")
        text = text.replace(Regex("\\s+"), " ").trim()
        if (text.isEmpty()) return original
        // 补句末标点：整句没有标点且够长才补句号；疑问词结尾补问号。
        val last = text.last()
        if (last !in "。！？；：，、.!?;:…）)\"'") {
            text += when {
                text.endsWith("吗") || text.endsWith("呢") || text.endsWith("么") -> "？"
                text.length >= 5 -> "。"
                else -> ""
            }
        }
        return if (text == original) original else text
    }
}
