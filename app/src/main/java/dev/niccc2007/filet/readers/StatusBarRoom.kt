package dev.niccc2007.filet.readers

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.offset
import kotlin.math.roundToInt

/**
 * How far a screen reaches up again, to lie behind the status bar it was put below. Pure.
 *
 * @param bar how high the status bar is now, 0 while it is away. @param whole how high it is when it is all there.
 * @param top where the screen was put, as last seen: a moment behind [bar] while that moves.
 */
internal fun roomAbove(bar: Int, whole: Int, top: Int): Int = if (top in 0..whole) bar else 0

/**
 * Keeps a page the size of the whole screen, whether the status bar is there or not.
 *
 * Bug identified here: everything Filet shows is put below the status bar, so a page that hides the bar grew by
 * its height and shrank again with every tap that brought it back, and was laid out anew each time. What is
 * taken off above is added back, in the same pass, so it comes to the same height at every moment of the
 * bar's way in and out. With something else above it, the notice about access to files, it stays where it is.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Modifier.behindStatusBar(): Modifier {
    // the clock lives up there. respect it
    val bars = WindowInsets.statusBars
    val whole = WindowInsets.statusBarsIgnoringVisibility
    var top by remember { mutableIntStateOf(0) }
    return onGloballyPositioned { top = it.positionInWindow().y.roundToInt() }.layout { page, room ->
        val up = roomAbove(bars.getTop(this), whole.getTop(this), top)
        val p = page.measure(room.offset(vertical = up))
        layout(p.width, p.height - up) { p.place(0, -up) }
    }
}

/** Keeps clear of the status bar on a page that lies behind it, and of the camera's hole while the bar is away. */
@Composable
internal fun Modifier.belowStatusBar(): Modifier {
    val bars = WindowInsets.statusBars.union(WindowInsets.displayCutout)
    return layout { what, room ->
        val down = bars.getTop(this)
        val p = what.measure(room.offset(vertical = -down))
        layout(p.width, p.height + down) { p.place(0, down) }
    }
}
