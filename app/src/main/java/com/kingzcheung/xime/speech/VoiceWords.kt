package com.kingzcheung.xime.speech

import java.io.File

/**
 * 语音识别参考的用户词：用户自己的词（主进程写的 [USER_FILE]：我的短语、个人词库、用户词库里常选的词，近的在前）和
 * 已启用的细胞词库。识别时给这些词加分（X-ASR 用 sherpa-onnx 原生热词）。
 *
 * 用户词和细胞词库只留 2～[MAX_CHARS] 个汉字的词（[eligible] 不放宽）；手填词另可写英文
 * （[manualEligible]），英文只给 X-ASR，SenseVoice 不带。九键词组模型里常见的词（单词概率高于 e^[COMMON]）去掉：模型本来就认得，
 * 加分只会把同音的常用词改错。没装九键词组模型时不按常见程度筛，只靠上限。
 * 2026-11-15 合成语音测评（asr-lexicon-1115）：词表 300 词召回 35%→82%，对照句不变；5000 词时开始有少量误加，
 * 所以用户自己的词在前、加分高，细胞词库的词在后、加分低，各自封顶。
 */
internal object VoiceWords {
    const val USER_FILE = "voice/user_words.txt"
    const val MANUAL_FILE = "voice/manual_words.txt"
    const val MAX_MANUAL = 200
    const val MAX_CHARS = 6
    /** 手填英文最长几个字符（字母开头，可带数字、空格、连字符；带数字的词存得下，
     *  但进不了 X-ASR 热词，见 [transducerHotwords]，界面保存时明说）。 */
    const val MAX_MANUAL_LATIN = 24
    const val MAX_USER = 1000
    const val MAX_CELL = 3000
    /** ln P 高于这个（约百万分之六）的词算常见。输入法 −12.0、豆包 −12.9、原神 −13.2、其中 −10.4、我们 −5.6。 */
    const val COMMON = -12.0
    /** X-ASR 原生热词每字加分：用户词 2.0、细胞词库 1.5（测评 300 词 2.0 召回 137→197，2000 词 1.5 为 185，对照句无误加）。 */
    const val USER_SCORE = 2.0f
    const val CELL_SCORE = 1.5f
    /** SenseVoice 解码时每个 token 的加分（[CtcHotwordSearch]）：300 词 λ3 召回 106→247、无误加；5000 词 λ3 有误加、λ2 无。 */
    const val SV_USER_LAMBDA = 3.0f
    const val SV_CELL_LAMBDA = 2.0f

    data class Word(val text: String, val user: Boolean)

    private fun isHan(c: Char) = c in '㐀'..'鿿'
    fun eligible(text: String) = text.length in 2..MAX_CHARS && text.all(::isHan)

    /**
     * 手填英文：2～[MAX_MANUAL_LATIN] 个字符，字母开头，其余只许字母、数字、空格、连字符；
     * 不以空格/连字符结尾，无连续空格、无空格挨连字符、无连续连字符。原大小写保留。
     */
    fun isManualLatin(text: String): Boolean =
        text.length in 2..MAX_MANUAL_LATIN &&
            text.first().let { it.code < 128 && it.isLetter() } &&
            text.all { (it.code < 128 && it.isLetterOrDigit()) || it == ' ' || it == '-' } &&
            !text.endsWith(' ') && !text.endsWith('-') &&
            "  " !in text && " -" !in text && "- " !in text && "--" !in text

    /** 手填词判定：2～6 个汉字，或上面的英文；中英合计封顶 [MAX_MANUAL]。 */
    fun manualEligible(text: String) = eligible(text) || isManualLatin(text)

    /** 判重键：英文不分大小写，汉字原样。 */
    fun manualKey(text: String) = if (isManualLatin(text)) text.lowercase() else text

    /**
     * X-ASR 带哪些词：中文（zh）不变只带汉字词，auto 中英都带，英文（en）只带手填英文，
     * 其余语言不带。英文只进 X-ASR 热词，SenseVoice 那边用 [chineseOnly]。
     */
    fun forXasr(words: List<Word>, language: String): List<Word> = when (language) {
        "zh" -> chineseOnly(words)
        "auto" -> words
        "en" -> words.filter { isManualLatin(it.text) }
        else -> emptyList()
    }

    /** SenseVoice 只带汉字词，英文手填词不进它的解码加分。 */
    fun chineseOnly(words: List<Word>): List<Word> = words.filter { eligible(it.text) }

    /**
     * [user]：用户词，重要的在前。[cell]：细胞词库的词，重要的在前。[model] 为 null 时不按常见程度筛。
     * 同一个词只留一次（用户词优先）。
     */
    fun select(user: Sequence<String>, cell: Sequence<String>, model: WordLanguageModel?,
               manual: Sequence<String> = emptySequence()): List<Word> {
        val seen = HashSet<String>()
        fun common(w: String): Boolean {
            val m = model ?: return false
            val id = m.id(w)
            return id >= 0 && m.unigram(id) > COMMON
        }
        fun take(words: Sequence<String>, limit: Int, isUser: Boolean): List<Word> =
            words.map { it.trim() }.filter { eligible(it) && it !in seen && !common(it) }
                .onEach { seen.add(it) }.take(limit).map { Word(it, isUser) }.toList()
        // 手填词排最前、豁免常见词筛选（用户亲手写的就是要认）；中英合计上限，英文判重不分大小写。
        val manualSeen = HashSet<String>()
        val manualWords = manual.map { it.trim() }
            .filter { manualEligible(it) && manualKey(it) !in manualSeen }
            .onEach { manualSeen.add(manualKey(it)); seen.add(it) }
            .take(MAX_MANUAL).map { Word(it, true) }.toList()
        val own = take(user, MAX_USER, true)
        return manualWords + own + take(cell, MAX_CELL, false)
    }

    /**
     * sherpa-onnx 离线 transducer 的热词串（modelingUnit = "bpe"），行尾 `:分数`。
     * 中英分开编码：汉字照旧逐字空格（烟 绯 :2.0）；英文整词原大小写（GitHub :2.0），
     * 多词、连字符原样（Apple Store :2.0、Wi-Fi :2.0），由 sherpa 按 bpe.vocab 切片段。
     *
     * 逐词先查能不能按 [pieces]（bpe.vocab 的片段集合，与模型 tokens.txt 逐行一致，
     * 2026-12-28 离线核对 5000 片段全等）编码，编不了的只跳过这一个词：
     * sherpa 遇到编不出的词会报 <unk> 并把整批热词全部丢掉（官方模型 + sherpa-onnx
     * 2.0.4 实测：iPhone 15、MP3 这类带数字的词在批里，GitHub、Wi-Fi、中文词一起失效）。
     * 数字不在词表里，带数字的英文词无条件整词跳过（不剥数字）；中文生僻字
     * （词表里没有「▁字」片段，如龘）同样只跳过该词，其余照常。
     * [pieces] 为空（词表没导出）时返回空串，调用方按无热词处理。
     */
    fun transducerHotwords(words: List<Word>, pieces: Set<String>): String {
        if (pieces.isEmpty()) return ""
        return words.filter { encodable(it.text, pieces) }.joinToString("\n") { w ->
            val body = if (isManualLatin(w.text)) w.text else w.text.toCharArray().joinToString(" ")
            body + " :" + (if (w.user) USER_SCORE else CELL_SCORE)
        }
    }

    /** 列表小字种类：不支持 / 带数字 / 编不进热词（生僻字等）/ 无。 */
    enum class HotwordHint { UNSUPPORTED, DIGIT, UNENCODABLE, NONE }

    /**
     * 「常说的词」列表该词下面显哪条小字，与引擎同一个 [encodable] 判断。
     * [pieces] 为空（词表没读到）不提示编不进，避免全部误标；带数字排在编不进前面，
     * 文案不打架。按 X-ASR 词表判；[senseVoiceOnly]（实际计划只用 SenseVoice）时
     * 汉字生僻词不提示——SenseVoice 是另一套词表、可能其实生效，标了是误标。
     * 英文编不进和带数字照常提示：SenseVoice 不收英文词，藏了等于假承诺。
     */
    fun hotwordHint(text: String, pieces: Set<String>, senseVoiceOnly: Boolean = false): HotwordHint = when {
        !manualEligible(text) -> HotwordHint.UNSUPPORTED
        hasDigit(text) -> HotwordHint.DIGIT
        pieces.isNotEmpty() && !encodable(text, pieces) &&
            !(senseVoiceOnly && !isManualLatin(text)) -> HotwordHint.UNENCODABLE
        else -> HotwordHint.NONE
    }

    /** 带数字的英文词进不了热词（数字不在 bpe 词表里）；界面文案照此明说。 */
    fun hasDigit(text: String): Boolean = text.any { it in '0'..'9' }

    /**
     * [text] 能不能按 [pieces] 切成片段：汉字逐字空格后每字是「▁字」片段；
     * 英文整词前面加词首标记 ▁、词内空格换 ▁，再 DP 看能不能全切开
     * （GitHub 不是单个片段，▁G/it/H/u/b 这样切才行；大小写、连字符照原样查）。
     * <unk> 和字节片段不在 [pieces] 里（导出时已剔，见 BpeVocab.piecesOf），
     * 靠它们兜底不算能编码。
     */
    fun encodable(text: String, pieces: Set<String>): Boolean {
        if (hasDigit(text)) return false
        val body = if (isManualLatin(text)) text else text.toCharArray().joinToString(" ")
        val s = "▁" + body.replace(' ', '▁')
        val reachable = BooleanArray(s.length + 1)
        reachable[0] = true
        for (i in s.indices) {
            if (!reachable[i]) continue
            for (j in i + 1..s.length) {
                if (s.substring(i, j) in pieces) reachable[j] = true
            }
        }
        return reachable[s.length]
    }

    /** 用户词库学到的词最多取这么多（写进 [USER_FILE] 前）；至少选过 [MIN_COMMITS] 次。 */
    const val MAX_LEARNED = 3000
    const val MIN_COMMITS = 2

    /**
     * Rime 用户词库快照（`编码<TAB>文字<TAB>c=次数 d=权重 t=时间`）里的词：2～[MAX_CHARS] 个汉字、选过至少
     * [MIN_COMMITS] 次，最近用过的在前，同时间次数多的在前。
     */
    fun learnedWords(userdbRows: Sequence<String>): List<String> {
        val best = HashMap<String, Pair<Long, Int>>()
        for (line in userdbRows) {
            if (line.isBlank() || line.startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 3 || !eligible(cols[1])) continue
            var commits = 0; var tick = 0L
            for (f in cols[2].split(' ')) when {
                f.startsWith("c=") -> commits = f.substring(2).toIntOrNull() ?: 0
                f.startsWith("t=") -> tick = f.substring(2).toLongOrNull() ?: 0L
            }
            if (commits < MIN_COMMITS) continue
            val old = best[cols[1]]
            if (old == null || tick > old.first) best[cols[1]] = tick to maxOf(commits, old?.second ?: 0)
        }
        return best.entries.sortedWith(compareByDescending<Map.Entry<String, Pair<Long, Int>>> { it.value.first }
            .thenByDescending { it.value.second }.thenBy { it.key }).take(MAX_LEARNED).map { it.key }
    }

    /** Rime 词库行（`词<TAB>编码<TAB>权重`），按权重从高到低。 */
    internal fun cellWords(lines: Sequence<String>): List<String> {
        val all = lines.toList()
        val start = all.indexOfFirst { it.trimEnd() == "..." } + 1   // 没有 YAML 头时从第一行起
        val rows = ArrayList<Pair<String, Double>>()
        for (line in all.subList(start, all.size)) {
            if (line.isBlank() || line.startsWith("#")) continue
            val cols = line.split('\t')
            val weight = cols.getOrNull(2)?.trim()?.toDoubleOrNull() ?: 0.0
            if (eligible(cols[0])) rows.add(cols[0] to weight)
        }
        return rows.sortedByDescending { it.second }.map { it.first }
    }

    @Volatile private var cached: Pair<String, List<Word>>? = null

    /** 当前的词（按文件修改时间缓存）。读不到就是空表，识别照旧。 */
    fun forFiles(filesDir: File): List<Word> = runCatching {
        val userFile = File(filesDir, USER_FILE)
        val manualFile = File(filesDir, MANUAL_FILE)
        val store = com.kingzcheung.xime.settings.CellDictionaryStore(File(filesDir, "cell-dictionaries"))
        val cellFiles = store.read().applied.sorted().map { store.dictionaryFile(it) }.filter { it.isFile }
        val lm = File(filesDir, "rime/t9_ngram.lm")
        val key = (listOf(userFile, manualFile, lm) + cellFiles).joinToString("|") { "${it.name}:${it.isFile}:${it.length()}:${it.lastModified()}" }
        cached?.let { if (it.first == key) return@runCatching it.second }
        val user = if (userFile.isFile) userFile.readLines(Charsets.UTF_8).map { it.substringBefore('\t') } else emptyList()
        val manual = if (manualFile.isFile) manualFile.readLines(Charsets.UTF_8) else emptyList()
        // 细胞词库各自按权重排好后轮流取，一本大词库（如方舟 5000 多条）不会把别的挤掉。
        val perDict = cellFiles.map { f -> f.useLines(Charsets.UTF_8) { cellWords(it) } }
        val cell = sequence {
            val longest = perDict.maxOfOrNull { it.size } ?: 0
            for (i in 0 until longest) for (d in perDict) if (i < d.size) yield(d[i])
        }
        val model = if (lm.isFile) runCatching { WordNgram.open(lm) }.getOrNull() else null
        select(user.asSequence(), cell, model, manual.asSequence()).also { cached = key to it }
    }.getOrDefault(emptyList())
}
