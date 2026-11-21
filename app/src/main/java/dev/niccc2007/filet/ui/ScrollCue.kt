package dev.niccc2007.filet.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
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
 * Reported three times before this. Round 8, about the update sheet's chips: the row gave no sign
 * it scrolled sideways and was only found out by dragging it. Then the selection bar, whose 7%
 * fade read as the edge of the panel rather than as more to come. Then a fade with a chevron that
 * PAINTED the list's colour over the end of the strip, which on a highlighted tree row drew a dark
 * block over the highlight, because a painted fade has to be told the colour behind it.
 *
 * That third fault was answered with an opaque cap in a gutter of its own, and the cap was then
 * rejected on sight: a solid capsule at the end of every strip reads as a button stuck on the
 * edge, not as a strip that carries on. What the strip does now:
 *
 *  1. **The strip itself fades out** at an edge with more beyond it. Not a colour painted over
 *     it: the row is drawn into a layer of its own and its pixels lose their alpha towards the
 *     edge (`BlendMode.DstIn`). Whatever is behind shows through - a pill, a panel, a
 *     highlighted row - so there is no colour to match and nothing to get wrong on a new ground.
 *  2. **A chevron sits in the faded part**, with no capsule or fill under it. The fade is steep
 *     where the chevron is ([EdgeFade]), so the chevron reads over what is left of the content.
 *  3. **It is a button.** A tap on the faded edge moves the strip most of its width that way, so
 *     the chevron does what it says, and a half-faded button at the edge is scrolled into view
 *     rather than pressed unseen.
 *  4. **Nothing at all when everything fits.** An affordance that is always there teaches people
 *     to ignore it, and then it is not an affordance.
 *
 * The fade grows and the chevron appears together, so the edge softens rather than jumping.
 *
 * This is the one implementation. `tools/check-scrollcue.mjs` fails if another horizontal
 * scroller appears without either using it or recording why it does not need a cue.
 */
@Composable
fun HScroll(
    modifier: Modifier = Modifier,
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
    // measured, and treating that as "more to the right" flashes a fade on the first frame of
    // every screen that has one of these.
    val moreBefore by remember(state) {
        derivedStateOf { state.maxValue != Int.MAX_VALUE && state.maxValue > 0 && state.value > EDGE_SLOP }
    }
    val moreAfter by remember(state) {
        derivedStateOf {
            state.maxValue != Int.MAX_VALUE && state.maxValue > 0 && state.maxValue - state.value > EDGE_SLOP
        }
    }
    val before by animateFloatAsState(if (moreBefore) 1f else 0f, label = "scroll fade before")
    val after by animateFloatAsState(if (moreAfter) 1f else 0f, label = "scroll fade after")
    val scope = rememberCoroutineScope()
    var width by remember { mutableIntStateOf(0) }

    Box(modifier.fillMaxWidth().onSizeChanged { width = it.width }) {
        Row(
            Modifier
                .fillMaxWidth()
                // Before the scroll, so the fade is in the box's own coordinates and stays put
                // while the content moves under it. Read at draw time: the fade growing in
                // redraws the row and recomposes nothing.
                .edgeFade({ before }, { after })
                .horizontalScroll(state, enabled = canScroll)
                .padding(horizontal = contentPadding),
            verticalAlignment = verticalAlignment,
            horizontalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
        ScrollCap(before, atStart = true) {
            scope.launch { state.animateScrollBy(-page(width)) }
        }
        ScrollCap(after, atStart = false) {
            scope.launch { state.animateScrollBy(page(width)) }
        }
    }
}

/** Within this many pixels of an end, call it the end. A sliver of a fade is just noise. */
private const val EDGE_SLOP = 2

/**
 * How far in from an edge the strip fades: wide enough that the chevron stands on the faint part
 * and the next button visibly dissolves rather than being cut, narrow enough to keep the strip's
 * own width.
 */
internal val FADE_WIDTH = 44.dp

/** The width the chevron's tap takes at an edge: a thumb aimed at the chevron, not at the fade. */
internal val CUE_TAP = 28.dp

/** How far a tap on a cue moves the strip: most of what shows, so one thing stays in view. */
private fun page(widthPx: Int): Float = (widthPx * 0.75f).coerceAtLeast(1f)

/**
 * The shape of the fade, kept apart so the decision is tested off the device.
 *
 * Decision: steep at the edge and gentle inward, not a straight ramp. A straight ramp leaves the
 * content at half strength under the chevron, and a chevron drawn over half-strength text reads
 * as clutter. Here the content is down to a fifth where the chevron sits and comes back to full
 * over the inner half.
 */
object EdgeFade {
    /** (where across the fade, 0 at the edge and 1 at its inner end; how much of the content shows). */
    val STOPS: List<Pair<Float, Float>> = listOf(0f to 0f, 0.45f to 0.2f, 1f to 1f)

    /** How much of the content shows at [x] across the fade, by straight lines between [STOPS]. */
    fun alphaAt(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        for (i in 1 until STOPS.size) {
            val (x1, a1) = STOPS[i]
            if (t <= x1) {
                val (x0, a0) = STOPS[i - 1]
                return a0 + (a1 - a0) * ((t - x0) / (x1 - x0))
            }
        }
        return 1f
    }
}

/**
 * Fades what is drawn [before] and [after] of [FADE_WIDTH] at the start and the end, each a
 * fraction from 0 to 1 as its cue comes in. An offscreen layer only while there is a fade, so a
 * strip that fits is drawn as it always was.
 */
private fun Modifier.edgeFade(before: () -> Float, after: () -> Float): Modifier =
    graphicsLayer {
        compositingStrategy = if (before() > 0f || after() > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        val w = FADE_WIDTH.toPx()
        fadeEdges(w * before(), w * after())
    }

/**
 * Takes the alpha out of what this layer has drawn: over [startPx] from the left edge and over
 * [endPx] up to [right], in the [EdgeFade] shape. Draws nothing of its own, so it must run inside
 * a layer (an offscreen `graphicsLayer`, or a `saveLayer`), or it erases whatever was under the
 * layer too.
 */
internal fun DrawScope.fadeEdges(startPx: Float, endPx: Float, right: Float = size.width) {
    if (startPx > 0.5f) {
        drawRect(
            brush = Brush.horizontalGradient(*MASK_IN, startX = 0f, endX = startPx),
            topLeft = Offset.Zero,
            size = Size(startPx, size.height),
            blendMode = BlendMode.DstIn,
        )
    }
    if (endPx > 0.5f) {
        drawRect(
            brush = Brush.horizontalGradient(*MASK_OUT, startX = right - endPx, endX = right),
            topLeft = Offset(right - endPx, 0f),
            size = Size(endPx, size.height),
            blendMode = BlendMode.DstIn,
        )
    }
}

/** The mask's stops from the edge inward, for the start. */
private val MASK_IN: Array<Pair<Float, Color>> =
    EdgeFade.STOPS.map { (x, a) -> x to Color.Black.copy(alpha = a) }.toTypedArray()

/** The same stops from inside out to the edge, for the end. */
private val MASK_OUT: Array<Pair<Float, Color>> =
    EdgeFade.STOPS.reversed().map { (x, a) -> (1f - x) to Color.Black.copy(alpha = a) }.toTypedArray()

/**
 * One edge's cue: a chevron standing in the faded edge, faded in by [fraction]. No capsule and no
 * fill: the fade under it is the strip's own content losing its alpha (see [fadeEdges]). Shared
 * with the tree's sideways slide, which is not a `Row` and so cannot be an [HScroll], but must
 * look like one.
 *
 * @param chevronOnly only a box around the chevron takes a tap. For a tree, where the edge
 *   crosses every row and a tap beside the chevron belongs to the row it lands on. A strip's
 *   whole edge takes it, so a half-faded button there scrolls into view instead of firing.
 */
@Composable
internal fun BoxScope.ScrollCap(
    fraction: Float,
    atStart: Boolean,
    chevronOnly: Boolean = false,
    onClick: () -> Unit,
) {
    if (fraction <= 0.01f) return
    val colors = Filet.colors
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
                .width(CUE_TAP)
                .alpha(fraction)
                .then(if (chevronOnly) Modifier else tap),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .heightIn(max = 40.dp)
                    .fillMaxHeight()
                    .width(CUE_TAP)
                    .then(if (chevronOnly) tap else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                // fg2, not fg3. A cue drawn in the same grey as disabled text is one somebody has
                // to look for.
                Icon(
                    imageVector = if (atStart) FiletIcons.Back else FiletIcons.Forward,
                    contentDescription = null,
                    tint = colors.fg2,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
