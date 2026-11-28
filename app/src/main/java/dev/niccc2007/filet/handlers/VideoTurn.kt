package dev.niccc2007.filet.handlers

import android.content.pm.ActivityInfo

/**
 * Turning and mirroring the video picture, and which way the screen is held while it plays.
 *
 * ## The picture
 *
 * Rotate turns the picture a quarter turn at a time, for a clip filmed sideways; Mirror flips it
 * left to right, for a front-camera clip. Both are for this viewing only and never saved with the
 * video. A `SurfaceView` can be scaled but not turned or flipped (Android positions its surface by
 * the view's bounds, which have no rotation and no negative scale), so the first turn or flip
 * reopens the video on a `TextureView` at the same moment: see `VideoEngine.Output`.
 *
 * A picture fitted to a tall screen and then turned a quarter would stick out past the sides, so a
 * turned picture is scaled to fit the screen again. A mirror is applied as the viewer sees it: the
 * layer scales before it turns, so after a quarter turn the flip has to go on the other axis.
 */
internal object VideoTurn {

    /** What to apply to the picture's layer. */
    data class Layer(val degrees: Float, val scaleX: Float, val scaleY: Float)

    /**
     * @param boxW the picture view's width, in pixels; [boxH] its height.
     * @param videoW the video's width; [videoH] its height. 0 when not known yet.
     * @param quarters quarter turns clockwise, any count.
     */
    fun layer(boxW: Int, boxH: Int, videoW: Int, videoH: Int, quarters: Int, mirrored: Boolean): Layer {
        val q = ((quarters % 4) + 4) % 4
        val fit = if (q % 2 == 1) sidewaysFit(boxW, boxH, videoW, videoH) else 1f
        val flipX = if (mirrored && q % 2 == 0) -1f else 1f
        val flipY = if (mirrored && q % 2 == 1) -1f else 1f
        return Layer(q * 90f, fit * flipX, fit * flipY)
    }

    /**
     * How much a picture fitted into the box must be scaled once turned a quarter, to fit again:
     * it is drawn fitted (letterboxed) inside the box, so its turned size is its fitted height
     * across and its fitted width down.
     */
    fun sidewaysFit(boxW: Int, boxH: Int, videoW: Int, videoH: Int): Float {
        if (boxW <= 0 || boxH <= 0 || videoW <= 0 || videoH <= 0) return 1f
        val k = minOf(boxW.toFloat() / videoW, boxH.toFloat() / videoH)
        val w = videoW * k
        val h = videoH * k
        return minOf(boxW / h, boxH / w)
    }

    /**
     * The four ways a screen can be held, in the order one Rotate press after another goes
     * through them.
     *
     * Decision: Rotate turns the screen, not the picture inside it. A picture turned inside a
     * screen that stays put shrinks to a strip (a landscape clip turned upright on a landscape
     * screen is a third of its size), and a list of seven ways to hold the screen was a menu to
     * read for what a turn of the phone does. One press turns the screen a quarter and holds it
     * there; a long press gives it back to the phone.
     */
    val RING = listOf(
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
    )

    /**
     * How the screen is held now, from the display's rotation (`Surface.ROTATION_*`, 0 to 3) and
     * whether the device stands upright unrotated (a phone) or lies wide (most tablets).
     */
    fun heldNow(rotation: Int, naturalPortrait: Boolean): Int {
        val r = ((rotation % 4) + 4) % 4
        return if (naturalPortrait) RING[r]
        else when (r) {
            0 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            1 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        }
    }

    /** One Rotate press on from [held] (a [RING] value, or anything else for "the phone decides"). */
    fun next(held: Int?, rotation: Int, naturalPortrait: Boolean): Int {
        val from = held?.takeIf { it in RING } ?: heldNow(rotation, naturalPortrait)
        return RING[(RING.indexOf(from) + 1) % RING.size]
    }

    /** What the button says for [held]: how the screen is held, and how to give it back. */
    fun label(held: Int?): String = when (held) {
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> "Held upright"
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> "Held sideways"
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT -> "Held upside down"
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE -> "Held sideways, the other way"
        else -> "Rotate the screen"
    }
}
