package dev.niccc2007.filet.handlers

/**
 * Where a pinch or a double tap leaves the view.
 *
 * ## Why this is a file and not three lines inside a gesture callback
 *
 * The cause was not the gesture detector. `ZoomableImage` took `scale` as a **parameter** and
 * read it from inside `Modifier.pointerInput(bitmap) { … }`. That block is a coroutine which
 * restarts only when its key changes, and its key was the bitmap - so the coroutine captured
 * `scale` once, at 1f, and kept reading 1f for the life of the image. Every pinch frame then
 * computed `1f * zoom`, where `zoom` is a **per-frame ratio** of about 1.02. The result never
 * left 1.0, so the image never grew and the pinch looked dead.
 *
 * Double tap survived only because it assigns an absolute 2.5f and never reads the old value to
 * get there - but its *toggle back out* read the same stale `scale > 1.01f`, so double-tapping a
 * zoomed image zoomed it in again instead of restoring it. That half was broken too and had not
 * been noticed, which is the useful part: the visible symptom was half of the actual bug.
 *
 * So the arithmetic lives here, as a value that is transformed rather than a variable that is
 * read. A stale [ZoomView] produces a visibly wrong answer in a test; a stale capture inside a
 * pointer callback produces a viewer that quietly stops zooming, and that shipped.
 */
/**
 * How much a picture already fitted to the box must be scaled so that, turned by [degrees], it
 * fits the box again. 1 at no turn.
 *
 * A landscape photo fitted to a portrait screen fills its width and a third of its height.
 * Turned a quarter without this, it keeps the same size and stands in the middle as a thin
 * column; with it, it grows until the turned picture meets the edges, which is what turning a
 * photo on a phone is for. Worked from the turned picture's bounding box, so it is continuous
 * between quarter turns and the animation grows the picture as it turns rather than jumping
 * at the end.
 */
fun turnFit(boxW: Float, boxH: Float, imageW: Float, imageH: Float, degrees: Float): Float {
    if (boxW <= 0f || boxH <= 0f || imageW <= 0f || imageH <= 0f) return 1f
    val fit = minOf(boxW / imageW, boxH / imageH)
    val fw = imageW * fit
    val fh = imageH * fit
    val r = Math.toRadians(degrees.toDouble())
    val c = kotlin.math.abs(kotlin.math.cos(r)).toFloat()
    val s = kotlin.math.abs(kotlin.math.sin(r)).toFloat()
    return minOf(boxW / (fw * c + fh * s), boxH / (fw * s + fh * c))
}

data class ZoomView(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    /** Whether the view is doing anything - below this a pan has nothing to move. */
    val zoomed: Boolean get() = scale > FLAT

    /**
     * Apply one frame of a pinch, about the point the fingers are on.
     *
     * ## Why the focus matters, and what it looked like without one
     *
     * Bug identified here: a pinch near a corner ran away from the fingers. The scale
     * was applied about the CENTRE of the viewport whatever the fingers were doing, so the
     * picture slid out from under them - the further from the middle you pinched, the more it
     * ran away, and pinching out at a corner threw the part you were looking at off the
     * screen. Every map and every gallery anchors on the fingers, which is why this reads as
     * broken rather than as a choice.
     *
     * The offset was also never scaled. Zooming an already-panned view kept the old offset
     * unchanged, so an image panned to its edge drifted back towards the middle as it grew.
     *
     * The arithmetic, in the order the graphics layer applies it. A point `p` on the picture
     * lands at `screen = centre + (p - centre) * scale + offset`. Keeping whatever is under
     * the focus still across a scale change of `z` means
     *
     *     offset' = focus + pan - centre - (focus - centre - offset) * z
     *
     * and `z` is `next / scale` rather than the raw `zoom`, so a pinch that has run into
     * [MIN] or [MAX] stops dead instead of sliding while the scale refuses to move.
     *
     * @param zoom the **ratio for this frame**, not the total. `detectTransformGestures` reports
     *   roughly 1.0 every frame and the total is the product of them, which is exactly why this
     *   must multiply the current scale rather than a captured one.
     * @param focusX where the fingers are, in viewport coordinates.
     */
    fun pinched(
        zoom: Float,
        panX: Float,
        panY: Float,
        focusX: Float,
        focusY: Float,
        boxW: Float,
        boxH: Float,
    ): ZoomView {
        // zoom until you see atoms
        val next = (scale * zoom).coerceIn(MIN, MAX)
        val z = if (scale <= 0f) 1f else next / scale
        val cx = boxW / 2f
        val cy = boxH / 2f
        return ZoomView(
            scale = next,
            offsetX = clampPan(focusX + panX - cx - (focusX - cx - offsetX) * z, next, boxW),
            offsetY = clampPan(focusY + panY - cy - (focusY - cy - offsetY) * z, next, boxH),
        )
    }

    /** A pinch with no focus given: about the middle, which is what a two-finger gesture
     * on the centre of the screen does anyway. Kept so a caller that has no centroid - a
     * test, a keyboard shortcut - does not have to invent one. */
    fun pinched(zoom: Float, panX: Float, panY: Float, boxW: Float, boxH: Float): ZoomView =
        pinched(zoom, panX, panY, boxW / 2f, boxH / 2f, boxW, boxH)

    /** Pan with no zoom change - dragging an already-zoomed image around. */
    fun panned(panX: Float, panY: Float, boxW: Float, boxH: Float): ZoomView = ZoomView(
        scale = scale,
        offsetX = clampPan(offsetX + panX, scale, boxW),
        offsetY = clampPan(offsetY + panY, scale, boxH),
    )

    /**
     * Double tap: out if it is zoomed, in on the point touched if it is not.
     *
     * Centring on the tap is the whole value of a double tap over a button - it magnifies the
     * thing under the finger rather than the middle of the picture.
     */
    fun doubleTapped(atX: Float, atY: Float, boxW: Float, boxH: Float): ZoomView {
        // double tap again to undo your curiosity
        if (zoomed) return NONE
        val next = STEP
        return ZoomView(
            scale = next,
            offsetX = clampPan((boxW / 2f - atX) * next, next, boxW),
            offsetY = clampPan((boxH / 2f - atY) * next, next, boxH),
        )
    }

    /**
     * Where a point on the SCREEN lands on the untransformed picture.
     *
     * Needed the moment a transformed surface also has to be drawn on. The image is painted
     * through a scale about the centre plus an offset, so a finger at (x, y) is not over the
     * pixel that would be there unzoomed - and a tool that skips this paints its stroke at a
     * steadily increasing distance from the finger as the zoom goes up.
     *
     * The inverse of what the graphics layer does, in the order it does it: undo the offset, then
     * undo the scale about the centre.
     */
    fun unprojectX(screenX: Float, boxW: Float): Float {
        if (scale <= 0f) return screenX
        val centre = boxW / 2f
        return (screenX - offsetX - centre) / scale + centre
    }

    /** See [unprojectX]. */
    fun unprojectY(screenY: Float, boxH: Float): Float {
        if (scale <= 0f) return screenY
        val centre = boxH / 2f
        return (screenY - offsetY - centre) / scale + centre
    }

    companion object {
        /** Nothing applied. Also what a double tap on a zoomed view returns to. */
        val NONE = ZoomView()

        /**
         * At or below this, the view counts as unzoomed. Float equality on 1f is not safe.
         *
         * [clampPan] reads this same constant rather than carrying its own. They were two
         * different numbers - 1.01 here and 1.001 there - which meant a view could report
         * itself unzoomed while still holding pan slack, and a scale between the two behaved
         * as zoomed for panning and flat for the double-tap toggle. Caught by a test written
         * to check something else; one threshold, one place.
         */
        const val FLAT = 1.001f

        /** Past this a photo is single pixels and panning it is hopeless. */
        const val MAX = 12f

        /**
         * How far OUT the view can go, past fitting the screen.
         *
         * The floor used to be 1 - the image could never be smaller than the viewport. That is
         * fine for looking at a photograph and wrong for editing one: pushed right to the edges,
         * there is nowhere to stand to see what is being done to them, and a crop or a rotation
         * is mostly about the edges.
         *
         * A fifth of fit, which leaves a phone-sized image around 200px across - small enough to
         * see all of it with room around it, large enough to still be aiming at something.
         * [clampPan] already returns no slack below the flat threshold, so a view smaller than
         * the box simply centres itself.
         */
        const val MIN = 0.2f

        /** Where one double tap lands. Enough to read small text, not so far it is lost. */
        const val STEP = 2.5f
    }
}
