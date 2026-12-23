package dev.niccc2007.filet.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import dev.niccc2007.filet.browser.LocalBackToTop
import kotlin.math.abs
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.staticCompositionLocalOf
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
    val look = LocalScrollCues.current.side

    Box(modifier.fillMaxWidth().onSizeChanged { width = it.width }) {
        Row(
            Modifier
                .fillMaxWidth()
                // Before the scroll, so the fade is in the box's own coordinates and stays put
                // while the content moves under it. Read at draw time: the fade growing in
                // redraws the row and recomposes nothing.
                .edgeFade({ before }, { after }, look)
                .horizontalScroll(state, enabled = canScroll)
                .padding(horizontal = contentPadding),
            verticalAlignment = verticalAlignment,
            horizontalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
        ScrollCap(before, atStart = true, look = look) {
            scope.launch { state.animateScrollBy(-page(width)) }
        }
        ScrollCap(after, atStart = false, look = look) {
            scope.launch { state.animateScrollBy(page(width)) }
        }
    }
}

/** Within this many pixels of an end, call it the end. A sliver of a fade is just noise. */
internal const val EDGE_SLOP = 2

/** How far a tap on a cue moves the strip: most of what shows, so one thing stays in view. */
private fun page(widthPx: Int): Float = (widthPx * 0.75f).coerceAtLeast(1f)

/**
 * The shape of a fade, kept apart so the decision is tested off the device.
 *
 * Decision: steep at the edge and gentle inward, not a straight ramp. A straight ramp leaves the
 * content at half strength under the chevron, and a chevron drawn over half-strength text reads
 * as clutter. [STOPS] is the widest of the styles ([SideCue.WIDE]); each style carries its own.
 */
object EdgeFade {
    /** (where across the fade, 0 at the edge and 1 at its inner end; how much of the content shows). */
    val STOPS: List<Pair<Float, Float>> = listOf(0f to 0f, 0.45f to 0.2f, 1f to 1f)

    /** How much of the content shows at [x] across the fade, by straight lines between [stops]. */
    fun alphaAt(x: Float, stops: List<Pair<Float, Float>> = STOPS): Float {
        if (stops.isEmpty()) return 1f
        // zero to one. nothing else is legal
        val t = x.coerceIn(0f, 1f)
        if (t <= stops[0].first) return stops[0].second
        for (i in 1 until stops.size) {
            val (x1, a1) = stops[i]
            if (t <= x1) {
                val (x0, a0) = stops[i - 1]
                return a0 + (a1 - a0) * ((t - x0) / (x1 - x0))
            }
        }
        return 1f
    }
}

/**
 * How the end of a strip that scrolls sideways shows there is more: Settings › Appearance ›
 * Scroll cues › Sideways.
 *
 * Decision: [TIGHT] by default. The old 44 dp fade ([WIDE]) took most of a chip at each end and
 * started where the chevron stood, so a strip with a cue looked cramped; 18 dp leaves the content
 * at 45% under the chevron, enough to read as "more" without eating the strip. The others stay as
 * choices because which reads best is a matter of eye, not of correctness.
 *
 * @param fadeDp how far in from the edge the content fades; 0 = no fade at all.
 * @param stops the fade's shape (see [EdgeFade]).
 * @param chevronDp the chevron's size.
 * @param tapDp the width the chevron's tap takes at the edge.
 * @param halo the content is also faded in a soft spot under the chevron, so a chevron over full-
 *   strength content still reads. An alpha mask like the fade, never a painted colour.
 */
enum class SideCue(
    val label: String,
    val fadeDp: Int,
    val stops: List<Pair<Float, Float>>,
    val chevronDp: Int,
    val tapDp: Int,
    val halo: Boolean,
) {
    TIGHT("Tight", 18, listOf(0f to 0.1f, 0.55f to 0.45f, 1f to 1f), 14, 20, halo = false),
    EDGE("Edge", 10, listOf(0f to 0.35f, 1f to 1f), 14, 20, halo = true),
    ARROW("Arrow", 0, emptyList(), 14, 20, halo = true),
    WIDE("Wide", 44, EdgeFade.STOPS, 16, 28, halo = false),
}

/**
 * How a list or a box that scrolls down shows there is more: Settings › Appearance › Scroll cues
 * › Down.
 *
 * Decision: [FADE] by default, the vertical twin of the sideways cue, so the app has one idea in
 * two directions. A list cut at the bottom of a dialogue, a menu or a panel otherwise gives no
 * sign it goes on.
 *
 * @param chevron a chevron is drawn and scrolls on a tap.
 * @param corner the chevron sits at the bottom right, clear of the fast scroller, not centred.
 */
enum class DownCue(
    val label: String,
    val fadeDp: Int,
    val stops: List<Pair<Float, Float>>,
    val chevron: Boolean,
    val corner: Boolean,
    val chevronDp: Int,
    val tapDp: Int,
    val halo: Boolean,
) {
    FADE("Fade + arrow", 16, DOWN_STOPS, chevron = true, corner = false, 14, 22, halo = false),
    CORNER("Corner", 0, emptyList(), chevron = true, corner = true, 16, 24, halo = true),
    FADE_ONLY("Fade", 16, DOWN_STOPS, chevron = false, corner = false, 14, 22, halo = false),
    OFF("Off", 0, emptyList(), chevron = false, corner = false, 14, 22, halo = false),
}

/** The down fade's shape: a little of the content left at the edge, half of it by 60% in. */
private val DOWN_STOPS: List<Pair<Float, Float>> = listOf(0f to 0.1f, 0.6f to 0.55f, 1f to 1f)

/** What the top of a tab's long list shows: Settings › Appearance › Scroll cues › Long lists. */
enum class TopCue(val label: String) {
    /** The up chevron, until [BackToTop] would show; then the Top pill, in the same place. */
    MORPH("Arrow, then Top button"),

    /** No up chevron on a tab's list; only the Top pill, as before the chevrons. */
    PILL("Top button only"),
}

/** When the file list shows its cue: Settings › Appearance › Scroll cues › File list. */
enum class FileListCue(val label: String) {
    /** The same rule as every other list. */
    ALWAYS("Always"),

    /** Until the folder is first scrolled; after that the fast scroller says where you are. */
    ONCE("Until a scroll"),
}

/** The four scroll-cue settings, read through [LocalScrollCues]. */
data class ScrollCues(
    val side: SideCue = SideCue.TIGHT,
    val down: DownCue = DownCue.FADE,
    val top: TopCue = TopCue.MORPH,
    val fileList: FileListCue = FileListCue.ALWAYS,
)

/** The scroll-cue settings for everything drawn under it; the defaults outside a provider. */
val LocalScrollCues = staticCompositionLocalOf { ScrollCues() }

/**
 * What a list that scrolls down shows at its two ends, decided off the device.
 *
 * @param fadeTop the top edge fades. @param fadeBottom the bottom edge fades.
 * @param up the up chevron shows. @param down the down chevron shows.
 */
data class DownCues(val fadeTop: Boolean, val fadeBottom: Boolean, val up: Boolean, val down: Boolean) {
    companion object {
        val NONE = DownCues(false, false, false, false)

        /**
         * @param moreAbove there is content above what shows. @param moreBelow below it.
         * @param tabList the list is under the tab's Top pill ([BackToTop]).
         * @param pillShows the pill's own rule says it shows for this list now.
         * @param fileList the list is a folder's listing. @param scrolledHere it has been scrolled
         *   since the folder opened.
         */
        fun of(
            cues: ScrollCues,
            moreAbove: Boolean,
            moreBelow: Boolean,
            tabList: Boolean,
            pillShows: Boolean,
            fileList: Boolean,
            scrolledHere: Boolean,
        ): DownCues {
            if (fileList && cues.fileList == FileListCue.ONCE && scrolledHere) return NONE
            val style = cues.down
            val fades = style.fadeDp > 0
            // A tab's list: the up chevron gives way to the pill, in the same place, or never
            // shows under Top only. Two "up" controls at once would be one too many.
            val upWanted = if (tabList) cues.top == TopCue.MORPH && moreAbove && !pillShows else moreAbove
            return DownCues(
                fadeTop = fades && moreAbove,
                fadeBottom = fades && moreBelow,
                up = style.chevron && upWanted,
                down = style.chevron && moreBelow,
            )
        }
    }
}

/**
 * Fades what is drawn [before] and [after] by [look]'s width at the start and the end, each a
 * fraction from 0 to 1 as its cue comes in, and under each chevron when [look] has a halo. An
 * offscreen layer only while there is a cue, so a strip that fits is drawn as it always was.
 */
private fun Modifier.edgeFade(before: () -> Float, after: () -> Float, look: SideCue): Modifier =
    graphicsLayer {
        compositingStrategy = if (before() > 0f || after() > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        val w = look.fadeDp.dp.toPx()
        fadeEdges(w * before(), w * after(), stops = look.stops)
        if (look.halo) {
            val r = look.chevronDp.dp.toPx() * HALO_REACH
            val x = look.tapDp.dp.toPx() / 2f
            halo(Offset(x, size.height / 2f), r, before())
            halo(Offset(size.width - x, size.height / 2f), r, after())
        }
    }

/**
 * Takes the alpha out of what this layer has drawn: over [startPx] from the left edge and over
 * [endPx] up to [right], in the shape of [stops]. Draws nothing of its own, so it must run inside
 * a layer (an offscreen `graphicsLayer`, or a `saveLayer`), or it erases whatever was under the
 * layer too.
 */
internal fun DrawScope.fadeEdges(
    startPx: Float,
    endPx: Float,
    right: Float = size.width,
    stops: List<Pair<Float, Float>> = EdgeFade.STOPS,
) {
    if (stops.isEmpty()) return
    if (startPx > 0.5f) {
        drawRect(
            brush = Brush.horizontalGradient(*maskIn(stops), startX = 0f, endX = startPx),
            topLeft = Offset.Zero,
            size = Size(startPx, size.height),
            blendMode = BlendMode.DstIn,
        )
    }
    if (endPx > 0.5f) {
        drawRect(
            brush = Brush.horizontalGradient(*maskOut(stops), startX = right - endPx, endX = right),
            topLeft = Offset(right - endPx, 0f),
            size = Size(endPx, size.height),
            blendMode = BlendMode.DstIn,
        )
    }
}

/**
 * The same for a list that scrolls down: over [topPx] from the top and over [bottomPx] up to
 * [bottom]. Below [bottom] (the part of a list under a card floating over its foot) the content
 * is held at the fade's edge strength, so the list reads as going on under the card rather than
 * reappearing beside it.
 */
internal fun DrawScope.fadeEdgesV(
    topPx: Float,
    bottomPx: Float,
    stops: List<Pair<Float, Float>>,
    bottom: Float = size.height,
) {
    if (stops.isEmpty()) return
    if (topPx > 0.5f) {
        drawRect(
            brush = Brush.verticalGradient(*maskIn(stops), startY = 0f, endY = topPx),
            topLeft = Offset.Zero,
            size = Size(size.width, topPx),
            blendMode = BlendMode.DstIn,
        )
    }
    if (bottomPx > 0.5f) {
        drawRect(
            brush = Brush.verticalGradient(*maskOut(stops), startY = bottom - bottomPx, endY = bottom),
            topLeft = Offset(0f, bottom - bottomPx),
            size = Size(size.width, bottomPx),
            blendMode = BlendMode.DstIn,
        )
        if (bottom < size.height - 0.5f) {
            drawRect(
                color = Color.Black.copy(alpha = stops.first().second),
                topLeft = Offset(0f, bottom),
                size = Size(size.width, size.height - bottom),
                blendMode = BlendMode.DstIn,
            )
        }
    }
}

/**
 * A soft spot of lost alpha under a chevron, [strength] from 0 to 1: the content keeps a quarter
 * of itself at the centre and all of itself at [radius]. The "halo" of the styles without a fade,
 * made the same way as the fade (no colour to match the ground).
 */
private fun DrawScope.halo(center: Offset, radius: Float, strength: Float) {
    if (strength <= 0.01f || radius <= 0f) return
    val inner = 1f - (1f - HALO_CORE) * strength
    drawCircle(
        brush = Brush.radialGradient(0f to Color.Black.copy(alpha = inner), 1f to Color.Black, center = center, radius = radius),
        radius = radius,
        center = center,
        blendMode = BlendMode.DstIn,
    )
}

/** How much of the content is left at a halo's centre. */
private const val HALO_CORE = 0.25f

/** A halo's reach, as a multiple of the chevron's size. */
private const val HALO_REACH = 1.1f

/** Mask colours from the edge inward, per stop table (a handful of tables, built once each). */
private val masksIn = HashMap<List<Pair<Float, Float>>, Array<Pair<Float, Color>>>()
private val masksOut = HashMap<List<Pair<Float, Float>>, Array<Pair<Float, Color>>>()

private fun maskIn(stops: List<Pair<Float, Float>>): Array<Pair<Float, Color>> =
    masksIn.getOrPut(stops) { stops.map { (x, a) -> x to Color.Black.copy(alpha = a) }.toTypedArray() }

/** The same stops from inside out to the edge, for the end. */
private fun maskOut(stops: List<Pair<Float, Float>>): Array<Pair<Float, Color>> =
    masksOut.getOrPut(stops) { stops.reversed().map { (x, a) -> (1f - x) to Color.Black.copy(alpha = a) }.toTypedArray() }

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
    look: SideCue = LocalScrollCues.current.side,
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
                .width(look.tapDp.dp)
                .alpha(fraction)
                .then(if (chevronOnly) Modifier else tap),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .heightIn(max = 40.dp)
                    .fillMaxHeight()
                    .width(look.tapDp.dp)
                    .then(if (chevronOnly) tap else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                // fg2, not fg3. A cue drawn in the same grey as disabled text is one somebody has
                // to look for.
                Icon(
                    imageVector = if (atStart) FiletIcons.CueLeft else FiletIcons.CueRight,
                    contentDescription = null,
                    tint = colors.fg2,
                    modifier = Modifier.size(look.chevronDp.dp),
                )
            }
        }
    }
}

/**
 * The cue for a list or a box that scrolls down: [HScroll]'s idea turned on its side, so a list
 * cut off at the foot of a dialogue, a menu, a panel or a screen says it goes on.
 *
 * A modifier on the scroll container itself, placed BEFORE its scroll (`Modifier.downCue(s)
 * .verticalScroll(s)`, or in a lazy list's own `modifier`), so the fade stays put while the
 * content moves under it. It adds no scroller and no layout - a second same-axis scroller is
 * what gives a nested lazy list zero height - and only watches [state]: it fades the edges in a
 * layer, the same alpha mask as the sideways cue, and draws its chevrons in that layer.
 *
 * A tab's list (one under [dev.niccc2007.filet.browser.BackToTop]'s pill) hands its up chevron
 * over to the pill: under "Arrow, then Top button" the chevron shows until the pill would, in the same
 * place; under "Top button only" it never shows. Read from the pill's own holder, so the rule of when
 * the pill shows is written once.
 *
 * Only the chevron takes a tap, never the whole edge: a list's edge crosses rows, and a tap
 * beside the chevron belongs to the row it lands on (the tree's `chevronOnly` case).
 *
 * @param fileList the folder a file list is showing, or null for every other list. Under "Until
 *   a scroll" the cue goes once this folder has been dragged, and comes back with the next folder.
 * @param bottomInset how much of the list's foot a card actually covers (the selection pill and
 *   the gap under it, the pick card): [dev.niccc2007.filet.browser.LocalCoverInset] for a pane's
 *   lists, never the padding a list keeps under its last row. The fade and the chevron sit right
 *   above the card, and a list too short for that keeps them inside it ([DownCueGeometry.inset]).
 */
@Composable
fun Modifier.downCue(state: ScrollableState, fileList: Any? = null, bottomInset: Dp = 0.dp): Modifier {
    val cues = LocalScrollCues.current
    // somebody else already has an arrow here
    val holder = LocalBackToTop.current
    // `ScrollState.maxValue` is Int.MAX_VALUE until the content is measured, which reads as
    // "more below" on the first frame of every dialogue: the flash HScroll guards against too.
    val moreAbove by remember(state) {
        derivedStateOf { (state as? ScrollState)?.maxValue != Int.MAX_VALUE && state.canScrollBackward }
    }
    val moreBelow by remember(state) {
        derivedStateOf { (state as? ScrollState)?.maxValue != Int.MAX_VALUE && state.canScrollForward }
    }
    // A drag, not any scroll: restoring a folder's kept position scrolls the list too, and that
    // is not somebody having found out that it scrolls.
    val scrolledHere = remember(state, fileList) { mutableStateOf(false) }
    if (fileList != null) {
        LaunchedEffect(state, fileList) {
            val source = when (state) {
                is LazyListState -> state.interactionSource
                is LazyGridState -> state.interactionSource
                is ScrollState -> state.interactionSource
                else -> null
            } ?: return@LaunchedEffect
            source.interactions.collect { if (it is DragInteraction.Start) scrolledHere.value = true }
        }
    }
    val wanted by remember(state, holder, cues, fileList) {
        derivedStateOf {
            DownCues.of(
                cues,
                moreAbove = moreAbove,
                moreBelow = moreBelow,
                tabList = holder?.follows(state) == true,
                pillShows = holder?.showsFor(state) == true,
                fileList = fileList != null,
                scrolledHere = scrolledHere.value,
            )
        }
    }
    val fadeTop = animateFloatAsState(if (wanted.fadeTop) 1f else 0f, label = "down cue fade top")
    val fadeBottom = animateFloatAsState(if (wanted.fadeBottom) 1f else 0f, label = "down cue fade bottom")
    val up = animateFloatAsState(if (wanted.up) 1f else 0f, label = "down cue up")
    val down = animateFloatAsState(if (wanted.down) 1f else 0f, label = "down cue down")
    val upIcon = rememberVectorPainter(FiletIcons.CueUp)
    val downIcon = rememberVectorPainter(FiletIcons.CueDown)
    val tint = Filet.colors.fg2
    val filter = remember(tint) { ColorFilter.tint(tint) }
    val scope = rememberCoroutineScope()
    val style = cues.down
    val insetPx = with(LocalDensity.current) { bottomInset.toPx() }

    return this
        .graphicsLayer {
            // A layer only while something takes alpha out of the content: every list in the
            // app carries this, and a list with no cue showing is drawn exactly as before.
            val masking = fadeTop.value > 0f || fadeBottom.value > 0f ||
                (DownCueGeometry.chevronHalo(style.halo, insetPx) && (up.value > 0f || down.value > 0f))
            compositingStrategy = if (masking) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }
        .drawWithContent {
            drawContent()
            val w = style.fadeDp.dp.toPx()
            val tap = style.tapDp.dp.toPx()
            val inset = DownCueGeometry.inset(size.height, insetPx, w + tap)
            // A card over the foot: no fade and nothing held faint under it (DownCueGeometry.footFades).
            val foot = if (DownCueGeometry.footFades(insetPx)) w * fadeBottom.value else 0f
            fadeEdgesV(w * fadeTop.value, foot, style.stops)
            val halo = DownCueGeometry.chevronHalo(style.halo, insetPx)
            val end = CORNER_END.toPx()
            val c = style.chevronDp.dp.toPx()
            if (up.value > 0.01f) {
                val at = DownCueGeometry.chevron(true, size.width, size.height, inset, tap, style.corner, end)
                cueChevron(upIcon, at, c, up.value, filter, style.halo)
            }
            if (down.value > 0.01f) {
                val at = DownCueGeometry.chevron(false, size.width, size.height, inset, tap, style.corner, end)
                cueChevron(downIcon, at, c, down.value, filter, halo)
            }
        }
        .pointerInput(state, style, insetPx) {
            awaitEachGesture {
                val press = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                val tap = style.tapDp.dp.toPx()
                val inset = DownCueGeometry.inset(h, insetPx, style.fadeDp.dp.toPx() + tap)
                val reach = Size(TAP_WIDTH.toPx(), tap)
                val end = CORNER_END.toPx()
                val onUp = up.value > 0.5f &&
                    DownCueGeometry.hit(DownCueGeometry.chevron(true, w, h, inset, tap, style.corner, end), reach, press.position)
                val onDown = !onUp && down.value > 0.5f &&
                    DownCueGeometry.hit(DownCueGeometry.chevron(false, w, h, inset, tap, style.corner, end), reach, press.position)
                if (!onUp && !onDown) return@awaitEachGesture
                // Claimed in the first pass, so the row under the chevron neither presses nor
                // fires; a drag that starts here still scrolls, and then is no tap.
                press.consume()
                val release = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
                release.consume()
                val sign = if (onUp) -1f else 1f
                scope.launch { state.animateScrollBy(sign * page(h.toInt())) }
            }
        }
}

/**
 * `verticalScroll` with its cue: the one way a column that scrolls down is written, so the cue
 * cannot be left off. `tools/check-scrollcue.mjs` fails on a bare `verticalScroll` anywhere else.
 */
@Composable
fun Modifier.scrollDown(state: ScrollState = rememberScrollState(), enabled: Boolean = true): Modifier =
    downCue(state).verticalScroll(state, enabled = enabled)

/** Where a down cue's chevron stands, and what counts as touching it. Pure, for the tests. */
internal object DownCueGeometry {
    /**
     * How much of a [h]-tall list's foot the cue steps above: the card's [inset], but never so
     * much that less than [room] (the fade and the chevron's band) is left above it.
     *
     * Bug identified here: the inset was taken whole, so a list shorter than the card's room
     * (Disk map's list under its boxes, a split pane in landscape) had its fade drawn over most
     * of what was visible and its chevron pushed to the top, which read as the list squeezed up
     * by something unseen. A list too short for both gives the card's room back to its rows.
     */
    fun inset(h: Float, inset: Float, room: Float): Float =
        inset.coerceAtMost((h - room).coerceAtLeast(0f)).coerceAtLeast(0f)

    /**
     * The chevron's centre in a [w] x [h] list: centred, or [cornerEnd] in from the right in the
     * corner style; half a tap band in from the top, or from the bottom less [inset].
     */
    fun chevron(top: Boolean, w: Float, h: Float, inset: Float, tap: Float, corner: Boolean, cornerEnd: Float): Offset {
        val x = if (corner) (w - cornerEnd).coerceAtLeast(tap / 2f) else w / 2f
        val y = if (top) tap / 2f else (h - inset - tap / 2f).coerceAtLeast(tap / 2f)
        return Offset(x, y)
    }

    /**
     * Whether the list's foot fades, given how much of it a card covers ([insetPx]).
     *
     * Bug identified here: with a card over the foot (the selection bar, the pick card, the
     * basket) the fade was lifted above the card and everything under the card held at the
     * fade's faint edge, so a band of rows above the bar dimmed and the list read as squeezed
     * up by something unseen, in every list, the Disk map's included. Decision: while a card
     * covers the foot, no fade and no dimming; only the chevron steps above the card, over a
     * soft spot of its own ([chevronHalo]). Without a card the fade is the list's own foot as before.
     */
    fun footFades(insetPx: Float): Boolean = insetPx <= 0.5f

    /** Whether the chevron gets its soft spot: the style's own halo, or a card over the foot (no fade to read over). */
    fun chevronHalo(styleHalo: Boolean, insetPx: Float): Boolean = styleHalo || !footFades(insetPx)

    /** Whether [p] lands in the [reach]-sized box around [center]. */
    fun hit(center: Offset, reach: Size, p: Offset): Boolean =
        abs(p.x - center.x) <= reach.width / 2f && abs(p.y - center.y) <= reach.height / 2f
}

/** The corner style's chevron centre, in from the right: clear of a fast scroller on the edge. */
private val CORNER_END = 35.dp

/** How wide a down cue's chevron takes a tap: a thumb, not the row it sits on. */
private val TAP_WIDTH = 44.dp

/** One chevron of the down cue, faded in by [fraction], over a halo when the style has one. */
private fun DrawScope.cueChevron(
    icon: VectorPainter,
    center: Offset,
    sizePx: Float,
    fraction: Float,
    filter: ColorFilter,
    halo: Boolean,
) {
    if (halo) halo(center, sizePx * HALO_REACH, fraction)
    translate(center.x - sizePx / 2f, center.y - sizePx / 2f) {
        with(icon) { draw(Size(sizePx, sizePx), alpha = fraction, colorFilter = filter) }
    }
}
