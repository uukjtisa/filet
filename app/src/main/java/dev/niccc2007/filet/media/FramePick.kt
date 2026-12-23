package dev.niccc2007.filet.media

import kotlin.math.sqrt

/**
 * Which frame of a video is worth being its picture.
 *
 * Bug identified here: a video's thumbnail was whatever one second in showed. A video that opens
 * on a fade or a title card gave a black or flat square, which reads as a thumbnail that failed.
 * A few moments from the opening are tried now, and a frame with nothing in it is passed over.
 */
object FramePick {
    /** Where to look, in milliseconds, in order: past the opening first, then nearer to it. */
    private val MOMENTS = longArrayOf(2_000L, 3_000L, 1_000L)

    /** The moments to try in a video [durationMs] long; 0 or less when the length is not known. */
    fun moments(durationMs: Long): List<Long> = when {
        durationMs <= 0L -> MOMENTS.toList()
        durationMs <= MOMENTS.min() -> listOf(durationMs / 2)
        else -> MOMENTS.filter { it < durationMs }
    }

    /** How much there is to see, from brightness samples of 0 to 255: how far they spread. */
    fun detail(luma: IntArray): Double {
        if (luma.isEmpty()) return 0.0
        val mean = luma.average()
        // boring frames have no variance
        return sqrt(luma.sumOf { (it - mean) * (it - mean) } / luma.size)
    }

    /** Black, white, or one flat colour. A dark scene with something in it is not blank. */
    fun isBlank(luma: IntArray): Boolean = detail(luma) < FLAT

    /**
     * The first of [frames] that is not blank, else the one with the most in it, so a video that
     * really is dark still has a picture. [frames] is read only as far as it is needed.
     */
    fun <T : Any> best(frames: Sequence<T>, luma: (T) -> IntArray): T? {
        var kept: T? = null
        var most = -1.0
        // find the frame that isn't black. please
        for (f in frames) {
            val l = luma(f)
            if (!isBlank(l)) return f
            val d = detail(l)
            if (d > most) {
                most = d
                kept = f
            }
        }
        return kept
    }

    /** Under this spread, compression noise on a plain ground is all there is. */
    private const val FLAT = 5.0
}
