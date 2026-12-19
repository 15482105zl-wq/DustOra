package com.kingzcheung.xime.service

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A6 + A1/A2/A3 静态守卫（2.0.23）。 */
class PanelReturnTest {
    @Test fun panelCommitEchoIgnored() {
        assertFalse(PanelReturn.shouldCloseOnSelection(true, false, 3, 3, 8, 8, selfCommitEcho = true))
    }
    @Test fun externalCaretMoveCloses() {
        assertTrue(PanelReturn.shouldCloseOnSelection(true, false, 8, 8, 2, 2, selfCommitEcho = false))
    }
    @Test fun internalFocusKeepsPanel() {
        assertFalse(PanelReturn.shouldCloseOnSelection(true, true, 8, 8, 2, 2, selfCommitEcho = false))
        assertFalse(PanelReturn.shouldCloseOnViewClicked(true, true))
    }
    @Test fun viewClickedCloses() {
        assertTrue(PanelReturn.shouldCloseOnViewClicked(true, false))
        assertFalse(PanelReturn.shouldCloseOnViewClicked(false, false))
    }
    @Test fun noCaretChangeKeepsPanel() {
        assertFalse(PanelReturn.shouldCloseOnSelection(true, false, 5, 5, 5, 5, selfCommitEcho = false))
    }

    private fun src(path: String) = File("src/main/java/com/kingzcheung/xime/$path").readText()

    @Test fun startupSweepIsSynchronousBeforeDownloads() {
        val app = src("XimeApplication.kt")
        assertTrue(app.contains("StorageHousekeeping.sweepAtStartup(this, applicationScope)"))
        assertFalse(app.contains("launch { com.kingzcheung.xime.settings.StorageHousekeeping.sweepAtStartup"))
        assertTrue(app.indexOf("sweepAtStartup") < app.indexOf("DefaultModelInstaller.start"))
    }
    @Test fun directBootHasNoRobolectricInProduction() {
        assertFalse(src("platform/DirectBoot.kt").contains("org.robolectric"))
    }
    @Test fun promoteRunsFullInit() {
        val svc = src("service/XimeInputMethodService.kt")
        // promote -> initializeUnlockedService -> TypingStats/TypoReports/Association(via predictionManager)
        assertTrue(svc.contains("TypingStats.init(this)"))
        assertTrue(svc.contains("TypoReports.init(this)"))
        assertTrue(svc.contains("initAssociationEngine()"))
    }
}
