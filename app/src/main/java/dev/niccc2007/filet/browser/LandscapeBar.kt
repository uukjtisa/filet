package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.ui.CutoutRule
import dev.niccc2007.filet.ui.HScroll
import dev.niccc2007.filet.ui.LINE_GAP
import dev.niccc2007.filet.ui.PxBox
import dev.niccc2007.filet.ui.PxSpan
import dev.niccc2007.filet.ui.clearOfHolesByLine
import dev.niccc2007.filet.ui.rememberHoles
import dev.niccc2007.filet.ui.scrollDown
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where the bar goes in a window wide enough for the side bar.
 *
 * Bug identified here: the bar was simply not drawn once the side bar was, so on a phone turned
 * sideways there was no Activity entry, and no ring to say a copy was still running.
 *
 * Bug identified here: the rule then asked whether the device was a phone (a smallest width under
 * 600 dp), so a tablet turned sideways drew the side bar with nothing beside it, and In landscape
 * did nothing there. What the setting is about is the window's shape, not the device: a window
 * that shows the side bar and is wider than tall gets the chosen place, on a phone, a tablet, an
 * unfolded foldable or a split-screen or freeform window alike. A window with the side bar that
 * is taller than wide (a tablet upright) keeps no bar, as before, and a window too narrow for the
 * side bar has the bottom bar.
 */
internal object LandscapeBar {

    /**
     * Whether the window is sideways: wider than tall, by the window's own size
     * (`Configuration.screenWidthDp` and `screenHeightDp`, which are a split-screen or freeform
     * window's and not the display's). One-handed mode's "Sideways too" asks the same question of
     * the same two numbers (`rememberHand`), so the dock and the mode cannot disagree about it.
     * A square window is not sideways.
     */
    fun sideways(widthDp: Int, heightDp: Int): Boolean = widthDp > heightDp

    /**
     * The placement for this window, or null where the bar is not drawn beside the side bar.
     *
     * @param wide whether the side bar shows (`RAIL_AT_DP` and wider).
     */
    fun placeFor(wide: Boolean, widthDp: Int, heightDp: Int, chosen: BarPlace): BarPlace? =
        if (wide && sideways(widthDp, heightDp)) chosen else null
}

/**
 * The dock: the bar's entries in a column with their names, at one edge of a window that shows
 * the side bar and is wider than tall, phone or tablet ([LandscapeBar], FILET-STANDARD §6).
 * Material's navigation rail, the pattern its guidance gives a window of this width. Its width is
 * the same on a tablet: the entries stand from the top and the rest of the column is ground, as a
 * rail's do.
 *
 * On the top bar's ground and with no line beside it, so the top bar and the dock read as one frame
 * round the content. A slot a camera hole is beside stays empty, so no entry is drawn under the
 * camera; turned the other way the hole is on the far edge and every slot is used. Past what the
 * height holds, the column scrolls with its cue.
 */
@Composable
internal fun LandscapeDock(vm: BrowserViewModel, active: PaneController?) {
    val jobs by vm.ledger.jobs.collectAsState()
    val items = rememberBarItems(vm)
    val holes = rememberHoles()
    val view = LocalView.current
    val density = LocalDensity.current
    val slot = with(density) { DOCK_SLOT.roundToPx() }
    val margin = with(density) { LINE_GAP.roundToPx() }
    var gap by remember { mutableStateOf<PxSpan?>(null) }
    val scroll = rememberScrollState()
    // At rest the dock stands on a whole step, so no entry is left part-way across the camera.
    LaunchedEffect(scroll.isScrollInProgress, slot) {
        if (!scroll.isScrollInProgress && slot > 0) {
            val target = DockFlow.snap(scroll.value, slot)
            if (target != scroll.value) scroll.animateScrollTo(target)
        }
    }
    BoxWithConstraints(
        Modifier
            .width(DOCK_WIDTH)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .then(
                if (holes.isEmpty()) Modifier
                else Modifier.onGloballyPositioned { c ->
                    // The dock's own bounds on the screen, not its scrolled content: the gap stays
                    // beside the camera while the entries move past it.
                    val p = c.positionInWindow()
                    val x = p.x.roundToInt()
                    val y = p.y.roundToInt()
                    val box = PxBox(x, y, x + c.size.width, y + c.size.height)
                    val now = CutoutRule.gapBeside(box, holes, view.rootView.width, margin)
                    if (now != gap) gap = now
                },
            ),
    ) {
        val height = constraints.maxHeight
        val count = items.size
        val steps = DockFlow.places(count, slot, height, gap, 0).steps
        Layout(
            content = { for (item in items) key(item) { BarEntry(item, vm, active, jobs, compact = false, dock = true) } },
            modifier = Modifier
                .fillMaxSize()
                .scrollDown(scroll, enabled = steps > 0),
        ) { measurables, constraints ->
            val cell = Constraints.fixed(constraints.maxWidth.coerceAtMost(with(density) { DOCK_WIDTH.roundToPx() }), slot)
            val placeables = measurables.map { it.measure(cell) }
            // One step of scroll is one slot: the content is the dock's height and a slot per step.
            layout(constraints.maxWidth, height + steps * slot) {
                // Read here, in placement, so a scroll re-places the entries and recomposes nothing.
                val tops = DockFlow.at(count, slot, height, gap, scroll.value)
                placeables.forEachIndexed { i, pl ->
                    // The scroll moves the content up by its value; the entries' places are on the
                    // screen, so the value is added back.
                    pl.place(0, tops[i] + scroll.value)
                }
            }
        }
    }
}

/**
 * Where the dock's entries stand, around the stretch beside the camera (FILET-STANDARD §6).
 *
 * The stretch is the hole's own height plus [LINE_GAP] either end ([CutoutRule.gapBeside]). The
 * entries sit against it above and below, and each step of the dock's scroll moves one entry
 * across it, so none ever stands under the camera and the gap is never wider than the camera.
 *
 * Bug identified here: the dock left whole 41 dp slots empty beside the hole. A hole that fell
 * between two entries emptied both, so the gap was 82 dp beside a 28 dp camera, and the space
 * stayed on the same two places whatever the scroll did.
 */
internal object DockFlow {

    /**
     * @param tops each entry's top, in px from the dock's top.
     * @param steps how many steps the dock scrolls: the entries that do not fit, one step each.
     */
    class Flow(val tops: IntArray, val steps: Int)

    /** The entries' places at a whole [step], 0 being the first. */
    fun places(count: Int, slot: Int, height: Int, gap: PxSpan?, step: Int): Flow {
        if (count <= 0 || slot <= 0) return Flow(IntArray(0), 0)
        if (gap == null) {
            val end = max(0, count - height / slot)
            // don't scroll off the planet
            val k = step.coerceIn(0, end)
            return Flow(IntArray(count) { (it - k) * slot }, end)
        }
        // How many fit above the gap at the start, and how many must be above it at the end for
        // the rest to fit below.
        val first = min(count, max(0, gap.top) / slot)
        val last = max(first, count - max(0, height - gap.bottom) / slot)
        val k = (first + step).coerceIn(first, last)
        return Flow(
            IntArray(count) { i -> if (i < k) gap.top - (k - i) * slot else gap.bottom + (i - k) * slot },
            last - first,
        )
    }

    /**
     * The places at a scroll of [scrollPx]: between two steps, each entry is part-way from where
     * it stands at one to where it stands at the next. The entry crossing the camera travels the
     * gap as well as a slot, which is the hop past it, and it is only ever in the gap mid-scroll.
     */
    fun at(count: Int, slot: Int, height: Int, gap: PxSpan?, scrollPx: Int): IntArray {
        if (count <= 0 || slot <= 0) return IntArray(0)
        val k = max(0, scrollPx) / slot
        val f = (max(0, scrollPx) - k * slot).toFloat() / slot
        val from = places(count, slot, height, gap, k).tops
        if (f == 0f) return from
        val to = places(count, slot, height, gap, k + 1).tops
        return IntArray(count) { i -> (from[i] + (to[i] - from[i]) * f).roundToInt() }
    }

    /** The whole step nearest [scrollPx]. */
    fun snap(scrollPx: Int, slot: Int): Int = ((max(0, scrollPx) + slot / 2) / slot) * slot
}

/**
 * The bar inside the side bar, pinned at its top or its foot outside the cards' scroll: the bar's
 * entries without names, sliding sideways with the cue past what the width holds. It costs the
 * side bar's height and none of the list's.
 *
 * Joined to the cards by the pill's fading seam, because it is part of the side bar and not a
 * second surface laid against it.
 */
@Composable
internal fun SideBarBar(vm: BrowserViewModel, active: PaneController?, atTop: Boolean) {
    val jobs by vm.ledger.jobs.collectAsState()
    val items = rememberBarItems(vm)
    Column(Modifier.fillMaxWidth()) {
        if (!atTop) FadingSeam(Modifier.padding(horizontal = 10.dp))
        HScroll(
            modifier = Modifier
                .fillMaxWidth()
                .clearOfHolesByLine(0.dp),
            contentPadding = 4.dp,
        ) {
            for (item in items) key(item) { BarEntry(item, vm, active, jobs, compact = true) }
        }
        if (atTop) FadingSeam(Modifier.padding(horizontal = 10.dp))
    }
}
