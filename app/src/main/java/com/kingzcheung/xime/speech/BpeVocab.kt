package com.kingzcheung.xime.speech

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * sherpa-onnx 热词要的 bpe.vocab（每行 `片段<TAB>分数`），从模型自带的 sentencepiece bpe.model 导出，
 * 和 `sentencepiece` 的 id_to_piece / get_score 逐行一致。bpe.model 是 protobuf：ModelProto 的字段 1
 * 是重复的 SentencePiece（字段 1 片段字符串、字段 2 分数 float、字段 3 类型）。
 */
internal object BpeVocab {
    /**
     * X-ASR 官方归档里的 bpe.model 随包带一份（assets/[ASSET]，119265 字节）。
     * 模型目录清单里没有它、已下载的目录多半缺这个文件；不把它加进必备文件、
     * 不改模型版本、不补下载——目录里有且哈希对就用目录的，否则用自带的。
     */
    const val ASSET = "speech/xasr-bpe.model"
    const val EXPECTED_SHA256 = "f87a38025a5fdd1e4e9591f6a44bb81295097ce0b80df6f4ab9f44e52c64ca5f"
    const val EXPECTED_SIZE = 119265L

    fun sha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** 目录里的 bpe.model 是不是官方那份（大小和哈希都对）。 */
    fun isOfficial(file: File): Boolean =
        file.isFile && file.length() == EXPECTED_SIZE && sha256(file) == EXPECTED_SHA256

    /**
     * X-ASR 热词用的 bpe.vocab：模型目录 [modelDir] 里有官方 bpe.model 就用它，
     * 没有或哈希不对就用随包自带的（[openAsset] 打开 assets/[ASSET]，解到缓存后同样验哈希）。
     * 都拿不到返回 null，识别照旧走贪心、无热词。
     */
    fun fileForModelDir(modelDir: File, cacheDir: File, openAsset: () -> InputStream): File? {
        val inDir = File(modelDir, "bpe.model")
        if (isOfficial(inDir)) return fileFor(inDir, cacheDir)
        val bundled = runCatching {
            val dir = File(cacheDir, "asr-hotwords").apply { mkdirs() }
            val file = File(dir, "bundled-bpe.model")
            if (isOfficial(file)) return@runCatching file
            val temp = File(dir, "bundled-bpe.model.tmp")
            openAsset().use { input -> temp.outputStream().use { input.copyTo(it) } }
            if (!isOfficial(temp)) { temp.delete(); return@runCatching null }
            if (!temp.renameTo(file)) { file.delete(); if (!temp.renameTo(file)) return@runCatching null }
            file
        }.getOrNull() ?: return null
        return fileFor(bundled, cacheDir)
    }

    fun parse(model: ByteArray): List<Pair<String, Float>> {
        val out = ArrayList<Pair<String, Float>>()
        val r = Reader(model, 0, model.size)
        while (r.more()) {
            val tag = r.varint().toInt()
            if (tag == (1 shl 3 or 2)) {
                val len = r.varint().toInt()
                out.add(piece(Reader(model, r.at, r.at + len)))
                r.at += len
            } else r.skip(tag and 7)
        }
        return out
    }

    private fun piece(r: Reader): Pair<String, Float> {
        var text = ""; var score = 0f
        while (r.more()) {
            val tag = r.varint().toInt()
            when (tag) {
                1 shl 3 or 2 -> { val len = r.varint().toInt(); text = String(r.bytes, r.at, len, Charsets.UTF_8); r.at += len }
                2 shl 3 or 5 -> score = Float.fromBits(r.fixed32())
                else -> r.skip(tag and 7)
            }
        }
        return text to score
    }

    private class Reader(val bytes: ByteArray, var at: Int, val end: Int) {
        fun more() = at < end
        fun varint(): Long {
            var shift = 0; var v = 0L
            while (true) {
                val b = bytes[at++].toInt() and 0xff
                v = v or ((b and 0x7f).toLong() shl shift)
                if (b < 0x80) return v
                shift += 7
                require(shift < 64) { "bpe.model 损坏" }
            }
        }
        fun fixed32(): Int {
            val v = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8) or
                ((bytes[at + 2].toInt() and 0xff) shl 16) or ((bytes[at + 3].toInt() and 0xff) shl 24)
            at += 4; return v
        }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> at += 8
                2 -> { val len = varint().toInt(); at += len }
                5 -> at += 4
                else -> error("bpe.model 损坏")
            }
            require(at <= end) { "bpe.model 损坏" }
        }
    }

    /**
     * bpe.vocab 文件里的片段集合（每行 `片段<TAB>分数` 取片段），给热词逐词查能不能编码
     * （[VoiceWords.encodable]）。<unk>、字节片段（<0xXX>）和特殊符号剔掉：
     * 靠它们兜底的词 sherpa 会整批丢掉热词，不算能编码。读不到返回空集。
     * 只在加载 X-ASR 时读一次，不进每句识别路径。
     */
    fun piecesOf(vocab: File): Set<String> = runCatching {
        filterPieces(vocab.readLines(Charsets.UTF_8).map { it.substringBefore('\t') })
    }.getOrDefault(emptySet())

    /** 随包 bpe.model 直接解析出的片段集合，剔除规则与 [piecesOf] 同一份，界面提示和引擎判断不漂移。读不到返回空集。 */
    fun piecesFromModel(model: ByteArray): Set<String> = runCatching {
        filterPieces(parse(model).map { it.first })
    }.getOrDefault(emptySet())

    private fun filterPieces(pieces: List<String>): Set<String> =
        pieces.filter { it.isNotEmpty() && it != "<unk>" && it != "<blk>" && it != "<sos/eos>" &&
            !BYTE_PIECE.matches(it) }.toSet()

    private val BYTE_PIECE = Regex("<0x[0-9A-Fa-f]{2}>")

    /** [cacheDir] 下与 [model] 对应的 bpe.vocab（按大小和修改时间命名，旧的删掉）；导出失败返回 null。 */
    fun fileFor(model: File, cacheDir: File): File? = runCatching {
        val dir = File(cacheDir, "asr-hotwords").apply { mkdirs() }
        val name = "bpe-${model.length()}-${model.lastModified()}.vocab"
        val file = File(dir, name)
        if (file.isFile && file.length() > 0) return@runCatching file
        val text = parse(model.readBytes()).joinToString("") { "${it.first}\t${it.second}\n" }
        require(text.isNotEmpty())
        val temp = File(dir, "$name.tmp")
        temp.writeText(text, Charsets.UTF_8)
        require(temp.renameTo(file))
        dir.listFiles()?.filter { it.name.startsWith("bpe-") && it.name != name }?.forEach { it.delete() }
        file
    }.getOrNull()
}
