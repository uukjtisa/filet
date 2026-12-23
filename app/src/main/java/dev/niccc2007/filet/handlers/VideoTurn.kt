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
        // spin it as much as you like, it's still four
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
        // make the video fit the box without crying
        val k = minOf(boxW.toFloat() / videoW, boxH.toFloat() / videoH)
        val w = videoW * k
        val h = videoH * k
        return minOf(boxW / h, boxH / w)
    }

    // ── the picture's turn, as the Turn panel's Video section says it ──

    /** The picture's turn in words, for the tile: "Upright", "90° right", ... */
    fun pictureName(quarters: Int): String = PICTURE_NAMES[q(quarters)]

    /** The same, as the section's state: "as filmed" while it is not turned. */
    fun pictureState(quarters: Int): String = PICTURE_STATES[q(quarters)]

    private val PICTURE_NAMES = listOf("Upright", "90° right", "Upside down", "90° left")
    private val PICTURE_STATES = listOf("as filmed", "turned right", "upside down", "turned left")

    // ── the screen, as the Turn panel's Screen section turns it ──

    /**
     * Which way the screen is drawn, in quarter turns clockwise from upright: 0 upright, 1 turned
     * right (sideways, the phone's top to the right), 2 upside down, 3 turned left.
     *
     * Decision: one turn left and right, the way the picture turns, in place of the old list of
     * seven holds. A list asked which of seven words matched the way the phone was held; a turn
     * asks only which way to go from here. Turning the screen locks it, because a screen turned
     * by hand that still followed the phone would undo the turn at the next tilt.
     */
    fun screenQuarterOf(displayRotation: Int): Int = when (displayRotation) {
        // ROTATION_90 is the phone turned anticlockwise, its top to the left.
        android.view.Surface.ROTATION_90 -> 3
        android.view.Surface.ROTATION_180 -> 2
        android.view.Surface.ROTATION_270 -> 1
        else -> 0
    }

    /**
     * One step from [from] in the direction [by] (+1 right, -1 left). Upside down is passed over
     * when [upsideDown] is false.
     *
     * The panel passes true. It used to pass false on the theory that phones refuse upside down,
     * which holds only for the sensor: a phone that never turns itself upside down still honours
     * an app that asks for it (Android's window manager answers `SCREEN_ORIENTATION_REVERSE_PORTRAIT`
     * with its upside-down rotation). A phone that refuses anyway is caught by [holdRefused], so the
     * step says so instead of reading as a broken button.
     */
    fun screenTurned(from: Int, by: Int, upsideDown: Boolean): Int {
        var next = q(from + by)
        if (next == 2 && !upsideDown) next = q(next + by)
        return next
    }

    /** The orientation to ask the activity for, to hold the screen at [quarter]. */
    fun screenRequest(quarter: Int): Int = when (q(quarter)) {
        1 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        2 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        3 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    /** The quarter a held [request] keeps the screen at, or null when it is not one of the four. */
    fun screenQuarterOfRequest(request: Int?): Int? = when (request) {
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> 0
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE -> 1
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT -> 2
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE -> 3
        else -> null
    }

    /**
     * Whether the phone ignored a hold: the screen is held at [held] and, once the turn has had
     * time to land, is still drawn at [now]. Null [held] is the screen following the phone, which
     * nothing can refuse.
     */
    fun holdRefused(held: Int?, now: Int): Boolean = held != null && q(held) != q(now)

    /** The screen's way in words, for the tile. */
    fun screenName(quarter: Int): String = SCREEN_NAMES[q(quarter)]

    private val SCREEN_NAMES = listOf("Upright", "Sideways", "Upside down", "Sideways, other way")

    private fun q(n: Int) = ((n % 4) + 4) % 4
}
