package com.kingzcheung.xime.service

/**
 * 「语音纠错」(别人提的需求，默认关)：用户自己列的「错词 正词」，语音结果上屏前替换一次。
 *
 * - 每行一条；有 =、→、-> 或 Tab 时按它分开(错词里可以带空格)，否则按第一个空格分开。
 * - 从左往右扫，同一位置先配最长的错词；换上去的字不再参与匹配，A→B、B→C 不会连成 A→C。
 * - 英文错词只在整词处替换，不分大小写(cat 不动 category)；中文没有词边界，按原样匹配。
 * - 含空格或连字符的纯拉丁错词（至少 4 个字母）匹配时忽略空格和连字符：
 *   git hub → GitHub 也认 GitHub、git-hub；整词边界，不跨标点（git.hub 不认）。
 * - 只在识别器给出的原文上调用一次(预览和定稿同一套)，不会在已上屏的文字上重复替换。
 */
internal class VoiceCorrections private constructor(
    /** 两字以上的错词按前两个字分桶(长的在前)，单字错词另放；几百条同字开头的也只比同一桶。 */
    private val byPrefix: Map<Int, List<Pair<String, String>>>,
    private val single: Map<Char, Pair<String, String>>,
    /** 忽略空格/连字符匹配的条目（错词去空格连字符后的小写形式 to 正词），长的在前。 */
    private val flexible: List<Pair<String, String>> = emptyList(),
    /** 用户自己写的条数（自动登记的带空格变体不计，设置页显示用这个）。 */
    private val userCount: Int = -1,
) {
    val size: Int = if (userCount >= 0) userCount
        else byPrefix.values.sumOf { it.size } + single.size

    fun apply(text: String): String {
        if (size == 0 || text.isEmpty()) return text
        var out: StringBuilder? = null
        var copied = 0
        var i = 0
        while (i < text.length) {
            val first = text[i].lowercaseChar()
            val exact = (if (i + 1 < text.length) byPrefix[key(first, text[i + 1])]?.firstOrNull { (wrong, _) -> matchesAt(text, i, wrong) } else null)
                ?: single[first]?.takeIf { matchesAt(text, i, it.first) }
            // 忽略空格/连字符的匹配和原样匹配比谁吃得长；一样长认原样那条。
            var hit = exact
            var consumed = exact?.first?.length ?: 0
            if (flexible.isNotEmpty() && isLatin(text[i])) {
                for ((normalized, right) in flexible) {
                    if (normalized[0] != first) continue
                    val end = flexibleEnd(text, i, normalized) ?: continue
                    if (end - i > consumed) { hit = text.substring(i, end) to right; consumed = end - i }
                }
            }
            if (hit == null) { i++; continue }
            val sb = out ?: StringBuilder(text.length + 8).also { out = it }
            sb.append(text, copied, i).append(hit.second)
            i += consumed
            copied = i
        }
        return out?.append(text, copied, text.length)?.toString() ?: text
    }

    /**
     * [normalized]（错词去掉空格连字符、小写）在 [text] 的 [at] 处忽略空格/连字符匹配，
     * 返回吃掉的结尾下标，不匹配返回 null。空格/连字符只许夹在字母数字之间，
     * 标点不跨；两头整词边界（前一个字不能是字母数字或连字符，后面不能接着字母数字，
     * 也不能是连字符再接字母数字）。
     */
    private fun flexibleEnd(text: String, at: Int, normalized: String): Int? {
        if (at > 0 && (isLatin(text[at - 1]) || text[at - 1] == '-')) return null
        var i = at
        var n = 0
        while (n < normalized.length) {
            if (i >= text.length) return null
            val c = text[i]
            if (c == ' ' || c == '-') {
                if (n == 0) return null
                i++
                continue
            }
            if (!isLatin(c) || c.lowercaseChar() != normalized[n]) return null
            i++; n++
        }
        if (i < text.length && isLatin(text[i])) return null
        if (i + 1 < text.length && text[i] == '-' && isLatin(text[i + 1])) return null
        return i
    }

    private fun matchesAt(text: String, at: Int, wrong: String): Boolean {
        if (!text.regionMatches(at, wrong, 0, wrong.length, ignoreCase = wrong.any(::isLatin))) return false
        val end = at + wrong.length
        if (isLatin(wrong.first()) && at > 0 && isLatin(text[at - 1])) return false
        if (isLatin(wrong.last()) && end < text.length && isLatin(text[end])) return false
        return true
    }

    companion object {
        private fun isLatin(c: Char) = c.code < 128 && c.isLetterOrDigit()
        private fun key(a: Char, b: Char) = (a.lowercaseChar().code shl 16) or b.lowercaseChar().code
        private val separators = listOf("->", "→", "=", "\t")

        /** One line → (错词, 正词), or null for a blank, unsplittable or no-op line. */
        internal fun parseLine(line: String): Pair<String, String>? {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return null
            val sep = separators.mapNotNull { s -> trimmed.indexOf(s).takeIf { it > 0 }?.let { it to s.length } }.minByOrNull { it.first }
                ?: trimmed.indexOfFirst { it.isWhitespace() }.takeIf { it > 0 }?.let { it to 1 }
                ?: return null
            val wrong = trimmed.substring(0, sep.first).trim()
            val right = trimmed.substring(sep.first + sep.second).trim()
            return if (wrong.isEmpty() || right.isEmpty() || wrong == right) null else wrong to right
        }

        fun parse(rules: String): VoiceCorrections {
            // 同一个错词写了两次，后写的算数。
            val pairs = LinkedHashMap<String, String>()
            rules.lineSequence().mapNotNull(::parseLine).forEach { (wrong, right) -> pairs.remove(wrong); pairs[wrong] = right }
            // 排版会给汉字/英文连写补空格（发个ppt → 发个 ppt），原样错词就匹配不上了：
            // 给这类错词按同一套空格规则多登记一个带空格写法，指向同一正词。
            // 用户自己写的同名条目优先（比对忽略英文大小写）；两个错词生成同一变体，
            // 按后写的源规则算数。变体不计入 size。
            val userKeys = pairs.keys.mapTo(HashSet()) { it.lowercase() }
            val variants = LinkedHashMap<String, String>()
            for ((wrong, right) in pairs) {
                val variant = spaceHanLatinWords(wrong)
                if (variant == wrong || variant.lowercase() in userKeys) continue
                variants.keys.firstOrNull { it.equals(variant, ignoreCase = true) }
                    ?.let { variants.remove(it) }
                variants[variant] = right
            }
            val (longer, short) = (pairs + variants).entries.map { it.key to it.value }.partition { it.first.length > 1 }
            val byPrefix = longer.groupBy { key(it.first[0], it.first[1]) }.mapValues { (_, list) -> list.sortedByDescending { it.first.length } }
            // 忽略空格/连字符只给含空格或连字符的纯拉丁错词，至少 4 个字母，两头是字母数字。
            val flexible = longer.filter { (wrong, _) ->
                wrong.any { it == ' ' || it == '-' } &&
                    wrong.count { it.code < 128 && it.isLetter() } >= 4 &&
                    wrong.all { isLatin(it) || it == ' ' || it == '-' } &&
                    isLatin(wrong.first()) && isLatin(wrong.last())
            }.map { (wrong, right) ->
                wrong.filter { it != ' ' && it != '-' }.lowercase() to right
            }.sortedByDescending { it.first.length }
            return VoiceCorrections(byPrefix, short.associateBy { it.first[0].lowercaseChar() }, flexible, pairs.size)
        }

        private val EMPTY = VoiceCorrections(emptyMap(), emptyMap())
        @Volatile private var cache: Pair<String, VoiceCorrections> = "" to EMPTY

        /** Parsed once per list text; every partial result reuses it. */
        fun of(rules: String): VoiceCorrections {
            val current = cache
            if (current.first == rules) return current.second
            return parse(rules).also { cache = rules to it }
        }
    }
}
