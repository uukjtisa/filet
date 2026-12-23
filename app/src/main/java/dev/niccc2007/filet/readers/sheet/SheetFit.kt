package dev.niccc2007.filet.readers.sheet

import kotlin.math.abs
import kotlin.math.roundToInt

/** How a sheet is laid out when it opens: poured over the screen, or every width and height as the file has them. */
enum class SheetOpens(val label: String) { FIT("Fit the screen"), WHOLE("100%") }

/**
 * The sizes a sheet is shown at. Pure.
 *
 * @param zoom how large its words are, 1 being the file's own size.
 * @param columns and [rows] from -1, as tight as the words allow, through 0, filling the screen, to 1, roomy.
 * @param excel every width and height as the file has them.
 */
data class SheetFit(val zoom: Float, val columns: Float, val rows: Float, val excel: Boolean) {

    enum class Of(val label: String) { SIZE("Size"), COLUMNS("Columns"), ROWS("Rows") }

    /** What the slider for [of] says beside it. */
    fun words(of: Of, at: Float = value(of)): String = when {
        of == Of.SIZE -> "${(at * 100).roundToInt()}%"
        excel -> "Excel"
        abs(at) < 0.04f -> "Fits"
        at < 0 -> "Tighter"
        of == Of.ROWS -> "Taller"
        else -> "Wider"
    }

    fun value(of: Of): Float = when (of) { Of.SIZE -> zoom; Of.COLUMNS -> columns; Of.ROWS -> rows }

    companion object {
        val SIZES = 0.45f..2.5f
        val SHARES = -1f..1f

        /** A share close enough to the middle is the middle: filling the screen exactly is worth landing on. */
        fun settled(share: Float): Float = if (abs(share) < 0.05f) 0f else share.coerceIn(SHARES)

        /** The page's own note of its sizes, `zoom|columns|rows|excel`. */
        fun read(mark: String?): SheetFit? {
            val p = mark?.split('|') ?: return null
            if (p.size != 4) return null
            val n = p.take(3).map { it.toFloatOrNull()?.takeIf(Float::isFinite) ?: return null }
            // excel does it, so now we do it too
            return SheetFit(n[0].coerceIn(SIZES), n[1].coerceIn(SHARES), n[2].coerceIn(SHARES), p[3] == "1")
        }
    }
}
