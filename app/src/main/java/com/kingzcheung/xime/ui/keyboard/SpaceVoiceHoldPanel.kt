package com.kingzcheung.xime.ui.keyboard

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlin.math.exp
import kotlin.math.sin

/**
 * 按住说话的面板（2026-12-13 照豆包重做，Cloud 逐行方案）：实底盖住工具栏加按键区（只留底部地球键
 * 和收起键那一行），键盘和工具栏完全不透出；21 根圆头竖条波形居中偏上，青→蓝→靛渐变、高度跟随
 * 实时音量（静音时一排圆点）；面板中部左右两块大翼片上下边是同向弯的弧线，内端收尖、
 * 外端伸出屏幕被裁掉、不旋转——左“撤回输入”、右“发送”（纸飞机）或“换行”（回车，按输入框的
 * 回车动作定，和松手结算同一规则），内置输入框写“结束”；滑进去才亮（右边强调色、左边淡红色、轻微放大、
 * 触感在空格手势进入翼片时震一次）；
 * 翼片下面是更浅的大圆顶，提示字在圆顶上渐变切换松手结束/撤回/发送/换行。
 * 松手后到识别结果上屏（或出错）之间显示“识别中…”收尾态，最多约 1.5 秒，不卡住。
 *
 * 判定按翼片范围算（SpaceVoiceLock.spaceVoiceHoldAction 读本面板写进状态的范围）：手指在左翼片区
 * 算撤回、右翼片区算发送/换行，中间缺口往上走上滑取消。面板吞掉其他手指，别穿透按到下面的键；
 * 按住空格的那根手指已经在空格手势里，不受影响。右边松手走 onVoiceHoldNewline，最终结果上屏后
 * 才发送或换行。全部 animate*AsState，没有无限动画。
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
    /** 过滤旁人声音连续两段没认出本人：显示可点的关闭过滤提示（第二根手指点）。 */
    speakerFilterRejected: Boolean = false,
    onDisableSpeakerFilter: (() -> Unit)? = null,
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
    // 先变成不透明：玻璃主题的 surface 是半透明的，直接画会透出键盘。
    // 深色底色按豆包截图吸管取色微调：面板底约 #28292B、翼片约 #364147、圆顶约 #202932。
    val base = surface.compositeOver(if (isDark) Color(0xFF262C33) else Color.White)
    val panelBg = lerp(base, Color.Black, if (isDark) 0.18f else 0.04f)
    val domeColor = lerp(panelBg, textColor, if (isDark) 0.05f else 0.07f)
    val wingColor = lerp(panelBg, textColor, if (isDark) 0.10f else 0.14f)
    val rightLabel = when { internalTarget -> "结束"; rightIsSend -> "发送"; else -> "换行" }
    val rightIcon = when {
        internalTarget -> null
        rightIsSend -> Icons.AutoMirrored.Filled.Send
        else -> Icons.AutoMirrored.Filled.KeyboardReturn
    }
    val hint = when (state.holdAction) {
        -1 -> "松手撤回"
        1 -> when { internalTarget -> "松手结束"; rightIsSend -> "松手发送"; else -> "松手换行" }
        else -> "松手结束"
    }
    val hintColor by animateColorAsState(
        textColor.copy(alpha = if (state.holdAction != 0) 0.92f else 0.45f), tween(140), label = "voiceHoldHintColor")
    BoxWithConstraints(
        modifier.fillMaxSize().zIndex(30f).clipToBounds()
            // 淡入淡出必须放在 background 前面，写在后面背景不跟着淡。
            .graphicsLayer { alpha = shown }
            .background(panelBg)
            // 面板范围写进状态，空格手势按翼片范围判定滑到哪边（像 space 那样）。
            .onGloballyPositioned { state.panel = it.boundsInRoot() }
            // 面板在时吞掉其他手指，别穿透按到下面的键；按住空格的那根手指不受影响。
            .pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            }
            .testTag("space-voice-hold-panel"),
    ) {
        val w = maxWidth
        val h = maxHeight
        val wingH = h * 0.22f
        val wingW = w * 0.515f
        val wingY = h * 0.50f - wingH / 2f
        Box(Modifier.fillMaxSize().drawBehind {
            // 豆包的圆顶：半径约 2.5 倍屏宽的浅圆，弧顶在 0.665H，从底边长出来。
            val r = size.width * 2.5f
            val top = size.height * (1f - 0.335f * arcProgress)
            val center = Offset(size.width / 2f, top + r)
            drawCircle(domeColor, radius = r, center = center)
            drawCircle(textColor.copy(alpha = 0.08f), radius = r, center = center, style = Stroke(1.dp.toPx()))
        }) {
            Crossfade(targetState = recognizingShown, animationSpec = tween(160), label = "voiceHoldRecognizing") { rec ->
                if (rec) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Text("识别中…", color = textColor.copy(alpha = 0.85f), fontSize = 17.sp,
                            modifier = Modifier.offset(y = h * 0.40f).testTag("space-voice-hold-recognizing"))
                    }
                } else {
                    Box(Modifier.fillMaxSize()) {
                        VoiceHoldWaveform(Modifier.offset(x = w * 0.33f, y = h * 0.19f - h * 0.07f)
                            .size(w * 0.34f, h * 0.14f).testTag("space-voice-hold-waveform"))
                        VoiceWing("撤回输入", null, left = true, armed = state.holdAction == -1, retract = true,
                            idleColor = wingColor, accent = accent, textColor = textColor, isDark = isDark,
                            modifier = Modifier.offset(x = -w * 0.06f, y = wingY).size(wingW, wingH)
                                .testTag("space-voice-hold-retract"))
                        VoiceWing(rightLabel, rightIcon, left = false, armed = state.holdAction == 1, retract = false,
                            idleColor = wingColor, accent = accent, textColor = textColor, isDark = isDark,
                            modifier = Modifier.offset(x = w * 0.545f, y = wingY).size(wingW, wingH)
                                .testTag("space-voice-hold-lock"))
                        if (speakerFilterRejected && holding) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                Text(
                                    "没认出你的声音，点这里关闭过滤",
                                    color = textColor.copy(alpha = 0.92f), fontSize = 14.sp,
                                    modifier = Modifier.offset(y = h * 0.68f)
                                        .background(wingColor, RoundedCornerShape(50))
                                        .clickable { onDisableSpeakerFilter?.invoke() }
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                        .testTag("space-voice-disable-speaker-filter"),
                                )
                            }
                        }
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            Crossfade(targetState = hint, animationSpec = tween(160), label = "voiceHoldHint") { text ->
                                Text(text, color = hintColor, fontSize = 13.sp,
                                    modifier = Modifier.offset(y = h * 0.77f).testTag("space-voice-hold-release-hint"))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** “识别中…”收尾态最多显示多久：结果再慢也先把键盘还给用户，发送照旧等结果上屏后执行。 */
private const val SPACE_VOICE_RECOGNIZING_MAX_MS = 1500L

/** 豆包的翼片：上下边同向弯的弧线，内端收尖、外端伸出屏幕被裁，不旋转（boss 2026-12-17 照豆包截图改形）。
 *  只改绘制，判定在 SpaceVoiceLock 按面板比例算，翅膀画在判定区内。滑进去才亮。 */
@Composable
private fun VoiceWing(
    label: String, icon: ImageVector?, left: Boolean, armed: Boolean, retract: Boolean,
    idleColor: Color, accent: Color, textColor: Color, isDark: Boolean, modifier: Modifier = Modifier,
) {
    val armedBg = if (retract) { if (isDark) Color(0xFF8F3A36) else Color(0xFFF6D5D2) } else accent
    val bg by animateColorAsState(if (armed) armedBg else idleColor, tween(140), label = "voiceWingBg")
    val fg by animateColorAsState(
        when {
            !armed -> textColor.copy(alpha = 0.85f)
            retract -> if (isDark) Color(0xFFFFD9D6) else Color(0xFFB3261E)
            else -> readableThemeText(Color.White, accent)
        }, tween(140), label = "voiceWingFg")
    val scale by animateFloatAsState(if (armed) 1.04f else 1f,
        spring(dampingRatio = 0.55f, stiffness = 500f), label = "voiceWingScale")
    Box(modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .drawBehind {
            val w = size.width; val h = size.height
            val path = androidx.compose.ui.graphics.Path().apply {
                if (left) {
                    // 外端在屏幕外被裁，内端收尖；上下两条弧同心弯。
                    moveTo(0f, h * 0.62f)
                    quadraticBezierTo(w * 0.55f, h * -0.28f, w, h * 0.30f)
                    quadraticBezierTo(w * 0.60f, h * 0.52f, w * 0.30f, h * 0.86f)
                    quadraticBezierTo(w * 0.12f, h * 1.02f, 0f, h * 1.0f)
                    close()
                } else {
                    moveTo(w, h * 0.62f)
                    quadraticBezierTo(w * 0.45f, h * -0.28f, 0f, h * 0.30f)
                    quadraticBezierTo(w * 0.40f, h * 0.52f, w * 0.70f, h * 0.86f)
                    quadraticBezierTo(w * 0.88f, h * 1.02f, w, h * 1.0f)
                    close()
                }
            }
            drawPath(path, bg)
        }, contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.offset(x = if (left) 14.dp else (-14).dp, y = (-4).dp)) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(label, color = fg, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

private const val WAVE_BARS = 21
// 波形颜色按豆包截图吸管取色：左青 #1ABCE2、中蓝 #2F9EFA、右靛 #4D7EFF。
private val WAVE_CYAN = Color(0xFF1ABCE2)
private val WAVE_BLUE = Color(0xFF2F9EFA)
private val WAVE_INDIGO = Color(0xFF4D7EFF)

/** 21 根圆头竖条，青→蓝→靛渐变（颜色位置不变）：画布约面板高 14%，静音约 12%，
 * 正常说话 70–100%；每根错开起伏，升得快、落得慢。只在按住面板显示时走帧。 */
@Composable
private fun VoiceHoldWaveform(modifier: Modifier = Modifier) {
    val levelSource = LocalKeyGapLightVoice.current
    val rawLevel = (levelSource?.invoke() ?: 0f).coerceIn(0f, 1f)
    // 升快落慢：变大 60ms 跟上，变小 300ms 慢慢落。
    var shown by remember { mutableFloatStateOf(0f) }
    val rising = rawLevel > shown
    val level by animateFloatAsState(
        rawLevel, tween(if (rising) 60 else 300), label = "voiceWaveLevel",
    )
    LaunchedEffect(level) { shown = level }
    Box(modifier.drawBehind {
        val barW = size.width * 0.027f
        val gap = (size.width - WAVE_BARS * barW) / (WAVE_BARS - 1)
        for (i in 0 until WAVE_BARS) {
            val t = i / (WAVE_BARS - 1f)
            val d = (i - (WAVE_BARS - 1) / 2f) / 5f
            // 每根错开：相位随位置走，形状 0.7–1.0，中间略高。
            val stagger = 0.82f + 0.18f * sin(i * 0.9f + level * 6f)
            val shape = (0.7f + 0.3f * exp(-d * d)) * stagger
            val fraction = (0.12f + level * 0.88f * shape).coerceIn(0.12f, 1f)
            val barH = size.height * fraction
            val color = if (t < 0.5f) lerp(WAVE_CYAN, WAVE_BLUE, t * 2f) else lerp(WAVE_BLUE, WAVE_INDIGO, (t - 0.5f) * 2f)
            if (level < 0.04f) {
                // 静音时一排圆点（豆包样子），说话再长成竖条。
                drawCircle(color, radius = barW * 0.62f,
                    center = Offset(i * (barW + gap) + barW / 2f, size.height / 2f))
            } else {
                drawRoundRect(color, topLeft = Offset(i * (barW + gap), (size.height - barH) / 2f),
                    size = Size(barW, barH), cornerRadius = CornerRadius(barW / 2f, barW / 2f))
            }
        }
    })
}

