package com.kingzcheung.xime.ui.keyboard

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kingzcheung.xime.keyboard.QuickActionLayout
import com.kingzcheung.xime.keyboard.ToolbarAction
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.keyboard.ToolbarButtonItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val LocalInlineQuickActionEditor = staticCompositionLocalOf<InlineQuickActionEditor?> { null }

internal class InlineQuickActionEditor(private val motionScope: CoroutineScope? = null) {
    var active by mutableStateOf(false)
        private set
    var toolbar by mutableStateOf<List<String>>(emptyList())
        private set
    var menu by mutableStateOf<List<String>>(emptyList())
        private set
    var unused by mutableStateOf<List<String>>(emptyList())
        private set
    var dragging by mutableStateOf<String?>(null)
        private set
    var pointer by mutableStateOf(Offset.Zero)
        private set
    var dragBounds by mutableStateOf(Rect.Zero)
        private set
    var dragFromToolbar by mutableStateOf(false)
        private set
    /** 「在菜单里直接编辑」开着且正停在菜单页：长按格子直接拖，不再先点铅笔进编辑（boss 2026-12-14 定）。 */
    var directDrag by mutableStateOf(false)
    /** 这次拖动是长按直接起的：不使用区、显隐角标、勾号都不出现，松手就保存。 */
    var directSession by mutableStateOf(false)
        private set
    /** 能长按直拖的菜单格子 id（底部按钮临时并进菜单的那几个不在内，长按照常打开功能）。 */
    var directDragIds: Set<String> = emptySet()
    /** 长按落点在可拖格子上时由宿主开编辑并返回 true；不在格子上返回 false，这次长按不归编辑器。 */
    var onDirectDragStart: ((Offset) -> Boolean)? = null
    /** 直拖松手结算：accepted 为 true 保存新顺序，false（拖出界/取消）不保存。 */
    var onDirectDragFinish: ((Boolean) -> Unit)? = null
    private var directDragEndedAtMs = 0L
    private var grabOffset = Offset.Zero
    private var original = QuickActionLayout(emptyList(), emptyList())
    private var hidden = emptySet<String>()
    private var dragStartToolbar = emptyList<String>()
    private var dragStartMenu = emptyList<String>()
    private var lastHover: String? = null
    private var toolbarSize = androidx.compose.ui.geometry.Size.Zero
    private var menuSize = androidx.compose.ui.geometry.Size.Zero
    private val bounds = mutableMapOf<String, Rect>()
    private val coordinates = mutableMapOf<String, LayoutCoordinates>()
    private val owners = mutableMapOf<String, Any>()
    private val motions = mutableMapOf<String, QuickActionMotion>()
    private var orderRevision = 0
    var rootCoordinates: LayoutCoordinates? = null
    var toolbarArea = Rect.Zero
    var menuArea = Rect.Zero

    fun start(saved: QuickActionLayout, visibleToolbar: List<String>, visibleMenu: List<String>,
        available: List<String> = emptyList(), direct: Boolean = false) {
        original = saved
        toolbar = visibleToolbar
        menu = visibleMenu
        directSession = direct
        // 底部按钮栏里的不在这里编辑（菜单里直接编辑只管工具栏和菜单），也不列进「不使用」，保存时原样留着。
        unused = available.distinct().filter { it !in saved.toolbar && it !in saved.menu && it !in saved.bottom }
        hidden = (saved.toolbar + saved.menu).toSet() - (toolbar + menu).toSet()
        // 长按直拖是手指还按在格子上就开编辑，紧接着 begin 要用格子现成的登记位置，不能清。
        if (!direct) {
            bounds.clear()
            coordinates.clear()
            owners.clear()
        }
        motions.values.forEach { it.job?.cancel() }
        motions.clear()
        orderRevision = 0
        toolbarSize = androidx.compose.ui.geometry.Size.Zero
        menuSize = androidx.compose.ui.geometry.Size.Zero
        active = true
    }

    /** Hidden entries remain in the editor and rejoin the end of the visible menu. */
    fun toggleVisibility(id: String) {
        if (!active || dragging != null) return
        // 「设置」不能撤掉，否则进不了设置页（他 11-14 定的，和「排列」面板一致）。
        if (id == QuickActionLayout.PINNED && id !in unused) return
        when (id) {
            in menu -> { menu = menu - id; unused = unused + id }
            in unused -> { unused = unused - id; menu = menu + id }
        }
    }

    fun finish(): QuickActionLayout {
        val result = QuickActionLayout.restoreHidden(QuickActionLayout(toolbar, menu, original.bottom), original, hidden)
        cancel()
        return result
    }

    fun cancel() {
        active = false; directSession = false; dragging = null
        // 直拖待命时格子还要登记位置等下一次长按，不能清；离开菜单页时 directDrag 关掉，
        // 格子卸载会自己注销。
        if (!directDrag) { bounds.clear(); coordinates.clear(); owners.clear() }
        motions.values.forEach { it.job?.cancel() }; motions.clear()
    }

    /** 落点压着的格子（只认 [ids] 里的），长按直拖开编辑前先拿它判断归不归编辑器。 */
    fun cellAt(point: Offset, ids: Set<String>): String? =
        bounds.entries.firstOrNull { it.key in ids && it.value.contains(point) }?.key

    fun noteDirectDragEnded(nowMs: Long = System.currentTimeMillis()) { directDragEndedAtMs = nowMs }

    /** 直拖刚松手那一下不算点格子，免得拖完顺手把功能打开。 */
    fun shouldSuppressMenuClick(nowMs: Long = System.currentTimeMillis()): Boolean =
        directDragEndedAtMs > 0L && nowMs - directDragEndedAtMs in 0..600L
    fun register(id: String, rect: Rect) {
        bounds[id] = rect
        if (id in toolbar) toolbarSize = rect.size else if (id in menu) menuSize = rect.size
    }
    fun registerMenuSize(rect: Rect) { if (rect.width > 0 && rect.height > 0) menuSize = rect.size }
    fun register(id: String, layout: LayoutCoordinates, owner: Any) {
        register(id, layout.boundsInRoot()); coordinates[id] = layout; owners[id] = owner
        val root = rootCoordinates?.takeIf { it.isAttached } ?: return
        val target = root.localPositionOf(layout, Offset.Zero)
        val motion = motionFor(id)
        val previous = motion.position
        if (previous != null && previous != target && motion.revision != orderRevision &&
            dragging != null && id != dragging && motionScope != null) {
            val from = previous + motion.offset.value - target
            motion.job?.cancel()
            motion.job = motionScope.launch(start = CoroutineStart.UNDISPATCHED) {
                motion.offset.snapTo(from)
                motion.offset.animateTo(Offset.Zero, tween(220, easing = FastOutSlowInEasing))
            }
        }
        motion.position = target
        motion.revision = orderRevision
    }
    fun unregister(id: String, owner: Any) {
        if (owners[id] === owner) { bounds.remove(id); coordinates.remove(id); owners.remove(id) }
    }
    fun begin(point: Offset): Boolean {
        pointer = point
        val entry = bounds.entries.firstOrNull { it.value.contains(point) }
        dragging = entry?.key
        if (entry != null) {
            dragFromToolbar = entry.key in toolbar
            dragStartToolbar = toolbar
            dragStartMenu = menu
            lastHover = null
            val root = rootCoordinates?.takeIf { it.isAttached }
            val item = coordinates[entry.key]?.takeIf { it.isAttached }
            dragBounds = if (root != null && item != null) root.localBoundingBoxOf(item, clipBounds = false) else entry.value
            grabOffset = toLocal(point) - dragBounds.topLeft
            if (dragFromToolbar) {
                val side = minOf(dragBounds.width, dragBounds.height)
                grabOffset = Offset(grabOffset.x * side / dragBounds.width, grabOffset.y * side / dragBounds.height)
                dragBounds = Rect(Offset.Zero, androidx.compose.ui.geometry.Size(side, side))
            }
        }
        return entry != null
    }
    fun move(point: Offset) { pointer = point; reorderAt(point) }
    fun refreshHover() { reorderAt(pointer) }
    fun toRoot(point: Offset): Offset = rootCoordinates?.takeIf { it.isAttached }?.localToRoot(point) ?: point
    fun toLocal(point: Offset): Offset = rootCoordinates?.takeIf { it.isAttached }?.let {
        it.localPositionOf(it.findRootCoordinates(), point)
    } ?: point
    fun dragTopLeft(): Offset = toLocal(pointer) - grabOffset
    fun motionFor(id: String): QuickActionMotion = motions.getOrPut(id) { QuickActionMotion() }
    fun cancelDrag() {
        if (dragging != null) { toolbar = dragStartToolbar; menu = dragStartMenu }
        dragging = null
        lastHover = null
    }
    /** 松手结算：落在格子/工具栏/菜单区里算数（返回 true），拖到外面恢复原顺序（false）。 */
    fun drop(point: Offset): Boolean {
        if (dragging == null) return false
        if (point != pointer) move(point)
        val onItem = bounds.values.any { it.inflate(minOf(it.width, it.height) * .3f).contains(point) }
        if (!onItem && !toolbarArea.contains(point) && !menuArea.contains(point)) { cancelDrag(); return false }
        dragging = null
        lastHover = null
        return true
    }
    private fun reorderAt(point: Offset) {
        val source = dragging ?: return
        val target = bounds.entries.firstOrNull { it.value.contains(point) }?.key
            ?: bounds.entries.filter { (_, rect) -> rect.inflate(minOf(rect.width, rect.height) * .3f).contains(point) }
                .minByOrNull { (_, rect) -> (rect.center - point).getDistanceSquared() }?.key
        if (target == source) { lastHover = null; return }
        if (target != null || toolbarArea.contains(point) || menuArea.contains(point)) {
            val inToolbar = if (target != null) target in toolbar else toolbarArea.contains(point)
            if (dragFromToolbar != inToolbar) {
                val size = if (inToolbar) {
                    val raw = toolbarSize.takeIf { it.width > 0f } ?: androidx.compose.ui.geometry.Size(toolbarArea.height, toolbarArea.height)
                    val side = minOf(raw.width, raw.height)
                    androidx.compose.ui.geometry.Size(side, side)
                } else {
                    menuSize.takeIf { it.width > 0f } ?: androidx.compose.ui.geometry.Size(menuArea.width / 4f, menuArea.height / 2f)
                }
                if (size.width > 0f && size.height > 0f) {
                    dragBounds = Rect(Offset.Zero, size)
                    grabOffset = Offset(size.width / 2f, size.height / 2f)
                }
                dragFromToolbar = inToolbar
            }
            // A blank area can accept an item from the other section, but hovering over
            // whitespace in its current section must not repeatedly jump it to the end.
            if (target == null && (source in toolbar) == inToolbar) { lastHover = null; return }
            val hover = target ?: if (inToolbar) "#toolbar" else "#menu"
            if (hover == lastHover) return
            lastHover = hover
            val oldDestination = if (inToolbar) toolbar else menu
            val targetIndex = target?.let { oldDestination.indexOf(it) }?.takeIf { it >= 0 }
            val bar = toolbar.toMutableList().apply { remove(source) }
            val cards = menu.toMutableList().apply { remove(source) }
            val destination = if (inToolbar) bar else cards
            destination.add((targetIndex ?: destination.size).coerceAtMost(destination.size), source)
            if (toolbar != bar || menu != cards) {
                orderRevision++
                toolbar = bar
                menu = cards
            }
        } else lastHover = null
    }
}

internal class QuickActionMotion {
    val offset = Animatable(Offset.Zero, Offset.VectorConverter)
    var position: Offset? = null
    var revision = 0
    var job: Job? = null
}

@Composable
internal fun Modifier.inlineQuickActionTarget(id: String): Modifier {
    val editor = LocalInlineQuickActionEditor.current ?: return this
    // 直拖待命时也登记：长按落点靠它判断压着哪个格子。
    if (!editor.active && !editor.directDrag) return this
    val owner = remember(editor, id) { Any() }
    DisposableEffect(editor, id, owner) { onDispose { editor.unregister(id, owner) } }
    return onGloballyPositioned { editor.register(id, it, owner) }
}

/** Animate the visible content only; the measured slot remains the drag target. */
@Composable
internal fun Modifier.inlineQuickActionMotion(id: String): Modifier {
    val editor = LocalInlineQuickActionEditor.current ?: return this
    if (!editor.active && !editor.directDrag) return this
    val motion = remember(editor, id) { editor.motionFor(id) }
    return graphicsLayer {
        translationX = motion.offset.value.x
        translationY = motion.offset.value.y
    }
}

/**
 * 长按拖动：编辑中（active）照旧整块键盘都能起拖；直拖待命（directDrag）时只认菜单区里
 * 压着格子的长按，落点不在格子上就放行，工具栏长按排序、格子长按打开功能都不受影响。
 * 手势常驻不随 active 重启：直拖是长按到点才开编辑，重启手势会把正在拖的这一把掐掉。
 */
internal fun Modifier.inlineQuickActionGestures(editor: InlineQuickActionEditor): Modifier =
    onGloballyPositioned { editor.rootCoordinates = it }
        .pointerInput(editor) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (!editor.active && !editor.directDrag) return@awaitEachGesture
                if (!editor.active && !editor.menuArea.contains(editor.toRoot(down.position))) {
                    return@awaitEachGesture
                }
                val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                var point = editor.toRoot(longPress.position)
                val direct = !editor.active
                if (direct && editor.onDirectDragStart?.invoke(point) != true) return@awaitEachGesture
                if (!editor.begin(point)) {
                    if (direct) editor.onDirectDragFinish?.invoke(false)
                    return@awaitEachGesture
                }
                val completed = drag(down.id) { change ->
                    point = editor.toRoot(change.position)
                    editor.move(point)
                    change.consume()
                }
                if (completed) {
                    val accepted = editor.drop(point)
                    if (direct) editor.onDirectDragFinish?.invoke(accepted)
                } else {
                    editor.cancelDrag()
                    if (direct) editor.onDirectDragFinish?.invoke(false)
                }
            }
        }

/** A single overlay follows the pointer across the toolbar, pager and their clipping boundaries. */
@Composable
internal fun BoxScope.InlineQuickActionOverlay(
    editor: InlineQuickActionEditor,
    actions: List<ToolbarAction>,
    keyColor: Color,
    textColor: Color,
    accentColor: Color,
) {
    val density = LocalDensity.current
    val id = editor.dragging ?: return
    val action = actions.firstOrNull { it.item.id == id } ?: return
    val bounds = editor.dragBounds
    if (bounds.width <= 0f || bounds.height <= 0f) return
    val width = with(density) { bounds.width.toDp() }
    val height = with(density) { bounds.height.toDp() }
    Box(Modifier.offset {
        val position = editor.dragTopLeft()
        IntOffset(position.x.roundToInt(), position.y.roundToInt())
    }.size(width, height).zIndex(21f)
        .shadow(6.dp, RoundedCornerShape(12.dp))
        .clearAndSetSemantics { testTag = "quick-action-drag-preview" }, contentAlignment = Alignment.Center) {
        // 空位在菜单里平时是空格子（MenuItemButton 不画），拿起来时照工具栏那样画虚线框。
        if (editor.dragFromToolbar || action.item is ToolbarButtonItem.Blank) {
            // 和「排列」面板一样：拿起来的是按钮本身，圆角卡片加阴影，不画椭圆、圆圈描边（他 11-14 要求）。
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(keyColor),
                contentAlignment = Alignment.Center) {
                ToolbarButtonIcon(action.item, tint = if (action.active) accentColor else textColor,
                    modifier = Modifier.size(22.dp), active = action.active)
            }
        } else {
            val toggle = (action.item as? ToolbarButtonItem.Builtin)?.button in ToolbarButton.TOGGLES
            CompositionLocalProvider(LocalInlineQuickActionEditor provides null) {
                MenuItemButton(MenuItem(label = action.item.stateLabel(action.active), action = {},
                    toolbarItem = action.item, selected = if (toggle) action.active else null),
                    keyColor, textColor, Modifier.fillMaxSize())
            }
        }
    }
}
