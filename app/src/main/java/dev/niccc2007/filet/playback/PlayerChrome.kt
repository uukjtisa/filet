package dev.niccc2007.filet.playback

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The light the artwork casts on the player, and the colour it lends the controls.
 *
 * ## Why the background is the artwork and not a gradient somebody chose
 *
 * A fixed gradient is the wrong colour for every track but one. The artwork, blurred, is the
 * right colour for all of them by construction - it IS the colour of the thing playing - and
 * it costs one more draw of a bitmap that is already decoded. Every music app does this and
 * that is the reason.
 *
 * ## Why it is three layers
 *
 * One blurred copy of a dark track is a dark rectangle and produces no colour at all, which
 * is exactly what the first attempt looked like. So: a wide copy with its saturation pushed
 * hard, so what colour exists survives the blur; a second tighter copy behind the artwork
 * for a hot spot; and a veil that starts late and arrives gently, whose only job is to put
 * ground under the text at the bottom. The brief after seeing it on the phone was **spread,
 * not stronger** - so the reach is wide and the opacity is low.
 */
@Composable
fun AmbientBackdrop(
    art: Bitmap?,
    modifier: Modifier = Modifier,
    /**
     * How much of its usual strength is drawn. Under 1 for a light cover with no colour, so a
     * white sleeve on the dark player is moonlight rather than a bright player. See
     * `CoverShade.backdropShare`.
     */
    share: Float = 1f,
) {
    if (art == null) return
    // Both remembered. Built in the body they were new objects on every recomposition, and a
    // new colour filter on an `Image` re-records its layer - which, under a blur, means the
    // blur is run again over the whole screen for an identical picture.
    val image = remember(art) { art.asImageBitmap() }
    // Saturation is applied with a colour matrix rather than by generating a second bitmap.
    // The blur radius does the spreading; the matrix does the colour.
    val lift = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(SATURATION) })
    }
    Box(modifier.fillMaxSize()) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            colorFilter = lift,
            alpha = WIDE_ALPHA * share,
            modifier = Modifier
                .fillMaxSize()
                // Scaled past the edges BEFORE the blur, so the blur has image to work with
                // at the borders instead of fading into nothing.
                .scale(WIDE_SCALE)
                .blur(WIDE_BLUR),
        )
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            colorFilter = lift,
            alpha = HOT_ALPHA * share,
            modifier = Modifier
                .fillMaxSize()
                .scale(HOT_SCALE)
                .blur(HOT_BLUR)
                // Faded out towards the bottom so the hot spot sits behind the artwork and
                // does not fight the text.
                // The gradient is built once per size, not once per draw. See `GlowLamps`.
                .drawWithCache {
                    val fade = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.55f to Color.Transparent,
                        1f to Color.Black,
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(fade, blendMode = androidx.compose.ui.graphics.BlendMode.DstOut)
                    }
                },
        )
    }
}

/**
 * The veil: ground under the text, and nothing else.
 *
 * Starts at [VEIL_START] rather than at the top, because a veil that begins immediately dims
 * the colour in the same breath as making it - which is what the pass that turned every dial
 * up was actually fighting.
 */
@Composable
fun AmbientVeil(
    ground: Color,
    modifier: Modifier = Modifier,
    /**
     * The beat, SIGNED, or null when nothing is driving it.
     *
     * ## Why the VEIL and not the lights
     *
     * On these two faces the subject is the artwork and the veil is what is standing in front
     * of it. Brightening the lights on a beat moves the frame around the picture; thinning the
     * veil moves the picture, and a hit that makes the thing you are looking at punch forward
     * reads as far harder than the same hit spent on its surroundings. It is also free: the
     * gradient is already being drawn every frame, so this is one multiply on two stops.
     */
    pulse: androidx.compose.runtime.State<Float>? = null,
    /** How far a beat may thin it. See `Prefs.pulseDepth`. */
    pulseDepth: Float = 1f,
) {
    Box(
        // The gradient is built once per size and colour, and the beat is the draw's alpha.
        // It was a new brush on every frame the beat moved: every stop is multiplied by the
        // same `lift`, so drawing the unlifted gradient at alpha `lift` is the same picture.
        modifier.fillMaxSize().drawWithCache {
            val veil = Brush.verticalGradient(
                0.00f to Color.Transparent,
                VEIL_START to Color.Transparent,
                0.76f to ground.copy(alpha = 0.38f),
                1.00f to ground.copy(alpha = 0.88f),
            )
            onDrawWithContent {
                // READ HERE, in the draw lambda. See `livingGlow` for what reading a beat in a
                // composable's body costs: this one fills the screen.
                val swing = if (pulse == null) 0f else pulse.value * pulseDepth
                // Clamped above zero on the thin side only. A veil that gets THICKER in the
                // gaps would dim the artwork most of the time, which is the same sign error
                // that made the glow disappear - see `beatSwing`.
                val lift = (1f - swing.coerceAtLeast(0f) * VEIL_PART).coerceIn(VEIL_FLOOR, 1f)
                drawRect(veil, alpha = lift)
            }
        },
    )
}

/**
 * How much of the veil a full-strength beat takes away, and the least that is left.
 *
 * Two thirds at most, because the veil is not decoration - it is what the title and the
 * transport are legible against, and a beat that makes the controls unreadable for two hundred
 * milliseconds is a worse trade than a beat nobody notices.
 */
private const val VEIL_PART = 0.34f
// dark enough to read, light enough to show off
private const val VEIL_FLOOR = 0.62f

/**
 * The artwork's colour, sampled off the main thread, with the theme accent as the answer
 * whenever the artwork has none to give.
 *
 * Cost model: triggered by a new bitmap, i.e. once per track per surface - the strip and the
 * player each run it once, the notification once more through its own per-bitmap cache
 * (`PlaybackService.sampled`). Each run is one scale to 24x24 and a pass over 576 pixels on
 * `Dispatchers.Default`, allocating the scaled bitmap and a 576-int array. Never per frame and
 * never per position tick.
 */
@Composable
fun rememberArtPalette(art: Bitmap?, fallback: Color, onFallback: Color): ArtTint {
    // The side it stands on: a colourless cover's controls are the far end of the scale from it.
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val result by produceState(ArtPalette.NONE, art) {
        value = if (art == null) {
            ArtPalette.NONE
        } else {
            withContext(Dispatchers.Default) {
                // A 24x24 is plenty: this is looking for the dominant hue, not for detail,
                // and it keeps the whole pass to a few hundred microseconds.
                val small = runCatching { Bitmap.createScaledBitmap(art, 24, 24, true) }.getOrNull()
                if (small == null) {
                    ArtPalette.NONE
                } else {
                    val px = IntArray(24 * 24)
                    small.getPixels(px, 0, 24, 0, 0, 24, 24)
                    if (small !== art) small.recycle()
                    ArtPalette.of(IntArray(px.size) { px[it] and 0xFFFFFF })
                }
            }
        }
    }
    val r = result
    return when {
        r.usable -> ArtTint(
            coverColour(r.colour), coverColour(r.onColour),
            fromArt = true, reading = r, dark = dark,
        )
        // A cover with no hue keeps its own neutral: the side's own ink for the controls, its
        // ground for what is drawn on them. Bug identified here: it took the theme's accent, a
        // colour that is nowhere in a black, grey or white cover. See CoverShade.
        r.neutral -> ArtTint(scheme.onBackground, scheme.background, fromArt = true, reading = r, dark = dark)
        else -> ArtTint(fallback, onFallback, fromArt = false, reading = r, dark = dark)
    }
}

/**
 * A colour worked out from a cover (0xRRGGBB), opaque: the track's hue, a colourless cover's grey,
 * or a word's ink moved until it reads over them. Not a palette colour, so not a role; this is the
 * one place such a number becomes a Color.
 */
// STANDARD OK: a colour computed from the playing cover, never typed in
fun coverColour(rgb: Int): Color = Color(0xFF000000.toInt() or (rgb and 0xFFFFFF))

/**
 * What [rememberArtPalette] found: the colour, what to draw on it, and whether it is the
 * artwork's or the fallback. Destructures as the pair it used to be.
 *
 * @param reading what the cover read as: its hue, or its tone and gradient when it has none.
 * @param dark whether it was taken for a dark ground.
 */
data class ArtTint(
    val colour: Color,
    val onColour: Color,
    val fromArt: Boolean,
    val reading: ArtPalette.Result = ArtPalette.NONE,
    val dark: Boolean = true,
) {
    /**
     * A colourless cover's three lights at full strength, or null for a cover with a hue, whose
     * lights are made from [colour] (`haloTints`).
     */
    fun lights(halo: Boolean): List<Color>? =
        if (!reading.neutral) null
        else CoverShade.lights(reading, dark, halo).map { coverColour(it.rgb).copy(alpha = it.alpha) }

    /** The one colour a band is washed in: a colourless cover's top light, or [colour]. */
    val wash: Color
        get() = lights(halo = false)?.first()?.copy(alpha = 1f) ?: colour
}

/**
 * How far a title has to travel, and the clock that moves it.
 *
 * Returns 0 when the title fits, which is the signal to draw it plainly: a marquee that runs
 * on a title that fits is motion for its own sake, and the fade that comes with it would clip
 * the first letter of a name that was never in trouble.
 */
@Composable
fun rememberMarquee(overflowPx: Float, running: Boolean = true): State<Float> {
    // Cost model: an infinite transition is a frame-rate clock - one frame requested per
    // display refresh, and with it a redraw of the offscreen layer the fade needs. Trigger: the
    // title overflowing AND [running] AND the Activity on screen. Otherwise no transition exists
    // and the title sits at its start. Allocates nothing per frame; the travel is a derived
    // state read in the title's graphicsLayer.
    val onScreen = rememberOnScreen()
    if (overflowPx <= 2f || !running || !onScreen) return remember { mutableFloatStateOf(0f) }
    // ENDLESS: only a title too long for its line, while its player is on screen and running
    val clock = rememberInfiniteTransition(label = "marquee")
    val t = clock.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            // Holds at each end before turning round. A marquee that reverses the instant it
            // arrives is unreadable at exactly the moment the end of the name is visible,
            // which is the only reason it is moving.
            animation = keyframes {
                durationMillis = CYCLE_MS
                0f at 0 using LinearEasing
                0f at CYCLE_MS / 10 using LinearEasing
                1f at CYCLE_MS / 2 using LinearEasing
                1f at CYCLE_MS * 6 / 10 using LinearEasing
                0f at CYCLE_MS
            },
            repeatMode = RepeatMode.Restart,
        ),
        label = "marquee",
    )
    // Derived rather than computed here, so the frame value is read by whoever draws with it
    // instead of by whoever composed it. See the note on `MarqueeTitle`'s graphicsLayer.
    return remember(overflowPx, t) { derivedStateOf { -overflowPx * t.value } }
}

/**
 * The two-sided fade a running marquee is drawn behind.
 *
 * **`CompositingStrategy.Offscreen` is not optional here.** A `DstIn` blend inside
 * `drawWithContent` composites against whatever the canvas already holds, and without an
 * offscreen layer that canvas is the whole screen - so instead of masking the text it
 * punched two black rectangles into the background at either end of the title. Exactly the
 * same trap as the About card's sheen, which was drawn with `SrcAtop` and produced a
 * rectangle for the same reason.
 *
 * The layer makes the content its own destination, so the gradient masks the text and
 * nothing else.
 */
fun Modifier.marqueeFade(running: Boolean): Modifier =
    if (!running) this
    else this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            // Built once per size rather than on every draw of the layer.
            val mask = Brush.horizontalGradient(
                0.00f to Color.Transparent,
                0.07f to Color.Black,
                0.93f to Color.Black,
                1.00f to Color.Transparent,
            )
            onDrawWithContent {
                drawContent()
                drawRect(mask, blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
            }
        }

/*
 * Spread, not intensity - and the numbers that worked in the browser were wrong here.
 *
 * The mock's values were tuned against a CSS blur over an HTML background. Compose's blur is
 * a render effect on a layer and `ContentScale.Crop` under a 1.9x scale magnifies the frame,
 * so the same alpha lands far hotter: on the phone it read as a wall of colour where the mock
 * read as a lit room. Saturation and both alphas come down, the blur radii and the scales go
 * up. The brief has not changed - the colour should reach the edges and stay faint.
 */
private const val SATURATION = 2.2f
private const val WIDE_ALPHA = 0.34f
private const val HOT_ALPHA = 0.17f
private const val WIDE_SCALE = 2.4f
private const val HOT_SCALE = 1.8f
private val WIDE_BLUR = 150.dp
private val HOT_BLUR = 110.dp

/** The colour is allowed to travel this far down before the veil begins. */
private const val VEIL_START = 0.46f

/** One full out-and-back. Slow enough to read, quick enough not to feel stuck. */
private const val CYCLE_MS = 14_000
