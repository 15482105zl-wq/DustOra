package com.kingzcheung.xime.ui.render

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.keyboard.QuickActionLayout
import com.kingzcheung.xime.ui.menubar.ToolbarCustomizeView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** boss 2026-12-22 真机：定制栏图标右上角减号点不动。命中区放大后点减号（包括偏一点）要能拿下来。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "sw390dp-w390dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolbarCustomizeRemoveTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun tappingTheMinusBadgeRemovesTheButton() {
        var layout by mutableStateOf(QuickActionLayout(
            listOf("settings", "translate", "emoji", "symbol"), listOf("settings", "emoji")))
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                ToolbarCustomizeView(
                    toolbarButtons = layout.toolbar,
                    menuButtons = layout.menu,
                    keyTextColor = Color.White,
                    backgroundColor = Color.Black,
                    accentColor = Color.Cyan,
                    keyBgColor = Color.DarkGray,
                    onUpdateQuickActions = { layout = it },
                    onDismiss = {},
                    modifier = Modifier.width(390.dp).height(600.dp),
                )
            }
        }
        rule.waitForIdle()
        // 减号命中区至少 36dp，手指点偏不落死区。
        val badge = rule.onNodeWithTag("quick-action-remove:emoji", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("minus hit area too small: $badge", badge.width >= 36f && badge.height >= 36f)
        rule.onNodeWithTag("quick-action-remove:emoji", useUnmergedTree = true).performTouchInput { click() }
        rule.runOnIdle {
            assertEquals(listOf("settings", "translate", "symbol"), layout.toolbar)
        }
    }

    @Test fun directHorizontalDragReordersTopRow() {
        var layout by mutableStateOf(QuickActionLayout(
            listOf("settings", "translate", "emoji", "symbol"), listOf("settings", "emoji")))
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                ToolbarCustomizeView(
                    toolbarButtons = layout.toolbar, menuButtons = layout.menu,
                    keyTextColor = Color.White, backgroundColor = Color.Black,
                    accentColor = Color.Cyan, keyBgColor = Color.DarkGray,
                    onUpdateQuickActions = { layout = it }, onDismiss = {},
                    modifier = Modifier.width(390.dp).height(600.dp))
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("quick-action-top:translate", useUnmergedTree = true)
            .performTouchInput { swipeRight(startX = centerX, endX = centerX + 120f, durationMillis = 300) }
        rule.runOnIdle {
            assertEquals(listOf("settings", "emoji", "symbol", "translate"), layout.toolbar)
        }
    }
}
