package com.kingzcheung.xime.service

/** 口水词去除模式（语音转文本页「口水词去除」，2026-12-13 对照豆包补）。 */
enum class VoiceFillerMode(val id: String) {
    NORMAL("normal"),
    AGGRESSIVE("aggressive"),
    ;

    companion object {
        fun fromId(id: String?): VoiceFillerMode = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

/**
 * 口水词去除：识别最终结果上屏前的一次文字扫描，只处理中文。
 *
 * 正常模式只删句首、逗号后、句末孤立出现的嗯、呃、额；激进模式再加那个、然后、就是、
 * 对吧、你知道吧（繁体写法一并认），但只在前后都是标点、停顿（空格）、句首句尾时删。
 * 句中的连接词（「然后我们去吃饭」「我去那个地方」）前后挨着汉字，不算孤立，两种模式都不动：
 * 宁可漏删，不要误删。自定义口水词按所选模式的同一套孤立规则删。
 */
object VoiceFillerWords {
    private val NORMAL_WORDS = listOf("嗯", "呃", "额")
    private val AGGRESSIVE_WORDS = listOf(
        "你知道吧", "那个", "那個", "然后", "然後", "就是", "对吧", "對吧",
    )
    private const val PUNCT = "，。！？、；：,.!?;:…—·「」『』（）()【】《》〈〉“”‘’\"'"

    private enum class Edge { START, END, PUNCT, SPACE, OTHER }

    fun remove(text: String, mode: VoiceFillerMode, custom: List<String> = emptyList()): String {
        if (text.isEmpty() || text.none { it in '一'..'鿿' }) return text
        val words: List<String> = (NORMAL_WORDS +
            (if (mode == VoiceFillerMode.AGGRESSIVE) AGGRESSIVE_WORDS else emptyList()) +
            custom.map { it.trim() }.filter { it.isNotEmpty() })
            .distinct().sortedByDescending { it.length }
        var result = text
        var deleted = false
        // 删掉一个后前后文变了（「嗯，呃，我去」），从头再扫，直到没有可删的。
        while (true) {
            val hit = findIsolated(result, words, mode) ?: break
            result = result.removeRange(hit.first, hit.second)
            deleted = true
        }
        return if (deleted) tidy(result) else text
    }

    /** 自定义口水词文本（每行一个）拆成词表。 */
    fun parseCustom(text: String): List<String> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun findIsolated(text: String, words: List<String>, mode: VoiceFillerMode): Pair<Int, Int>? {
        var i = 0
        while (i < text.length) {
            for (word in words) {
                if (!text.startsWith(word, i)) continue
                // 嗯、呃连着说（嗯嗯、呃呃）算一个口水词，整串一起看孤立不孤立。
                var end = i + word.length
                if (word.length == 1 && (word == "嗯" || word == "呃")) {
                    while (end < text.length && text[end] == word[0]) end++
                }
                if (isolated(text, i, end, mode)) return i to end
            }
            i++
        }
        return null
    }

    private fun isolated(text: String, start: Int, end: Int, mode: VoiceFillerMode): Boolean {
        val left = leftEdge(text, start)
        val right = rightEdge(text, end)
        return when (mode) {
            // 正常：句首、逗号（等标点）后、句末。空格只在贴着句首/句末时算数，
            // 句中靠停顿空格孤立的（「我去 嗯 买菜」）留给激进模式。
            VoiceFillerMode.NORMAL ->
                (left == Edge.START || left == Edge.PUNCT || right == Edge.END) &&
                    (right == Edge.END || right == Edge.PUNCT || left == Edge.START) &&
                    left != Edge.OTHER && right != Edge.OTHER
            VoiceFillerMode.AGGRESSIVE ->
                left != Edge.OTHER && right != Edge.OTHER
        }
    }

    private fun leftEdge(text: String, start: Int): Edge {
        if (start == 0) return Edge.START
        val prev = text[start - 1]
        return when {
            prev in PUNCT -> Edge.PUNCT
            prev == '\n' -> Edge.PUNCT
            prev.isWhitespace() -> {
                val before = text.substring(0, start).trimEnd()
                when {
                    before.isEmpty() -> Edge.START
                    before.last() in PUNCT || before.last() == '\n' -> Edge.PUNCT
                    else -> Edge.SPACE
                }
            }
            else -> Edge.OTHER
        }
    }

    private fun rightEdge(text: String, end: Int): Edge {
        if (end >= text.length) return Edge.END
        val next = text[end]
        return when {
            next in PUNCT -> Edge.PUNCT
            next == '\n' -> Edge.PUNCT
            next.isWhitespace() -> {
                val after = text.substring(end).trimStart()
                when {
                    after.isEmpty() -> Edge.END
                    after.first() in PUNCT || after.first() == '\n' -> Edge.PUNCT
                    else -> Edge.SPACE
                }
            }
            else -> Edge.OTHER
        }
    }

    /** 删词后收拾标点与空格：不留双标点、句首逗号、标点前的空格。只在真删过词时跑。 */
    private fun tidy(text: String): String {
        var result = text
        // 逗号类贴着句末标点时只留句末的（「好，嗯。」删完是「好，。」→「好。」）。
        result = result.replace(Regex("([，。！？、；：,.!?;:])\\s*([。！？.!?])"), "$2")
        // 同一种标点连着出现只留一个。
        result = result.replace(Regex("([，。！？、；：,.!?;:])\\1+"), "$1")
        // 标点前的空格去掉，连续空格并成一个（换行不动）。
        result = result.replace(Regex("[ \\t]+(?=[，。！？、；：,.!?;:])"), "")
        result = result.replace(Regex("[ \\t]{2,}"), " ")
        // 句首、句末剩下的逗号类标点去掉（「嗯，我去」→「，我去」→「我去」）。
        result = result.trimStart(' ', '\t')
        result = result.trimStart('，', '。', '！', '？', '、', '；', '：', ',', '.', '!', '?', ';', ':')
        result = result.trimEnd(' ', '\t')
        result = result.trimEnd('，', '、', '；', '：', ',', ';', ':')
        return result
    }
}
