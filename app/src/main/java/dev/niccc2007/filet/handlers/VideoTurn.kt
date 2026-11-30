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
     * Which way the screen is held while the video plays. [FOLLOW] leaves it to the phone.
     *
     * Shown as a list of icons only, one a hold (see `iconOf` in VideoScreen): the label is what
     * a screen reader says, never drawn. Rotate, beside it, turns the picture, not the screen.
     */
    enum class Hold(val label: String, val request: Int) {
        FOLLOW("Follow the phone", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED),
        PORTRAIT("Portrait", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT),
        PORTRAIT_UPSIDE("Portrait, upside down", ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT),
        PORTRAIT_EITHER("Portrait, either way", ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT),
        LANDSCAPE("Landscape", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE),
        LANDSCAPE_TURNED("Landscape, turned over", ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE),
        LANDSCAPE_EITHER("Landscape, either way", ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);

        companion object {
            /** The hold that asks for [request], or [FOLLOW] for anything else (null included). */
            fun of(request: Int?): Hold = entries.firstOrNull { it.request == request } ?: FOLLOW
        }
    }
}
