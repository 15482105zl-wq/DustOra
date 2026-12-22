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
import androidx.compose.foundation.gestures.PointerEventTimeoutCancellationException
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.withTimeout
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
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
 * 顶部长按拖动仍可排序。面板能像剪贴板一样拉高。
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
    val hidden = allButtons.map { it.id }.filterNot { it == QuickActionLayout.PINNED || isShown(it) }.toSet()
    val layout = QuickActionLayout(saved.toolbar - hidden, saved.menu - hidden, saved.bottom - hidden)
    // 网格只列当前键盘真有的功能；空位只列一个（点一下加一个空位，再点拿掉最后一个）。
    val gridItems = allButtons.filter { it.id !in hidden && it !is ToolbarButtonItem.Blank } +
        listOf(ToolbarButtonItem.Blank(ToolbarBlanks.ALL_IDS.first()))
    var alignRight by remember { mutableStateOf(SettingsPreferences.isToolbarAlignRight(context)) }
    val circleBg = lerp(keyBgColor, keyTextColor, .08f)
    val cardBg = lerp(backgroundColor, keyTextColor, .06f)

    fun save(edited: QuickActionLayout) {
        onUpdateQuickActions?.invoke(QuickActionLayout.restoreHidden(edited, saved, hidden))
    }
    fun toggle(id: String) {
        if (ToolbarBlanks.isBlank(id)) {
            val placed = layout.toolbar.filter { ToolbarBlanks.isBlank(it) }
            if (placed.isNotEmpty()) save(layout.copy(toolbar = layout.toolbar - placed.last()))
            else ToolbarBlanks.nextFree(saved.toolbar + saved.menu + saved.bottom)?.let { free ->
                save(layout.copy(toolbar = layout.toolbar + free))
            }
            return
        }
        save(QuickActionLayout.toggleToolbar(layout, id))
    }

    Column(modifier.fillMaxWidth().keyboardPanelBackground(backgroundColor).padding(bottom = bottomPaddingDp.dp)) {
        // 顶部：蓝色「✓」完成 + 现在的工具栏（带「−」，点一下拿下来；长按拖动排序）。
        Row(Modifier.fillMaxWidth().clipboardPanelExpandGesture().height(64.dp)
            .padding(horizontal = 12.dp).testTag("quick-actions-header"),
            verticalAlignment = Alignment.CenterVertically) {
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
                    save(layout.copy(toolbar = reorderVisibleToolbar(layout.toolbar, order)))
                },
                modifier = Modifier.weight(1f),
            )
        }
        // 中间：靠左 / 靠右吸附。
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.Center) {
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
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(20.dp)).background(cardBg)
            .clipboardPanelCollapseGesture(true) { true }
            .testTag("quick-actions-grid")) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().weight(1f)) { page ->
                val items = pages.getOrElse(page) { emptyList() }
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.SpaceEvenly) {
                    items.chunked(4).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth()) {
                            rowItems.forEach { item ->
                                val onToolbar = if (item is ToolbarButtonItem.Blank)
                                    layout.toolbar.any { ToolbarBlanks.isBlank(it) } else item.id in layout.toolbar
                                GridCell(item, onToolbar, accentColor, circleBg, keyTextColor, isActive(item.id),
                                    Modifier.weight(1f)) { toggle(item.id) }
                            }
                            repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (items.size <= 4) Spacer(Modifier.height(84.dp))
                }
            }
            if (pages.size > 1) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp),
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
        .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp)
        .testTag("toolbar-align:$label")
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) accentColor else textColor.copy(alpha = .65f), fontSize = 13.sp)
    }
}

/** 顶部现在的工具栏：圆形按钮右上角「−」小圆标；点按钮或「−」拿下来，长按拖动排序。 */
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
    var order by remember(ids) { mutableStateOf(ids) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val currentIds by rememberUpdatedState(ids)
    val currentOnRemove by rememberUpdatedState(onRemove)
    val currentOnReorder by rememberUpdatedState(onReorder)
    val pitchPx = with(LocalDensity.current) { 52.dp.toPx() }
    Row(modifier.horizontalScroll(rememberScrollState(), enabled = dragging == null)
        .testTag("quick-actions-top-row"), verticalAlignment = Alignment.CenterVertically) {
        order.forEach { id ->
            val item = itemById[id] ?: return@forEach
            androidx.compose.runtime.key(id) {
                var appeared by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { appeared = true }
                AnimatedVisibility(visible = appeared, enter = fadeIn() + scaleIn(initialScale = .6f)) {
                    Box(Modifier.size(52.dp)
                        .zIndex(if (dragging == id) 1f else 0f)
                        .offset { IntOffset(if (dragging == id) dragOffset.roundToInt() else 0, 0) }
                        // 点一下拿下来、长按拖动排序，同一个手势自己判：原来长按拖动在外层、
                        // 点击在内层小圆标上，减号点下去没反应（boss 2026-12-22 真机）。
                        .pointerInput(id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var tapped = false
                                var longPressed = false
                                try {
                                    withTimeout(viewConfiguration.longPressTimeoutMillis) {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) { tapped = true; break }
                                            if ((change.position - down.position).getDistance() >
                                                viewConfiguration.touchSlop) break
                                        }
                                    }
                                } catch (_: PointerEventTimeoutCancellationException) {
                                    longPressed = true
                                }
                                if (tapped) {
                                    currentOnRemove(id)
                                    return@awaitEachGesture
                                }
                                if (!longPressed) return@awaitEachGesture
                                dragging = id; dragOffset = 0f
                                val completed = drag(down.id) { change ->
                                    change.consume()
                                    dragOffset += change.positionChange().x
                                    val from = order.indexOf(id)
                                    val to = (from + (dragOffset / pitchPx).roundToInt())
                                        .coerceIn(0, order.lastIndex)
                                    if (from >= 0 && to != from) {
                                        order = order.toMutableList().apply { add(to, removeAt(from)) }
                                        dragOffset -= (to - from) * pitchPx
                                    }
                                }
                                if (completed) {
                                    if (order != currentIds) currentOnReorder(order)
                                } else {
                                    order = currentIds
                                }
                                dragging = null; dragOffset = 0f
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
                        // 减号小圆标只有 22dp，手指点偏一点就落在两个图标之间的死区里没反应
                        // （boss 2026-12-22 真机：减号点不动）。命中区放大到 36dp，样子不变：
                        // 小圆标仍贴右上角，命中区向左下多盖一圈（盖住的也是这个图标，点哪都是拿下来）。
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
    onClick: () -> Unit,
) {
    val tint = if (onToolbar) accentColor else keyTextColor.copy(alpha = .55f)
    Column(modifier.height(84.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)
        .testTag("quick-action:${item.id}")
        .semantics { contentDescription = "${item.label}${if (onToolbar) "，已在工具栏" else ""}" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(52.dp).clip(CircleShape)
            .background(if (onToolbar) lerp(accentColor, Color.Transparent, .82f) else circleBg),
            contentAlignment = Alignment.Center) {
            ToolbarButtonIcon(item, tint = tint, modifier = Modifier.size(26.dp), active = active)
        }
        Spacer(Modifier.height(5.dp))
        Text(item.stateLabel(active), color = if (onToolbar) keyTextColor else keyTextColor.copy(alpha = .65f),
            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
