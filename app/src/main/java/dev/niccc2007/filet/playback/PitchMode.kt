package dev.niccc2007.filet.playback

/**
 * What happens to the pitch when the speed changes.
 *
 * ## The fault this exists for
 *
 * Slowed playback was unintelligible below about 0.7x, and the reason is the framework's,
 * not Filet's: at pitch 1.0 Android holds the pitch with a
 * TIME-STRETCHER, which cuts the audio into grains and overlaps them. Above about 0.85x that
 * is transparent. Below it the grains start to audibly repeat - a metallic flutter on music
 * and a stutter on speech - and by 0.6x a voice is mush.
 *
 * **Filet cannot replace that stretcher.** It is inside `AudioTrack`, the knob that selects a
 * better one (`AUDIO_STRETCH_MODE_VOICE`) is not public API, and doing it properly would mean
 * decoding the audio ourselves and running our own time-stretch - a real DSP job, not a
 * setting. What Filet can do is stop walking into it.
 *
 * ## So there are three answers, and the default is the one with no artefacts at all
 *
 * [FOLLOW] lets the pitch go with the speed, the way a tape does: plain resampling, which has
 * nothing to invent and so nothing to warble. It is the default because a speed change then
 * sounds like a speed change - slower is deeper, faster is higher - which is what a speed
 * control on music is mostly reached for, and because it is the one of the three that is
 * smooth at every speed on the rail.
 *
 * [AUTO] holds the pitch while the stretcher is good at it and lets the pitch fall below
 * that, so a slowed voice is deep rather than garbled. It was the default until FOLLOW took
 * over: it is still the pick for speech, where a voice at its own pitch matters more than a
 * speed change sounding like one.
 *
 * [HOLD] exists because it can be the right answer too: a musician slowing a solo wants the
 * pitch held whatever it costs.
 *
 * A stored choice wins over the default, so changing [DEFAULT] moves only a player whose pitch
 * mode was never picked.
 */
enum class PitchMode(val id: String, val label: String, val about: String) {

    /**
     * Hold the pitch while that still sounds good; let it fall when it does not.
     *
     * The crossover is [HOLD_FLOOR]. Above it the stretcher is transparent and the pitch is
     * worth keeping; below it the stretcher is the thing you can hear, and resampling - which
     * has no artefacts at all, because there is nothing to invent - is the better trade.
     */
    AUTO(
        "auto", "Automatic",
        "Keeps the pitch until holding it would warble.",
    ),

    /** Always stretch. Right pitch at any speed, and audibly granular when slowed a long way. */
    HOLD(
        "hold", "Keep pitch",
        "Always keeps the original pitch; may warble below 0.75×.",
    ),

    /** Always resample. Smooth at any speed, and a slowed voice goes deep like a tape. */
    FOLLOW(
        "follow", "Follow speed",
        "Pitch follows the speed, like a tape.",
    );

    /**
     * The pitch to ask the decoder for at [speed].
     *
     * Pure, and the one piece of this that is worth a test: it is wrong in a way nobody
     * notices until they slow something down in a quiet room.
     */
    fun pitchFor(speed: Float): Float = when (this) {
        HOLD -> 1f
        FOLLOW -> speed
        AUTO -> if (speed >= HOLD_FLOOR) {
            // Nothing to trade above the floor: the stretcher is transparent there, so the
            // audio is not resampled at all.
            1f
        } else {
            // Below it, the two costs are SHARED instead of one of them being paid in full.
            //
            // The first version let the pitch follow outright below the floor, which traded
            // one unintelligible thing for another: at 0.5x that is an octave down, and a
            // voice an octave down is no easier to follow than a warbling one.
            //
            // What the framework actually does with `PlaybackParams(speed = S, pitch = P)`
            // is resample by P and time-stretch by S/P. P = 1 puts the whole of the slowdown
            // through the stretcher (clean pitch, warble); P = S puts the whole of it
            // through the resampler (smooth, octave down). Anything between splits it.
            //
            // `P = (S / floor) ^ SHARE` is that split, as a curve rather than a crossover:
            // it is exactly 1 at the floor, so there is no step to hear, and at 0.6x it is
            // about 0.89 - a drop of two semitones, with the stretcher left doing 0.68,
            // which it manages without falling apart. Both costs stay small where it matters
            // instead of one of them being zero and the other unbearable.
            val share = (speed / HOLD_FLOOR).coerceIn(0.001f, 1f)
            Math.pow(share.toDouble(), SHARE.toDouble()).toFloat().coerceIn(PITCH_FLOOR, 1f)
        }
    }

    companion object {
        /**
         * Where the stretcher stops being transparent.
         *
         * 0.85 by ear on the reported case and by the usual account of how sonic behaves:
         * at 0.9 it is clean, at 0.8 there is a flutter on sustained notes, at 0.6 a voice
         * is mush. Above 1.0 the stretcher is fine at any speed anybody uses, which is why
         * this is a floor and not a band.
         */
        const val HOLD_FLOOR = 0.85f

        /**
         * How much of a slowdown the RESAMPLER takes, as an exponent.
         *
         * 0 would be the old hold-everything (all warble, no pitch change); 1 would be
         * pitch-follows (no warble, full octave drop). 0.35 puts about a third of it through
         * the resampler, which at 0.6x is two semitones of pitch and a stretch of 0.68 -
         * both inside what a voice survives. Lower it and the warble comes back; raise it
         * and the voice starts sinking again.
         */
        const val SHARE = 0.35f

        /**
         * The deepest Automatic will ever go: about five semitones.
         *
         * At the very bottom of the rail the curve alone would still drop a long way, and
         * past this point a voice stops being a voice whatever the stretcher is doing. Below
         * here Automatic accepts the warble rather than keep sinking - that is the choice
         * that leaves words in it.
         */
        const val PITCH_FLOOR = 0.75f

        /** Tape-style, the one with no artefacts. See the class comment for why not [AUTO]. */
        val DEFAULT = FOLLOW

        fun of(stored: String?): PitchMode = entries.firstOrNull { it.id == stored } ?: DEFAULT
    }
}

/**
 * The speed range the slider offers, and how hard the player backs off when refused.
 *
 * Top level rather than on [dev.niccc2007.filet.playback.Playback] because its companion is
 * private and both the player and the sheet that drives it need these - and two copies of a
 * range is how a slider ends up with a position the decoder will not take.
 *
 * Wider than the 0.5-2.0 every podcast player settles on, because it was asked for - and
 * nowhere near the 0.01x to 100x that was asked for, because those are not refusals Filet is
 * making. Android resamples through `AudioTrack`, and a rate far outside a quarter to four
 * times throws rather than playing: at 100x a 48 kHz track is 4.8 MHz of samples a second
 * into a sink that runs at 48. The player starts here and walks its ceiling DOWN on the
 * first refusal, so the rail ends where the phone actually ends.
 */
const val MIN_SPEED = 0.1f
// 4x speed. are you ok
const val MAX_SPEED = 4.0f

/**
 * What a refused playback rate means: a player to open again at that rate, or the phone's true
 * ceiling. Pure, so the rule is a test.
 *
 * Bug identified here: the speed stopped short of 4x on most files, at a different place on each
 * - about 2x on one, 1.5x on another - and the slider's top end read as broken. The ceiling found
 * was not the phone's. Android sizes a player's sound buffer for the speed it has when its sound
 * opens, and a buffer sized for 1x holds too little to be read four times as fast, so a rate
 * raised after the sound is open is refused where the same rate set before it opens plays. How
 * far it gets depends on the file's sample rate and the output's latency, which is why the
 * ceiling moved from file to file and was lower over Bluetooth.
 *
 * Decision: a refused rate above the one the player opened at reopens it at the same place with
 * the rate set before the sound opens. Only a player already opened at the rate it refuses has
 * hit the phone's real limit, and only then is the ceiling searched for. The alternative, opening
 * every player sized for 4x, makes every player's sound sit later behind its buffer whether
 * anyone touches the speed or not.
 */
object SpeedRefusal {
    /** True when [refused] is faster than the rate the player was opened at, [openedAt]. */
    fun reopens(refused: Float, openedAt: Float): Boolean =
        refused > 1f && refused > openedAt + SpeedSearch.GRAIN / 2f

    /**
     * True when a player opened faster than normal is being brought back to normal speed or
     * slower, and so is opened again at the new rate.
     *
     * Bug identified here: a video taken to 4x lost its sound, and set back to 1x it stayed
     * silent until it was closed and opened again. Whatever the sound path did at 4x, the player
     * kept it, because only a refusal ever reopened the player and slowing down is never refused.
     * A player opened at the rate being returned to starts from a fresh sound path, so coming
     * back to normal always brings the sound back with it. Only the return to normal reopens: a
     * step from 4x to 3x stays in the player that has a buffer for both.
     */
    fun reopensBack(played: Float, openedAt: Float): Boolean =
        openedAt > 1f + SpeedSearch.GRAIN / 2f && played <= 1f + SpeedSearch.GRAIN / 2f
}

/**
 * The fastest rate a player takes, found by halving the gap between the fastest it has taken and
 * the slowest it has refused, to a twentieth.
 *
 * Bug identified here: a refusal used to drop the ceiling a flat half step below the refused
 * rate, so a phone that turned down 2x was held to 1.5x though it plays 1.9x. And the speed
 * rail was scaled to that ceiling, so the drop rescaled the rail under the finger mid-drag: the
 * thumb jumped and the top of the rail read 1.5x. The rail keeps one scale now (see
 * `speedFraction`), and the ceiling is this search's answer, a handful of tries.
 */
object SpeedSearch {

    /** How close the answer gets to the refused rate. */
    const val GRAIN = 0.05f

    /** The next rate to try between [taken] and [refused], or null when the gap is closed. */
    fun next(taken: Float, refused: Float): Float? {
        // this phone can't go that fast. not my fault
        if (refused - taken <= GRAIN + 0.0001f) return null
        val mid = (taken + refused) / 2f
        val down = (kotlin.math.floor(mid / GRAIN + 0.0001f) * GRAIN)
        return down.takeIf { it > taken + 0.0001f && it < refused - 0.0001f }
    }

    /** The fastest rate [tries] takes, between [taken], known good, and [refused]. */
    inline fun find(taken: Float, refused: Float, tries: (Float) -> Boolean): Float {
        var lo = taken
        var hi = refused
        // keep asking for less until it says yes
        while (true) {
            val t = next(lo, hi) ?: return lo
            if (tries(t)) lo = t else hi = t
        }
    }
}
