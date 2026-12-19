package com.kingzcheung.xime.settings

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 日语整套随 2026-12-10 精简改版砍掉：原来的日语引擎/转换/工作流测试测的是
 * 已砍功能，删除后用这组边界断言守住「砍干净」——支持列表、启用集合、
 * 语言顺序、语言键菜单都不再出现日语，老版本存下的 ja 也带不回来；
 * 中文、英文、西班牙语等留下的语言照常可用。
 */
class JapaneseCutBoundaryTest {
    private fun isolatedContext(): Context {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val namespace = "japanese-cut-boundary-${System.nanoTime()}"
        return object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences("$namespace-$name", mode)
        }
    }

    @Test fun japaneseIsNotASupportedLanguage() {
        assertFalse(InputLanguage.JAPANESE in InputLanguage.supported)
        assertTrue(InputLanguage.CHINESE in InputLanguage.supported)
        assertTrue(InputLanguage.ENGLISH in InputLanguage.supported)
        assertTrue(InputLanguage.SPANISH in InputLanguage.supported)
    }

    @Test fun storedJapaneseNeverEnablesJapanese() {
        val context = isolatedContext()
        val prefs = SettingsPreferences.getPrefsPublic(context)
        prefs.edit().putStringSet(LanguagePreferences.KEY, setOf("zh", "ja", "es")).commit()
        assertEquals(
            setOf(InputLanguage.CHINESE, InputLanguage.SPANISH,
                InputLanguage.ENGLISH, InputLanguage.UNSPECIFIED),
            LanguagePreferences.enabled(context))
        assertFalse(LanguagePreferences.japaneseOn(context))
        // 保存的语言顺序里有 ja 也排不进来。
        prefs.edit().putString("input_language_order", "ja\nes\nzh\nen").commit()
        assertEquals(
            listOf(InputLanguage.SPANISH, InputLanguage.CHINESE, InputLanguage.ENGLISH),
            InputModes.languageOrder(context))
    }

    @Test fun languageKeyChoicesExcludeJapaneseSchemas() {
        val context = isolatedContext()
        SettingsPreferences.getPrefsPublic(context).edit()
            .putStringSet(LanguagePreferences.KEY, setOf("zh", "ja", "es", "en")).commit()
        val schemas = listOf(
            SchemaInfo("rime_ice", "中文26键", "", "", "", language = InputLanguage.CHINESE),
            SchemaInfo("japanese", "日语", "", "", "", language = InputLanguage.JAPANESE),
            SchemaInfo("japanese_kana", "日语假名", "", "", "", language = InputLanguage.JAPANESE),
            SchemaInfo("spanish", "西班牙语", "", "", "", language = InputLanguage.SPANISH),
        )
        val choices = InputModes.languageChoices(
            schemas, "rime_ice", emptyMap(), InputModes.languageOrder(context))
        assertEquals(listOf("rime_ice", InputModes.ENGLISH, "spanish"), choices.map { it.schemaId })
        assertEquals(listOf("中文", "英文", "西班牙语"), choices.map { it.name })
    }
}
