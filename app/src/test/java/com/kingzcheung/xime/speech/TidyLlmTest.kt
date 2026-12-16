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
    @Test fun timeoutBudget() {
        assertTrue(TidyLlm.timeoutMs("短句测试一下") in 4_000..10_000)
        assertEquals(10_000, TidyLlm.timeoutMs("字".repeat(400)))
    }
}
