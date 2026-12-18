package com.kingzcheung.xime.ui.theme

import android.content.SharedPreferences
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences

internal val LocalSelectedCandidateWeight = androidx.compose.runtime.compositionLocalOf { FontWeight.Medium }

private fun hclColor(hue: Float, chroma: Float, lightness: Float): Color {
    val s = (chroma / 100f).coerceIn(0f, 1f)
    val l = (lightness / 100f).coerceIn(0f, 1f)
    return Color(ColorUtils.HSLToColor(floatArrayOf(hue, s, l)))
}

private fun deriveSecondaryHue(hue: Float): Float {
    return (hue + 30f) % 360f
}

private fun deriveTertiaryHue(hue: Float): Float {
    return (hue + 60f) % 360f
}

private fun hslOf(color: Color): FloatArray {
    val argb = color.toArgb()
    val h = FloatArray(3)
    ColorUtils.RGBToHSL(
        (argb shr 16) and 0xFF,
        (argb shr 8) and 0xFF,
        argb and 0xFF,
        h
    )
    return h
}

/** 两色的 WCAG 对比度。 */
internal fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance(); val lb = b.luminance()
    val hi = maxOf(la, lb); val lo = minOf(la, lb)
    return (hi + 0.05f) / (lo + 0.05f)
}

private fun blendToward(color: Color, target: Color, fraction: Float): Color = Color(
    red = color.red + (target.red - color.red) * fraction,
    green = color.green + (target.green - color.green) * fraction,
    blue = color.blue + (target.blue - color.blue) * fraction,
)

/**
 * 设置里小字、图标用的主题色（2.0.10 玻璃对比审计：iOS 蓝 007AFF 在浅底只有约 4.0，
 * 60 处小字不过 4.5）：浅色往黑加深、深色往白提亮，直到对设置卡片底色够 4.6。
 * 只改 Material primary（设置页用），键盘按键的强调色不走这里、不变。
 */
internal fun readablePrimary(seed: Color, dark: Boolean): Color {
    val background = if (dark) Color(0xFF2E2E33) else Color(0xFFE3EEF6)
    if (contrastRatio(seed, background) >= 4.6f) return seed
    val target = if (dark) Color.White else Color.Black
    var fraction = 0.05f
    while (fraction < 1f) {
        val candidate = blendToward(seed, target, fraction)
        if (contrastRatio(candidate, background) >= 4.6f) return candidate
        fraction += 0.05f
    }
    return target
}

/** 主题色底上（首页提示条、按钮）的字：黑白哪个对比高用哪个。 */
internal fun readableOnPrimary(primary: Color): Color =
    if (contrastRatio(Color.White, primary) >= contrastRatio(Color.Black, primary)) Color.White
    else Color.Black

private fun generateColorScheme(seed: Color, seedContainer: Color, dark: Boolean): ColorScheme {
    val primary = readablePrimary(seed, dark)
    val hsl = hslOf(seed)
    val hue = hsl[0]
    val sat = hsl[1]
    val p = sat.coerceAtMost(0.6f)

    if (dark) {
        return darkColorScheme(
            primary = primary,
            onPrimary = readableOnPrimary(primary),
            primaryContainer = seedContainer,
            onPrimaryContainer = hclColor(hue, p * 20f, 90f),
            secondary = hclColor(deriveSecondaryHue(hue), p * 40f, 80f),
            onSecondary = hclColor(deriveSecondaryHue(hue), p * 0f, 20f),
            secondaryContainer = hclColor(deriveSecondaryHue(hue), p * 30f, 30f),
            onSecondaryContainer = hclColor(deriveSecondaryHue(hue), p * 20f, 90f),
            tertiary = hclColor(deriveTertiaryHue(hue), p * 30f, 80f),
            onTertiary = hclColor(deriveTertiaryHue(hue), p * 0f, 20f),
            tertiaryContainer = hclColor(deriveTertiaryHue(hue), p * 20f, 30f),
            onTertiaryContainer = hclColor(deriveTertiaryHue(hue), p * 0f, 90f),
            background = hclColor(hue, 0f, 6f),
            surface = hclColor(hue, p * 5f, 6f),
            surfaceDim = hclColor(hue, p * 5f, 4f),
            surfaceBright = hclColor(hue, p * 5f, 14f),
            surfaceContainerLowest = hclColor(hue, p * 5f, 2f),
            surfaceContainerLow = hclColor(hue, p * 5f, 18f),
            surfaceContainer = hclColor(hue, p * 5f, 22f),
            surfaceContainerHigh = hclColor(hue, p * 5f, 26f),
            surfaceContainerHighest = hclColor(hue, p * 5f, 30f),
            onBackground = hclColor(hue, 0f, 90f),
            onSurface = hclColor(hue, 0f, 90f),
            surfaceVariant = hclColor(hue, p * 10f, 30f),
            onSurfaceVariant = hclColor(hue, 0f, 80f),
            outline = hclColor(hue, 0f, 60f),
            outlineVariant = hclColor(hue, 0f, 30f),
            inverseSurface = hclColor(hue, 0f, 90f),
            inverseOnSurface = hclColor(hue, 0f, 10f),
            inversePrimary = hclColor(hue, p * 80f, 40f),
            surfaceTint = seed
        )
    } else {
        return lightColorScheme(
            primary = primary,
            onPrimary = readableOnPrimary(primary),
            primaryContainer = seedContainer,
            onPrimaryContainer = hclColor(hue, p * 20f, 10f),
            secondary = hclColor(deriveSecondaryHue(hue), p * 40f, 40f),
            onSecondary = hclColor(deriveSecondaryHue(hue), p * 0f, 100f),
            secondaryContainer = hclColor(deriveSecondaryHue(hue), p * 30f, 90f),
            onSecondaryContainer = hclColor(deriveSecondaryHue(hue), p * 20f, 10f),
            tertiary = hclColor(deriveTertiaryHue(hue), p * 30f, 40f),
            onTertiary = hclColor(deriveTertiaryHue(hue), p * 0f, 100f),
            tertiaryContainer = hclColor(deriveTertiaryHue(hue), p * 20f, 90f),
            onTertiaryContainer = hclColor(deriveTertiaryHue(hue), p * 0f, 10f),
            background = hclColor(hue, 0f, 96f),
            onBackground = hclColor(hue, 0f, 10f),
            surface = hclColor(hue, p * 5f, 96f),
            surfaceDim = hclColor(hue, p * 5f, 92f),
            surfaceBright = hclColor(hue, p * 5f, 98f),
            surfaceContainerLowest = hclColor(hue, p * 5f, 99f),
            surfaceContainerLow = hclColor(hue, p * 5f, 94f),
            surfaceContainer = hclColor(hue, p * 5f, 92f),
            surfaceContainerHigh = hclColor(hue, p * 5f, 90f),
            surfaceContainerHighest = hclColor(hue, p * 5f, 86f),
            onSurface = hclColor(hue, 0f, 10f),
            surfaceVariant = hclColor(hue, p * 10f, 90f),
            onSurfaceVariant = hclColor(hue, 0f, 35f),
            outline = hclColor(hue, 0f, 50f),
            outlineVariant = hclColor(hue, 0f, 80f),
            inverseSurface = hclColor(hue, 0f, 20f),
            inverseOnSurface = hclColor(hue, 0f, 95f),
            inversePrimary = hclColor(hue, p * 80f, 80f),
            surfaceTint = seed
        )
    }
}

/**
 * 设置页清新薄荷配色（boss 批准模板）：浅色薄荷底、白卡、深绿字；
 * 深色深绿底、深绿卡、白字。只给设置页用，不跟键盘皮肤走，键盘配色不变。
 * 浅色 primary 用加深的薄荷绿 #117350：模板亮薄荷 #2FBF8F 当小字在浅底只有约 2.1，
 * 过不了 4.5；亮薄荷留给 tertiary 和深色 primary（深底上约 6.0，够用）。
 */
internal fun settingsMintColorScheme(dark: Boolean): ColorScheme =
    if (dark) darkColorScheme(
        primary = Color(0xFF2FBF8F),
        onPrimary = Color(0xFF0B1F18),
        primaryContainer = Color(0xFF17493A),
        onPrimaryContainer = Color(0xFFCFF3E2),
        secondary = Color(0xFF8FD8BB),
        onSecondary = Color(0xFF0B1F18),
        secondaryContainer = Color(0xFF1D4A3A),
        onSecondaryContainer = Color(0xFFD8EDE2),
        tertiary = Color(0xFF2FBF8F),
        onTertiary = Color(0xFF0B1F18),
        tertiaryContainer = Color(0xFF17493A),
        onTertiaryContainer = Color(0xFFCFF3E2),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF0B1F18),
        onBackground = Color.White,
        surface = Color(0xFF0B1F18),
        onSurface = Color.White,
        surfaceVariant = Color(0xFF1A3A2E),
        onSurfaceVariant = Color(0xFFB9D6C6),
        surfaceDim = Color(0xFF081711),
        surfaceBright = Color(0xFF1D4839),
        surfaceContainerLowest = Color(0xFF071511),
        surfaceContainerLow = Color(0xFF0D261D),
        surfaceContainer = Color(0xFF102B21),
        surfaceContainerHigh = Color(0xFF123128),
        surfaceContainerHighest = Color(0xFF1A4033),
        outline = Color(0xFF5E8572),
        outlineVariant = Color(0xFF2A4A3C),
        inverseSurface = Color(0xFFE6F4EC),
        inverseOnSurface = Color(0xFF123B2A),
        inversePrimary = Color(0xFF117350),
        surfaceTint = Color(0xFF2FBF8F),
    ) else lightColorScheme(
        primary = Color(0xFF117350),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFCDEEDD),
        onPrimaryContainer = Color(0xFF123B2A),
        secondary = Color(0xFF3E7A63),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFD8EDE2),
        onSecondaryContainer = Color(0xFF123B2A),
        tertiary = Color(0xFF2FBF8F),
        onTertiary = Color(0xFF123B2A),
        tertiaryContainer = Color(0xFFD2F2E3),
        onTertiaryContainer = Color(0xFF123B2A),
        error = Color(0xFFB3261E),
        onError = Color.White,
        errorContainer = Color(0xFFF9DEDC),
        onErrorContainer = Color(0xFF410E0B),
        background = Color(0xFFE6F4EC),
        onBackground = Color(0xFF123B2A),
        surface = Color.White,
        onSurface = Color(0xFF123B2A),
        surfaceVariant = Color(0xFFDCEFE4),
        onSurfaceVariant = Color(0xFF47685A),
        surfaceDim = Color(0xFFD9EBE0),
        surfaceBright = Color.White,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF2F9F4),
        surfaceContainer = Color(0xFFEAF5EE),
        surfaceContainerHigh = Color(0xFFE2F1E8),
        surfaceContainerHighest = Color(0xFFD6E9DC),
        outline = Color(0xFF6E8F7E),
        outlineVariant = Color(0xFFC2DCCB),
        inverseSurface = Color(0xFF123B2A),
        inverseOnSurface = Color(0xFFE6F4EC),
        inversePrimary = Color(0xFF2FBF8F),
        surfaceTint = Color(0xFF2FBF8F),
    )

@Composable
fun XimeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    themeId: String? = null,
    /** 设置页专用：Material 配色固定清新薄荷，不跟键盘皮肤走；键盘调色板照常给预览用。 */
    settingsMint: Boolean = false,
    /** 只给设置界面传 true：跟随系统字体大小。键盘版面按 1.0 计算，保持固定。 */
    followSystemFontScale: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    var emphasizeCandidate by remember(context) { mutableStateOf(SettingsPreferences.emphasizeSelectedCandidate(context)) }
    var currentThemeId by remember { mutableStateOf(themeId ?: SettingsPreferences.getKeyboardTheme(context)) }
    var configDarkThemeId by remember { mutableStateOf(KeysConfigHelper.loadThemeIdForMode(context, true)) }

    DisposableEffect(context, themeId) {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == SettingsPreferences.KEY_EMPHASIZE_SELECTED_CANDIDATE) {
                emphasizeCandidate = SettingsPreferences.emphasizeSelectedCandidate(context)
            }
            if (key == "keyboard_theme" && themeId == null) {
                currentThemeId = SettingsPreferences.getKeyboardTheme(context)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val effectiveThemeId = if (themeId != null) {
        themeId
    } else if (darkTheme) {
        configDarkThemeId.takeIf { it.isNotEmpty() } ?: currentThemeId
    } else {
        currentThemeId
    }
    val scheme = KeyboardThemes.getRenderingScheme(effectiveThemeId)
    // 莫奈取色也走完整主题这条路：设置页颜色和键盘取自同一组壁纸色，不再另用系统 Material 动态色。
    val colorScheme = if (settingsMint) settingsMintColorScheme(darkTheme) else run {
        val surface = if (darkTheme) scheme.surfaceDark else scheme.surfaceLight
        // Complete palettes own their surface colors; material effects do not override them.
        // Derive Material contrast from that actual surface, not the system appearance flag.
        val materialDark = if (scheme.useThemeColors) surface.luminance() < 0.5f else darkTheme
        val seed = if (materialDark) scheme.primaryDark else scheme.primaryLight
        val container = if (materialDark) scheme.primaryContainerDark else scheme.primaryContainerLight
        val generated = generateColorScheme(seed, container, materialDark)
        if (scheme.useThemeColors) {
            // 前景跟实际底色深浅走，不跟 darkTheme 标记走：完整配色底是深色但标记是浅色时，
            // 以前取浅色字色（深字）压深底，深色下黑字看不清就是这么来的。
            val foreground = if (materialDark) scheme.keyTextColorDark else scheme.keyTextColorLight
            val mutedForeground = if (materialDark) scheme.candidateTextColorDark else scheme.candidateTextColorLight
            generated.copy(background = surface, surface = surface,
                onBackground = foreground, onSurface = foreground, onSurfaceVariant = mutedForeground)
        } else generated
    }

    CompositionLocalProvider(
        // 设置页里没写颜色的文字和图标一律跟 onSurface：深色白字、浅色深绿字，
        // 不再落回默认黑字压在深绿卡上。键盘不走 settingsMint，不受影响。
        LocalContentColor provides
            if (settingsMint) colorScheme.onSurface else LocalContentColor.current,
        LocalSelectedCandidateWeight provides (if (emphasizeCandidate) FontWeight.Medium else FontWeight.Normal),
        LocalKeyboardPalette provides resolveKeyboardPalette(effectiveThemeId, darkTheme),
        LocalDensity provides Density(
            density = LocalDensity.current.density,
            fontScale = if (followSystemFontScale) LocalDensity.current.fontScale else 1.0f
        )
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
