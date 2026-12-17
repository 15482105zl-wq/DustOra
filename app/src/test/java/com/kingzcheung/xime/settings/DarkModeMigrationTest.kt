package com.kingzcheung.xime.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 深浅默认改跟随系统（2）的迁移：老用户没存过深浅的保持深色（1），
 * 新装默认跟随系统（2），谁显式选过都不动。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class DarkModeMigrationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = SettingsPreferences.getPrefsPublic(context)

    @Before fun before() {
        prefs.edit().clear().commit()
        SettingsPreferences.defaultDarkMode = 2
    }

    @After fun after() {
        prefs.edit().clear().commit()
        SettingsPreferences.defaultDarkMode = 2
    }

    @Test fun oldUserWithoutStoredDarkModeStaysDark() {
        // 老用户标记在、没存过 dark_mode（以前靠默认深色）。
        prefs.edit().putBoolean("cyime_soft_blue_v1", true).commit()
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals(1, SettingsPreferences.getDarkMode(context))
        assertTrue(prefs.contains("dark_mode"))
        // 再跑一次不翻。
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals(1, SettingsPreferences.getDarkMode(context))
    }

    @Test fun freshInstallDefaultsToFollowSystem() {
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals(2, SettingsPreferences.getDarkMode(context))
        // 新装不写死 dark_mode，靠默认值跟随系统。
        assertFalse(prefs.contains("dark_mode"))
    }

    @Test fun explicitChoiceIsNeverChanged() {
        // 老用户显式选了浅色。
        prefs.edit().putBoolean("cyime_soft_blue_v1", true).putInt("dark_mode", 0).commit()
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals(0, SettingsPreferences.getDarkMode(context))
        // 老用户显式选了跟随系统。
        prefs.edit().putInt("dark_mode", 2).commit()
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals(2, SettingsPreferences.getDarkMode(context))
        // 新装前已有显式值（如备份恢复）：不覆盖。
        prefs.edit().clear().putInt("dark_mode", 1).commit()
        SettingsPreferences.applyForkThemeDefaults(context)
        assertEquals(1, SettingsPreferences.getDarkMode(context))
    }
}
