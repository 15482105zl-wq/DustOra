package com.kingzcheung.xime.speech

import com.kingzcheung.xime.model.SetupAnswers
import com.kingzcheung.xime.model.SetupFacts
import com.kingzcheung.xime.model.SetupGuidePlanner
import com.kingzcheung.xime.model.VoiceUse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePlanTest {
    private val x = SpeechModelCatalog.XASR
    private val s = SpeechModelCatalog.SENSEVOICE
    private val p = SpeechModelCatalog.PARAFORMER

    private fun guideNeeded(ready: Set<String>, voice: VoiceUse, dialect: String? = null): List<String> {
        val facts = SetupFacts(tier = com.kingzcheung.xime.model.DeviceModelTier.ENHANCED,
            installed = ready.associateWith { 1L }, dialect = dialect)
        return SetupGuidePlanner.plan(facts, SetupAnswers(voice = voice, t9 = false, caption = false))
            .keep.map { it.id }
    }

    @Test fun scenariosAgreeAcrossGuideVoiceAdvancedStatus() {
        val cases = listOf(
            emptySet<String>(), setOf(x), setOf(p), setOf(p, s, x))
        for (ready in cases) {
            // 引导推荐下载 = 语音页推荐 needed（语音模型部分）
            val plan = VoicePlan.plan(VoiceSimpleChoice.RECOMMENDED, ready)
            val guide = guideNeeded(ready, VoiceUse.RECOMMENDED).filter { it in setOf(x, s, p) }
            assertEquals("ready=$ready", plan.needed.toSet(), guide.toSet())
            // 状态卡读同一 plan，组合与三项一致
            assertEquals(plan.manual, VoicePlan.plan(VoiceSimpleChoice.RECOMMENDED, ready).manual)
            // 高级两阶段往返
            for (choice in VoiceSimpleChoice.entries) {
                val manual = VoicePlan.plan(choice, ready).manual ?: continue
                assertEquals(manual, VoicePlan.manualOf(
                    VoicePlan.stagePreview(manual), VoicePlan.stageFinal(manual)))
            }
        }
        // 新装推荐只下 X-ASR
        assertEquals(listOf(x), VoicePlan.plan(VoiceSimpleChoice.RECOMMENDED, emptySet()).needed)
        assertEquals(listOf(x), guideNeeded(emptySet(), VoiceUse.RECOMMENDED).filter { it in setOf(x, s, p) })
    }

    @Test fun cantoneseMissingSenseVoiceAllChoices() {
        for (choice in VoiceSimpleChoice.entries) {
            assertEquals(listOf(s), VoicePlan.plan(choice, setOf(x), "yue").missing.filter { it == s })
            assertTrue(s in VoicePlan.plan(choice, setOf(x), "yue").needed)
        }
        // 运行时只走 SenseVoice，切回恢复
        for (manual in listOf(":xasr", "paraformer:xasr", null)) {
            assertEquals(s, SpeechModelSelection.runtimeMode(manual, "yue") ?: s)
            assertEquals(s, SpeechModelSelection.runtimeFinalizer(x, "yue"))
        }
        assertEquals(x, SpeechModelSelection.runtimeFinalizer(x, "mandarin"))
        assertEquals(":xasr", SpeechModelSelection.runtimeMode(":xasr", "mandarin"))
    }

    @Test fun actualPlanReadsRuntimeNotEstimate() {
        // 没模型：还没有可用，不写说完再出字
        assertEquals("还没有可用的语音模型", VoicePlan.actual(null, x, emptySet(), true).wayText)
        // 手选 X 但没下载：缺 X，还没有可用
        val missX = VoicePlan.actual(x, x, emptySet(), true)
        assertEquals(listOf(x), missX.missing); assertEquals(false, missX.usable)
        // 只下 X：说完再出字带标点
        assertEquals("说完再出字，带标点", VoicePlan.actual(x, x, setOf(x), true).wayText)
        // 只下 P、定稿 X 没下：边说边出字没有纠错（推算曾误报带标点）
        assertEquals("边说边出字，没有纠错和标点", VoicePlan.actual(p, x, setOf(p), true).wayText)
        // P+X 都下、整句开：边说+纠错；整句关：没有纠错
        assertEquals("边说边出字，停顿后纠错带标点",
            VoicePlan.actual(p, x, setOf(p, x), true).wayText)
        assertEquals("边说边出字，没有纠错和标点",
            VoicePlan.actual(p, x, setOf(p, x), false).wayText)
        // 粤语实际 SenseVoice 没下：缺 SenseVoice
        assertEquals(listOf(s), VoicePlan.actual(s, s, setOf(x), true).missing)
    }

    @Test fun recommendedSubtitleByActualDownloads() {
        assertTrue(VoicePlan.recommendedSubtitle(emptySet()).startsWith("先下 X-ASR（约 136.4 MB"))
        assertEquals("已在用 X-ASR（说完再出字，带标点）；下载 Paraformer（约 226.2 MB）可以边说边出字",
            VoicePlan.recommendedSubtitle(setOf(x)))
        assertEquals("已在边说边出字，停顿后纠错带标点",
            VoicePlan.recommendedSubtitle(setOf(p, x)))
        assertEquals("已在边说边出字，停顿后纠错带标点",
            VoicePlan.recommendedSubtitle(setOf(p, s)))
        // 日语参数：与引导页同一口径，缺 SenseVoice
        assertEquals(listOf(s), VoicePlan.plan(VoiceSimpleChoice.RECOMMENDED, setOf(x), null, japanese = true).missing)
        assertTrue(VoicePlan.recommendedSubtitle(setOf(x), japanese = true).startsWith("先下 SenseVoice"))
    }

    @Test fun stageCombosEitherWorkOrSayWhyNot() {
        // 2.0.55 删「SenseVoice + X-ASR」：中英清单里没有它，高级两阶段也拼不出来、明说用不了。
        for (language in listOf("zh", "en")) {
            assertTrue(language, SpeechModelSelection.dictationChoices(language).none { "sensevoice,xasr" in it })
            assertTrue(language, VoicePlan.comboProblem(language, null, "sensevoice+xasr") != null)
        }
        assertTrue("zipformer:xasr" in SpeechModelSelection.dictationChoices("zh"))
        assertNull(VoicePlan.manualOf(null, "sensevoice+xasr"))
        assertNull(VoicePlan.manualOf(p, "sensevoice+xasr"))
        // 老用户存的旧组合解析时自动转 X-ASR：选项归属、纠错阶段、能不能表示都按迁移后的算。
        assertEquals(VoiceSimpleChoice.WHOLE, VoicePlan.choiceOf(":sensevoice,xasr"))
        assertEquals(VoiceSimpleChoice.STREAMING, VoicePlan.choiceOf("paraformer:sensevoice,xasr"))
        assertEquals(VoiceSimpleChoice.STREAMING, VoicePlan.choiceOf("zipformer:sensevoice,xasr"))
        assertEquals(VoiceSimpleChoice.STREAMING, VoicePlan.choiceOf("zipformer:xasr"))
        assertEquals(VoiceSimpleChoice.WHOLE,
            VoicePlan.simpleChoiceOf(":sensevoice,xasr", ":xasr"))
        assertEquals(x, VoicePlan.stageFinal(":sensevoice,xasr"))
        assertEquals(x, VoicePlan.stageFinal("paraformer:sensevoice,xasr"))
        assertTrue(VoicePlan.representable(":sensevoice,xasr", "zh"))
        assertTrue(VoicePlan.representable("paraformer:sensevoice,xasr", "en"))
        // 能用的组合不提示
        assertNull(VoicePlan.comboProblem("zh", SpeechModelCatalog.ZIPFORMER, SpeechModelCatalog.XASR))
        assertNull(VoicePlan.comboProblem("ja", null, SpeechModelCatalog.SENSEVOICE))
        assertNull(VoicePlan.comboProblem("ja", SpeechModelCatalog.ZIPFORMER_JA_INT8, null))
        // 用不了的明说为什么，不静默
        assertTrue(VoicePlan.comboProblem("zh", null, null)!!.contains("不能都不选"))
        assertTrue(VoicePlan.comboProblem("ja", SpeechModelCatalog.ZIPFORMER_JA_INT8,
            SpeechModelCatalog.SENSEVOICE)!!.contains("接不了"))
        assertTrue(VoicePlan.comboProblem("en", SpeechModelCatalog.ZIPFORMER,
            SpeechModelCatalog.SENSEVOICE)!!.contains("只认中文"))
        assertTrue(VoicePlan.comboProblem("ja", null, SpeechModelCatalog.XASR)!!.contains("只能用 SenseVoice"))
    }

    @Test fun actualPlanListsOnlyModelsThatRun() {
        val z = SpeechModelCatalog.ZIPFORMER
        // 定稿换 X-ASR 时 SenseVoice 不跑，状态卡不列它
        val twoPassX = VoicePlan.actual(SpeechModelCatalog.TWO_PASS, x, setOf(p, s, x), true)
        assertEquals(x, twoPassX.finalizer); assertEquals(listOf(p, x), twoPassX.models)
        val senseX = VoicePlan.actual(s, x, setOf(s, x), true)
        assertEquals(x, senseX.finalizer); assertEquals(listOf(x), senseX.models)
        // X-ASR 没下载：两阶段照旧 SenseVoice 定稿，列 SenseVoice
        val fallback = VoicePlan.actual(SpeechModelCatalog.TWO_PASS, x, setOf(p, s), true)
        assertEquals(s, fallback.finalizer); assertEquals(listOf(p, s), fallback.models)
        val zipX = VoicePlan.actual(SpeechModelCatalog.ZIPFORMER_TWO_PASS, x, setOf(z, s, x), true)
        assertEquals(listOf(z, x), zipX.models)
        // 整句定稿关：X-ASR 不跑，不列
        val wholeOff = VoicePlan.actual(s, x, setOf(s, x), false)
        assertEquals(s, wholeOff.finalizer); assertEquals(listOf(s), wholeOff.models)
    }

    /** 自动/推荐/傻瓜三项在任何已下载组合下都不生成「SenseVoice + X-ASR」。 */
    @Test fun autoAndRecommendedNeverGenerateSenseVoicePlusXasr() {
        val readySets = listOf(emptySet(), setOf(x), setOf(s), setOf(p),
            setOf(p, x), setOf(p, s), setOf(s, x), setOf(p, s, x))
        for (ready in readySets) for (choice in VoiceSimpleChoice.entries)
            for (dialect in listOf(null, "yue")) for (japanese in listOf(false, true)) {
                val manual = VoicePlan.plan(choice, ready, dialect, japanese).manual
                assertTrue("ready=$ready choice=$choice manual=$manual",
                    manual == null || "sensevoice,xasr" !in manual)
            }
    }

    /** 调度表自动方案也不生成 SenseVoice→X-ASR 两步，哪怕表里这一对的错字率最低。 */
    @Test fun plannerAutoNeverGeneratesSenseVoiceThenXasr() {
        fun model(id: String, streaming: Boolean, cer: Double) = SpeechPolicy.Model(
            id, streaming, mapOf("zh" to cer), mapOf("phone" to 0.1))
        val policy = SpeechPolicy(
            models = mapOf(
                "paraformer" to model("paraformer", true, 10.0),
                "sensevoice" to model("sensevoice", false, 8.0),
                "xasr" to model("xasr", false, 5.0)),
            pairs = mapOf("zh" to mapOf(
                "sensevoice>xasr" to SpeechPolicy.Pair(false, 1.0, 5.0),
                "paraformer>sensevoice" to SpeechPolicy.Pair(true, 7.0, 8.0),
                "paraformer>xasr" to SpeechPolicy.Pair(false, 5.0, 5.0))),
            draftOrder = mapOf("zh" to listOf("paraformer")),
            scenarios = mapOf("dictation" to SpeechPolicy.Scenario(-1.0, 1.0, false)),
            reference = emptyMap())
        val plan = SpeechPlanner.plan(policy, SpeechScenario.DICTATION, "zh",
            DeviceTier.PHONE, setOf("paraformer", "sensevoice", "xasr"))!!
        assertTrue(plan.steps.map { it.model } != listOf("sensevoice", "xasr"))
        assertEquals("xasr", plan.finalModel)
    }

    @Test fun oldManualRoundTrip() {
        for (manual in SpeechModelSelection.dictationChoices("zh") +
            SpeechModelSelection.dictationChoices("en") + SpeechModelSelection.dictationChoices("ja")) {
            assertTrue(manual, VoicePlan.representable(manual,
                when { manual.startsWith("zipformer-ja") -> "ja"; else -> "zh" }))
            assertEquals(manual, VoicePlan.manualOf(
                VoicePlan.stagePreview(manual), VoicePlan.stageFinal(manual)))
        }
    }
}
