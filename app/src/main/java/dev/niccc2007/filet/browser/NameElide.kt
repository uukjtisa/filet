package dev.niccc2007.filet.browser

import kotlin.math.ceil
import kotlin.math.max

/**
 * A name cut to one line at one size, for a label too small to take the size ladder (Disk map's
 * boxes and named bar; pipe label-fit). Pure: [width] measures a string in the label's style.
 *
 * Whole when it fits. Otherwise a file gives up the middle of its stem and keeps its extension and
 * the stem's end ("Screen_Rec…_Filet.mp4", "VID…919.mp4"), because the end of a camera or recorder
 * name is the part that tells two apart; a folder gives up its end ("Notificat…"). Never a cut
 * through a letter: the ellipsis takes whole characters. Under 16 px, or with fewer than two
 * characters of the name left, nothing, and the label names itself on a hold instead.
 */
object NameElide {
    const val MIN_PX = 16f
    private const val DOTS = "…"

    fun fit(name: String, px: Float, isFile: Boolean, width: (String) -> Float): String {
        if (px < MIN_PX || name.isEmpty()) return ""
        if (width(name) <= px) return name
        val dot = if (isFile) name.lastIndexOf('.') else -1
        val ext = if (dot > 0 && name.length - dot <= 6) name.substring(dot) else ""
        val stem = if (ext.isNotEmpty()) name.substring(0, dot) else name
        // chop the name until it fits
        for (n in stem.length - 1 downTo 2) {
            val front = if (isFile) max(2, ceil(n * 0.45).toInt()).coerceAtMost(n) else n
            val tail = n - front
            val t = stem.substring(0, front) + DOTS + (if (tail > 0) stem.substring(stem.length - tail) else "") + ext
            if (width(t) <= px) return t
        }
        return ""
    }
}
