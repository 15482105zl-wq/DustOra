package com.kingzcheung.xime.service

/**
 * 语音纠错自动记忆（2026-12-13 对照豆包补）：识别文字上屏后短时间内，用户在同一输入框把其中
 * 一个词改成另一个词，底部弹提示问要不要记住；点确认才写进现有纠错词表（VoiceCorrections）。
 * 不做静默学习，全程本地。
 *
 * 这里只放可测的纯逻辑：拿上屏那一刻光标前的文字和改完之后光标前的文字比，
 * 差异正好落在刚上屏那段里、且是一处「一个词换成另一个词」才算。
 * 判断时机由调用方防抖（[VoiceCorrectionDebounce]）：停顿约 1.5 秒后拿最终文字比，
 * 组词中不判断，免得改到一半的中间状态弹错提示。
 */
internal object VoiceCorrectionMemory {

    /** 上屏后盯多久（毫秒）：过了这个窗口再改词不提示。 */
    const val WATCH_WINDOW_MS = 15_000L

    /** 提示条停留多久（毫秒）：不点就自己消失，不打扰打字。 */
    const val PROMPT_TIMEOUT_MS = 8_000L

    /** 输入停顿多久（毫秒）才拿最终文字判断改了哪个词。 */
    const val DEBOUNCE_MS = 1_500L

    /** 错词/正词最长几个字：再长多半是整句重写，不当一个词记。逐侧判断：
     *  纯拉丁侧天生更长上限 24；含中文（含中英混排）侧上限 8。 */
    private const val MAX_WORD_LENGTH = 8
    private const val MAX_LATIN_WORD_LENGTH = 24

    /**
     * [before] 上屏那一刻光标前的文字，[after] 现在光标前的文字，
     * [committedLength] 刚上屏那段的长度（差异必须落在这段里，改的是更早的旧字不提示）。
     * 返回 (错词, 正词)；不是一处词替换返回 null：
     * - 没改、整词纯追加/纯删除、整句重写（差异太长）不提示；
     * - 词内补改字母（Gogle→Google）、英文短语并词/拆词（Git Hub→GitHub）提示；
     * - 改的是标点、换行不提示（词里不许带标点）；
     * - 差异跨出刚上屏那段（连旧字一起改了）不提示；
     * - 改完接着打下一句：追加在后面的新句不算进差异，不撑大错词/正词。
     */
    fun detectWordReplacement(before: String, after: String, committedLength: Int): Pair<String, String>? {
        if (before == after || committedLength <= 0) return null
        val committedStart = maxOf(0, before.length - committedLength)
        var prefix = 0
        val maxPrefix = minOf(before.length, after.length)
        while (prefix < maxPrefix && before[prefix] == after[prefix]) prefix++
        // 第一个不同点落在刚上屏那段之前：改的是旧字，不提示。
        if (prefix < committedStart) return null
        // 对齐方式：before 的尾巴（差异之后的原文）在 after 里出现的位置就是差异的右界，
        // 它后面多出来的字是接着打的新句，忽略。只认能锚住的最长尾巴：短一截的尾巴
        // 会把没改的字也算进差异（改一个字会被撑成改一个词、词尾加字母会被撑成换词）。
        // 同长时先试靠前的位置（追加的新句里恰好有同样的字时，靠前那个才是原文尾巴）。
        // 没有尾巴可锚（改的是最后一段）时退回整段比对。
        val maxSuffix = minOf(before.length - prefix, after.length - prefix)
        for (suffix in maxSuffix downTo 1) {
            val needle = before.substring(before.length - suffix)
            var at = after.indexOf(needle, prefix)
            if (at < 0) continue
            while (at >= 0 && at + suffix <= after.length) {
                evaluate(before, after, prefix, before.length - suffix, at, committedStart)
                    ?.let { return it }
                at = after.indexOf(needle, at + 1)
            }
            return null
        }
        return evaluate(before, after, prefix, before.length, after.length, committedStart)
    }

    /** 一处候选差异 [start, endBefore) → [start, endAfter) 是否是一处词替换。 */
    private fun evaluate(before: String, after: String, start0: Int,
                         endBefore0: Int, endAfter0: Int, committedStart: Int): Pair<String, String>? {
        if (endBefore0 < start0 || endAfter0 < start0) return null
        var start = start0
        var endBefore = endBefore0
        var endAfter = endAfter0
        var wrongRaw = before.substring(start, endBefore)
        var rightRaw = after.substring(start, endAfter)
        // 接着打的字恰好是错词末字时，尾巴锚定会把那个字当原文尾巴锚住，
        // 差异只剩错词头一个字（打开八方→打开Python方锚成八→Python）被单字
        // 守卫杀掉。两边都顶文末、锚住的正是最后一个汉字、正词是英文时，
        // 把锚住的字并回错词（八方→Python）。代价：真只改头一个字、尾字
        // 原样保留的（八→Python，方没动）也会记成八方→Python，两者分不开。
        if (wrongRaw.length == 1 && isHan(wrongRaw[0]) &&
            rightRaw.isNotEmpty() && rightRaw.all(::isLatinPhraseChar) &&
            rightRaw.any { it.isLetter() } &&
            endBefore + 1 == before.length && endAfter + 1 == after.length &&
            isHan(before[endBefore]) && after[endAfter] == before[endBefore]) {
            endBefore++
            wrongRaw = before.substring(start, endBefore)
        }
        // 改完不停顿接着打字：错词纯中文、正词是「英文 + 后续中文」（八方改成
        // Python 又接着打然后，差异是八方→Python然后），只取英文部分记。
        // 截取必须赶在下面末字相同守卫之前：八方→Python方（接着打的字恰好和
        // 错词末字相同）不先截会被守卫整条杀掉。英文尾巴的空格一并去掉
        // （Apple␣然后截出 Apple）。截完照常走单字/形状检查。
        if (wrongRaw.isNotEmpty() && wrongRaw.all(::isHan)) {
            val latinEnd = rightRaw.indexOfFirst { !isLatinPhraseChar(it) }
            if (latinEnd > 0 && isHan(rightRaw[latinEnd])) {
                val latin = rightRaw.substring(0, latinEnd).trimEnd()
                if (latin.any { it.isLetter() }) {
                    endAfter = start + latin.length
                    rightRaw = latin
                }
            }
            // 纯中文改纯中文、两边都顶到文末、正词比错词多 2 字及以上
            // （八方改成蓝牙又接着打好的，差异八方→蓝牙好的）：多半是接着打的
            // 新话混进了差异，不提示。代价：文末真把 2 字词改成 4 字词也不再提示。
            if (rightRaw.isNotEmpty() && rightRaw.all(::isHan) &&
                endBefore == before.length && endAfter == after.length &&
                rightRaw.length - wrongRaw.length >= 2) return null
        }
        if (wrongRaw.isNotEmpty() && rightRaw.isNotEmpty() &&
            wrongRaw.last() == rightRaw.last()) return null
        // 纯插入/纯删除只认两种：词内补改字母（Gogle→Google、Gooogle→Google）和
        // 英文短语并词/拆词（Git Hub→GitHub、GitHub→Git Hub）。整词纯追加
        // （接着打字、词尾加字母）、整词纯删除不提示。
        if (wrongRaw.isEmpty() != rightRaw.isEmpty()) {
            val changed = if (wrongRaw.isEmpty()) rightRaw else wrongRaw
            val prev = before.getOrNull(start - 1)
            val next = before.getOrNull(endBefore)
            val insideWord = prev != null && next != null &&
                isLatinWordChar(prev) && isLatinWordChar(next)
            val letterFix = insideWord && changed.all(::isLatinWordChar)
            val joinOrSplit = insideWord && changed.all { it == ' ' || it == '-' }
            if (!letterFix && !joinOrSplit) return null
        }
        // 英文只改了大小写/一个字母时差异只有一个字母：扩到整个英文词再记，
        // 不然会记下 c→C 这种没用的条目。带空格的英文短语同理（apple store
        // 改大小写差异只落在两个词首，扩到短语两头）。中文没有词边界，不扩。
        if (wrongRaw.all(::isLatinPhraseChar) && rightRaw.all(::isLatinPhraseChar)) {
            while (start > 0 && isLatinWordChar(before[start - 1]) &&
                isLatinWordChar(after[start - 1]) && before[start - 1] == after[start - 1]) start--
            while (endBefore < before.length && endAfter < after.length &&
                isLatinWordChar(before[endBefore]) && before[endBefore] == after[endAfter]) {
                endBefore++; endAfter++
            }
        }
        val wrong = before.substring(start, endBefore)
        val right = after.substring(start, endAfter)
        if (wrong.isEmpty() || right.isEmpty() || wrong == right) return null
        // 单字替换不提示：改一个字多半是顺手修字，记下来会误伤所有带这个字的词。
        if (wrong.count { !it.isWhitespace() } < 2 ||
            right.count { !it.isWhitespace() } < 2) return null
        // 长度逐侧判断：纯拉丁侧 24，含中文（含中英混排）侧 8（如八方→Bluetooth 可记）。
        if (!sideFits(wrong) || !sideFits(right)) return null
        // 差异必须完整落在刚上屏那段里：起点不早于那段的开头。
        if (start < committedStart) return null
        return wrong to right
    }

    /**
     * 一侧能不能当一个词记：纯拉丁（字母数字、空格、连字符）形状要像短语
     * （不以空格/连字符开头结尾、无连续空格），上限 24；其余只许汉字字母数字
     * （标点空白不算词的一部分，带空格的中文短语不记），上限 8。
     */
    private fun sideFits(side: String): Boolean {
        if (side.all(::isLatinPhraseChar)) {
            val shape = !side.startsWith(' ') && !side.endsWith(' ') &&
                !side.startsWith('-') && !side.endsWith('-') && "  " !in side &&
                " -" !in side && "- " !in side && "--" !in side
            return shape && side.length <= MAX_LATIN_WORD_LENGTH
        }
        return side.all(::isWordChar) && side.length <= MAX_WORD_LENGTH
    }

    /** 词里能有的字：汉字、字母、数字。标点、空格、换行、符号都不算词的一部分。 */
    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit()

    /** 纯中文只认汉字（假名、韩文、数字不算），与 VoiceWords.eligible 同一范围。 */
    private fun isHan(c: Char): Boolean = c in '㐀'..'鿿'

    private fun isLatinWordChar(c: Char): Boolean = c.code < 128 && c.isLetterOrDigit()

    private fun isLatinPhraseChar(c: Char): Boolean =
        isLatinWordChar(c) || c == ' ' || c == '-'

    /** 纯拉丁错词（字母数字、空格、连字符，至少一个字母）：判重不分大小写。 */
    internal fun isPureLatin(text: String): Boolean =
        text.isNotEmpty() && text.all(::isLatinPhraseChar) && text.any { it.isLetter() }

    /** 两个错词算不算同一条：纯拉丁不分大小写，其余原样比。 */
    internal fun sameWrong(a: String, b: String): Boolean =
        if (isPureLatin(a) && isPureLatin(b)) a.equals(b, ignoreCase = true) else a == b

    /**
     * 把一条纠错写进现有词表文本：已有同错词的旧条目先删掉（新记的算数，和
     * VoiceCorrections.parse 里后写的覆盖先写的一致），其余行原样保留。
     * 纯拉丁错词判重不分大小写，新记的一定生效。
     */
    fun appendRule(rules: String, wrong: String, right: String): String {
        val separators = listOf("->", "→", "=", "\t")
        val kept = rules.lineSequence()
            .filter { line ->
                val parsed = VoiceCorrections.parseLine(line)
                if (parsed != null && sameWrong(parsed.first, wrong)) return@filter false
                // 带空格错词的旧空格写法 parseLine 会拆错位（apple store 苹果商店
                // 会拆成 apple），整行以「错词 + 空格」开头也算同一条——但只在错词
                // 本身带空格、且该行没有分隔符时才这么认，免得记 apple 时把
                // 「apple store → Apple Store」误删。
                val legacySpaceForm = ' ' in wrong &&
                    separators.none { it in line } &&
                    line.trim().startsWith("$wrong ", ignoreCase = isPureLatin(wrong))
                !legacySpaceForm
            }
            .joinToString("\n").trimEnd('\n')
        // 错词或正词带空格（或分隔符）时空格分不开，parseLine 支持 →，用箭头存；
        // 不带空格的照旧空格写法，词表里看起来和以前一样。
        val entry = if (wrong.any { it.isWhitespace() } || right.any { it.isWhitespace() })
            "$wrong → $right" else "$wrong $right"
        return if (kept.isEmpty()) entry else "$kept\n$entry"
    }
}

/**
 * 纠错提示防抖：改词后停顿 [VoiceCorrectionMemory.DEBOUNCE_MS] 才拿最终文字判断。
 * 每次输入变化都重置计时；组词中不判断（取消待判断的那次，等组词结束后的变化再计时）。
 * 纯逻辑，调用方负责按 [dueAtMs] 挂定时器、到点 [poll] 取文字判断。
 */
internal class VoiceCorrectionDebounce(
    private val delayMs: Long = VoiceCorrectionMemory.DEBOUNCE_MS,
) {
    private var pendingAfter: String? = null

    /** 待判断的到期时间；没有待判断时为 -1。 */
    var dueAtMs: Long = -1L
        private set

    /**
     * 输入变化：[composing] 时取消待判断、返回 false（不要挂定时器）；
     * 否则记下最新文字并把到期时间推到停顿之后，返回 true。
     */
    fun onEdit(nowMs: Long, after: String, composing: Boolean): Boolean {
        if (composing) {
            cancel()
            return false
        }
        pendingAfter = after
        dueAtMs = nowMs + delayMs
        return true
    }

    /** 到点取待判断的最终文字（取走即清空）；没到点或没有待判断返回 null。 */
    fun poll(nowMs: Long): String? {
        val after = pendingAfter ?: return null
        if (nowMs < dueAtMs) return null
        cancel()
        return after
    }

    fun cancel() {
        pendingAfter = null
        dueAtMs = -1L
    }
}

/** 纠错提示条状态：[autoWritten] 为 true 时是「已自动记住」通知，带撤销，不再问记不记。 */
data class VoiceCorrectionPrompt(
    val wrong: String,
    val right: String,
    val autoWritten: Boolean = false,
)

/**
 * 两次自动记：同一对纠错第一次弹提示问，提示超时没点算一次；第二次再改出同一对、
 * 且语音纠错总开关开着，就自动写进词表并弹可撤销的通知（撤销恢复写之前的整份词表）。
 * 明确点关闭是拒绝：记成 -1，以后不再弹、不计数、不自动写；总开关关着不自动写、只弹提示问（点记住照旧打开总开关）；
 * 在设置里手动删掉一条规则，它的计数清零，之后再改出同一对重新从问开始。
 * 计数存设置里（每行 错词<TAB>正词<TAB>次数），这里只放可测的纯逻辑。
 */
internal object VoiceCorrectionAutoRemember {
    /** 超时几次后下一次自动写。 */
    const val TIMEOUTS_BEFORE_AUTO = 1
    /** 明确点关闭拒绝后的标记：以后不再弹、不计数、不自动写。 */
    const val REJECTED = -1

    private fun key(wrong: String, right: String): String =
        (if (VoiceCorrectionMemory.isPureLatin(wrong)) wrong.lowercase() else wrong) + "\t" + right

    fun parse(stored: String): Map<String, Int> = stored.lineSequence().mapNotNull { line ->
        val cols = line.split('\t')
        if (cols.size != 3) return@mapNotNull null
        val count = cols[2].toIntOrNull()?.takeIf { it == REJECTED || it > 0 } ?: return@mapNotNull null
        key(cols[0], cols[1]) to count
    }.toMap()

    fun serialize(counts: Map<String, Int>): String =
        counts.entries.filter { it.value == REJECTED || it.value > 0 }
            .joinToString("\n") { "${it.key}\t${it.value}" }

    fun countOf(stored: String, wrong: String, right: String): Int =
        parse(stored)[key(wrong, right)] ?: 0

    /** 这一对是不是已被明确拒绝（点过关闭）：拒绝后不再弹提示。 */
    fun isRejected(stored: String, wrong: String, right: String): Boolean =
        countOf(stored, wrong, right) == REJECTED

    /** 这次改出同一对要不要自动写：总开关开着、且之前超时过。关着只弹提示。 */
    fun shouldAutoWrite(stored: String, wrong: String, right: String, masterEnabled: Boolean): Boolean =
        masterEnabled && countOf(stored, wrong, right) >= TIMEOUTS_BEFORE_AUTO

    /** 提示超时：计数加一，封顶到自动写门槛（总开关关着超时多次也不攒过头）；已拒绝的不计数。 */
    fun onTimeout(stored: String, wrong: String, right: String): String {
        if (isRejected(stored, wrong, right)) return stored
        val counts = parse(stored).toMutableMap()
        val k = key(wrong, right)
        counts[k] = minOf((counts[k] ?: 0) + 1, TIMEOUTS_BEFORE_AUTO)
        return serialize(counts)
    }

    /** 明确点关闭是拒绝：记下，以后这一对不再弹、不计数、不自动写。 */
    fun onDismiss(stored: String, wrong: String, right: String): String {
        val counts = parse(stored).toMutableMap()
        counts[key(wrong, right)] = REJECTED
        return serialize(counts)
    }

    /** 已记住（手动点记住、自动写、撤销自动写）后清掉这一对的计数。 */
    fun clear(stored: String, wrong: String, right: String): String =
        serialize(parse(stored) - key(wrong, right))

    /**
     * 设置里手动改词表：旧词表里有、新词表里没了的那对（手动删掉或改掉）计数清零，
     * 还在的和新加的不动。
     */
    fun onManualRulesEdit(stored: String, oldRules: String, newRules: String): String {
        fun pairs(rules: String) = rules.lineSequence()
            .mapNotNull { VoiceCorrections.parseLine(it) }
            .map { key(it.first, it.second) }.toSet()
        val removed = pairs(oldRules) - pairs(newRules)
        if (removed.isEmpty()) return stored
        return serialize(parse(stored).filterKeys { it !in removed })
    }
}
