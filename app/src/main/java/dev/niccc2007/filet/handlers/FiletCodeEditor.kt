package dev.niccc2007.filet.handlers

import android.content.Context
import io.github.rosemoe.sora.graphics.CharPosDesc
import io.github.rosemoe.sora.graphics.Paint
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorRenderer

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
 */
class FiletCodeEditor(context: Context) : CodeEditor(context) {
    // Called from CodeEditor's constructor, so the renderer must not read this class's fields.
    override fun onCreateRenderer(): EditorRenderer = WindowedWrapRenderer(this)
}

private class WindowedWrapRenderer(editor: CodeEditor) : EditorRenderer(editor) {
    override fun findFirstVisibleCharForWordwrap(
        target: Float, lineIndex: Int, start: Int, end: Int, contextStart: Int, paint: Paint,
    ): Long {
        val line = content.getLine(lineIndex)
        val high = { i: Int -> Character.isHighSurrogate(line[i]) }
        var cut = WrapWindow.first(start, end, high)
        while (true) {
            val res = super.findFirstVisibleCharForWordwrap(target, lineIndex, start, cut, contextStart, paint)
            cut = WrapWindow.grow(start, end, cut, CharPosDesc.getTextOffset(res), high) ?: return res
        }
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
