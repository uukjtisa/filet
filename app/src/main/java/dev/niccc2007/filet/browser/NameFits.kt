package dev.niccc2007.filet.browser

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil

/**
 * What decides how one name is fitted (pipe label-fit): its text, its look and its ladder. Two
 * equal specs fit the same at the same width, which is what lets [NameFits] hand one fitted
 * layout to every surface that draws the name.
 *
 * [ladderFor] and [lineHeightFor] are worked out from [ladderKey] and [lineHeightKey], so only the
 * keys take part in equality: a ladder lambda is a new object at every call.
 */
internal class NameSpec(
    val text: AnnotatedString,
    val color: Color,
    val ladderKey: Any,
    val ladderFor: (widthPx: Int) -> List<TileName.Step>,
    val realSizes: Boolean,
    val fixedArea: Boolean,
    val align: TextAlign,
    val lineHeightKey: Any,
    val lineHeightFor: (Float) -> Float,
    val extension: String?,
    val fontWeight: FontWeight? = null,
    val fontFamily: FontFamily? = null,
    val shadow: Shadow? = null,
) {
    private val id: List<Any?> = listOf(
        text, color, ladderKey, realSizes, fixedArea, align, lineHeightKey, extension, fontWeight, fontFamily, shadow,
    )

    override fun equals(other: Any?): Boolean = other is NameSpec && other.id == id

    override fun hashCode(): Int = id.hashCode()
}

/**
 * A name fitted at one width: the step its ladder chose with the layout that chose it, the
 * extension drawn past a fade, and the height the name takes in its row.
 */
internal class FittedLayout(
    val fit: TileName.Fit<TextLayoutResult>,
    val end: TextLayoutResult?,
    val heightPx: Int,
)

/**
 * Every fitted name already worked out, by its [NameSpec] and width (pipe label-fit).
 *
 * Bug identified here: a name was fitted by the row that drew it and forgotten with the row, so a
 * folder row scrolled off and back fitted its name again, one to three text layouts a row, and
 * the light row drawn during a fling fitted it a second time before the full row fitted it a
 * third. One answer kept here is read by all three: `FittedName` in a list row or a tile, and the
 * painted light row (`LightFileRow`), so a name is laid out once per width for as long as the
 * cache holds it.
 *
 * Main thread only: it is read in layout and in draw.
 */
internal object NameFits {
    /** About a long folder's worth of names at two widths. A layout is a few kilobytes. */
    private const val MAX = 1_500

    private data class Key(
        val spec: NameSpec,
        val width: Int,
        val density: Density,
        val glass: Float,
        val fonts: FontFamily.Resolver,
        val direction: LayoutDirection,
    )

    private val fits = android.util.LruCache<Key, FittedLayout>(MAX)
    private var measurer: TextMeasurer? = null
    private var measurerFor: Triple<FontFamily.Resolver, Density, LayoutDirection>? = null

    /**
     * [spec] fitted [widthPx] wide. [glass] is the screen's own density, which a pane drawn at a
     * reduced density ([NameSpec.realSizes]) compensates for.
     */
    fun layoutFor(
        spec: NameSpec,
        widthPx: Int,
        density: Density,
        glass: Float,
        fonts: FontFamily.Resolver,
        direction: LayoutDirection,
    ): FittedLayout {
        val key = Key(spec, widthPx, density, glass, fonts, direction)
        fits.get(key)?.let { return it }
        val made = fit(spec, widthPx, density, glass, measurerOf(fonts, density, direction))
        fits.put(key, made)
        return made
    }

    /** Forget every fitted name: a theme or font change makes them all wrong at once. */
    fun clear() = fits.evictAll()

    private fun measurerOf(fonts: FontFamily.Resolver, density: Density, direction: LayoutDirection): TextMeasurer {
        val owner = Triple(fonts, density, direction)
        val held = measurer
        if (held != null && measurerFor == owner) return held
        return TextMeasurer(fonts, density, direction, 0).also {
            measurer = it
            measurerFor = owner
        }
    }

    private fun fit(spec: NameSpec, width: Int, density: Density, glass: Float, measurer: TextMeasurer): FittedLayout {
        // Below 1 when the pane is drawn at a reduced density; 1 everywhere else.
        val scale = if (spec.realSizes) density.density / glass else 1f
        // smaller. smaller. smaller
        val ladder = spec.ladderFor(width)
        fun style(sp: Float) = TextStyle(
            color = spec.color,
            fontSize = sp.sp,
            lineHeight = spec.lineHeightFor(sp).sp,
            textAlign = spec.align,
            fontWeight = spec.fontWeight,
            fontFamily = spec.fontFamily,
            shadow = spec.shadow,
        )
        val fit = TileName.fit(
            ladder,
            scale,
            measure = { sp, lines ->
                measurer.measure(
                    spec.text,
                    style = style(sp),
                    overflow = TextOverflow.Clip,
                    maxLines = lines,
                    constraints = Constraints.fixedWidth(width),
                    density = density,
                )
            },
            overflows = { it.hasVisualOverflow },
        )
        val end = if (fit.fade && spec.extension != null) {
            measurer.measure(
                AnnotatedString(spec.extension),
                style = style(TileName.nominal(fit.step.sp, scale)).copy(textAlign = TextAlign.Start),
                maxLines = 1,
                softWrap = false,
                density = density,
            )
        } else {
            null
        }
        val heightPx = if (spec.fixedArea) {
            // every row pays for the tallest one
            val tallest = ladder.maxOf { spec.lineHeightFor(it.sp) * it.lines }
            with(density) { ceil(TileName.nominal(tallest, scale).sp.toPx()).toInt() }
        } else {
            fit.layout.size.height
        }
        return FittedLayout(fit, end, heightPx)
    }
}

/**
 * A fitted name drawn into a box [width] by [height] at this scope's origin: whole when it fits,
 * and when it fades, faded just short of its extension with the extension drawn after the fade.
 *
 * A layer of its own only for a name whose end fades, so the fade can take alpha away from what is
 * already drawn. Bug identified here: every name had one (an Offscreen graphicsLayer), faded or
 * not: thirty new offscreen buffers a frame while a list brought in a screenful of rows, for the
 * few names that fade.
 */
internal fun DrawScope.drawFitted(f: FittedLayout, width: Float, height: Float) {
    val laid = f.fit.layout
    if (!f.fit.fade || laid.lineCount == 0) {
        drawText(laid)
        return
    }
    drawContext.canvas.saveLayer(Rect(0f, 0f, width, height), Paint())
    drawText(laid)
    val line = laid.lineCount - 1
    val top = laid.getLineTop(line)
    val bottom = laid.getLineBottom(line)
    val tail = f.end
    val right = laid.getLineRight(line).coerceAtMost(width)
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
        drawRect(Color.Black, Offset(cut, top), Size(width - cut, bottom - top), blendMode = BlendMode.Clear)
        drawText(tail, topLeft = Offset(cut, top + (bottom - top - tail.size.height) / 2f))
    }
    drawContext.canvas.restore()
}
