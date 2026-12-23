package dev.niccc2007.filet.browser

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Dragging rows into a new order in a lazy list that scrolls: Up next, and a playlist's
 * Rearrange mode and selection.
 *
 * The rows move in the caller's own draft as the lifted row passes over them ([rememberListDrag]'s
 * `onMove`), so the lifted row always sits at the place it would drop into, stays near the finger,
 * and stays composed however far the list scrolls under it. The caller writes the draft once, on
 * `onDrop`: Up next's queue is saved to disk at every change, and a write per frame would be a
 * disk write per frame.
 *
 * Decision: rows move live in a draft, rather than drawn over a list that holds still while the
 * target is worked out from centres ([dragTarget], the tab strip's way). A lazy list does not
 * compose rows that are off screen, so a row lifted from the top of a long queue and carried to
 * the bottom has no centres to compare with once the list has scrolled, and the lifted row itself
 * would leave composition and drop the gesture. The draft keeps both on screen.
 *
 * Two ways to lift a row, which a list can use together: its grip ([dragGrip]), which drags at
 * once, and a hold anywhere on it ([liftOnHold]). The list scrolls by itself while a lifted row is
 * held near its top or bottom ([EdgeScroll.step]).
 */
@Stable
class ListDrag internal constructor(
    private val list: LazyListState,
    private val scope: CoroutineScope,
    private val haptic: HapticFeedback,
    private val lead: State<Int>,
    private val rows: State<Int>,
    private val onMove: State<(Int, Int) -> Unit>,
    private val onDrop: State<(Any) -> Unit>,
    private val onLift: State<(Any) -> Boolean>,
) {
    /** The lifted row's key, or null. */
    var key by mutableStateOf<Any?>(null)
        private set

    val active: Boolean get() = key != null

    /** Where the lifted row's top is on screen, in the list's viewport: where it started, plus the finger's travel. */
    private var startTop = 0f
    private var travel by mutableFloatStateOf(0f)

    /**
     * The layout the last change to the draft was made against, until the list has laid out the
     * next one: until then the rows' positions are the old order's, and a move worked out from
     * them would be a second move nobody made.
     */
    private var waitingOn: Any? = null

    internal val top: Float get() = startTop + travel

    /** How far to draw the row with [key] from where the list lays it: the lifted row rides the finger. */
    fun offsetOf(key: Any): Float {
        if (key != this.key) return 0f
        val me = item(key) ?: return 0f
        return top - me.offset
    }

    fun start(key: Any) {
        val me = item(key) ?: return
        this.key = key
        startTop = me.offset.toFloat()
        travel = 0f
        // A lifted row that carries others takes them out of the list as it rises.
        waitingOn = if (onLift.value(key)) list.layoutInfo else null
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun drag(dy: Float) {
        if (key == null) return
        travel += dy
        follow()
    }

    fun end() {
        val k = key ?: return
        key = null
        travel = 0f
        waitingOn = null
        onDrop.value(k)
    }

    /** Move the lifted row past the row its middle is over, if any. Also after the list scrolled under a still finger. */
    internal fun follow() {
        val k = key ?: return
        val seen = list.layoutInfo.visibleItemsInfo
        if (waitingOn != null && waitingOn === list.layoutInfo) return
        waitingOn = null
        val me = seen.firstOrNull { it.key == k } ?: return
        val mid = top + me.size / 2f
        val first = lead.value
        val last = first + rows.value - 1
        val over = seen.firstOrNull { it.index != me.index && it.index in first..last && mid >= it.offset && mid < it.offset + it.size } ?: return
        // A list holds its place by the key of its first row on screen. Moving that row would
        // scroll the list after it, so the place is put back by index once the move is laid out.
        val holdsPlace = list.firstVisibleItemIndex == me.index || list.firstVisibleItemIndex == over.index
        val at = list.firstVisibleItemIndex
        val by = list.firstVisibleItemScrollOffset
        waitingOn = list.layoutInfo
        onMove.value(me.index - first, over.index - first)
        if (holdsPlace) scope.launch { list.scrollToItem(at, by) }
    }

    internal fun onScreen(): Boolean = key?.let { item(it) } != null

    private fun item(key: Any): LazyListItemInfo? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    /** How far to scroll this frame for the lifted row held where it is: see [EdgeScroll.step]. */
    internal fun edgeStep(edge: Float, fastest: Float): Float {
        val k = key ?: return 0f
        val info = list.layoutInfo
        val me = info.visibleItemsInfo.firstOrNull { it.key == k } ?: return 0f
        val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        return EdgeScroll.step(top + me.size / 2f - info.viewportStartOffset, viewport, edge, fastest)
    }
}

/**
 * A [ListDrag] over [list], whose rows start at lazy index [lead] (items before them, a header,
 * never move) and number [rows]. [onMove] moves a row in the caller's draft, live; [onDrop] is
 * the drag's end, with the lifted row's key, when the draft is written. [onLift] is told which
 * row rose, and answers true when it changed the draft for it (the others of a ticked group
 * leaving their places).
 */
@Composable
fun rememberListDrag(
    list: LazyListState,
    lead: Int,
    rows: Int,
    onMove: (from: Int, to: Int) -> Unit,
    onDrop: (key: Any) -> Unit,
    onLift: (key: Any) -> Boolean = { false },
    edge: Dp = 56.dp,
    fastest: Dp = 14.dp,
): ListDrag {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val leadNow = rememberUpdatedState(lead)
    val rowsNow = rememberUpdatedState(rows)
    val move = rememberUpdatedState(onMove)
    val drop = rememberUpdatedState(onDrop)
    val lift = rememberUpdatedState(onLift)
    val drag = remember(list) { ListDrag(list, scope, haptic, leadNow, rowsNow, move, drop, lift) }
    val density = LocalDensity.current
    LaunchedEffect(drag, drag.active) {
        if (!drag.active) return@LaunchedEffect
        val band = with(density) { edge.toPx() }
        val most = with(density) { fastest.toPx() }
        var lost = 0
        // as long as you hold on, i hold on
        while (drag.active) {
            withFrameNanos { }
            // A lifted row that left the screen took its gesture with it, and nothing else would
            // ever end the drag: end it, where it is, after a few frames.
            lost = if (drag.onScreen()) 0 else lost + 1
            if (lost > LOST_FRAMES) {
                drag.end()
                break
            }
            val want = drag.edgeStep(band, most)
            if (want != 0f && list.scrollBy(want) != 0f) drag.follow()
        }
    }
    return drag
}

private const val LOST_FRAMES = 20

/** The lifted row drawn where the finger has it, over the others, with a shadow. Rows not lifted are left alone. */
fun Modifier.liftedIn(drag: ListDrag, key: Any): Modifier =
    zIndex(if (drag.key == key) 1f else 0f).graphicsLayer {
        translationY = drag.offsetOf(key)
        if (drag.key == key) {
            shadowElevation = LIFT_SHADOW
            shape = RoundedCornerShape(10.dp)
            clip = false
        }
    }

/** The same shadow as a bar picker row's, so a lifted thing looks lifted the same way everywhere. */
private const val LIFT_SHADOW = 16f

/**
 * The grip at the end of a row that can be dragged: Up next's songs, a playlist's in Rearrange
 * mode. Lit while its row is lifted. No description: the row says Move up and Move down itself.
 */
@Composable
fun DragGrip(drag: ListDrag, key: Any, lifted: Boolean) {
    val colors = dev.niccc2007.filet.ui.theme.Filet.colors
    androidx.compose.foundation.layout.Box(
        Modifier.size(40.dp).dragGrip(drag, key),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.material3.Icon(FiletIcons.Grip, null, tint = if (lifted) colors.accent else colors.fg3, modifier = Modifier.size(16.dp))
    }
}

/** A grip: dragging it moves its row at once, as [GripRow]'s does. */
fun Modifier.dragGrip(drag: ListDrag, key: Any): Modifier = pointerInput(drag, key) {
    detectDragGestures(
        onDragStart = { drag.start(key) },
        onDragEnd = { drag.end() },
        onDragCancel = { drag.end() },
    ) { change, amount ->
        change.consume()
        drag.drag(amount.y)
    }
}

/**
 * A hold anywhere on the row lifts it, then it follows the finger. A move before the hold is up
 * is a scroll or a swipe and lifts nothing. Once lifted, every event is taken before the row's
 * other handlers see it (the Initial pass), so letting go is not also a tap and a sideways wobble
 * is not also a swipe.
 */
fun Modifier.liftOnHold(drag: ListDrag, key: Any, enabled: Boolean = true): Modifier =
    if (!enabled) this else pointerInput(drag, key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // too long means drag. too short means tap. good luck
            val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUpIgnoreConsumed() || change.isConsumed) break
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
                true
            }
            if (early != null) return@awaitEachGesture
            drag.start(key)
            while (drag.active) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                val up = change.changedToUpIgnoreConsumed()
                val dy = change.positionChangeIgnoreConsumed().y
                change.consume()
                if (up) break
                if (dy != 0f) drag.drag(dy)
            }
            drag.end()
        }
    }
