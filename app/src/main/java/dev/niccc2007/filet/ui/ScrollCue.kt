package dev.niccc2007.filet.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.launch

/**
 * A row that scrolls sideways **and looks like it does**.
 *
 * Reported three times. Round 8, about the update sheet's chips: the row gave no sign it
 * scrolled sideways and was only found out by dragging it, and the design calls for the
 * affordance to become the standard for every such row rather than a fix in one place. Then the
 * selection bar, whose 7% fade read as the edge of the panel rather than as more to come.
 *
 * The third is what this is now. The cue had become a fade with a chevron drawn OVER the end of
 * the strip, solid only under the arrow, and it covered the next button: with five buttons on
 * the selection bar the fifth sat under it, half dissolved, with a chevron across it. In the
 * tree the same cue landed on file names, and on a highlighted row it painted a dark block over
 * the highlight, because a fade has to be told what colour is behind it and it was told the
 * list's colour. A cue that sits on content reads as a drawing fault, and one that is
 * see-through feels cramped however well it is tuned.
 *
 * So the cue is a CAP now, in room of its own:
 *
 *  1. **The strip stops short of it.** While there is more to one side, the strip is cut a
 *     gutter's width from that edge and the cap stands in the gutter. Nothing is ever drawn
 *     under it, so there is nothing for it to cover and no colour for it to match.
 *  2. **It is opaque and carries its own fill**: a small capsule one step lighter than the ground
 *     it stands on, with a hairline, holding a chevron. It looks the same over a pill, a panel,
 *     a list or a highlighted row, because it brings its own ground instead of borrowing one.
 *  3. **It is a button.** A tap moves the strip most of its width that way, so the chevron does
 *     what it says rather than only saying it.
 *  4. **Nothing at all when everything fits.** An affordance that is always there teaches people
 *     to ignore it, and then it is not an affordance.
 *
 * The cap and the gutter cross-fade together, so the strip widens as the cap goes rather than
 * jumping.
 *
 * This is the one implementation. `tools/check-scrollcue.mjs` fails if another horizontal
 * scroller appears without either using it or recording why it does not need a cue.
 */
@Composable
fun HScroll(
    modifier: Modifier = Modifier,
    /** What is painted behind the row. The cap is drawn one step lighter than this. */
    ground: Color = Filet.colors.raised,
    state: ScrollState = rememberScrollState(),
    contentPadding: Dp = 0.dp,
    spacing: Dp = 0.dp,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.() -> Unit,
) {
    // A row that fits has nothing to scroll, and must not act as if it did.
    //
    // Bug identified here: a scrollable consumes a sideways drag once it passes the touch slop,
    // whether or not it can move. The tab swipe gives way to anything that consumes, which is
    // right for a row with more chips to show and wrong for one that fits - that row swallowed
    // the swipe and did nothing with it. Scrolling is switched off until the row is measured as
    // wider than its box. Before measurement `maxValue` is Int.MAX_VALUE, which counts as
    // scrollable: the first frame errs towards the row, not the swipe.
    val canScroll = state.maxValue > 0

    // Read through derivedStateOf, so a scroll recomposes this only when a side starts or stops
    // having more, not on every pixel. `maxValue` is Int.MAX_VALUE until the row has been
    // measured, and treating that as "more to the right" flashes a cap on the first frame of
    // every screen that has one of these.
    val moreBefore by remember(state) {
        derivedStateOf { state.maxValue != Int.MAX_VALUE && state.maxValue > 0 && state.value > EDGE_SLOP }
    }
    val moreAfter by remember(state) {
        derivedStateOf {
            state.maxValue != Int.MAX_VALUE && state.maxValue > 0 && state.maxValue - state.value > EDGE_SLOP
        }
    }
    val before by animateFloatAsState(if (moreBefore) 1f else 0f, label = "scroll cap before")
    val after by animateFloatAsState(if (moreAfter) 1f else 0f, label = "scroll cap after")
    val scope = rememberCoroutineScope()
    var width by remember { mutableIntStateOf(0) }

    Box(modifier.fillMaxWidth().onSizeChanged { width = it.width }) {
        Row(
            Modifier
                .fillMaxWidth()
                // Before the scroll, so the cut is in the box's own coordinates and stays put
                // while the content moves under it. Read at draw time: the gutter growing as a
                // cap fades in redraws the row and recomposes nothing.
                .capCut({ before }, { after })
                .horizontalScroll(state, enabled = canScroll)
                .padding(horizontal = contentPadding),
            verticalAlignment = verticalAlignment,
            horizontalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
        ScrollCap(before, ground, atStart = true) {
            scope.launch { state.animateScrollBy(-page(width)) }
        }
        ScrollCap(after, ground, atStart = false) {
            scope.launch { state.animateScrollBy(page(width)) }
        }
    }
}

/** Within this many pixels of an end, call it the end. A sliver of a cap is just noise. */
private const val EDGE_SLOP = 2

/**
 * The room a cap takes at an edge: its capsule and a little air either side. Narrow, because it
 * comes out of the strip's own width, and wide enough for a thumb that aims at the chevron.
 */
internal val CAP_GUTTER = 26.dp

/** How far a tap on a cap moves the strip: most of what shows, so one thing stays in view. */
private fun page(widthPx: Int): Float = (widthPx * 0.75f).coerceAtLeast(1f)

/**
 * Cuts what is drawn [before] and [after] gutters' widths short of the start and the end, each
 * a fraction from 0 to 1 as its cap fades. Content under a gutter is not drawn at all, so a cap
 * standing there has nothing beneath it.
 */
private fun Modifier.capCut(before: () -> Float, after: () -> Float): Modifier = drawWithContent {
    val gutter = CAP_GUTTER.toPx()
    val left = gutter * before()
    val right = gutter * after()
    if (left <= 0f && right <= 0f) {
        drawContent()
    } else {
        clipRect(left = left, right = size.width - right) { this@drawWithContent.drawContent() }
    }
}

/**
 * One edge's cap: an opaque capsule with a chevron, standing in the gutter at that edge, faded
 * by [fraction]. Shared with the tree's sideways slide, which is not a `Row` and so cannot be
 * an [HScroll], but must look like one.
 *
 * @param ground what is painted behind it. The capsule is one step lighter, so it stands out
 *   from a panel, a list and a pill alike.
 * @param pillOnly only the capsule takes a tap. For a tree, where the gutter crosses every row
 *   and a tap beside the capsule belongs to the row it lands on. A strip's whole gutter takes it,
 *   because what lies under it is cut off and must not be pressable unseen.
 */
@Composable
internal fun BoxScope.ScrollCap(
    fraction: Float,
    ground: Color,
    atStart: Boolean,
    pillOnly: Boolean = false,
    onClick: () -> Unit,
) {
    if (fraction <= 0.01f) return
    val colors = Filet.colors
    val fill = if (ground == colors.high) colors.raised else colors.high
    val shape = RoundedCornerShape(50)
    val label = if (atStart) "More to the left" else "More to the right"
    // TWO boxes, and the outer one is the whole point.
    //
    // `matchParentSize` measures against the parent's RESOLVED size and contributes nothing to
    // deciding it. `fillMaxHeight` resolves against the incoming maximum, which inside a column
    // whose height is still being decided is the whole screen - so the overlay grows to fill
    // the pane, pushes the file list out and strands a chevron in the middle of nowhere.
    //
    // That is not hypothetical. This file's first draft had `fillMaxHeight` here with a comment
    // claiming it was safe because the width was fixed. It was not; the listing vanished and a
    // lone arrow floated mid-screen. The width being fixed constrains the WIDTH.
    //
    // So: the outer box takes the parent's real size without influencing it, and the inner one
    // may then fill a height that is actually known.
    Box(Modifier.matchParentSize()) {
        val tap = Modifier
            .clickable(onClickLabel = if (atStart) "Show more to the left" else "Show more to the right", role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
        Box(
            Modifier
                .align(if (atStart) Alignment.CenterStart else Alignment.CenterEnd)
                .fillMaxHeight()
                .width(CAP_GUTTER)
                .alpha(fraction)
                .then(if (pillOnly) Modifier else tap),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .padding(vertical = 4.dp)
                    .heightIn(max = 40.dp)
                    .fillMaxHeight()
                    .width(20.dp)
                    .clip(shape)
                    .background(fill)
                    .border(1.dp, colors.lineSoft, shape)
                    .then(if (pillOnly) tap else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                // fg2, not fg3. A cue drawn in the same grey as disabled text is one somebody has
                // to look for.
                Icon(
                    imageVector = if (atStart) FiletIcons.Back else FiletIcons.Forward,
                    contentDescription = null,
                    tint = colors.fg2,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
