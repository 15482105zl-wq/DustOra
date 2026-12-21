package com.kingzcheung.xime.ui.settings

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 所有设置页共用的层级切换：进入下一级时新页从右推入、上一级往左让开；
 * 返回时当前页向右退出、上一级从左回来。系统关闭动画时直接切换。
 */
internal object SettingsPageMotion {
    private const val DURATION_MS = 220
    private fun <T> spec() = tween<T>(DURATION_MS, easing = FastOutSlowInEasing)

    // 页面底是半透明玻璃：整页推入时两页叠着透出影子（boss 2026-12-21 跳转粗糙留阴影）。
    // 改小位移加淡入淡出，旧页先淡掉，不叠影、干净顺滑。
    val enter: EnterTransition = slideInHorizontally(spec()) { it / 6 } + fadeIn(spec())
    val exit: ExitTransition = slideOutHorizontally(spec()) { -it / 12 } + fadeOut(tween(140, easing = FastOutSlowInEasing))
    val popEnter: EnterTransition = slideInHorizontally(spec()) { -it / 12 } + fadeIn(spec())
    val popExit: ExitTransition = slideOutHorizontally(spec()) { it / 6 } + fadeOut(tween(140, easing = FastOutSlowInEasing))

    val push: ContentTransform get() = (enter togetherWith exit).apply { targetContentZIndex = 1f }
    val pop: ContentTransform get() = (popEnter togetherWith popExit).apply { targetContentZIndex = -1f }
    val none: ContentTransform get() = EnterTransition.None togetherWith ExitTransition.None
}

/** 系统“移除动画”/动画时长为 0 时返回 false。 */
@Composable
internal fun rememberSettingsMotionEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
}

/**
 * 页内子页（同一路由里用状态切换的二级页）走与 NavHost 相同的推入/退出与预测性返回。
 * [page] 为 null 表示父页；[onBack] 负责把它置回 null。
 * [handleBack] 为 false 时返回手势交给外层 NavHost：从首页直接进的子页返回首页，预览里露出的也是首页，
 * 不能先露出本页的父页（GitHub #127）。
 */
@Composable
internal fun <T> SettingsSubPages(
    page: T?,
    onBack: () -> Unit,
    handleBack: Boolean = true,
    content: @Composable (T?) -> Unit,
) {
    val motion = rememberSettingsMotionEnabled()
    val state = remember { SeekableTransitionState(page) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(page, motion) {
        if (state.currentState == page && state.targetState == page) return@LaunchedEffect
        if (motion) state.animateTo(page) else state.snapTo(page)
    }
    if (motion) {
        PredictiveBackHandler(enabled = handleBack && page != null) { events ->
            val current = page
            try {
                events.collect { state.seekTo(it.progress, targetState = null) }
                onBack()
            } catch (e: CancellationException) {
                scope.launch { state.animateTo(current) }
                throw e
            }
        }
    } else {
        BackHandler(enabled = handleBack && page != null, onBack = onBack)
    }
    rememberTransition(state).AnimatedContent(
        transitionSpec = { subPageTransform(motion) },
        contentKey = { it },
    ) { content(it) }
}

private fun <T> AnimatedContentTransitionScope<T?>.subPageTransform(motion: Boolean): ContentTransform = when {
    !motion -> SettingsPageMotion.none
    targetState == null -> SettingsPageMotion.pop
    else -> SettingsPageMotion.push
}
