package com.kingzcheung.xime.ui.menubar

import com.kingzcheung.xime.ui.keyboard.clipboardPanelCollapseGesture
import com.kingzcheung.xime.ui.keyboard.clipboardPanelExpandGesture
import com.kingzcheung.xime.ui.keyboard.keyboardPanelBackground
import com.kingzcheung.xime.ui.keyboard.stateLabel
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.IntOffset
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
import kotlin.math.roundToInt

/**
 * 定制工具栏（豆包式点选）：顶部是现在的工具栏，每个按钮右上角带「−」，点一下拿下来；
 * 最左边蓝色圆形「✓」是完成。中间选按钮不满一行时靠左还是靠右吸附。下面圆角卡片里
 * 4 列 × 2 行翻页列全部功能，已经在工具栏上的图标是蓝色、没在的是灰色，点一下就上去、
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
    // 下方网格列全部工具（boss 2026-12-23：缺工具）：字幕/录音未装、语音关着、
    // 布局手势不适用等条件隐藏的也列出来能加，加了等条件满足就出现。
    val hidden = emptySet<String>()
    val layout = saved
    // Mode entries (one-handed/floating) pinned to first page next to keyboard adjust:
    // boss could not find one-handed buried on later pages (2026-12-23).
    val modeFirst = listOf("float", "one_handed", "floating")
    val gridItems = allButtons.filter { it !is ToolbarButtonItem.Blank }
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

    // 图标多时顶部占三行，默认高度下网格会被挤掉：自动把面板拉高（boss/Cloud 2026-12-23）。
    val panelExpansion = com.kingzcheung.xime.ui.keyboard.LocalClipboardPanelExpansion.current
    LaunchedEffect(layout.toolbar.size > 10, panelExpansion) {
        if (layout.toolbar.size > 10) panelExpansion?.setExpanded(true)
    }
    Column(modifier.fillMaxWidth().keyboardPanelBackground(backgroundColor).padding(bottom = bottomPaddingDp.dp)) {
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
        Row(Modifier.fillMaxWidth().padding(vertical = if (layout.toolbar.size > 10) 2.dp else 6.dp), horizontalArrangement = Arrangement.Center) {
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
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp, vertical = if (layout.toolbar.size > 10) 2.dp else 6.dp)
            .clip(RoundedCornerShape(20.dp)).background(cardBg)
            .clipboardPanelCollapseGesture(true) { true }
            .testTag("quick-actions-grid")) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().weight(1f)) { page ->
                val items = pages.getOrElse(page) { emptyList() }
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (layout.toolbar.size > 10) 2.dp else 10.dp),
                    verticalArrangement = Arrangement.SpaceEvenly) {
                    items.chunked(4).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth()) {
                            rowItems.forEach { item ->
                                val onToolbar = if (item is ToolbarButtonItem.Blank)
                                    layout.toolbar.any { ToolbarBlanks.isBlank(it) } else item.id in layout.toolbar
                                GridCell(item, onToolbar, accentColor, circleBg, keyTextColor, isActive(item.id),
                                    Modifier.weight(1f), compact = layout.toolbar.size > 10) { toggle(item.id) }
                            }
                            repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (items.size <= 4) Spacer(Modifier.height(if (layout.toolbar.size > 10) 60.dp else 84.dp))
                }
            }
            if (pages.size > 1) Row(Modifier.fillMaxWidth().padding(bottom = if (layout.toolbar.size > 10) 4.dp else 8.dp)
                .testTag("quick-actions-dots"),
                horizontalArrangement = Arrangement.Center) {
                pages.indices.forEach { index ->
                    Box(Modifier.padding(horizontal = 3.dp).size(6.dp).clip(CircleShape)
                        .background(if (index == pagerState.currentPage) keyTextColor
                            else keyTextColor.copy(alpha = .3f)))
                }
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

/** Top area: all toolbar icons wrap (FlowRow) so every icon is visible and tappable,
 * no horizontal scrolling (boss 2026-12-23: rightmost icons were cut off).
 * Tap (both axes under touchSlop) removes; exceeding slop drags to reorder by
 * row/column, cross-row allowed. A mainly-vertical swipe cancels without removing
 * and is not consumed, so the outer panel expand gesture still works.
 * Order comes straight from [ids]; drag preview is a temporary copy. */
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
    var preview by remember { mutableStateOf<List<String>?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    val currentIds by rememberUpdatedState(ids)
    val currentOnRemove by rememberUpdatedState(onRemove)
    val currentOnReorder by rememberUpdatedState(onReorder)
    LaunchedEffect(ids) { preview = null }
    val display = preview ?: ids
    BoxWithConstraints(modifier.testTag("quick-actions-top-row")) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        // 52dp pitch normally; shrink pitch only if icons would exceed 3 rows.
        val basePitch = with(density) { 52.dp.toPx() }
        val colsAtBase = (widthPx / basePitch).toInt().coerceAtLeast(1)
        val cols = if (display.size <= colsAtBase * 3) colsAtBase
            else ((display.size + 2) / 3).coerceAtLeast(1)
        val pitchPx = if (cols == colsAtBase) basePitch else widthPx / cols
        val cellDp = with(density) { pitchPx.toDp() }
        val currentCols by rememberUpdatedState(cols)
        val currentPitch by rememberUpdatedState(pitchPx)
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = cols) {
            display.forEach { id ->
                val item = itemById[id] ?: return@forEach
                androidx.compose.runtime.key(id) {
                    Box(Modifier.size(cellDp)
                        .zIndex(if (dragging == id) 1f else 0f)
                        .offset { IntOffset(
                            if (dragging == id) dragOffset.x.roundToInt() else 0,
                            if (dragging == id) dragOffset.y.roundToInt() else 0) }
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
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) { up = true; break }
                                        val totalX = change.position.x - down.position.x
                                        val totalY = change.position.y - down.position.y
                                        if (!draggingNow) {
                                            val slop = viewConfiguration.touchSlop
                                            val heldMs = change.uptimeMillis - down.uptimeMillis
                                            // 快竖划（60ms 内竖向为主）是拉面板：取消且不消费，
                                            // 外层 expand 手势照常工作。按住或慢拖超过 60ms 再移动算拖动，
                                            // 竖直拖一行跨行换位不受影响（Cloud 2026-12-23 二选一取此）。
                                            if (kotlin.math.abs(totalY) > slop &&
                                                kotlin.math.abs(totalY) > kotlin.math.abs(totalX) * 1.5f &&
                                                heldMs < 60) {
                                                cancelled = true; break
                                            }
                                            if (kotlin.math.abs(totalX) > slop ||
                                                kotlin.math.abs(totalY) > slop) {
                                                draggingNow = true; dragging = id
                                                preview = currentIds
                                            }
                                        }
                                        if (draggingNow) {
                                            change.consume()
                                            val order = preview ?: currentIds
                                            val to = (startIndex +
                                                (totalX / pitchNow).roundToInt() +
                                                (totalY / pitchNow).roundToInt() * colsNow)
                                                .coerceIn(0, order.lastIndex)
                                            val from = order.indexOf(id)
                                            if (from >= 0 && to != from) {
                                                preview = order.toMutableList()
                                                    .apply { add(to, removeAt(from)) }
                                            }
                                            val now = (preview ?: order).indexOf(id)
                                            dragOffset = Offset(
                                                totalX - (now % colsNow - startIndex % colsNow) * pitchNow,
                                                totalY - (now / colsNow - startIndex / colsNow) * pitchNow,
                                            )
                                        }
                                    }
                                    if (draggingNow) {
                                        val order = preview
                                        if (order != null && order != currentIds) currentOnReorder(order)
                                        // 保存后一律清预览：被规整回原位时 ids 没变，
                                        // 不清的话预览顺序会卡住跟保存的不一致。
                                        preview = null
                                    } else if (up && !cancelled) {
                                        currentOnRemove(id)
                                    }
                                } finally {
                                    dragging = null; dragOffset = Offset.Zero
                                    preview = null
                                }
                            }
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
    Column(modifier.height(if (compact) 60.dp else 84.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
        .testTag("quick-action:${item.id}")
        .semantics { contentDescription = "${item.label}${if (onToolbar) "，已在工具栏" else ""}" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(if (compact) 40.dp else 52.dp).clip(CircleShape)
            .background(if (onToolbar) lerp(accentColor, Color.Transparent, .82f) else circleBg),
            contentAlignment = Alignment.Center) {
            ToolbarButtonIcon(item, tint = tint, modifier = Modifier.size(26.dp), active = active)
        }
        Spacer(Modifier.height(5.dp))
        Text(item.stateLabel(active), color = if (onToolbar) keyTextColor else keyTextColor.copy(alpha = .65f),
            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
