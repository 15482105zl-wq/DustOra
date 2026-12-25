package com.kingzcheung.xime.ui.menubar

import com.kingzcheung.xime.ui.keyboard.clipboardPanelCollapseGesture
import com.kingzcheung.xime.ui.keyboard.clipboardPanelExpandGesture
import com.kingzcheung.xime.ui.keyboard.keyboardPanelBackground
import com.kingzcheung.xime.ui.keyboard.stateLabel
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kingzcheung.xime.keyboard.QuickActionLayout
import com.kingzcheung.xime.keyboard.ToolbarBlanks
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.keyboard.ToolbarButtonItem
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.ToolbarButtonIcon
import com.kingzcheung.xime.ui.keyboard.reorderVisibleToolbar

/**
 * 定制工具栏（豆包式点选）：顶部是现在的工具栏，每个按钮右上角带「−」，点一下拿下来；
 * 最左边蓝色圆形「✓」是完成。中间选按钮不满一行时靠左还是靠右吸附。下面圆角卡片里
 * 4 列 × 2 行翻页只列当前能用的功能，已经在工具栏上的图标是蓝色、没在的是灰色，点一下就上去、
 * 再点一下拿下来。菜单和底部按钮栏原样留着（同一个入口可以工具栏和菜单两处都放）；
 * 顶部直接拖动排序（不用长按），点图标或减号拿下来。面板能像剪贴板一样拉高。
 */
@Composable
fun ToolbarCustomizeView(
    toolbarButtons: List<String>,
    menuButtons: List<String> = emptyList(),
    /** 键盘下方那排按钮；[bottomRowEnabled] 为 false 时没有这一区。 */
    bottomButtons: List<String> = emptyList(),
    bottomRowEnabled: Boolean = false,
    pluginButtons: List<ToolbarButtonItem.Plugin> = emptyList(),
    keyTextColor: Color,
    backgroundColor: Color,
    accentColor: Color,
    keyBgColor: Color,
    onUpdateQuickActions: ((QuickActionLayout) -> Unit)?,
    onDismiss: () -> Unit,
    bottomPaddingDp: Int = 0,
    modifier: Modifier = Modifier,
    /** 当前键盘工具栏／菜单里会出现的入口；其他键盘专用的不列出，保存时保留原位（见 [QuickActionLayout.restoreHidden]）。 */
    isShown: (String) -> Boolean = { true },
    /** 开关现在开没开：按状态换图标的（简繁等）照键盘上当前的样子画。 */
    isActive: (String) -> Boolean = { false },
) {
    val context = LocalContext.current
    val allButtons = ToolbarButton.CUSTOMIZABLE.map { ToolbarButtonItem.Builtin(it) } +
        ToolbarBlanks.ALL_IDS.map { ToolbarButtonItem.Blank(it) } + pluginButtons
    val itemById = allButtons.associateBy { it.id }
    // 先归一化旧 id（copy 等并入「编辑」）再过滤未知项，反过来旧入口会被直接丢掉。
    val saved = QuickActionLayout.normalize(
        ToolbarButton.normalizeIds(toolbarButtons).filter { it in itemById },
        ToolbarButton.normalizeIds(menuButtons).filter { it in itemById },
        if (bottomRowEnabled) ToolbarButton.normalizeIds(bottomButtons).filter { it in itemById } else emptyList())
    // 编辑页与真工具栏同一规则（boss 2026-12-23：安装的就显示、没安装的不要显示）：
    // 字幕/录音转文字插件未装或未启用、布局手势不适用于当前键盘、语音关着等
    // quickAction 为 null 的工具，网格不列、顶部不显示，加不进去也不会加了不显示。
    // 已保存的这类入口界面上不占位，保存时按原区原位保留（restoreHidden）：
    // 装上插件或切回适用键盘时回到原位置，不因这次编辑被删掉。
    val hidden = allButtons.map { it.id }.filterNot { it == QuickActionLayout.PINNED || isShown(it) }.toSet()
    // 网格下面灰字的 N：就是 isShown 过滤掉的工具数。hidden 已按 id 去重，
    // 同一工具已在工具栏／菜单（甚至两处都在）也只计一次；插件按钮在
    // pluginButtons 里且 isShown 为 false 的计入，没传进来的未装插件按钮
    // 无从计数（字幕/录音转文字这类内置入口会替它们被过滤掉、计在这里）；
    // 空位不是工具、网格里照样列一个，不计；PINNED（设置）上面已排除、不计。
    val hiddenCount = hiddenToolCount(hidden)
    val layout = QuickActionLayout(saved.toolbar - hidden, saved.menu - hidden, saved.bottom - hidden)
    // Mode entries (one-handed/floating) pinned to first page next to keyboard adjust:
    // boss could not find one-handed buried on later pages (2026-12-23).
    val modeFirst = listOf("float", "one_handed", "floating")
    val gridItems = allButtons.filter { it.id !in hidden && it !is ToolbarButtonItem.Blank }
        .sortedBy { modeFirst.indexOf(it.id).let { i -> if (i < 0) modeFirst.size else i } } +
        listOf(ToolbarButtonItem.Blank(ToolbarBlanks.ALL_IDS.first()))
    var alignRight by remember { mutableStateOf(SettingsPreferences.isToolbarAlignRight(context)) }
    val circleBg = lerp(keyBgColor, keyTextColor, .08f)
    val cardBg = lerp(backgroundColor, keyTextColor, .06f)

    // Always read the latest layout/saved/hidden: gesture coroutines may hold an
    // older toggle reference, and sequential taps must not resurrect removed icons.
    val currentLayout by rememberUpdatedState(layout)
    val currentSaved by rememberUpdatedState(saved)
    val currentHidden by rememberUpdatedState(hidden)
    fun save(edited: QuickActionLayout) {
        onUpdateQuickActions?.invoke(
            QuickActionLayout.restoreHidden(edited, currentSaved, currentHidden))
    }
    fun toggle(id: String) {
        val layout = currentLayout
        if (ToolbarBlanks.isBlank(id)) {
            val placed = layout.toolbar.filter { ToolbarBlanks.isBlank(it) }
            if (placed.isNotEmpty()) save(layout.copy(toolbar = layout.toolbar - placed.last()))
            else ToolbarBlanks.nextFree(currentSaved.toolbar + currentSaved.menu + currentSaved.bottom)?.let { free ->
                save(layout.copy(toolbar = layout.toolbar + free))
            }
            return
        }
        save(QuickActionLayout.toggleToolbar(layout, id))
    }

    val panelExpansion = com.kingzcheung.xime.ui.keyboard.LocalClipboardPanelExpansion.current
    BoxWithConstraints(modifier.fillMaxWidth().keyboardPanelBackground(backgroundColor)
        .padding(bottom = bottomPaddingDp.dp)) {
    // 六个图标时顶部可能折成两行，九键默认高下 84dp 网格会被挤没（boss 2026-12-26
    // 真机：删掉任意一个才显示）。紧凑与否按面板实际高度算，不按图标数；实在
    // 放不下两行网格就自动拉高，用户手动收回后不反复弹。
    val density = LocalDensity.current
    val compact = layout.toolbar.size > 10 || maxHeight < 430.dp
    val topCols = ((maxWidth.value - 80f) / 52f).toInt().coerceAtLeast(1)
    val topRows = (layout.toolbar.size + topCols - 1) / topCols
    val neededDp = topRows * 52f + 12f + 38f +
        2f * (56f + (density.fontScale - 1f).coerceAtLeast(0f) * 16f) + 24f +
        if (hiddenCount > 0) 34f else 0f
    val needsExpansion = maxHeight.value < neededDp
    LaunchedEffect(needsExpansion, panelExpansion) {
        if (needsExpansion) panelExpansion?.setExpanded(true)
    }
    Column(Modifier.fillMaxSize()) {
        // 顶部：蓝色「✓」完成 + 现在的工具栏（带「−」，点一下拿下来；长按拖动排序）。
        Row(Modifier.fillMaxWidth().clipboardPanelExpandGesture().heightIn(min = 64.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp).testTag("quick-actions-header"),
            verticalAlignment = Alignment.Top) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(accentColor)
                .clickable(onClick = onDismiss).testTag("quick-actions-done")
                .semantics { contentDescription = "完成" }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Check, contentDescription = null, tint = com.kingzcheung.xime.ui.keyboard.readableThemeText(Color.White, accentColor), modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(8.dp))
            CustomizeTopRow(
                ids = layout.toolbar,
                itemById = itemById,
                circleBg = circleBg,
                keyTextColor = keyTextColor,
                isActive = isActive,
                onRemove = ::toggle,
                onReorder = { order ->
                    save(currentLayout.copy(toolbar = reorderVisibleToolbar(currentLayout.toolbar, order)))
                },
                modifier = Modifier.weight(1f),
            )
        }
        // 中间：靠左 / 靠右吸附。
        Row(Modifier.fillMaxWidth().padding(vertical = if (compact) 2.dp else 6.dp), horizontalArrangement = Arrangement.Center) {
            Row(Modifier.clip(RoundedCornerShape(50)).background(cardBg).padding(3.dp)
                .testTag("toolbar-align-segment")) {
                AlignOption("靠左吸附", selected = !alignRight, accentColor, keyTextColor) {
                    alignRight = false; SettingsPreferences.setToolbarAlignRight(context, false)
                }
                AlignOption("靠右吸附", selected = alignRight, accentColor, keyTextColor) {
                    alignRight = true; SettingsPreferences.setToolbarAlignRight(context, true)
                }
            }
        }
        // 下面：4 列 × 2 行翻页网格，蓝的已在工具栏、灰的没在，点一下切换。
        val pages = gridItems.chunked(8)
        val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp, vertical = if (compact) 2.dp else 6.dp)
            .clip(RoundedCornerShape(20.dp)).background(cardBg)
            .clipboardPanelCollapseGesture(true) { true }
            .testTag("quick-actions-grid")) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().weight(1f)) { page ->
                val items = pages.getOrElse(page) { emptyList() }
                Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = if (compact) 2.dp else 10.dp)) {
                    items.chunked(4).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth().weight(1f)) {
                            rowItems.forEach { item ->
                                val onToolbar = if (item is ToolbarButtonItem.Blank)
                                    layout.toolbar.any { ToolbarBlanks.isBlank(it) } else item.id in layout.toolbar
                                GridCell(item, onToolbar, accentColor, circleBg, keyTextColor, isActive(item.id),
                                    Modifier.weight(1f).fillMaxSize(), compact = compact) { toggle(item.id) }
                            }
                            repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f).fillMaxSize()) }
                        }
                    }
                    if (items.size <= 4) Spacer(Modifier.weight(1f))
                }
            }
            if (pages.size > 1) Row(Modifier.fillMaxWidth().padding(bottom = if (compact) 4.dp else 8.dp)
                .testTag("quick-actions-dots"),
                horizontalArrangement = Arrangement.Center) {
                pages.indices.forEach { index ->
                    Box(Modifier.padding(horizontal = 3.dp).size(6.dp).clip(CircleShape)
                        .background(if (index == pagerState.currentPage) keyTextColor
                            else keyTextColor.copy(alpha = .3f)))
                }
            }
            // 网格下面灰字：有工具因当前键盘／未装插件没列出时才显示，N=0 不占位。
            // 放网格卡内、翻页区让高，低高度窄屏也不会被挤截断。
            if (hiddenCount > 0) Text(
                "有 $hiddenCount 个工具因当前键盘或未安装插件没有列出，切到对应键盘或装上插件后可见",
                color = keyTextColor.copy(alpha = .55f), fontSize = 11.sp, lineHeight = 14.sp, maxLines = 3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .testTag("quick-actions-hidden-note"))
        }
    }
    }
}

@Composable
private fun AlignOption(label: String, selected: Boolean, accentColor: Color, textColor: Color, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50))
        .background(if (selected) lerp(accentColor, Color.Transparent, .82f) else Color.Transparent)
        .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 4.dp)
        .testTag("toolbar-align:$label")
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) accentColor else textColor.copy(alpha = .65f), fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1)
    }
}

/**
 * 拖动目标步数（带迟滞）：手指在半格边界附近小幅来回时目标不反复翻转，
 * 越过半格再多 [hysteresisFraction] 格才换位，退回同样要越过。纯函数可测。
 */
internal fun toolbarDragSteps(currentSteps: Int, deltaPx: Float, pitchPx: Float,
                              hysteresisFraction: Float = 0.14f): Int {
    if (pitchPx <= 0f) return currentSteps
    val pos = deltaPx / pitchPx
    var steps = currentSteps
    while (pos > steps + 0.5f + hysteresisFraction) steps++
    while (pos < steps - 0.5f - hysteresisFraction) steps--
    return steps
}

/** 拖动中每个图标视觉上占的槽位：被拖的去目标位，中间的依次让一位。 */
internal fun toolbarSlotFor(index: Int, start: Int, target: Int): Int = when {
    index == start -> target
    start < target && index in (start + 1)..target -> index - 1
    target < start && index in target until start -> index + 1
    else -> index
}

/** 从 [fromIndex] 槽位到 [toIndex] 槽位的像素偏移（跨行按列数折算）。纯函数可测。 */
internal fun toolbarSlotOffset(fromIndex: Int, toIndex: Int, cols: Int, pitchPx: Float): Offset =
    if (cols <= 0) Offset.Zero else Offset(
        (toIndex % cols - fromIndex % cols) * pitchPx,
        (toIndex / cols - fromIndex / cols) * pitchPx)

/**
 * 松手后被拖图标滑向的终点（相对原槽位的偏移）：没重排（目标就是原位）或
 * 重排被规整回原位（[finalIndex] 还是原位）都滑回原槽（零偏移）；真重排了
 * 滑进新槽。起点是松手时手指拖到的位置，动画 tween 180ms，不瞬跳。纯函数可测。
 */
internal fun toolbarDragEndTarget(startIndex: Int, targetIndex: Int, finalIndex: Int,
                                  cols: Int, pitchPx: Float): Offset =
    if (targetIndex == startIndex) Offset.Zero
    else toolbarSlotOffset(startIndex, finalIndex, cols, pitchPx)

/**
 * 没列出的工具数：[hidden] 是 isShown 过滤掉的 id 集合（已按 id 去重、
 * 已排除 PINNED 设置），这里再去掉空位（不是工具，网格照样列一个）。
 * 已在工具栏／菜单的隐藏工具仍在集合里、只计一次；插件按钮同理按 id 计。
 */
internal fun hiddenToolCount(hidden: Set<String>): Int =
    hidden.count { !ToolbarBlanks.isBlank(it) }

/** Top area: all toolbar icons wrap (FlowRow) so every icon is visible and tappable,
 * no horizontal scrolling (boss 2026-12-23: rightmost icons were cut off).
 * Tap (both axes under touchSlop) removes; exceeding slop drags to reorder by
 * row/column, cross-row allowed. A mainly-vertical fast swipe cancels without
 * removing and is not consumed, so the outer panel expand gesture still works.
 *
 * 拖动不改布局顺序（boss 2026-12-23：来回拖抖动不顺滑）：旧做法每越过半格就
 * 重排预览列表，被拖图标的布局位置跳一格，手指坐标以图标自身为原点随之跳变，
 * 目标在边界两侧反复翻转，其他图标瞬移让位。现在槽位固定：被拖图标用
 * graphicsLayer 平移跟手指（增量累积，坐标系不动），其他图标动画滑到让位槽，
 * 目标步数带迟滞，松手才真正重排一次。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomizeTopRow(
    ids: List<String>,
    itemById: Map<String, ToolbarButtonItem>,
    circleBg: Color,
    keyTextColor: Color,
    isActive: (String) -> Boolean,
    onRemove: (String) -> Unit,
    onReorder: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var dragStart by remember { mutableStateOf(-1) }
    var dragTarget by remember { mutableStateOf(-1) }
    // 松手收尾的状态在每个图标自己身上（见下面 returnAnim）：被拖图标从手指
    // 松开的位置动画滑回原槽（没重排／规整回原位）或滑进新槽（真重排），
    // tween 180ms，不瞬跳。
    val scope = rememberCoroutineScope()
    val currentIds by rememberUpdatedState(ids)
    val currentOnRemove by rememberUpdatedState(onRemove)
    val currentOnReorder by rememberUpdatedState(onReorder)
    BoxWithConstraints(modifier.testTag("quick-actions-top-row")) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        // 52dp pitch normally; shrink pitch only if icons would exceed 3 rows.
        val basePitch = with(density) { 52.dp.toPx() }
        val colsAtBase = (widthPx / basePitch).toInt().coerceAtLeast(1)
        // 多挤一列只要格距不小于 44dp 圆圈：6 个图标在一行放下，不折第二行挤没网格。
        val squeezed = colsAtBase + 1
        val colsFit = if (widthPx / squeezed >= with(density) { 44.dp.toPx() }) squeezed else colsAtBase
        val cols = if (ids.size <= colsFit * 3) colsFit
            else ((ids.size + 2) / 3).coerceAtLeast(1)
        val pitchPx = if (cols == colsAtBase) basePitch else kotlin.math.floor(widthPx / cols)
        val cellDp = with(density) { pitchPx.toDp() }
        val currentCols by rememberUpdatedState(cols)
        val currentPitch by rememberUpdatedState(pitchPx)
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = cols) {
            ids.forEachIndexed { index, id ->
                val item = itemById[id] ?: return@forEachIndexed
                androidx.compose.runtime.key(id) {
                    val isDragged = dragging == id
                    // 松手收尾（每图标一份，互不打断）：returnAnim 是相对原槽位
                    // 的偏移，渲染时再减掉当前槽位相对原槽位的偏移，ids 真变了
                    // 布局挪到新槽时视觉仍连续。returnToken 防旧收尾清掉新一轮。
                    var returnStartIndex by remember { mutableStateOf(-1) }
                    var returnToken by remember { mutableStateOf(0) }
                    var returnJob by remember { mutableStateOf<Job?>(null) }
                    val returnAnim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
                    val isReturning = returnStartIndex >= 0
                    val slot = if (dragging != null && dragStart >= 0 && dragTarget >= 0)
                        toolbarSlotFor(index, dragStart, dragTarget) else index
                    val slotOffset = toolbarSlotOffset(index, slot, cols, pitchPx)
                    // ids 一变（松手真重排/点按移除）让位动画归零吸附新槽位，不二次滑动；
                    // 被拖图标自己的收尾走 returnAnim（见上），不走这个 anim。
                    val anim = remember(ids) { Animatable(Offset.Zero, Offset.VectorConverter) }
                    LaunchedEffect(slotOffset, isDragged) {
                        if (!isDragged) anim.animateTo(slotOffset, tween(180))
                    }
                    Box(Modifier.size(cellDp)
                        .zIndex(if (isDragged || isReturning) 1f else 0f)
                        .pointerInput(id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val startIndex = currentIds.indexOf(id)
                                if (startIndex < 0) return@awaitEachGesture
                                val colsNow = currentCols
                                val pitchNow = currentPitch
                                var draggingNow = false
                                var cancelled = false
                                var up = false
                                var total = Offset.Zero
                                var stepsX = 0
                                var stepsY = 0
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) { up = true; break }
                                        // 增量累积：槽位固定不动，坐标系不跳，手指跟随 1:1。
                                        total += change.positionChange()
                                        if (!draggingNow) {
                                            val slop = viewConfiguration.touchSlop
                                            val heldMs = change.uptimeMillis - down.uptimeMillis
                                            // 快竖划（60ms 内竖向为主）是拉面板：取消且不消费，
                                            // 外层 expand 手势照常工作。按住或慢拖超过 60ms 再移动算拖动，
                                            // 竖直拖一行跨行换位不受影响（Cloud 2026-12-23 二选一取此）。
                                            if (kotlin.math.abs(total.y) > slop &&
                                                kotlin.math.abs(total.y) > kotlin.math.abs(total.x) * 1.5f &&
                                                heldMs < 60) {
                                                cancelled = true; break
                                            }
                                            if (kotlin.math.abs(total.x) > slop ||
                                                kotlin.math.abs(total.y) > slop) {
                                                draggingNow = true; dragging = id
                                                dragStart = startIndex; dragTarget = startIndex
                                                dragDelta = total
                                                // 还在滑回途中又被拖起：取消收尾，手指接管。
                                                if (returnStartIndex >= 0) {
                                                    returnToken++; returnJob?.cancel()
                                                    returnStartIndex = -1
                                                }
                                            }
                                        }
                                        if (draggingNow) {
                                            change.consume()
                                            dragDelta = total
                                            stepsX = toolbarDragSteps(stepsX, total.x, pitchNow)
                                            stepsY = toolbarDragSteps(stepsY, total.y, pitchNow)
                                            val to = (startIndex + stepsX + stepsY * colsNow)
                                                .coerceIn(0, currentIds.lastIndex)
                                            if (to != dragTarget) dragTarget = to
                                        }
                                    }
                                    if (draggingNow) {
                                        val to = dragTarget.coerceIn(0, maxOf(0, currentIds.lastIndex))
                                        // 先把收尾动画起点钉在松手位置、标好 returning，
                                        // 再报重排、最后 finally 清 dragging：三者在同一次
                                        // 重组里一起生效，图标不瞬跳。没重排（to==原位）
                                        // 直接滑回原槽；报了重排的等两帧看 ids 真变没变，
                                        // 规整回原位（ids 不变）滑回原槽，真重排滑进新槽。
                                        returnToken += 1
                                        val token = returnToken
                                        returnStartIndex = startIndex
                                        if (to != startIndex && startIndex in currentIds.indices) {
                                            currentOnReorder(currentIds.toMutableList()
                                                .apply { add(to, removeAt(startIndex)) })
                                        }
                                        returnJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            try {
                                                returnAnim.snapTo(total)
                                                // 等两帧让重排结果落到 ids 上再定终点，
                                                // 免得帧回调顺序抢在重组前面误判规整回原位。
                                                if (to != startIndex) repeat(2) { withFrameNanos { } }
                                                val finalIndex = currentIds.indexOf(id)
                                                    .takeIf { it >= 0 } ?: startIndex
                                                returnAnim.animateTo(
                                                    toolbarDragEndTarget(
                                                        startIndex, to, finalIndex, colsNow, pitchNow),
                                                    tween(180))
                                            } finally {
                                                if (token == returnToken) returnStartIndex = -1
                                            }
                                        }
                                    } else if (up && !cancelled) {
                                        currentOnRemove(id)
                                    }
                                } finally {
                                    dragging = null; dragDelta = Offset.Zero
                                    dragStart = -1; dragTarget = -1
                                }
                            }
                        }
                        .graphicsLayer {
                            // 收尾中：returnAnim 相对原槽位，减掉当前槽位相对原槽位
                            // 的偏移；真重排后布局已在新槽，视觉仍从松手处连续滑。
                            val o = when {
                                isDragged -> dragDelta
                                isReturning -> returnAnim.value -
                                    toolbarSlotOffset(returnStartIndex, index, cols, pitchPx)
                                else -> anim.value
                            }
                            translationX = o.x; translationY = o.y
                            if (isDragged) { scaleX = 1.08f; scaleY = 1.08f }
                        }
                        .semantics {
                            contentDescription = "从工具栏移除${item.label}"
                            onClick { currentOnRemove(id); true }
                        }
                        .testTag("quick-action-top:$id"),
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(circleBg),
                            contentAlignment = Alignment.Center) {
                            ToolbarButtonIcon(item, tint = keyTextColor.copy(alpha = .85f),
                                modifier = Modifier.size(22.dp), active = isActive(id))
                        }
                        Box(Modifier.align(Alignment.TopEnd).size(36.dp)
                            .testTag("quick-action-remove:$id"),
                            contentAlignment = Alignment.TopEnd) {
                            Box(Modifier.size(22.dp).clip(CircleShape)
                                .background(lerp(circleBg, keyTextColor, .35f)),
                                contentAlignment = Alignment.Center) {
                                Text("−", color = keyTextColor, fontSize = 13.sp, lineHeight = 13.sp, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 网格一格：圆形图标加文字；在工具栏上是蓝色，没在是灰色，点一下切换。 */
@Composable
private fun GridCell(
    item: ToolbarButtonItem,
    onToolbar: Boolean,
    accentColor: Color,
    circleBg: Color,
    keyTextColor: Color,
    active: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (onToolbar) accentColor else keyTextColor.copy(alpha = .55f)
    Column(modifier.heightIn(min = if (compact) 56.dp else 72.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
        .testTag("quick-action:${item.id}")
        .semantics { contentDescription = "${item.label}${if (onToolbar) "，已在工具栏" else ""}" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(if (compact) 36.dp else 52.dp).clip(CircleShape)
            .background(if (onToolbar) lerp(accentColor, Color.Transparent, .82f) else circleBg),
            contentAlignment = Alignment.Center) {
            ToolbarButtonIcon(item, tint = tint, modifier = Modifier.size(26.dp), active = active)
        }
        Spacer(Modifier.height(if (compact) 3.dp else 5.dp))
        Text(item.stateLabel(active), color = if (onToolbar) keyTextColor else keyTextColor.copy(alpha = .65f),
            fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
