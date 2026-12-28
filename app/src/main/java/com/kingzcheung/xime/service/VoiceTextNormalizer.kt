package com.kingzcheung.xime.service

import com.kingzcheung.xime.speech.cleanSpeechText
import com.kingzcheung.xime.settings.InputLanguage

private val dictatedPunctuation = Regex(" *(逗号|句号|问号|感叹号|叹号) *")
/** With model marks kept, a dictated mark replaces the marks the model put right next to it. */
private val dictatedWithMarks = Regex("[，。？！、；：]*\\s*(逗号|句号|问号|感叹号|叹号)\\s*[，。？！、；：]*")
// “句号这个符号”是在说标点的名字。不要连同模型在它前后加的标点一起吃掉。
private val punctuationNameSuffix = Regex("""\s*(?:[，,]\s*)?(?:这(?:一)?个(?:标点|符号|词)|这两个字|的(?:用法|写法|含义))""")

/**
 * Which of the model's marks 自动加标点 keeps; a dropped kind becomes spacing. Dictated marks always stay.
 * [trailing] = false drops only the model's marks at the very end of the dictation (every result is the whole text so far).
 */
internal data class VoiceMarks(val comma: Boolean = true, val period: Boolean = true, val question: Boolean = true,
    val trailing: Boolean = true) {
    val all get() = comma && period && question
}

private val trailingMarks = Regex("[，。？！、；：,.;:?!\\s]+$")

private val spacing = Regex(" {2,}")

/** Drops the model marks of the kinds turned off; numeric '.', ',' and ':' between digits stay. */
private fun dropMarks(text: String, marks: VoiceMarks): String {
    val kept = dropKinds(text, marks)
    return if (marks.trailing) kept else trailingMarks.replace(kept, "")
}

private fun dropKinds(text: String, marks: VoiceMarks): String {
    if (marks.all) return text
    val out = buildString {
        text.forEachIndexed { i, c ->
            val keep = when (c) {
                '，', '、', '；', '：', ',', ';', ':' -> marks.comma
                '。', '.' -> marks.period
                '？', '！', '?', '!' -> marks.question
                else -> true
            } || c in ".,:" && text.getOrNull(i - 1)?.isDigit() == true && text.getOrNull(i + 1)?.isDigit() == true
            append(if (keep) c else ' ')
        }
    }
    return spacing.replace(out, " ").trim()
}

/**
 * 「自动加标点」开着时，模型自带的标点留不留：在线接口自带标点的照留；本地整句定稿在中文、
 * 英文、日语（和未标注语言，按中文识别）都带模型标点，一样留。以前只留中文，英文、日语
 * 明明认出了标点，到这里又被换成空格。
 */
internal fun voiceKeepMarks(automatic: Boolean, serverPunctuation: Boolean, localSentences: Boolean,
    language: InputLanguage): Boolean = automatic && (serverPunctuation || (localSentences &&
    language in setOf(InputLanguage.CHINESE, InputLanguage.ENGLISH, InputLanguage.JAPANESE,
        InputLanguage.UNSPECIFIED)))

/**
 * Call once on incoming ASR text, never on already rendered partial text.
 * [keepMarks]: 整句定稿 keeps the model's sentence/clause marks instead of turning them into spaces;
 * [marks] picks which kinds stay (自动加标点 → 逐项); [arabicNumbers]: 数字转阿拉伯数字 (Chinese only).
 */
internal fun normalizeVoiceText(text: String, language: InputLanguage = InputLanguage.CHINESE, keepMarks: Boolean = false,
    marks: VoiceMarks = VoiceMarks(), arabicNumbers: Boolean = false): String {
    val clean = cleanSpeechText(text, keepMarks).let { if (keepMarks) dropMarks(it, marks) else it }
    if (language != InputLanguage.CHINESE) return clean
    val punctuated = (if (keepMarks) dictatedWithMarks else dictatedPunctuation).replace(clean) {
        val name = it.groups[1]!!
        if (punctuationNameSuffix.matchesAt(clean, name.range.last + 1)) it.value
        else when (name.value) {
            "逗号" -> "，"
            "句号" -> "。"
            "问号" -> "？"
            else -> "！"
        }
    }
    // Dictated marks can double up (你好逗号逗号世界) or land at the start (逗号你好): tidy both.
    val deduped = punctuated.replace(Regex("([，。？！、；：])\\1+"), "$1")
    val tidied = if (deduped.any { it !in "，。？！、；：" })
        deduped.replace(Regex("^[，。？！、；：]+"), "") else deduped
    val withMath = spokenMathToSymbols(tidied)
    return if (arabicNumbers) spokenNumbersToDigits(withMath) else withMath
}

/** 汉字、假名、中日文标点和全角符号：挨着它们的空格是停顿留下的，不是词与词之间的空格。 */
internal fun isCjkText(c: Char): Boolean = c in '　'..'ヿ' || c in '㐀'..'䶿' || c in '一'..'鿿' ||
    c in '豈'..'﫿' || c in '＀'..'￯'

/**
 * 「停顿处加空格」关掉时：去掉挨着中文（汉字、假名、全角标点）的空格；英文等单词之间的空格照留，
 * 「I love you」不会粘成一个词，韩文按词空格也不动。
 */
internal fun withoutCjkSpaces(text: String): String = buildString {
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c != ' ') { append(c); i++; continue }
        var next = i
        while (next < text.length && text[next] == ' ') next++
        val left = lastOrNull()
        val right = text.getOrNull(next)
        if (left != null && right != null && !isCjkText(left) && !isCjkText(right)) append(' ')
        i = next
    }
}

/** 先按用户设置接好原文，再让繁体词表识别横跨分段的姓名。 */
internal fun formatVoiceScript(text: String, keepPauseSpaces: Boolean, traditional: ((String) -> String)?): String {
    val spaced = if (keepPauseSpaces) text else withoutCjkSpaces(text)
    return traditional?.invoke(spaced) ?: spaced
}

private fun isHanChar(c: Char): Boolean = c in '一'..'鿿' || c in '㐀'..'䶿'
private fun isLatinLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'

/** 域名后缀与文件扩展名：点后是这些、且小写，就是网址/文件名的一部分，不是句点。 */
private val dotSuffixes = setOf(
    // 域名后缀
    "com", "cn", "net", "org", "io", "app", "dev", "ai", "me", "co", "cc", "tv", "info", "biz",
    "top", "site", "online", "tech", "store", "blog", "pro", "mobi", "asia",
    "gov", "edu", "mil", "int", "hk", "tw", "sg", "kr", "au", "ca", "us", "eu", "jp", "uk",
    "de", "fr", "ru",
    // 文件扩展名
    "apk", "exe", "msi", "dmg", "pkg", "deb", "rpm", "zip", "rar", "tar", "gz", "bz2", "xz",
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "json", "yaml", "yml",
    "toml", "xml", "html", "htm", "css", "js", "ts", "jsx", "tsx", "kt", "java", "py", "cpp",
    "sh", "bat", "mp3", "mp4", "mkv", "avi", "mov", "wav", "flac", "png", "jpg", "jpeg", "gif",
    "webp", "svg", "ico", "onnx", "gguf", "bin", "dat", "db", "sqlite", "log", "csv", "epub",
    "xipk", "jar", "war", "dll", "dex", "lm",
)

/**
 * [at] 处的点是不是词的一部分（网址、邮箱、文件名、e.g. / U.S.A 这类缩写），
 * 是则不补空格、后面不大写。判断看点所在的整串：带 @ 是邮箱；点后一段或
 * 点后整串尾巴落在后缀清单里是网址/文件名；点前每段都是单个字母是缩写。
 * 清单外的生造后缀（如 word.xyz）认不出来，会被当句子拆开，属可接受代价。
 */
private fun isWordDot(text: String, at: Int): Boolean {
    fun tokenChar(c: Char) = isLatinLetter(c) || c.isDigit() || c in "@._%+-"
    var start = at
    while (start > 0 && tokenChar(text[start - 1])) start--
    var end = at + 1
    while (end < text.length && tokenChar(text[end])) end++
    val token = text.substring(start, end).trim('.')
    if ('@' in token) return true
    val segments = token.split('.')
    val dotIndex = text.substring(start, at).count { it == '.' }
    // e.g. / U.S.A：整串每段都是单个字母，每个点都是缩写的一部分，后面不大写；
    // 尾点时整串只剩前面几段，同样按每段单字母判。
    if (segments.size >= 2 && segments.all { it.length == 1 && isLatinLetter(it[0]) }) return true
    val before = segments.take(dotIndex + 1)
    if (before.size >= 2 && before.all { it.length == 1 && isLatinLetter(it[0]) }) return true
    val after = segments.getOrNull(dotIndex + 1) ?: return false
    fun plainLower(s: String) = s.isNotEmpty() && s.all { it in 'a'..'z' || it.isDigit() || it == '-' }
    if (plainLower(after) && after in dotSuffixes) return true
    val tail = segments.drop(dotIndex + 1)
    return tail.all(::plainLower) && tail.lastOrNull() in dotSuffixes
}

/**
 * 语音上屏排版（只动语音结果，打字不动）：英文句点后补空格并把新句子首字母大写，
 * 汉字与英文单词之间补一个空格。放在 formatVoiceScript 之后（停顿空格关掉时
 * withoutCjkSpaces 先删、这里再补，汉字英文空格照样有）、语音纠错之前
 * （用户词表写法优先，纠错换出的写法不再排版）。预览定稿同一套，重复处理不变。
 *
 * - 句点补空格只认英文点：小数版本号（2.0.51）点两边是数字天然不动；网址邮箱
 *   文件名 Node.js、e.g.、U.S.A 靠 [isWordDot] 保住；中文「。」后不加空格。
 * - 大写只动整词全小写的（iPhone、eBay 不动），网址邮箱文件名 e.g. 之后不处理，
 *   句首没有前置句点的词不大写，句中专有名词不改。
 * - 汉字英文补空格只对 2 个及以上字母的英文词，单个字母不加（T恤、U盘、A股），
 *   汉字和数字之间不加。
 */
internal fun formatVoiceLayout(text: String): String {
    // 第一遍：句点后补空格 + 新句首字母大写。
    val dotted = buildString {
        var capitalizeNext = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (capitalizeNext && c == ' ') { append(c); i++; continue }
            if (capitalizeNext && isLatinLetter(c)) {
                var end = i
                while (end < text.length && (isLatinLetter(text[end]) ||
                        (text[end] == '\'' && end > i && text.getOrNull(end + 1)?.let(::isLatinLetter) == true))) end++
                val word = text.substring(i, end)
                append(if (word.all { it in 'a'..'z' || it == '\'' })
                    word.replaceFirstChar { it.uppercaseChar() } else word)
                i = end
                capitalizeNext = false
                continue
            }
            capitalizeNext = false
            if (c == '.' && lastOrNull()?.let(::isLatinLetter) == true) {
                val next = text.getOrNull(i + 1)
                when {
                    next != null && (isLatinLetter(next) || isHanChar(next)) ->
                        if (isWordDot(text, i)) append('.')
                        else { append(". "); capitalizeNext = true }
                    next == null || next == ' ' -> {
                        append('.')
                        if (!isWordDot(text, i)) capitalizeNext = true
                    }
                    else -> append('.')
                }
                i++
                continue
            }
            append(c)
            i++
        }
    }
    // 第二遍：汉字与英文单词之间补空格（与纠错词表变体共用同一套规则）。
    return spaceHanLatinWords(dotted)
}

/**
 * 汉字与英文词之间补一个空格：含 2 个及以上字母的词两边都补，带数字的也算
 * （用MP3播放 → 用 MP3 播放、苹果iPhone15很好 → 苹果 iPhone15 很好、GPT4o 同理）。
 * 单个字母不加（T恤、U盘、A股、5G网、A1纸），纯数字与汉字之间不加（下午3点）；
 * 数字开头的左边不补（第3GPT个 → 第3GPT 个）。
 * 连字符和缩写/网址里的点都算词内（Wi-Fi、U.S.A、dustan.lovable.app），句点不算。
 */
internal fun spaceHanLatinWords(text: String): String {
    fun wordLetters(from: Int, step: Int): Int {
        var count = 0
        var i = from
        while (i in text.indices && (isLatinLetter(text[i]) || text[i].isDigit() || text[i] == '-' ||
                (text[i] == '.' && text.getOrNull(i + step)?.let(::isLatinLetter) == true))) {
            if (isLatinLetter(text[i])) count++
            i += step
        }
        return count
    }
    return buildString {
        for (i in text.indices) {
            val c = text[i]
            if (i > 0) {
                val prev = text[i - 1]
                val boundary = (isHanChar(prev) && isLatinLetter(c) && wordLetters(i, 1) >= 2) ||
                    ((isLatinLetter(prev) || prev.isDigit()) && isHanChar(c) && wordLetters(i - 1, -1) >= 2)
                if (boundary) append(' ')
            }
            append(c)
        }
    }
}
