package dev.niccc2007.filet.signet

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing

/**
 * The opening's timeline, and how each app icon design arrives.
 *
 * Pure, so the promise that matters can be tested rather than watched: every design ends
 * assembled, whatever its motion did on the way, and nothing is still moving when the curtain
 * lifts. The drawing is in [LaunchIntro]; it reads a [Frame] and draws it, and decides nothing.
 *
 * Decision: one motion per design, chosen from what the design is. The default fades in and does
 * nothing else; the lit one bursts with light; a tile turns over; a ribbon is pulled across; a
 * picture develops; a letter fills like ink; a fan spreads and closes; a page lands. The picker's
 * designs and this table are held to each other by IntroMotionTest, so a design added to the
 * picker without a motion fails the build rather than falling back unnoticed.
 */
internal object IntroMotion {

    val Rise: Easing = CubicBezierEasing(0.16f, 0.84f, 0.28f, 1f)
    val Pop: Easing = CubicBezierEasing(0.2f, 0.85f, 0.3f, 1.15f)
    val Draw: Easing = CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f)
    val Fade: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
    val Curtain: Easing = CubicBezierEasing(0.6f, 0f, 0.25f, 1f)

    /** By when the icon has arrived, whichever design it is. */
    const val ICON_MS = 1200f

    /**
     * The name under the icon, letter by letter: each letter's outline is traced as it rises into
     * place, the next one starts before it is finished, each fills as its own trace closes, and
     * one light passes across the whole word once it is solid.
     *
     * Decision: letters overlap rather than queue. One pen tracing the word end to end spent the
     * whole second on whichever letter had the longest outline, and read as a progress bar; a
     * hand writing a word has the next letter under way before the last stroke lands.
     */
    const val NAME = "Filet"
    const val WORD_FROM = 650f
    const val LETTER_STAGGER = 140f
    const val LETTER_TRACE = 620f

    /** A letter starts filling this long before its outline closes. */
    const val LETTER_FILL_LEAD = 120f
    const val LETTER_FILL = 300f

    /** The light across the finished word. */
    const val SHEEN_FROM = 1700f
    const val SHEEN = 420f

    /** The curtain lifts once everything has landed; the opening is over when it is up. */
    const val CURTAIN_FROM = 2150f
    const val CURTAIN = 420f
    const val SEQUENCE_MS = CURTAIN_FROM + CURTAIN

    /** A tap ends it this quickly: a short fade, so the app arrives rather than snaps in. */
    const val SKIP_MS = 180f

    /**
     * The ceiling, independent of the timeline and of the clock: at [FAILSAFE_MS] the opening is
     * skipped (it fades, as a tap would), and at [HARD_FAILSAFE_MS] it is gone whatever the frame
     * loop is doing. If the frame loop never runs, the second is what lets the person into the app.
     *
     * Bug identified here: the ceiling used to remove the opening outright, so a start slow
     * enough to reach it ended in a cut rather than a fade.
     */
    const val FAILSAFE_MS = 5000L
    // six seconds. then the app opens no matter what
    const val HARD_FAILSAFE_MS = 6000L

    /**
     * The most one frame may move the timeline. Bug identified here: the timeline was wall time
     * since the first frame, and the first frames are drawn while the whole app composes under
     * the opening, so a start that stalled for most of a second came back with the icon already
     * arrived and the name already filled - no animation, a jump. A stall now pauses the opening
     * instead of skipping it; the failsafe still bounds how long it can last.
     */
    const val MAX_STEP_MS = 34f

    /** The timeline after a frame [dtMs] after the last one. */
    fun step(clock: Float, dtMs: Float): Float = clock + dtMs.coerceIn(0f, MAX_STEP_MS)

    /** 0..1 across [dur] from [delay], eased. Clamped either side, so the ends are exact. */
    fun phase(t: Float, delay: Float, dur: Float, easing: Easing = Draw): Float {
        val raw = ((t - delay) / dur).coerceIn(0f, 1f)
        return if (raw == 0f || raw == 1f) raw else easing.transform(raw)
    }

    private fun letterFrom(i: Int): Float = WORD_FROM + i * LETTER_STAGGER

    /** How much of letter [i]'s outline is drawn. */
    fun letterTrace(t: Float, i: Int): Float = phase(t, letterFrom(i), LETTER_TRACE, Draw)

    /** How far letter [i] has risen into place: 0 still low, 1 settled. */
    fun letterRise(t: Float, i: Int): Float = phase(t, letterFrom(i), LETTER_TRACE, Rise)

    /** How solid letter [i] is. */
    fun letterFill(t: Float, i: Int): Float = phase(t, letterFrom(i) + LETTER_TRACE - LETTER_FILL_LEAD, LETTER_FILL, Fade)

    /** Where the light across the word is, 0 to 1; nothing is drawn at either end. */
    fun sheen(t: Float): Float = phase(t, SHEEN_FROM, SHEEN, Fade)

    /** How much of the whole name is traced: its last letter's outline. */
    fun trace(t: Float): Float = letterTrace(t, NAME.length - 1)

    /** How solid the whole name is: its last letter. */
    fun fill(t: Float): Float = letterFill(t, NAME.length - 1)

    /** How far the curtain is up: 0 while the opening is whole, 1 once the app shows through. */
    fun curtain(t: Float, skippedAt: Float?): Float {
        val natural = phase(t, CURTAIN_FROM, CURTAIN, Curtain)
        val skip = if (skippedAt == null) 0f else phase(t, skippedAt, SKIP_MS, Fade)
        return maxOf(natural, skip)
    }

    /** Whether the opening has finished: run to its end, or skipped and faded. */
    fun over(t: Float, skippedAt: Float?): Boolean =
        t >= SEQUENCE_MS || (skippedAt != null && t >= skippedAt + SKIP_MS)

    /**
     * Whether a launch opens with it: once per process, only from the launcher, only with the
     * setting on, and never when the phone's animations are off.
     */
    fun shouldPlay(played: Boolean, launcher: Boolean, enabled: Boolean, animationsOff: Boolean): Boolean =
        !played && launcher && enabled && !animationsOff

    /** Every design the picker offers, with its motion. */
    val MOTIONS: Map<String, (Float) -> Frame> = mapOf(
        "legacy" to ::fadeIn,
        "r4tile" to ::turnOver,
        "r5tuck" to ::pullAcross,
        "r4pics" to ::develop,
        "r4lit" to ::burst,
        "f" to ::inkRise,
        "fan" to ::spread,
        "page" to ::land,
    )

    /** The icon at [t] ms. A design with no motion of its own fades in, as the default does. */
    fun frame(design: String, t: Float): Frame = (MOTIONS[design] ?: ::fadeIn)(t)

    // ── the motions ──

    /** The default: it appears. Nothing else, on purpose; it is the quiet choice. */
    private fun fadeIn(t: Float): Frame {
        val a = phase(t, 100f, 650f, Fade)
        return Frame(alpha = a, scale = 1f - 0.03f * (1f - a))
    }

    /** Tile: turns over like a tile flipped face up. */
    private fun turnOver(t: Float): Frame {
        val p = phase(t, 80f, 820f, Pop)
        return Frame(alpha = phase(t, 80f, 180f, Fade), rotationY = 90f * (1f - p))
    }

    /** Ribbon: pulled across from the left, behind a slanted edge. */
    private fun pullAcross(t: Float): Frame {
        val p = phase(t, 60f, 880f, Rise)
        return Frame(alpha = phase(t, 60f, 240f, Fade), reveal = p, revealFrom = Side.LEFT, dx = -0.05f * (1f - p))
    }

    /** Picture: develops, from a pale grey print to full colour. */
    private fun develop(t: Float): Frame {
        val settle = phase(t, 0f, 1100f, Rise)
        return Frame(
            alpha = phase(t, 0f, 320f, Fade),
            scale = 1f + 0.04f * (1f - settle),
            saturation = phase(t, 220f, 950f, Fade),
            wash = 0.7f * (1f - phase(t, 120f, 900f, Fade)),
        )
    }

    /** Lit: bursts with light, and keeps a glow. */
    private fun burst(t: Float): Frame {
        val pop = phase(t, 140f, 680f, Pop)
        val flare = phase(t, 140f, 300f, Fade) - phase(t, 440f, 700f, Fade)
        return Frame(
            alpha = phase(t, 140f, 200f, Fade),
            scale = 1f - 0.45f * (1f - pop),
            burst = phase(t, 140f, 900f, Rise),
            halo = LIT_GLOW + 0.4f * flare,
        )
    }

    /** Letter: fills from the bottom up, like ink drawn into the shape. */
    private fun inkRise(t: Float): Frame {
        val p = phase(t, 80f, 920f, Draw)
        return Frame(alpha = phase(t, 80f, 200f, Fade), reveal = p, revealFrom = Side.BOTTOM, dy = 0.04f * (1f - p))
    }

    /** Fan: two copies spread out of it and fold away as it settles. */
    private fun spread(t: Float): Frame {
        val open = phase(t, 150f, 900f, Rise)
        val shown = phase(t, 60f, 240f, Fade)
        return Frame(
            alpha = shown,
            scale = 1f - 0.1f * (1f - phase(t, 60f, 800f, Pop)),
            spread = open,
            ghosts = 0.45f * shown * (1f - open),
        )
    }

    /** Page: drops into place with a slight turn, and its shadow meets it. */
    private fun land(t: Float): Frame {
        val p = phase(t, 60f, 820f, Pop)
        return Frame(
            alpha = phase(t, 60f, 240f, Fade),
            dy = -0.3f * (1f - p),
            rotationZ = -9f * (1f - p),
            shadow = phase(t, 60f, 820f, Rise) * (1f - phase(t, 900f, 300f, Fade)),
        )
    }

    /** What the lit design keeps once it has arrived. */
    const val LIT_GLOW = 0.22f
}

/** Which side a revealed design is uncovered from. */
internal enum class Side { NONE, LEFT, BOTTOM }

/**
 * The icon at one moment. The defaults are the icon assembled and at rest.
 *
 * @param dx sideways, as a share of the art's width. [dy] likewise, down.
 * @param reveal how much of the art is uncovered, from [revealFrom].
 * @param saturation 0 is grey, 1 is the icon's own colour.
 * @param wash white laid over the art, 0..1.
 * @param burst the ring of light, 0 not started, 1 spent.
 * @param halo the glow behind the art.
 * @param spread how far the fan's copies have turned out, 0..1; [ghosts] how visible they are.
 * @param shadow the landing shadow under the art.
 */
internal data class Frame(
    val alpha: Float = 1f,
    val scale: Float = 1f,
    val rotationZ: Float = 0f,
    val rotationY: Float = 0f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val reveal: Float = 1f,
    val revealFrom: Side = Side.NONE,
    val saturation: Float = 1f,
    val wash: Float = 0f,
    val burst: Float = 0f,
    val halo: Float = 0f,
    val spread: Float = 0f,
    val ghosts: Float = 0f,
    val shadow: Float = 0f,
) {
    /** The art itself at rest: where it is, how big, whole, and in its own colour. */
    val assembled: Boolean
        get() = alpha == 1f && scale == 1f && rotationZ == 0f && rotationY == 0f && dx == 0f && dy == 0f &&
            reveal == 1f && saturation == 1f && wash == 0f && ghosts == 0f
}
