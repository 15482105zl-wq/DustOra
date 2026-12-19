package com.kingzcheung.xime.ui

import androidx.compose.ui.test.assertIsSelected
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.InputModes
import com.kingzcheung.xime.settings.LanguagePreferences
import com.kingzcheung.xime.settings.SchemaInfo
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.menubar.SchemaListView
import com.kingzcheung.xime.ui.settings.LanguageSettingsContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LanguageSettingsOrderTest {
    @get:Rule val rule = createComposeRule()

    private fun dragCardOver(fromTag: String, toTag: String) {
        rule.onNodeWithTag(toTag).performScrollTo().assertIsDisplayed()
        val source = rule.onNodeWithTag(fromTag).assertIsDisplayed()
        val from = source.fetchSemanticsNode().boundsInRoot
        val to = rule.onNodeWithTag(toTag).fetchSemanticsNode().boundsInRoot
        rule.mainClock.autoAdvance = false
        try {
            source.performTouchInput { down(Offset(width * 0.25f, center.y)) }
            rule.mainClock.advanceTimeBy(700)
            // 多拖 12px 过目标中心：正好停在中心时换位阈值是等号，浮点误差会让上拖不换位。
            val dy = to.center.y - from.center.y
            source.performTouchInput { moveBy(Offset(0f, dy + if (dy >= 0) 12f else -12f)); up() }
        } finally { rule.mainClock.autoAdvance = true }
        rule.waitForIdle()
    }

    private fun isolatedContext(): Context {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val namespace = "language-order-audit-${System.nanoTime()}"
        return object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences("$namespace-$name", mode)
        }
    }

    @Test fun completedSetupWithoutLanguageChoiceStartsWithChineseAndRequiredEnglish() {
        val context = isolatedContext()
        val prefs = SettingsPreferences.getPrefsPublic(context)
        SettingsPreferences.setSetupCompleted(context, true)
        // 未标注语言恒启用：没标语言的导入方案照样能用（LanguagePreferences.enabled）。
        assertEquals(setOf(InputLanguage.CHINESE, InputLanguage.ENGLISH, InputLanguage.UNSPECIFIED),
            LanguagePreferences.enabled(context))
        LanguagePreferences.initialize(context)
        assertEquals(setOf("zh", "en", "und"), prefs.getStringSet(LanguagePreferences.KEY, emptySet()))

        // 日语整套已砍：老版本存下的 ja 不再算启用，初始化时被英文+未标注取代。
        prefs.edit().putStringSet(LanguagePreferences.KEY, setOf("zh", "ja")).commit()
        assertEquals(setOf(InputLanguage.CHINESE, InputLanguage.ENGLISH, InputLanguage.UNSPECIFIED),
            LanguagePreferences.enabled(context))
        LanguagePreferences.initialize(context)
        assertEquals(setOf("zh", "en", "und"), prefs.getStringSet(LanguagePreferences.KEY, emptySet()))
    }

    @Test fun nonChineseOnlyChoiceKeepsChineseOffAndAddsRequiredEnglish() {
        val context = isolatedContext()
        val prefs = SettingsPreferences.getPrefsPublic(context)
        // 只开一种非中文语言（西班牙语）：中文保持关，英文被强制补上。
        prefs.edit().putStringSet(LanguagePreferences.KEY, setOf("es")).commit()
        LanguagePreferences.initialize(context)
        assertEquals(setOf("es", "en", "und"), prefs.getStringSet(LanguagePreferences.KEY, emptySet()))
        assertEquals(setOf(InputLanguage.SPANISH, InputLanguage.ENGLISH, InputLanguage.UNSPECIFIED),
            LanguagePreferences.enabled(context))
        assertEquals(listOf(InputLanguage.ENGLISH, InputLanguage.SPANISH), InputModes.languageOrder(context))

        // 老版本只存了日语：日语已砍，只剩强制的英文（和未标注），中文不会被自动打开。
        prefs.edit().putStringSet(LanguagePreferences.KEY, setOf("ja")).commit()
        LanguagePreferences.initialize(context)
        assertEquals(setOf("en", "und"), prefs.getStringSet(LanguagePreferences.KEY, emptySet()))
        assertEquals(setOf(InputLanguage.ENGLISH, InputLanguage.UNSPECIFIED), LanguagePreferences.enabled(context))
        assertEquals(listOf(InputLanguage.ENGLISH), InputModes.languageOrder(context))

        prefs.edit().putStringSet(LanguagePreferences.KEY, setOf("en")).commit()
        assertEquals(setOf(InputLanguage.ENGLISH, InputLanguage.UNSPECIFIED), LanguagePreferences.enabled(context))
        assertEquals(listOf(InputLanguage.ENGLISH), InputModes.languageOrder(context))
        val choices = InputModes.languageChoices(listOf(
            SchemaInfo("rime_ice", "中文26键", "", "", ""),
            SchemaInfo("japanese", "日语", "", "", "")),
            "rime_ice", emptyMap(), InputModes.languageOrder(context))
        assertEquals(listOf(InputModes.ENGLISH), choices.map { it.schemaId })
    }

    @Test fun englishCannotBeDisabledWhileChineseCan() {
        val context = isolatedContext()
        SettingsPreferences.getPrefsPublic(context).edit()
            .putStringSet(LanguagePreferences.KEY, setOf("en")).commit()
        rule.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                MaterialTheme { Box(Modifier.requiredSize(360.dp, 720.dp)) { LanguageSettingsContent {} } }
            }
        }
        rule.onNodeWithTag("language-toggle:en").assertIsNotEnabled()
        rule.onNodeWithTag("language-toggle:zh").assertIsEnabled()
        // 日语已砍，设置页不再列日语行；其他语言收在「更多语言」里，展开后开关可用。
        rule.onNodeWithTag("language-toggle:ja").assertDoesNotExist()
        rule.onNodeWithTag("language-more").performScrollTo().performClick()
        rule.onNodeWithTag("language-toggle:es").performScrollTo().assertIsEnabled()
    }

    @Test fun languageManagementOrderSurvivesOpeningSchemePanel() {
        val context = isolatedContext()
        SettingsPreferences.getPrefsPublic(context).edit()
            .putStringSet(LanguagePreferences.KEY, setOf("zh", "es", "en")).commit()
        InputModes.saveLanguageOrder(context, listOf("en", "es", "zh"))
        val showSettings = mutableStateOf(true)
        val schemas = listOf(SchemaInfo("rime_ice", "中文26键", "", "", ""))
        rule.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                MaterialTheme {
                    if (showSettings.value) {
                        Box(Modifier.requiredSize(360.dp, 720.dp)) { LanguageSettingsContent {} }
                    } else {
                        SchemaListView(schemas, "rime_ice", Color.White, Color.Blue, Color.Black,
                            Color.LightGray, {}, modifier = Modifier.requiredSize(360.dp, 260.dp))
                    }
                }
            }
        }
        fun assertManagementOrder(ids: List<String>) {
            val tops = ids.map { rule.onNodeWithTag("language-$it").fetchSemanticsNode().boundsInRoot.top }
            assertTrue("语言管理排列应为 $ids: $tops", tops.zipWithNext().all { (a, b) -> a < b })
        }
        assertManagementOrder(listOf("en", "es", "zh"))
        rule.onAllNodesWithText("顺序 1").assertCountEquals(0)
        rule.onAllNodesWithTag("language-order-up:zh").assertCountEquals(0)
        dragCardOver("language-drag:zh", "language-drag:es")
        assertEquals(listOf("en", "zh", "es"), InputModes.languageOrder(context).map { it.id })
        assertEquals(setOf(InputLanguage.CHINESE, InputLanguage.ENGLISH, InputLanguage.SPANISH,
            InputLanguage.UNSPECIFIED), LanguagePreferences.enabled(context))

        rule.runOnIdle { showSettings.value = false }
        rule.onAllNodesWithTag("profile-language").assertCountEquals(0)
        rule.onNodeWithTag("panel-scheme:rime_ice").assertIsSelected()
        assertEquals(listOf("en", "zh", "es"), InputModes.languageOrder(context).map { it.id })
        rule.runOnIdle { showSettings.value = true }
        assertManagementOrder(listOf("en", "zh", "es"))
    }

    @Test fun narrowLargeTextKeepsWholeCardDragUsable() {
        val context = isolatedContext()
        SettingsPreferences.getPrefsPublic(context).edit()
            .putStringSet(LanguagePreferences.KEY, setOf("zh", "es", "en")).commit()
        // 默认顺序是中、英、西；先排成中、西、英，拖动互换才和原来中、日、英同形。
        InputModes.saveLanguageOrder(context, listOf("zh", "es", "en"))
        val fontScale = mutableStateOf(1f)
        rule.setContent {
            CompositionLocalProvider(LocalContext provides context,
                LocalDensity provides Density(1f, fontScale.value)) {
                MaterialTheme {
                    Box(Modifier.requiredSize(280.dp, 600.dp)) { LanguageSettingsContent {} }
                }
            }
        }
        for (font in listOf(1f, 1.3f, 2f)) {
            rule.runOnIdle { fontScale.value = font }
            rule.assertGeometry("language-settings", "语言管理 280dp 字体 ${font}x")
            val card = rule.onNodeWithTag("language-drag:zh").performScrollTo().assertIsDisplayed()
            val bounds = card.fetchSemanticsNode().boundsInRoot
            assertTrue("${font}x 语言卡片拖动区域高度不足: $bounds", bounds.height >= 71f)
            assertTrue("${font}x 语言卡片拖动区域宽度不足: $bounds", bounds.width >= 247f)
            dragCardOver("language-drag:zh", "language-drag:es")
            assertEquals("font=$font", listOf("es", "zh", "en"), InputModes.languageOrder(context).map { it.id })
            dragCardOver("language-drag:zh", "language-drag:es")
            assertEquals(listOf("zh", "es", "en"), InputModes.languageOrder(context).map { it.id })
        }
    }
}
