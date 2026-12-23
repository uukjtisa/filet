package dev.niccc2007.filet.browser

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.ui.LocalScrollCues
import dev.niccc2007.filet.ui.fadeEdges
import dev.niccc2007.filet.ui.ScrollCap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * How far one pane's tree has slid sideways. Every row in the pane reads the same one, so the
 * tree moves as one piece: names, icons, chevrons and guide lines together, while each row's
 * own fill, its outline and the column at its end stay where they are.
 *
 * Read in layout and draw only, never in composition, so a drag moves pixels without
 * recomposing a single row. See [treeSlid] and the guides in `RowViews`.
 */
@Stable
class TreeSlide {
    /** Pixels the tree has moved left. */
    var offsetPx by mutableFloatStateOf(0f)
        private set

    /** How far it may go, from the deepest row on screen. See [TreeScale.maxSlideDp]. */
    var maxPx by mutableFloatStateOf(0f)
        private set

    /**
     * How far each row's sliding part fades out at its start and its end, in pixels, where a
     * chevron stands over it. Set by [TreeSlideCues] as its cues come in, read by [treeCut] at
     * draw time.
     */
    var fadeStartPx by mutableFloatStateOf(0f)
        internal set
    var fadeEndPx by mutableFloatStateOf(0f)
        internal set

    /** The shape of both fades: the Sideways scroll-cue setting's, set with the widths. */
    var fadeStops: List<Pair<Float, Float>> = dev.niccc2007.filet.ui.SideCue.TIGHT.stops
        internal set

    private var settling: Job? = null

    /** Moves by [delta] pixels, inside the limits, and says how far it really went. */
    fun dragBy(delta: Float): Float {
        val before = offsetPx
        offsetPx = TreeScale.slid(before, delta, maxPx)
        return offsetPx - before
    }

    /** A touch catches a moving tree, as it catches a moving list. */
    fun stop() {
        settling?.cancel()
        settling = null
    }

    /** Back to the start at once: another folder's tree begins at its left edge. */
    fun reset() {
        stop()
        offsetPx = 0f
    }

    /**
     * A new limit. A tree slid further than the rows now on screen need eases back rather than
     * jumping, so scrolling up from a deep branch brings the shallow rows home.
     */
    fun limit(max: Float, scope: CoroutineScope) {
        maxPx = max.coerceAtLeast(0f)
        if (offsetPx > maxPx) {
            stop()
            val from = offsetPx
            settling = scope.launch {
                // let it glide home
                animate(from, maxPx, animationSpec = tween(SETTLE_MS, easing = FastOutSlowInEasing)) { v, _ -> offsetPx = v }
            }
        }
    }

    /** Eases to [target], inside the limits: a tap on a cap, to the end it points at. */
    fun slideTo(target: Float, scope: CoroutineScope) {
        stop()
        val from = offsetPx
        val to = target.coerceIn(0f, maxPx)
        if (from == to) return
        settling = scope.launch {
            animate(from, to, animationSpec = tween(SETTLE_MS, easing = FastOutSlowInEasing)) { v, _ -> offsetPx = v }
        }
    }

    /** Carries on after the finger lifts, and stops at either end. */
    fun fling(velocity: Float, decay: DecayAnimationSpec<Float>, scope: CoroutineScope) {
        stop()
        if (abs(velocity) < MIN_FLING) return
        settling = scope.launch {
            var last = offsetPx
            AnimationState(offsetPx, velocity).animateDecay(decay) {
                val moved = dragBy(value - last)
                last = value
                if (moved == 0f) cancelAnimation()
            }
        }
    }

    private companion object {
        // 220 ms. fight me
        const val SETTLE_MS = 220
        const val MIN_FLING = 40f
    }
}

/**
 * Lays a row's sliding part out at the width it needs, at least the width it has, and places it
 * [TreeSlide.offsetPx] to the left. The box around it clips, so what slides past its edges is
 * hidden rather than drawn over the column at the row's end.
 *
 * @param needDp what the row needs: its indent, chevron, icon, gap and a name worth reading.
 */
fun Modifier.treeSlid(slide: TreeSlide, needDp: Float): Modifier = layout { measurable, constraints ->
    val width = maxOf(constraints.maxWidth, needDp.dp.roundToPx())
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) {
        // Read here, in placement, so a drag re-places the row and recomposes nothing.
        placeable.placeRelative(-slide.offsetPx.roundToInt(), 0)
    }
}

/**
 * Fades a row's sliding part out at an edge with more of the tree beyond it, the way `HScroll`
 * fades a strip: the row's own pixels lose their alpha, so a highlighted row's fill, drawn under
 * the sliding part, shows through unchanged. See [TreeSlide.fadeStartPx]. Read at draw time, so
 * the fade growing in redraws rows and recomposes none; a layer of its own only while it fades.
 */
fun Modifier.treeCut(slide: TreeSlide): Modifier =
    graphicsLayer {
        compositingStrategy = if (slide.fadeStartPx > 0f || slide.fadeEndPx > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        fadeEdges(slide.fadeStartPx, slide.fadeEndPx, stops = slide.fadeStops)
    }

/**
 * The line between the tree's names and the column beside them, [endDp] in from the list's right
 * edge, drawn while the tree can slide sideways. On the list, not on each row: one line from the
 * first row on screen to the last.
 *
 * Bug identified here: the only sign that a tree had become wider than the screen was the arrow
 * cue at its edge, which is small and easy to read as part of a row; the list sliding sideways
 * went unnoticed. A divider between the names and the details says that the names are a strip of
 * their own, which is what slides.
 *
 * Bug identified here, the first divider: it was drawn by each row inside the part that slides,
 * so it stopped at each row's padding - a dashed line, not one - and it sat inside the cut that
 * makes room for the right-hand cue, so it was cut away everywhere except fully slid to the right,
 * where that cue goes. Drawn over the list, after it, nothing cuts it and nothing breaks it.
 *
 * Read at draw time, so it appears and goes without recomposing.
 */
fun Modifier.treeDivider(
    slide: TreeSlide,
    list: androidx.compose.foundation.lazy.LazyListState,
    color: androidx.compose.ui.graphics.Color,
    endDp: Float,
): Modifier = drawWithContent {
    drawContent()
    if (slide.maxPx <= 0f) return@drawWithContent
    val info = list.layoutInfo
    val shown = info.visibleItemsInfo
    if (shown.isEmpty()) return@drawWithContent
    // An item's offset is from the start of the content, past the top padding; the viewport
    // starts that padding above it.
    val top = (shown.first().offset - info.viewportStartOffset).toFloat().coerceAtLeast(0f)
    val bottom = (shown.last().let { it.offset + it.size } - info.viewportStartOffset).toFloat().coerceAtMost(size.height)
    if (bottom <= top) return@drawWithContent
    val w = 1.dp.toPx()
    val x = size.width - endDp.dp.toPx() - w / 2f
    drawLine(color, androidx.compose.ui.geometry.Offset(x, top), androidx.compose.ui.geometry.Offset(x, bottom), strokeWidth = w)
}

/**
 * The tree's sideways drag, on the list as a whole rather than per row, so there is one offset
 * and one gesture however many rows are on screen.
 *
 * It decides on the Initial pass, before the rows and the list's own scroll see the event, and
 * only consumes once the touch is plainly sideways and the tree can move that way - see
 * [TreeScale.claim]. Until then everything underneath works as before: a tap opens, a hold
 * selects and drags a file, a vertical drag scrolls. A tree at its end leaves the touch alone,
 * and the tab swipe, which yields to anything that consumes, takes it as usual.
 */
fun Modifier.treeDrag(slide: TreeSlide): Modifier = composed {
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Float>()
    pointerInput(slide, decay) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            slide.stop()
            val slop = viewConfiguration.touchSlop
            val holdMs = viewConfiguration.longPressTimeoutMillis
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var claim = TreeScale.Claim.UNDECIDED
            var fingers = 1
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                fingers = maxOf(fingers, event.changes.count { it.pressed })
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                tracker.addPosition(change.uptimeMillis, change.position)
                when (claim) {
                    TreeScale.Claim.SLIDE -> {
                        slide.dragBy(-change.positionChange().x)
                        change.consume()
                    }
                    TreeScale.Claim.LEAVE -> return@awaitEachGesture
                    TreeScale.Claim.UNDECIDED -> {
                        val travel = change.position - down.position
                        val held = change.uptimeMillis - down.uptimeMillis > holdMs
                        claim = TreeScale.claim(travel.x, travel.y, slop, slide.offsetPx, slide.maxPx, held, fingers)
                        if (claim == TreeScale.Claim.SLIDE) {
                            // What travelled past the slop moves now, so the names start under the finger.
                            slide.dragBy(-(travel.x - sign(travel.x) * slop))
                            change.consume()
                        }
                    }
                }
            }
            if (claim == TreeScale.Claim.SLIDE) slide.fling(-tracker.calculateVelocity().x, decay, scope)
        }
    }
}

/**
 * The cues for a tree that has more to one side: at the left edge once it has slid, and at the
 * right edge of the sliding part while more is hidden there, as `HScroll` draws them. Every row's
 * sliding part fades out under a cue that is showing (see [treeCut]), so the chevron stands on
 * faded names over the rows' own fill, a highlighted row's included. The right one stands clear
 * of the column pinned at each row's end, so it never covers a size or a date.
 *
 * A tap on a chevron slides the tree to the end it points at: the deepest names, or back to the
 * left edge.
 *
 * @param endDp the width pinned at the end of a row, with the list's own end inset. See
 *   `treeTrailingDp`.
 */
@Composable
fun BoxScope.TreeSlideCues(slide: TreeSlide, endDp: Float) {
    val left by remember(slide) { derivedStateOf { slide.offsetPx > CUE_EDGE_PX } }
    val right by remember(slide) { derivedStateOf { slide.maxPx - slide.offsetPx > CUE_EDGE_PX } }
    val before by animateFloatAsState(if (left) 1f else 0f, label = "tree fade before")
    val after by animateFloatAsState(if (right) 1f else 0f, label = "tree fade after")
    val look = LocalScrollCues.current.side
    val fade = with(LocalDensity.current) { look.fadeDp.dp.toPx() }
    SideEffect {
        slide.fadeStartPx = fade * before
        slide.fadeEndPx = fade * after
        slide.fadeStops = look.stops
    }
    val scope = rememberCoroutineScope()
    ScrollCap(before, atStart = true, chevronOnly = true, look = look) { slide.slideTo(0f, scope) }
    Box(Modifier.matchParentSize().padding(end = endDp.dp)) {
        ScrollCap(after, atStart = false, chevronOnly = true, look = look) { slide.slideTo(slide.maxPx, scope) }
    }
}

/** Within this many pixels of an end, call it the end, as `HScroll` does. */
private const val CUE_EDGE_PX = 2f
