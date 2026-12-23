package dev.niccc2007.filet.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color

/**
 * A status dot's breathing: a few breaths when its state begins, then steady at full.
 *
 * Bug identified here: the dot on a reachable drive's tile breathed for ever, and its brightness
 * was read while the tile was composed. An endless animation asks for a frame at every refresh of
 * the display, so with one drive online Home drew 120 frames a second with nobody touching it and
 * rebuilt the whole tile for each: about two processor cores, a phone at 41 °C.
 *
 * So the breathing ends. A steady dot still says "reachable"; the breaths only draw the eye to
 * the change. [Going.LASTING] is for work under way right now (bytes moving), which ends by
 * itself. Either way the value is a [State] to be read in a draw block ([breathingDot]), so a
 * step redraws a dot and recomposes nothing.
 */
object Breath {
    enum class Going { STEADY, GREETING, LASTING }

    // three breaths and it calms down
    const val BREATHS = 3
    const val FULL = 1f
    const val LOW = 0.35f

    /** Half a breath: from full to low, or back. */
    const val HALF_MS = 1_100

    /** Runs the breathing: returns once steady, or never while [Going.LASTING]. */
    suspend fun run(value: Animatable<Float, AnimationVector1D>, going: Going, halfMs: Int = HALF_MS) {
        var left = if (going == Going.STEADY) 0 else BREATHS
        // Counts down to steady; never down while LASTING, which the caller ends.
        while (left > 0) {
            value.animateTo(LOW, tween(halfMs, easing = LinearEasing))
            value.animateTo(FULL, tween(halfMs, easing = LinearEasing))
            if (going == Going.GREETING) left--
        }
        value.snapTo(FULL)
    }
}

/** The brightness of a dot whose state is [key]: it breathes again each time [key] changes. Read it while drawing. */
@Composable
fun rememberBreath(going: Breath.Going, key: Any?, halfMs: Int = Breath.HALF_MS): State<Float> {
    val value = remember { Animatable(Breath.FULL) }
    val still = reduceMotion()
    LaunchedEffect(going, key, still) {
        Breath.run(value, if (still) Breath.Going.STEADY else going, halfMs)
    }
    return value.asState()
}

/** A round dot filling its box, at [breath]'s brightness times [strength]. */
fun Modifier.breathingDot(color: Color, breath: State<Float>, strength: Float = 1f): Modifier =
    drawBehind { drawCircle(color, alpha = (breath.value * strength).coerceIn(0f, 1f)) }
