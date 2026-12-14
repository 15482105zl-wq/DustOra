package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Test

/** 口水词去除：正常/激进两档的孤立规则、自定义词、删后标点收拾、不该删的反例。 */
class VoiceFillerWordsTest {
    private fun normal(text: String, custom: List<String> = emptyList()) =
        VoiceFillerWords.remove(text, VoiceFillerMode.NORMAL, custom)
    private fun aggressive(text: String, custom: List<String> = emptyList()) =
        VoiceFillerWords.remove(text, VoiceFillerMode.AGGRESSIVE, custom)

    @Test fun `正常模式删句首逗号后句末孤立的嗯呃额`() {
        assertEquals("我去买菜", normal("嗯，我去买菜"))
        assertEquals("我去，买菜", normal("我去，呃，买菜"))
        assertEquals("好。", normal("好，嗯。"))
        assertEquals("好", normal("好，额"))
        assertEquals("我去买菜", normal("嗯嗯，我去买菜"))
        assertEquals("好。我们走", normal("好。嗯。我们走"))
    }

    @Test fun `正常模式不删那个然后就是`() {
        assertEquals("那个，我去买菜", normal("那个，我去买菜"))
        assertEquals("然后，我们去吃饭", normal("然后，我们去吃饭"))
        assertEquals("就是，我去买菜", normal("就是，我去买菜"))
    }

    @Test fun `激进模式删孤立的那个然后就是对吧你知道吧`() {
        assertEquals("我去买菜", aggressive("那个，我去买菜"))
        assertEquals("我们去吃饭", aggressive("然后，我们去吃饭"))
        assertEquals("我去，买菜", aggressive("我去，那个，买菜"))
        assertEquals("好", aggressive("好，对吧"))
        assertEquals("我去买菜", aggressive("你知道吧，我去买菜"))
        assertEquals("我去買菜", aggressive("那個，我去買菜"))
    }

    @Test fun `句中连接词不删`() {
        // 反例：然后/那个挨着汉字是正常句子成分，两种模式都不动。
        assertEquals("然后我们去吃饭", aggressive("然后我们去吃饭"))
        assertEquals("然后我们去吃饭", normal("然后我们去吃饭"))
        assertEquals("我去那个地方", aggressive("我去那个地方"))
        assertEquals("我们然后去吃饭", aggressive("我们然后去吃饭"))
        assertEquals("我们去吃饭，然后回家", aggressive("我们去吃饭，然后回家"))
        assertEquals("这就是我想要的", aggressive("这就是我想要的"))
        assertEquals("金额不对", normal("金额不对"))
        assertEquals("我嗯了一声", normal("我嗯了一声"))
    }

    @Test fun `自定义口水词按所选模式的孤立规则删`() {
        assertEquals("我去买菜", normal("那个，我去买菜", listOf("那个")))
        assertEquals("我去那个地方", normal("我去那个地方", listOf("那个")))
        assertEquals("我去买菜", aggressive("反正，我去买菜", listOf("反正")))
        assertEquals("反正我去买菜", aggressive("反正我去买菜", listOf("反正")))
    }

    @Test fun `非中文不处理`() {
        assertEquals("um, hello there", aggressive("um, hello there"))
        assertEquals("well, then we go", aggressive("well, then we go"))
    }

    @Test fun `删词后标点和空格收拾干净`() {
        assertEquals("我去买菜", normal("嗯，呃，我去买菜"))
        assertEquals("好。我们走", aggressive("好。然后。我们走"))
        assertEquals("我去买菜。", aggressive("我去买菜，然后。"))
        assertEquals("我去 买菜", aggressive("我去 嗯 买菜"))
        // 句中靠停顿空格孤立的，正常模式不删、激进模式删。
        assertEquals("我去 嗯 买菜", normal("我去 嗯 买菜"))
    }

    @Test fun `没有口水词原样返回`() {
        assertEquals("今天天气不错，我们去公园。", aggressive("今天天气不错，我们去公园。"))
        assertEquals("", normal(""))
    }

    @Test fun `整句只有口水词原样保留`() {
        // 删完只剩标点或空时不吞整句（2026-12-14 Cloud 检查）。
        assertEquals("嗯", normal("嗯"))
        assertEquals("嗯嗯。", normal("嗯嗯。"))
        assertEquals("额", normal("额"))
        assertEquals("就是。", aggressive("就是。"))
        assertEquals("对吧？", aggressive("对吧？"))
        assertEquals("好的", normal("嗯，好的"))
    }

    @Test fun `只整理删除处 别处标点串不动`() {
        // 删除点左右标点只留一个（句末优先），但别处的「？！」「...」是原有语气，不动。
        assertEquals("真的吗？！好", aggressive("真的吗？！嗯，好"))
        assertEquals("好...我去", normal("好...嗯，我去"))
        assertEquals("好。我们走", normal("好。嗯。我们走"))
        assertEquals("好！！我们走", normal("好！！嗯，我们走"))
        assertEquals("好。。。我们走", normal("好。。。嗯，我们走"))
    }

    @Test fun `自定义词表按行拆`() {
        assertEquals(listOf("反正", "怎么说呢"), VoiceFillerWords.parseCustom("反正\n\n 怎么说呢 \n反正"))
    }
}
