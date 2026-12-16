package com.kingzcheung.xime.speech

/**
 * 本地语言模型智能整理（Qwen3-0.6B，约397MB 按需下载）：提示词和输出校验。
 * 纯 Kotlin、不碰 native，单测直接测。模型在 :inference 进程跑（见 TidyLlmEngine），
 * 这里只管说什么、和它说回来的话能不能信。0.5B 小模型会改错意思，校验不过
 * 一律回退规则版整理（VoiceTextTidy），用户无感知。
 */
object TidyLlm {
    const val SYSTEM_PROMPT =
        "你是语音转文字整理助手。把用户的话整理成书面语：删掉嗯、啊、呃、那个、就是说等口水词，" +
            "删掉重复的词，补上标点。不要改意思，不要换说法，不要增删内容，数字和专有名词原样保留。" +
            "只输出整理后的文字，不要解释，不要思考。"

    const val EXAMPLE_INPUT = "嗯那个我明天想去一趟银行然后然后把那个卡办了"
    const val EXAMPLE_OUTPUT = "我明天想去一趟银行，把卡办了。"

    /** 太短没必要、太长模型慢且易改错，都不走模型。 */
    fun shouldUseModel(text: String): Boolean = text.trim().length in 4..400

    /** 超时预算：基础 4 秒加每字 40ms，上限 10 秒。超时回退规则版。 */
    fun timeoutMs(text: String): Int = (4_000 + text.length * 40).coerceAtMost(10_000)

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
        // 长度比：整理只删口水补标点，不该变长很多或短一半。
        val ratio = text.length.toDouble() / original.trim().length.coerceAtLeast(1)
        if (ratio < 0.55 || ratio > 1.3) return null
        // 数字一个不许变：电话、金额、年份改了就是事故。
        if (digitsOf(text) != digitsOf(original)) return null
        // 原文没有的拉丁字母不许新出现（编英文词）。
        val originalLatin = original.filter { it.isLetter() && it.code < 128 }.toSet()
        if (text.any { it.isLetter() && it.code < 128 && it !in originalLatin }) return null
        // 否定词不许丢：「不去了」整理成「去了」意思全反。
        for (neg in listOf("不", "没", "别", "无", "未")) {
            if (original.count { it.toString() == neg } > text.count { it.toString() == neg } &&
                neg in original && neg !in text) return null
        }
        // 相似度：整理不许改写句式，差太多就是在编。
        // 口水词多的原句整理后相似度本就低（示例句 0.55），门槛 0.5 挡改写不挡真整理。
        if (similarity(original.trim(), text) < 0.5) return null
        return VoiceTextTidy.tidy(text)
    }

    private fun digitsOf(s: String): List<String> =
        Regex("[0-9]+").findAll(s).map { it.value }.toList()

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
