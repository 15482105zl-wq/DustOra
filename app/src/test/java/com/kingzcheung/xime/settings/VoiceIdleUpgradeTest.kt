package com.kingzcheung.xime.settings

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.runtime.adaptation.PerformanceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 12-14 用户「CyIME 占了 1G 多内存」：旧中配用完语音留 30 分钟。升级时旧中配值换成新中配，别的值不动。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class VoiceIdleUpgradeTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("voice_idle_upgrade_test", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
    private val refinerKey = SettingsPreferences.KEY_STT_REFINER_IDLE_MINUTES
    private val engineKey = SettingsPreferences.KEY_STT_ENGINE_IDLE_MINUTES
    private val medium = PerformanceProfile.presets.getValue(PerformanceTier.MEDIUM)

    private fun stored(refiner: Int, engine: Int) {
        prefs.edit().putInt(refinerKey, refiner).putInt(engineKey, engine).commit()
    }

    @Test fun oldMediumValuesBecomeTheNewMediumOnce() {
        stored(PerformanceProfile.OLD_MEDIUM_REFINER_MINUTES, PerformanceProfile.OLD_MEDIUM_ENGINE_MINUTES)
        PerformanceProfile.fitVoiceIdleOnUpgrade(prefs)
        assertEquals(medium.speechRefinerIdleMinutes, prefs.getInt(refinerKey, -1))
        assertEquals(medium.speechEngineIdleMinutes, prefs.getInt(engineKey, -1))
        assertFalse(prefs.getBoolean(SettingsPreferences.KEY_STT_KEEP_ENGINE_ALIVE, true))
        // 只做一次：之后用户自己调回 5 / 30，不会再被改。
        stored(PerformanceProfile.OLD_MEDIUM_REFINER_MINUTES, PerformanceProfile.OLD_MEDIUM_ENGINE_MINUTES)
        PerformanceProfile.fitVoiceIdleOnUpgrade(prefs)
        assertEquals(PerformanceProfile.OLD_MEDIUM_ENGINE_MINUTES, prefs.getInt(engineKey, -1))
    }

    @Test fun otherValuesAreKept() {
        for ((refiner, engine) in listOf(1 to 1, 30 to 0, 5 to 60, 10 to 30, 0 to 0)) {
            prefs.edit().clear().commit()
            stored(refiner, engine)
            PerformanceProfile.fitVoiceIdleOnUpgrade(prefs)
            assertEquals("$refiner/$engine", refiner, prefs.getInt(refinerKey, -1))
            assertEquals("$refiner/$engine", engine, prefs.getInt(engineKey, -1))
        }
    }

    @Test fun neverSetStaysUnset() {
        PerformanceProfile.fitVoiceIdleOnUpgrade(prefs)
        assertFalse(prefs.contains(engineKey))
        assertFalse(prefs.contains(refinerKey))
    }

    @Test fun firstRunEngineIdleDefaultByMemory() {
        val gib = 1024L * 1024 * 1024
        // 16GB 新装、可用够：永不；8GB：30 分钟；低配：10 分钟。
        assertEquals(0, PerformanceProfile.defaultEngineIdleMinutes(PerformanceTier.HIGH, 16 * gib, 8 * gib))
        assertEquals(0, PerformanceProfile.defaultEngineIdleMinutes(PerformanceTier.MEDIUM, 12 * gib, 4 * gib))
        assertEquals(30, PerformanceProfile.defaultEngineIdleMinutes(PerformanceTier.MEDIUM, 8 * gib, 4 * gib))
        assertEquals(30, PerformanceProfile.defaultEngineIdleMinutes(PerformanceTier.MEDIUM, 16 * gib, 2 * gib))
        assertEquals(10, PerformanceProfile.defaultEngineIdleMinutes(PerformanceTier.LOW, 4 * gib, 1 * gib))
    }

    @Test fun storedTenMinutesIsNeverOverwritten() {
        stored(5, 10)
        PerformanceProfile.fitVoiceIdleOnUpgrade(prefs)
        assertEquals(10, prefs.getInt(engineKey, -1))
    }

    @Test fun theNewMediumDefaultsToThirtyMinutes() {
        // boss 2026-12-22：默认空闲 30 分钟全部释放，少撞冷启动；老用户存过的值不覆盖（见 otherValuesAreKept）。
        assertEquals(30, medium.speechEngineIdleMinutes)
        assertEquals(PerformanceTier.MEDIUM, PerformanceProfile.matching(medium))
    }
}
