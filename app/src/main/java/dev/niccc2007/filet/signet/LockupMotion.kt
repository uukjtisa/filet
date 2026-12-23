package dev.niccc2007.filet.signet

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Filet in one-handed mode's band: the opening's icon and name, arriving on the opening's own
 * timeline, then idling slowly and answering a touch. Pure, so the timings are tested rather than
 * watched; [BandLockup] draws a moment of it and decides nothing.
 *
 * Every time is in ms from the moment it names: the arrival from the start of the arrival, the
 * idle from [SETTLED_AT], a touch from the touch.
 *
 * Decision: the arrival is [IntroMotion]'s, not a second one. The band shows the same mark the
 * opening does, and a second timeline for it would drift from the first the next time either was
 * tuned. Only what the opening never needed (the idle and the touches) is defined here.
 */
internal object LockupMotion {

    /** The arrival is over once the opening's light has crossed the name. */
    const val SETTLED_AT = IntroMotion.SHEEN_FROM + IntroMotion.SHEEN + 80f

    // ── idle ──

    /** The icon floats up and back over this long. */
    const val FLOAT_MS = 6000f
    const val FLOAT_DP = 2.4f

    /** The icon's front breathes (a slight squash) over this long. */
    const val BREATHE_MS = 7000f
    const val BREATHE_DEPTH = 0.1f

    /** A light crosses the name every [SHEEN_EVERY], the first [SHEEN_FIRST] after settling. */
    const val SHEEN_EVERY = 9000f
    // let it shine every now and then
    const val SHEEN_FIRST = 4000f

    /** The letters wave every [WAVE_EVERY], one after another [WAVE_STEP] apart. */
    const val WAVE_EVERY = 13000f
    const val WAVE_FIRST = 6000f
    const val WAVE_STEP = 90f
    const val WAVE_UP = 260f
    const val WAVE_DP = 3.5f

    /**
     * It idles this long, then settles over [CALM_MS] and rests until a touch or the band opening
     * again. Bug identified here: it idled for as long as the band was open, and a mark that moves
     * costs a frame at every refresh of the display, on a page that may sit open for an hour.
     *
     * The length is not free: by then the second light has crossed the name and the second wave
     * has landed, so only the float and the breath are still moving and need settling.
     */
    const val IDLE_MS = 20_000f
    const val CALM_MS = 1_600f

    // ── touches ──

    /** A tap on the icon: its front opens and three files hop out and back. */
    const val OPEN_MS = 950f
    const val FRONT_OPEN = 0.55f
    // the logo hops. i was bored
    const val HOP_MS = 900f
    val HOP_FROM = floatArrayOf(60f, 140f, 220f)

    /** How high a file hops and how far it turns, in the icon's 108-unit canvas. */
    const val HOP_UNITS = 34f
    val HOP_TURN = floatArrayOf(-8f, -8f, -8f)

    /** A tap on a letter: it jumps and its outline is traced again. */
    const val POKE_MS = 820f
    const val POKE_DP = 11.8f
    const val POKE_TURN = -6f
    const val POKE_RETRACE_FROM = 120f

    /** A hold on the name plays the arrival again. */
    const val HOLD_MS = 600L

    /** A drag on the icon tugs it, stiffer the further it goes, and a spring takes it home. */
    const val TUG_DP = 33f
    const val TUG_FALLOFF_DP = 70.6f
    const val TUG_TURN_PER_DP = 0.51f
    const val SPRING_STIFFNESS = 170f
    const val SPRING_DAMPING = 12f

    /** The spring's damping as Compose states it, for a mass of one. */
    val SPRING_RATIO: Float = (SPRING_DAMPING / (2.0 * kotlin.math.sqrt(SPRING_STIFFNESS.toDouble()))).toFloat()

    // ── where the icon opens ──

    /**
     * Where the icon is cut into back and front, as a share of its 108-unit canvas. The default
     * icon's back ends at 47.6 and its front begins at 53.2 (both after the drawable's own 0.8
     * scale about the middle), so the cut falls in the gap between them and the files come out
     * between the two. Any other design opens at the same line, from its middle.
     */
    const val SPLIT = 50.4f / 108f

    /** The line the front squashes toward: the default icon's front's foot. */
    const val FRONT_BASE = 79.6f / 108f

    /** The files at rest, in the icon's natural 108-unit coordinates (before its 0.8 scale). */
    val PAPERS: Array<FloatArray> = arrayOf(
        floatArrayOf(34f, 30f, 22f, 28f),
        floatArrayOf(50f, 28f, 22f, 28f),
        floatArrayOf(42f, 26f, 22f, 28f),
    )
    const val PAPER_CORNER = 3f

    fun settled(t: Float): Boolean = t >= SETTLED_AT

    /** How far up the icon has floated, 0..1 of [FLOAT_DP]. */
    fun float(idle: Float): Float = wave01(idle, FLOAT_MS) * calm(idle)

    /** The front's height share while idle: 1 at rest, down to 1 - [BREATHE_DEPTH]. */
    fun breathe(idle: Float): Float = 1f - BREATHE_DEPTH * wave01(idle, BREATHE_MS) * calm(idle)

    /** How much of the float and the breath is left: all of it while idling, none at rest. */
    private fun calm(idle: Float): Float = 1f - IntroMotion.phase(idle, IDLE_MS, CALM_MS, IntroMotion.Fade)

    /** Whether everything has come to rest, so nothing needs drawing until a touch. */
    fun resting(idle: Float): Boolean = idle >= IDLE_MS + CALM_MS

    /** Where the idle light across the name is, 0..1; 0 and 1 draw nothing. */
    fun sheen(idle: Float): Float {
        val k = idle - SHEEN_FIRST
        if (k < 0f || idle >= IDLE_MS) return 0f
        return IntroMotion.phase(k % SHEEN_EVERY, 0f, IntroMotion.SHEEN, IntroMotion.Fade).let { if (it >= 1f) 0f else it }
    }

    /** How far letter [i] has jumped in the idle wave, 0..1 of [WAVE_DP] (more than 1 at the overshoot). */
    fun wave(idle: Float, i: Int): Float {
        val k = idle - WAVE_FIRST - i * WAVE_STEP
        if (k < 0f || idle >= IDLE_MS) return 0f
        val local = k % WAVE_EVERY
        return when {
            local < WAVE_UP -> IntroMotion.Pop.transform(local / WAVE_UP)
            local < 2 * WAVE_UP -> 1f - IntroMotion.Pop.transform((local - WAVE_UP) / WAVE_UP)
            else -> 0f
        }
    }

    /** The front's height share [since] ms into an opening; 1 once it is over. */
    fun open(since: Float): Float {
        val p = since / OPEN_MS
        return when {
            p <= 0f || p >= 1f -> 1f
            p < 0.25f -> 1f - (1f - FRONT_OPEN) * IntroMotion.Pop.transform(p / 0.25f)
            p < 0.70f -> FRONT_OPEN
            else -> FRONT_OPEN + (1f - FRONT_OPEN) * IntroMotion.Pop.transform((p - 0.70f) / 0.30f)
        }
    }

    /** Whether an opening [since] ms ago is still going: the idle breathing waits for it. */
    fun opening(since: Float): Boolean = since in 0f..OPEN_MS

    /** File [i] at [since] ms into an opening. Hidden before its hop and after it. */
    fun hop(since: Float, i: Int): Hop {
        val p = (since - HOP_FROM[i]) / HOP_MS
        if (p < 0f || p >= 1f) return Hop.HIDDEN
        return when {
            p < 0.35f -> IntroMotion.Pop.transform(p / 0.35f).let { Hop(it, HOP_TURN[i] * it, 1f) }
            p < 0.70f -> (1f - IntroMotion.Pop.transform((p - 0.35f) / 0.35f)).let { Hop(it, HOP_TURN[i] * it, 1f) }
            else -> Hop(0f, 0f, 1f - IntroMotion.Pop.transform((p - 0.70f) / 0.30f).coerceIn(0f, 1f))
        }
    }

    /** A file's moment: [lift] 0..1 of [HOP_UNITS] (past 1 at the overshoot), turned [turn] degrees. */
    data class Hop(val lift: Float, val turn: Float, val alpha: Float) {
        companion object {
            val HIDDEN = Hop(0f, 0f, 0f)
        }
    }

    /** A poked letter [since] ms after the tap: how far up (dp, up is positive) and turned. */
    fun poke(since: Float): Poke {
        val p = since / POKE_MS
        if (p <= 0f || p >= 1f) return Poke.REST
        return when {
            p < 0.30f -> IntroMotion.Pop.transform(p / 0.30f).let { Poke(POKE_DP * it, POKE_TURN * it) }
            p < 0.60f -> IntroMotion.Pop.transform((p - 0.30f) / 0.30f).let {
                Poke(POKE_DP + (-1.2f - POKE_DP) * it, POKE_TURN * (1f - it))
            }
            else -> Poke(-1.2f * (1f - IntroMotion.Pop.transform((p - 0.60f) / 0.40f)), 0f)
        }
    }

    data class Poke(val liftDp: Float, val turn: Float) {
        companion object {
            val REST = Poke(0f, 0f)
        }
    }

    /** How much of a poked letter's outline is traced again; null once the poke is over. */
    fun retrace(since: Float): Float? =
        if (since < 0f || since >= POKE_MS) null
        else IntroMotion.phase(since, POKE_RETRACE_FROM, IntroMotion.LETTER_TRACE, IntroMotion.Draw)

    /**
     * Where a finger [dxDp], [dyDp] from where it went down holds the icon: toward the finger,
     * but never past [TUG_DP], and the further it goes the less it gives.
     */
    fun tug(dxDp: Float, dyDp: Float): Pair<Float, Float> {
        val r = hypot(dxDp, dyDp)
        if (r == 0f) return 0f to 0f
        val reach = TUG_DP * (1f - exp(-r / TUG_FALLOFF_DP))
        return dxDp / r * reach to dyDp / r * reach
    }

    /** The icon's turn while tugged, in degrees, from how far across it is held. */
    fun tugTurn(xDp: Float): Float = xDp * TUG_TURN_PER_DP

    /** 0 at the start and end of each [period], 1 half-way, eased in and out. */
    private fun wave01(t: Float, period: Float): Float = ((1.0 - cos(2.0 * PI * (t % period) / period)) / 2.0).toFloat()
}
