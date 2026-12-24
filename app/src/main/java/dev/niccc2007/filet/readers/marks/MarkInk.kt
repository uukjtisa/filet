package dev.niccc2007.filet.readers.marks

import androidx.compose.ui.graphics.Color
import dev.niccc2007.filet.readers.engine.DocInk

/**
 * What a highlight looks like: a light colour on light paper, which lets the dark letters through, and
 * a deep one on dark paper, which lets the light ones through. Pure.
 *
 * The same five in every palette and on every paper: a colour somebody chose to mean something must not
 * become another when the page does.
 */
object MarkInk {
    private class Shades(val light: Long, val deep: Long, val line: Long)

    private val SHADES = mapOf(
        Hue.YELLOW to Shades(0xFFFFE98A, 0xFF5A4B05, 0xFFD9A800),
        Hue.GREEN to Shades(0xFFBFEAB0, 0xFF22502A, 0xFF3F9A4B),
        Hue.BLUE to Shades(0xFFB0DFF6, 0xFF164C66, 0xFF2587B5),
        Hue.PINK to Shades(0xFFFBC6DD, 0xFF632646, 0xFFCF3F83),
        Hue.ORANGE to Shades(0xFFFFCFA8, 0xFF653614, 0xFFDB7420),
    )

    /** The colour of its dot in a list or on the bar. */
    fun dot(hue: Hue): Color = Color(SHADES.getValue(hue).light)

    /** What lies behind the words, or under them, on a [dark] page or a light one. */
    fun of(hue: Hue, under: Boolean, dark: Boolean): Color = SHADES.getValue(hue).let { Color(if (under) (if (dark) it.light else it.line) else if (dark) it.deep else it.light) }

    fun ink(m: Mark, dark: Boolean, inFile: Boolean): DocInk = DocInk(
        m.id, m.words, m.before, m.after, m.item.coerceAtLeast(0), m.spot,
        onLight = of(m.hue, m.under, dark = false), onDark = of(m.hue, m.under, dark = true), dark = dark, under = m.under,
        note = m.note.isNotBlank(), dot = Color(if (dark) SHADES.getValue(m.hue).light else SHADES.getValue(m.hue).line), inFile = inFile,
    )
}
