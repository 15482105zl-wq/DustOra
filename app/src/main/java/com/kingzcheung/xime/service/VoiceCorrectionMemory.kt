package com.kingzcheung.xime.service

/**
 * 语音纠错自动记忆（2026-12-13 对照豆包补）：识别文字上屏后短时间内，用户在同一输入框把其中
 * 一个词改成另一个词，底部弹提示问要不要记住；点确认才写进现有纠错词表（VoiceCorrections）。
 * 不做静默学习，全程本地。
 *
 * 这里只放可测的纯逻辑：拿上屏那一刻光标前的文字和改完之后光标前的文字比，
 * 差异正好落在刚上屏那段里、且是一处「一个词换成另一个词」才算。
 */
internal object VoiceCorrectionMemory {

    /** 上屏后盯多久（毫秒）：过了这个窗口再改词不提示。 */
    const val WATCH_WINDOW_MS = 15_000L

    /** 提示条停留多久（毫秒）：不点就自己消失，不打扰打字。 */
    const val PROMPT_TIMEOUT_MS = 8_000L

    /** 错词/正词最长几个字：再长多半是整句重写，不当一个词记。英文词天生更长，上限放宽。 */
    private const val MAX_WORD_LENGTH = 8
    private const val MAX_LATIN_WORD_LENGTH = 24

    /**
     * [before] 上屏那一刻光标前的文字，[after] 现在光标前的文字，
     * [committedLength] 刚上屏那段的长度（差异必须落在这段里，改的是更早的旧字不提示）。
     * 返回 (错词, 正词)；不是一处词替换返回 null：
     * - 没改、纯增删（只打字/只删字）、整句重写（差异太长）不提示；
     * - 改的是标点、空格、换行不提示（词里不许带标点空白）；
     * - 差异跨出刚上屏那段（连旧字一起改了）不提示。
     */
    fun detectWordReplacement(before: String, after: String, committedLength: Int): Pair<String, String>? {
        if (before == after || committedLength <= 0) return null
        var prefix = 0
        val maxPrefix = minOf(before.length, after.length)
        while (prefix < maxPrefix && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (suffix < before.length - prefix && suffix < after.length - prefix &&
            before[before.length - 1 - suffix] == after[after.length - 1 - suffix]) suffix++
        var start = prefix
        var endBefore = before.length - suffix
        var endAfter = after.length - suffix
        // 英文只改了大小写/一个字母时差异只有一个字母：扩到整个英文词再记，
        // 不然会记下 c→C 这种没用的条目。带空格的英文短语同理（apple store
        // 改大小写差异只落在两个词首，扩到短语两头）。中文没有词边界，不扩。
        if (before.substring(start, endBefore).all { isLatinWordChar(it) || it == ' ' } &&
            after.substring(start, endAfter).all { isLatinWordChar(it) || it == ' ' }) {
            while (start > 0 && isLatinWordChar(before[start - 1]) &&
                isLatinWordChar(after[start - 1]) && before[start - 1] == after[start - 1]) start--
            while (endBefore < before.length && endAfter < after.length &&
                isLatinWordChar(before[endBefore]) && before[endBefore] == after[endAfter]) {
                endBefore++; endAfter++
            }
        }
        val wrong = before.substring(start, endBefore)
        val right = after.substring(start, endAfter)
        if (wrong.isEmpty() || right.isEmpty()) return null
        // 单字替换不提示：改一个字多半是顺手修字，记下来会误伤所有带这个字的词。
        if (wrong.count { !it.isWhitespace() } < 2 ||
            right.count { !it.isWhitespace() } < 2) return null
        // 带空格的只认英文短语（apple store → Apple Store）：中文里加空格多半是
        // 顺手断句，不当纠错记。parseLine 支持 → 分隔，存的时候用箭头（appendRule）。
        val latinPhrase = listOf(wrong, right).all { side ->
            side.all { isLatinWordChar(it) || it == ' ' } &&
                !side.startsWith(' ') && !side.endsWith(' ') && "  " !in side
        }
        val maxLength = if (latinPhrase) MAX_LATIN_WORD_LENGTH else MAX_WORD_LENGTH
        if (wrong.length > maxLength || right.length > maxLength) return null
        if (!latinPhrase && (!wrong.all(::isWordChar) || !right.all(::isWordChar))) return null
        // 差异必须完整落在刚上屏那段里：起点不早于那段的开头。
        val committedStart = before.length - committedLength
        if (start < committedStart) return null
        return wrong to right
    }

    /** 词里能有的字：汉字、字母、数字。标点、空格、换行、符号都不算词的一部分。 */
    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit()

    private fun isLatinWordChar(c: Char): Boolean = c.code < 128 && c.isLetterOrDigit()

    /**
     * 把一条纠错写进现有词表文本：已有同错词的旧条目先删掉（新记的算数，和
     * VoiceCorrections.parse 里后写的覆盖先写的一致），其余行原样保留。
     */
    fun appendRule(rules: String, wrong: String, right: String): String {
        val kept = rules.lineSequence()
            .filter { line ->
                // 同错词旧行删掉：箭头/等号写法按 parseLine 认；带空格错词的旧空格
                // 写法 parseLine 会拆错位，整行以「错词 + 空格」开头也算同一条。
                VoiceCorrections.parseLine(line)?.first != wrong &&
                    !line.trim().startsWith("$wrong ")
            }
            .joinToString("\n").trimEnd('\n')
        // 错词或正词带空格（或分隔符）时空格分不开，parseLine 支持 →，用箭头存；
        // 不带空格的照旧空格写法，词表里看起来和以前一样。
        val entry = if (wrong.any { it.isWhitespace() } || right.any { it.isWhitespace() })
            "$wrong → $right" else "$wrong $right"
        return if (kept.isEmpty()) entry else "$kept\n$entry"
    }
}
