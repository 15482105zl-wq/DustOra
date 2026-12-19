package com.kingzcheung.xime.settings

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class PluginEnabledStateTest {

    private lateinit var context: Context
    private var snapshot: com.kingzcheung.xime.PrefsSnapshot? = null

    @Before
    fun setup() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        // 只清本类用到的插件开关键，测完快照还原；不许 clear() 整个真实偏好文件连累后面的测试。
        val prefs = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        snapshot = com.kingzcheung.xime.PrefsSnapshot(prefs)
        val edit = prefs.edit()
        listOf("prediction-onnx", "meme-bunny", "kaomoji", "emoji-sticker", "unknown")
            .forEach { edit.remove("plugin_enabled_$it") }
        edit.commit()
    }

    @After
    fun tearDown() {
        snapshot?.restore()
        snapshot = null
    }

    @Test
    fun pluginEnabledStateDefaultsToInstalledDefault() {
        // 没拨过开关时随安装默认值（未安装/未知插件默认启用，见 PluginEnablementStore 与
        // SettingsPreferences.isPluginEnabled 的 installed?.enabled ?: true），不是一律 false。
        assertTrue(SettingsPreferences.isPluginEnabled(context, "prediction-onnx"))
        assertFalse(com.kingzcheung.xime.plugin.core.config.PluginEnablementStore
            .hasChoice(context, "prediction-onnx"))
    }

    @Test
    fun pluginEnabledStateCanBeSetToTrue() {
        val pluginId = "prediction-onnx"
        
        SettingsPreferences.setPluginEnabled(context, pluginId, true)
        
        assertTrue(SettingsPreferences.isPluginEnabled(context, pluginId))
    }

    @Test
    fun pluginEnabledStateCanBeToggled() {
        val pluginId = "prediction-onnx"
        
        SettingsPreferences.setPluginEnabled(context, pluginId, true)
        assertTrue(SettingsPreferences.isPluginEnabled(context, pluginId))
        
        SettingsPreferences.setPluginEnabled(context, pluginId, false)
        assertFalse(SettingsPreferences.isPluginEnabled(context, pluginId))
    }

    @Test
    fun differentPluginsHaveIndependentEnabledStates() {
        val plugin1 = "prediction-onnx"
        val plugin2 = "meme-bunny"
        
        SettingsPreferences.setPluginEnabled(context, plugin1, true)
        SettingsPreferences.setPluginEnabled(context, plugin2, false)
        
        assertTrue(SettingsPreferences.isPluginEnabled(context, plugin1))
        assertFalse(SettingsPreferences.isPluginEnabled(context, plugin2))
        
        SettingsPreferences.setPluginEnabled(context, plugin2, true)
        
        assertTrue(SettingsPreferences.isPluginEnabled(context, plugin1))
        assertTrue(SettingsPreferences.isPluginEnabled(context, plugin2))
    }

    @Test
    fun pluginEnabledStatePersistsAcrossClear() {
        val pluginId = "prediction-onnx"
        
        SettingsPreferences.setPluginEnabled(context, pluginId, true)
        assertTrue(SettingsPreferences.isPluginEnabled(context, pluginId))
        
        com.kingzcheung.xime.plugin.core.config.PluginEnablementStore.clear(context, pluginId)

        assertFalse("Choice should be cleared",
            com.kingzcheung.xime.plugin.core.config.PluginEnablementStore.hasChoice(context, pluginId))
        assertTrue("Cleared state returns to the installed default",
            SettingsPreferences.isPluginEnabled(context, pluginId))
    }

    @Test
    fun pluginEnabledStateKeysAreIsolated() {
        val plugin1 = "prediction-onnx"
        val plugin2 = "kaomoji"
        
        SettingsPreferences.setPluginEnabled(context, plugin1, true)
        
        val prefs = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        
        assertTrue(prefs.getBoolean("plugin_enabled_prediction-onnx", false))
        assertFalse("kaomoji key must not be written", prefs.contains("plugin_enabled_kaomoji"))
        assertFalse("unknown key must not be written", prefs.contains("plugin_enabled_unknown"))
    }

    @Test
    fun multiplePluginsEnabledStatesAreTrackedIndependently() {
        val plugins = listOf("prediction-onnx", "meme-bunny", "kaomoji")
        
        plugins.forEachIndexed { index, pluginId ->
            SettingsPreferences.setPluginEnabled(context, pluginId, index % 2 == 0)
        }
        
        assertTrue(SettingsPreferences.isPluginEnabled(context, "prediction-onnx"))
        assertFalse(SettingsPreferences.isPluginEnabled(context, "meme-bunny"))
        assertTrue(SettingsPreferences.isPluginEnabled(context, "kaomoji"))
        // 没拨过开关的插件随安装默认值，不受其他插件开关影响。
        assertTrue(SettingsPreferences.isPluginEnabled(context, "emoji-sticker"))
    }
}