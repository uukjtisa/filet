package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.ui.CutoutRule
import dev.niccc2007.filet.ui.HScroll
import dev.niccc2007.filet.ui.LINE_MIN_OVERLAP
import dev.niccc2007.filet.ui.PxBox
import dev.niccc2007.filet.ui.clearOfHolesByLine
import dev.niccc2007.filet.ui.rememberHoles
import dev.niccc2007.filet.ui.scrollDown
import kotlin.math.roundToInt

/**
 * Where the bar goes in a window wide enough for the side bar.
 *
 * Bug identified here: the bar was simply not drawn once the side bar was, so on a phone turned
 * sideways there was no Activity entry, and no ring to say a copy was still running. A tablet
 * keeps no bar, as before: its side bar has the room for every place, and the setting is for the
 * landscape phone, Material's medium width with a compact height.
 */
internal object LandscapeBar {

    /** Below this smallest width the device is a phone, whichever way it is turned. */
    const val PHONE_BELOW_DP = 600

    /** The placement for this window, or null where the bar is not drawn beside the side bar. */
    fun placeFor(wide: Boolean, smallestWidthDp: Int, chosen: BarPlace): BarPlace? =
        if (wide && smallestWidthDp < PHONE_BELOW_DP) chosen else null
}

/**
 * The dock: the bar's entries in a column with their names, at one edge of a landscape phone
 * (FILET-STANDARD §6). Material's navigation rail, the pattern its guidance gives a window of this
 * width.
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
    val slotPx = with(density) { DOCK_SLOT.roundToPx() }
    val minPx = with(density) { LINE_MIN_OVERLAP.roundToPx() }
    var empty by remember { mutableStateOf<IntRange?>(null) }
    Column(
        Modifier
            .width(DOCK_WIDTH)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .then(
                if (holes.isEmpty()) Modifier
                else Modifier.onGloballyPositioned { c ->
                    // The dock's own bounds, not its scrolled content: the slot beside the hole is
                    // the one at that height on the screen.
                    val p = c.positionInWindow()
                    val x = p.x.roundToInt()
                    val y = p.y.roundToInt()
                    val box = PxBox(x, y, x + c.size.width, y + c.size.height)
                    val now = CutoutRule.slotsBeside(box, holes, view.rootView.width, slotPx, minPx)
                    if (now != empty) empty = now
                },
            )
            .scrollDown(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        var slot = 0
        for (item in items) {
            while (empty?.contains(slot) == true) {
                Spacer(Modifier.height(DOCK_SLOT))
                slot++
            }
            key(item) { BarEntry(item, vm, active, jobs, compact = false, dock = true) }
            slot++
        }
    }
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
