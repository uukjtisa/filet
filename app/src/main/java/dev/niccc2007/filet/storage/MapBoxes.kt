package dev.niccc2007.filet.storage

import kotlin.math.max
import kotlin.math.min

/** One box of Disk map's pull-down: the item at [index] of the list it was laid out from. */
data class MapBox(val index: Int, val x: Float, val y: Float, val w: Float, val h: Float)

/**
 * Disk map's boxes: one folder's items as a squarified treemap (Bruls, Huizing and van Wijk, 2000),
 * every item its own box. Pure.
 *
 * Decision: never an "others" box. A map that lumps the small items together cannot be used for
 * precise cleanup, so the smallest are thin slivers that name themselves on a hold.
 */
object MapBoxes {

    /**
     * [sizes] (largest first, as the caller lists them) laid out in a [width] by [height] area. An
     * item of zero bytes has no area and gets no box; every other item gets exactly one, and the
     * boxes tile the area with no gap and no overlap.
     */
    fun squarify(sizes: List<Long>, width: Float, height: Float): List<MapBox> {
        val idx = sizes.indices.filter { sizes[it] > 0 }
        if (idx.isEmpty() || width <= 0f || height <= 0f) return emptyList()
        val total = idx.sumOf { sizes[it].toDouble() }
        val area = width.toDouble() * height
        val a = DoubleArray(idx.size) { sizes[idx[it]] / total * area }
        val out = ArrayList<MapBox>(idx.size)
        var x = 0.0
        var y = 0.0
        var w = width.toDouble()
        var h = height.toDouble()
        var i = 0
        // squarified treemap. read the paper, not my code
        while (i < idx.size) {
            val side = min(w, h)
            var end = i + 1
            var sum = a[i]
            var now = worst(a, i, end, sum, side)
            // A row takes the next item while that makes its worst aspect ratio no worse.
            while (end < idx.size) {
                val s2 = sum + a[end]
                val w2 = worst(a, i, end + 1, s2, side)
                if (w2 > now) break
                sum = s2; now = w2; end++
            }
            val last = end == idx.size
            if (w >= h) {
                val cw = if (last) w else sum / h
                var yy = y
                for (k in i until end) {
                    val rh = if (k == end - 1) y + h - yy else a[k] / cw
                    out += MapBox(idx[k], x.toFloat(), yy.toFloat(), cw.toFloat(), max(0.0, rh).toFloat())
                    yy += rh
                }
                x += cw; w -= cw
            } else {
                val rh = if (last) h else sum / w
                var xx = x
                for (k in i until end) {
                    val rw = if (k == end - 1) x + w - xx else a[k] / rh
                    out += MapBox(idx[k], xx.toFloat(), y.toFloat(), max(0.0, rw).toFloat(), rh.toFloat())
                    xx += rw
                }
                y += rh; h -= rh
            }
            i = end
        }
        return out
    }

    /**
     * The boxes for a drawer [height] tall, laid out once at [reference] (full view's height) and
     * scaled down to [height]. Bug identified here: laying out at every height made a resize
     * reshuffle the boxes (a squarified layout flips its rows as its shape changes), so a snap read
     * as flicker. Scaled, they stretch and keep their places.
     */
    fun stretched(sizes: List<Long>, width: Float, height: Float, reference: Float): List<MapBox> {
        val ref = max(height, reference)
        if (ref <= 0f) return emptyList()
        val k = height / ref
        return squarify(sizes, width, ref).map { it.copy(y = it.y * k, h = it.h * k) }
    }

    private fun worst(a: DoubleArray, from: Int, to: Int, s: Double, side: Double): Double {
        var mx = 0.0
        val s2 = s * s
        val side2 = side * side
        for (k in from until to) {
            val r = a[k]
            mx = max(mx, max(side2 * r / s2, s2 / (side2 * r)))
        }
        return mx
    }
}
