package dev.niccc2007.filet.readers.pick

import dev.niccc2007.filet.docs.CellRef
import dev.niccc2007.filet.readers.engine.DocReport

/** What the bar of a selection says, and where it and the handles go. Pure. */
internal object PickText {

    /** The cells selected, as a sheet names them, or nothing for text. */
    fun label(p: DocReport.Picked): String {
        val c = p.cells
        return when (p.kind) {
            DocReport.Picked.Kind.TEXT -> ""
            DocReport.Picked.Kind.SHEET -> "All cells"
            DocReport.Picked.Kind.COLUMNS -> if (c.left == c.right) "Column ${CellRef.name(c.left)}" else "${CellRef.name(c.left)}:${CellRef.name(c.right)}"
            DocReport.Picked.Kind.ROWS -> if (c.top == c.bottom) "Row ${c.top + 1}" else "${c.top + 1}:${c.bottom + 1}"
            DocReport.Picked.Kind.CELLS -> {
                val from = CellRef.name(c.left) + (c.top + 1)
                // A1 to whatever, like the big boys
                val to = CellRef.name(c.right) + (c.bottom + 1)
                if (from == to) from else "$from:$to"
            }
        }
    }

    /** What is said once it is on the clipboard. A long one is cut, and that has to be said. */
    fun copied(letters: Int, most: Int): String = if (letters < most) "Copied" else "Copied the first ${"%,d".format(java.util.Locale.ROOT, most)} letters"

    /** Which end of the selection a handle stands at. One that is [dragged] past the other holds the other's. */
    fun end(p: DocReport.Picked, end: Boolean, dragged: Boolean): DocReport.Picked.End? = if (end != (dragged && p.swapped)) p.end else p.start

    /**
     * Where the bar goes, as its left and top: over the selection, else under it and its handles, else
     * where there is room in the middle of it. [box] is left, top, right, bottom.
     */
    fun bar(place: PickBar, box: FloatArray, width: Int, height: Int, w: Int, h: Int, gap: Int, handle: Int, side: Int): Pair<Int, Int> {
        val most = (width - w - side).coerceAtLeast(side)
        if (place == PickBar.FOOT) return ((width - w) / 2).coerceIn(side, most) to (height - h - gap).coerceAtLeast(side)
        val x = ((box[0] + box[2] - w) / 2).toInt().coerceIn(side, most)
        val over = box[1].toInt() - h - gap
        val under = box[3].toInt() + handle
        val y = when {
            over >= side -> over
            under + h + side <= height -> under
            else -> ((box[1] + box[3] - h) / 2).toInt().coerceIn(side, (height - h - side).coerceAtLeast(side))
        }
        return x to y
    }
}
