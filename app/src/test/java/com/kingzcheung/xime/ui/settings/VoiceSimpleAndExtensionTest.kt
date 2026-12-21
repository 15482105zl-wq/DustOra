package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.model.ModelInfo
import com.kingzcheung.xime.speech.SpeechModelCatalog
import com.kingzcheung.xime.speech.SpeechModelSelection
import com.kingzcheung.xime.speech.SpeechPlanner
import com.kingzcheung.xime.settings.InputLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.0.27：手动列表 X-ASR 组合、自动行错字率、扩展管理未装不显示、模型介绍、傻瓜选项。 */
class VoiceSimpleAndExtensionTest {

    @Test fun manualListHasXasrAloneAndParaformerToXasr() {
        val ids = SpeechModelSelection.dictationChoices(InputLanguage.CHINESE.id)
        assertTrue("手动列表要有 X-ASR 单独", ":xasr" in ids)
        assertTrue("手动列表要有 Paraformer→X-ASR", "paraformer:xasr" in ids)
        assertEquals("X-ASR 整句", SpeechPlanner.label(":xasr"))
        assertEquals("Paraformer → X-ASR 整句", SpeechPlanner.label("paraformer:xasr"))
    }

    @Test fun autoRowShowsCerWithOneDecimal() {
        val plan = com.kingzcheung.xime.speech.SpeechPlan(
            draft = "paraformer",
            steps = listOf(com.kingzcheung.xime.speech.SpeechPlan.Step("sensevoice", fuse = false)),
            expectedCer = 8.0,
        )
        val detail = SpeechPlanner.autoRowDetail(plan)
        assertTrue("自动行要写错字率 8.0%，实际：$detail", "错字率 8.0%" in detail)
    }

    @Test fun uninstalledPluginsHiddenInExtensionManagement() {
        assertEquals(emptyList<ExtensionRow>(), visibleExtensionRows(emptySet()))
        val onlyTranslate = visibleExtensionRows(setOf("com.kingzcheung.xime.plugin.translate"))
        assertEquals(listOf("翻译"), onlyTranslate.map { it.title })
        val both = visibleExtensionRows(setOf(
            "com.kingzcheung.xime.plugin.ai_rewrite", "com.kingzcheung.xime.plugin.translate"))
        assertEquals(listOf("AI 改写", "翻译"), both.map { it.title })
    }

    @Test fun everyKnownModelHasPlainIntro() {
        fun model(id: String, description: String = "") = ModelInfo(
            id = id, name = id, description = description,
            category = com.kingzcheung.xime.model.ModelCategory.ASR,
        )
        for (id in listOf(SpeechModelCatalog.PARAFORMER, SpeechModelCatalog.SENSEVOICE,
            SpeechModelCatalog.XASR, "speaker-campplus-zh", "t9-ngram-lite", "ochwpro")) {
            assertTrue("$id 介绍不能空", modelIntro(model(id)).isNotBlank())
        }
        assertTrue("X-ASR 介绍要说谁需要下", "下载" in modelIntro(model(SpeechModelCatalog.XASR)))
        // 不认识的远程模型用它自己的描述；描述也空有兜底，不空白。
        assertEquals("远程新模型说明", modelIntro(model("brand-new-model", "远程新模型说明")))
        assertTrue(modelIntro(model("brand-new-model")).isNotBlank())
    }

    @Test fun voiceSimpleMappingAndMissing() {
        assertEquals(VoiceSimpleChoice.RECOMMENDED, voiceSimpleOf(null))
        assertEquals(VoiceSimpleChoice.STREAMING, voiceSimpleOf("paraformer:sensevoice"))
        assertEquals(VoiceSimpleChoice.STREAMING, voiceSimpleOf("paraformer:xasr"))
        assertEquals(VoiceSimpleChoice.WHOLE, voiceSimpleOf(":xasr"))
        assertNull("专业组合三项都不选", voiceSimpleOf("zipformer:sensevoice"))

        assertNull(voiceSimpleManual(VoiceSimpleChoice.RECOMMENDED, emptySet()))
        assertEquals("paraformer:sensevoice", voiceSimpleManual(
            VoiceSimpleChoice.STREAMING, setOf(SpeechModelCatalog.SENSEVOICE)))
        assertEquals("paraformer:xasr", voiceSimpleManual(
            VoiceSimpleChoice.STREAMING, setOf(SpeechModelCatalog.XASR)))
        assertEquals("paraformer:", voiceSimpleManual(VoiceSimpleChoice.STREAMING, emptySet()))
        assertEquals(":xasr", voiceSimpleManual(
            VoiceSimpleChoice.WHOLE, setOf(SpeechModelCatalog.XASR)))
        assertEquals(":sensevoice", voiceSimpleManual(
            VoiceSimpleChoice.WHOLE, setOf(SpeechModelCatalog.SENSEVOICE)))

        // 缺模型提示下载：说完再出字一个整句模型都没有时推荐 X-ASR；有 SenseVoice 就不缺。
        assertEquals(listOf(SpeechModelCatalog.XASR),
            voiceSimpleMissing(VoiceSimpleChoice.WHOLE, emptySet()))
        assertEquals(emptyList<String>(), voiceSimpleMissing(
            VoiceSimpleChoice.WHOLE, setOf(SpeechModelCatalog.SENSEVOICE)))
        assertEquals(listOf(SpeechModelCatalog.PARAFORMER),
            voiceSimpleMissing(VoiceSimpleChoice.STREAMING, setOf(SpeechModelCatalog.XASR)))
        assertEquals(emptyList<String>(), voiceSimpleMissing(
            VoiceSimpleChoice.RECOMMENDED, setOf(SpeechModelCatalog.XASR)))
        // 双下边说边出字用 paraformer:xasr；推荐只有 Paraformer 时缺定稿模型 X-ASR。
        assertEquals("paraformer:xasr", voiceSimpleManual(VoiceSimpleChoice.STREAMING,
            setOf(SpeechModelCatalog.SENSEVOICE, SpeechModelCatalog.XASR)))
        assertEquals(listOf(SpeechModelCatalog.XASR), voiceSimpleMissing(
            VoiceSimpleChoice.RECOMMENDED, setOf(SpeechModelCatalog.PARAFORMER)))
        // 英文手动列表也有 X-ASR 单独与组合。
        val en = SpeechModelSelection.dictationChoices(InputLanguage.ENGLISH.id)
        assertTrue(":xasr" in en && "paraformer:xasr" in en && "paraformer:sensevoice,xasr" in en)
        assertTrue(SpeechModelCatalog.XASR in speechPacks(InputLanguage.ENGLISH))
        // 旧钉组合显示：两个都显示边说边出字。
        assertEquals(VoiceSimpleChoice.STREAMING, voiceSimpleOf("paraformer:sensevoice,xasr"))
    }

    @Test fun cantoneseRuntimeAlwaysSenseVoice() {
        // 方言=yue：无论手动/推荐/边说落到什么模式，运行时只走 SenseVoice，定稿也只走它。
        for (planned in listOf(SpeechModelCatalog.XASR, SpeechModelCatalog.PARAFORMER,
            SpeechModelCatalog.TWO_PASS, null))
            assertEquals(SpeechModelCatalog.SENSEVOICE,
                SpeechModelSelection.runtimeMode(planned, "yue"))
        assertEquals(SpeechModelCatalog.SENSEVOICE,
            SpeechModelSelection.runtimeFinalizer(SpeechModelCatalog.XASR, "yue"))
        // 普通话/未选方言不受影响。
        assertEquals(SpeechModelCatalog.XASR, SpeechModelSelection.runtimeMode(SpeechModelCatalog.XASR, "zh"))
        assertEquals(SpeechModelCatalog.XASR,
            SpeechModelSelection.runtimeFinalizer(SpeechModelCatalog.XASR, null))
    }
}
