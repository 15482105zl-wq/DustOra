package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTextTidyTest {
    @Test fun removesFillersAndAddsPeriod() {
        assertEquals("我明天去公司开会。", VoiceTextTidy.tidy("嗯，我明天去公司开会"))
    }
    @Test fun foldsRepeatedWordsButKeepsReduplication() {
        assertEquals("今天去看看电影。", VoiceTextTidy.tidy("今天今天去看看电影"))
    }
    @Test fun convertsLongDigitRunsOnly() {
        assertEquals("电话是13800138000。", VoiceTextTidy.tidy("电话是一三八零零一三八零零零"))
        assertEquals("买两个苹果。", VoiceTextTidy.tidy("买两个苹果"))
    }
    @Test fun questionGetsQuestionMark() {
        assertEquals("你明天有空吗？", VoiceTextTidy.tidy("你明天有空吗"))
    }
    @Test fun unsureKeepsOriginal() {
        assertEquals("好", VoiceTextTidy.tidy("好"))
        assertEquals("已经有标点了。", VoiceTextTidy.tidy("已经有标点了。"))
    }
}
