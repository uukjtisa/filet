package dev.niccc2007.filet.playback

import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * The volume over a player's first moments, while its effects are made again under it.
 *
 * ## Why a new player starts silent
 *
 * Every new player on a session has its effects closed and made again just after its first
 * start, because some phones drop an effect made before that start without a word (`SoundLink`).
 * Bug identified here: that remake ran with the track already audible. For the few milliseconds
 * between closing the old effects and making the new ones the sound went out unprocessed, with
 * no equaliser, boost or limiter, and the new limiter then started from rest. With effects on,
 * that was a short spike at the start of every song, on Next and at a song's end alike, and at
 * the start of every video.
 *
 * So the player starts at a volume of zero, the effects are remade while nothing is heard, and
 * the volume comes up after [HOLD_MS] over [RAMP_MS]. The hold gives the new effects (a limiter
 * in particular) a moment on silence before any sound reaches them. The rise is a quarter sine,
 * equal-power, so it reads as the song starting rather than as a fade. Under 0.1 s in all: a
 * song's first beat is not softened enough to hear, and a click is gone.
 *
 * The remake is kept, not dropped. Keeping the effects across tracks would also remove the
 * spike, and on the phones that drop them it would leave the sound flat with nothing to say so.
 */
internal object SoundFade {

    /** Silent this long after the start, while the remade effects settle. */
    const val HOLD_MS = 25L

    /** Then up to the full volume over this long. */
    const val RAMP_MS = 70L

    /** How often the volume is moved during the rise. */
    const val STEP_MS = 10L

    /** The share of the full volume at [elapsedMs] after the start: 0 through the hold, then up to 1. */
    fun level(elapsedMs: Long): Float {
        if (elapsedMs <= HOLD_MS) return 0f
        val t = ((elapsedMs - HOLD_MS).toFloat() / RAMP_MS).coerceIn(0f, 1f)
        return sin(t * PI / 2.0).toFloat()
    }

    /**
     * Runs the rise, telling [apply] each share until it reaches 1. [apply] multiplies the share
     * into whatever else sets the volume (the level, a duck, a side), so the fade never replaces
     * those. Cancelled with its caller; whoever cancels it puts the share back to 1.
     */
    suspend fun rise(apply: (Float) -> Unit) {
        val start = SystemClock.uptimeMillis()
        while (true) {
            val share = level(SystemClock.uptimeMillis() - start)
            apply(share)
            if (share >= 1f) return
            delay(STEP_MS)
        }
    }
}
