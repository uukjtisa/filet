package dev.niccc2007.filet.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.home.HomeArrange.DriveKind
import dev.niccc2007.filet.home.HomeArrange.Layout
import dev.niccc2007.filet.ui.tabs.Tiles
import dev.niccc2007.filet.ui.reduceMotion
import dev.niccc2007.filet.ui.theme.Filet
import java.util.Locale
import kotlinx.coroutines.launch

/** One tile in Home's drive row: its id, the group it belongs to, and whether it is taken off Home. */
internal data class DriveSlot(val id: String, val kind: DriveKind, val hidden: Boolean)

/** ease-out as CSS spells it, the mock's `.18s ease-out` and `.14s ease-out`. */
private val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)

/** The mock's HOLD_MS: how long a drive is held before it lifts. */
private const val HOLD_MS = 350L

/**
 * Home's drives: one wrapping row, or a row per [DriveKind] under its name.
 *
 * In the edit state every drive is drawn, the hidden ones faint, each with an eye at its corner;
 * a drive held for [HOLD_MS] lifts and follows the finger, and passing over another drive moves it
 * there while the drives it passed slide out of its way. Grouped, a drive moves only within its own
 * group. The new order is handed to [onDrop] once, when the finger lets go - nothing is written
 * while the drag is still deciding.
 *
 * Outside the edit state this is just the rows, with [drawTile] doing what a tile does.
 *
 * @param slots in the order they are drawn; hidden ones only while [editing].
 * @param drawTile draws one tile; given whether it is being edited.
 */
@Composable
internal fun DriveRows(
    slots: List<DriveSlot>,
    layout: Layout,
    /** The groups' order when [layout] is grouped. See `HomeArrange.groupOrder`. */
    groups: List<DriveKind>,
    /** A group moved up (-1) or down (1) by its heading's arrows in the edit state. */
    onGroupMove: (DriveKind, Int) -> Unit,
    /** The groups folded to their titles, which the edit state opens, or their drives couldn't be moved. */
    folded: (DriveKind) -> Boolean,
    onFold: (DriveKind) -> Unit,
    editing: Boolean,
    onEye: (String) -> Unit,
    onDrop: (List<String>) -> Unit,
    onLift: () -> Unit,
    drawTile: @Composable (DriveSlot, Boolean) -> Unit,
) {
    val byId = slots.associateBy { it.id }
    /** The order while a drag is deciding it; null when nothing is held. */
    var working by remember { mutableStateOf<List<String>?>(null) }
    var held by remember { mutableStateOf<String?>(null) }
    val order = working?.filter { it in byId }?.let { w -> w + slots.map { it.id }.filter { it !in w } } ?: slots.map { it.id }
    /** Each tile's place within this block, for finding the drive under the finger. */
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    val container = remember { arrayOfNulls<LayoutCoordinates>(1) }

    val base = LocalViewConfiguration.current
    val config = remember(base) {
        object : ViewConfiguration by base {
            override val longPressTimeoutMillis: Long get() = HOLD_MS
        }
    }

    val group: @Composable (List<String>) -> Unit = { ids ->
        Tiles {
            for (id in ids) {
                key(id) {
                    tile {
                        DriveTile(
                            slot = byId.getValue(id),
                            editing = editing,
                            held = held == id,
                            container = container,
                            onBounds = { r -> bounds[id] = r },
                            onLift = {
                                held = id
                                working = order
                                onLift()
                            },
                            onFinger = { finger ->
                                val now = working ?: return@DriveTile
                                val over = bounds.entries.firstOrNull { (k, r) -> k != id && k in byId && r.contains(finger) }?.key
                                    ?: return@DriveTile
                                if (!HomeArrange.canMove(layout, byId.getValue(id).kind, byId.getValue(over).kind)) return@DriveTile
                                val next = HomeArrange.passed(now, id, over)
                                if (next != now) working = next
                            },
                            onLetGo = {
                                val done = working
                                held = null
                                working = null
                                if (done != null && done != slots.map { it.id }) onDrop(done)
                            },
                            onEye = { onEye(id) },
                            draw = drawTile,
                        )
                    }
                }
            }
        }
    }

    CompositionLocalProvider(LocalViewConfiguration provides if (editing) config else base) {
        Column(Modifier.fillMaxWidth().onGloballyPositioned { container[0] = it }) {
            when (layout) {
                Layout.FLOW -> group(order)
                Layout.GROUPED -> {
                    val drawn = groups.filter { kind -> order.any { byId[it]?.kind == kind } }
                    for ((place, kind) in drawn.withIndex()) {
                    val ids = order.filter { byId[it]?.kind == kind }
                    // The group being dragged in draws over the ones after it, so a drive pulled
                    // past its group's edge is not drawn under the next group's tiles.
                    key(kind) {
                    Box(Modifier.zIndex(if (held != null && byId[held!!]?.kind == kind) 1f else 0f)) {
                        Column {
                            // Bug identified here: grouped, the groups were drawn in a fixed order
                            // and the edit state offered no way to change it - the drives inside a
                            // group moved, the groups did not. In the edit state each heading has
                            // the same up and down arrows as a card's strip.
                            val shut = !editing && folded(kind)
                            val still = reduceMotion()
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                GroupRule(kind.title, ids.size, shut, Modifier.weight(1f), onToggle = if (editing) null else ({ onFold(kind) }))
                                if (editing && drawn.size > 1) {
                                    StripButton(FiletIcons.CaretUp, null, arrow = true, enabled = place > 0, describe = "Move ${kind.title} up") { onGroupMove(kind, -1) }
                                    StripButton(FiletIcons.CaretDown, null, arrow = true, enabled = place < drawn.lastIndex, describe = "Move ${kind.title} down") { onGroupMove(kind, 1) }
                                    Spacer(Modifier.width(8.dp))
                                }
                            }
                            AnimatedVisibility(
                                !shut,
                                enter = if (still) EnterTransition.None else expandVertically(tween(FOLD_MS, easing = EaseOut), expandFrom = Alignment.Top),
                                exit = if (still) ExitTransition.None else shrinkVertically(tween(FOLD_MS, easing = EaseOut), shrinkTowards = Alignment.Top),
                            ) { group(ids) }
                        }
                    }
                    }
                    }
                }
            }
        }
    }
}

/**
 * A drive group's title in a line across the whole card: a short stub, the title where a plain one
 * would start, the rest of the line, and a thin arrow at the end, down while the group is open and
 * right while it is folded. Folded, the title carries how many drives are in there, since nothing
 * else would say so. The whole line is the button; with no [onToggle] (the edit state) it is a
 * title and has no arrow.
 */
@Composable
private fun GroupRule(title: String, count: Int, shut: Boolean, modifier: Modifier, onToggle: (() -> Unit)?) {
    val colors = Filet.colors
    val rule = colors.fg3.copy(alpha = 0.45f)
    val turn = animateFloatAsState(if (shut) 0f else 90f, tween(if (reduceMotion()) 0 else FOLD_MS, easing = EaseOut), label = "fold")
    Row(
        modifier
            .then(
                if (onToggle == null) Modifier
                else Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = if (shut) "Show" else "Hide", role = Role.Button, onClick = onToggle)
                    .semantics { stateDescription = if (shut) "Folded" else "Open" },
            )
            .heightIn(min = 34.dp)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(9.dp).height(1.dp).background(rule))
        Spacer(Modifier.width(6.dp))
        Text(
            title.uppercase(Locale.US) + if (shut) " · $count" else "",
            fontSize = 9.sp,
            letterSpacing = 0.8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = colors.fg3,
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).height(1.dp).background(rule))
        if (onToggle != null) {
            Spacer(Modifier.width(6.dp))
            // Turned while drawing, so a step of the turn lays nothing out again.
            Icon(FiletIcons.Chevron, null, tint = colors.fg3, modifier = Modifier.size(13.dp).graphicsLayer { rotationZ = turn.value })
        }
    }
}

/** How long a group takes to fold or open. */
private const val FOLD_MS = 170

/**
 * One drive, with the edit state's eye, lift and slide.
 *
 * Two boxes on purpose. The outer one is laid out and takes the finger; the inner one is moved
 * by `graphicsLayer`. Where a tile is in the row and where it is drawn are then two separate
 * answers, so the finger's position stays measured against the slot, and the slide from the old
 * slot to the new one (the mock's FLIP) never feeds back into the position it was measured from.
 */
@Composable
private fun DriveTile(
    slot: DriveSlot,
    editing: Boolean,
    held: Boolean,
    container: Array<LayoutCoordinates?>,
    onBounds: (Rect) -> Unit,
    onLift: () -> Unit,
    onFinger: (Offset) -> Unit,
    onLetGo: () -> Unit,
    onEye: () -> Unit,
    draw: @Composable (DriveSlot, Boolean) -> Unit,
) {
    val colors = Filet.colors
    val scope = rememberCoroutineScope()
    /** Where the drawing is relative to the slot: the finger while held, the slide otherwise. */
    val shift = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val last = remember { arrayOfNulls<Offset>(1) }
    val grab = remember { arrayOf(Offset.Zero) }
    val lift by animateFloatAsState(if (held) 1f else 0f, tween(140, easing = EaseOut), label = "lift")
    val lifted by rememberUpdatedState(onLift)
    val finger by rememberUpdatedState(onFinger)
    val letGo by rememberUpdatedState(onLetGo)
    val isHeld by rememberUpdatedState(held)
    val isEditing by rememberUpdatedState(editing)
    val shape = RoundedCornerShape(13.dp)

    Box(
        Modifier
            .zIndex(if (held) 1f else 0f)
            // After every layout pass, parents first, so the block's own coordinates are already
            // there when a tile asks for its place within it. A scroll moves the block and its
            // tiles together, so it never reads as a tile having moved.
            .onGloballyPositioned { c ->
                val box = container[0] ?: return@onGloballyPositioned
                if (!box.isAttached) return@onGloballyPositioned
                val at = box.localPositionOf(c, Offset.Zero)
                onBounds(Rect(at, c.size.toSize()))
                val before = last[0]
                last[0] = at
                if (before == null || before == at) return@onGloballyPositioned
                // Bug identified here: this slide answered every move of a slot, and a group folding
                // above moves the ones below on every frame, so each of their drives was started
                // back from where it had been, over and over, and the groups under it seemed to
                // fold with it. Drives only change places in the edit state.
                if (!isEditing) return@onGloballyPositioned
                // The slot moved. Start the drawing where it was and let it travel; a held tile
                // only keeps its place under the finger, which the next move event then takes on.
                scope.launch {
                    shift.snapTo(shift.value + (before - at))
                    if (!isHeld) shift.animateTo(Offset.Zero, tween(180, easing = EaseOut))
                }
            }
            .then(
                if (!editing) Modifier
                else Modifier.pointerInput(slot.id) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { at ->
                            grab[0] = at
                            lifted()
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            scope.launch { shift.snapTo(change.position - grab[0]) }
                            val box = last[0] ?: return@detectDragGesturesAfterLongPress
                            finger(box + change.position)
                        },
                        onDragEnd = {
                            letGo()
                            scope.launch { shift.animateTo(Offset.Zero, tween(180, easing = EaseOut)) }
                        },
                        onDragCancel = {
                            letGo()
                            scope.launch { shift.animateTo(Offset.Zero, tween(180, easing = EaseOut)) }
                        },
                    )
                },
            ),
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            Modifier.graphicsLayer {
                translationX = shift.value.x
                translationY = shift.value.y
                val s = 1f + 0.04f * lift
                scaleX = s
                scaleY = s
                shadowElevation = 10.dp.toPx() * lift
                this.shape = shape
                clip = false
            },
        ) {
            draw(slot, editing)
            if (lift > 0f) {
                Box(Modifier.matchParentSize().border(1.dp, colors.accent.copy(alpha = lift), shape))
            }
        }
        if (editing && !held) {
            // At the corner, half outside it, as the mock draws it: on the tile it belongs to,
            // and clear of the tile's own words.
            Box(
                Modifier
                    .offset(x = 6.dp, y = (-6).dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(colors.high)
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable(onClick = onEye),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (slot.hidden) FiletIcons.EyeOff else FiletIcons.Eye,
                    if (slot.hidden) "Show this drive on Home" else "Hide this drive from Home",
                    tint = if (slot.hidden) colors.fg3 else colors.fg2,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}
