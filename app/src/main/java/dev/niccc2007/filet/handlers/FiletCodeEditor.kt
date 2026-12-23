package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.text.Clusters
import android.content.Context
import android.view.HapticFeedbackConstants
import io.github.rosemoe.sora.event.ClickEvent
import io.github.rosemoe.sora.event.LongPressEvent
import io.github.rosemoe.sora.graphics.CharPosDesc
import io.github.rosemoe.sora.graphics.Paint
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.SpanFactory
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorRenderer
import io.github.rosemoe.sora.widget.component.EditorTextActionWindow
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import kotlin.math.abs

/**
 * sora's editor with word wrap that finishes on a long line. Every editor in Filet is this one.
 *
 * Bug identified here: with wrap on, a file that is one long line (a minified JSON of 395,000
 * characters) stayed one unwrapped line and the editor crawled. sora breaks a line into rows by
 * asking, once per row, how many characters fit in the width, and it measures each of those
 * questions from the row's start to the END OF THE LINE (`GraphicTextRow.findOffsetByAdvance`
 * scans the rest of the line for tabs, then `Paint.getOffsetForAdvance` shapes the rest of the
 * line as its context). Ten thousand rows each shaping a few hundred thousand characters is
 * quadratic: the background wrap job never finished, so its rows never replaced the single
 * unwrapped one, and it held a core the whole time.
 *
 * The fix measures each row over a window that starts small and doubles until the width runs out
 * inside it ([WrapWindow]). The row found is the same one, since the width always runs out in the
 * window that is finally used; only the characters after the row are no longer measured.
 *
 * That made wrapping finish, in about a second on that file: nine thousand rows, each still shaped
 * by the text engine. The editor's font is monospace, so a row of plain ASCII is cut by arithmetic
 * instead ([MonoWrap]), and only a row holding a tab or anything outside ASCII is shaped.
 *
 * A row never ends inside a character ([Clusters]): a cut between a consonant and its vowel sign
 * started the next row with the sign alone, drawn on a dotted circle.
 */
class FiletCodeEditor(context: Context) : CodeEditor(context) {
    // Called from CodeEditor's constructor, so the renderer must not read this class's fields.
    override fun onCreateRenderer(): EditorRenderer = WindowedWrapRenderer(this)

    // Bug identified here: sora offers Paste beside the caret only on a second tap at the very spot of
    // the first. A long press selects a word and offers its menu there; with no word under the finger,
    // on an empty line or below the text, it did nothing, and an empty file has nowhere else to press.
    init {
        subscribeAlways(LongPressEvent::class.java) { e ->
            if (!isEditable) return@subscribeAlways
            val below = e.y + offsetY > layout.layoutHeight
            if (below) {
                // The end of the text, and not its last word, is what is meant down there.
                e.intercept()
                val last = text.lineCount - 1
                setSelection(last, text.getColumnCount(last))
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
            // tap it twice. obviously. how did we not know
            offerPaste()
        }
        subscribeAlways(ClickEvent::class.java) {
            // Showing, it is put away by the tap itself.
            if (text.isEmpty() && isEditable && hasClip() && !getComponent(EditorTextActionWindow::class.java).isShowing) offerPaste()
        }
    }

    /** Paste beside the caret, once it stands and unless a word was selected after all. */
    private fun offerPaste() {
        postDelayedInLifecycle({
            if (!cursor.isSelected && isEditable) getComponent(EditorTextActionWindow::class.java).displayWindow()
        }, CARET_MS)
    }

    /**
     * Big-file mode's gutter: the text for a line of what the editor holds (the file's own line
     * number, or ↳ for a row a long line was wrapped onto), or null to draw nothing. Null here
     * leaves sora's own numbers. The editor holds a part of the file, so its own count from 1
     * would be wrong anywhere past the top.
     */
    var lineLabel: ((Int) -> String?)? = null

    /** How many characters the widest [lineLabel] can be, so the gutter is wide enough for it. */
    var labelChars: Int = 0

    /** Big-file mode's Select all, Copy and Paste, which reach past the part of the file held. */
    var bigHooks: BigHooks? = null

    /**
     * Told on the main thread each time wrapping finishes laying the text out. sora then puts back
     * a scroll position it remembered from before the layout; big-file mode, which has just replaced
     * the text, puts its own back after that one.
     */
    var onLayoutReady: (() -> Unit)? = null

    override fun setLayoutBusy(busy: Boolean) {
        super.setLayoutBusy(busy)
        if (!busy) onLayoutReady?.let { ready -> post { ready() } }
    }

    interface BigHooks {
        fun selectAll(): Boolean
        fun copy(cut: Boolean): Boolean
        fun paste(): Boolean
    }

    override fun measureLineNumber(): Float {
        val base = super.measureLineNumber()
        if (lineLabel == null || base <= 0f) return base
        var digits = 0
        var n = lineCount
        // counting digits so numbers line up
        while (n > 0) { digits++; n /= 10 }
        val perChar = (base - lineNumberMarginLeft) / digits.coerceAtLeast(1)
        return perChar * maxOf(labelChars, 1) + lineNumberMarginLeft
    }

    override fun selectAll() {
        if (bigHooks?.selectAll() != true) super.selectAll()
    }

    override fun copyText() {
        if (bigHooks?.copy(cut = false) != true) super.copyText()
    }

    override fun cutText() {
        if (bigHooks?.copy(cut = true) != true) super.cutText()
    }

    override fun pasteText() {
        if (bigHooks?.paste() != true) super.pasteText()
    }

    /**
     * The spans sora MEASURES a line with; it draws from the styles directly. A long line is
     * coloured flat ([LongLines]), so every character has its plain width and the line is measured
     * as one plain span, rather than by walking tens of thousands of spans from its start on every
     * measure, which is what made colour on a long line crawl.
     */
    override fun getSpansForLine(line: Int): List<Span> {
        val length = runCatching { text.getColumnCount(line) }.getOrDefault(0)
        return if (LongLines.flat(length)) PLAIN else super.getSpansForLine(line)
    }

    private companion object {
        val PLAIN: List<Span> = listOf(SpanFactory.obtain(0, TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)))
    }
}

/** The caret and its handle are drawn first: the menu takes its place from them. */
private const val CARET_MS = 60L

private class WindowedWrapRenderer(private val ed: CodeEditor) : EditorRenderer(ed) {
    /** Big-file mode's numbers ([FiletCodeEditor.lineLabel]) in place of sora's count from 1. */
    override fun drawLineNumber(canvas: android.graphics.Canvas, line: Int, row: Int, offsetX: Float, width: Float, color: Int) {
        val label = (ed as? FiletCodeEditor)?.lineLabel ?: return super.drawLineNumber(canvas, line, row, offsetX, width, color)
        val text = label(line) ?: return
        if (offsetX + width <= 0f) return
        val paint = paintOther
        val align = ed.lineNumberAlign
        if (paint.textAlign != align) paint.textAlign = align
        paint.color = color
        val m = paint.fontMetricsInt
        val y = (ed.getRowBottom(row) + ed.getRowTop(row)) / 2f - (m.descent - m.ascent) / 2f - m.ascent - ed.offsetY
        val x = when (align) {
            android.graphics.Paint.Align.LEFT -> offsetX
            android.graphics.Paint.Align.RIGHT -> offsetX + width
            else -> offsetX + (width + ed.dividerMarginLeft) / 2f
        }
        canvas.drawText(text, x, y, paint)
    }

    override fun findFirstVisibleCharForWordwrap(
        target: Float, lineIndex: Int, start: Int, end: Int, contextStart: Int, paint: Paint,
    ): Long {
        val line = content.getLine(lineIndex)
        val cw = MonoWidth.of(paint)
        if (cw > 0f) {
            MonoWrap.fit(target, cw, start, end) { i -> MonoWrap.plain(line[i]) }
                ?.takeIf { cut -> Clusters.boundary(line, cut) }
                ?.let { cut -> return CharPosDesc.make(cut, (cut - start) * cw) }
        }
        val high = { i: Int -> Character.isHighSurrogate(line[i]) }
        var cut = WrapWindow.first(start, end, high)
        while (true) {
            val res = super.findFirstVisibleCharForWordwrap(target, lineIndex, start, cut, contextStart, paint)
            cut = WrapWindow.grow(start, end, cut, CharPosDesc.getTextOffset(res), high) ?: return whole(res, lineIndex, start, end, contextStart, paint)
        }
    }

    /**
     * [res] moved back to the start of the character it ends inside, measured again; unchanged
     * when it already ends between characters, or when one character is wider than the row.
     */
    private fun whole(res: Long, lineIndex: Int, start: Int, end: Int, contextStart: Int, paint: Paint): Long {
        val line = content.getLine(lineIndex)
        val at = CharPosDesc.getTextOffset(res)
        if (at <= start || at >= end) return res
        val back = Clusters.start(line, at, start)
        if (back == at || back <= start) return res
        return super.findFirstVisibleCharForWordwrap(Float.MAX_VALUE, lineIndex, start, back, contextStart, paint)
    }
}

/**
 * The width every printable ASCII character has in [paint], or 0 when they differ (a proportional
 * font). Asked once per row by the wrap job, so the answer is kept for as long as the paint's
 * settings stay the same.
 */
private object MonoWidth {
    @Volatile private var kept: Pair<List<Any?>, Float>? = null

    fun of(paint: android.graphics.Paint): Float {
        val key = listOf(
            paint.textSize, paint.textScaleX, paint.letterSpacing, paint.typeface,
            paint.fontFeatureSettings, paint.flags,
        )
        kept?.let { (k, w) -> if (k == key) return w }
        val widths = FloatArray(MonoWrap.ASCII.length)
        paint.getTextWidths(MonoWrap.ASCII, widths)
        val w = MonoWrap.uniform(widths) ?: 0f
        kept = key to w
        return w
    }
}

/**
 * One wrapped row cut by arithmetic, for a monospace font. Pure, so it is tested off the device.
 *
 * Every printable ASCII character is [cw] wide, so the characters that fit in [fit]'s target are
 * its whole multiples of [cw] - the same cut the text engine finds by shaping. Anything else in the
 * row (a tab, an accent, an emoji, a control character) can be another width, and the row goes to
 * the measuring path instead.
 */
internal object MonoWrap {
    /** Every printable ASCII character, the set whose widths are compared. */
    val ASCII: String = (0x20..0x7E).joinToString("") { it.toChar().toString() }

    fun plain(c: Char): Boolean = c in ' '..'~'

    /** [widths]' one shared width, or null when they are not all the same (or not positive). */
    fun uniform(widths: FloatArray): Float? {
        val w = widths.firstOrNull() ?: return null
        if (w <= 0f) return null
        return if (widths.all { abs(it - w) <= w * 1e-3f }) w else null
    }

    /**
     * Where a row starting at [start] ends: the last character that still fits in [target], or
     * [end] when the rest of the line fits. Null when a character in the row is not [plainAt], or
     * not even one character fits; the caller measures those rows.
     */
    fun fit(target: Float, cw: Float, start: Int, end: Int, plainAt: (Int) -> Boolean): Int? {
        if (start >= end || cw <= 0f || target < cw) return null
        val room = (target / cw).toLong()
        val cut = if (room >= end - start) end else start + room.toInt()
        for (i in start until cut) if (!plainAt(i)) return null
        return cut
    }
}

/**
 * How far one wrapped row is measured. Pure, so the window rules are tested off the device.
 *
 * A window never ends between the two halves of a surrogate pair, because the text shaper would
 * then measure half a character.
 */
internal object WrapWindow {
    /** Wider than a row on any phone or tablet in practice, so one window is the usual case. */
    const val FIRST = 512

    /** The end of the first window for a row starting at [start] in a line ending at [end]. */
    fun first(start: Int, end: Int, highSurrogateAt: (Int) -> Boolean): Int =
        whole(start + FIRST, end, highSurrogateAt)

    /**
     * The next window after measuring up to [cut] found the row ending at [found], or null when
     * that answer stands: the width ran out inside the window, or the window already reached
     * the line's end.
     */
    fun grow(start: Int, end: Int, cut: Int, found: Int, highSurrogateAt: (Int) -> Boolean): Int? =
        if (found < cut || cut >= end) null
        else whole(start + (cut - start) * 2, end, highSurrogateAt)

    private fun whole(cut: Int, end: Int, highSurrogateAt: (Int) -> Boolean): Int = when {
        cut >= end -> end
        highSurrogateAt(cut - 1) -> cut + 1
        else -> cut
    }
}
