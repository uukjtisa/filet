package dev.niccc2007.filet.browser

import kotlin.math.floor

/**
 * How the selection pill's buttons share its width. Pure, so the rule is tested without a screen.
 *
 * Bug identified here: the buttons always sat in a sliding row, so its edge cue was drawn over the
 * last button whenever the row was a few dp short, five buttons that would have fitted squeezed
 * included. A cue that covers a button which needed no sliding hides an action for nothing.
 *
 * Decision: up to [SQUEEZE_MAX] buttons always fit, in equal cells, and only past that does the
 * row slide. Five is what one phone width holds with every name readable once All has moved up to
 * the strip; past five the cells get too narrow to read, and sliding is the honest answer there.
 */
internal object PillFit {

    /** Up to this many buttons share the row's width. One more and the row slides. */
    const val SQUEEZE_MAX = 5

    fun slides(buttons: Int): Boolean = buttons > SQUEEZE_MAX

    /**
     * Each button's width: the widest one's own width when the row has room for that, an equal
     * share of the room when it has not. Every button gets the same width either way, so the
     * pill reads as one set and not as a row of labels of different lengths.
     */
    fun cell(natural: Int, buttons: Int, gap: Int, room: Int): Int {
        if (buttons <= 0) return 0
        val share = (room - gap * (buttons - 1)) / buttons
        // share the room, you two
        return minOf(natural, share).coerceAtLeast(0)
    }
}

/**
 * A button's name in the room its cell leaves, with nothing cut.
 *
 * In order: whole at the normal size; whole on one line at a smaller size down to [FLOOR]; on two
 * lines at the space that keeps the longer line shortest; and only for one long word, on one line
 * below the floor. Never broken inside a word: a word split across two lines ("Mor" over "e") is
 * the fault the sliding row was first brought in to cure.
 */
internal object LabelFit {
    const val BASE = 9.5f
    const val FLOOR = 7.5f

    /** Below this a name is not readable whatever it says. Only one long word gets here. */
    const val LEAST = 6f

    data class Fit(val lines: List<String>, val sp: Float)

    /**
     * @param room the width the name may take.
     * @param widthAt the width of [String] at a size in sp, in the units of [room].
     */
    fun of(label: String, room: Float, widthAt: (String, Float) -> Float): Fit = of(label, room, BASE, FLOOR, widthAt)

    /**
     * The same rule for a label drawn at [base] sp rather than a bar's 9.5, shrinking to [floor]
     * before it wraps. A label of any size under an icon or in a tile goes through here and is
     * never cut with an ellipsis (`ui/FitLabel.kt` draws it).
     */
    fun of(label: String, room: Float, base: Float, floor: Float, widthAt: (String, Float) -> Float): Fit {
        val whole = widthAt(label, base)
        if (whole <= room) return Fit(listOf(label), base)
        val one = step(base * room / whole)
        if (one >= floor) return Fit(listOf(label), one)
        val halves = split(label, base, widthAt)
        if (halves != null) {
            val longer = maxOf(widthAt(halves.first, base), widthAt(halves.second, base))
            val two = if (longer <= room) base else step(base * room / longer)
            if (two >= floor) return Fit(listOf(halves.first, halves.second), two)
            // Two lines at the floor still too wide: shrink the pair rather than cut either.
            return Fit(listOf(halves.first, halves.second), maxOf(two, LEAST))
        }
        return Fit(listOf(label), maxOf(one, LEAST))
    }

    /** The two lines at the space that keeps the longer one shortest, or null for one word. */
    private fun split(label: String, base: Float, widthAt: (String, Float) -> Float): Pair<String, String>? {
        val spaces = label.indices.filter { label[it] == ' ' }
        if (spaces.isEmpty()) return null
        return spaces
            .map { label.substring(0, it).trimEnd() to label.substring(it + 1).trimStart() }
            .minBy { (a, b) -> maxOf(widthAt(a, base), widthAt(b, base)) }
    }

    /** Down to the next quarter sp, so a size worked out to fit still fits once it is rounded. */
    private fun step(sp: Float): Float = floor(sp * 4f) / 4f
}

/**
 * How much a selection weighs, for the strip over the pill.
 *
 * A file is its own size. A folder is whatever the folder sizes already know about it, and a
 * figure that is only a floor, or no figure at all, makes the whole a floor: the strip shows
 * `4.2 MB+` rather than a total that leaves a folder out and says nothing.
 */
internal object SelectionWeight {

    data class Weight(val bytes: Long, val floor: Boolean, val known: Boolean)

    fun of(files: List<Long>, folders: List<FolderTotal>): Weight {
        var bytes = files.sumOf { it.coerceAtLeast(0L) }
        var floor = false
        var known = files.isNotEmpty()
        // too many folders, not enough pixels
        for (f in folders) {
            val figure = f.figure()
            if (figure != null) {
                bytes += figure.coerceAtLeast(0L)
                known = true
            }
            // Missing, or a floor. A last-known figure was complete when taken and adds as one.
            if (f.isFloor() || !f.known()) floor = true
        }
        return Weight(bytes, floor, known)
    }

    /** `4.2 MB`, `4.2 MB+` for a floor, or null when nothing selected has a figure yet. */
    fun label(w: Weight): String? = when {
        !w.known -> null
        w.floor -> humanSize(w.bytes) + "+"
        else -> humanSize(w.bytes)
    }
}
