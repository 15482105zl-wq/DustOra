package com.kingzcheung.xime.ui

import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.settings.*
import com.kingzcheung.xime.ui.menubar.SchemaListView
import com.kingzcheung.xime.ui.settings.InputProfileSelectors
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class SchemaGridLayoutTest {
    @get:Rule val rule = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private var savedMenu: Map<String, Any?> = emptyMap()
    @org.junit.Before fun clearLayoutMenu() {
        // 布局一行按用户菜单偏好过滤隐藏项：别的用例藏过九键/26键会让这里找不到卡片。
        val prefs = SettingsPreferences.getPrefsPublic(app)
        val keys = listOf("layout_menu_hidden_zh", "layout_menu_order_zh")
        savedMenu = keys.associateWith { prefs.all[it] }
        prefs.edit().remove(keys[0]).remove(keys[1]).commit()
    }
    @org.junit.After fun restoreLayoutMenu() {
        val edit = SettingsPreferences.getPrefsPublic(app).edit()
        savedMenu.forEach { (key, value) ->
            when (value) {
                is String -> edit.putString(key, value)
                is Set<*> -> @Suppress("UNCHECKED_CAST") edit.putStringSet(key, value as Set<String>)
                else -> edit.remove(key)
            }
        }
        edit.commit()
    }
    private val schemas = listOf("rime_ice", "t9_pinyin", "pinyin_14jian", "double_pinyin_flypy", "japanese")
        .map { SchemaInfo(it, it, "", "", "") }

    @Test fun shortPanelSwitchesWithoutAnApplyStep() = checkChoices(360, 176, 1f)
    @Test fun narrowLargeTextChoicesRemainReachable() = checkChoices(280, 184, 2f)
    @Test fun landscapePanelUsesTheSameChoices() = checkChoices(640, 180, 1.3f)

    private fun checkChoices(width: Int, height: Int, fontScale: Float) {
        val selected = mutableListOf<String>()
        val current = mutableStateOf("rime_ice")
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                MaterialTheme {
                    SchemaListView(schemas, current.value, Color.White, Color.Blue, Color.Black, Color.LightGray,
                        onSelectSchema = { selected += it; current.value = it }, modifier = Modifier.size(width.dp, height.dp).testTag("schema-panel"))
                }
            }
        }
        rule.onAllNodesWithTag("profile-language").assertCountEquals(0)
        rule.onAllNodesWithTag("apply-input-profile").assertCountEquals(0)
        rule.onNodeWithTag("panel-scheme:double_pinyin_flypy").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf("double_pinyin_flypy"), selected) }
        // 点布局就切换：九键没有小鹤双拼，换成九键拼音并提示（不再停在原地不动）。
        rule.onNodeWithTag("panel-layout:t9").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf("double_pinyin_flypy", "t9_pinyin"), selected) }
        rule.onNodeWithTag("panel-layout:t9").assertIsSelected()
        val target = rule.onNodeWithTag("panel-scheme:t9_pinyin").performScrollTo().assertIsDisplayed()
        val targetBounds = target.fetchSemanticsNode().boundsInRoot
        val panel = rule.onNodeWithTag("schema-panel").fetchSemanticsNode().boundsInRoot
        assertTrue(targetBounds.top >= panel.top && targetBounds.bottom <= panel.bottom)
        rule.onNodeWithTag("panel-scheme:t9_pinyin").assertIsSelected()
        rule.onNodeWithTag("panel-layout:qwerty").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf("double_pinyin_flypy", "t9_pinyin", "rime_ice"), selected) }
        rule.onAllNodesWithTag("schema-tile:t9_pinyin").assertCountEquals(0)
    }

    @Test fun roomyPanelCentersActualChoicesWithoutAnApplyButton() {
        val current = mutableStateOf("t9_pinyin")
        rule.setContent { MaterialTheme {
            SchemaListView(schemas, current.value, Color.White, Color.Blue, Color.Black, Color.LightGray,
                { current.value = it }, modifier = Modifier.size(360.dp, 360.dp))
        } }
        fun assertCentered(item: String, viewport: String) {
            val bounds = rule.onNodeWithTag(item).fetchSemanticsNode().boundsInRoot
            val parent = rule.onNodeWithTag(viewport).fetchSemanticsNode().boundsInRoot
            assertTrue("The active choice should sit in the centre of the selector",
                abs(bounds.center.y - parent.center.y) <= 2f)
        }
        rule.onNodeWithTag("panel-layout:t9").assertIsSelected()
        assertCentered("panel-layout:t9", "profile-layout-list:list")
        assertCentered("panel-scheme:t9_pinyin", "profile-scheme-list:list")
        rule.runOnIdle { current.value = "double_pinyin_flypy" }
        rule.onNodeWithTag("panel-scheme:double_pinyin_flypy").assertIsSelected()
        assertCentered("panel-scheme:double_pinyin_flypy", "profile-scheme-list:list")
        rule.onAllNodesWithTag("apply-input-profile").assertCountEquals(0)
    }

    @Test fun managementCardsOpenLayoutAndSchemeManagement() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val launches = mutableListOf<Intent>()
        val context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) { launches += intent }
        }
        rule.setContent {
            CompositionLocalProvider(LocalContext provides context) { MaterialTheme {
                SchemaListView(schemas, "t9_pinyin", Color.White, Color.Blue, Color.Black, Color.LightGray,
                    {}, modifier = Modifier.size(360.dp, 260.dp))
            } }
        }
        // 管理入口是两行末尾的卡片，不再有单独的管理页/组合顺序。
        rule.onNodeWithTag("profile-edit-order").assertDoesNotExist()
        rule.onNodeWithText("组合顺序").assertDoesNotExist()
        rule.onAllNodes(isPopup()).assertCountEquals(0)
        rule.onNodeWithTag("profile-layout-list:list").performScrollToKey("layout-management")
        rule.onNodeWithTag("profile-layout-management").assertIsDisplayed().performClick()
        rule.onNodeWithTag("profile-scheme-list:list").performScrollToKey("scheme-management")
        rule.onNodeWithTag("profile-scheme-management").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(2, launches.size)
            assertEquals("com.kingzcheung.xime.CustomLayoutActivity", launches[0].component?.className)
            assertEquals("zh", launches[0].getStringExtra("layout_menu_language"))
            assertTrue(launches[0].flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
            assertEquals("com.kingzcheung.xime.MainActivity", launches[1].component?.className)
            assertEquals("schema", launches[1].getStringExtra("open_fragment"))
        }
        rule.onNodeWithTag("panel-layout:t9").performScrollTo().assertIsSelected()
    }

    @Test fun shortLargeTextManagementActionsStayScrollableAndCanReturn() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) { MaterialTheme {
                SchemaListView(schemas, "t9_pinyin", Color.White, Color.Blue, Color.Black, Color.LightGray,
                    {}, modifier = Modifier.size(280.dp, 184.dp))
            } }
        }
        rule.onNodeWithTag("profile-edit-order").assertDoesNotExist()
        rule.onNodeWithTag("profile-layout-list:list").performScrollToKey("layout-management")
        rule.onNodeWithTag("profile-layout-management").assertIsDisplayed()
        rule.onNodeWithTag("profile-scheme-list:list").performScrollToKey("scheme-management")
        rule.onNodeWithTag("profile-scheme-management").assertIsDisplayed()
        rule.onAllNodes(isPopup()).assertCountEquals(0)
        rule.onNodeWithTag("panel-scheme:t9_pinyin").performScrollTo().assertIsDisplayed()
    }

    @Test fun currentCombinationAndExternalChangesNeverDefaultToFirst() {
        val current = mutableStateOf("t9_pinyin")
        rule.setContent { MaterialTheme {
            SchemaListView(schemas, current.value, Color.White, Color.Blue, Color.Black, Color.LightGray,
                {}, modifier = Modifier.size(360.dp, 240.dp))
        } }
        rule.onNodeWithTag("panel-layout:t9").assertIsSelected()
        rule.onNodeWithTag("panel-scheme:t9_pinyin").assertIsSelected()
        rule.runOnIdle { current.value = "double_pinyin_flypy" }
        rule.onNodeWithTag("panel-scheme:double_pinyin_flypy").assertIsSelected()
        rule.runOnIdle { current.value = "not_available" }
        rule.onAllNodesWithTag("apply-input-profile").assertCountEquals(0)
    }

    @Test fun backendVariantsDoNotDuplicateTheLayoutChoice() {
        val variants = listOf("double_pinyin_flypy", "double_pinyin_abc", "rime_ice")
            .map { SchemaInfo(it, it, "", "", "") }
        var selected by mutableStateOf(variants.first())
        rule.setContent { MaterialTheme {
            InputProfileSelectors(variants, selected, Modifier.size(360.dp, 300.dp)) { selected = it }
        } }
        // 两个双拼变体同属 26 键布局：布局行只有一张 26 键卡，不重复。
        rule.onNodeWithTag("layout-choice:zh:option:qwerty").assertIsSelected()
        rule.onAllNodesWithTag("layout-choice:zh:option:t9").assertCountEquals(0)
        rule.onNodeWithTag("scheme-choice:zh:list").performScrollToKey("double_pinyin_abc")
        rule.onNodeWithTag("scheme-choice:zh:option:double_pinyin_abc").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals("double_pinyin_abc", selected.schemaId)
            assertEquals(InputScheme.DOUBLE_PINYIN, selected.profile.scheme)
            assertEquals(InputLayout.QWERTY.id, selected.profile.layout.id)
        }
    }
}
