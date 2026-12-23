package dev.niccc2007.filet.playback

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color

/**
 * The drifting gradient behind the Halo face.
 *
 * ## What it is
 *
 * Three soft lights in the track's own colours, each going round its own slow ellipse at its
 * own rate, over a ground dark enough to read white text on. Because the three periods do not
 * divide into each other the pattern never visibly repeats, which is the whole difference
 * between an animated background and a looping one - a loop you can spot is a loop you start
 * waiting for.
 *
 * ## Why it is drawn rather than animated with layers
 *
 * One `drawBehind` with three radial brushes is three draw calls into the layer that is
 * already being rasterised for the screen. The obvious alternative - three blurred Boxes
 * moved with `offset` - is three more layers, three more allocations per frame, and a blur
 * render-effect each, for a picture nobody is looking at directly.
 *
 * ## It GOES when the glow is off; it only stops when the system says animations are off
 *
 * This face's drift IS the living glow, so the one switch that governs the glow everywhere
 * else governs it here - and it used to govern it only halfway. The lights froze but kept
 * painting, so turning the glow off removed the wash from every other surface and left this
 * one still glowing. Reported as a second glow answering to nothing, which is what it was.
 * Off is off: the face falls back to its own ground with the artwork on it.
 *
 * The OS animations-off setting is a different question - movement, not colour - so there
 * the lights hold still rather than going. See [rememberGlowPhases].
 *
 * ## And it answers the beat
 *
 * When the pulse is on, the three lights BLOOM on every onset - they swell outward and
 * brighten together, and the whole screen moves with the track. That is where the pulse
 * belongs. It reached only the ring around the artwork to begin with, which is a hairline on
 * a face made of this gradient, and the glow was reported as barely pulsing at all.
 * See [rememberBeatPulse].
 *
 * @param running false freezes the lights where they started.
 * @param pulse the beat, SIGNED about the track's own average, or null when the pulse is
 *   off. See [beatSwing].
 */
@Composable
fun HaloBackdrop(
    base: Color,
    ground: Color,
    running: Boolean,
    pulse: androidx.compose.runtime.State<Float>? = null,
    /** How far a beat may swing it. See `Prefs.pulseDepth`. */
    pulseDepth: Float = 1f,
    /** False paints the ground and nothing else. See the note above. */
    on: Boolean = true,
    /**
     * How bright the lights are to begin with. See `glowScale`.
     *
     * This face used to ignore it, which is the other half of why a glow-strength control
     * appeared to do nothing: on every other surface the glow is painted over something and
     * scaled, and here - the one face made entirely OF the glow - it was always full. So the
     * setting worked everywhere except the screen somebody was looking at while changing it.
     *
     * Clamped tighter than elsewhere. At the top of the range three lights at full alpha
     * over their own ground stop being lights and become a flat colour, and at the bottom
     * the face has no background at all.
     */
    strength: Float = 1f,
    modifier: Modifier = Modifier,
    /** The three lights at full strength, or null to make them from [base]. See `ArtTint.lights`. */
    tints: List<Color>? = null,
) {
    val clock = rememberGlowPhases(running)
    // Brushes per colour, not per frame. See `GlowLamps`.
    val lamps = remember(base, strength, tints) {
        GlowLamps(glowTints(tints ?: haloTints(base), strength.coerceIn(0.3f, 1.5f)))
    }
    // The flat wash with the glow off: the first light's colour, which is [base] for a cover
    // with a hue and a colourless cover's top grey otherwise.
    val flat = tints?.firstOrNull()?.copy(alpha = 1f) ?: base

    Box(
        modifier
            .fillMaxSize()
            .drawBehind {
                // Read in the draw lambda, never in the body: this face fills the screen, and
                // reading the frame up there recomposes all of it sixty times a second. See
                // the note in `livingGlow`.
                // Already signed about the track's own recent average by the time it
                // arrives here - below the resting glow between beats, above it on one. See
                // `beatSwing` for why a light that only ever grows is half a pulse, and for
                // the sign error that made this read as no glow at all.
                val swing = if (pulse == null) 0f else pulse.value * pulseDepth
                drawRect(ground)
                if (!on) {
                    // The COLOUR stays; the lights go.
                    //
                    // Returning on the ground alone was too far the other way: the face lost
                    // the track's colour entirely and came back as a plain dark rectangle.
                    // What the switch is about is the glow - three moving lights and a halo -
                    // not whether the player is tinted by what is playing. So off leaves one
                    // flat, still wash in the track's own colour, which is a background
                    // rather than a glow.
                    drawRect(flat.copy(alpha = (FLAT * strength).coerceIn(0f, 0.5f)))
                    return@drawBehind
                }
                // ONLY the positive half of the swing, and this is not a clamp for tidiness.
                //
                // Bug identified here: the background faded towards black while a track sat playing,
                // and got worse the longer it sat. `swing` is `norm - mean`, and `mean` chases `norm`
                // over a long window from a standing start of zero. `norm` spikes during a hit and
                // rests near zero between them, so its TIME average is low - about a sixth - which
                // means the resting swing starts at zero and sags to roughly -0.15 as the mean
                // converges. Fed through `1f + swing * FLARE` that put the glow BELOW its resting
                // brightness for most of every bar, sagging further over the first half-minute of the
                // track until the coloured light had dropped out and the dark ground showed through.
                //
                // The measurement is untouched - the beat is still read against the track's own
                // running average, which is D-01 and must not be undone. What changes is what the DRAW
                // does with a trough: nothing at all. Rest is the floor, a beat rises from it, and the
                // background is never dimmer than it is with the pulse switched off - which is the
                // same guarantee D-01 was written to protect, now held at the other end.
                val up = swing.coerceAtLeast(0f)
                val grow = 1f + up * BLOOM
                val lift = 1f + up * FLARE
                val m = size.minDimension
                glowBlob(lamps.brushes[0], lamps.alpha(0, lift), clock.phase(0), 0.62f, 0.34f, m * 1.25f * grow)
                glowBlob(lamps.brushes[1], lamps.alpha(1, lift), clock.phase(1), 0.38f, 0.66f, m * 1.45f * grow)
                glowBlob(lamps.brushes[2], lamps.alpha(2, lift), clock.phase(2), 0.72f, 0.78f, m * 1.1f * grow)
            },
    )
}

/**
 * How much bigger the lights get between the quietest moment and the hardest beat.
 *
 * Size is the half of this that is actually seen - a light that only brightens reads as a
 * flicker, a light that swells reads as the room answering the drum.
 */
private const val BLOOM = 0.30f

/** And how much brighter, on top of the swell. */
private const val FLARE = 1.5f

/**
 * How much of the track's colour is left on the face with the glow switched off.
 *
 * Flat and still: enough that the player is plainly coloured by what is playing, far too
 * little and far too even to read as a light.
 */
private const val FLAT = 0.16f

/** Alpha up or down, same hue. A second colour would stop the light being the track's own. */
internal fun Color.brighter(by: Float): Color =
    copy(alpha = (alpha * by).coerceIn(0f, 1f))

/**
 * Three lights from one sampled colour.
 *
 * The palette gives one hue - the track's - and three lights all in it would be a wash rather
 * than a play of light. So the other two are taken a sixth of the wheel either side, which is the
 * step that reads as "related" rather than as "clashing" or "the same": any further and it
 * stops being the colour of the thing playing, any nearer and the movement is invisible.
 *
 * Pure, and tested, because an alpha or a hue step wrong here is a background that is either
 * a grey smear or a lava lamp.
 */
fun haloTints(base: Color): List<Color> {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(base.toArgb(), hsv)
    fun at(shift: Float, sat: Float, value: Float, alpha: Float): Color {
        // spin the hue
        val h = ((hsv[0] + shift) % 360f + 360f) % 360f
        return Color(
            android.graphics.Color.HSVToColor(
                floatArrayOf(h, (hsv[1] * sat).coerceIn(0f, 1f), value.coerceIn(0f, 1f)),
            ),
        ).copy(alpha = alpha)
    }
    return listOf(
        at(0f, 1.0f, 0.62f, 0.50f),
        at(60f, 0.9f, 0.50f, 0.38f),
        at(-60f, 0.8f, 0.44f, 0.30f),
    )
}

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(),
    (red * 255).toInt(),
    (green * 255).toInt(),
    (blue * 255).toInt(),
)
