package dev.niccc2007.filet.playback

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How the player is lit by a cover with no colour, and which ink its words take over it.
 *
 * ## A colourless cover keeps its own neutral
 *
 * A black sleeve, a grey photograph or a white sleeve has no hue to borrow ([ArtPalette.Result.neutral]).
 * The player used to take the theme's accent for such a cover, so a black sleeve was lit in blue,
 * a colour that is nowhere in it. Now:
 * - its three lights are greys stepped by the cover's own gradient, top to bottom ([lights]);
 * - its controls are monochrome, the far end of the scale from the ground (`rememberArtPalette`);
 * - a black sleeve takes the ground deeper than the theme's ([ground]);
 * - a white one is drawn dimmer behind the player ([backdropShare]), so a song never turns a dark
 *   player bright.
 *
 * ## A glow on a dark ground is light
 *
 * Black lights on a dark ground are no lights at all, and a beat that flares them is a flare
 * nobody sees. So on the dark side every grey light is brighter than the ground, a silver haze
 * even for a black sleeve, and on the light side (the strip, on a light theme) a graphite one a
 * little darker than the ground. A beat brightens or deepens them, which reads on every cover.
 *
 * ## Every word is checked where it sits
 *
 * What is behind a word changes with its height: the blurred cover, the light nearest it, and the
 * veil that thickens towards the foot. [behind] models that, at rest and at a beat's peak, and
 * [inks] moves each word lighter or darker in its own hue ([ArtPalette.readableOn]) until it clears
 * its ratio against all of them. The title clears 4.5:1 and every other word 3:1.
 *
 * Pure, and tested. The numbers are the drawn ones: the lamps' heights are `LivingGlow`'s and
 * `HaloBackdrop`'s, the backdrop's share is `AmbientBackdrop`'s two copies, the veil's stops are
 * `AmbientVeil`'s.
 */
internal object CoverShade {

    /** Below this tone a colourless cover is a black sleeve, and the ground goes deeper. */
    const val BLACK_TONE = 0.22

    /** How far a black sleeve takes the ground towards black. */
    const val DEEPEN = 0.55

    /** Above this tone a colourless cover's blurred copy is drawn dimmer... */
    const val DIM_FROM = 0.5

    /** ...to this share of its tone: a white sleeve at 0.93 shows at about half. */
    const val DIM_TO = 0.45

    /** How much of the blurred cover shows: `AmbientBackdrop`'s 0.34 copy over its 0.17 one. */
    const val BACKDROP = 0.452

    /** A beat's peak against the rest: the flare (1.5x) times the bloom's area (1.3 squared). */
    const val PEAK = 2.5f

    /** How much a light covers the word at its own height. */
    const val REACH = 0.55

    /** How far a beat's peak thins the veil: `AmbientVeil`'s 1 - 0.34. */
    const val VEIL_THIN = 0.66

    /** What the title must clear. Every other word clears [ArtPalette.WORD_RATIO]. */
    const val TITLE_RATIO = 4.5

    /** How much heavier the strip's wash is than its strength, near the thumbnail. */
    const val STRIP_WASH = 1.4f

    /** The lights' heights, top to bottom, as a share of the screen: `LivingGlow`'s lamps. */
    private val LAMP_Y = floatArrayOf(0.26f, 0.44f, 0.72f)

    /** And `HaloBackdrop`'s, larger and lower. */
    private val HALO_Y = floatArrayOf(0.34f, 0.66f, 0.78f)

    /** The three lights' alphas at full strength, as `haloTints` draws a hue's. */
    private val LIGHT_ALPHA = floatArrayOf(0.50f, 0.38f, 0.30f)

    /** One light: its colour (0xRRGGBB) and the alpha it is drawn at. */
    data class Light(val rgb: Int, val alpha: Float)

    /**
     * The player's ground for [cover]: the theme's, or deeper for a black sleeve, so the sleeve's
     * black becomes the ground itself. The player is on the dark side in every theme.
     */
    fun ground(theme: Int, cover: ArtPalette.Result): Int =
        if (cover.neutral && cover.tone < BLACK_TONE) mix(theme, 0x000000, DEEPEN) else theme

    /** How much of the blurred cover's usual strength is drawn: less for a light colourless cover. */
    fun backdropShare(cover: ArtPalette.Result): Float =
        if (cover.neutral && cover.tone > DIM_FROM) (DIM_TO / cover.tone).toFloat() else 1f

    /**
     * A colourless cover's three lights at full strength, top to bottom.
     *
     * Each takes the lightness of its third of the cover, so a light sky over a dark harbour is a
     * bright top and a dim foot. On a dark ground all three sit above the ground, on Halo a step
     * dimmer because they are its whole background; on a light ground they sit below it.
     */
    fun lights(cover: ArtPalette.Result, dark: Boolean, halo: Boolean): List<Light> {
        val bands = cover.bands.ifEmpty { listOf(cover.tone, cover.tone, cover.tone) }
        return List(3) { i ->
            val b = bands.getOrElse(i) { cover.tone }.coerceIn(0.0, 1.0)
            val l = when {
                !dark -> 0.22 + 0.30 * b
                halo -> 0.30 + 0.40 * b
                else -> 0.36 + 0.42 * b
            }
            Light(grey(l), LIGHT_ALPHA[i])
        }
    }

    /**
     * What a face draws behind its words.
     *
     * @param backdrop how much of the blurred cover shows: [BACKDROP] times [backdropShare], 0 on Halo.
     * @param lights the three lights as drawn, their alphas already at the face's strength.
     * @param halo Halo's lamp places and no veil.
     * @param beat false when nothing beats: the peak is then the rest.
     */
    class Scene(
        val ground: Int,
        val mean: Int,
        val backdrop: Double,
        val lights: List<Light>,
        val halo: Boolean,
        val beat: Boolean,
    )

    /** What is behind a word at height [y] (0 top, 1 bottom), at rest or at a beat's [peak]. */
    fun behind(scene: Scene, y: Float, peak: Boolean): Int {
        var g = mix(scene.ground, scene.mean, scene.backdrop)
        val at = if (scene.halo) HALO_Y else LAMP_Y
        val w = DoubleArray(3) { 1.0 / (0.08 + abs(at[it] - y)) }
        val sum = w.sum()
        for (i in 0 until min(3, scene.lights.size)) {
            val light = scene.lights[i]
            val a = min(1f, light.alpha * if (peak) PEAK else 1f)
            g = mix(g, light.rgb, a * REACH * w[i] / sum)
        }
        if (scene.halo) return g
        val veil = when {
            y < 0.46f -> 0.0
            y < 0.76f -> (y - 0.46) / 0.30 * 0.38
            else -> 0.38 + (y - 0.76) / 0.24 * 0.50
        } * if (peak) VEIL_THIN else 1.0
        return mix(g, scene.ground, veil.coerceIn(0.0, 1.0))
    }

    /** The words' colours for one block, each 0xRRGGBB. */
    data class Inks(val title: Int, val sub: Int, val quiet: Int, val eyebrow: Int)

    /**
     * The block between heights [top] and [bottom]: each base colour moved until it reads at the
     * block's top, middle and foot, at rest and at a beat's peak.
     */
    fun inks(scene: Scene, top: Float, bottom: Float, title: Int, sub: Int, quiet: Int, eyebrow: Int): Inks {
        val grounds = buildList {
            for (y in listOf(top, (top + bottom) / 2f, bottom)) {
                add(behind(scene, y, peak = false))
                if (scene.beat) add(behind(scene, y, peak = true))
            }
        }
        return Inks(
            title = readable(title, grounds, TITLE_RATIO),
            sub = readable(sub, grounds, ArtPalette.WORD_RATIO),
            quiet = readable(quiet, grounds, ArtPalette.WORD_RATIO),
            eyebrow = readable(eyebrow, grounds, ArtPalette.WORD_RATIO),
        )
    }

    /** The strip's ground under its words: its own, washed by its first light. */
    fun stripGround(ground: Int, light: Int, strength: Float): Int =
        mix(ground, light, min(1f, strength * STRIP_WASH).toDouble())

    /**
     * [base] made to clear [ratio] on every one of [grounds]. Twice round, because a move for
     * one ground can undo another; on one side of the scale the second round changes nothing.
     */
    fun readable(base: Int, grounds: List<Int>, ratio: Double): Int {
        var c = base
        repeat(2) { for (g in grounds) c = ArtPalette.readableOn(c, g, ratio) }
        return c
    }

    /**
     * A word on the misted strip: the theme's own ink taken further towards its own end of the
     * scale (lighter on the dark theme, darker on the light one) until it clears [ratio] on
     * [ground], and that end itself, white or black, with [StripInk.halo] under it when even the
     * end does not clear it.
     *
     * Bug identified here: [ArtPalette.readableOn] moves a word towards whichever end the ground
     * is further from, so a bright cover colour washed over the strip (a light green) turned the
     * dark theme's near-white title into a dark grey sunk into the wash. A light word on a bright
     * wash reads as bright white standing over it; the halo is what keeps it legible there.
     *
     * [lighter] is the theme's side ([lightWords] of its main ink), never the word's own. Bug
     * identified here: the end was once chosen by [base]'s own luminance, and the dark theme's
     * quiet grey (`fg3`, below the middle of the scale) was pushed to black, so the strip's second
     * line went dark on the dark theme while the title beside it went white.
     */
    fun stripInk(base: Int, ground: Int, ratio: Double, lighter: Boolean): StripInk {
        if (ArtPalette.contrast(base, ground) >= ratio) return StripInk(base, halo = false)
        val end = if (lighter) 0xFFFFFF else 0x000000
        var f = 0.0
        var c = base
        // keep going until you can actually read it
        while (f < 1.0 && ArtPalette.contrast(c, ground) < ratio) {
            f = min(1.0, f + 0.05)
            c = mix(base, end, f)
        }
        return StripInk(c, halo = ArtPalette.contrast(c, ground) < ratio)
    }

    /** Whether a theme whose main ink is [themeInk] (0xRRGGBB) writes light words: the dark theme. */
    fun lightWords(themeInk: Int): Boolean = ArtPalette.luminance(themeInk) >= MID_LUMINANCE

    /** A strip word's colour, 0xRRGGBB, and whether it needs a soft shadow to stand off its ground. */
    data class StripInk(val rgb: Int, val halo: Boolean)

    /** The luminance at which black and white contrast equally: above it a colour is a light one. */
    private const val MID_LUMINANCE = 0.179

    /** Black or white, whichever reads better on [ground]. */
    fun blackOrWhite(ground: Int): Int =
        if (ArtPalette.contrast(0x000000, ground) >= ArtPalette.contrast(0xFFFFFF, ground)) 0x12110F else 0xFFFFFF

    fun mix(a: Int, b: Int, f: Double): Int {
        fun ch(x: Int, y: Int) = (x + (y - x) * f).roundToInt().coerceIn(0, 255)
        return (ch(a shr 16 and 0xFF, b shr 16 and 0xFF) shl 16) or
            (ch(a shr 8 and 0xFF, b shr 8 and 0xFF) shl 8) or
            ch(a and 0xFF, b and 0xFF)
    }

    private fun grey(l: Double): Int {
        // light goes in, byte comes out
        val v = (l.coerceIn(0.0, 1.0) * 255).roundToInt()
        return (v shl 16) or (v shl 8) or v
    }
}
