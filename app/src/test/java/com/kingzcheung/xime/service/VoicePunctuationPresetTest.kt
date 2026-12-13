package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** 标点快捷选项：三组预设的开关组合、手动改开关变自定义、现状默认值落在哪一项。 */
class VoicePunctuationPresetTest {

    @Test fun `智能添加标点是自动加标点开、逐项全留、停顿处加空格开`() {
        assertEquals(
            VoicePunctuationSwitches(autoPunctuation = true, comma = true, period = true,
                question = true, trailing = true, pauseSpace = true),
            VoicePunctuationPreset.SMART.switches)
    }

    @Test fun `空格代替标点是自动加标点关、停顿处加空格开`() {
        val switches = VoicePunctuationPreset.SPACE.switches!!
        assertEquals(false, switches.autoPunctuation)
        assertEquals(true, switches.pauseSpace)
    }

    @Test fun `句末不加标点是自动加标点开、末尾的标点关、停顿处加空格关`() {
        val switches = VoicePunctuationPreset.NO_TRAILING.switches!!
        assertEquals(true, switches.autoPunctuation)
        assertEquals(false, switches.trailing)
        assertEquals(false, switches.pauseSpace)
        // 中间的标点照留。
        assertEquals(true, switches.comma)
        assertEquals(true, switches.period)
        assertEquals(true, switches.question)
    }

    @Test fun `三组预设互不相同，选哪项就显示哪项`() {
        val presets = listOf(VoicePunctuationPreset.SMART, VoicePunctuationPreset.SPACE,
            VoicePunctuationPreset.NO_TRAILING)
        presets.forEach { preset ->
            assertEquals(preset, VoicePunctuationPreset.of(preset.switches!!))
        }
        assertNotEquals(VoicePunctuationPreset.SMART.switches, VoicePunctuationPreset.SPACE.switches)
        assertNotEquals(VoicePunctuationPreset.SMART.switches, VoicePunctuationPreset.NO_TRAILING.switches)
        assertNotEquals(VoicePunctuationPreset.SPACE.switches, VoicePunctuationPreset.NO_TRAILING.switches)
    }

    @Test fun `现状默认值是空格代替标点，没动过设置行为不变`() {
        // SettingsPreferences 的默认值：自动加标点关、逐项全留、停顿处加空格开。
        val defaults = VoicePunctuationSwitches(autoPunctuation = false, comma = true, period = true,
            question = true, trailing = true, pauseSpace = true)
        assertEquals(VoicePunctuationPreset.SPACE, VoicePunctuationPreset.of(defaults))
    }

    @Test fun `手动改任意一个开关就变自定义`() {
        val smart = VoicePunctuationPreset.SMART.switches!!
        listOf(
            smart.copy(autoPunctuation = false),
            smart.copy(comma = false),
            smart.copy(period = false),
            smart.copy(question = false),
            smart.copy(trailing = false),
            smart.copy(pauseSpace = false),
        ).forEach { changed ->
            // 关掉自动加标点正好落到空格代替那一组，不算自定义；其余都对不上任何预设。
            val expected = if (changed == VoicePunctuationPreset.SPACE.switches)
                VoicePunctuationPreset.SPACE else VoicePunctuationPreset.CUSTOM
            assertEquals(expected, VoicePunctuationPreset.of(changed))
        }
        val noTrailing = VoicePunctuationPreset.NO_TRAILING.switches!!
        assertEquals(VoicePunctuationPreset.CUSTOM,
            VoicePunctuationPreset.of(noTrailing.copy(pauseSpace = true)))
        assertEquals(VoicePunctuationPreset.CUSTOM,
            VoicePunctuationPreset.of(noTrailing.copy(comma = false)))
    }
}
