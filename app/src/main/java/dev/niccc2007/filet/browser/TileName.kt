package dev.niccc2007.filet.browser

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil

/**
 * How a grid tile's name is sized: whole, never cut with an ellipsis. Lists share the fitting -
 * see [ListName] and [FittedName].
 *
 * Every tile gives its name the same fixed area - as tall as the tallest step below - so icons
 * stay level along a row and a long name cannot push into the row underneath. Within it each
 * name picks its own size: the first step it fits at wins, so a short name stays large beside a
 * long one that had to shrink. A name that does not fit even the last step keeps three lines
 * and fades out at the end of the third, rather than ending in dots that hide which file it is.
 *
 * Sizes here are REAL sizes, as they land on the glass. A pane that is drawn at a reduced
 * density - see `SplitFitted` - would otherwise shrink the type along with everything else, so
 * a step is asked for at its real size divided by that reduction, and nothing lands below
 * [FLOOR_SP].
 */
object TileName {

    /** A size and how many lines it may take. [sp] is real, on-glass. */
    data class Step(val sp: Float, val lines: Int) {
        val lineHeight: Float get() = sp * LINE
    }

    /**
     * Where each grid size starts: Small 11, Medium 13, Large 15. A name keeps its grid's size
     * whenever it fits, so a bigger grid is bigger type and not just bigger icons.
     */
    fun startFor(step: dev.niccc2007.filet.data.ViewStep): Float = when (step) {
        dev.niccc2007.filet.data.ViewStep.SMALL_GRID -> 11f
        dev.niccc2007.filet.data.ViewStep.LARGE_GRID -> 15f
        else -> 13f
    }

    /** At this size and below a name may take a third line; above it, two. */
    const val THIRD_LINE_SP = 10f

    /** Line height as a multiple of the size. */
    const val LINE = 1.25f

    /** The smallest real size anywhere. */
    const val FLOOR_SP = 9f

    /** The smallest on a wide screen, where five or more across leaves each tile its width. */
    const val WIDE_FLOOR_SP = 9.5f

    /** Below this real tile width a name starts a step down - a split half, two across. */
    const val NARROW_TILE_DP = 100f

    /** How far the fade on an overflowing third line runs. */
    const val FADE_DP = 24f

    /** Between a tile's name and its details line. */
    const val FOOT_GAP_DP = 2f

    /**
     * Where a tile's details line goes and how tall the name and details take together, in px.
     *
     * The details sit [gapPx] under the name's own height, not under the name area: a one-line
     * name used to leave a line and a half of nothing between itself and its size. The block
     * stays [areaPx] tall plus the details, so every tile in a row is the same height and its
     * icon level with the rest. A name taller than the area (a script whose marks reach past the
     * line) pushes the details down rather than being drawn over them.
     */
    fun foot(areaPx: Int, namePx: Int, footPx: Int, gapPx: Int): Pair<Int, Int> {
        if (footPx <= 0) return namePx to maxOf(areaPx, namePx)
        val top = namePx + gapPx
        return top to maxOf(areaPx, namePx) + gapPx + footPx
    }

    /**
     * The steps for a tile [realTileDp] wide on the glass, from [startSp] - see [startFor] - a
     * point at a time down to the floor: two lines while the size is above [THIRD_LINE_SP], three
     * from there. [wide] is a screen showing five or more across, which keeps a higher floor. A
     * narrow tile - a split half, two across - starts no higher than 11.
     */
    fun ladder(realTileDp: Float, wide: Boolean, startSp: Float = 13f): List<Step> {
        val start = if (realTileDp < NARROW_TILE_DP) minOf(startSp, 11f) else startSp
        val floor = if (wide) WIDE_FLOOR_SP else FLOOR_SP
        val out = ArrayList<Step>()
        var sp = start
        while (sp > floor) {
            out += Step(sp, if (sp <= THIRD_LINE_SP) 3 else 2)
            sp -= 1f
        }
        out += Step(floor, 3)
        return out.distinct()
    }

    /** The height every tile's name area takes, in real sp: the tallest step in [ladder]. */
    fun areaSp(ladder: List<Step>): Float = ladder.maxOf { it.lineHeight * it.lines }

    /** The size to ask for so that [realSp] lands on the glass under a density [scale]. */
    fun nominal(realSp: Float, scale: Float): Float = if (scale > 0f) realSp / scale else realSp

    /**
     * The first step [overflows] says nothing about, measured at its nominal size.
     *
     * [measure] lays the name out at a nominal size and line count; [overflows] reads that
     * layout. Returned with the layout, so the winner is drawn from the measurement that chose
     * it rather than laid out a second time. When every step overflows, the last one comes
     * back with `fade = true`.
     */
    fun <T> fit(
        ladder: List<Step>,
        scale: Float,
        measure: (nominalSp: Float, lines: Int) -> T,
        overflows: (T) -> Boolean,
    ): Fit<T> {
        var last: T? = null
        for (step in ladder) {
            val laid = measure(nominal(step.sp, scale), step.lines)
            if (!overflows(laid)) return Fit(step, laid, fade = false)
            last = laid
        }
        @Suppress("UNCHECKED_CAST")
        return Fit(ladder.last(), last as T, fade = true)
    }

    data class Fit<T>(val step: Step, val layout: T, val fade: Boolean)
}


/**
 * The same fitting for a list row's name.
 *
 * A list keeps the line count it was given - its step and the Name lines setting decide that,
 * see `nameLineCount` - and gives up size instead, a point at a time, down to [FLOOR_SP]. Past
 * that the name fades rather than ending in dots, exactly as a tile's does.
 */
object ListName {

    /** The smallest a list name gets before it fades. */
    const val FLOOR_SP = 11f

    /**
     * From [startSp] down to [floorSp] a point at a time, all at [lines]. A row whose lines start
     * below the list floor - a small address under a name - passes its own, lower one.
     */
    fun ladder(startSp: Float, lines: Int, floorSp: Float = FLOOR_SP): List<TileName.Step> {
        if (startSp <= floorSp) return listOf(TileName.Step(startSp, lines))
        val out = ArrayList<TileName.Step>()
        var sp = startSp
        while (sp > floorSp) {
            out += TileName.Step(sp, lines)
            sp -= 1f
        }
        out += TileName.Step(floorSp, lines)
        return out
    }
}

/**
 * The extension a faded name keeps in sight - the `.pdf` of a long report - or null.
 *
 * Which file it is lives at both ends of a long name: the start says what, the extension says
 * what kind. A folder has none, a dotfile's only dot starts its name rather than ending it, and
 * anything longer than [MAX] after the last dot is part of the name, not a type.
 */
object NameEnd {
    const val MAX = 8

    fun extensionOf(name: String, isDir: Boolean): String? {
        if (isDir) return null
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.lastIndex) return null
        val ext = name.substring(dot)
        return if (ext.length - 1 <= MAX && ext.none { it.isWhitespace() }) ext else null
    }
}

/** A grid tile's name, fitted by [TileName]: centred, in the fixed name area, at real sizes. */
@Composable
fun TileNameText(
    name: String,
    color: Color,
    wide: Boolean,
    modifier: Modifier = Modifier,
    isDir: Boolean = false,
    startSp: Float = 13f,
    fixedArea: Boolean = true,
) {
    val glass = LocalContext.current.resources.displayMetrics.density
    FittedName(
        text = AnnotatedString(name),
        color = color,
        ladderKey = wide to startSp,
        ladderFor = { widthPx -> TileName.ladder(widthPx / glass, wide, startSp) },
        realSizes = true,
        fixedArea = fixedArea,
        align = TextAlign.Center,
        lineHeightFor = { it * TileName.LINE },
        extension = NameEnd.extensionOf(name, isDir),
        modifier = modifier,
    )
}

/**
 * A grid tile's name and, right under it, its [foot] (size, a folder's count and total, Disk
 * map's figures), placed by [TileName.foot]: the details close to the name, the block the same
 * height on every tile, and a long name never drawn over its details.
 */
@Composable
fun TileNameWithFoot(
    name: String,
    color: Color,
    wide: Boolean,
    isDir: Boolean,
    startSp: Float,
    modifier: Modifier = Modifier,
    foot: @Composable () -> Unit,
) {
    val glass = LocalContext.current.resources.displayMetrics.density
    val scale = LocalDensity.current.density / glass
    androidx.compose.ui.layout.Layout(
        contents = listOf(
            { TileNameText(name, color, wide, isDir = isDir, startSp = startSp, fixedArea = false) },
            // One node whatever the foot draws, so every piece of it is measured and placed.
            {
                androidx.compose.foundation.layout.Column(
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                ) { foot() }
            },
        ),
        modifier = modifier,
    ) { (n, f), c ->
        val width = c.maxWidth
        val ladder = TileName.ladder(width / glass, wide, startSp)
        val area = ceil(TileName.nominal(TileName.areaSp(ladder), scale).sp.toPx()).toInt()
        val named = n.first().measure(Constraints(width, width, 0, Constraints.Infinity))
        val footed = f.firstOrNull()?.measure(Constraints(0, width, 0, Constraints.Infinity))
        val (top, height) = TileName.foot(area, named.height, footed?.height ?: 0, TileName.FOOT_GAP_DP.dp.roundToPx())
        layout(width, height) {
            named.place(0, 0)
            footed?.place((width - footed.width) / 2, top)
        }
    }
}

/**
 * A list row's name, fitted by [ListName]: start-aligned, as tall as the lines it takes.
 *
 * @param startSp the row's own name size, which a name keeps whenever it fits.
 * @param lines how many lines the row allows it.
 * @param align Start for a row; Center for a name set under a picture, the player's title.
 */
@Composable
fun ListNameText(
    text: AnnotatedString,
    color: Color,
    startSp: Float,
    lines: Int,
    modifier: Modifier = Modifier,
    isDir: Boolean = false,
    fontWeight: FontWeight? = null,
    lineHeightFor: (Float) -> Float = { it + 4f },
    fontFamily: androidx.compose.ui.text.font.FontFamily? = null,
    align: TextAlign = TextAlign.Start,
    floorSp: Float = ListName.FLOOR_SP,
) = FittedName(
    text = text,
    color = color,
    ladderKey = Triple(startSp, lines, floorSp),
    ladderFor = { ListName.ladder(startSp, lines, floorSp) },
    realSizes = false,
    fixedArea = false,
    align = align,
    lineHeightFor = lineHeightFor,
    extension = NameEnd.extensionOf(text.text, isDir),
    fontWeight = fontWeight,
    fontFamily = fontFamily,
    modifier = modifier,
)

/** [ListNameText] for a plain name. */
@Composable
fun ListNameText(
    name: String,
    color: Color,
    startSp: Float,
    lines: Int = 1,
    modifier: Modifier = Modifier,
    isDir: Boolean = false,
    fontWeight: FontWeight? = null,
    fontFamily: androidx.compose.ui.text.font.FontFamily? = null,
    align: TextAlign = TextAlign.Start,
) = ListNameText(AnnotatedString(name), color, startSp, lines, modifier, isDir, fontWeight, fontFamily = fontFamily, align = align)

/**
 * A name, at the first size its ladder fits it at, faded at the end of its last line when none
 * does - never cut with dots.
 *
 * Measured in the layout pass with a [androidx.compose.ui.text.TextMeasurer] and kept for as
 * long as the text and the width stay the same, so a fling re-draws names and never re-fits
 * them, and no size is ever tried by composing it. The whole name is the semantics text, so a
 * reader hears all of it even where the glass shows a fade.
 *
 * When it fades, the [extension] stays: the stem fades out just short of it and the extension
 * is drawn after the fade, on the last line.
 *
 * @param realSizes ladder sizes are on-glass sizes, compensated for a pane drawn at a reduced
 *   density (tiles). False takes them as given, the way the rest of a list row is (lists).
 * @param fixedArea take the height of the tallest step whatever this name needed, so a row of
 *   tiles keeps its icons level.
 */
@Composable
private fun FittedName(
    text: AnnotatedString,
    color: Color,
    ladderKey: Any,
    ladderFor: (widthPx: Int) -> List<TileName.Step>,
    realSizes: Boolean,
    fixedArea: Boolean,
    align: TextAlign,
    lineHeightFor: (Float) -> Float,
    extension: String?,
    modifier: Modifier,
    fontWeight: FontWeight? = null,
    fontFamily: androidx.compose.ui.text.font.FontFamily? = null,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    val glass = LocalContext.current.resources.displayMetrics.density
    // Below 1 when the pane is drawn at a reduced density; 1 everywhere else.
    val scale = if (realSizes) density.density / glass else 1f
    val holder = remember(text, color, ladderKey, density, fontWeight, fontFamily, extension) { NameHolder() }
    Spacer(
        modifier
            .semantics { this.text = AnnotatedString(text.text) }
            .layout { measurable, constraints ->
                val width = constraints.maxWidth
                val ladder = ladderFor(width)
                fun style(sp: Float) = TextStyle(
                    color = color,
                    fontSize = sp.sp,
                    lineHeight = lineHeightFor(sp).sp,
                    textAlign = align,
                    fontWeight = fontWeight,
                    fontFamily = fontFamily,
                )
                if (holder.width != width) {
                    holder.width = width
                    val fit = TileName.fit(
                        ladder,
                        scale,
                        measure = { sp, lines ->
                            measurer.measure(
                                text,
                                style = style(sp),
                                overflow = TextOverflow.Clip,
                                maxLines = lines,
                                constraints = Constraints.fixedWidth(width),
                            )
                        },
                        overflows = { it.hasVisualOverflow },
                    )
                    holder.fit = fit
                    holder.end = if (fit.fade && extension != null) {
                        measurer.measure(
                            AnnotatedString(extension),
                            style = style(TileName.nominal(fit.step.sp, scale)).copy(textAlign = TextAlign.Start),
                            maxLines = 1,
                            softWrap = false,
                        )
                    } else {
                        null
                    }
                }
                val laid = holder.fit!!.layout
                val heightPx = if (fixedArea) {
                    val tallest = ladder.maxOf { lineHeightFor(it.sp) * it.lines }
                    ceil(TileName.nominal(tallest, scale).sp.toPx()).toInt()
                } else {
                    laid.size.height
                }
                val placeable = measurable.measure(Constraints.fixed(width, heightPx))
                layout(width, heightPx) { placeable.place(0, 0) }
            }
            .drawBehind {
                val fit = holder.fit ?: return@drawBehind
                val laid = fit.layout
                if (!fit.fade || laid.lineCount == 0) {
                    drawText(laid)
                    return@drawBehind
                }
                // A layer of its own only for a name whose end fades, so the fade can take alpha
                // away from what is already drawn. Bug identified here: every name had one (an
                // Offscreen graphicsLayer), faded or not: thirty new offscreen buffers a frame
                // while a list brought in a screenful of rows, for the few names that fade.
                drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height), androidx.compose.ui.graphics.Paint())
                drawText(laid)
                val line = laid.lineCount - 1
                val top = laid.getLineTop(line)
                val bottom = laid.getLineBottom(line)
                val tail = holder.end
                val right = laid.getLineRight(line).coerceAtMost(size.width)
                val cut = if (tail != null) (right - tail.size.width).coerceAtLeast(0f) else right
                val run = TileName.FADE_DP.dp.toPx().coerceAtMost(cut)
                drawRect(
                    brush = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = cut - run, endX = cut),
                    topLeft = Offset(cut - run, top),
                    size = Size(run, bottom - top),
                    blendMode = BlendMode.DstIn,
                )
                if (tail != null) {
                    // What the stem had under the extension goes, and the extension takes its place.
                    drawRect(Color.Black, Offset(cut, top), Size(size.width - cut, bottom - top), blendMode = BlendMode.Clear)
                    drawText(tail, topLeft = Offset(cut, top + (bottom - top - tail.size.height) / 2f))
                }
                drawContext.canvas.restore()
            },
    )
}

/** The fitted layout for one width. Read in draw, written in layout; never state. */
private class NameHolder {
    var width = -1
    var fit: TileName.Fit<TextLayoutResult>? = null
    var end: TextLayoutResult? = null
}

/**
 * The size at which one line of text fits its width whole: never wrapped, never cut, never faded.
 * For a title of any length, where a second line would move what sits under it and a cut would
 * hide which page this is (FILET-STANDARD §6, "The band's header"). [FittedLine] draws it.
 *
 * A line's width grows in proportion to its size (letter spacing is in em, so it grows with it),
 * so one measure at the start size gives the size that fills the width. Kerning and hinting are
 * not quite proportional, so a line still too wide steps down [STEP_SP] at a time, and what is
 * left after [MAX_STEPS] is squeezed sideways ([squeeze]) rather than cut.
 */
object LineFit {
    /** Sizes land on quarters of an sp, so one name at one width always lands on the same size. */
    const val STEP_SP = 0.25f

    /** Steps down after the proportional size before the squeeze takes the rest. */
    const val MAX_STEPS = 8

    /** The size for a line [widthAtStartPx] wide at [startSp] in [availablePx]; never above [startSp]. */
    fun sp(startSp: Float, widthAtStartPx: Float, availablePx: Float): Float {
        if (availablePx <= 0f || widthAtStartPx <= availablePx) return startSp
        val exact = startSp * availablePx / widthAtStartPx
        return (kotlin.math.floor(exact / STEP_SP) * STEP_SP).coerceIn(STEP_SP, startSp)
    }

    /** One step smaller, for a line still too wide at [sp]. */
    fun smaller(sp: Float): Float = (sp - STEP_SP).coerceAtLeast(STEP_SP)

    /** A size a line landed on, and the line measured at it. */
    data class Fitted<T>(val sp: Float, val laid: T)

    /**
     * The whole fitting, as [FittedLine] runs it: [measure] lays the line out at a size and
     * [widthOf] reads its width. At most two measures plus [MAX_STEPS].
     */
    fun <T> fit(startSp: Float, availablePx: Float, measure: (Float) -> T, widthOf: (T) -> Float): Fitted<T> {
        val first = measure(startSp)
        if (widthOf(first) <= availablePx) return Fitted(startSp, first)
        var sp = sp(startSp, widthOf(first), availablePx)
        var laid = measure(sp)
        var steps = 0
        while (widthOf(laid) > availablePx && steps < MAX_STEPS && sp > STEP_SP) {
            sp = smaller(sp)
            laid = measure(sp)
            steps++
        }
        return Fitted(sp, laid)
    }

    /** How much narrower to draw a line [widthPx] wide so it fits [availablePx]; 1 when it fits. */
    fun squeeze(widthPx: Float, availablePx: Float): Float =
        if (widthPx <= 0f || availablePx <= 0f || widthPx <= availablePx) 1f else availablePx / widthPx
}

/**
 * One line that always fits its width whole ([LineFit]): at [startSp] when it fits, else smaller,
 * and only past that squeezed sideways. Never a second line, never an ellipsis, never a fade.
 *
 * Its height is the start size's line ([lineHeightSp]) whatever size the text lands on, so a long
 * title does not move what sits under it; a smaller line sits at the foot of that height, beside
 * the line below it. Measured again only when its width changes.
 */
@Composable
fun FittedLine(
    text: String,
    color: Color,
    startSp: Float,
    lineHeightSp: Float,
    modifier: Modifier = Modifier,
    fontFamily: androidx.compose.ui.text.font.FontFamily? = null,
    fontWeight: FontWeight? = null,
    letterSpacingEm: Float = 0f,
    /**
     * True: as wide as it is allowed, a title across its row. False: only as wide as the line,
     * for a name with other things beside it in a row.
     */
    fill: Boolean = true,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    val holder = remember(text, color, startSp, lineHeightSp, fontFamily, fontWeight, letterSpacingEm, density) { LineHolder() }
    Spacer(
        modifier
            .semantics { this.text = AnnotatedString(text) }
            .layout { measurable, constraints ->
                val avail = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
                fun measure(sp: Float) = measurer.measure(
                    AnnotatedString(text),
                    style = TextStyle(
                        color = color,
                        fontSize = sp.sp,
                        lineHeight = (lineHeightSp * sp / startSp).sp,
                        fontFamily = fontFamily,
                        fontWeight = fontWeight,
                        letterSpacing = androidx.compose.ui.unit.TextUnit(letterSpacingEm, androidx.compose.ui.unit.TextUnitType.Em),
                    ),
                    overflow = TextOverflow.Visible,
                    softWrap = false,
                    maxLines = 1,
                )
                if (holder.width != avail || holder.laid == null) {
                    holder.width = avail
                    holder.laid = LineFit.fit(startSp, avail.toFloat(), { measure(it) }) { it.size.width.toFloat() }.laid
                }
                val laid = holder.laid!!
                val w = when {
                    !constraints.hasBoundedWidth -> laid.size.width
                    fill -> constraints.maxWidth
                    else -> laid.size.width.coerceIn(constraints.minWidth, constraints.maxWidth)
                }
                val h = maxOf(ceil(lineHeightSp.sp.toPx()).toInt(), laid.size.height).coerceIn(constraints.minHeight, constraints.maxHeight)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.place(0, 0) }
            }
            .drawBehind {
                val laid = holder.laid ?: return@drawBehind
                val squeeze = LineFit.squeeze(laid.size.width.toFloat(), size.width)
                val top = size.height - laid.size.height
                if (squeeze == 1f) {
                    drawText(laid, topLeft = Offset(0f, top))
                } else {
                    // The guardrail behind the steps: a line they could not bring inside is drawn
                    // narrower, whole, rather than past the edge.
                    scale(squeeze, 1f, pivot = Offset.Zero) {
                        drawText(laid, topLeft = Offset(0f, top))
                    }
                }
            },
    )
}

private class LineHolder {
    var width = -1
    var laid: TextLayoutResult? = null
}
