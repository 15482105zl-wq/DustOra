package com.kingzcheung.xime.ui.keyboard

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 按住说话的面板（2026-12-13 重做，Cloud 方案、boss 已批模板）：
 * 整块实底盖住键盘、颜色跟随主题；圆弧从空格位置生长淡入，波形居中（约 15 根圆头竖条、主题强调色、
 * 高度跟随实时音量），两个小药丸贴着圆弧排布——左“撤回输入”、右“发送”（纸飞机）或“换行”（回车，
 * 按输入框的回车动作定，和松手结算同一规则）；药丸默认较暗，手指滑进去才亮（右边强调色、左边淡红色、
 * 轻微放大回弹、字色变亮，触感在空格手势进入亮区时震一次）；底部提示渐变切换松手结束/撤回/发送/换行。
 * 松手后到识别结果上屏（或出错）之间显示“识别中…”收尾态，最多约 1.5 秒，不卡住。
 *
 * 面板不接触摸：手指已经按在空格上，手势照旧由空格键自己算（按相对空格中心的角度和距离判滑到哪边、
 * 松手结算）；右边松手走 onVoiceHoldNewline，最终结果上屏后才发送或换行。锁状态机保留，不再从右按钮进入。
 * 全部 animate*AsState，没有无限动画。
 */
@Composable
internal fun SpaceVoiceHoldPanel(
    state: SpaceVoiceLockState?,
    accent: Color,
    surface: Color,
    textColor: Color,
    isDark: Boolean,
    /** 右边药丸是不是“发送”（和松手结算同一规则）：输入框动作是发送、前往、搜索时 true，否则写“换行”。 */
    rightIsSend: Boolean = false,
    /** 语音写进键盘内置输入框（翻译栏、搜索框等）：右药丸写“结束”，滑右松手只结束，不触发宿主发送/换行，文案与行为一致。 */
    internalTarget: Boolean = false,
    /** 松手后识别还没出结果（结果上屏或出错后变回 false）：面板转“识别中…”收尾态。只在刚按住说话松手时出现。 */
    recognizing: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (state == null) return
    val holding = state.holding
    // 识别中只接按住说话的松手：工具栏点按结束等别的路径不把面板叫出来。
    var wasHolding by remember { mutableStateOf(false) }
    var recognizingTimedOut by remember { mutableStateOf(false) }
    LaunchedEffect(holding) {
        if (holding) {
            wasHolding = true
            recognizingTimedOut = false
        }
    }
    val recognizingShown = recognizing && !holding && wasHolding && !recognizingTimedOut
    LaunchedEffect(recognizingShown) {
        if (recognizingShown) {
            delay(SPACE_VOICE_RECOGNIZING_MAX_MS)
            recognizingTimedOut = true
        }
    }
    LaunchedEffect(recognizing, holding) {
        if (!recognizing && !holding) wasHolding = false
    }
    val visible = holding || recognizingShown
    // 入场约 200ms 淡入，退出 160ms 淡出；实底盖住键盘，不再半透明（淡入淡出过程除外）。
    val shown by animateFloatAsState(if (visible) 1f else 0f,
        if (visible) tween(200, easing = FastOutSlowInEasing) else tween(160, easing = FastOutSlowInEasing),
        label = "voiceHoldPanelShown")
    if (!visible && shown <= 0.01f) return
    // 圆弧从空格位置生长：半径和张角一起长到满，约 200ms。
    val arcProgress by animateFloatAsState(if (holding) 1f else 0f,
        tween(200, easing = FastOutSlowInEasing), label = "voiceHoldArc")
    val density = LocalDensity.current
    var panelOrigin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.then(Modifier.fillMaxSize().zIndex(30f)
        .onGloballyPositioned {
            val origin = it.boundsInRoot().topLeft
            if (origin != panelOrigin) panelOrigin = origin
        }
        .background(surface)
        .graphicsLayer { alpha = shown }
        .testTag("space-voice-hold-panel"))) {
        val panelW = maxWidth
        val panelH = maxHeight
        // 空格中心换算到面板坐标：圆弧和药丸都以它为圆心；还没量到时退回面板底部中央。
        val centerX: Dp
        val centerY: Dp
        if (state.space.width > 0f) {
            centerX = with(density) { (state.space.center.x - panelOrigin.x).toDp() }
            centerY = with(density) { (state.space.center.y - panelOrigin.y).toDp() }
        } else {
            centerX = panelW / 2f
            centerY = panelH - 32.dp
        }
        val radius = min(panelW.value * 0.46f, panelH.value * 0.46f).dp
        // 药丸贴在圆弧上、偏离竖直方向约 50°：手指滑向药丸时先过 35° 判定线，亮起来再到位。
        val pillDx = (radius.value * sin(Math.toRadians(50.0))).toFloat().dp
        val pillDy = (radius.value * cos(Math.toRadians(50.0))).toFloat().dp
        val pillY = centerY - pillDy - PILL_HEIGHT / 2f
        Box(Modifier.fillMaxSize().drawBehind {
            val center = Offset(centerX.toPx(), centerY.toPx())
            val r = radius.toPx() * (0.55f + 0.45f * arcProgress)
            if (r > 0f && arcProgress > 0.01f) {
                drawArc(
                    color = accent.copy(alpha = 0.45f * shown),
                    startAngle = -90f - 65f * arcProgress,
                    sweepAngle = 130f * arcProgress,
                    useCenter = false,
                    topLeft = center - Offset(r, r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }) {
            Crossfade(targetState = recognizingShown, animationSpec = tween(160), label = "voiceHoldRecognizing") { rec ->
                if (rec) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Text("识别中…", color = textColor.copy(alpha = 0.85f),
                            fontSize = 17.sp, lineHeight = (17 * 1.2f).sp,
                            modifier = Modifier.offset(y = panelH * 0.36f)
                                .testTag("space-voice-hold-recognizing"))
                    }
                } else {
                    Box(Modifier.fillMaxSize()) {
                        // 居中波形：15 根圆头竖条，主题强调色，高度跟随实时音量。
                        VoiceHoldWaveform(accent,
                            Modifier.offset(x = (panelW - WAVE_WIDTH) / 2f, y = panelH * 0.26f - WAVE_HEIGHT / 2f)
                                .testTag("space-voice-hold-waveform"))
                        HoldPill("撤回输入", icon = null, armed = state.holdAction == -1, retract = true,
                            accent = accent, surface = surface, textColor = textColor, isDark = isDark,
                            modifier = Modifier.offset(
                                x = (centerX - pillDx - PILL_WIDTH / 2f).coerceIn(4.dp, maxOf(4.dp, panelW - PILL_WIDTH - 4.dp)),
                                y = pillY).testTag("space-voice-hold-retract"))
                        HoldPill(when {
                                internalTarget -> "结束"
                                rightIsSend -> "发送"
                                else -> "换行"
                            },
                            icon = when {
                                internalTarget -> null
                                rightIsSend -> Icons.AutoMirrored.Filled.Send
                                else -> Icons.AutoMirrored.Filled.KeyboardReturn
                            },
                            armed = state.holdAction == 1, retract = false,
                            accent = accent, surface = surface, textColor = textColor, isDark = isDark,
                            modifier = Modifier.offset(
                                x = (centerX + pillDx - PILL_WIDTH / 2f).coerceIn(4.dp, maxOf(4.dp, panelW - PILL_WIDTH - 4.dp)),
                                y = pillY).testTag("space-voice-hold-lock"))
                        // 底部提示：滑到哪边就写哪边的松手提示，渐变切换；到位时字色变亮。
                        val hint = when (state.holdAction) {
                            -1 -> "松手撤回"
                            1 -> when {
                                internalTarget -> "松手结束"
                                rightIsSend -> "松手发送"
                                else -> "松手换行"
                            }
                            else -> "松手结束"
                        }
                        val hintColor by animateColorAsState(
                            if (state.holdAction != 0) textColor.copy(alpha = 0.92f)
                            else textColor.copy(alpha = 0.55f),
                            tween(140), label = "voiceHoldHintColor")
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            Crossfade(targetState = hint, animationSpec = tween(160), label = "voiceHoldHint") { text ->
                                Text(text, color = hintColor,
                                    fontSize = 15.sp, lineHeight = (15 * 1.2f).sp,
                                    modifier = Modifier.offset(y = maxOf(centerY - 58.dp, pillY + PILL_HEIGHT + 16.dp))
                                        .testTag("space-voice-hold-release-hint"))
                            }
                        }
                    }
                }
            }
        }
    }
}

private val PILL_WIDTH = 108.dp
private val PILL_HEIGHT = 40.dp
private val WAVE_WIDTH = 170.dp
private val WAVE_HEIGHT = 56.dp
/** “识别中…”收尾态最多显示多久：结果再慢也先把键盘还给用户，发送照旧等结果上屏后执行。 */
private const val SPACE_VOICE_RECOGNIZING_MAX_MS = 1500L

/** 两个药丸共用的样子：默认较暗（主题底色上淡淡一层、字色压暗）；滑进去才亮并轻微放大回弹。 */
@Composable
private fun HoldPill(
    label: String,
    icon: ImageVector?,
    armed: Boolean,
    retract: Boolean,
    accent: Color,
    surface: Color,
    textColor: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val idleBg = lerp(surface, textColor, if (isDark) 0.14f else 0.08f)
    val armedBg = if (retract) {
        if (isDark) Color(0xFF8F3A36) else Color(0xFFF6D5D2)
    } else accent
    val bg by animateColorAsState(if (armed) armedBg else idleBg, tween(140), label = "voiceHoldPillBg")
    val fg by animateColorAsState(
        when {
            !armed -> textColor.copy(alpha = 0.6f)
            retract -> if (isDark) Color(0xFFFFD9D6) else Color(0xFFB3261E)
            else -> Color.White
        }, tween(140), label = "voiceHoldPillFg")
    val scale by animateFloatAsState(if (armed) 1.12f else 1f,
        spring(dampingRatio = 0.45f, stiffness = 600f), label = "voiceHoldPillScale")
    Box(modifier.then(Modifier.size(PILL_WIDTH, PILL_HEIGHT)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .background(bg, RoundedCornerShape(50))),
        contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
            }
            Text(label, color = fg, fontSize = 16.sp, lineHeight = (16 * 1.2f).sp, maxLines = 1)
        }
    }
}

/** 居中音量波形：15 根圆头竖条，中部高、两端矮，主题强调色；高度跟随实时音量（没声时停在 30% 高，不用无限动画，免得测试里时钟等不到空闲）。 */
private val VOICE_WAVE_BASE = listOf(10, 16, 24, 18, 30, 38, 28, 42, 34, 44, 32, 40, 26, 18, 12)

@Composable
private fun VoiceHoldWaveform(accent: Color, modifier: Modifier = Modifier) {
    val levelSource = LocalKeyGapLightVoice.current
    Box(modifier.then(Modifier.size(WAVE_WIDTH, WAVE_HEIGHT).drawBehind {
        val barW = 5.dp.toPx()
        val gap = 6.5.dp.toPx()
        val count = VOICE_WAVE_BASE.size
        val totalW = count * barW + (count - 1) * gap
        val startX = (size.width - totalW) / 2f
        val level = (levelSource?.invoke() ?: 0f).coerceIn(0f, 1f)
        VOICE_WAVE_BASE.forEachIndexed { i, base ->
            val barH = (base * (0.3f + 0.7f * level)).dp.toPx().coerceAtLeast(3.dp.toPx())
            val x = startX + i * (barW + gap)
            val y = (size.height - barH) / 2f
            drawRoundRect(
                color = accent,
                topLeft = Offset(x, y), size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f))
        }
    }))
}
