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

    /** 够切下面几个词的片段集合（真词表 5000 片段，汉字是「▁字」、英文靠 DP 切）。 */
    private val pieces = setOf(
        "▁烟", "▁绯", "▁刻", "▁晴", "▁", "W", "i", "-", "F",
        "▁G", "it", "H", "u", "b", "▁A", "p", "le", "▁S", "to", "re",
    )

    @Test fun transducerHotwords_spaceSeparatedCharsWithScore() {
        val text = VoiceWords.transducerHotwords(
            listOf(VoiceWords.Word("烟绯", true), VoiceWords.Word("刻晴", false)), pieces)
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
            VoiceWords.Word("Apple Store", true),
            VoiceWords.Word("Wi-Fi", true)), pieces)
        assertEquals("烟 绯 :2.0\nGitHub :2.0\nApple Store :2.0\nWi-Fi :2.0", text)
    }

    @Test fun transducerHotwords_digitWordSkipped_batchSurvives() {
        // 带数字的词（iPhone 15、MP3）编不进热词，只跳过它自己；
        // 同批 GitHub、Wi-Fi、中文词照常——以前一个带数字整批被 sherpa 丢掉。
        val text = VoiceWords.transducerHotwords(listOf(
            VoiceWords.Word("iPhone 15", true), VoiceWords.Word("GitHub", true),
            VoiceWords.Word("MP3", true), VoiceWords.Word("Wi-Fi", true),
            VoiceWords.Word("烟绯", true)), pieces)
        assertEquals("GitHub :2.0\nWi-Fi :2.0\n烟 绯 :2.0", text)
        // 全是带数字的：空串，调用方按无热词走贪心。
        assertEquals("", VoiceWords.transducerHotwords(
            listOf(VoiceWords.Word("iPhone 15", true)), pieces))
        // 没片段集合（词表没导出）：空串。
        assertEquals("", VoiceWords.transducerHotwords(
            listOf(VoiceWords.Word("GitHub", true)), emptySet()))
    }

    @Test fun transducerHotwords_rareHanziSkipped_batchSurvives() {
        // 生僻字词表里没有「▁龘」片段，只跳过该词，其余照常。
        val text = VoiceWords.transducerHotwords(listOf(
            VoiceWords.Word("龘龘", true), VoiceWords.Word("烟绯", true),
            VoiceWords.Word("GitHub", true)), pieces)
        assertEquals("烟 绯 :2.0\nGitHub :2.0", text)
        assertEquals(false, VoiceWords.encodable("龘龘", pieces))
        assertEquals(true, VoiceWords.encodable("烟绯", pieces))
        assertEquals(true, VoiceWords.encodable("GitHub", pieces))
        assertEquals(false, VoiceWords.encodable("iPhone 15", pieces))
    }

    @Test fun hotwordHint_rareHanziDigitEmptyPieces() {
        // 生僻字编不进：提示；常用词不提示；带数字走数字文案；词表空不误标全部。
        assertEquals(VoiceWords.HotwordHint.UNENCODABLE, VoiceWords.hotwordHint("龘龘", pieces))
        assertEquals(VoiceWords.HotwordHint.NONE, VoiceWords.hotwordHint("烟绯", pieces))
        assertEquals(VoiceWords.HotwordHint.NONE, VoiceWords.hotwordHint("GitHub", pieces))
        assertEquals(VoiceWords.HotwordHint.DIGIT, VoiceWords.hotwordHint("iPhone 15", pieces))
        assertEquals(VoiceWords.HotwordHint.NONE, VoiceWords.hotwordHint("龘龘", emptySet()))
        assertEquals(VoiceWords.HotwordHint.UNSUPPORTED, VoiceWords.hotwordHint("阿", pieces))
        // 只用 SenseVoice：汉字生僻词不误标；英文编不进、带数字照常提示。
        assertEquals(VoiceWords.HotwordHint.NONE,
            VoiceWords.hotwordHint("龘龘", pieces, senseVoiceOnly = true))
        assertEquals(VoiceWords.HotwordHint.DIGIT,
            VoiceWords.hotwordHint("iPhone 15", pieces, senseVoiceOnly = true))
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
