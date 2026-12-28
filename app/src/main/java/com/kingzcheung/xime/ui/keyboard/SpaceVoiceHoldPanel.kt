package com.kingzcheung.xime.ui.keyboard

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
 * 按住说话的面板（2026-12-20 照 boss 亲批模板「说话面板液态玻璃八形-v3」重做样子）：
 * 液态玻璃——白天浅蓝底、夜里深蓝底，配色按模板固定、不随皮肤走（accent/surface/textColor
 * 只保留参数兼容调用方）；上部蓝色声波（25 根圆头竖条加三层椭圆光晕），高度跟随实时音量、
 * 静音时一排圆点；下部左右两只毛玻璃胶囊像「八」字一撇一捺斜向外（内端高、外端低贴边，
 * 各宽约 0.515W、高约 0.27H、中心在 0.63H 靠近拇指），左“撤回输入”、右“发送/换行”
 * （按输入框回车动作定，和松手结算同一规则），内置输入框写“结束”；滑到哪边哪边变色
 * （左淡红、右蓝色）并轻微放大，触感在空格手势进入时震一次；底部提示松手结束/撤回/发送/换行。
 * 松手后到识别结果上屏（或出错）之间显示“识别中…”收尾态，最多约 1.5 秒，不卡住。
 *
 * 手势语义不变：判定仍在 SpaceVoiceLock.spaceVoiceHoldAction（x 偏离中心超过 0.045W 算那一边、
 * 中间缺口往上走上滑取消、松手按 holdAction 结算）。变的只有触发距离：面板写进状态的不是
 * 自己的真实范围，而是 [spaceVoiceHoldTriggerRect] 换算过的判定范围，把 y 门槛从原来的
 * 0.671H 降到 0.80H——手指在空格上（约 0.90H）往左上/右上滑一小段（上滑约 0.10H、
 * 横移约 0.045W）就触发，不用再滑到面板上半截。面板吞掉其他手指，别穿透按到下面的键；
 * 按住空格的那根手指已经在空格手势里，不受影响。全部 animate*AsState，没有无限动画。
 */
@Composable
internal fun SpaceVoiceHoldPanel(
    state: SpaceVoiceLockState?,
    accent: Color,
    surface: Color,
    textColor: Color,
    isDark: Boolean,
    /** 右边胶囊是不是“发送”（和松手结算同一规则）：输入框动作是发送、前往、搜索时 true，否则写“换行”。 */
    rightIsSend: Boolean = false,
    /** 语音写进键盘内置输入框（翻译栏、搜索框等）：右胶囊写“结束”，滑右松手只结束，不触发宿主发送/换行，文案与行为一致。 */
    internalTarget: Boolean = false,
    /** 松手后识别还没出结果（结果上屏或出错后变回 false）：面板转“识别中…”收尾态。只在刚按住说话松手时出现。 */
    recognizing: Boolean = false,
    /** 过滤旁人声音连续两段没认出本人：显示可点的关闭过滤提示（第二根手指点）。 */
    speakerFilterRejected: Boolean = false,
    /** 模型还在加载（空闲释放后第一次按住）：录音已在排队，面板明说正在准备，不装已经在听。 */
    preparing: Boolean = false,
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
    // 液态玻璃配色照模板吸管取色：白天浅蓝、夜里深蓝。
    val panelBg = if (isDark) Color(0xFF101B29) else Color(0xFFE7F1F7)
    val fg = if (isDark) Color.White else Color(0xFF122232)
    val sub = if (isDark) Color(0xFF9BBCD6) else Color(0xFF698AA0)
    val capsuleIdle = if (isDark) Color(0xE13A546E) else Color(0xEBC4DCEB)
    val rightLabel = when { internalTarget -> "结束"; rightIsSend -> "发送"; else -> "换行" }
    val hint = when (state.holdAction) {
        -1 -> "松手撤回"
        1 -> when { internalTarget -> "松手结束"; rightIsSend -> "松手发送"; else -> "松手换行" }
        else -> "松手结束"
    }
    val hintColor by animateColorAsState(
        if (state.holdAction != 0) fg else sub, tween(140), label = "voiceHoldHintColor")
    BoxWithConstraints(
        modifier.fillMaxSize().zIndex(30f).clipToBounds()
            // 淡入淡出必须放在 background 前面，写在后面背景不跟着淡。
            .graphicsLayer { alpha = shown }
            .background(panelBg)
            // 写进状态的是换算过的判定范围（见 spaceVoiceHoldTriggerRect），空格手势按它判定滑到哪边。
            .onGloballyPositioned { state.panel = spaceVoiceHoldTriggerRect(it.boundsInRoot()) }
            // 面板在时吞掉其他手指，别穿透按到下面的键；按住空格的那根手指不受影响。
            .pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            }
            .testTag("space-voice-hold-panel"),
    ) {
        val w = maxWidth
        val h = maxHeight
        // 胶囊加宽贴边；2026-12-28 按模板第一版整体上移（中心 0.63H→0.53H）离手指远些防误触，
        // 倾角照模板 14 度，面板越宽（横屏/平板）倾角越收，
        // 免得外端沉出面板底边、内端顶到声波。
        val capsuleW = w * 0.515f
        val capsuleH = minOf(h * 0.27f, 84.dp)
        val capsuleCy = h * 0.53f
        val angle = (14f * 1.35f / (w / h)).coerceIn(4f, 14f)
        Box(Modifier.fillMaxSize().drawBehind {
            // 声波后面的三层椭圆光晕（模板同款：半径递减、蓝越往里越浓）。
            val cy = size.height * 0.185f
            // 声波椭圆缩小一圈（半径约原来的 0.85），照模板第一版。
            for ((rxFraction, alpha) in listOf(0.328f to 0.10f, 0.237f to 0.13f, 0.152f to 0.16f)) {
                val rx = size.width * rxFraction
                val ry = rx * 0.45f
                drawOval(Color(0xFF46AAFF).copy(alpha = alpha),
                    topLeft = Offset(size.width / 2f - rx, cy - ry), size = Size(rx * 2f, ry * 2f))
            }
        }) {
            Crossfade(targetState = recognizingShown, animationSpec = tween(160), label = "voiceHoldRecognizing") { rec ->
                if (rec) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Text("识别中…", color = fg.copy(alpha = 0.85f), fontSize = 17.sp,
                            modifier = Modifier.offset(y = h * 0.40f).testTag("space-voice-hold-recognizing"))
                    }
                } else {
                    Box(Modifier.fillMaxSize()) {
                        VoiceHoldWaveform(Modifier.offset(x = w * 0.21f, y = h * 0.185f - h * 0.055f)
                            .size(w * 0.58f, h * 0.11f).testTag("space-voice-hold-waveform"))
                        VoiceCapsule("撤回输入", left = true, armed = state.holdAction == -1, retract = true,
                            idleColor = capsuleIdle, fg = fg, isDark = isDark, angle = angle,
                            modifier = Modifier.offset(x = w * 0.24f - capsuleW / 2f, y = capsuleCy - capsuleH / 2f)
                                .size(capsuleW, capsuleH)
                                .testTag("space-voice-hold-retract"))
                        VoiceCapsule(rightLabel, left = false, armed = state.holdAction == 1, retract = false,
                            idleColor = capsuleIdle, fg = fg, isDark = isDark, angle = angle,
                            modifier = Modifier.offset(x = w * 0.76f - capsuleW / 2f, y = capsuleCy - capsuleH / 2f)
                                .size(capsuleW, capsuleH)
                                .testTag("space-voice-hold-lock"))
                        if (preparing && holding) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                Text(
                                    "正在准备…",
                                    color = fg.copy(alpha = 0.92f), fontSize = 15.sp,
                                    modifier = Modifier.offset(y = h * 0.36f)
                                        .background(capsuleIdle, RoundedCornerShape(50))
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                        .testTag("space-voice-preparing"),
                                )
                            }
                        }
                        if (speakerFilterRejected && holding) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                Text(
                                    "过滤没生效，已按普通方式输入",
                                    color = fg.copy(alpha = 0.92f), fontSize = 14.sp,
                                    modifier = Modifier.offset(y = h * 0.765f)
                                        .background(capsuleIdle, RoundedCornerShape(50))
                                        .clickable { onDisableSpeakerFilter?.invoke() }
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                        .testTag("space-voice-disable-speaker-filter"),
                                )
                            }
                        }
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            Crossfade(targetState = hint, animationSpec = tween(160), label = "voiceHoldHint") { text ->
                                Text(text, color = hintColor, fontSize = 15.sp,
                                    modifier = Modifier.offset(y = h * 0.895f).testTag("space-voice-hold-release-hint"))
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

/** 触发门槛落在面板高度的几分之几：手指高过这条线（且偏离中心超过 0.08W）就算滑到那一边。
 *  2026-12-28 胶囊上移到 0.53H，门槛跟着抬到 0.66H（约胶囊下沿），滑动距离加大、
 *  手指小漂不触发；原来是 0.80H，滑一小段就触发、容易误触。 */
internal const val SPACE_VOICE_TRIGGER_Y_FRACTION = 0.66f

/** SpaceVoiceLock.spaceVoiceHoldAction 里写死的 y 系数（0.61×1.1）：判定函数不在本文件，
 *  靠把发布出去的范围高度放大来搬门槛。改判定函数时这里和单测一起改。 */
private const val LOCK_Y_FACTOR = 0.61f * 1.1f

/**
 * 面板发布给空格手势的判定范围：左右和顶边与面板一致，高度放大到
 * 真实高度 × [SPACE_VOICE_TRIGGER_Y_FRACTION] / [LOCK_Y_FACTOR]，这样判定函数算出的
 * y 门槛正好落在面板的 0.66H 处；x 的 0.42W/0.58W 两条界在判定函数里，中间缺口加宽。
 * 面板还没量到（宽或高为 0）时原样返回，判定函数对空范围返回 0。
 */
internal fun spaceVoiceHoldTriggerRect(panel: Rect): Rect {
    if (panel.width <= 0f || panel.height <= 0f) return panel
    return Rect(panel.left, panel.top, panel.right,
        panel.top + panel.height * SPACE_VOICE_TRIGGER_Y_FRACTION / LOCK_Y_FACTOR)
}

/** 液态玻璃胶囊：半透明毛玻璃底、白边、顶部一道高光，整只连字一起斜（左撇右捺）。
 *  只改绘制，判定在 SpaceVoiceLock 按发布范围算。滑进去才变色（左淡红、右蓝）并轻微放大。 */
@Composable
private fun VoiceCapsule(
    label: String, left: Boolean, armed: Boolean, retract: Boolean,
    idleColor: Color, fg: Color, isDark: Boolean, angle: Float, modifier: Modifier = Modifier,
) {
    val armedBg = if (retract) { if (isDark) Color(0xFF8F3A36) else Color(0xFFF2B8B2) } else Color(0xFF0A9BFF)
    val bg by animateColorAsState(if (armed) armedBg else idleColor, tween(140), label = "voiceCapsuleBg")
    val labelColor by animateColorAsState(
        when {
            !armed -> fg
            retract -> if (isDark) Color(0xFFFFD9D6) else Color(0xFFB3261E)
            else -> Color.White
        }, tween(140), label = "voiceCapsuleFg")
    val scale by animateFloatAsState(if (armed) 1.04f else 1f,
        spring(dampingRatio = 0.55f, stiffness = 500f), label = "voiceCapsuleScale")
    Box(modifier.graphicsLayer {
            rotationZ = if (left) -angle else angle
            scaleX = scale; scaleY = scale
        }
        .drawBehind {
            val corner = CornerRadius(size.height / 2f, size.height / 2f)
            // 柔和投影：两层淡黑胶囊往下错开一点。
            drawRoundRect(Color.Black.copy(alpha = 0.07f), topLeft = Offset(0f, 3.dp.toPx()),
                size = size, cornerRadius = corner)
            drawRoundRect(Color.Black.copy(alpha = 0.10f), topLeft = Offset(0f, 1.5f.dp.toPx()),
                size = size, cornerRadius = corner)
            drawRoundRect(bg, size = size, cornerRadius = corner)
            // 顶部高光：上亮下透，毛玻璃的反光。
            drawRoundRect(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = if (isDark) 0.16f else 0.35f),
                    Color.White.copy(alpha = 0f))),
                size = size, cornerRadius = corner)
            drawRoundRect(Color.White.copy(alpha = if (armed) 0.85f else if (isDark) 0.35f else 0.55f),
                size = size, cornerRadius = corner, style = Stroke(1.dp.toPx()))
        }, contentAlignment = Alignment.Center) {
        Text(label, color = labelColor, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private const val WAVE_BARS = 25
// 声波蓝色照模板：#00AAFF。
private val WAVE_BLUE = Color(0xFF00AAFF)

/** 25 根圆头竖条（模板同款纯蓝）：画布约面板高 14%，静音约一排圆点，
 *  正常说话中间高两边低；每根错开起伏，升得快、落得慢。只在按住面板显示时走帧。 */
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
        val pitch = size.width / WAVE_BARS
        val barW = pitch * 0.52f
        for (i in 0 until WAVE_BARS) {
            val d = (i - (WAVE_BARS - 1) / 2f) / 6f
            // 每根错开：相位随位置走，中间最高、两边收成小点。
            val stagger = 0.82f + 0.18f * sin(i * 0.9f + level * 6f)
            val shape = (0.25f + 0.75f * exp(-d * d)) * stagger
            val fraction = (0.18f + level * 0.82f * shape).coerceIn(0.18f, 1f)
            val barH = size.height * fraction
            val x = i * pitch + (pitch - barW) / 2f
            if (level < 0.04f) {
                // 静音时一排圆点，说话再长成竖条。
                drawCircle(WAVE_BLUE, radius = barW * 0.62f,
                    center = Offset(x + barW / 2f, size.height / 2f))
            } else {
                drawRoundRect(WAVE_BLUE, topLeft = Offset(x, (size.height - barH) / 2f),
                    size = Size(barW, barH), cornerRadius = CornerRadius(barW / 2f, barW / 2f))
            }
        }
    })
}
