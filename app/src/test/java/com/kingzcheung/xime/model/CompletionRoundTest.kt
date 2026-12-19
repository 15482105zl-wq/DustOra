package com.kingzcheung.xime.model

import com.kingzcheung.xime.ui.keyboard.SpaceHoldAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 2.0.24 补完轮守卫：A5 后台顺序、B1 登记表、C11 重复入口。 */
class CompletionRoundTest {
    private val choices = SetupMoreChoices(
        SpaceHoldAction.CURSOR,
        deleteSkipsAssociation = false,
        clearBeforeCursorOnly = false,
        textSize = TextSizeChoice.STANDARD,
        feedback = FeedbackChoice.SOUND_AND_VIBRATION,
        glass = false,
        autoPunctuation = false,
    )

    private fun src(path: String) = File("src/main/java/com/kingzcheung/xime/$path").readText()

    @Test fun shownRegistersSmartTidyAndCommonWords() {
        assertEquals(
            setOf(MoreExtra.SMART_TIDY, MoreExtra.COMMON_WORDS),
            SetupMore.shown(SetupMoreFacts(choices, sttEnabled = true)),
        )
        assertEquals(
            setOf(MoreExtra.COMMON_WORDS),
            SetupMore.shown(SetupMoreFacts(choices, sttEnabled = false)),
        )
        val guide = src("ui/settings/SetupGuideScreen.kt")
        assertTrue(guide.contains("MoreExtra.SMART_TIDY in SetupMore.shown(facts)"))
        assertTrue(guide.contains("MoreExtra.COMMON_WORDS in SetupMore.shown(facts)"))
        assertFalse(guide.contains("smartTidyShown"))
        assertFalse(guide.contains("shownExtras"))
    }

    @Test fun unlockDeferredWorkKeepsOrderAndSweepFirst() {
        val app = src("XimeApplication.kt")
        val sweep = app.indexOf("StorageHousekeeping.sweepAtStartup(this, applicationScope)")
        val schedule = app.indexOf("scheduleDeferredUnlockedWork()", sweep)
        assertTrue(sweep >= 0 && schedule > sweep)
        // 同步段不能再直接跑这四项；它们只在后台顺序函数里出现。
        val syncPart = app.substring(app.indexOf("internal fun ensureUnlockedInitialized()"), app.indexOf("private fun scheduleDeferredUnlockedWork()"))
        assertFalse(syncPart.contains("Feedbacks.init(this)"))
        assertFalse(syncPart.contains("ModelManager.loadCachedRemote(this)"))
        assertFalse(syncPart.contains("AppUpdater.init(this)"))
        assertFalse(syncPart.contains("DefaultModelInstaller.start(this)"))
        val deferred = app.substring(app.indexOf("private fun scheduleDeferredUnlockedWork()"))
        val order = listOf("Feedbacks.init", "ModelManager.loadCachedRemote", "AppUpdater.init", "DefaultModelInstaller.start")
            .map { deferred.indexOf(it) }
        assertTrue(order.all { it >= 0 })
        assertEquals(order.sorted(), order)
        // 首帧必需项仍同步。
        assertTrue(syncPart.contains("LanguagePreferences.initialize(this)"))
        assertTrue(syncPart.contains("AppFonts.initialize(this)"))
        assertTrue(syncPart.contains("KeyboardThemes.initFromConfig(this)"))
        assertTrue(syncPart.contains("ModelRuntime.attach(this)"))
    }

    @Test fun keyboardResizeHasOneSettingsEntrance() {
        val layout = src("ui/settings/LayoutDisplaySettingsScreen.kt")
        val more = src("ui/settings/MoreSettingsScreen.kt")
        assertFalse(layout.contains("SettingsRoutes.KeyboardResize"))
        assertFalse(layout.contains("title = \"尺寸与位置\""))
        assertTrue(layout.contains("title = \"底部留白与工具栏\""))
        assertEquals(1, Regex("SettingsRoutes\\.KeyboardResize").findAll(more).count())
        assertTrue(more.contains("底部留白都在里面"))
        assertFalse(more.contains("尺寸与位置都在里面"))
    }
}
