package dev.niccc2007.filet.ui

import android.os.Build
import android.view.View
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.composed
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt

/** A rectangle in window pixels. Plain numbers, so the rule below is tested without Android. */
data class PxBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * How far something must step in from the screen's left and right edges to stay clear of a
 * camera hole.
 *
 * Bug identified here: the browser padded its whole column by the cutout's side inset. In
 * landscape that inset is the depth of the hole - 96 px on a phone whose punch hole is a 72 px
 * circle mid-way down one edge - so a strip the full height of the screen was given up for
 * something the size of a fingertip, and the tab strip, the path bar and every list stopped short
 * of the edge.
 *
 * The rule is per surface: a bar or list moves aside only when its own bounds sit beside a hole,
 * and only by as much as the hole reaches into it. A phone with no hole reports none and nothing
 * moves; a hole that only touches the top edge (portrait) never moves anything sideways, because
 * nothing is drawn beside it under the status bar.
 */
object CutoutRule {

    /** Left and right padding, in px, for something at [bounds] in a window [windowWidth] wide. */
    fun sidePads(bounds: PxBox, holes: List<PxBox>, windowWidth: Int): Pair<Int, Int> {
        var left = 0
        var right = 0
        for (h in holes) {
            // Beside: the hole's rows and the surface's rows overlap.
            if (h.top >= bounds.bottom || h.bottom <= bounds.top) continue
            if (h.left <= 0 && h.right > bounds.left) left = maxOf(left, h.right - bounds.left)
            if (h.right >= windowWidth && h.left < bounds.right) right = maxOf(right, bounds.right - h.left)
        }
        return left to right
    }

    /**
     * How far one line (a row, a heading) steps in so its content clears a hole beside it: the
     * side bar's rule, where the column runs to the screen's edge and only the line the hole is
     * beside moves, while it is beside it (FILET-STANDARD §6).
     *
     * Bug identified here: the side bar stepped aside as a whole ([sidePads] on its column), so
     * a 37 dp strip of bare ground ran the full height of the screen for a hole beside one row.
     *
     * @param startPad the line's own padding before its content, in px. Only what that padding
     *   does not already give is added, so a line whose content is already clear does not move.
     * @param gap px kept between the hole and the content.
     * @param minOverlap a hole must share more than this many px of the line's height to move it,
     *   so a hole grazing a line's edge leaves it where it is.
     */
    fun lineInsets(bounds: PxBox, holes: List<PxBox>, windowWidth: Int, startPad: Int, gap: Int, minOverlap: Int): Pair<Int, Int> {
        var left = 0
        var right = 0
        for (h in holes) {
            val shared = minOf(h.bottom, bounds.bottom) - maxOf(h.top, bounds.top)
            if (shared <= minOverlap) continue
            if (h.left <= 0 && h.right > bounds.left) left = maxOf(left, h.right + gap - (bounds.left + startPad))
            if (h.right >= windowWidth && h.left < bounds.right) right = maxOf(right, bounds.right - startPad - (h.left - gap))
        }
        return left to right
    }

    /**
     * The stretch of a column at [bounds] that a hole sits beside, as px from the column's top,
     * widened by [margin] on both ends and cut to the column. Null when no hole is at the column's
     * edge of the screen or none shares its height.
     *
     * The dock keeps this stretch free and lays its entries above and below it (`DockFlow`). It is
     * the hole's own height plus the margin: whole entry slots left empty came to two slots (82 dp)
     * when the hole fell between two entries, a gap far wider than the camera.
     */
    fun gapBeside(bounds: PxBox, holes: List<PxBox>, windowWidth: Int, margin: Int): PxSpan? {
        var top = Int.MAX_VALUE
        var bottom = Int.MIN_VALUE
        for (h in holes) {
            val atLeft = h.left <= 0 && h.right > bounds.left
            val atRight = h.right >= windowWidth && h.left < bounds.right
            if (!atLeft && !atRight) continue
            val t = maxOf(h.top - margin, bounds.top) - bounds.top
            val b = minOf(h.bottom + margin, bounds.bottom) - bounds.top
            if (b <= t) continue
            top = minOf(top, t)
            bottom = maxOf(bottom, b)
        }
        return if (bottom == Int.MIN_VALUE) null else PxSpan(top, bottom)
    }
}

/** A stretch of a column, top inclusive and bottom exclusive, in px. */
data class PxSpan(val top: Int, val bottom: Int) {
    val height: Int get() = bottom - top
}

/** Kept between a hole and the content of a line that steps aside from it. */
val LINE_GAP = 4.dp

/** How much of a line's height a hole must share before the line steps aside. */
val LINE_MIN_OVERLAP = 4.dp

/**
 * The camera holes, in window pixels, read again when the screen turns. Empty on a phone without
 * one, and before Android 9, which cannot say where they are.
 */
@Composable
fun rememberHoles(): List<PxBox> {
    val view = LocalView.current
    val density = LocalDensity.current
    // Read so that turning the screen recomposes with the hole where it is now.
    val inLeft = WindowInsets.displayCutout.getLeft(density, LayoutDirection.Ltr)
    val inRight = WindowInsets.displayCutout.getRight(density, LayoutDirection.Ltr)
    return remember(view, inLeft, inRight) { holesOf(view) }
}

/**
 * The holes for a surface whose lines step aside one by one, provided by that surface (the side
 * bar) and null everywhere else, so [clearOfHolesByLine] costs nothing where it is not wanted.
 * The portrait drawer draws the same folds and gets no provider, so nothing in it moves.
 */
val LocalLineHoles = staticCompositionLocalOf<List<PxBox>?> { null }

/**
 * Steps one line's content past a camera hole while the hole is beside it. See
 * [CutoutRule.lineInsets]. Put it before the line's own padding, and pass that padding as
 * [startPad]. Measured before its own padding, so the padding never changes what it is measured
 * from, and a scroll only writes when the answer changes.
 */
fun Modifier.clearOfHolesByLine(startPad: Dp): Modifier = composed {
    val holes = LocalLineHoles.current
    if (holes.isNullOrEmpty()) {
        Modifier
    } else {
        val view = LocalView.current
        val density = LocalDensity.current
        var pads by remember { mutableStateOf(0 to 0) }
        val startPx = with(density) { startPad.roundToPx() }
        val gapPx = with(density) { LINE_GAP.roundToPx() }
        val minPx = with(density) { LINE_MIN_OVERLAP.roundToPx() }
        Modifier
            .onGloballyPositioned { c ->
                val p = c.positionInWindow()
                val x = p.x.roundToInt()
                val y = p.y.roundToInt()
                val box = PxBox(x, y, x + c.size.width, y + c.size.height)
                val now = CutoutRule.lineInsets(box, holes, view.rootView.width, startPx, gapPx, minPx)
                if (now != pads) pads = now
            }
            .absolutePadding(
                left = with(density) { pads.first.toDp() },
                right = with(density) { pads.second.toDp() },
            )
    }
}

/**
 * Steps this surface in from a side edge only where a camera hole sits beside it. See [CutoutRule].
 *
 * The bounds are those of the surface before the padding, so the padding never changes what it
 * is measured from.
 */
fun Modifier.clearOfHoles(): Modifier = composed {
    val view = LocalView.current
    val density = LocalDensity.current
    val holes = rememberHoles()
    var pads by remember { mutableStateOf(0 to 0) }
    if (holes.isEmpty()) {
        Modifier
    } else {
        Modifier
            .onGloballyPositioned { c ->
                val p = c.positionInWindow()
                val x = p.x.roundToInt()
                val y = p.y.roundToInt()
                val now = CutoutRule.sidePads(PxBox(x, y, x + c.size.width, y + c.size.height), holes, view.rootView.width)
                if (now != pads) pads = now
            }
            .absolutePadding(
                left = with(density) { pads.first.toDp() },
                right = with(density) { pads.second.toDp() },
            )
    }
}

private fun holesOf(view: View): List<PxBox> {
    // no notch before android 9. better days
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return emptyList()
    val cut = view.rootWindowInsets?.displayCutout ?: return emptyList()
    return cut.boundingRects.map { PxBox(it.left, it.top, it.right, it.bottom) }
}
