package com.kingzcheung.xime.association

import com.kingzcheung.xime.model.BuiltinModelCatalog
import com.kingzcheung.xime.model.ModelCategory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream

/** 智能联想增强包（association-large v2）：整套解析、整套回退、前两词合并、目录登记。 */
class AssociationPackTest {
    @get:Rule val folder = TemporaryFolder()

    private fun gz(dir: File, name: String, text: String) {
        GZIPOutputStream(File(dir, name).outputStream()).use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    /** 四个文件齐全的小包：底表带词尾补全标记，整词表有 6 字上文，前两词表有 8 字上文。 */
    private fun packDir(): File {
        val dir = folder.newFolder()
        gz(dir, BuiltinModelCatalog.ASSOCIATION_BASE_FILE,
            "# cyime-base-associations-v1\n我\t们\t60\t100\n我\t也\t30\t100\n今天\t晚上\t40\t100\n")
        gz(dir, BuiltinModelCatalog.ASSOCIATION_COMPLETIONS_FILE,
            "${BaseAssociationModel.WORD_COMPLETIONS_HEADER} x\n我\t1\n")
        gz(dir, BuiltinModelCatalog.ASSOCIATION_WORDS_FILE,
            "${WordContinuationTable.HEADER}\n中国人民银行\t成立\t20\t100\n今天晚上\t睡觉\t30\t100\n")
        gz(dir, BuiltinModelCatalog.ASSOCIATION_TWO_WORDS_FILE,
            "${WordContinuationTable.HEADER}\n中国人民银行行长\t了\t10\t100\n我今天晚上\t睡觉\t25\t100\n")
        return dir
    }

    @Test fun completePackParsesAllTables() {
        val tables = AssociationPack.load(packDir())!!
        // 底表 + 标记配对：整词上屏后「我」只出下一词，不出补词的「们」。
        assertEquals(listOf("也"), tables.base.predict("我", 10, afterWholeWord = true).map { it.text })
        assertEquals(listOf("们", "也"), tables.base.predict("我").map { it.text })
        // 整词表 6 字上文、前两词表 8 字上文都能查（上限已放宽到 8）。
        val words = tables.nextWord.lookup("在中国人民银行")!!
        assertEquals(6, words.contextLength)
        assertEquals(listOf("成立"), words.candidates.map { it.text })
        val two = tables.twoWords.lookup("中国人民银行行长")!!
        assertEquals(8, two.contextLength)
        assertEquals(listOf("了"), two.candidates.map { it.text })
        assertEquals(5, tables.twoWords.lookup("我今天晚上")!!.contextLength)
    }

    @Test fun missingOrCorruptFileFallsBackWholePack() {
        // 没下载（空目录）：用内置表。
        assertNull(AssociationPack.load(folder.newFolder()))
        // 缺一个文件：整套不用，不混搭。
        val missing = packDir()
        File(missing, BuiltinModelCatalog.ASSOCIATION_TWO_WORDS_FILE).delete()
        assertNull(AssociationPack.load(missing))
        // 一个文件坏了（不是 gzip）：整套回退。
        val corrupt = packDir()
        File(corrupt, BuiltinModelCatalog.ASSOCIATION_WORDS_FILE).writeText("not gzip")
        assertNull(AssociationPack.load(corrupt))
        // 内容解析不过（上文没排序）：整套回退。
        val unsorted = packDir()
        gz(unsorted, BuiltinModelCatalog.ASSOCIATION_TWO_WORDS_FILE,
            "${WordContinuationTable.HEADER}\n我今天晚上\t睡觉\t25\t100\n今天晚上\t睡觉\t25\t100\n")
        assertNull(AssociationPack.load(unsorted))
    }

    @Test fun twoCharacterContextsFollowThePack() {
        val dir = packDir()
        val known = AssociationPack.twoCharacterContexts(dir)!!
        assertTrue(known("今天"))
        assertFalse(known("明天"))
        assertNull(AssociationPack.twoCharacterContexts(folder.newFolder()))
    }

    @Test fun nextWordMergeJoinsAtOrAboveMatchedLengthAndTakesMax() {
        val table = WordContinuationTable.read((WordContinuationTable.HEADER + "\n" +
            "我今天晚上\t睡觉\t50\t100\n我今天晚上\t休息\t20\t100\n").reader())
        val match = table.lookup("我今天晚上")!!
        assertEquals(5, match.contextLength)
        // 已匹配 5 字（一样长）：并进来，同候选取大不叠加。
        val scores = mutableMapOf("睡觉" to 0.10f, "了" to 0.30f)
        mergeNextWordContinuations(scores, 5, match, NgramFusionEngine.BASE_WEIGHT)
        assertEquals(NgramFusionEngine.BASE_WEIGHT * 0.5f, scores.getValue("睡觉"), 1e-6f)
        assertEquals(NgramFusionEngine.BASE_WEIGHT * 0.2f, scores.getValue("休息"), 1e-6f)
        assertEquals(0.30f, scores.getValue("了"), 1e-6f)
        // 已匹配更长（6 字）：不并。
        val unchanged = mutableMapOf("了" to 0.30f)
        mergeNextWordContinuations(unchanged, 6, match, NgramFusionEngine.BASE_WEIGHT)
        assertEquals(mapOf("了" to 0.30f), unchanged)
        // 没有匹配：不动。scale 折扣（整词表给个人学习让份额）照常乘。
        mergeNextWordContinuations(unchanged, 0, null, NgramFusionEngine.BASE_WEIGHT)
        assertEquals(mapOf("了" to 0.30f), unchanged)
        val scaled = mutableMapOf<String, Float>()
        mergeNextWordContinuations(scaled, 2, match, NgramFusionEngine.BASE_WEIGHT, scale = 0.5f)
        assertEquals(NgramFusionEngine.BASE_WEIGHT * 0.5f * 0.5f, scaled.getValue("睡觉"), 1e-6f)
    }

    @Test fun catalogEntryMatchesTheHostedPack() {
        val model = BuiltinModelCatalog.models.first { it.id == BuiltinModelCatalog.ASSOCIATION_LARGE }
        assertEquals(ModelCategory.OTHER, model.category)
        assertEquals("v2", model.resolvedVersion()!!.version)
        val expected = listOf(
            Triple(BuiltinModelCatalog.ASSOCIATION_BASE_FILE, 3028480L,
                "99a6e866c9d815929e8ca723ddd1450c6064d39c1869e96a1da89d407b0ac22f"),
            Triple(BuiltinModelCatalog.ASSOCIATION_COMPLETIONS_FILE, 267112L,
                "2f1f26c8f9510b767d29c3f482b7bb9c57f413e779d27e06acc9a9bd0514d8c7"),
            Triple(BuiltinModelCatalog.ASSOCIATION_WORDS_FILE, 1438929L,
                "fc844051cac0e1a6d4ad47c16d6f4ce3ea8a0574c478f76aa7005f7453413110"),
            Triple(BuiltinModelCatalog.ASSOCIATION_TWO_WORDS_FILE, 4257356L,
                "2457807436a52691b67e0d06eedae31f583f4e7ea44c15b0b6e0a6a26c31f3d2"),
        )
        assertEquals(expected.map { it.first }, model.files.map { it.name })
        assertEquals(8991877L, model.files.sumOf { it.sizeBytes })
        for ((file, want) in model.files.zip(expected)) {
            assertEquals(want.second, file.sizeBytes)
            assertEquals(want.third, file.sha256)
            assertTrue(file.downloadUrl.endsWith("/v2/" + file.name))
            // jsDelivr 其余三个域名加 raw（主地址是 cdn 域名），共五条线路。
            assertEquals(4, file.mirrors.size)
            assertTrue(file.mirrors.all { it.endsWith("/v2/" + file.name) })
        }
        assertEquals(AssociationPack.fileNames, model.files.map { it.name })
        // 下载/删除后引擎重载自动生效，文案不许再说收起键盘/重启才生效。
        assertTrue("自动生效" in model.description)
        assertTrue("下次打开键盘" !in model.description)
    }
}
