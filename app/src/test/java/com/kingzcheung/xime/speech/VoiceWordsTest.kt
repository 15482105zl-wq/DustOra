package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceWordsTest {
    /** 只认得「我们」「其中」「原神」三个词的词组模型。 */
    private val model = object : WordLanguageModel {
        val words = listOf("我们" to -5.6, "其中" to -10.4, "原神" to -13.2)
        override fun id(text: String) = words.indexOfFirst { it.first == text }
        override fun unigram(id: Int) = words[id].second
        override fun bigram(history: Int, word: Int) = 0.0
        override fun trigram(history2: Int, history: Int, word: Int) = 0.0
    }

    @Test fun commonWordsAndNonHanzi_areLeftOut_userWordsFirst() {
        val got = VoiceWords.select(
            sequenceOf("我们", "烟绯", "原神", "其中", "a卡", "丹", "七个字的长词啊", "丹恒"),
            sequenceOf("丹恒", "刻晴", "其中"), model)
        assertEquals(listOf("烟绯" to true, "原神" to true, "丹恒" to true, "刻晴" to false), got.map { it.text to it.user })
    }

    @Test fun withoutModel_onlyShapeAndLimitsApply() {
        val user = (0 until VoiceWords.MAX_USER + 5).map { "词" + ('一' + it % 20) + ('甲' + it / 20) }.asSequence()
        val got = VoiceWords.select(user + sequenceOf("我们"), emptySequence(), null)
        assertEquals(VoiceWords.MAX_USER, got.size)
        assertTrue(got.all { it.user })
    }

    @Test fun transducerHotwords_spaceSeparatedCharsWithScore() {
        val text = VoiceWords.transducerHotwords(listOf(VoiceWords.Word("烟绯", true), VoiceWords.Word("刻晴", false)))
        assertEquals("烟 绯 :2.0\n刻 晴 :1.5", text)
    }

    @Test fun learnedWords_recentFirst_needTwoCommits() {
        val rows = sequenceOf(
            "# Rime user dictionary",
            "yan fei\t烟绯\tc=5 d=1.2 t=300",
            "ke qing\t刻晴\tc=2 d=1 t=900",
            "wo men\t我们\tc=40 d=3 t=900",
            "dan heng\t丹恒\tc=1 d=1 t=1000",
            "a\t啊\tc=9 d=1 t=1000",
            "ni hao shi jie a\t你好世界啊啊啊\tc=3 d=1 t=1000",
            "yan fei\t烟绯\tc=-1 d=0 t=100",
        )
        assertEquals(listOf("我们", "刻晴", "烟绯"), VoiceWords.learnedWords(rows))
    }

    @Test fun cellWords_skipHeader_sortByWeight() {
        val lines = sequenceOf("# 注释", "---", "name: x", "...", "安柏\tan bo\t600", "可莉\tke li\t3750", "Q版\tq ban\t9999", "", "迪卢克\tdi lu ke")
        assertEquals(listOf("可莉", "安柏", "迪卢克"), VoiceWords.cellWords(lines))
        assertEquals(listOf("可莉"), VoiceWords.cellWords(sequenceOf("可莉\tke li\t1")))
    }

    @Test fun manualWords_firstAndEligibleOnly() {
        val got = VoiceWords.select(sequenceOf("烟绯"), emptySequence(), null,
            manual = sequenceOf("Claude", "阿", "一二三四五六七", "刻晴", "刻晴"))
        assertEquals(listOf("Claude", "刻晴", "烟绯"), got.map { it.text })
    }

    @Test fun manualLatin_shape() {
        assertTrue(VoiceWords.manualEligible("GitHub"))
        assertTrue(VoiceWords.manualEligible("Apple Store"))
        assertTrue(VoiceWords.manualEligible("iPhone 15"))
        assertTrue(VoiceWords.manualEligible("Wi-Fi"))
        assertTrue(VoiceWords.manualEligible("A1"))
        assertFalse(VoiceWords.manualEligible("G"))
        assertFalse(VoiceWords.manualEligible("15iPhone"))
        assertFalse(VoiceWords.manualEligible("-GitHub"))
        assertFalse(VoiceWords.manualEligible("GitHub-"))
        assertFalse(VoiceWords.manualEligible("Git  Hub"))
        assertFalse(VoiceWords.manualEligible("Git -Hub"))
        assertFalse(VoiceWords.manualEligible("Git--Hub"))
        assertFalse(VoiceWords.manualEligible("Git_Hub"))
        assertFalse(VoiceWords.manualEligible("GitHubGitHubGitHubGitHubX"))
        // eligible 不放宽：用户词/细胞词库仍只收汉字。
        assertFalse(VoiceWords.eligible("GitHub"))
        assertTrue(VoiceWords.eligible("烟绯"))
    }

    @Test fun manualWords_chineseAndLatinShareCap_caseInsensitiveDedupe() {
        val manual = (0 until 150).map { "词" + ('一' + it % 20) + ('甲' + it / 20) } +
            (0 until 100).map { "Word$it" } + listOf("github", "GitHub")
        val got = VoiceWords.select(emptySequence(), emptySequence(), null, manual.asSequence())
        assertEquals(VoiceWords.MAX_MANUAL, got.size)
        val deduped = VoiceWords.select(emptySequence(), emptySequence(), null,
            manual = sequenceOf("GitHub", "github", "GITHUB"))
        assertEquals(listOf("GitHub"), deduped.map { it.text })
    }

    @Test fun transducerHotwords_latinWholeWordOriginalCase() {
        val text = VoiceWords.transducerHotwords(listOf(
            VoiceWords.Word("烟绯", true), VoiceWords.Word("GitHub", true),
            VoiceWords.Word("Apple Store", true), VoiceWords.Word("iPhone 15", true),
            VoiceWords.Word("Wi-Fi", true)))
        assertEquals("烟 绯 :2.0\nGitHub :2.0\nApple Store :2.0\niPhone 15 :2.0\nWi-Fi :2.0", text)
    }

    @Test fun xasrWordsByLanguage_senseVoiceChineseOnly() {
        val words = listOf(VoiceWords.Word("烟绯", true), VoiceWords.Word("GitHub", true))
        assertEquals(listOf("烟绯"), VoiceWords.forXasr(words, "zh").map { it.text })
        assertEquals(words, VoiceWords.forXasr(words, "auto"))
        assertEquals(listOf("GitHub"), VoiceWords.forXasr(words, "en").map { it.text })
        assertEquals(emptyList<VoiceWords.Word>(), VoiceWords.forXasr(words, "ja"))
        assertEquals(listOf("烟绯"), VoiceWords.chineseOnly(words).map { it.text })
    }
}
