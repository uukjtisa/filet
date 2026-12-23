package dev.niccc2007.filet.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign

/**
 * Which way a pop-up card can be swiped off: toward the side it came in from, or either way for
 * one that rose from the bottom. In layout terms, so a card at the end of the screen in a
 * right-to-left language goes left.
 */
enum class SwipeEdge { START, END, EITHER }

/**
 * Every card that pops up and leaves by itself can also be swiped away: the started cards of a
 * job, the messages at the bottom, the viewers' continue card, Carry on's Undo, a send from
 * another phone.
 *
 * Decision: one modifier, not one swipe per card. The incoming send's card had a swipe of its
 * own and nothing else did, so the cards that looked alike behaved differently, and the next
 * card written had nothing to copy. `check-popups.mjs` fails the build on a card that hides
 * itself on a timer without this.
 *
 * The rules are pure, here, and tested; the modifier only feeds them.
 */
object SwipeAway {

    /** Past this share of its width, a let-go card goes. */
    const val DISTANCE = 0.35f

    /** A flick at least this fast goes however short it was, in dp a second. */
    const val FLING_DP_S = 700f

    /** The direction a card may move on screen: +1 right, -1 left, 0 either. */
    fun allowed(edge: SwipeEdge, rtl: Boolean): Int = when (edge) {
        SwipeEdge.END -> if (rtl) -1 else 1
        SwipeEdge.START -> if (rtl) 1 else -1
        SwipeEdge.EITHER -> 0
    }

    /** [dx] held to the side the card may go. A drag the other way stays at 0. */
    fun bounded(dx: Float, edge: SwipeEdge, rtl: Boolean): Float = when (allowed(edge, rtl)) {
        1 -> dx.coerceAtLeast(0f)
        -1 -> dx.coerceAtMost(0f)
        else -> dx
    }

    /**
     * Whether a card let go at [dx] with [velocity] (both in px, right positive) goes. Far
     * enough goes; a flick goes, but only one in the direction it was already moving, so a card
     * pulled out and flicked back stays.
     */
    fun gone(dx: Float, width: Float, velocity: Float, flingPx: Float): Boolean {
        if (dx == 0f) return false
        if (abs(dx) > width * DISTANCE) return true
        return abs(velocity) >= flingPx && sign(velocity) == sign(dx)
    }

    /** Where it slides to on its way out: past its own width, on the side it was moving. */
    fun out(dx: Float, width: Float): Float = sign(dx) * width * 1.2f

    /** How solid it is at [dx]: fading as it goes, never quite gone while held. */
    fun fade(dx: Float, width: Float): Float = (1f - abs(dx) / width.coerceAtLeast(1f) * 0.8f).coerceIn(0.2f, 1f)
}

/**
 * Swiped toward [edge], the card slides off and [onGone] runs; let go short of it, it springs
 * back. [onGone] does what the card's own close does.
 *
 * Put first in the card's modifier chain. The drag reads the card where it started rather than
 * where it has been dragged to: a drag measured inside the moving layer would shrink as the card
 * moved under the finger.
 */
fun Modifier.swipeAway(edge: SwipeEdge, onGone: () -> Unit): Modifier = composed {
    val gone by rememberUpdatedState(onGone)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val flingPx = with(LocalDensity.current) { SwipeAway.FLING_DP_S.dp.toPx() }
    var dx by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableFloatStateOf(1f) }
    this
        .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
        .draggable(
            rememberDraggableState { d -> dx = SwipeAway.bounded(dx + d, edge, rtl) },
            Orientation.Horizontal,
            onDragStopped = { velocity ->
                if (SwipeAway.gone(dx, width, velocity, flingPx)) {
                    // bye. slide off like you meant it
                    animate(dx, SwipeAway.out(dx, width), animationSpec = tween(160)) { v, _ -> dx = v }
                    gone()
                } else {
                    animate(dx, 0f, animationSpec = spring()) { v, _ -> dx = v }
                }
            },
        )
        .graphicsLayer {
            translationX = dx
            alpha = SwipeAway.fade(dx, width)
        }
}
