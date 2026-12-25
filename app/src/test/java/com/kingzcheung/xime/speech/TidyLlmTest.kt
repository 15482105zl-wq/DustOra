package com.kingzcheung.xime.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TidyLlmTest {
    @Test fun acceptsGoodTidy() {
        assertEquals("我明天想去一趟银行，把卡办了。",
            TidyLlm.validate("嗯那个我明天想去一趟银行然后然后把那个卡办了", "我明天想去一趟银行，把卡办了。"))
    }
    @Test fun rejectsChangedDigits() {
        assertNull(TidyLlm.validate("电话是13800138000记一下", "电话是13800138001，记一下。"))
    }
    @Test fun rejectsDroppedNegation() {
        assertNull(TidyLlm.validate("我明天不去公司了", "我明天去公司了。"))
    }
    @Test fun rejectsExplanationAndTemplateResidue() {
        assertNull(TidyLlm.validate("嗯我明天去银行办卡", "整理后：我明天去银行办卡。"))
        assertNull(TidyLlm.validate("嗯我明天去银行办卡", "我明天去银行办卡。<|im_end|>"))
    }
    @Test fun rejectsRewrite() {
        assertNull(TidyLlm.validate("嗯那个我明天想去一趟银行办卡", "明天我打算前往银行办理银行卡业务。"))
    }
    @Test fun rejectsPartialNegationDrop() {
        assertNull(TidyLlm.validate("我不去不吃就回家了", "我不去吃就回家了。"))
    }
    @Test fun rejectsChineseNumberChange() {
        assertNull(TidyLlm.validate("我们三点在公司楼下见面", "我们五点在公司楼下见面。"))
    }
    @Test fun acceptsChineseNumberToArabic() {
        assertTrue(TidyLlm.validate("我们三点在公司楼下见面吧", "我们3点在公司楼下见面吧。") != null)
    }
    @Test fun acceptsCollapsedRepeatedNegation() {
        assertTrue(TidyLlm.validate("这个事情不不不行啊", "这个事情不行啊。") != null)
    }
    @Test fun rejectsDigitByDigitYearChange() {
        // 逐字年份按位拼接比对：「二零二六」改「二零三六」必须拦下。
        assertNull(TidyLlm.validate("今年是二零二六年我们一起去旅行", "今年是二零三六年我们一起去旅行。"))
        assertEquals(listOf(2026L), TidyLlm.numbersOf("二零二六年"))
        assertEquals(listOf(2036L), TidyLlm.numbersOf("二零三六年"))
    }
    @Test fun acceptsDigitByDigitYearToArabic() {
        assertTrue(TidyLlm.validate("今年是二零二六年我们一起去旅行", "今年是2026年我们一起去旅行。") != null)
    }
    @Test fun chineseNumberUnitsStillParse() {
        // 带十百千万的正常中文数字不受逐字拼接影响。
        assertEquals(listOf(26L), TidyLlm.numbersOf("二十六"))
        assertEquals(listOf(105L), TidyLlm.numbersOf("一百零五"))
        assertEquals(listOf(2026L), TidyLlm.numbersOf("两千零二十六"))
        assertEquals(listOf(3L), TidyLlm.numbersOf("三点"))
    }
    @Test fun acceptsTypoFixAndPromptAsksForIt() {
        assertTrue(TidyLlm.SYSTEM_PROMPT.contains("错别字"))
        assertEquals("我明天早上八点到公司，你们先开会吧。",
            TidyLlm.validate("我明天早上八点到公司，你门先开会把", "我明天早上八点到公司，你们先开会吧。"))
    }
    @Test fun timeoutBudget() {
        assertTrue(TidyLlm.timeoutMs("短句测试一下") in 15_000..20_000)
        assertEquals(20_000, TidyLlm.timeoutMs("字".repeat(400)))
    }
}
