package com.kingzcheung.xime.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.InputModes

/** Follow the two-level navigation instead of relying on every mode being in the globe menu. */
internal fun ComposeTestRule.chooseModeThroughLanguageAndPanel(id: String) {
    mainClock.autoAdvance = true
    waitForIdle()
    // 实体键盘浮条状态下语言键不在屏幕键盘上：先展开，再走语言菜单（见 awaitSoftKeyboard）。
    check(awaitSoftKeyboard()) { "屏幕键盘未展开，无法通过语言键切换到 $id" }
    val engine = RimeEngine.getInstance()
    val language = InputModes.languageOf(id)
    val globe = onAllNodesWithTag("language-key-control", useUnmergedTree = true).onLast()
    globe.performTouchInput { down(center) }
    waitUntil(15_000) { onAllNodesWithContentDescription("选择${language.displayName}").fetchSemanticsNodes().isNotEmpty() }
    val target = onNodeWithContentDescription("选择${language.displayName}").performScrollTo().fetchSemanticsNode()
    val key = globe.fetchSemanticsNode()
    globe.performTouchInput {
        moveTo(target.positionOnScreen + Offset(target.size.width / 2f, target.size.height / 2f) - key.positionOnScreen)
        up()
    }
    waitUntil(10_000) {
        if (id == InputModes.ENGLISH) engine.isAsciiMode()
        else !engine.isAsciiMode() && InputModes.languageOf(engine.getCurrentSchema()) == language
    }
    waitForIdle()
    if (id != InputModes.ENGLISH && engine.getCurrentSchema() != id) {
        // 「键盘选择」默认在豆包菜单里（menu-item:schema），不在工具栏上；旧名「输入方案」已改名。
        // 用户把「键盘选择」放上工具栏时直接点工具栏那个，否则展开菜单再点。
        if (onAllNodesWithContentDescription("键盘选择").fetchSemanticsNodes().isNotEmpty()) {
            onNodeWithContentDescription("键盘选择").performClick()
        } else {
            onNodeWithContentDescription("展开菜单").performClick()
            waitUntil(10_000) { onAllNodesWithTag("menu-item:schema", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("menu-item:schema", useUnmergedTree = true).performClick()
        }
        try {
            waitUntil(15_000) { onAllNodesWithTag("input-profile-panel", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: Throwable) {
            onAllNodes(isRoot()).fetchSemanticsNodes().indices.forEach { index ->
                println("MODE_NAVIGATION_ROOT $index " + onAllNodes(isRoot()).get(index).printToString())
            }
            throw failure
        }
        val profile = com.kingzcheung.xime.settings.InputProfiles.current(id)
        onNodeWithTag("panel-layout:${profile.layout.id}").performScrollTo().performClick()
        onNodeWithTag("panel-scheme:$id").performScrollTo().performClick()
        // 一点即切换，没有确认按钮。
        waitUntil(10_000) { engine.getCurrentSchema() == id && !engine.isAsciiMode() }
    }
    waitForIdle()
}
