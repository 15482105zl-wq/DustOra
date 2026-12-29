package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 简版键盘：双拼、五笔、注音等不能显示成全键，点当前项不能换成 rime_ice。 */
class SimpleKeyboardChoiceTest {
    @Test fun `the three simple choices show their own names`() {
        assertEquals("九键", simpleKeyboardLabel("t9_pinyin", "中文九键"))
        assertEquals("全键", simpleKeyboardLabel("rime_ice", "中文26键"))
        assertEquals("手写", simpleKeyboardLabel("handwriting", null))
    }

    @Test fun `double pinyin wubi and zhuyin show their own names, never full keyboard`() {
        assertEquals("小鹤双拼", simpleKeyboardLabel("double_pinyin_flypy", "小鹤双拼"))
        assertEquals("五笔86", simpleKeyboardLabel("wubi86", "五笔86"))
        assertEquals("五笔98", simpleKeyboardLabel("wubi98", "五笔98"))
        assertEquals("注音", simpleKeyboardLabel("cyime_zhuyin", "注音"))
        assertEquals("中文14键", simpleKeyboardLabel("pinyin_14jian", "中文14键"))
        // 名字读不到时显示 id，也不冒充全键。
        assertEquals("double_pinyin_mspy", simpleKeyboardLabel("double_pinyin_mspy", null))
        assertEquals("wubi86", simpleKeyboardLabel("wubi86", ""))
    }

    @Test fun `current non-simple schema is its own selected option`() {
        val options = simpleKeyboardOptions("double_pinyin_flypy", "小鹤双拼")
        assertEquals("double_pinyin_flypy" to "小鹤双拼", options.first())
        assertEquals(
            listOf("double_pinyin_flypy", "t9_pinyin", "rime_ice", "handwriting"),
            options.map { it.first },
        )
        // 真在用三个选项之一时不多加一项。
        assertEquals(SIMPLE_KEYBOARD_OPTIONS, simpleKeyboardOptions("rime_ice", "中文26键"))
        assertEquals(SIMPLE_KEYBOARD_OPTIONS, simpleKeyboardOptions("t9_pinyin", "中文九键"))
    }

    @Test fun `tapping the current item never switches to rime_ice`() {
        assertNull(simpleKeyboardPick("double_pinyin_flypy", "double_pinyin_flypy"))
        assertNull(simpleKeyboardPick("wubi86", "wubi86"))
        assertNull(simpleKeyboardPick("cyime_zhuyin", "cyime_zhuyin"))
        assertNull(simpleKeyboardPick("rime_ice", "rime_ice"))
        assertNull(simpleKeyboardPick("t9_pinyin", "t9_pinyin"))
        // 点别的才是真的换，包括从双拼主动换到全键。
        assertEquals("rime_ice", simpleKeyboardPick("double_pinyin_flypy", "rime_ice"))
        assertEquals("t9_pinyin", simpleKeyboardPick("wubi86", "t9_pinyin"))
        assertEquals("handwriting", simpleKeyboardPick("rime_ice", "handwriting"))
    }
}
