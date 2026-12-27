package com.kingzcheung.xime.speech

/**
 * 本地语言模型智能整理（Qwen3-0.6B，约397MB 按需下载）：提示词和输出校验。
 * 纯 Kotlin、不碰 native，单测直接测。模型在 :inference 进程跑（见 TidyLlmEngine），
 * 这里只管说什么、和它说回来的话能不能信。0.6B 小模型会改错意思，校验不过
 * 一律回退规则版整理（VoiceTextTidy），用户无感知。
 */
object TidyLlm {
    /**
     * 整理回退规则版的原因编号，日志只记编号不记文字：
     * 1 引擎忙（改写占着，整理不等）2 冷加载超时（模型还没加载完就超时）
     * 3 推理超时（模型已加载、生成中超时）4 校验拒绝（模型输出没过 [validate]）。
     */
    const val FALLBACK_ENGINE_BUSY = 1
    const val FALLBACK_COLD_LOAD_TIMEOUT = 2
    const val FALLBACK_INFERENCE_TIMEOUT = 3
    const val FALLBACK_VALIDATE_REJECTED = 4

    const val SYSTEM_PROMPT =
        "你是文字整理助手。把用户打的字整理通顺：删掉嗯、啊、呃、那个、就是说等口水词和重复的词，" +
            "改正明显的错别字和语序问题，补上标点，让句子自然完整。保持原意和人称，不添加原文没有的信息，" +
            "数字、网址和专有名词原样保留。英文单词、缩写和数字保持原样：不翻译、不音译、不改大小写，" +
            "不吞掉英文词与词之间的空格。只输出整理后的文字，不要解释，不要思考。"

    const val EXAMPLE_INPUT = "嗯那个我明天想去一趟银行然后然后把那个卡办了"
    const val EXAMPLE_OUTPUT = "我明天想去一趟银行，把卡办了。"

    /** 太短没必要、太长模型慢且易改错，都不走模型。 */
    fun shouldUseModel(text: String): Boolean = text.trim().length in 4..400

    /** 超时预算：基础 15 秒加每字 40ms，上限 20 秒。首次还要现加载约 397MB 模型，
     *  预算太紧会没等出结果就超时取消；规则版已先上屏，多等不卡打字。超时回退规则版。 */
    fun timeoutMs(text: String): Int = (15_000 + text.length * 40).coerceAtMost(20_000)

    /**
     * 校验模型输出能不能用。能用返回整理后文字（再过一遍规则统一标点数字），
     * 不能用返回 null，调用方回退规则版。
     */
    fun validate(original: String, raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var text = raw.trim()
        // 千问3 思考块兜底：空块剥掉，非空判废回退规则版（硬开关已关思考）。
        if (text.startsWith("<think>")) {
            val end = text.indexOf("</think>")
            if (end < 0 || text.substring(7, end).isNotBlank()) return null
            text = text.substring(end + 8).trim()
        }
        if ("<think>" in text || "</think>" in text) return null
        // 模板残留、解释前缀：直接判废，不猜它想说什么。
        if (text.contains("<|") || text.contains("|>")) return null
        for (prefix in listOf("整理后：", "整理后:", "整理结果：", "整理结果:", "输出：", "输出:")) {
            if (text.startsWith(prefix)) return null
        }
        // 模型爱加引号包住整句，剥掉一层。
        if (text.length >= 2 && ((text.first() == '“' && text.last() == '”') ||
                (text.first() == '"' && text.last() == '"'))) {
            text = text.substring(1, text.length - 1).trim()
        }
        if (text.isEmpty() || text.contains('\n') && original.none { it == '\n' } &&
            text.count { it == '\n' } > 2) return null
        // 长度比：整理只删口水补标点，不该变长很多或短一半。空白不计：
        // 中英交界加空格（把这个PDF发给Tom → 把这个 PDF 发给 Tom）是放行的，
        // 短句里几个空格就能把比例顶过线，不能因此判废。
        val ratio = text.count { !it.isWhitespace() }.toDouble() /
            original.count { !it.isWhitespace() }.coerceAtLeast(1)
        if (ratio < 0.55 || ratio > 1.3) return null
        // 数字一个不许变：电话、金额、年份改了就是事故。中文数字先统一转阿拉伯再比，
        // 「三点」改「五点」拦下，「三点」改「3点」放行。
        if (numbersOf(text) != numbersOf(original)) return null
        // 英文词原样保留：词的顺序、拼写、大小写、词间空格一个不许变。
        // 「把这个PDF发给Tom」放行；ChatGPT 改 Chatgpt、iPhone 改苹果手机、
        // Hello world 粘成 Helloworld 都判废回退规则版。中英交界处的空格增减不算
        // （PDF发给 / PDF 发给都行），只认英文词本身。
        if (latinTokens(text) != latinTokens(original)) return null
        // 否定词个数不许变：「不去了」变「去了」、「不去不吃」变「不去吃」意思都变。
        // 相邻重复先折叠（「不不不行」整理成「不行」是真整理）。
        if (negationCount(original) != negationCount(text)) return null
        // 相似度：整理不许改写句式，差太多就是在编。
        // 口水词多的原句整理后相似度本就低（示例句 0.55），门槛 0.5 挡改写不挡真整理。
        if (similarity(original.trim(), text) < 0.5) return null
        return VoiceTextTidy.tidy(text)
    }

    private val chineseDigits = mapOf(
        '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
    private val chineseUnits = mapOf('十' to 10, '百' to 100, '千' to 1000, '万' to 10000)

    private val latinTokenPattern = Regex("[A-Za-z]+(?:[-'][A-Za-z]+)*")

    /** 文中英文词按出现顺序（Wi-Fi、USB-C、don't 算一个词；大小写照原样比）。 */
    internal fun latinTokens(s: String): List<String> =
        latinTokenPattern.findAll(s).map { it.value }.toList()

    /** 文中所有数字序列（阿拉伯与中文统一成数值）按出现顺序。 */
    internal fun numbersOf(s: String): List<Long> {
        val out = mutableListOf<Long>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isDigit() -> {
                    var j = i
                    while (j < s.length && s[j].isDigit()) j++
                    out.add(s.substring(i, j).toLongOrNull() ?: -1L)
                    i = j
                }
                c in chineseDigits || c in chineseUnits || c == '半' -> {
                    var j = i
                    while (j < s.length && (s[j] in chineseDigits || s[j] in chineseUnits || s[j] == '半')) j++
                    out.add(parseChineseNumber(s.substring(i, j)))
                    i = j
                }
                else -> i++
            }
        }
        return out
    }

    private fun parseChineseNumber(t: String): Long {
        if (t == "半") return -5L
        // 逐字读的数字（年份、电话、编号，如「二零二六」）没有十百千万，按位拼接成 2026；
        // 不拼接的话逐字覆盖只剩末位，「二零二六」改「二零三六」两边都是 6 就漏拦了。
        if (t.length > 1 && t.all { it in chineseDigits }) {
            // 超长串（长编号）拼接会溢出 Long，用哈希当哨兵比对，变了就拦。
            if (t.length > 18) return -100L - t.hashCode().toLong()
            return t.fold(0L) { acc, c -> acc * 10 + chineseDigits[c]!! }
        }
        var result = 0L; var section = 0L; var digit = -1L
        for (c in t) {
            when {
                c in chineseDigits -> digit = chineseDigits[c]!!.toLong()
                c == '十' || c == '百' || c == '千' -> {
                    val unit = chineseUnits[c]!!.toLong()
                    section += (if (digit < 0) 1 else digit) * unit
                    digit = -1
                }
                c == '万' -> {
                    section = (section + if (digit < 0) 0 else digit) * 10000
                    result += section; section = 0; digit = -1
                }
                c == '半' -> digit = -5
            }
        }
        return result + section + if (digit < 0) 0 else digit
    }

    /** 否定词个数，相邻同一个字折叠成一个。 */
    internal fun negationCount(s: String): Int {
        val negs = setOf('不', '没', '别', '无', '非', '未', '莫', '勿')
        var count = 0; var prev: Char? = null
        for (c in s) {
            if (c in negs && c != prev) count++
            prev = c
        }
        return count
    }

    /** 字符级相似度 0..1（编辑距离比），长句截断算，够判改写。 */
    internal fun similarity(a: String, b: String): Double {
        val x = a.take(400); val y = b.take(400)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        var prev = IntArray(y.length + 1) { it }
        for (i in 1..x.length) {
            val cur = IntArray(y.length + 1); cur[0] = i
            for (j in 1..y.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1,
                    prev[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
            }
            prev = cur
        }
        val dist = prev[y.length]
        return 1.0 - dist.toDouble() / maxOf(x.length, y.length)
    }
}
