package com.kingzcheung.xime.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.settings.InputExperienceSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * 假名方向提示随日语整套砍掉（2026-12-10），设置页不再有那一项；
 * 九键/14 键拂动的方向圆盘是留下来的方向提示，这里测它的开关：
 * 显示、切换、持久化，且不连带改其他手势设置。
 */
class FlickDirectionDiscSettingsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun kanaDirectionHintsSettingIsGoneWithJapanese() {
        rule.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { InputExperienceSettings() } } }
        rule.onNodeWithTag("kana-direction-hints").assertDoesNotExist()
        rule.onNodeWithTag("flick-direction-disc").performScrollTo().assertIsDisplayed()
    }

    @Test fun visibleSwitchPersistsWithoutChangingGestureSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val affectedKeys = listOf("flick_direction_disc_v2", "flick_direction_disc",
            "space_hold_action", "cursor_gesture_mode",
            "cursor_hold_seconds", "neighbor_correction", "fourteen_letter_swipe", "fourteen_letter_swipe_dp",
            "symbol_input_mode", "reverse_symbol_swipe", "cursor_step_dp", "key_text_scale",
            "handwriting_pause_seconds_v2", "handwriting_pause_seconds", "fixed_symbols")
        val original = affectedKeys.associateWith { prefs.all[it] }
        try {
            prefs.edit().remove("flick_direction_disc_v2").remove("flick_direction_disc").commit()
            val before = KeyboardInputPreferences.read(context)
            rule.setContent {
                MaterialTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        InputExperienceSettings()
                    }
                }
            }
            val toggle = rule.onNodeWithTag("flick-direction-disc")
            // 默认开：没存过值时开关是开的。
            toggle.performScrollTo().assertIsOn()
            toggle.performClick().assertIsOff()
            rule.runOnIdle {
                assertEquals(false, prefs.getBoolean("flick_direction_disc_v2", true))
                assertEquals(before, KeyboardInputPreferences.read(context).copy(flickDirectionDisc = true))
            }
            toggle.performClick().assertIsOn()
            rule.runOnIdle {
                assertEquals(true, prefs.getBoolean("flick_direction_disc_v2", false))
                assertEquals(before, KeyboardInputPreferences.read(context))
            }
        } finally {
            prefs.edit().also { editor -> original.forEach { (key, value) ->
                when (value) {
                    is Boolean -> editor.putBoolean(key, value)
                    is Float -> editor.putFloat(key, value)
                    is String -> editor.putString(key, value)
                    else -> editor.remove(key)
                }
            } }.commit()
        }
    }
}
