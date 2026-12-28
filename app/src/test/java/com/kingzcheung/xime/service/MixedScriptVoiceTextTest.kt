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

    // 2.0.52 上屏排版：句点补空格/大写、汉字英文补空格，保留样例逐条钉住。
    @Test fun `排版句点后补空格并大写新句`() {
        assertEquals("cloud. You", formatVoiceLayout("cloud.you"))
        assertEquals("are. chaGPT", formatVoiceLayout("are.chaGPT"))
        assertEquals("hello. 世界", formatVoiceLayout("hello.世界"))
        assertEquals("done. Then we go", formatVoiceLayout("done. then we go"))
        assertEquals("李磊。What's", formatVoiceLayout("李磊。What's"))
        assertEquals("hello。世界", formatVoiceLayout("hello。世界"))
    }

    @Test fun `排版保留小数网址邮箱文件名缩写`() {
        for (sample in listOf("版本2.0.51", "打开dustan.lovable.app看看", "a.b.com",
                "发到tom@example.com邮箱", "下载dustgo.apk安装", "用Node.js写",
                "e.g. the", "他在U.S.A读书", "U.S.A. is big", "archive.tar.gz")) {
            val once = formatVoiceLayout(sample)
            assertEquals(sample, once, formatVoiceLayout(once))
        }
        assertEquals("打开 dustan.lovable.app 看看", formatVoiceLayout("打开dustan.lovable.app看看"))
        assertEquals("下载 dustgo.apk 安装", formatVoiceLayout("下载dustgo.apk安装"))
        assertEquals("用 Node.js 写", formatVoiceLayout("用Node.js写"))
        assertEquals("e.g. the", formatVoiceLayout("e.g. the"))
        assertEquals("U.S.A. is big", formatVoiceLayout("U.S.A. is big"))
    }

    @Test fun `排版汉字英文补空格单字母和数字不加`() {
        assertEquals("is 李磊", formatVoiceLayout("is李磊"))
        assertEquals("李磊 is", formatVoiceLayout("李磊is"))
        assertEquals("我用 ChatGPT 写 email", formatVoiceLayout("我用ChatGPT写email"))
        assertEquals("穿T恤拿U盘炒A股", formatVoiceLayout("穿T恤拿U盘炒A股"))
        assertEquals("下午3点开会", formatVoiceLayout("下午3点开会"))
        assertEquals("家里 Wi-Fi 断了", formatVoiceLayout("家里Wi-Fi断了"))
    }

    @Test fun `排版大写只动全小写整词`() {
        assertEquals("done. iPhone is here", formatVoiceLayout("done. iPhone is here"))
        assertEquals("done. eBay is here", formatVoiceLayout("done. eBay is here"))
        assertEquals("hello world", formatVoiceLayout("hello world"))
        assertEquals("open dustgo.apk. Then go", formatVoiceLayout("open dustgo.apk. then go"))
    }

    // 2.0.53：带数字的英文词两边都补空格，单字母/纯数字保持原样。
    @Test fun `排版带数字英文词两边补空格`() {
        assertEquals("用 MP3 播放", formatVoiceLayout("用MP3播放"))
        assertEquals("苹果 iPhone15 很好", formatVoiceLayout("苹果iPhone15很好"))
        assertEquals("用 GPT4 写", formatVoiceLayout("用GPT4写"))
        assertEquals("装 Windows10 系统", formatVoiceLayout("装Windows10系统"))
        assertEquals("用 GPT4o 写", formatVoiceLayout("用GPT4o写"))
        assertEquals("第3GPT 个", formatVoiceLayout("第3GPT个"))
        for (sample in listOf("5G网很快", "穿T恤", "A1纸", "下午3点开会")) {
            assertEquals(sample, sample, formatVoiceLayout(sample))
        }
        for (sample in listOf("用MP3播放", "苹果iPhone15很好", "用GPT4o写", "第3GPT个")) {
            val once = formatVoiceLayout(sample)
            assertEquals(sample, once, formatVoiceLayout(once))
        }
    }

    // 2.0.53：name/news/so 不再当网址后缀，正常分句；真网址照旧。
    @Test fun `排版name news so正常分句`() {
        assertEquals("ok. Name is", formatVoiceLayout("ok.name is"))
        assertEquals("good. News today", formatVoiceLayout("good.news today"))
        assertEquals("it. So we", formatVoiceLayout("it.so we"))
        assertEquals("打开 dustan.lovable.app 看看", formatVoiceLayout("打开dustan.lovable.app看看"))
        assertEquals("xx.me", formatVoiceLayout("xx.me"))
    }

    @Test fun `排版幂等`() {
        for (sample in samples + listOf("cloud.you", "is李磊", "我用ChatGPT写email",
                "打开dustan.lovable.app看看", "done. then we go", "李磊。What's")) {
            val once = formatVoiceLayout(sample)
            assertEquals(sample, once, formatVoiceLayout(once))
        }
    }
}
