package dev.niccc2007.filet.storage

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FileThumb
import dev.niccc2007.filet.browser.NameElide
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.KindInks
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One item of Disk map's pull-down: a row of the folder on screen, or one of By type's kinds,
 * extensions or files. Every item is its own segment and its own box; nothing is lumped together.
 *
 * Only what the boxes are laid out from. Whether an item is selected or in the basket is a mark over
 * it ([DrawerMarks]), never part of it: a pick must not lay the boxes out again.
 */
@Immutable
data class DrawerItem(
    val key: String,
    val name: String,
    val bytes: Long,
    val kind: SizeKind,
    /** Drawn as a file: its kind a step darker, light words, its picture when it has one. */
    val file: Boolean,
    /** What a tap opens and a hold selects; null for By type's kinds and extensions. */
    val node: VNode? = null,
    /** A folder's kinds as shares of it, largest first, for the foot strip of its box. */
    val mix: List<Pair<SizeKind, Float>>? = null,
    /** By type's levels draw a kind at another depth; null is the kind's own (or a file's) ink. */
    val shade: Float? = null,
) {
    /** A picture or a video, which shows its own picture in a box big enough for one. */
    val pictured: Boolean get() = file && node != null && (kind == SizeKind.PICTURES || kind == SizeKind.VIDEOS)
}

/**
 * The marks over the boxes and the named bar: the selection's ring and the basket's hatch.
 *
 * Bug identified here: the selection and the basket were copied into every [DrawerItem], so each
 * pick made a new list of items, and the boxes squarified and measured every label again from it.
 * In a folder of thousands that was the lag of a pick, and the ring arrived late or seemed not to
 * arrive. The marks are read when the boxes are drawn; a pick only draws them again.
 */
@Immutable
class DrawerMarks(private val selected: Set<VPath>, private val basket: Set<String>) {
    fun picked(item: DrawerItem): Boolean = item.node?.path?.let { it in selected } == true

    fun inBasket(item: DrawerItem): Boolean = item.key in basket

    val none: Boolean get() = selected.isEmpty() && basket.isEmpty()

    companion object {
        val NONE = DrawerMarks(emptySet(), emptySet())

        /** The keys of [items] in the basket: put there themselves, or inside a folder that was. */
        fun basketed(items: List<DrawerItem>, basket: List<BasketItem>): Set<String> {
            if (basket.isEmpty()) return emptySet()
            val exact = basket.mapTo(HashSet()) { it.path }
            val folders = basket.filter { it.isDir }.map { it.path }
            return items.mapNotNullTo(HashSet()) { i ->
                val p = i.node?.path ?: return@mapNotNullTo null
                i.key.takeIf { p in exact || folders.any { it.contains(p) } }
            }
        }
    }
}

/** What the boxes and the named bar hand back: the same taps and holds a file row has. */
interface BoxPress {
    /** A tap on [item], the finger at [at] in root coordinates. */
    fun tap(item: DrawerItem, at: Offset)

    /** The path of the folder box a drag is over, drawn lit; null when none. */
    val hot: String? get() = null

    /**
     * Where the boxes are on screen ([rect], root pixels) and the item under a root point, so the
     * area can take drops; both null when the boxes are gone.
     */
    fun area(rect: Rect?, find: ((Offset) -> DrawerItem?)?) {}

    /** A long press fired on [item], the finger at [at] in root coordinates. */
    fun holdStart(item: DrawerItem, at: Offset)
    fun holdMove(delta: Offset, slop: Float)
    fun holdEnd(slop: Float)
    fun holdCancel()
}

/** The way out the grip names: up a folder in the list, back a level in By type. */
data class DrawerWay(val label: String, val go: () -> Unit)

/**
 * The pull-down's height and whether a drag is holding it on full view. Heights are in dp: 0 is
 * folded (the named bar), up to [DrawerStops]' full view. One per pane, so it outlives a folder.
 */
@Stable
class DrawerState {
    val height = Animatable(0f)

    /** A drag has caught on full view and holds it until pulled back under [DrawerStops.LET_GO]. */
    var caught by mutableStateOf(false)
        internal set

    /**
     * A finger is moving the grip. While it is, nothing else moves the drawer and the boxes keep
     * the layout they had when it went down: the finger is the only thing the drawer follows.
     */
    var dragging by mutableStateOf(false)
        internal set

    /** Full view's height for the room the pane has now; set by the drawer as it is laid out. */
    var full by mutableFloatStateOf(0f)
        internal set

    // Bug identified here: these read the height straight, so everything that asked them in
    // composition (the pane's list and head, the grip) composed again on every frame of a pull. A
    // folder of thousands made the pull itself lag. Derived, a reader composes again only when the
    // answer changes.
    private val foldedNow = derivedStateOf { !caught && height.value <= DrawerStops.FOLDED_DP }
    private val fullNow = derivedStateOf { caught || (full > 0f && height.value >= full - 0.5f) }

    val folded: Boolean get() = foldedNow.value

    /** Showing full view: settled on it, or held there by a drag. The list and its head step aside. */
    val fullView: Boolean get() = fullNow.value

    /** Where the drawer is going: a running snap's end, else where it is. */
    internal val heading: Float get() = if (height.isRunning) height.targetValue else height.value

    suspend fun snapTo(target: Float, instant: Boolean) {
        caught = false
        if (instant) height.snapTo(target) else height.animateTo(target, tween(DrawerStops.snapMillis(target - height.value), easing = OUT_CUBIC))
    }

    internal suspend fun glideToFull(instant: Boolean) {
        if (instant) height.snapTo(full) else height.animateTo(full, tween(DrawerStops.CATCH_MILLIS, easing = OUT_CUBIC))
    }

    companion object {
        /** The mock's snap: 1 - (1 - t)^3. */
        val OUT_CUBIC = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)

        /**
         * Where the drawer goes when full view's room changes from [was] to [now] dp, the drawer at
         * (or snapping to) [at]: onto the new full view when it was on the old one, else null and
         * it stays.
         *
         * Bug identified here: full view is a height, and the room changes under it (the selection
         * pill takes its room as a pick starts and gives it back as the selection ends; the Dock
         * hides). A drawer left at the old height dropped out of full view when the room grew, so
         * ending a selection showed the list again.
         */
        fun followFull(at: Float, was: Float, now: Float): Float? =
            if (was > 0f && now > 0f && now != was && at >= was - 0.5f) now else null
    }
}

/**
 * A box's room, in dp, at full view's size or at the size it is drawn. Pure, so the boxes that may
 * ever show words or a picture are known before anything is measured.
 */
internal object BoxRoom {
    const val NAME_H = 15f
    const val SIZE_H = 30f
    const val THUMB_W = 46f
    const val THUMB_H = 40f
    const val PLAY_W = 60f
    const val PLAY_H = 50f
    const val BOX_ROOM = 12f
    const val THUMB_ROOM = 16f

    /** The width a box [w] wide gives its words: less its padding, and less the edge of a picture. */
    fun room(w: Float, pictured: Boolean): Float = w - if (pictured && w >= THUMB_W) THUMB_ROOM else BOX_ROOM

    /**
     * Whether a box [w] by [h] at full view can ever show a name. A pull only makes a box shorter
     * than at full view, so a box that fails here is never measured.
     *
     * Bug identified here: every box's name was fitted and measured, thousands in DCIM/Camera, on
     * the main thread, for boxes a few dp across that could never show a letter.
     */
    fun named(w: Float, h: Float, pictured: Boolean): Boolean = h >= NAME_H && room(w, pictured) >= NameElide.MIN_PX

    /** Whether a picture or video's box [w] by [h] shows its picture rather than its kind's colour. */
    fun picture(pictured: Boolean, w: Float, h: Float): Boolean = pictured && w >= THUMB_W && h >= THUMB_H
}

/**
 * The boxes of one list of items, laid out once at full view's size ([width] by [reference] dp) off
 * the main thread, and scaled to the drawer's size where they are drawn, so a pull stretches them
 * and never reshuffles them ([MapBoxes.stretched]). Every part comes from one [items] list, so the
 * boxes on screen always match the items they are drawn from while the next layout is worked out.
 */
internal class BoxPlan(
    val items: List<DrawerItem>,
    val boxes: List<MapBox>,
    val width: Float,
    val reference: Float,
    val total: Long,
    /** Positions in [boxes] that may show a picture, and that may show a name. */
    val pictures: IntArray,
    val named: IntArray,
) {
    /** The item under a point [x], [y] of an area [areaW] by [areaH] the plan is drawn in, or null. */
    fun at(x: Float, y: Float, areaW: Float, areaH: Float): DrawerItem? {
        if (areaW <= 0f || areaH <= 0f) return null
        val bx = x / areaW * width
        val by = y / areaH * reference
        val b = boxes.lastOrNull { bx >= it.x && bx <= it.x + it.w && by >= it.y && by <= it.y + it.h } ?: return null
        return items.getOrNull(b.index)
    }

    companion object {
        fun of(items: List<DrawerItem>, width: Float, reference: Float): BoxPlan {
            val sizes = items.map { it.bytes.coerceAtLeast(0) }
            val boxes = MapBoxes.squarify(sizes, width, reference)
            val pictures = boxes.indices.filter { n -> boxes[n].let { BoxRoom.picture(items[it.index].pictured, it.w, it.h) } }
            val named = boxes.indices.filter { n -> boxes[n].let { BoxRoom.named(it.w, it.h, items[it.index].pictured) } }
            return BoxPlan(items, boxes, width, reference, sizes.sum().coerceAtLeast(1), pictures.toIntArray(), named.toIntArray())
        }
    }
}

private const val GRIP_DP = 30f

/** While the map reads, the boxes are laid out again at most this often. */
private const val PLAN_EVERY_MS = 400L
private const val BAR_DP = 26f
private const val SEG_ROOM = 11f

/** The ▶ disc sits a little above the middle, clear of the name under it. */
private const val PLAY_BIAS = -0.16f

private val NAME_STYLE = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 12.6.sp)
private val SIZE_STYLE = TextStyle(fontSize = 10.sp, lineHeight = 12.sp)
private val PLAY_STYLE = TextStyle(fontSize = 9.sp)

/**
 * Disk map's pull-down, the same one over the folder list and over By type (approved mock, round
 * 17): folded, a named bar of the items; pulled, the items as boxes, every one its own; held near
 * the bottom, full view. Then the grip row with its worded buttons.
 *
 * A pull is read in layout and draw only: the drawer's composition never reads its height, so a
 * drag lays out and draws the boxes again and composes nothing.
 *
 * @param marks the selection and the basket, drawn over the boxes and the named bar.
 * @param region the room from the drawer's top to the pane's foot, in dp, which full view fills
 *   down to [reserve] (the docked basket, or the selection pill's room).
 * @param legend the kinds present, under the boxes: the list has it, By type names its kinds itself.
 * @param way the grip's way out; [wayAlways] shows it folded and half too (By type), else only in
 *   full view (the list's "Up to").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiskDrawer(
    items: List<DrawerItem>,
    marks: DrawerMarks,
    state: DrawerState,
    region: Float,
    reserve: Float,
    legend: Boolean,
    way: DrawerWay?,
    wayAlways: Boolean,
    press: BoxPress,
    instant: Boolean,
    /**
     * The selection bar's height from the pane's foot, its gaps included, while picks run (dp); 0
     * otherwise. The bar covers the docked basket, the grip row and the legend; only what it needs
     * beyond those comes off the boxes ([DrawerStops.squeeze]), and a plain band takes that, so no
     * box is under the bar and the boxes are not laid out again for it (D-192).
     */
    barFoot: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    var legendDp by remember { mutableFloatStateOf(22f) }
    var widthDp by remember { mutableFloatStateOf(0f) }
    val shownLegend = if (legend) legendDp else 0f
    val liveSqueeze = rememberUpdatedState(DrawerStops.squeeze(barFoot, reserve, GRIP_DP, shownLegend))
    val full = max(DrawerStops.HALF_MAX_DP, region - GRIP_DP - shownLegend - reserve)
    SideEffect {
        val was = state.full
        if (was != full) {
            state.full = full
            // Not under a finger. Bug identified here: while the map was still reading, the strip,
            // the walk line and the legend changed height as they filled, full view's room moved
            // with them, and this snapped the drawer to the new room between the drag's own frames,
            // so the drawer shook while held. The drag reads the room live; the release settles it.
            if (!state.dragging) DrawerState.followFull(state.heading, was, full)?.let { to -> scope.launch { state.height.snapTo(to) } }
        }
    }
    // Laid out off the main thread, even while folded, so the boxes are ready when pulled. Until a
    // new plan lands the last one is drawn, scaled to the new room.
    //
    // Bug identified here: while the map was still reading, every new reading laid the boxes out
    // again, so they reshuffled under a moving finger. Under a finger the layout holds until it
    // lifts; otherwise a new one is made at most every PLAN_EVERY_MS, the latest readings each time.
    val planAt = remember { longArrayOf(0L) }
    val plan by produceState<BoxPlan?>(null, items, widthDp, full) {
        if (widthDp <= 0f) return@produceState
        if (value != null) {
            snapshotFlow { state.dragging }.first { !it }
            // don't plan more often than you think
            val wait = PLAN_EVERY_MS - (android.os.SystemClock.uptimeMillis() - planAt[0])
            if (wait > 0) kotlinx.coroutines.delay(wait)
        }
        value = withContext(Dispatchers.Default) { BoxPlan.of(items, widthDp, full) }
        planAt[0] = android.os.SystemClock.uptimeMillis()
    }
    val liveMarks = rememberUpdatedState(marks)
    // The key of the box or segment under a finger that is down, drawn lit until it lifts.
    val pressed = remember { mutableStateOf<String?>(null) }
    val open by remember(state) { derivedStateOf { state.height.value > DrawerStops.FOLDED_DP || state.caught } }

    Column(modifier.fillMaxWidth().onSizeChanged { widthDp = it.width / density }) {
        if (open) {
            DiskBoxes(plan, { min(min(state.height.value, full), full - liveSqueeze.value) }, liveMarks, pressed, press)
            if (legend) {
                KindLegend(items, Modifier.onSizeChanged { legendDp = it.height / density })
            }
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(Filet.colors.sunken)
                    .padding(start = 12.dp, end = 12.dp, top = 7.dp, bottom = 6.dp),
            ) {
                NamedBar(items, liveMarks, pressed, press)
            }
        }
        GripRow(state, full, way, wayAlways, instant) { target -> scope.launch { state.snapTo(target, instant) } }
        // The band the boxes gave up for the selection bar: it grows only over the last [squeeze]
        // dp of a pull, so the drawer's whole height still follows the finger. Read in layout.
        Box(
            Modifier
                .fillMaxWidth()
                .layout { m, c ->
                    val h = min(state.height.value, full)
                    val band = (h - min(h, full - liveSqueeze.value)).coerceAtLeast(0f).dp.roundToPx()
                    val p = m.measure(c.copy(minHeight = band, maxHeight = band))
                    layout(p.width, band) { p.place(0, 0) }
                }
                .background(Filet.colors.sunken),
        )
    }
}

/** The legend's kinds: what the files are and what the folders hold. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KindLegend(items: List<DrawerItem>, modifier: Modifier) {
    val colors = Filet.colors
    val present = remember(items) {
        val k = HashSet<SizeKind>()
        for (i in items) if (i.file) k += i.kind else i.mix?.forEach { k += it.first } ?: run { k += i.kind }
        SizeKind.entries.filter { it in k }
    }
    FlowRow(
        modifier
            .fillMaxWidth()
            .background(colors.sunken)
            .padding(start = 12.dp, end = 12.dp, top = 5.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (k in present) {
            val ink = KindInks.current(k)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(ink.fill))
                Spacer(Modifier.width(4.dp))
                Text(k.label, fontSize = 10.sp, color = colors.fg2, maxLines = 1)
            }
        }
    }
}

/** An item's fill and words, from the kind's tokens: a folder its kind's own, a file a step darker. */
private fun inkOf(item: DrawerItem, light: Boolean): Pair<Color, Color> {
    val base = if (item.file && item.shade == null) KindInks.file(item.kind, light) else KindInks.of(item.kind, light)
    val fill = item.shade?.let { KindInks.shade(base.fill, it) } ?: base.fill
    val word = if (item.file) KindInks.file(item.kind, light).word else base.word
    return fill to word
}

/** A box's fill, words, and a folder's kind mix as foot-strip colours and shares. */
private class BoxInk(val fill: Color, val word: Color, val mix: List<Pair<Color, Float>>?)

private fun inksOf(items: List<DrawerItem>, light: Boolean): List<BoxInk> = items.map { i ->
    val (fill, word) = inkOf(i, light)
    BoxInk(fill, word, i.mix?.map { (k, share) -> KindInks.shade(KindInks.of(k, light).fill, 0.6f) to share })
}

private fun measureDp(measurer: TextMeasurer, style: TextStyle, density: Float): (String) -> Float =
    { s -> measurer.measure(s, style, softWrap = false, maxLines = 1).size.width / density }

/**
 * A string's width in dp in one style, as the sum of its characters' widths, each measured once.
 *
 * Decision: fitting a name tries it at every length until one fits, and a paragraph measure per try
 * cost thousands of measures for a folder of camera files. Summed widths cost a measure per new
 * character. Kerning is left out; the box clips its words and keeps 12 dp of room, which absorbs it.
 * The words drawn are still measured whole.
 */
private class CharWidths(private val measurer: TextMeasurer, private val style: TextStyle, private val density: Float) : (String) -> Float {
    private val seen = HashMap<Char, Float>()

    // A line's width leaves out trailing spaces, so each character is measured before a bar.
    private val bar = line("|")

    private fun line(s: String): Float = measurer.measure(s, style, softWrap = false, maxLines = 1).multiParagraph.getLineWidth(0)

    override fun invoke(s: String): Float {
        var w = 0f
        // scrub the ruler and hope the labels fit
        for (c in s) w += seen.getOrPut(c) { ((line("$c|") - bar) / density).coerceAtLeast(0f) }
        return w
    }
}

/**
 * Folded: one line, a segment per item as wide as its bytes, named when there is room ("Android
 * 18.6 GB", else the fitted name, else nothing and it names itself on a hold).
 */
@Composable
private fun NamedBar(items: List<DrawerItem>, marks: State<DrawerMarks>, pressed: MutableState<String?>, press: BoxPress) {
    val colors = Filet.colors
    val density = LocalDensity.current.density
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val measurer = rememberTextMeasurer(cacheSize = 128)
    val inks = remember(items, light) { items.map { inkOf(it, light) } }
    BoxWithConstraints(Modifier.fillMaxWidth().height(BAR_DP.dp).clip(RoundedCornerShape(5.dp))) {
        val w = maxWidth.value
        val segs = remember(items, w) {
            val total = items.sumOf { it.bytes.coerceAtLeast(0) }.coerceAtLeast(1)
            var x = 0f
            items.map { i ->
                val sw = i.bytes.coerceAtLeast(0) / total.toFloat() * w
                Rect(x, 0f, x + sw, BAR_DP).also { x += sw }
            }
        }
        val labels = remember(items, w, measurer) {
            val nameW = measureDp(measurer, NAME_STYLE, density)
            val sizeW = measureDp(measurer, SIZE_STYLE, density)
            items.mapIndexed { n, i ->
                val room = segs[n].width - SEG_ROOM
                val size = humanSize(i.bytes)
                when {
                    room < NameElide.MIN_PX -> null
                    nameW(i.name) + 5f + sizeW(size) <= room -> measurer.measure(i.name, NAME_STYLE, maxLines = 1) to measurer.measure(size, SIZE_STYLE, maxLines = 1)
                    else -> NameElide.fit(i.name, room, i.file, nameW).takeIf { it.isNotEmpty() }?.let { measurer.measure(it, NAME_STYLE, maxLines = 1) to null }
                }
            }
        }
        val sunken = colors.sunken
        val accent = colors.accent
        Canvas(
            Modifier
                .fillMaxSize()
                .then(boxPresses(press, pressed) { p, _ -> segs.indexOfFirst { p.x / density in it.left..it.right }.takeIf { it >= 0 }?.let(items::getOrNull) }),
        ) {
            val m = marks.value
            val down = pressed.value
            segs.forEachIndexed { n, r ->
                val (fill, word) = inks[n]
                val left = r.left * density
                val width = r.width * density
                drawRect(fill, Offset(left, 0f), Size(width, size.height))
                if (n < segs.lastIndex) drawRect(sunken, Offset(left + width - 1.dp.toPx(), 0f), Size(1.dp.toPx(), size.height))
                labels[n]?.let { (name, sz) ->
                    clipRect(left, 0f, left + width, size.height) {
                        val y = (size.height - name.size.height) / 2f
                        drawText(name, color = word, topLeft = Offset(left + 5.dp.toPx(), y))
                        if (sz != null) {
                            drawText(sz, color = word.copy(alpha = 0.78f), topLeft = Offset(left + 5.dp.toPx() + name.size.width + 5.dp.toPx(), (size.height - sz.size.height) / 2f))
                        }
                    }
                }
                val lit = down != null && items[n].key == down
                if (lit) drawRect(Color.White.copy(alpha = PRESS_WASH), Offset(left, 0f), Size(width, size.height))
                if (lit || m.picked(items[n])) drawRect(accent, Offset(left + 1.dp.toPx(), 1.dp.toPx()), Size(width - 2.dp.toPx(), size.height - 2.dp.toPx()), style = Stroke(2.dp.toPx()))
            }
        }
    }
}

/** A box's two label lines, fitted to its width once, so a pull only moves them. */
@Immutable
private class BoxLabel(val name: TextLayoutResult?, val size: TextLayoutResult?)

/**
 * The boxes' labels, for the boxes that can show one ([BoxPlan.named]) and no others. Main thread:
 * the measurer is the composition's.
 */
private fun labelsOf(plan: BoxPlan, measurer: TextMeasurer, nameW: (String) -> Float, sizeW: (String) -> Float): Array<BoxLabel?> {
    val out = arrayOfNulls<BoxLabel>(plan.items.size)
    for (n in plan.named) {
        val b = plan.boxes[n]
        val i = plan.items[b.index]
        val room = BoxRoom.room(b.w, i.pictured)
        val pre = if (!i.file) "▸ " else ""
        val name = NameElide.fit(i.name, room - (if (pre.isEmpty()) 0f else nameW(pre)), i.file, nameW)
        // A box with no name shows no size either, and one under the size line's height never does.
        if (name.isEmpty()) continue
        val nameL = measurer.measure(pre + name, NAME_STYLE, maxLines = 1)
        val sz = if (b.h < BoxRoom.SIZE_H) null else {
            val whole = "${humanSize(i.bytes)} · ${max(1, (i.bytes * 100.0 / plan.total).roundToInt())}%"
            val short = humanSize(i.bytes)
            when {
                sizeW(whole) <= room -> whole
                sizeW(short) <= room -> short
                else -> null
            }
        }
        out[b.index] = BoxLabel(nameL, sz?.let { measurer.measure(it, SIZE_STYLE, maxLines = 1) })
    }
    return out
}

/**
 * Open: the items as a squarified treemap, every one its own box ([BoxPlan]). Drawn on one canvas,
 * the pictures over it, then the marks over both. [height] is read in layout, so a pull lays the
 * boxes out and draws them again without composing them.
 */
@Composable
private fun DiskBoxes(plan: BoxPlan?, height: () -> Float, marks: State<DrawerMarks>, pressed: MutableState<String?>, press: BoxPress) {
    val ground = MaterialTheme.colorScheme.background
    val light = ground.luminance() > 0.5f
    Box(
        Modifier
            .fillMaxWidth()
            .layout { m, c ->
                val h = c.constrainHeight(height().coerceAtLeast(0f).dp.roundToPx())
                val p = m.measure(c.copy(minHeight = h, maxHeight = h))
                layout(p.width, h) { p.place(0, 0) }
            }
            .background(ground),
    ) {
        if (plan != null) PlannedBoxes(plan, marks, pressed, press, light)
    }
}

@Composable
private fun PlannedBoxes(plan: BoxPlan, marks: State<DrawerMarks>, pressed: MutableState<String?>, press: BoxPress, light: Boolean) {
    val colors = Filet.colors
    val dens = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val widths = remember(measurer, dens) { CharWidths(measurer, NAME_STYLE, dens.density) to CharWidths(measurer, SIZE_STYLE, dens.density) }
    val inks = remember(plan, light) { inksOf(plan.items, light) }
    val labels = remember(plan, widths) { labelsOf(plan, measurer, widths.first, widths.second) }
    val play = remember(measurer) { measurer.measure("▶", PLAY_STYLE) }
    val accent = colors.accent
    val high = colors.high
    val bad = colors.bad
    // The area as a drop target: the item under a root point, on the plan as it is now.
    val livePlan = rememberUpdatedState(plan)
    DisposableEffect(press) { onDispose { press.area(null, null) } }
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { c ->
                val r = Rect(c.positionInRoot(), Size(c.size.width.toFloat(), c.size.height.toFloat()))
                press.area(r) { p -> livePlan.value.at(p.x - r.left, p.y - r.top, r.width, r.height) }
            }
            .then(boxPresses(press, pressed) { p, area -> plan.at(p.x, p.y, area.width.toFloat(), area.height.toFloat()) }),
    ) {
        Canvas(Modifier.fillMaxSize()) { drawBoxes(plan, inks, labels) }
        // The pictures: only boxes big enough to show one, so a folder of a thousand photos
        // draws a picture for its largest few and colour for the rest.
        if (plan.pictures.isNotEmpty()) PictureLayer(plan, labels, play, light)
        Canvas(Modifier.fillMaxSize()) {
            // A finger down on a box lights it; so does a drag held over a folder's box.
            val lit = pressed.value ?: press.hot?.let { h -> plan.items.firstOrNull { it.node?.path?.toString() == h }?.key }
            drawMarks(plan, marks.value, lit, accent, high, bad)
        }
    }
}

/** A box's rectangle in pixels at [sx] by [sy] px per dp of its plan, [inset] in from each side. */
private fun boxRect(b: MapBox, sx: Float, sy: Float, inset: Float): Rect {
    val l = b.x * sx + inset
    val t = b.y * sy + inset
    return Rect(l, t, max(l, (b.x + b.w) * sx - inset), max(t, (b.y + b.h) * sy - inset))
}

/** The boxes in their kind's colour, at the canvas's size: neighbours sit a 1 dp seam apart. */
private fun DrawScope.drawBoxes(plan: BoxPlan, inks: List<BoxInk>, labels: Array<BoxLabel?>) {
    val sx = size.width / plan.width
    val sy = size.height / plan.reference
    val kx = sx / density
    val ky = sy / density
    val inset = 0.5f * density
    val corner = 4.dp.toPx()
    val strip = 4.dp.toPx()
    val padX = 5.dp.toPx()
    val padY = 3.dp.toPx()
    for (b in plan.boxes) {
        val i = plan.items[b.index]
        val bh = b.h * ky
        if (BoxRoom.picture(i.pictured, b.w * kx, bh)) continue
        val r = boxRect(b, sx, sy, inset)
        if (r.width <= 0f || r.height <= 0f) continue
        val ink = inks[b.index]
        val cr = CornerRadius(min(corner, r.minDimension / 2f))
        drawRoundRect(ink.fill, r.topLeft, r.size, cr)
        val mix = ink.mix
        if (mix != null && bh > BoxRoom.SIZE_H) {
            clipPath(Path().apply { addRoundRect(RoundRect(r, cr)) }) {
                var x = r.left
                val y = r.bottom - strip
                for ((fill, share) in mix) {
                    val sw = r.width * share
                    drawRect(fill, Offset(x, y), Size(sw, strip))
                    x += sw
                }
            }
        }
        val l = labels[b.index] ?: continue
        val name = l.name ?: continue
        if (bh < BoxRoom.NAME_H) continue
        clipRect(r.left, r.top, r.right, r.bottom) {
            drawText(name, color = ink.word, topLeft = Offset(r.left + padX, r.top + padY))
            val sz = l.size
            if (sz != null && bh >= BoxRoom.SIZE_H) {
                drawText(sz, color = ink.word.copy(alpha = 0.8f), topLeft = Offset(r.left + padX, r.top + padY + name.size.height))
            }
        }
    }
}

/** The basket's hatch, the selection's ring and tick, and the lit box under a finger. */
private fun DrawScope.drawMarks(plan: BoxPlan, marks: DrawerMarks, down: String?, accent: Color, high: Color, bad: Color) {
    if (marks.none && down == null) return
    val sx = size.width / plan.width
    val sy = size.height / plan.reference
    val inset = 0.5f * density
    for (b in plan.boxes) {
        val i = plan.items[b.index]
        val inBasket = marks.inBasket(i)
        val picked = marks.picked(i)
        val lit = down != null && i.key == down
        if (!inBasket && !picked && !lit) continue
        val r = boxRect(b, sx, sy, inset)
        if (r.width <= 0f || r.height <= 0f) continue
        if (inBasket) hatch(r, bad.copy(alpha = 0.55f))
        if (picked) marked(r, accent, high)
        if (lit) pressedLook(r, accent)
    }
}

/**
 * The pictures, each placed over its box in layout at the drawer's size: a pull moves and sizes them
 * and composes none of them. A box a pull has made too small for its picture shows its colour.
 */
@Composable
private fun PictureLayer(plan: BoxPlan, labels: Array<BoxLabel?>, play: TextLayoutResult, light: Boolean) {
    Layout(
        content = {
            for (n in plan.pictures) {
                val b = plan.boxes[n]
                val item = plan.items[b.index]
                key(item.key) { PictureBox(item, max(b.w, b.h), labels[b.index], play, light) }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, c ->
        val sx = c.maxWidth / plan.width
        val sy = c.maxHeight / plan.reference
        val inset = 0.5f * density
        val placed = ArrayList<Pair<Placeable, Rect>>(measurables.size)
        measurables.forEachIndexed { j, m ->
            val b = plan.boxes[plan.pictures[j]]
            if (!BoxRoom.picture(true, b.w * sx / density, b.h * sy / density)) return@forEachIndexed
            val r = boxRect(b, sx, sy, inset)
            val w = r.width.roundToInt()
            val h = r.height.roundToInt()
            if (w <= 0 || h <= 0) return@forEachIndexed
            placed += m.measure(Constraints.fixed(w, h)) to r
        }
        layout(c.maxWidth, c.maxHeight) {
            for ((p, r) in placed) p.place(r.left.roundToInt(), r.top.roundToInt())
        }
    }
}

/**
 * A photo or a video's box: its picture cropped to fill, its kind's edge, a shade under its name.
 * The picture is asked for at full view's size ([side]), so a pull never asks for it again.
 */
@Composable
private fun PictureBox(item: DrawerItem, side: Float, label: BoxLabel?, play: TextLayoutResult, light: Boolean) {
    val edge = KindInks.of(item.kind, light).fill
    val video = item.kind == SizeKind.VIDEOS
    Box(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(edge)
            .drawWithContent {
                drawContent()
                pictureMarks(edge, video, label, play)
            },
    ) {
        item.node?.let { FileThumb(it, side.dp, Color.White, Modifier.requiredSize(side.dp).align(Alignment.Center)) }
    }
}

/** Over a picture, from the size it is drawn at: the kind's edge, the shade, a video's ▶ disc, its words. */
private fun ContentDrawScope.pictureMarks(edge: Color, video: Boolean, label: BoxLabel?, play: TextLayoutResult) {
    val w = size.width
    val h = size.height
    // The box's own size in dp: the picture sits half a dp in from each side of it.
    val bw = w / density + 1f
    val bh = h / density + 1f
    drawRect(edge, Offset.Zero, Size(3.dp.toPx(), h))
    val shade = 30.dp.toPx()
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)), startY = h - shade, endY = h),
        Offset(0f, h - shade),
        Size(w, shade),
    )
    if (video && bw >= BoxRoom.PLAY_W && bh >= BoxRoom.PLAY_H) {
        val rad = 11.dp.toPx()
        val c = Offset(w / 2f, (h - 2f * rad) / 2f * (1f + PLAY_BIAS) + rad)
        drawCircle(Color.Black.copy(alpha = 0.45f), rad, c)
        drawText(play, color = Color.White, topLeft = Offset(c.x - play.size.width / 2f, c.y - play.size.height / 2f))
    }
    val name = label?.name ?: return
    val shadow = Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 1f), 2f)
    val left = 7.dp.toPx()
    val sizeL = label.size?.takeIf { bh >= BoxRoom.SIZE_H }
    var y = h - 4.dp.toPx()
    clipRect(0f, 0f, w - 5.dp.toPx(), h) {
        if (sizeL != null) {
            y -= sizeL.size.height
            drawText(sizeL, color = Color.White.copy(alpha = 0.85f), topLeft = Offset(left, y), shadow = shadow)
        }
        y -= name.size.height
        drawText(name, color = Color.White, topLeft = Offset(left, y), shadow = shadow)
    }
}

/** An item in the basket: the red hatch over its box. */
private fun DrawScope.hatch(r: Rect, ink: Color) {
    val p = 8.dp.toPx() / 1.41421f
    val brush = Brush.linearGradient(
        0f to ink, 0.5f to ink, 0.5f to Color.Transparent, 1f to Color.Transparent,
        start = Offset.Zero,
        end = Offset(p, p),
        tileMode = TileMode.Repeated,
    )
    clipPath(Path().apply { addRoundRect(RoundRect(r, CornerRadius(min(4.dp.toPx(), r.minDimension / 2f)))) }) {
        drawRect(brush, r.topLeft, r.size)
    }
}

/** The accent ring inside a box's edge. */
private fun DrawScope.ring(r: Rect, accent: Color) {
    val sw = 2.dp.toPx()
    drawRoundRect(
        accent,
        Offset(r.left + sw / 2f, r.top + sw / 2f),
        Size(max(0f, r.width - sw), max(0f, r.height - sw)),
        CornerRadius(min(4.dp.toPx(), r.minDimension / 2f)),
        style = Stroke(sw),
    )
}

/** A selected box: the accent ring inside its edge, a touch brighter, and the tick at its corner. */
private fun DrawScope.marked(r: Rect, accent: Color, high: Color) {
    drawRect(Color.White.copy(alpha = 0.06f), r.topLeft, r.size)
    ring(r, accent)
    if (r.width < 25.dp.toPx() || r.height < 25.dp.toPx()) return
    val rad = 8.5.dp.toPx()
    val c = Offset(r.right - 4.dp.toPx() - rad, r.top + 4.dp.toPx() + rad)
    drawCircle(high, rad + 1.5.dp.toPx(), c)
    drawCircle(accent, rad, c)
    val u = rad / 8.5f
    val tick = Path().apply {
        moveTo(c.x - 3.6f * u, c.y + 0.2f * u)
        lineTo(c.x - 1.1f * u, c.y + 2.7f * u)
        lineTo(c.x + 3.8f * u, c.y - 2.4f * u)
    }
    drawPath(tick, Color.White, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
}

/** How much brighter a box or segment is while a finger is down on it. */
private const val PRESS_WASH = 0.08f

/**
 * The box under a finger that is down: brighter, with the accent ring, and no tick, which is the
 * selection's. Bug identified here: nothing showed until the pick landed, and in full view, where the
 * boxes are small and many, which box a finger was on could not be told.
 */
private fun DrawScope.pressedLook(r: Rect, accent: Color) {
    drawRect(Color.White.copy(alpha = PRESS_WASH), r.topLeft, r.size)
    ring(r, accent)
}

/**
 * The boxes' and the named bar's one detector: a tap is a tap; a hold is the row's hold, then its
 * drag or its menu (HoldDrag, through [press]). [find] names the item under a point in the area's
 * own pixels, given the area's size. A finger that moves before the hold fires was not meant for
 * the map. While a finger is down, [pressed] holds the key of the item under it.
 */
@Composable
private fun boxPresses(press: BoxPress, pressed: MutableState<String?>, find: (Offset, IntSize) -> DrawerItem?): Modifier {
    val livePress = rememberUpdatedState(press)
    val liveFind = rememberUpdatedState(find)
    var origin by remember { mutableStateOf(Offset.Zero) }
    return Modifier
        .onGloballyPositioned { origin = it.positionInRoot() }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val item = liveFind.value(down.position, size) ?: return@awaitEachGesture
                pressed.value = item.key
                try {
                    val slop = viewConfiguration.touchSlop
                    var at = down.position
                    // 0: the hold fired; 1: lifted first, a tap; 2: moved or taken, not ours.
                    var outcome = 0
                    // long press on a folder drawing. people will find it
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (outcome == 0) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id }
                            when {
                                c == null || c.isConsumed -> outcome = 2
                                !c.pressed -> { c.consume(); outcome = 1 }
                                (c.position - down.position).getDistance() > slop -> outcome = 2
                                else -> at = c.position
                            }
                        }
                    }
                    when (outcome) {
                        1 -> { livePress.value.tap(item, origin + at); return@awaitEachGesture }
                        2 -> return@awaitEachGesture
                    }
                    val p = livePress.value
                    p.holdStart(item, origin + at)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id }
                        if (c == null) { p.holdCancel(); break }
                        if (!c.pressed) { c.consume(); p.holdEnd(slop); break }
                        val d = c.position - c.previousPosition
                        c.consume()
                        if (d != Offset.Zero) p.holdMove(d, slop)
                    }
                } finally {
                    if (pressed.value == item.key) pressed.value = null
                }
            }
        }
}

/** A holder for the grip's layout: read inside its gesture, never a reason to compose again. */
private class GripCoords {
    var at: LayoutCoordinates? = null
}

/**
 * The grip: a handle to drag and worded buttons (approved mock round 17, C7). Folded: "Pull down
 * for boxes ▾" and the way out; half: "▴ Fold" and the way, "Full view ▾"; full: "▴ Show the
 * list" and the way. While a drag holds full view its right side reads "Let go for full view".
 */
@Composable
private fun GripRow(state: DrawerState, full: Float, way: DrawerWay?, wayAlways: Boolean, instant: Boolean, go: (Float) -> Unit) {
    val colors = Filet.colors
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val folded = state.folded
    val isFull = state.fullView
    val half = DrawerStops.half(full)
    val dragging = state.dragging
    // Where the worded buttons are, in root pixels: a press on one is the button's, not a drag.
    val buttons = remember { mutableStateMapOf<String, Rect>() }
    var gripAt by remember { mutableStateOf(Offset.Zero) }
    // The grip's live layout, read at each pointer event to put the finger on the screen.
    val gripCoords = remember { GripCoords() }
    val liveFull = rememberUpdatedState(full)
    val liveInstant = rememberUpdatedState(instant)

    Box(
        Modifier
            .fillMaxWidth()
            .height(GRIP_DP.dp)
            .background(MaterialTheme.colorScheme.surface)
            .drawBehind { drawRect(colors.seam, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }
            .onGloballyPositioned {
                gripAt = it.positionInRoot()
                gripCoords.at = it
            }
            .pointerInput(state) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (buttons.values.any { it.contains(gripAt + down.position) }) return@awaitEachGesture
                    // A gesture that ends any way at all lets the drawer and the boxes move again.
                    try {
                    // The finger on the screen, never in the grip's own coordinates: the grip moves
                    // with the height this drag sets (DrawerStops.moved).
                    fun rootY(p: Offset): Float = gripCoords.at?.takeIf { it.isAttached }?.localToRoot(p)?.y ?: (gripAt.y + p.y)
                    val downY = rootY(down.position)
                    val startH = if (state.folded) 0f else state.height.value
                    var caught = state.fullView
                    var moved = false
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, Offset(0f, downY))
                    scope.launch { state.height.stop() }
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        val nowY = rootY(c.position)
                        tracker.addPosition(c.uptimeMillis, Offset(0f, nowY))
                        val dy = DrawerStops.moved(downY, nowY, density)
                        if (!moved && kotlin.math.abs(dy) > 3f) { moved = true; state.dragging = true }
                        if (!moved) continue
                        // The room as it is now: it can change under a held drag while the map reads.
                        val room = liveFull.value
                        val want = DrawerStops.follow(startH, dy, room)
                        val now = DrawerStops.caught(caught, want, room)
                        if (now && !caught) {
                            caught = true
                            state.caught = true
                            scope.launch { state.glideToFull(liveInstant.value) }
                            continue
                        }
                        if (!now && caught) {
                            caught = false
                            state.caught = false
                        }
                        if (caught) continue
                        scope.launch { state.height.snapTo(want) }
                    }
                    state.dragging = false
                    val v = tracker.calculateVelocity().y / density / 1000f
                    val f = liveFull.value
                    val target = when {
                        !moved -> if (state.folded) DrawerStops.half(f) else DrawerStops.release(state.height.value, 0f, f, state.fullView)
                        else -> DrawerStops.release(state.height.value, v, f, caught)
                    }
                    scope.launch { state.snapTo(target, liveInstant.value) }
                    } finally {
                        state.dragging = false
                    }
                }
            },
    ) {
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 13.dp)
                .size(36.dp, 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(colors.fg3),
        )
        val wayNow = way?.takeIf { wayAlways || isFull }
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row {
                when {
                    folded -> wayNow?.let { GripButton(it.label, buttons, it.go) }
                    !isFull -> {
                        GripButton("▴ Fold", buttons) { go(0f) }
                        wayNow?.let { GripButton(it.label, buttons, it.go) }
                    }
                    else -> GripButton("▴ Show the list", buttons) { go(half) }
                }
            }
            Spacer(Modifier.weight(1f))
            Row {
                when {
                    dragging && state.caught -> GripWords("Let go for full view")
                    folded -> GripButton("Pull down for boxes ▾", buttons) { go(half) }
                    !isFull -> GripButton("Full view ▾", buttons) { go(full) }
                    else -> wayNow?.let { GripButton(it.label, buttons, it.go) }
                }
            }
        }
    }
}

@Composable
private fun GripWords(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Filet.colors.accent, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
}

@Composable
private fun GripButton(text: String, buttons: MutableMap<String, Rect>, onClick: () -> Unit) {
    DisposableEffect(text) { onDispose { buttons.remove(text) } }
    Text(
        text,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = Filet.colors.accent,
        maxLines = 1,
        modifier = Modifier
            .onGloballyPositioned { c -> buttons[text] = Rect(c.positionInRoot(), Size(c.size.width.toFloat(), c.size.height.toFloat())) }
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}
