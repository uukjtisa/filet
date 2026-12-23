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
        // fade in like a gentleman
        val t = ((elapsedMs - HOLD_MS).toFloat() / RAMP_MS).coerceIn(0f, 1f)
        return sin(t * PI / 2.0).toFloat()
    }

    /** How long the equaliser's input gain takes to come up when the phone's volume goes down. */
    const val GLIDE_MS = 200L

    /** How long it takes to go down when the volume goes up: the cut comes in before it is needed. */
    const val CUT_IN_MS = 40L

    /** How often it moves during the glide: about one of the dynamics effect's blocks. */
    const val GLIDE_STEP_MS = 20L

    /** How long a glide from [fromDb] to [toDb] takes: quick down, slow up. */
    fun glideMs(fromDb: Float, toDb: Float): Long = if (toDb < fromDb) CUT_IN_MS else GLIDE_MS

    /**
     * The input gain [elapsedMs] into a glide from [fromDb] to [toDb]: a straight line in dB,
     * which is how a level change sounds even, reaching [toDb] at [glideMs].
     *
     * The cut follows the phone's volume (`SoundMaths.headroomCutDb`), and set in one step it was a
     * jump inside one block of the equaliser, heard as a small knock on a volume key. A volume step
     * moves the cut by at most half the step, about 1.5 dB on a speaker; easing off over 200 ms in
     * tenths, that is under 0.2 dB a block.
     *
     * A cut coming in is quick, two blocks. The cut is planned for one volume step above the one
     * in use, so one press up is covered before any glide begins; two presses inside a slow glide
     * would put the volume a step past a cut still on its way, a peak up to 0.75 dB over full scale
     * for a tenth of a second. Coming in is a drop in level, not a jump past it, and two blocks
     * of the equaliser's overlapping windows still blend it.
     */
    fun glide(fromDb: Float, toDb: Float, elapsedMs: Long): Float {
        val t = (elapsedMs.toFloat() / glideMs(fromDb, toDb)).coerceIn(0f, 1f)
        return fromDb + (toDb - fromDb) * t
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
            // a staircase pretending to be a slope
            delay(STEP_MS)
        }
    }
}
