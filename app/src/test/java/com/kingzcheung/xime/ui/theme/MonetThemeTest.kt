package com.kingzcheung.xime.ui.theme

import android.app.Application
import android.content.Context
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.viewmodel.OFFERED_THEMES
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * 莫奈取色加回配色方案（用户 11-03）：Android 12+ 才有，排在黑白后面、纯色前面；
 * 默认主题不变；能做「我的图片」的底，换壁纸后图片还在。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class MonetThemeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = SettingsPreferences.getPrefsPublic(context)

    @After fun clear() {
        prefs.edit().remove("keyboard_theme").remove("custom_theme_image_src")
            .remove("custom_theme_image_base").remove("custom_theme_image_placement").commit()
        File(SchemaManager.getRimeDir(context), "themes").listFiles()
            ?.filter { it.name.startsWith("custom-keyboard-bg-") }?.forEach { it.delete() }
        KeyboardThemes.reload(context)
    }

    @Test fun slimListKeepsOnlySixSkins() {
        KeyboardThemes.reload(context)
        // 没选背景图时列表就是六套内置皮肤，没有「我的图片」。
        assertEquals(listOf(PureBlackTheme.ID, "ios", "dustan_glow",
            "dustan_liquid_glass", "dustan_aurora", "dustan_ink"),
            KeyboardThemes.themes.map { it.id })
        assertEquals(KeyboardThemes.themes.map { it.id }.toSet(), OFFERED_THEMES)
        assertFalse(KeyboardThemes.themes.any { it.id == DynamicThemes.THEME_ID })
    }

    @Test fun dynamicThemeIsNoLongerOffered() {
        KeyboardThemes.reload(context)
        assertFalse(KeyboardThemes.themes.any { it.id == DynamicThemes.THEME_ID })
        // 以前选过莫奈取色的，取不到就回退到默认黑白。
        assertEquals(PureBlackTheme.ID, KeyboardThemes.getThemeById(DynamicThemes.THEME_ID).id)
    }

    @Test fun defaultThemeIsUnchangedAndAChosenMonetIsKept() {
        prefs.edit().remove("keyboard_theme").commit()
        assertEquals(SettingsPreferences.defaultKeyboardTheme, SettingsPreferences.getKeyboardTheme(context))
        assertFalse(SettingsPreferences.defaultKeyboardTheme == DynamicThemes.THEME_ID)
        prefs.edit().putString("keyboard_theme", DynamicThemes.THEME_ID).commit()
        assertEquals(DynamicThemes.THEME_ID, SettingsPreferences.getKeyboardTheme(context))
        assertEquals(DynamicThemes.THEME_ID, prefs.getString("keyboard_theme", null))
    }

    @Test fun customImageCanUseMonetAsItsBaseAndIsNotItselfRebuiltFromTheWallpaper() {
        KeyboardThemes.reload(context)
        val file = File(SchemaManager.getRimeDir(context), "themes/custom-keyboard-bg-1.jpg")
        file.parentFile!!.mkdirs()
        file.writeBytes(byteArrayOf(1))
        prefs.edit().putString("custom_theme_image_src", "themes/custom-keyboard-bg-1.jpg")
            .putString("custom_theme_image_base", DynamicThemes.THEME_ID).commit()
        // 精简版：reload 不再把莫奈取色放进列表，这里直接拼一个含莫奈的列表再测。
        val themes = KeyboardThemes.themes + listOfNotNull(DynamicThemes.create(context))
        val monet = themes.first { it.id == DynamicThemes.THEME_ID }
        val custom = CustomImageTheme.build(context, themes)!!
        assertEquals(CustomImageTheme.ID, custom.id)
        assertEquals(DynamicThemes.THEME_ID, CustomImageTheme.baseThemeId)
        assertEquals(monet.keyBgLight, custom.keyBgLight)
        assertEquals(monet.keyTextColorDark, custom.keyTextColorDark)
        assertEquals((monet.keyboardBgLight.toArgb() and 0xFFFFFF).toLong(), custom.keyboardBackground!!.overlayColor)
        // 快照：不能被 refreshDynamicSchemes 当成动态主题整体重建（会丢图片），取色仍按完整主题。
        assertFalse(custom.isDynamic)
        assertTrue(custom.useThemeColors)
    }

    @Test fun importedThemesKeepTheirOldColourRuleUnderACustomImage() {
        KeyboardThemes.reload(context)
        val file = File(SchemaManager.getRimeDir(context), "themes/custom-keyboard-bg-2.jpg")
        file.parentFile!!.mkdirs()
        file.writeBytes(byteArrayOf(2))
        prefs.edit().putString("custom_theme_image_src", "themes/custom-keyboard-bg-2.jpg")
            .putString("custom_theme_image_base", "dustan_glow").commit()
        val themes = KeyboardThemes.themes.filter { it.id != CustomImageTheme.ID }
        val base = themes.first { it.id == "dustan_glow" }
        assertEquals(base.useThemeColors, CustomImageTheme.build(context, themes)!!.useThemeColors)
    }

    @Test fun customYamlEntryNamedDynamicIsNotDuplicated() {
        val custom = DynamicThemes.create(context, DynamicThemes.THEME_ID, "我的动态")!!
        val list = KeyboardThemes.withDynamicTheme(context, listOf(PureBlackTheme.create(), custom))
        assertEquals(1, list.count { it.id == DynamicThemes.THEME_ID })
    }
}

/** Android 12 以下没有系统取色：列表里不出现，以前选过的回到柔和蓝。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [30], application = Application::class)
class MonetThemeOldAndroidTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @After fun clear() {
        SettingsPreferences.getPrefsPublic(context).edit().remove("keyboard_theme").commit()
    }

    @Test fun hiddenBeforeAndroid12() {
        KeyboardThemes.reload(context)
        assertFalse(KeyboardThemes.themes.any { it.id == DynamicThemes.THEME_ID })
        assertEquals(PureBlackTheme.ID, KeyboardThemes.getThemeById(DynamicThemes.THEME_ID).id)
    }

    // 精简改版：柔和蓝已不在皮肤列表里，存过的莫奈取色在 Android 12 以下回退到默认黑白。
    @Test fun storedMonetFallsBackToPureBlack() {
        SettingsPreferences.getPrefsPublic(context).edit().putString("keyboard_theme", DynamicThemes.THEME_ID).commit()
        assertEquals(PureBlackTheme.ID, SettingsPreferences.getKeyboardTheme(context))
    }
}
