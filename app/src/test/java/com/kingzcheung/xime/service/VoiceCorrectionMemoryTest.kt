package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 语音纠错自动记忆：上屏后把一个词改成另一个词才提示记住，整句重写、纯增删、改标点都不提示。 */
class VoiceCorrectionMemoryTest {
    private fun detect(before: String, after: String, committed: Int) =
        VoiceCorrectionMemory.detectWordReplacement(before, after, committed)

    @Test fun oneWordReplacedInsideCommitted() {
        // 刚上屏「这也太南崩了」，用户把南崩改成难绷。
        assertEquals("南崩" to "难绷", detect("这也太南崩了", "这也太难绷了", committed = 6))
        // 前面有旧字，只改刚上屏那段里的词。
        assertEquals("塞伯" to "赛博", detect("你好，这也太塞伯朋克了", "你好，这也太赛博朋克了", committed = 9))
        // 词长变了也算一个词换一个词。
        assertEquals("南崩" to "难绷啊", detect("太南崩了", "太难绷啊了", committed = 4))
        // 英文词改对大小写/拼写。
        assertEquals("cyberpunk" to "Cyberpunk", detect("play cyberpunk now", "play Cyberpunk now", committed = 13))
    }

    @Test fun singleCharChangeNoPrompt() {
        // 只改一个字不提示，记下来会误伤所有带这个字的词。
        assertNull(detect("太南崩了", "太难崩了", committed = 4))
    }

    @Test fun noChangeNoPrompt() {
        assertNull(detect("这也太南崩了", "这也太南崩了", committed = 6))
    }

    @Test fun pureInsertOrDeleteNoPrompt() {
        // 接着打字（纯增）不提示。
        assertNull(detect("这也太南崩了", "这也太南崩了啊", committed = 6))
        // 只删字（还没打新词）不提示，等他打完再比。
        assertNull(detect("这也太南崩了", "这也太了", committed = 6))
    }

    @Test fun rewriteOrLongSpanNoPrompt() {
        // 整句重写：差异太长。
        assertNull(detect("今天天气真不错我们去公园玩吧", "明天要下雨还是在家休息好了", committed = 14))
        // 一个「词」超过上限不当词记。
        assertNull(detect("一二三四五六七八九", "甲乙丙丁戊己庚辛壬", committed = 9))
    }

    @Test fun punctuationOnlyNoPrompt() {
        // 只改标点不提示。
        assertNull(detect("你好。", "你好！", committed = 3))
        // 改动里带标点（连标点一起换掉）不提示，宁可漏记。
        assertNull(detect("太南崩了。", "太难绷了！", committed = 5))
        // 加空格不提示。
        assertNull(detect("你好世界", "你好 世界", committed = 4))
    }

    @Test fun editingOlderTextNoPrompt() {
        // 改的是上屏之前就有的旧字（差异落在刚上屏那段之外）。
        assertNull(detect("南崩，这也太难绷了", "难绷，这也太难绷了", committed = 7))
        // 新旧连在一起改，跨出刚上屏那段，不提示。
        assertNull(detect("旧字南崩了", "新字难绷了", committed = 3))
    }

    @Test fun englishPhraseWithSpacesDetected() {
        // 带空格的英文短语改对大小写也提示记住（空格规则，存的时候用箭头分开）。
        assertEquals("apple store" to "Apple Store",
            detect("go apple store now", "go Apple Store now", committed = 18))
        // 中文里加空格仍不提示，宁可漏记。
        assertNull(detect("你好世界", "你好 世界", committed = 4))
    }

    @Test fun appendRuleWithSpacesUsesArrow() {
        // parseLine 支持 → 分隔：错词或正词带空格时写箭头，读回来还是原来那一对。
        val stored = VoiceCorrectionMemory.appendRule("", "apple store", "Apple Store")
        assertEquals("apple store → Apple Store", stored)
        assertEquals("apple store" to "Apple Store", VoiceCorrections.parseLine(stored))
        assertEquals("Apple Store",
            VoiceCorrections.parse(stored).apply("apple store"))
        // 同错词的旧行（空格写法）也要被新箭头行覆盖掉，不留两条。
        assertEquals("apple store → Apple Store",
            VoiceCorrectionMemory.appendRule("apple store 苹果商店", "apple store", "Apple Store"))
    }

    @Test fun appendRuleReplacesSameWrongWord() {
        assertEquals("南崩 难绷", VoiceCorrectionMemory.appendRule("", "南崩", "难绷"))
        assertEquals("塞伯 赛博\n南崩 难绷",
            VoiceCorrectionMemory.appendRule("塞伯 赛博", "南崩", "难绷"))
        // 同一个错词记过旧的，新记的覆盖，旧行删掉不留两条。
        assertEquals("塞伯 赛博\n南崩 难绷",
            VoiceCorrectionMemory.appendRule("南崩 南蹦\n塞伯 赛博", "南崩", "难绷"))
        // 词表末尾的空行不带进新文本。
        assertEquals("塞伯 赛博\n南崩 难绷",
            VoiceCorrectionMemory.appendRule("塞伯 赛博\n\n", "南崩", "难绷"))
    }

    @Test fun appendRuleDoesNotDeleteLongerPhraseWithSameHead() {
        // 已有「apple store → Apple Store」时记 apple→Apple：前者保留，不能误删。
        assertEquals("apple store → Apple Store\napple Apple",
            VoiceCorrectionMemory.appendRule("apple store → Apple Store", "apple", "Apple"))
        // 带空格错词的旧空格写法（无分隔符）仍被新条目覆盖。
        assertEquals("apple store → Apple Store",
            VoiceCorrectionMemory.appendRule("apple store 苹果商店", "apple store", "Apple Store"))
        // 有分隔符的行不走空格兜底：记 apple store 时「apple storex → 某店」保留。
        assertEquals("apple storex → 某店\napple store → Apple Store",
            VoiceCorrectionMemory.appendRule("apple storex → 某店", "apple store", "Apple Store"))
    }

    @Test fun appendRuleLatinWrongCaseInsensitive() {
        // 纯拉丁错词判重不分大小写：旧的大小写写法被删，新记的一定生效。
        assertEquals("apple store → Apple Store",
            VoiceCorrectionMemory.appendRule("Apple Store → 苹果店", "apple store", "Apple Store"))
        assertEquals("apple Apple",
            VoiceCorrectionMemory.appendRule("APPLE 苹果", "apple", "Apple"))
        assertEquals("Apple Store",
            VoiceCorrections.parse(
                VoiceCorrectionMemory.appendRule("APPLE STORE → 苹果店", "apple store", "Apple Store"))
                .apply("apple store"))
        // 中文错词仍原样判重，不误删别的词。
        assertEquals("南崩 难绷\n塞伯 赛博",
            VoiceCorrectionMemory.appendRule("南崩 难绷", "塞伯", "赛博"))
    }

    @Test fun latinJoinSplitAndLetterFixDetected() {
        // 并词：Git Hub→GitHub（纯删空格）。
        assertEquals("Git Hub" to "GitHub",
            detect("use Git Hub now", "use GitHub now", committed = 15))
        // 拆词：GitHub→Git Hub（纯加空格）。
        assertEquals("GitHub" to "Git Hub",
            detect("use GitHub now", "use Git Hub now", committed = 14))
        // 多段英文并成一个词：chat G B D→ChatGPT。
        assertEquals("chat G B D" to "ChatGPT",
            detect("use chat G B D now", "use ChatGPT now", committed = 18))
        // apple store→Apple Store 照常。
        assertEquals("apple store" to "Apple Store",
            detect("go apple store now", "go Apple Store now", committed = 18))
        // 词内补字母：Gogle→Google；词内删字母：Gooogle→Google。
        assertEquals("Gogle" to "Google",
            detect("open Gogle now", "open Google now", committed = 14))
        assertEquals("Gooogle" to "Google",
            detect("open Gooogle now", "open Google now", committed = 16))
    }

    @Test fun wholeWordAppendOrDeleteNoPrompt() {
        // 整词纯追加：接着打下一句/加一个词不提示。
        assertNull(detect("play cat", "play cat dog", committed = 8))
        assertNull(detect("这也太南崩了", "这也太南崩了我们走吧", committed = 6))
        // 词尾加字母（接着打这个词）不提示。
        assertNull(detect("play cat now", "play cats now", committed = 12))
        assertNull(detect("play cyber now", "play cyberpunk now", committed = 14))
        // 整词纯删除不提示。
        assertNull(detect("play cat dog", "play dog", committed = 12))
        assertNull(detect("play cats now", "play cat now", committed = 13))
    }

    @Test fun appendingNextSentenceDoesNotInflateDiff() {
        // 改完词接着打下一句（中间没停顿）：差异只算改的那个词。
        assertEquals("南崩" to "难绷",
            detect("这也太南崩了", "这也太难绷了我们走吧", committed = 6))
        assertEquals("Gogle" to "Google",
            detect("open Gogle", "open Google and search", committed = 10))
        assertEquals("Git Hub" to "GitHub",
            detect("use Git Hub", "use GitHub please", committed = 11))
    }

    @Test fun lengthLimitPerSide() {
        // 八方→Bluetooth：中文侧 2 字、英文侧 9 字，逐侧判断可记。
        assertEquals("八方" to "Bluetooth",
            detect("打开八方", "打开Bluetooth", committed = 4))
        // 中文侧超 8 字不记，哪怕另一侧是英文。
        assertNull(detect("一二三四五六七八九", "Bluetooth", committed = 9))
        // 英文侧超 24 不记。
        assertNull(detect("八方", "abcdefghijklmnopqrstuvwxyz", committed = 2))
        // 中英混排侧按中文上限 8。
        assertNull(detect("八方", "蓝牙Bluetooth啊", committed = 2))
    }

    @Test fun debounceWaitsForPauseAndSkipsComposing() {
        val debounce = VoiceCorrectionDebounce()
        // 改词后没停顿够 1.5 秒不判断；接着打字重置计时，拿最终文字判断。
        assertEquals(true, debounce.onEdit(0L, "这也太难绷了", composing = false))
        assertNull(debounce.poll(1_000L))
        assertEquals(true, debounce.onEdit(1_000L, "这也太难绷了我们走吧", composing = false))
        assertNull(debounce.poll(2_499L))
        assertEquals("这也太难绷了我们走吧", debounce.poll(2_500L))
        // 取走即清空，不重复判断。
        assertNull(debounce.poll(9_999L))
        // 组词中不判断：取消待判断，组词结束后的变化重新计时。
        assertEquals(true, debounce.onEdit(0L, "太难", composing = false))
        assertEquals(false, debounce.onEdit(500L, "太难绷", composing = true))
        assertNull(debounce.poll(9_999L))
        assertEquals(true, debounce.onEdit(600L, "太难绷了", composing = false))
        assertEquals("太难绷了", debounce.poll(2_100L))
    }

    @Test fun autoRemember_timeoutCounts_dismissDoesNot() {
        var counts = ""
        // 第一次只弹提示，不自动写。
        assertEquals(false, VoiceCorrectionAutoRemember.shouldAutoWrite(counts, "git hub", "GitHub", true))
        // 明确关闭是拒绝：以后不计数、不自动写。
        val rejected = VoiceCorrectionAutoRemember.onDismiss(counts, "git hub", "GitHub")
        assertEquals(true, VoiceCorrectionAutoRemember.isRejected(rejected, "Git Hub", "GitHub"))
        assertEquals(rejected, VoiceCorrectionAutoRemember.onTimeout(rejected, "git hub", "GitHub"))
        assertEquals(false, VoiceCorrectionAutoRemember.shouldAutoWrite(rejected, "git hub", "GitHub", true))
        // 超时计数一次，第二次总开关开着自动写。
        counts = VoiceCorrectionAutoRemember.onTimeout(counts, "git hub", "GitHub")
        assertEquals(1, VoiceCorrectionAutoRemember.countOf(counts, "Git Hub", "GitHub"))
        assertEquals(true, VoiceCorrectionAutoRemember.shouldAutoWrite(counts, "git hub", "GitHub", true))
        // 总开关关着不自动写，只弹；再超时也不攒过头。
        assertEquals(false, VoiceCorrectionAutoRemember.shouldAutoWrite(counts, "git hub", "GitHub", false))
        counts = VoiceCorrectionAutoRemember.onTimeout(counts, "git hub", "GitHub")
        assertEquals(1, VoiceCorrectionAutoRemember.countOf(counts, "git hub", "GitHub"))
        // 记完/撤销后清零。
        counts = VoiceCorrectionAutoRemember.clear(counts, "git hub", "GitHub")
        assertEquals(0, VoiceCorrectionAutoRemember.countOf(counts, "git hub", "GitHub"))
    }

    @Test fun autoRemember_manualDeleteClearsCount() {
        var counts = VoiceCorrectionAutoRemember.onTimeout("", "南崩", "难绷")
        counts = VoiceCorrectionAutoRemember.onTimeout(counts, "塞伯", "赛博")
        // 手动删掉南崩那条：它的计数清零，另一条不动。
        val after = VoiceCorrectionAutoRemember.onManualRulesEdit(
            counts, "南崩 难绷\n塞伯 赛博", "塞伯 赛博")
        assertEquals(0, VoiceCorrectionAutoRemember.countOf(after, "南崩", "难绷"))
        assertEquals(1, VoiceCorrectionAutoRemember.countOf(after, "塞伯", "赛博"))
        // 没删任何一条：计数不动。
        assertEquals(counts, VoiceCorrectionAutoRemember.onManualRulesEdit(
            counts, "南崩 难绷", "南崩 难绷\n新词 正词"))
    }
}
