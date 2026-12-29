package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.settings.FrostedGlassConfig
import com.kingzcheung.xime.ui.keyboard.whiteGlassPanel
import com.kingzcheung.xime.ui.theme.SamsungWindowBlur
import com.kingzcheung.xime.ui.theme.resolveKeyboardPalette
import androidx.compose.ui.graphics.luminance
import kotlin.math.roundToInt
import com.kingzcheung.xime.platform.AndroidPlatform

/** Edits a preview draft, never writes preferences before Apply. */
@Composable
internal fun FrostedThemeControls(config: FrostedGlassConfig, isDark: Boolean,
    blurAvailable: Boolean = rememberCrossWindowBlurAvailable(), compact: Boolean = false,
    themeId: String? = null,
    onChange: (FrostedGlassConfig) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 8.dp)) {
        if (!compact) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (isDark) "深色玻璃效果" else "浅色玻璃效果", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f))
            TextButton(onClick = { onChange(FrostedGlassConfig.defaults(isDark, enabled = config.enabled)) },
                modifier = Modifier.semantics { contentDescription = "重置默认" }) { Text("重置默认") }
        }
        // 系统中途关掉模糊（多半是省电模式）时滑条照样能调，存下的值等模糊回来就用上；下面写出是谁关的、怎么打开（11-25 群友反馈）。
        val context = LocalContext.current
        val blurOff = if (blurAvailable) null else remember(blurAvailable) { blurOffReason(context) }
        // 「我的图片」开玻璃时背景图保持清楚（959b56d5c，用户 10-31），模糊对它不起作用：写明，免得拖了半天以为坏了。
        val ownImage = themeId == com.kingzcheung.xime.ui.theme.CustomImageTheme.ID
        GlassSlider("模糊强度", "${config.blurRadiusDp.roundToInt()} dp" + when {
            ownImage -> " · 我的图片不模糊"
            blurOff != null -> " · 现在没有模糊"
            else -> ""
        }, config.blurRadiusDp, 0f..40f, enabled = AndroidPlatform.windowBlur && !ownImage) {
            onChange(config.copy(blurRadiusDp = it.roundToInt().toFloat()))
        }
        if (blurOff != null && !ownImage) Text(blurOff, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        // 滑条显示实际生效值：浅色白色玻璃未手动调整时底色最低补厚到 88%（存的默认 20% 直接用，
        // 后面是深色应用时整块透成近黑、看不清），显示 20% 却用 88% 是骗人。滑条停在 88%，
        // 一拖就记为手动调整，之后设多少用多少。我的图片背景固定 100%（forBackground），滑条禁用，
        // 存的值保留给其他主题。
        val whiteGlass = themeId?.let { resolveKeyboardPalette(it, isDark).background.luminance() >= 0.5f } ?: false
        val shownOpacity = frostedBackgroundOpacityShown(config, isDark, whiteGlass, ownImage)
        val boosted = !ownImage && shownOpacity > config.backgroundOpacity
        GlassSlider("背景不透明度", "${(shownOpacity * 100).roundToInt()}%" + when {
            ownImage -> " · 我的图片固定"
            boosted -> " · 浅色最低补厚"
            else -> ""
        }, shownOpacity, enabled = !ownImage) {
            onChange(config.copy(backgroundOpacity = (it * 100).roundToInt() / 100f,
                lightPanelCustom = config.lightPanelCustom || !isDark))
        }
        GlassSlider("按键不透明度", "${(config.keyOpacity * 100).roundToInt()}%", config.keyOpacity) {
            onChange(config.copy(keyOpacity = (it * 100).roundToInt() / 100f))
        }
        if (!compact) Text(when {
            ownImage -> "我的图片背景固定不透明，背景不透明度的值保留给其他主题；按键不透明度照常生效。浅色、深色分别保存。"
            boosted -> "浅色未手动调整时底色最低补厚到 88%，拖动后按设定值用。浅色、深色分别保存，不合适再调或点重置默认。"
            else -> "浅色、深色分别保存。设多少用多少，不合适再调或点重置默认。"
        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 背景不透明度滑条显示的值，就是实际生效值：我的图片固定 100%，浅色白色玻璃未手动调整时补厚到 88%。 */
internal fun frostedBackgroundOpacityShown(
    config: FrostedGlassConfig, isDark: Boolean, whiteGlass: Boolean, ownImage: Boolean,
): Float = if (ownImage) 1f else config.whiteGlassPanel(whiteGlass && !isDark).backgroundOpacity

@Composable
private fun GlassSlider(label: String, valueLabel: String, value: Float,
    range: ClosedFloatingPointRange<Float> = 0f..1f, enabled: Boolean = true, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(valueLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value, onChange, valueRange = range, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = label })
    }
}

/**
 * 系统现在给不给跨窗口模糊（键盘后面的应用能不能被模糊）。系统设置改了会跟着变。
 * 原生安卓在省电模式、开发者选项「允许窗口级模糊」关掉时不给；有的机型出厂就不给（厂商没开
 * SurfaceFlinger 的背景模糊，部分 ColorOS、OriginOS 中低端机就这样，未逐台核实），这时玻璃只剩半透明，键盘里没法自己补出模糊。
 */
@Composable
internal fun rememberCrossWindowBlurAvailable(): Boolean {
    if (!AndroidPlatform.windowBlur) return false
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(android.view.WindowManager::class.java) }
    var available by remember(manager) { mutableStateOf(runCatching { manager?.isCrossWindowBlurEnabled == true }.getOrDefault(false)) }
    DisposableEffect(manager) {
        val listener = java.util.function.Consumer<Boolean> { available = it }
        val registered = manager != null && runCatching {
            manager.addCrossWindowBlurEnabledListener(context.mainExecutor, listener)
        }.isSuccess
        if (!registered) available = false
        onDispose {
            if (registered) runCatching { manager?.removeCrossWindowBlurEnabledListener(listener) }
        }
    }
    return available || SamsungWindowBlur.isAvailable
}

/**
 * 系统为什么不给窗口模糊。安卓 12 起系统在这几种情况下关掉所有应用的窗口模糊（isCrossWindowBlurEnabled 变 false）：
 * 省电模式、开发者选项「停用窗口级模糊」、正在用硬件通道播放视频，还有机器本身不支持。前两种能查到，直接说怎么打开。
 */
internal fun blurOffReason(context: android.content.Context): String {
    if (!AndroidPlatform.windowBlur) return "安卓 12 起系统才支持窗口模糊，这台手机的系统用不了"
    val powerSave = runCatching {
        context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
    }.getOrDefault(false)
    val developerOff = runCatching {
        android.provider.Settings.Global.getInt(context.contentResolver, "disable_window_blurs", 0) != 0
    }.getOrDefault(false)
    return blurOffText(powerSave, developerOff)
}

internal fun blurOffText(powerSave: Boolean, developerOff: Boolean): String = when {
    powerSave -> "省电模式已停用系统模糊效果。退出省电模式后将恢复原有强度。"
    developerOff -> "开发者选项中的「停用窗口级模糊」已开启。关闭该选项后将恢复原有强度。"
    else -> "系统暂时停用模糊效果，或此设备不支持该效果。恢复后将自动应用原有强度。"
}
