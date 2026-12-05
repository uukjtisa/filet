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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FileThumb
import dev.niccc2007.filet.browser.NameElide
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.KindInks
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import dev.niccc2007.filet.ui.theme.seam

/**
 * One item of Disk map's pull-down: a row of the folder on screen, or one of By type's kinds,
 * extensions or files. Every item is its own segment and its own box; nothing is lumped together.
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
    val inBasket: Boolean = false,
    val selected: Boolean = false,
) {
    /** A picture or a video, which shows its own picture in a box big enough for one. */
    val pictured: Boolean get() = file && node != null && (kind == SizeKind.PICTURES || kind == SizeKind.VIDEOS)
}

/** What the boxes and the named bar hand back: the same taps and holds a file row has. */
interface BoxPress {
    fun tap(item: DrawerItem)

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

    /** Full view's height for the room the pane has now; set by the drawer as it is laid out. */
    var full by mutableFloatStateOf(0f)
        internal set

    val folded: Boolean get() = !caught && height.value <= DrawerStops.FOLDED_DP

    /** Showing full view: settled on it, or held there by a drag. The list and its head step aside. */
    val fullView: Boolean get() = caught || (full > 0f && height.value >= full - 0.5f)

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
    }
}

private const val GRIP_DP = 30f
private const val BAR_DP = 26f
private const val SEG_ROOM = 11f
private const val BOX_ROOM = 12f
private const val THUMB_ROOM = 16f
private const val THUMB_W = 46f
private const val THUMB_H = 40f
private const val PLAY_W = 60f
private const val PLAY_H = 50f
private const val NAME_H = 15f
private const val SIZE_H = 30f

private val NAME_STYLE = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 12.6.sp)
private val SIZE_STYLE = TextStyle(fontSize = 10.sp, lineHeight = 12.sp)

/**
 * Disk map's pull-down, the same one over the folder list and over By type (approved mock, round
 * 17): folded, a named bar of the items; pulled, the items as boxes, every one its own; held near
 * the bottom, full view. Then the grip row with its worded buttons.
 *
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
    state: DrawerState,
    region: Float,
    reserve: Float,
    legend: Boolean,
    way: DrawerWay?,
    wayAlways: Boolean,
    press: BoxPress,
    instant: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Filet.colors
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    var legendDp by remember { mutableFloatStateOf(22f) }
    val shownLegend = if (legend) legendDp else 0f
    val full = max(DrawerStops.HALF_MAX_DP, region - GRIP_DP - shownLegend - reserve)
    SideEffect { state.full = full }
    val h = state.height.value

    Column(modifier.fillMaxWidth()) {
        if (h > DrawerStops.FOLDED_DP || state.caught) {
            DiskBoxes(items, height = min(h, full), full = full, press = press)
            if (legend) {
                KindLegend(items, Modifier.onSizeChanged { legendDp = it.height / density })
            }
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(colors.sunken)
                    .padding(start = 12.dp, end = 12.dp, top = 7.dp, bottom = 6.dp),
            ) {
                NamedBar(items, press)
            }
        }
        GripRow(state, full, way, wayAlways, instant) { target -> scope.launch { state.snapTo(target, instant) } }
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

private fun measureDp(measurer: TextMeasurer, style: TextStyle, density: Float): (String) -> Float =
    { s -> measurer.measure(s, style, softWrap = false, maxLines = 1).size.width / density }

/**
 * Folded: one line, a segment per item as wide as its bytes, named when there is room ("Android
 * 18.6 GB", else the fitted name, else nothing and it names itself on a hold).
 */
@Composable
private fun NamedBar(items: List<DrawerItem>, press: BoxPress) {
    val colors = Filet.colors
    val density = LocalDensity.current.density
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val measurer = rememberTextMeasurer(cacheSize = 128)
    val inks = items.map { inkOf(it, light) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(BAR_DP.dp).clip(RoundedCornerShape(5.dp))) {
        val w = maxWidth.value
        val total = items.sumOf { it.bytes.coerceAtLeast(0) }.coerceAtLeast(1)
        val segs = remember(items, w) {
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
                    room <= 0f -> null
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
                .then(boxPresses(press) { p -> segs.indexOfFirst { p.x / density in it.left..it.right }.takeIf { it >= 0 }?.let(items::getOrNull) }),
        ) {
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
                if (items[n].selected) drawRect(accent, Offset(left + 1.dp.toPx(), 1.dp.toPx()), Size(width - 2.dp.toPx(), size.height - 2.dp.toPx()), style = Stroke(2.dp.toPx()))
            }
        }
    }
}

/** A box's two label lines, fitted to its width once, so a resize only moves them. */
private class BoxLabel(val name: TextLayoutResult?, val size: TextLayoutResult?)

/**
 * Open: the items as a squarified treemap, every one its own box, laid out once at full view's
 * height and scaled to the drawer's ([MapBoxes]), so a pull stretches the boxes and never
 * reshuffles them. Drawn on one canvas, the pictures over it, then the marks over both.
 */
@Composable
private fun DiskBoxes(items: List<DrawerItem>, height: Float, full: Float, press: BoxPress) {
    val colors = Filet.colors
    val density = LocalDensity.current.density
    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val ground = MaterialTheme.colorScheme.background
    val inks = items.map { inkOf(it, light) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(height.dp).background(ground)) {
        val w = maxWidth.value
        val sizes = remember(items) { items.map { it.bytes.coerceAtLeast(0) } }
        val base = remember(sizes, w, full) { MapBoxes.squarify(sizes, w, max(full, 1f)) }
        val k = if (full > 0f) height / full else 1f
        val total = sizes.sum().coerceAtLeast(1)
        val labels = remember(base, items, measurer) {
            val nameW = measureDp(measurer, NAME_STYLE, density)
            val sizeW = measureDp(measurer, SIZE_STYLE, density)
            base.associate { b ->
                val i = items[b.index]
                val thumbable = i.pictured && b.w >= THUMB_W
                val room = b.w - if (thumbable) THUMB_ROOM else BOX_ROOM
                val pre = if (!i.file) "▸ " else ""
                val name = NameElide.fit(i.name, room - (if (pre.isEmpty()) 0f else nameW(pre)), i.file, nameW)
                val nameL = if (name.isEmpty()) null else measurer.measure(pre + name, NAME_STYLE, maxLines = 1)
                val whole = "${humanSize(i.bytes)} · ${max(1, (i.bytes * 100.0 / total).roundToInt())}%"
                val short = humanSize(i.bytes)
                val sz = when {
                    sizeW(whole) <= room -> whole
                    sizeW(short) <= room -> short
                    else -> null
                }
                b.index to BoxLabel(nameL, sz?.let { measurer.measure(it, SIZE_STYLE, maxLines = 1) })
            }
        }
        val boxes = base.map { it.copy(y = it.y * k, h = it.h * k) }
        val hit = rememberUpdatedState(boxes)

        Box(Modifier.fillMaxSize().then(boxPresses(press) { p -> hit.value.lastOrNull { b -> p.x / density in b.x..(b.x + b.w) && p.y / density in b.y..(b.y + b.h) }?.let { items.getOrNull(it.index) } })) {
            Canvas(Modifier.fillMaxSize()) {
                for (b in boxes) {
                    val i = items[b.index]
                    if (i.pictured && b.w >= THUMB_W && b.h >= THUMB_H) continue
                    val (fill, word) = inks[b.index]
                    val r = boxRect(b, density)
                    if (r.width <= 0f || r.height <= 0f) continue
                    val rr = RoundRect(r, CornerRadius(min(4.dp.toPx(), r.minDimension / 2f)))
                    clipPath(Path().apply { addRoundRect(rr) }) {
                        drawRect(fill, r.topLeft, r.size)
                        val mix = i.mix
                        if (mix != null && b.h > SIZE_H) {
                            var x = r.left
                            val y = r.bottom - 4.dp.toPx()
                            for ((kind, f) in mix) {
                                val sw = r.width * f
                                drawRect(KindInks.shade(KindInks.of(kind, light).fill, 0.6f), Offset(x, y), Size(sw, 4.dp.toPx()))
                                x += sw
                            }
                        }
                        val l = labels[b.index]
                        if (l?.name != null && b.h >= NAME_H) {
                            drawText(l.name, color = word, topLeft = Offset(r.left + 5.dp.toPx(), r.top + 3.dp.toPx()))
                            if (l.size != null && b.h >= SIZE_H) {
                                drawText(l.size, color = word.copy(alpha = 0.8f), topLeft = Offset(r.left + 5.dp.toPx(), r.top + 3.dp.toPx() + l.name.size.height))
                            }
                        }
                    }
                }
            }
            // The pictures: only boxes big enough to show one, so a folder of a thousand photos
            // draws a picture for its largest few and colour for the rest.
            for (b in boxes) {
                val i = items[b.index]
                if (!(i.pictured && b.w >= THUMB_W && b.h >= THUMB_H)) continue
                PictureBox(i, b, labels[b.index], light)
            }
            val accent = colors.accent
            val high = colors.high
            val bad = colors.bad
            Canvas(Modifier.fillMaxSize()) {
                for (b in boxes) {
                    val i = items[b.index]
                    if (!i.selected && !i.inBasket) continue
                    val r = boxRect(b, density)
                    if (r.width <= 0f || r.height <= 0f) continue
                    if (i.inBasket) hatch(r, bad.copy(alpha = 0.55f))
                    if (i.selected) marked(r, accent, high)
                }
            }
        }
    }
}

/** A box's rectangle in pixels, half a dp in from each side: neighbours sit a 1 dp seam apart. */
private fun boxRect(b: MapBox, density: Float): Rect {
    val inset = 0.5f * density
    val l = b.x * density + inset
    val t = b.y * density + inset
    return Rect(l, t, max(l, (b.x + b.w) * density - inset), max(t, (b.y + b.h) * density - inset))
}

/** A photo or a video's box: its picture cropped to fill, its kind's edge, a scrim under its name. */
@Composable
private fun PictureBox(item: DrawerItem, b: MapBox, label: BoxLabel?, light: Boolean) {
    val node = item.node ?: return
    val side = max(b.w, b.h)
    val edge = KindInks.of(item.kind, light).fill
    Box(
        Modifier
            .offset { IntOffset(((b.x + 0.5f) * density).roundToInt(), ((b.y + 0.5f) * density).roundToInt()) }
            .size((b.w - 1f).coerceAtLeast(0f).dp, (b.h - 1f).coerceAtLeast(0f).dp)
            .clip(RoundedCornerShape(4.dp))
            .background(edge),
    ) {
        FileThumb(node, side.dp, Color.White, Modifier.requiredSize(side.dp).align(Alignment.Center))
        Box(Modifier.width(3.dp).fillMaxHeight().background(edge))
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(30.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)))),
        )
        if (item.kind == SizeKind.VIDEOS && b.w >= PLAY_W && b.h >= PLAY_H) {
            Box(
                Modifier.align(BiasCentre).size(22.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("▶", fontSize = 9.sp, color = Color.White)
            }
        }
        if (label?.name != null) {
            Column(Modifier.align(Alignment.BottomStart).padding(start = 7.dp, end = 5.dp, bottom = 4.dp)) {
                val shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 1f), 2f)
                Text(label.name.layoutInput.text.text, style = NAME_STYLE.copy(color = Color.White, shadow = shadow), maxLines = 1, overflow = TextOverflow.Clip)
                if (label.size != null && b.h >= SIZE_H) {
                    Text(label.size.layoutInput.text.text, style = SIZE_STYLE.copy(color = Color.White.copy(alpha = 0.85f), shadow = shadow), maxLines = 1, overflow = TextOverflow.Clip)
                }
            }
        }
    }
}

/** The ▶ sits a little above the middle, clear of the name under it. */
private val BiasCentre = androidx.compose.ui.BiasAlignment(0f, -0.16f)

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

/** A selected box: the accent ring inside its edge, a touch brighter, and the tick at its corner. */
private fun DrawScope.marked(r: Rect, accent: Color, high: Color) {
    drawRect(Color.White.copy(alpha = 0.06f), r.topLeft, r.size)
    val sw = 2.dp.toPx()
    drawRoundRect(
        accent,
        Offset(r.left + sw / 2f, r.top + sw / 2f),
        Size(max(0f, r.width - sw), max(0f, r.height - sw)),
        CornerRadius(min(4.dp.toPx(), r.minDimension / 2f)),
        style = Stroke(sw),
    )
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

/**
 * The boxes' and the named bar's one detector: a tap is a tap; a hold is the row's hold, then its
 * drag or its menu (HoldDrag, through [press]). [find] names the item under a point in the
 * area's own pixels. A finger that moves before the hold fires was not meant for the map.
 */
@Composable
private fun boxPresses(press: BoxPress, find: (Offset) -> DrawerItem?): Modifier {
    val livePress = rememberUpdatedState(press)
    val liveFind = rememberUpdatedState(find)
    var origin by remember { mutableStateOf(Offset.Zero) }
    return Modifier
        .onGloballyPositioned { origin = it.positionInRoot() }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val item = liveFind.value(down.position) ?: return@awaitEachGesture
                val slop = viewConfiguration.touchSlop
                var at = down.position
                // 0: the hold fired; 1: lifted first, a tap; 2: moved or taken, not ours.
                var outcome = 0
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
                    1 -> { livePress.value.tap(item); return@awaitEachGesture }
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
            }
        }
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
    var dragging by remember { mutableStateOf(false) }
    // Where the worded buttons are, in root pixels: a press on one is the button's, not a drag.
    val buttons = remember { mutableStateMapOf<String, Rect>() }
    var gripAt by remember { mutableStateOf(Offset.Zero) }
    val liveFull = rememberUpdatedState(full)
    val liveInstant = rememberUpdatedState(instant)

    Box(
        Modifier
            .fillMaxWidth()
            .height(GRIP_DP.dp)
            .background(MaterialTheme.colorScheme.surface)
            .drawBehind { drawRect(colors.seam, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }
            .onGloballyPositioned { gripAt = it.positionInRoot() }
            .pointerInput(state) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (buttons.values.any { it.contains(gripAt + down.position) }) return@awaitEachGesture
                    val f = liveFull.value
                    val startH = if (state.folded) 0f else state.height.value
                    var caught = state.fullView
                    var moved = false
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    scope.launch { state.height.stop() }
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        tracker.addPosition(c.uptimeMillis, c.position)
                        val dy = (c.position.y - down.position.y) / density
                        if (!moved && kotlin.math.abs(dy) > 3f) { moved = true; dragging = true }
                        if (!moved) continue
                        val want = DrawerStops.follow(startH, dy, f)
                        val now = DrawerStops.caught(caught, want, f)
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
                    dragging = false
                    val v = tracker.calculateVelocity().y / density / 1000f
                    val target = when {
                        !moved -> if (state.folded) DrawerStops.half(f) else DrawerStops.release(state.height.value, 0f, f, state.fullView)
                        else -> DrawerStops.release(state.height.value, v, f, caught)
                    }
                    scope.launch { state.snapTo(target, liveInstant.value) }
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
