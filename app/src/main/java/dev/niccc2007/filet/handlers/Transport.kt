package dev.niccc2007.filet.handlers

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.niccc2007.filet.playback.parts.MediaPart
import dev.niccc2007.filet.playback.parts.PartBar
import dev.niccc2007.filet.playback.parts.PartEnd
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.ui.theme.Filet
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.playback.Scrub

/**
 * The bits of a player that the audio screen and the video screen both need.
 *
 * Kept together so the scrub bar behaves identically in both. The design calls for the video one
 * specifically - "if i drag it it intuitively skips or follows my hand as if i was holding the
 * playback bar progress" - and there is no reason the music player should feel different.
 */

/**
 * What a [ScrubBar] shows besides the time: where chapters begin, and a part with a handle at each end.
 *
 * @param cuts the chapters' beginnings, in ms. The bar is parted at each.
 * @param part the part being repeated, as it stands under the finger while a handle is held.
 * @param frame the picture at a time, for the card over a held handle, or null for none.
 * @param onDrag a handle moved: the part as it is now. [onDrop] is the finger lifting.
 */
class BarMarks(
    val cuts: List<Long>,
    val part: MediaPart?,
    val frame: (Long) -> ImageBitmap? = { null },
    val onDrag: (MediaPart, PartEnd) -> Unit,
    val onDrop: (MediaPart, PartEnd) -> Unit,
)

/**
 * A playback bar you can grab anywhere.
 *
 * Two things make this different from the stock one. The touch target is [TOUCH_HEIGHT] tall
 * while the drawn bar is a few pixels, so it can be hit with a thumb; and the position is
 * absolute from the first touch rather than a delta applied to a thumb you had to catch first.
 * Put your finger halfway along and it is halfway along.
 *
 * @param onScrub fires continuously while dragging, so the time readout can follow the finger
 *   without the player being asked to seek sixty times a second.
 * @param onScrubEnd fires once, on lift, and is where the real seek happens.
 */
@Composable
fun ScrubBar(
    positionMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    bufferedFraction: Float = 0f,
    /**
     * The colour of the filled part and the knob, when the caller has one.
     *
     * The music player passes the colour it took off the artwork, so the bar belongs to the
     * track like the rest of its controls do. Null keeps the theme accent, which is what the
     * video player and everything else wants.
     */
    fill: Color? = null,
    marks: BarMarks? = null,
    onScrub: (Long) -> Unit = {},
    onScrubEnd: (Long) -> Unit,
) {
    val colors = Filet.colors
    val played = fill ?: colors.accent
    var width by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }

    // ── pull away from the bar to seek finely ──────────────────────────────────────────────
    //
    // The bar used to map its own width to the whole track and nothing else, so on a
    // four-minute song one pixel was about a second and on an hour-long one it was fifteen -
    // which makes landing on a particular moment a matter of luck rather than aim. Asked for
    // as a one-second jump.
    //
    // Done by how far the finger is from the bar rather than by a mode button: drag along it
    // for the whole track, pull down or up and the same horizontal movement covers a quarter
    // as much, pull further and it steps in whole seconds. No control to find, nothing to put
    // back afterwards, and the gesture tells you what it is doing while you are doing it.
    //
    // The arithmetic is `Scrub`, which is pure and tested - a seek that is subtly wrong is not
    // something anybody notices as a bug, they just blame their thumb.
    val pxPerDp = LocalDensity.current.density
    // Held in MILLISECONDS, not as an x. Converting back and forth through the bar's width is
    // what made a fine mode impossible: the position has to accumulate at the fine rate rather
    // than being re-derived from where the finger is.
    var scrubMs by remember { mutableStateOf<Double?>(null) }
    var pullDp by remember { mutableFloatStateOf(0f) }
    // pull down to go slow. nobody knows this exists
    val mode = Scrub.modeFor(pullDp)

    // Read live: the block is keyed on `enabled` and `durationMs`, but `onScrubEnd` closes
    // over the player state, which changes far more often than either. See
    // tools/check-deadswitch.mjs.
    val liveScrub = rememberUpdatedState(onScrub)
    val liveScrubEnd = rememberUpdatedState(onScrubEnd)
    val liveMarks = rememberUpdatedState(marks)

    // The handle in the finger's hold. While there is one, the drag moves it and the playhead stays.
    var held by remember { mutableStateOf<PartEnd?>(null) }
    // Where the finger came down. By the time a drag is one, it has gone some way past the handle it was on.
    val downX = remember { floatArrayOf(0f) }
    fun handleAt(x: Float): PartEnd? {
        val p = liveMarks.value?.part ?: return null
        if (width <= 0f || durationMs <= 0L) return null
        return PartBar.grabbed(x, p.from.toFloat() / durationMs * width, p.to.toFloat() / durationMs * width, HANDLE_REACH_DP * pxPerDp)
    }
    fun letGo(end: PartEnd) {
        held = null
        scrubMs = null
        pullDp = 0f
        liveMarks.value?.let { m -> m.part?.let { m.onDrop(it, end) } }
    }

    // What the drag is asking for: whole seconds once it is fine, so the readout stops
    // flickering through values nobody can aim at.
    fun target(): Long {
        val at = scrubMs ?: return positionMs
        return if (mode == Scrub.Mode.FINE) {
            Scrub.wholeSecond(at, durationMs) ?: at.toLong()
        } else {
            at.toLong().coerceIn(0L, durationMs.coerceAtLeast(0L))
        }
    }

    val shownFraction =
        if (dragging) seekFraction(target(), durationMs)
        else seekFraction(positionMs, durationMs)

    Box(
        modifier
            .fillMaxWidth()
            .height(TOUCH_HEIGHT)
            .onSizeChanged { width = it.width.toFloat() }
            // A part often begins at the very start, where the edge of the screen is Android's own Back.
            .then(if (marks?.part != null) Modifier.systemGestureExclusion() else Modifier)
            .pointerInput(Unit) {
                awaitEachGesture { downX[0] = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position.x }
            }
            .pointerInput(enabled, durationMs) {
                if (enabled) {
                    detectTapGestures(onTap = { at ->
                        val end = handleAt(at.x)
                        if (end != null) letGo(end) else liveScrubEnd.value(seekPosition(at.x, width, durationMs))
                    })
                }
            }
            // After the tap detector so it wins the main pass: a drag that starts as a press
            // has to become a scrub, not a tap that fires on lift somewhere else entirely.
            .pointerInput(enabled, durationMs) {
                if (enabled) {
                    detectDragGestures(
                        onDragStart = start@{ at ->
                            pullDp = 0f
                            held = handleAt(downX[0])
                            held?.let { end ->
                                val m = liveMarks.value ?: return@start
                                val p = m.part ?: return@start
                                scrubMs = (if (end == PartEnd.FROM) p.from else p.to).toDouble()
                                m.onDrag(p, end)
                                return@start
                            }
                            dragging = true
                            // Unrounded, and from where the finger landed - a drag that begins
                            // by jumping the playhead to the touch is what the bar has always
                            // done and is what makes the first movement feel connected.
                            scrubMs = Scrub.barStart(at.x, width, durationMs)
                            liveScrub.value(target())
                        },
                        onDragEnd = end@{
                            held?.let { return@end letGo(it) }
                            dragging = false
                            liveScrubEnd.value(target())
                            scrubMs = null
                            pullDp = 0f
                        },
                        onDragCancel = cancel@{
                            held?.let { return@cancel letGo(it) }
                            dragging = false
                            scrubMs = null
                            pullDp = 0f
                        },
                    ) { change, drag ->
                        change.consume()
                        // Vertical travel is the pull, and it accumulates either way: up and
                        // down both mean "finer", because which one there is room for depends
                        // on where the bar sits on the screen.
                        pullDp += drag.y / pxPerDp.coerceAtLeast(0.1f)
                        scrubMs = Scrub.barMove(
                            currentMs = scrubMs ?: Scrub.barStart(change.position.x, width, durationMs) ?: return@detectDragGestures,
                            dxPx = drag.x,
                            widthPx = width,
                            durationMs = durationMs,
                            pullDp = pullDp,
                            pxPerDp = pxPerDp,
                        )
                        held?.let { end ->
                            val m = liveMarks.value ?: return@detectDragGestures
                            val at = scrubMs ?: return@detectDragGestures
                            val p = m.part?.moved(end, at.toLong(), durationMs) ?: return@detectDragGestures
                            // Stopped by its other end, it is picked up again from where it stopped.
                            val stands = if (end == PartEnd.FROM) p.from else p.to
                            if (kotlin.math.abs(stands - at) > 1.0) scrubMs = stands.toDouble()
                            m.onDrag(p, end)
                            return@detectDragGestures
                        }
                        liveScrub.value(target())
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val cuts = remember(marks?.cuts, durationMs, width) { PartBar.cuts(marks?.cuts.orEmpty(), durationMs, width, LEAST_CHAPTER_DP * pxPerDp) }
        Canvas(Modifier.fillMaxWidth().height(TOUCH_HEIGHT)) {
            val trackHeight = (if (dragging) 6.dp else 4.dp).toPx()
            val y = size.height / 2f
            val radius = if (cuts.isEmpty()) trackHeight / 2f else 1.dp.toPx()
            val half = 1.dp.toPx()
            // The bar in one piece, or in a piece for each chapter with 2 dp between them.
            fun line(colour: Color, to: Float) {
                var from = 0f
                for (i in 0..cuts.size) {
                    val end = cuts.getOrNull(i)
                    drawRoundRectLine(colour, if (i == 0) 0f else from + half, minOf(to, if (end == null) size.width else end - half), y, trackHeight, radius)
                    from = end ?: return
                    if (from >= to) return
                }
            }
            line(colors.lineSoft, size.width)
            if (bufferedFraction > 0f) line(colors.fg3.copy(alpha = 0.35f), size.width * bufferedFraction.coerceIn(0f, 1f))
            line(if (enabled) played else colors.fg3, size.width * shownFraction)
            val part = marks?.part?.takeIf { durationMs > 0 }
            val left = if (part == null) 0f else part.from.toFloat() / durationMs * size.width
            val right = if (part == null) 0f else part.to.toFloat() / durationMs * size.width
            if (part != null) {
                val top = y - 8.dp.toPx()
                val edge = 1.5.dp.toPx()
                drawRect(played.copy(alpha = 0.3f), Offset(left, top), Size(right - left, 16.dp.toPx()))
                drawRect(played, Offset(left, top), Size(right - left, edge))
                drawRect(played, Offset(left, top + 16.dp.toPx() - edge), Size(right - left, edge))
            }
            if (enabled) {
                // The knob grows under the finger. It is feedback that the bar took the touch,
                // which a bar that only moves does not give on a fast drag.
                drawCircle(
                    played,
                    (if (dragging) 9.dp else 6.dp).toPx(),
                    Offset(size.width * shownFraction, y),
                )
            }
            if (part != null) {
                handle(played, left, y, held == PartEnd.FROM)
                handle(played, right, y, held == PartEnd.TO)
            }
        }
        val end = held
        val part = marks?.part
        if (end != null && part != null) HandleCard(part, end, durationMs, width, mode, marks.frame)
        // What the pull has bought, said while it is being bought. Without this the finer
        // mapping is indistinguishable from the bar having stopped responding - the finger
        // moves the same distance and the playhead moves a quarter as far, which reads as a
        // fault rather than as a gear.
        if (dragging && mode != Scrub.Mode.NORMAL) {
            Text(
                mode.label,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp,
                color = played,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

/** One end of a part: a post with a dark rim, so that it stands on any picture and any cover. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.handle(colour: Color, x: Float, y: Float, held: Boolean) {
    fun post(c: Color, w: Float, h: Float) = drawRoundRect(
        c, Offset(x - w / 2f, y - h / 2f), Size(w, h),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 2f, w / 2f),
    )
    val w = (if (held) 8.dp else 7.dp).toPx()
    val h = (if (held) 28.dp else 24.dp).toPx()
    val rim = 1.5.dp.toPx()
    post(HANDLE_RIM, w + rim * 2, h + rim * 2)
    post(colour, w, h)
    post(HANDLE_RIM, rim, 9.dp.toPx())
}

/** The time at a held handle to a tenth of a second, over it and clear of the finger, with the picture there when there is one. */
@Composable
private fun HandleCard(part: MediaPart, end: PartEnd, durationMs: Long, width: Float, mode: Scrub.Mode, frame: (Long) -> ImageBitmap?) {
    val colors = Filet.colors
    val ms = if (end == PartEnd.FROM) part.from else part.to
    val x = (ms.toFloat() / durationMs.coerceAtLeast(1) * width).toInt()
    val density = LocalDensity.current
    val gap = with(density) { 10.dp.roundToPx() }
    val side = with(density) { 8.dp.roundToPx() }
    // STANDARD OK: not a menu or a dialogue: the time at a held handle, which takes no touch and no focus
    Popup(
        popupPositionProvider = remember(x, gap, side) {
            object : PopupPositionProvider {
                override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset = IntOffset(
                    (anchorBounds.left + x - popupContentSize.width / 2).coerceAtMost(windowSize.width - popupContentSize.width - side).coerceAtLeast(side),
                    (anchorBounds.top - gap - popupContentSize.height).coerceAtLeast(side),
                )
            }
        },
        // Never the finger's: it is on the bar.
        properties = PopupProperties(focusable = false),
    ) {
        Column(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(colors.raised)
                .border(1.dp, colors.lineSoft, RoundedCornerShape(10.dp))
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            frame(ms)?.let {
                Image(it, "Picture at ${clockOf(ms)}", Modifier.width(138.dp).height(78.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black), contentScale = ContentScale.Crop)
                Spacer(Modifier.height(6.dp))
            }
            Text(tenthsOf(ms), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 10.dp))
            Text(
                when (mode) {
                    Scrub.Mode.NORMAL -> if (end == PartEnd.FROM) "Starts here" else "Ends here"
                    Scrub.Mode.QUARTER -> "Quarter speed"
                    Scrub.Mode.FINE -> "Fine"
                },
                fontSize = 10.sp, color = colors.fg2, modifier = Modifier.padding(top = 1.dp),
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRoundRectLine(
    colour: Color,
    fromX: Float,
    toX: Float,
    centreY: Float,
    thickness: Float,
    radius: Float,
) {
    if (toX <= fromX) return
    drawRoundRect(
        color = colour,
        topLeft = Offset(fromX, centreY - thickness / 2f),
        size = Size(toX - fromX, thickness),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
    )
}

/** Big enough to hit with a thumb while the drawn bar stays thin. */
private val TOUCH_HEIGHT = 30.dp

/** How near a touch has to be to a handle to take it rather than the bar. */
private const val HANDLE_REACH_DP = 20f

/** Two chapters nearer than this are drawn as one piece of the bar. */
private const val LEAST_CHAPTER_DP = 5f

private val HANDLE_RIM = Color.Black.copy(alpha = 0.45f)

/**
 * A transport control.
 *
 * @param filled the one primary action in the row. Exactly one button in a transport is the
 *   one you reach for without looking, and giving it a solid ground is what makes it findable.
 */
@Composable
fun TransportButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    enabled: Boolean = true,
    active: Boolean = false,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    /**
     * The colour for the filled and active states, when the caller has one to offer.
     *
     * The music player hands it the colour it took off the artwork, so the play button
     * belongs to the track rather than to the theme. Null keeps the theme accent, which is
     * what every other transport in the app wants and what the player falls back to when
     * the artwork has no colour worth taking.
     */
    fill: Color? = null,
    onFill: Color? = null,
    /** What a hold opens, on the one button that has more to offer than its tap. */
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    val ground = fill ?: colors.accent
    val tint = when {
        !enabled -> colors.fg3.copy(alpha = 0.35f)
        filled -> onFill ?: androidx.compose.material3.MaterialTheme.colorScheme.onPrimary
        active -> ground
        else -> androidx.compose.material3.MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(
                when {
                    filled -> ground
                    // A lit mode gets a wash of its own colour rather than only a tint, so
                    // shuffle and repeat read as on at a glance instead of on inspection.
                    active -> ground.copy(alpha = 0.15f)
                    else -> Color.Transparent
                },
            )
            .tapOrHold(enabled, REPEAT_HOLD, onHold, onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(size * 0.46f))
    }
}
