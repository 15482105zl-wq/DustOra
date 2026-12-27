package com.kingzcheung.xime.service

import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.speech.TidyLlm
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 中英混排同一样例过四条链路：智能整理校验（TidyLlm.validate）、语音文字规整
 * （normalizeVoiceText）、停顿空格/繁体格式（formatVoiceScript）、口水词去除
 * （VoiceFillerWords）。英文单词、缩写、数字原样保留：不误删、不改大小写、
 * 不吞英文词间空格。样例含 ChatGPT、iPhone、Wi-Fi、中文夹英文数字大小写。
 */
class MixedScriptVoiceTextTest {

    private val samples = listOf(
        "把这个PDF发给Tom",
        "我用ChatGPT写了一封email",
        "我的iPhone没电了先用你的",
        "家里Wi-Fi断了重启一下路由器",
        "明天去Apple Store买MacBook",
        "这个API的key不要发到GitHub上",
        "帮我把Excel表格转成PDF格式",
        "他在Google上班做Android开发",
        "会议改到下午3点用Zoom开",
        "这台iPad Pro是256GB的版本",
        "我刚下载了VS Code和Python 3",
        "她的微信ID是Tom_2026记一下",
        "用USB-C线给iPhone 15充电",
        "这个bug在iOS 17上会出现",
        "把PPT发到我的Gmail邮箱里",
        "密码里有ABC和xyz不要写错",
        "体温36.5度会议10点30分开始",
        "打开dustan.lovable.app看看",
        "把邮件发到tom@example.com这个邮箱",
        "他在U.S.A读书今年大三",
        "他得了COVID-19在家休息",
    )

    @Test fun `样例至少15条`() {
        assertEquals(true, samples.size >= 15)
    }

    @Test fun `智能整理校验放行中英混排原样`() {
        for (sample in samples) {
            assertEquals(sample, "$sample。", TidyLlm.validate(sample, "$sample。"))
        }
    }

    @Test fun `语音规整不误删英文不改大小写不吞空格`() {
        for (sample in samples) {
            assertEquals(sample, sample,
                normalizeVoiceText(sample, InputLanguage.CHINESE, keepMarks = true))
            assertEquals(sample, sample,
                normalizeVoiceText(sample, InputLanguage.CHINESE, keepMarks = false))
        }
    }

    @Test fun `停顿空格格式不吞英文词间空格`() {
        for (sample in samples) {
            // 保留停顿空格：原样。
            assertEquals(sample, sample, formatVoiceScript(sample, keepPauseSpaces = true, traditional = null))
            // 去停顿空格：只去挨着中文的空格，样例里英文词间空格（Apple Store、
            // iPad Pro、VS Code、Python 3、iPhone 15、iOS 17）照留，整句不变。
            assertEquals(sample, sample, formatVoiceScript(sample, keepPauseSpaces = false, traditional = null))
        }
        // 中英交界空格按设置走，英文词间空格两种设置都不吞。
        assertEquals("把这个 PDF 发给 Tom",
            formatVoiceScript("把这个 PDF 发给 Tom", keepPauseSpaces = true, traditional = null))
        assertEquals("把这个PDF发给Tom",
            formatVoiceScript("把这个 PDF 发给 Tom", keepPauseSpaces = false, traditional = null))
        assertEquals("我说Hello world这句话",
            formatVoiceScript("我说 Hello world 这句话", keepPauseSpaces = false, traditional = null))
    }

    @Test fun `口水词去除不误删英文不改大小写不吞空格`() {
        for (sample in samples) {
            assertEquals(sample, sample, VoiceFillerWords.remove(sample, VoiceFillerMode.NORMAL))
            assertEquals(sample, sample, VoiceFillerWords.remove(sample, VoiceFillerMode.AGGRESSIVE))
        }
        // 真口水词照删，英文部分原样。
        assertEquals("把这个PDF发给Tom",
            VoiceFillerWords.remove("嗯，把这个PDF发给Tom", VoiceFillerMode.NORMAL))
        assertEquals("我用ChatGPT写email",
            VoiceFillerWords.remove("那个，我用ChatGPT写email", VoiceFillerMode.AGGRESSIVE))
        // 句中连接词挨着汉字/英文不算孤立口水词，不删。
        assertEquals("然后用Zoom开会",
            VoiceFillerWords.remove("然后用Zoom开会", VoiceFillerMode.AGGRESSIVE))
        assertEquals("就是这个PDF",
            VoiceFillerWords.remove("就是这个PDF", VoiceFillerMode.AGGRESSIVE))
    }
}
