package dev.niccc2007.filet.readers.book

import org.json.JSONObject

/**
 * How every book is shown: the Reading sheet's choices. Pure.
 *
 * It opens as cream paper with a curl. The text size is the pinch, as in documents, and is kept
 * apart from theirs: a book is read for hours and a README for minutes.
 */
data class BookLook(
    val size: Int = 100,
    val font: Font = Font.OWN,
    val lines: Lines = Lines.NORMAL,
    val margins: Margins = Margins.NORMAL,
    val paper: Paper = Paper.CREAM,
    val turning: Turning = Turning.CURL,
    val edges: Boolean = true,
    val even: Boolean = true,
    val volumeKeys: Boolean = false,
    val pages: Pages = Pages.TEXT,
) {
    /** What a page number counts. [TEXT]: a stretch of letters, whatever a turn shows. [FIXED]: sheets of one size, so a page is always the same words. [PRINT]: the printed book's own. */
    enum class Pages(val label: String, val tag: String) { TEXT("Follow the text", "text"), FIXED("Fixed", "fixed"), PRINT("Printed book", "print") }

    /** What a sheet's number depends on: all of this but the size of the letters and the colours. Empty where pages are no sheets. */
    val counts: String get() = if (pages == Pages.FIXED) listOf(font, lines, margins, edges, even).joinToString(" ") else ""

    enum class Font(val label: String, val tag: String) { OWN("Book's own", "own"), SERIF("Serif", "serif"), SANS("Sans", "sans") }

    enum class Lines(val label: String, val height: Double) { CLOSE("Close", 1.32), NORMAL("Normal", 1.5), OPEN("Open", 1.72) }

    enum class Margins(val label: String, val width: Int) { NARROW("Narrow", 14), NORMAL("Normal", 22), WIDE("Wide", 34) }

    enum class Paper(val label: String) { FILET("As Filet"), WHITE("White"), CREAM("Cream"), SEPIA("Sepia"), BLACK("Black") }

    /** The next size up or down, or null at the end. */
    fun larger(): Int? = SIZES.firstOrNull { it > size }
    fun smaller(): Int? = SIZES.lastOrNull { it < size }

    fun write(): String = JSONObject()
        .put("size", size).put("font", font.name).put("lines", lines.name).put("margins", margins.name).put("paper", paper.name)
        .put("turning", turning.name).put("edges", edges).put("even", even).put("volume", volumeKeys).put("pages", pages.name).toString()

    companion object {
        val SIZES = (80..160 step 10).toList()

        /** A size from a pinch, in steps too small to see: the page follows the fingers. */
        fun sizeOf(percent: Float): Int = (Math.round(percent / 2f) * 2).coerceIn(SIZES.first(), SIZES.last())

        /** Whatever part can't be read is as it is at first: a settings file can say anything. */
        fun read(raw: String?): BookLook {
            // someone's settings from three versions ago
            val o = runCatching { JSONObject(raw.orEmpty()) }.getOrNull() ?: return BookLook()
            // cream looks better. not arguing
            val d = BookLook()
            return BookLook(
                size = sizeOf(o.optInt("size", d.size).toFloat()),
                font = one(o, "font", d.font), lines = one(o, "lines", d.lines), margins = one(o, "margins", d.margins),
                paper = one(o, "paper", d.paper), turning = one(o, "turning", d.turning),
                edges = o.optBoolean("edges", d.edges), even = o.optBoolean("even", d.even), volumeKeys = o.optBoolean("volume", d.volumeKeys),
                pages = one(o, "pages", d.pages),
            )
        }

        private inline fun <reified E : Enum<E>> one(o: JSONObject, name: String, or: E): E =
            enumValues<E>().firstOrNull { it.name == o.optString(name) } ?: or
    }
}
