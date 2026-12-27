package com.kingzcheung.xime.speech

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BpeVocabTest {
    private fun varint(out: ByteArrayOutputStream, v: Int) { var x = v; while (x >= 0x80) { out.write(x and 0x7f or 0x80); x = x ushr 7 }; out.write(x) }
    private fun field(out: ByteArrayOutputStream, tag: Int, bytes: ByteArray) { varint(out, tag); varint(out, bytes.size); out.write(bytes) }
    private fun piece(text: String, score: Float, type: Int): ByteArray = ByteArrayOutputStream().also { o ->
        field(o, 1 shl 3 or 2, text.toByteArray())
        varint(o, 2 shl 3 or 5); val b = score.toRawBits(); for (i in 0 until 4) o.write(b ushr (8 * i) and 0xff)
        varint(o, 3 shl 3 or 0); varint(o, type)
    }.toByteArray()

    @Test fun readsPiecesAndScores_skipsOtherFields() {
        val model = ByteArrayOutputStream().also { o ->
            field(o, 1 shl 3 or 2, piece("<unk>", 0f, 2))
            field(o, 1 shl 3 or 2, piece("▁烟", -5.5f, 1))
            field(o, 2 shl 3 or 2, byteArrayOf(8, 1, 16, 2))   // trainer_spec
            field(o, 1 shl 3 or 2, piece("绯", -1234.25f, 1))
        }.toByteArray()
        assertEquals(listOf("<unk>" to 0f, "▁烟" to -5.5f, "绯" to -1234.25f), BpeVocab.parse(model))
    }

    private fun officialModel(): ByteArray {
        // 随包自带的那份就是官方 bpe.model，测试直接读它当官方样本。
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var asset: File? = null
        while (dir != null && asset == null) {
            asset = listOf(
                File(dir, "app/src/main/assets/speech/xasr-bpe.model"),
                File(dir, "src/main/assets/speech/xasr-bpe.model"),
                File(dir, "work-2042a/app/src/main/assets/speech/xasr-bpe.model"),
            ).firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        val assetFile = asset ?: error("找不到随包 bpe.model")
        val bytes = assetFile.readBytes()
        assertEquals(BpeVocab.EXPECTED_SIZE, bytes.size.toLong())
        assertEquals(BpeVocab.EXPECTED_SHA256, BpeVocab.sha256(assetFile))
        return bytes
    }

    @Test fun bundledAssetIsOfficialModel() {
        val pieces = BpeVocab.parse(officialModel())
        assertEquals(5000, pieces.size)
        assertTrue(pieces.any { it.first == "▁烟" })
    }

    @Test fun piecesFromModel_rareHanziHintWithRealAsset() {
        // 真随包词表：喆、犇不在表里要提示，烟绯在表里不提示；<unk>/字节片段已剔。
        val pieces = BpeVocab.piecesFromModel(officialModel())
        assertTrue(pieces.isNotEmpty() && "<unk>" !in pieces)
        assertEquals(VoiceWords.HotwordHint.UNENCODABLE, VoiceWords.hotwordHint("喆喆", pieces))
        assertEquals(VoiceWords.HotwordHint.UNENCODABLE, VoiceWords.hotwordHint("犇犇", pieces))
        assertEquals(VoiceWords.HotwordHint.NONE, VoiceWords.hotwordHint("烟绯", pieces))
        assertEquals(emptySet<String>(), BpeVocab.piecesFromModel(byteArrayOf(1, 2, 3)))
    }

    @Test fun fileForModelDir_prefersOfficialInDir_elseBundled() {
        val official = officialModel()
        val root = Files.createTempDirectory("bpe-vocab").toFile()
        try {
            val modelDir = File(root, "model").apply { mkdirs() }
            val cache = File(root, "cache")
            // 目录里没有：用自带的。
            var assetOpened = false
            val fromBundled = BpeVocab.fileForModelDir(modelDir, cache) {
                assetOpened = true; ByteArrayInputStream(official)
            }
            assertTrue(assetOpened)
            assertNotNull(fromBundled)
            assertTrue(fromBundled!!.readText().contains("▁烟\t"))
            // 目录里有官方那份：用目录的，不打开自带。
            File(modelDir, "bpe.model").writeBytes(official)
            assetOpened = false
            val fromDir = BpeVocab.fileForModelDir(modelDir, cache) {
                assetOpened = true; ByteArrayInputStream(official)
            }
            assertEquals(false, assetOpened)
            assertNotNull(fromDir)
            // 目录里的是坏的（哈希不对）：还是用自带的。
            File(modelDir, "bpe.model").writeBytes(byteArrayOf(1, 2, 3))
            assetOpened = false
            assertNotNull(BpeVocab.fileForModelDir(modelDir, File(root, "cache-bad-dir")) {
                assetOpened = true; ByteArrayInputStream(official)
            })
            assertTrue(assetOpened)
            // 自带的也坏：返回 null，识别照旧无热词。
            val cache2 = File(root, "cache2")
            assertNull(BpeVocab.fileForModelDir(modelDir, cache2) {
                ByteArrayInputStream(byteArrayOf(9, 9, 9))
            })
        } finally {
            root.deleteRecursively()
        }
    }
}
