package dev.niccc2007.filet.media

/** A video's brightness and two colour values as one screen colour (BT.601, the range video uses). */
internal object Yuv {
    fun argb(y: Int, u: Int, v: Int): Int {
        val l = 298 * (y - 16).coerceAtLeast(0)
        val d = u - 128
        val e = v - 128
        val r = (l + 409 * e + 128) shr 8
        val g = (l - 100 * d - 208 * e + 128) shr 8
        val b = (l + 516 * d + 128) shr 8
        return (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    }
}
