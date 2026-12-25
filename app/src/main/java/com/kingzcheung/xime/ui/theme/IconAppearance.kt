package com.kingzcheung.xime.ui.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.kingzcheung.xime.platform.AndroidPlatform
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 键盘视觉样式与换主题时的字幕图标刷新。
 *
 * 桌面图标固定一个入口（声波键帽），不再提供图标设置：切换别名会让系统结束
 * 正开在旧入口上的设置页（上游已知问题 GitHub #120），旧样式图标也是上游品牌图。
 */
object IconAppearance {
    fun setKeyboardStyle(context: Context, style: VisualStyle) {
        // 不切桌面图标别名：入口固定，换视觉样式只换键盘材质。
        SettingsPreferences.getPrefsPublic(context).edit()
            .putString(SettingsPreferences.KEY_VISUAL_STYLE, style.id).apply()
        // 图标可以是玻璃、毛玻璃；键盘材质只画还在提供的三种。
        VisualStyles.current = VisualStyle.forKeyboard(style)
    }

    /** 换键盘主题后：字幕快捷方式的颜色跟随（原地更新，不会跳位）。 */
    fun onKeyboardThemeChanged(context: Context, themeId: String) {
        runCatching { com.kingzcheung.xime.ui.caption.CaptionLauncherIcon.refresh(context, themeId) }
    }
}

/** 键盘主题 → 字幕图标配色（与 IconLab designs/cyime-caption.json 的配色同名）。 */
object ThemeIconColors {
    val ids = listOf("lavender", "softblue", "sakura", "sunset", "aurora", "mint", "cream", "desert", "mono", "glow", "ios")

    fun forTheme(themeId: String): String = when (themeId) {
        SoftBlueTheme.ID -> "softblue"
        PureBlackTheme.ID, TransparentGlassTheme.ID -> "mono"
        "sakura_pink" -> "sakura"
        "sunset_gradient" -> "sunset"
        "aurora_gradient" -> "aurora"
        "mint_green" -> "mint"
        "cream_beige" -> "cream"
        "olivcelso_desert" -> "desert"
        "dustan_glow" -> "glow"
        "ios" -> "ios"
        "dustan_liquid_glass" -> "softblue"
        "dustan_aurora" -> "aurora"
        "dustan_ink" -> "cream"
        CustomImageTheme.ID -> forTheme(CustomImageTheme.baseThemeId)
        else -> "lavender"
    }
}

/**
 * 桌面入口固定为 [DEFAULT_ENTRY]。旧版的样式/主题色别名仍在清单里声明（默认禁用、
 * 图标已统一成声波键帽）：直接删声明会让桌面上指向别名的快捷方式变成死图标，
 * 保留声明则迁移时能把它们关掉、只留默认入口，升级用户不会没桌面图标。
 */
object LauncherIcons {
    const val DEFAULT_ENTRY = "com.kingzcheung.xime.launcher.IconOriginal"

    val LEGACY_ENTRIES = listOf(
        "IconNeon", "IconGlass", "IconFacet", "IconFrost",
        "IconOriginalBare", "IconNeonBare", "IconGlassBare", "IconFacetBare", "IconFrostBare",
        "IconThemeLavender", "IconThemeSoftblue", "IconThemeSakura", "IconThemeSunset",
        "IconThemeAurora", "IconThemeMint", "IconThemeCream", "IconThemeDesert",
        "IconThemeMono", "IconThemeGlow", "IconThemeIos",
    ).map { "com.kingzcheung.xime.launcher.$it" }

    /**
     * 迁移要改的组件状态：默认入口启用、旧别名禁用。
     * [current] 是各组件现在的启用状态；DEFAULT 表示没被改过，按清单声明算
     * （默认入口清单里是启用的，旧别名是禁用的），不用动。
     */
    internal fun migrationChanges(current: Map<String, Int>): Map<String, Int> {
        val changes = mutableMapOf<String, Int>()
        val defaultState = current[DEFAULT_ENTRY] ?: PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        if (defaultState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
            changes[DEFAULT_ENTRY] = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        LEGACY_ENTRIES.forEach { name ->
            if (current[name] == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                changes[name] = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
        }
        return changes
    }

    /** 应用启动时调用：切换过图标的升级用户只留默认入口。已是默认状态时什么都不做。 */
    fun ensureDefaultEntry(context: Context) {
        val pm = context.packageManager
        val names = listOf(DEFAULT_ENTRY) + LEGACY_ENTRIES
        val current = names.associateWith {
            pm.getComponentEnabledSetting(ComponentName(context.packageName, it))
        }
        val changes = migrationChanges(current)
        if (changes.isEmpty()) return
        if (AndroidPlatform.batchComponentState) {
            pm.setComponentEnabledSettings(changes.map { (name, state) ->
                PackageManager.ComponentEnabledSetting(
                    ComponentName(context.packageName, name), state, PackageManager.DONT_KILL_APP)
            })
        } else {
            // Never disable the last launcher entry before its replacement is available.
            changes[DEFAULT_ENTRY]?.let { state ->
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, DEFAULT_ENTRY), state, PackageManager.DONT_KILL_APP)
            }
            changes.filterKeys { it != DEFAULT_ENTRY }.forEach { (name, state) ->
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, name), state, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
