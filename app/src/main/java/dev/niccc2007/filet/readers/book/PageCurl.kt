package dev.niccc2007.filet.readers.book

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import dev.niccc2007.filet.ui.theme.Papers

/**
 * Draws a turn over the live page, from the picture of the page being left.
 *
 * Going on, the picture is the page that turns, and the live page is uncovered beyond the fold.
 * Going back, the live page is the one coming down, and the picture is what it covers: it is drawn
 * only beyond the fold, so the words before it are the page itself.
 */
internal fun DrawScope.drawTurn(turn: PageTurner.Turn, over: Float, backwards: Boolean, paper: Color) {
    // The side the page lifts from. Going back lifts from the other, and so does a book read the other way.
    when (turn.turning) {
        Turning.CURL -> if (turn.two) leaf(turn.shot, over, flip = (turn.way < 0) != backwards) else curl(turn, over, backwards, paper)
        Turning.SLIDE -> if (turn.way > 0) slide(turn.shot, over, backwards)
        Turning.INSTANT, Turning.SCROLL -> Unit
    }
}

/** A straight-sided shape, its corners given as x and y in turn. */
private fun shape(vararg at: Float): Path = Path().apply { for (i in at.indices step 2) if (i == 0) moveTo(at[0], at[1]) else lineTo(at[i], at[i + 1]); close() }

// two days on a fake piece of paper
private fun DrawScope.curl(turn: PageTurner.Turn, over: Float, flip: Boolean, paper: Color) {
    val w = size.width
    val h = size.height
    val on = turn.way > 0
    val lying = if (on) over else 1 - over
    val c = TurnRule.curl(lying, w, density)
    val x = { v: Float -> if (flip) w - v else v }
    val f = c.fold
    // math from here on. good luck
    val k = c.lean
    val front = if (on) shape(x(0f), 0f, x(f + k), 0f, x(f - k), h, x(0f), h) else shape(x(f + k), 0f, x(w), 0f, x(w), h, x(f - k), h)
    clipPath(front) { drawImage(turn.shot) }
    if (lying <= 0.001f || lying >= 0.999f) return
    // What the lifted page casts on the one under it.
    val cast = 46 * density
    val edge = shape(x(f + k), 0f, x(f + k + cast), 0f, x(f - k + cast), h, x(f - k), h)
    drawPath(edge, Brush.horizontalGradient(0f to Papers.shade.copy(alpha = 0.38f), 1f to Color.Transparent, startX = x(f), endX = x(f + cast)))
    // Its back: the paper, the words faintly through it, and the round of the bend.
    clipPath(shape(x(c.edge + 2 * k), 0f, x(f + k), 0f, x(f - k), h, x(c.edge - 2 * k), h)) {
        drawRect(paper)
        if (on) translate(left = 2 * x(f) - w) { scale(-1f, 1f) { drawImage(turn.shot, alpha = 0.13f) } }
        drawRect(
            Brush.horizontalGradient(
                0f to Papers.shade.copy(alpha = 0.2f), 0.45f to Papers.shade.copy(alpha = 0.02f), 0.72f to Papers.shine.copy(alpha = 0.22f), 1f to Papers.shade.copy(alpha = 0.3f),
                startX = x(c.edge - 30 * density), endX = x(f + 30 * density),
            ),
        )
    }
}

/** Two pages side by side, and the leaf between them turning on the spine. Drawn for the right-hand page going over; [flip] is the left one. */
private fun DrawScope.leaf(shot: ImageBitmap, over: Float, flip: Boolean) {
    val w = size.width
    val h = size.height
    val mid = w / 2
    val l = TurnRule.leaf(over)
    val reach = l.width * mid
    val x = { v: Float -> if (flip) w - v else v }
    fun part(a: Float, b: Float, draw: DrawScope.() -> Unit) = clipRect(left = minOf(x(a), x(b)), top = 0f, right = maxOf(x(a), x(b)), bottom = h, block = draw)
    if (!l.risen) {
        part(0f, mid) { drawImage(shot) }
        part(mid, mid + reach) { scale(l.width, 1f, Offset(mid, h / 2)) { drawImage(shot) } }
        val dark = Papers.shade.copy(alpha = 0.35f * (1 - l.width))
        part(mid, mid + reach) { drawRect(dark) }
        shadow(x(mid + reach), if (flip) -1 else 1, 1 - l.width)
    } else {
        part(0f, mid - reach) { drawImage(shot) }
        part(mid - reach, mid) { drawRect(Papers.shade.copy(alpha = 0.35f * (1 - l.width))) }
        shadow(x(mid - reach), if (flip) 1 else -1, 1 - l.width)
    }
}

/** A soft edge falling away from [at] towards [side]. */
private fun DrawScope.shadow(at: Float, side: Int, strength: Float) {
    val wide = 40 * density
    val to = at + side * wide
    drawRect(
        Brush.horizontalGradient(0f to Papers.shade.copy(alpha = 0.1f + 0.25f * strength), 1f to Color.Transparent, startX = at, endX = to),
        topLeft = Offset(minOf(at, to), 0f), size = Size(wide, size.height),
    )
}

private fun DrawScope.slide(shot: ImageBitmap, over: Float, flip: Boolean) {
    val side = if (flip) -1 else 1
    val moved = -side * over * size.width
    translate(left = moved) { drawImage(shot) }
    if (over > 0f) shadow(if (flip) moved else moved + size.width, side, 0.4f)
}
