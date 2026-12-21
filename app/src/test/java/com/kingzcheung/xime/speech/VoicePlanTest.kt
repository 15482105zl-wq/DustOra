package com.kingzcheung.xime.speech

import com.kingzcheung.xime.model.SetupAnswers
import com.kingzcheung.xime.model.SetupFacts
import com.kingzcheung.xime.model.SetupGuidePlanner
import com.kingzcheung.xime.model.VoiceUse
import org.junit.Assert.assertEquals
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
