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
        // 每删一个就只收拾删除位置 at 左右，别处原有的标点串（「？！」「...」）不动。
        while (true) {
            val hit = findIsolated(result, words, mode) ?: break
            val at = hit.first
            result = tidyAt(result.removeRange(hit.first, hit.second), at)
            deleted = true
        }
        if (!deleted) return text
        // 整句只有口水词（「嗯」「就是。」）：删完只剩标点或空，原样保留，别把整句吞掉。
        val cleaned = result
        return if (cleaned.none { it.isLetterOrDigit() }) text else cleaned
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

    private const val SENTENCE_END = "。！？.!?"
    private const val COMMA_LIKE = "，、；：,;:"
    private val TIDY_PUNCT = SENTENCE_END + COMMA_LIKE

    /**
     * 只收拾删除位置 [at] 左右各一字符：左右都是标点只留一个（句末。！？.!? 优先于逗号类，
     * 两个逗号类（或两个句末）留左边）；删除点两侧空格合并一个、标点前空格去掉；
     * 句首句末的逗号类只在整句头尾（删除点就在头尾）时去掉。句中别处原有的
     * 「？！」「。。。」「...」「!!」一律不动——那是用户本来的语气，不是删词留下的。
     */
    private fun tidyAt(text: String, at: Int): String {
        var result = text
        var a = at.coerceIn(0, result.length)

        // 删除点两侧的空格（空格串算一处）：两侧都有空格时，贴着标点或整句头尾就全去掉，
        // 夹在文字之间合并成一个；只有一侧有空格时，它若正好在标点前面就去掉。
        val leftSpaces = result.substring(0, a).takeLastWhile { it == ' ' || it == '\t' }.length
        val rightSpaces = result.substring(a).takeWhile { it == ' ' || it == '\t' }.length
        if (leftSpaces > 0 && rightSpaces > 0) {
            val leftChar = result.getOrNull(a - leftSpaces - 1)
            val rightChar = result.getOrNull(a + rightSpaces)
            val dropAll = leftChar == null || rightChar == null ||
                leftChar in TIDY_PUNCT || rightChar in TIDY_PUNCT
            result = result.removeRange(a - leftSpaces, a + rightSpaces)
            a -= leftSpaces
            if (!dropAll) {
                result = result.substring(0, a) + " " + result.substring(a)
                a += 1
            }
        } else if (leftSpaces > 0 && result.getOrNull(a)?.let { it in TIDY_PUNCT } == true) {
            // 标点前空格去掉（「好， 嗯。」删完是「好， 。」→ 先去空格再比左右标点）。
            result = result.removeRange(a - leftSpaces, a)
            a -= leftSpaces
        } else if (rightSpaces > 0 && result.getOrNull(a + rightSpaces)?.let { it in TIDY_PUNCT } == true) {
            result = result.removeRange(a, a + rightSpaces)
        } else if (leftSpaces > 0 && a == result.length) {
            // 删除点在整句尾，前面那串空格成了句尾空格，去掉（「我去 嗯」→「我去」）。
            result = result.removeRange(a - leftSpaces, a)
            a -= leftSpaces
        } else if (rightSpaces > 0 && a == 0) {
            // 删除点在整句头，后面那串空格成了句首空格，去掉（「嗯 我去」→「我去」）。
            result = result.removeRange(a, a + rightSpaces)
        }

        // 左右都是标点只留一个：句末优先于逗号类，其余留左边。
        val left = result.getOrNull(a - 1)
        val right = result.getOrNull(a)
        if (left != null && right != null && left in TIDY_PUNCT && right in TIDY_PUNCT) {
            val keepLeft = !(left in COMMA_LIKE && right in SENTENCE_END)
            result = if (keepLeft) result.removeRange(a, a + 1) else result.removeRange(a - 1, a)
            if (!keepLeft) a -= 1
        }

        // 句首句末逗号类只在整句头尾去：删除点就在头（a==0）或尾（a==长度）才动，
        // 删除点在句中时，整句头尾原有的逗号类也不碰。
        if (a == 0) {
            while (result.isNotEmpty() && result.first() in COMMA_LIKE) result = result.drop(1)
        }
        if (a >= result.length) {
            while (result.isNotEmpty() && result.last() in COMMA_LIKE) result = result.dropLast(1)
        }
        return result
    }

}
