package com.kingzcheung.xime.service

import com.kingzcheung.xime.speech.VoiceTextTidy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 「语音纠错」：用户列的错词上屏前换成正词，一次替换，不连锁。 */
class VoiceCorrectionsTest {
    private fun fix(rules: String, text: String) = VoiceCorrections.parse(rules).apply(text)

    @Test fun replacesListedWords() {
        val rules = "南崩 难绷\n塞伯朋克 赛博朋克"
        assertEquals("这也太难绷了，赛博朋克。", fix(rules, "这也太南崩了，塞伯朋克。"))
        assertEquals("难绷难绷", fix(rules, "南崩南崩"))
        assertEquals("没有错词", fix(rules, "没有错词"))
    }

    @Test fun separators() {
        assertEquals("南崩" to "难绷", VoiceCorrections.parseLine("  南崩   难绷 "))
        assertEquals("南崩" to "难绷", VoiceCorrections.parseLine("南崩=难绷"))
        assertEquals("南崩" to "难绷", VoiceCorrections.parseLine("南崩 → 难绷"))
        assertEquals("南崩" to "难绷", VoiceCorrections.parseLine("南崩->难绷"))
        assertEquals("南崩" to "难绷", VoiceCorrections.parseLine("南崩\t难绷"))
        assertEquals("cyber punk" to "Cyberpunk", VoiceCorrections.parseLine("cyber punk = Cyberpunk"))
        assertNull(VoiceCorrections.parseLine(""))
        assertNull(VoiceCorrections.parseLine("南崩"))
        assertNull(VoiceCorrections.parseLine("难绷 难绷"))
        assertEquals(2, VoiceCorrections.parse("南崩 难绷\n\n只有一个词\n塞伯朋克 赛博朋克\n").size)
    }

    @Test fun longestFirstAndNoChain() {
        assertEquals("赛博朋克", fix("塞伯 赛博\n塞伯朋克 赛博朋克", "塞伯朋克"))
        // 甲→乙、乙→丙：换上去的乙不再被换成丙。
        assertEquals("乙", fix("甲 乙\n乙 丙", "甲"))
        assertEquals("乙丙", fix("甲 乙\n乙 丙", "甲乙"))
        // 正词里含错词也不会越换越长。
        assertEquals("他们", fix("他 他们", "他"))
    }

    @Test fun laterLineWins() = assertEquals("难绷", fix("南崩 南蹦\n南崩 难绷", "南崩"))

    @Test fun englishWholeWordsIgnoringCase() {
        val rules = "cat = Kat\nwifi = Wi-Fi"
        assertEquals("Kat category Kat", fix(rules, "cat category Cat"))
        assertEquals("连上Wi-Fi了", fix(rules, "连上WiFi了"))
        assertEquals("wifis", fix(rules, "wifis"))
    }

    // 中文没有词边界：错词出现在更长的词里也会换，词表要写得够长。
    @Test fun chineseMatchesInsideLongerText() = assertEquals("云难绷塌", fix("南崩 难绷", "云南崩塌"))

    @Test fun flexibleSpaceHyphenMatching() {
        val rules = "git hub → GitHub\nwi-fi → WiFi"
        assertEquals("use GitHub now", fix(rules, "use git hub now"))
        assertEquals("use GitHub now", fix(rules, "use GitHub now"))
        assertEquals("use GitHub now", fix(rules, "use git-hub now"))
        assertEquals("连上WiFi了", fix(rules, "连上wifi了"))
        assertEquals("连上WiFi了", fix(rules, "连上wi fi了"))
        // 整词边界：前后接着字母不换，连字符接着字母也不换。
        assertEquals("xgithub", fix(rules, "xgithub"))
        assertEquals("githubx", fix(rules, "githubx"))
        assertEquals("git-hub-x", fix(rules, "git-hub-x"))
        // 不跨标点。
        assertEquals("git.hub", fix(rules, "git.hub"))
        assertEquals("git, hub", fix(rules, "git, hub"))
    }

    @Test fun flexibleOnlyForSpaceHyphenLatinAtLeastFourLetters() {
        // 错词没空格连字符：不忽略，app le 不换。
        assertEquals("app le", fix("apple → Apple", "app le"))
        // 字母不到 4 个：不忽略。
        assertEquals("abc", fix("a bc → Abc", "abc"))
        // 中文带空格不走这条。
        assertEquals("南崩", fix("南 崩 → 难绷", "南崩"))
    }

    @Test fun emptyListLeavesTextAlone() {
        assertEquals("南崩", fix("", "南崩"))
        assertEquals(0, VoiceCorrections.of("").size)
    }

    @Test fun cacheFollowsTheText() {
        assertEquals("难绷", VoiceCorrections.of("南崩 难绷").apply("南崩"))
        assertEquals("南蹦", VoiceCorrections.of("南崩 南蹦").apply("南崩"))
    }

    // 带空格的错词和正词用箭头分开，整条照样替换，英文词间空格不吞。
    @Test fun arrowRuleWithSpacesOnBothSides() {
        assertEquals("apple store" to "Apple Store",
            VoiceCorrections.parseLine("apple store → Apple Store"))
        assertEquals("go Apple Store now",
            fix("apple store → Apple Store", "go apple store now"))
    }

    // 纠错在定稿上屏前贴行（整句一次替换），之后智能整理只整理纠错后的文字，
    // 不把正词改回去，整理结果也不再过一遍纠错连锁。
    @Test fun correctedFinalThenTidyKeepsCorrection() {
        val final = fix("南崩 难绷\n难绷 难崩", "嗯，这也太南崩了")
        assertEquals("嗯，这也太难绷了", final)
        assertEquals("这也太难绷了。", VoiceTextTidy.tidy(final))
    }

    // 预览只说到一半时不动，说完整了再换，和定稿一致。
    @Test fun partialThenFinal() {
        val c = VoiceCorrections.parse("南崩 难绷")
        assertEquals("太南", c.apply("太南"))
        assertEquals("太难绷", c.apply("太南崩"))
    }

    // 2.0.52：排版在纠错之前，排版后的英文整词、忽略空格连字符照常匹配。
    @Test fun correctionsAfterLayout() {
        val rules = "chat gpt = ChatGPT\nwifi = Wi-Fi"
        assertEquals("我用 ChatGPT 写", fix(rules, formatVoiceLayout("我用chatgpt写")))
        assertEquals("连上 Wi-Fi 了", fix(rules, formatVoiceLayout("连上wifi了")))
        assertEquals("用 ChatGPT", fix("chaGPT = ChatGPT", formatVoiceLayout("用chaGPT")))
    }

    // 2.0.53：错词汉字英文连写，排版补空格后靠自动登记的带空格变体照常生效。
    @Test fun correctionsHanLatinVariant() {
        val rules = "发个ppt = 发个PPT"
        assertEquals("发个 PPT", fix(rules, formatVoiceLayout("发个ppt")))
        // 用户自己写的带空格条目优先，变体不抢（大小写不同也算同名）。
        val userFirst = "发个ppt = 发个PPT\n发个 PPT = 发个幻灯片"
        assertEquals("发个幻灯片", fix(userFirst, formatVoiceLayout("发个ppt")))
        // 变体不计入条数。
        assertEquals(1, VoiceCorrections.parse(rules).size)
        assertEquals(2, VoiceCorrections.parse(userFirst).size)
    }
}
