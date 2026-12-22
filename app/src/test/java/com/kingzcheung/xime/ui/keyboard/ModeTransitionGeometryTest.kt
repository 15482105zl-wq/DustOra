package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 单手/悬浮/正常互转的几何与模式状态（boss 2026-12-23）。
 * 服务层入口：toggleOneHandedMode（悬浮→单手、单手→正常）、
 * restoreKeyboardDisplayMode（单手→悬浮先回正常几何、悬浮贴底→正常）。 */
class ModeTransitionGeometryTest {
    private val host = 390

    @Test fun floatingToOneHandedDocksNarrowerThanHost() {
        val target = computeOneHandedTarget(host, OneHandedSide.RIGHT)
        assertNotNull(target)
        target!!
        assertTrue(target.widthDp in 1 until host)
        assertTrue(target.offsetXDp > 0)
        assertEquals(target.widthDp, oneHandedDockedWidth(host, target.widthDp, target.offsetXDp))
    }

    @Test fun oneHandedToFloatingResetsFixedGeometryToNormal() {
        // restoreKeyboardDisplayMode(enabled=true) from one-handed writes fixed 0/0
        // before floating, so docking later lands on normal, not one-handed.
        val (width, offset) = oneHandedReturnFixedGeometry(host, OneHandedReturn.DEFAULT)
        assertEquals(0, width)
        assertEquals(0, offset)
        assertNull(oneHandedDockedWidth(host, width, offset))
    }

    @Test fun floatingDockedToBottomLandsNormalNotOneHanded() {
        // After one-handed -> floating reset, fixed geometry is 0/0; docking
        // floating to the bottom restores that normal geometry.
        assertNull(oneHandedDockedWidth(host, 0, 0))
        val (width, offset) = oneHandedReturnFixedGeometry(host, OneHandedReturn.DEFAULT)
        assertEquals(0 to 0, width to offset)
    }

    @Test fun oneHandedToNormalRestoresFullWidthCentered() {
        val target = computeOneHandedTarget(host, OneHandedSide.LEFT)!!
        assertEquals(target.widthDp, oneHandedDockedWidth(host, target.widthDp, target.offsetXDp))
        val (width, offset) = oneHandedReturnFixedGeometry(host, OneHandedReturn.DEFAULT)
        assertEquals(0, width)
        assertEquals(0, offset)
        assertNull(oneHandedDockedWidth(host, width, offset))
    }
}
