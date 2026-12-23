package com.kingzcheung.xime.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickActionLayoutTest {
    @Test fun existingToolbarIsKeptAndDefaultMenuIsDoubaoTwelve() {
        val toolbar = listOf("schema", "emoji", "ocr", "clipboard")
        val layout = QuickActionLayout.normalize(toolbar, QuickActionLayout.defaultMenu(toolbar))
        assertEquals(toolbar, layout.toolbar)
        // 豆包式 12 项原样排（超级联想已删），不再因为已在工具栏上就从菜单里拿掉（快览行和面板两处都放）。
        assertEquals(listOf("voice", "emoji", "schema", "smart_tidy", "phrases", "clipboard", "arrange", "handwriting_lookup",
            "translate", "traditional", "float", "settings", "help"),
            layout.menu.filter { it !in ToolbarButton.LAYOUT_GESTURES.map { g -> g.id } })
        // 字幕是插件的按钮：新装的默认菜单里没有，装了字幕插件才放进去。
        assertTrue("caption" !in QuickActionLayout.defaultMenu(emptyList()))
        // 拂动圆盘不默认放（boss 2026-12-24），留在定制编辑页可加。
        assertTrue("flick_disc" !in QuickActionLayout.defaultMenu(emptyList()))
    }

    @Test fun toolbarAndMenuMayShareAnEntryAndSettingsCannotBeRemoved() {
        val layout = QuickActionLayout.normalize(listOf("emoji", "emoji", "glass"), listOf("glass", "ocr"))
        assertEquals(listOf("emoji", "glass"), layout.toolbar)
        // 豆包式：菜单可以和工具栏放同一个入口（快览行的项在面板里也出现）。
        assertEquals(listOf("glass", "ocr", "settings"), layout.menu)
    }

    @Test fun bottomRowStaysExclusiveWithToolbarAndMenu() {
        val layout = QuickActionLayout.normalize(listOf("emoji"), listOf("ocr", "sound"), listOf("ocr", "glass"))
        assertEquals(listOf("emoji"), layout.toolbar)
        assertEquals(listOf("sound", "settings"), layout.menu)
        assertEquals(listOf("ocr", "glass"), layout.bottom)
    }

    @Test fun draggingAcrossDividersMovesBetweenToolbarMenuAndUnused() {
        val start = QuickActionLayout(listOf("emoji", "voice"), listOf("settings", "sound"))
        val order = start.editorOrder(listOf("emoji", "voice", "settings", "sound", "glass", "ocr"))
        assertEquals(listOf("emoji", "voice", "#menu", "settings", "sound", "#unused", "glass", "ocr"), order)
        // voice down into the menu, glass up onto the toolbar, settings dropped into unused.
        val edited = listOf("emoji", "glass", "#menu", "voice", "sound", "#unused", "settings", "ocr")
        val layout = QuickActionLayout.fromEditorOrder(edited)
        assertEquals(listOf("emoji", "glass"), layout.toolbar)
        assertEquals(listOf("voice", "sound", "settings"), layout.menu)
        assertTrue("unused entries are not stored", "ocr" !in layout.toolbar + layout.menu)
    }

    /** 排列页只列当前键盘会出现的入口；别的键盘专用的入口保存后仍在原来的区和位置。 */
    @Test fun hiddenEntriesKeepTheirPlaceWhenArrangingInAnotherLayout() {
        val saved = QuickActionLayout(listOf("schema", "emoji"), listOf("settings", "t9_flick", "sound", "flick_disc", "arrange"))
        val hidden = setOf("t9_flick", "flick_disc")
        // 在 26 键里排列：只看到 settings/sound/arrange，把 sound 拖到最前，emoji 拖进菜单
        val edited = QuickActionLayout(listOf("schema"), listOf("sound", "emoji", "settings", "arrange"))
        val result = QuickActionLayout.restoreHidden(edited, saved, hidden)
        assertEquals(listOf("schema"), result.toolbar)
        assertEquals(listOf("sound", "t9_flick", "emoji", "flick_disc", "settings", "arrange"), result.menu)
        // 什么都不动时保存，原样不变
        assertEquals(saved, QuickActionLayout.restoreHidden(
            QuickActionLayout(saved.toolbar, saved.menu - hidden), saved, hidden))
    }

    /** 定制工具栏点选：灰格子点一下加到工具栏末尾，蓝格子再点拿下来；菜单原样留着。 */
    @Test fun togglingToolbarItemAddsToEndAndRemovesAgain() {
        val start = QuickActionLayout(listOf("traditional", "clipboard"), listOf("voice", "emoji", "arrange", "settings"))
        val added = QuickActionLayout.toggleToolbar(start, "emoji")
        assertEquals(listOf("traditional", "clipboard", "emoji"), added.toolbar)
        assertEquals(start.menu, added.menu)
        val removed = QuickActionLayout.toggleToolbar(added, "clipboard")
        assertEquals(listOf("traditional", "emoji"), removed.toolbar)
        assertEquals(start.menu, removed.menu)
        // 底部按钮栏与工具栏互斥：加进工具栏就从底部拿掉
        val withBottom = QuickActionLayout(listOf("emoji"), listOf("settings"), listOf("phrases"))
        val moved = QuickActionLayout.toggleToolbar(withBottom, "phrases")
        assertEquals(listOf("emoji", "phrases"), moved.toolbar)
        assertEquals(emptyList<String>(), moved.bottom)
    }

    /** 设置/定制工具栏能从工具栏拿下来（boss 2026-12-23）；别处没有时自动进菜单保入口。 */
    @Test fun settingsAndArrangeCanBeToggledOffAndLandInMenu() {
        val only = QuickActionLayout(listOf("settings", "arrange"), listOf("emoji"))
        val noSettings = QuickActionLayout.toggleToolbar(only, "settings")
        assertEquals(listOf("arrange"), noSettings.toolbar)
        assertEquals(listOf("emoji", "settings"), noSettings.menu)
        val noArrange = QuickActionLayout.toggleToolbar(only, "arrange")
        assertEquals(listOf("settings"), noArrange.toolbar)
        assertEquals(listOf("emoji", "arrange"), noArrange.menu)
        val alsoInMenu = QuickActionLayout(listOf("settings", "arrange"), listOf("settings", "arrange"))
        assertEquals(listOf("arrange"), QuickActionLayout.toggleToolbar(alsoInMenu, "settings").toolbar)
        assertEquals(listOf("settings"), QuickActionLayout.toggleToolbar(alsoInMenu, "arrange").toolbar)
    }

    /** 旧数据升级：已保存的工具栏/菜单读出来原样不变，点选只动被点的那一项。 */
    @Test fun savedLayoutSurvivesUpgradeAndToggleOnlyTouchesOneItem() {
        val saved = QuickActionLayout.normalize(
            listOf("schema", "emoji", "ocr", "clipboard"),
            listOf("voice", "emoji", "arrange", "settings"))
        assertEquals(listOf("schema", "emoji", "ocr", "clipboard"), saved.toolbar)
        val toggled = QuickActionLayout.toggleToolbar(saved, "voice")
        assertEquals(saved.toolbar + "voice", toggled.toolbar)
        assertEquals(saved.menu, toggled.menu)
        assertEquals(saved, QuickActionLayout.toggleToolbar(toggled, "voice"))
    }

    @Test fun enabledPluginButtonGoesIntoMenuBeforeArrange() {
        val plugin = "com.example.plugin:open"
        val menu = listOf("settings", "ocr", "arrange")
        assertEquals(listOf("settings", "ocr", plugin, "arrange"),
            QuickActionLayout.withPluginButtons(listOf("emoji"), menu, listOf(plugin)))
        // 已经在工具栏或菜单里的不动，也不重复
        assertEquals(menu, QuickActionLayout.withPluginButtons(listOf(plugin), menu, listOf(plugin)))
        assertEquals(listOf("settings", plugin), QuickActionLayout.withPluginButtons(emptyList(), listOf("settings", plugin), listOf(plugin)))
        // 菜单里没有「排列」就放最后
        assertEquals(listOf("settings", plugin), QuickActionLayout.withPluginButtons(emptyList(), listOf("settings"), listOf(plugin, "")))
    }
}
