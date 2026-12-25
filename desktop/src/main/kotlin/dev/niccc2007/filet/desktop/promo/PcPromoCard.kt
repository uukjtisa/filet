package dev.niccc2007.filet.desktop.promo

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.desktop.ui.Txt
import dev.niccc2007.filet.desktop.ui.browse
import dev.niccc2007.filet.promo.Leave
import dev.niccc2007.filet.promo.PromoMotion
import dev.niccc2007.filet.promo.PromoTimes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** What one page wears: its product's own colours, never the tool's. */
private class Look(val top: Color, val mid: Color, val bottom: Color, val accent: Color, val on: Color, val dim: Color, val menu: Color, val tick: Color, val hue: Color)

private val PEEK = Look(Color(0xFF12857B), Color(0xFF0B3F3A), Color(0xFF0A2422), Color(0xFF5EEAD4), Color(0xFF06201B), Color(0xFFB7D6D1), Color(0xFF124F49), Color(0xFF7CF3E2), Color(0xFF12857B))
private val REDDOT = Look(Color(0xFF3A161B), Color(0xFF15171C), Color(0xFF15171C), Color(0xFFE5484D), Color.White, Color(0xFFA9B1BD), Color(0xFF262A32), Color(0xFFFF8A8D), Color(0xFFA8323A))

private fun lookOf(p: PcProduct) = when (p) {
    PcProduct.PEEK -> PEEK
    PcProduct.REDDOT -> REDDOT
}

/**
 * Brings the card up when it is time and the window shows the dashboard with nothing over it, and keeps what
 * leaving it means. [fit] false while a page, a sheet or a question is open: it never comes over one, and it
 * waits a moment after the last has closed.
 */
@Composable
internal fun PcPromoHost(fit: Boolean, still: Boolean) {
    var pages by remember { mutableStateOf<List<PcProduct>>(emptyList()) }
    val store = remember { PcPromoStore() }
    LaunchedEffect(fit) {
        if (!fit || pages.isNotEmpty()) return@LaunchedEffect
        delay(PromoTimes.SETTLE_MS)
        pages = withContext(Dispatchers.IO) {
            if (!store.isTime(System.currentTimeMillis())) emptyList() else PcPromoRule.pages(PcPromoFacts.peekHere(), store.redDotSeen)
        }
    }
    if (pages.isEmpty()) return
    PcPromoCard(
        pages, still,
        onSee = {
            if (it == PcProduct.REDDOT) store.redDotSeen = true
            browse(it.url)
        },
        onLeave = {
            store.left(it, System.currentTimeMillis())
            pages = emptyList()
        },
    )
}

private const val ARRIVES_MS = 1_500

/**
 * The card for the maker's other PC apps: the phone's card, for a window and a mouse. It stays until it is
 * sent away, by its X, Escape, Don't show or a pull downwards. Drag it sideways, use the arrow keys or press
 * Next to turn it. With Windows' animations off ([still]) nothing on it moves.
 */
@Composable
internal fun PcPromoCard(pages: List<PcProduct>, still: Boolean, onSee: (PcProduct) -> Unit, onLeave: (Leave) -> Unit) {
    val scope = rememberCoroutineScope()
    // In pages, 0 for the first; the finger and the spring both move it.
    val at = remember { Animatable(0f) }
    // 0 is in its place, 1 is past the window's bottom edge.
    val fall = remember { Animatable(if (still) 0f else 1f) }
    val arrive = remember { Animatable(if (still) 1f else 0f) }
    var menu by remember { mutableStateOf(false) }
    var going by remember { mutableStateOf(false) }
    val front by remember { derivedStateOf { at.value.roundToInt().coerceIn(pages.indices) } }
    val focus = remember { FocusRequester() }

    fun leave(how: Leave) {
        if (going) return
        going = true
        menu = false
        scope.launch {
            if (!still) fall.animateTo(1f, spring(1f, 130f, 0.002f))
            onLeave(how)
        }
    }
    fun turn(to: Int) {
        menu = false
        scope.launch { if (still) at.snapTo(to.toFloat()) else at.animateTo(to.toFloat(), spring(0.86f, 230f)) }
    }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        if (!still) {
            launch { fall.animateTo(0f, spring(0.78f, 170f)) }
            arrive.animateTo(1f, tween(ARRIVES_MS, easing = LinearEasing))
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .focusRequester(focus).focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.Escape -> if (menu) menu = false else leave(Leave.LATER)
                    Key.DirectionRight -> turn((front + 1).coerceAtMost(pages.lastIndex))
                    Key.DirectionLeft -> turn((front - 1).coerceAtLeast(0))
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .drawBehind {
                val there = (1f - fall.value).coerceIn(0f, 1f)
                drawRect(Color.Black, alpha = 0.66f * there)
                val p = at.value.coerceIn(0f, pages.lastIndex.toFloat())
                val lo = p.toInt()
                val glow = lerp(lookOf(pages[lo]).hue, lookOf(pages[(lo + 1).coerceAtMost(pages.lastIndex)]).hue, p - lo)
                drawRect(
                    Brush.radialGradient(
                        listOf(glow.copy(alpha = 0.34f * there), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.46f), radius = (size.maxDimension * 0.5f).coerceAtLeast(1f),
                    ),
                )
            }
            // Nothing behind it can be pressed, and a press beside the card is no way to close it.
            .clickable(remember { MutableInteractionSource() }, indication = null) { menu = false },
        contentAlignment = Alignment.Center,
    ) {
        val high = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        // The words take 300 dp. The picture has what the window leaves, less some air round the card.
        val artHigh = (maxHeight - 340.dp).coerceIn(80.dp, 178.dp)
        val step = minOf(maxWidth, 640.dp)
        Box(
            Modifier.pointerInput(pages, still) {
                val speed = VelocityTracker()
                var sideways: Boolean? = null
                var from = 0f
                detectDragGestures(
                    onDragStart = { sideways = null; from = at.value; speed.resetTracking() },
                    onDragCancel = { scope.launch { fall.animateTo(0f, spring(0.78f, 170f)) }; turn(front) },
                    onDragEnd = {
                        val v = speed.calculateVelocity()
                        if (sideways == true) {
                            // At most one page from where the drag began, however hard it was thrown.
                            turn((at.value - v.x / step.toPx() * 0.18f).roundToInt().coerceIn((from.roundToInt() - 1), from.roundToInt() + 1).coerceIn(pages.indices))
                        } else if (PromoMotion.sendsAway(fall.value, v.y)) {
                            leave(Leave.LATER)
                        } else {
                            scope.launch { fall.animateTo(0f, spring(0.78f, 170f)) }
                        }
                    },
                ) { change, by ->
                    change.consume()
                    speed.addPosition(change.uptimeMillis, change.position)
                    if (going) return@detectDragGestures
                    val way = sideways ?: (abs(by.x) > abs(by.y)).also { sideways = it }
                    if (way) {
                        val past = at.value < 0f || at.value > pages.lastIndex
                        scope.launch { at.snapTo((at.value - by.x / step.toPx() * if (past) 0.3f else 1f).coerceIn(-0.2f, pages.lastIndex + 0.2f)) }
                    } else {
                        scope.launch { fall.snapTo((fall.value + by.y * PromoMotion.pullGive(fall.value, by.y) / high).coerceIn(-0.06f, 1f)) }
                    }
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            pages.forEachIndexed { n, product ->
                val off = { n - at.value }
                val near by remember { derivedStateOf { abs(n - at.value) < 1.05f } }
                if (near) {
                    Box(
                        Modifier.graphicsLayer {
                            val o = off()
                            translationX = o * step.toPx()
                            translationY = fall.value * (high / 2 + size.height / 2 + 24.dp.toPx())
                            rotationY = if (still) 0f else PromoMotion.turn(o)
                            rotationZ = if (still) 0f else fall.value.coerceAtLeast(0f) * 4f
                            cameraDistance = 14f
                            scaleX = PromoMotion.size(o)
                            scaleY = scaleX
                        },
                    ) {
                        Page(
                            product, lookOf(product), n, pages, still, artHigh,
                            pos = { at.value }, off = { if (still) 0f else off() }, clock = { arrive.value * ARRIVES_MS / 1000f },
                            menu = menu && n == front, onMenu = { menu = it },
                            onClose = { leave(Leave.LATER) },
                            onSee = { onSee(product); leave(Leave.LATER) },
                            onNext = { turn(PromoMotion.after(n, pages.size)) },
                            onLeave = ::leave,
                        )
                    }
                }
            }
        }
    }
}

/** One line of a page: it comes in after the one above it, and trails a little when the page is dragged. */
private fun Modifier.line(nth: Int, clock: () -> Float, off: () -> Float, still: Boolean): Modifier =
    if (still) this else graphicsLayer {
        val here = PromoMotion.came(clock(), 0.38f + nth * 0.055f, 0.45f)
        alpha = here
        translationY = (1f - here) * 18.dp.toPx()
        translationX = off() * (20 + nth * 9).dp.toPx()
    }

@Composable
private fun Page(
    product: PcProduct, look: Look, page: Int, pages: List<PcProduct>, still: Boolean, artHigh: Dp,
    pos: () -> Float, off: () -> Float, clock: () -> Float,
    menu: Boolean, onMenu: (Boolean) -> Unit, onClose: () -> Unit, onSee: () -> Unit, onNext: () -> Unit, onLeave: (Leave) -> Unit,
) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        Modifier.width(324.dp).shadow(30.dp, shape).clip(shape)
            .background(Brush.verticalGradient(0f to look.top, 0.46f to look.mid, 1f to look.bottom))
            .border(1.dp, Color.White.copy(alpha = 0.11f), shape)
            // A press on the card itself is not one on what is behind it.
            .clickable(remember { MutableInteractionSource() }, indication = null) { onMenu(false) },
    ) {
        Column {
            Art(product, look, artHigh, off, clock, still, onClose)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 9.dp, bottom = 12.dp)) {
                Box(
                    Modifier.line(0, clock, off, still).border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape).padding(horizontal = 11.dp, vertical = 3.dp),
                ) { Txt(product.where, 11.5, Color.White) }
                Txt(product.title, 16, Color.White, bold = true, modifier = Modifier.line(1, clock, off, still).padding(top = 11.dp, bottom = 5.dp))
                product.points.forEachIndexed { nth, point ->
                    Row(Modifier.line(2 + nth, clock, off, still).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Canvas(Modifier.padding(top = 2.dp).size(15.dp)) { stroke(look.tick, 2.6f, 5f to 12.5f, 9.5f to 17f, 19f to 7.5f) }
                        Txt(point, 13, Color.White)
                    }
                }
                Txt(
                    "Free and open source.\nBy Niccc2007, the developer of FDNT.", 12.5, look.dim,
                    modifier = Modifier.line(5, clock, off, still).padding(top = 6.dp, bottom = 12.dp),
                )
                Row(Modifier.line(6, clock, off, still), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button("See ${product.label}", look.accent, look.on, Modifier.weight(1f), onSee)
                    if (pages.size > 1) Button(PromoTimes.nextLabel(page, pages.map { it.label }), Color.White.copy(alpha = 0.11f), Color.White, Modifier.weight(1f), onNext)
                }
                Row(Modifier.line(7, clock, off, still).fillMaxWidth().padding(top = 7.dp).heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { if (pages.size > 1) Dots(page, pages.size, look.accent, pos) }
                    Row(
                        Modifier.clip(CircleShape).clickable { onMenu(!menu) }.padding(start = 10.dp, top = 7.dp, bottom = 7.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Txt("Don't show", 12.5, look.dim)
                        Canvas(Modifier.size(12.dp)) { stroke(look.dim, 2.4f, 6f to 9f, 12f to 15f, 18f to 9f) }
                    }
                }
            }
        }
        if (menu) {
            Column(
                Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 46.dp).width(186.dp)
                    .clip(RoundedCornerShape(14.dp)).background(look.menu)
                    .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(14.dp)).padding(6.dp),
            ) {
                Choice("Not now", "Back in 2 weeks") { onLeave(Leave.LATER) }
                Choice("Don't show again", null) { onLeave(Leave.NEVER) }
            }
        }
    }
}

@Composable
private fun Dots(page: Int, count: Int, accent: Color, pos: () -> Float) =
    Canvas(Modifier.width((7 * count + 14 + 7 * (count - 1)).dp).height(7.dp).semantics { contentDescription = "Page ${page + 1} of $count" }) {
        var x = 0f
        for (n in 0 until count) {
            val w = PromoMotion.dot(n, pos())
            val wide = (7 + 14 * w).dp.toPx()
            drawRoundRect(if (w > 0.5f) accent else Color.White.copy(alpha = 0.2f), Offset(x, 0f), Size(wide, size.height), CornerRadius(size.height / 2))
            x += wide + 7.dp.toPx()
        }
    }

@Composable
private fun Choice(text: String, detail: String?, onClick: () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 8.dp)) {
        Txt(text, 13.5, Color.White)
        if (detail != null) Txt(detail, 11.5, Color.White.copy(alpha = 0.7f))
    }

@Composable
private fun Button(label: String, fill: Color, ink: Color, modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.heightIn(min = 42.dp).clip(CircleShape).background(fill).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Txt(label, 13.5, ink, bold = true, oneLine = true)
    }

/** The picture end of a page: the product's own screen turning in a frame, its mark, its name, and the X. */
@Composable
private fun Art(product: PcProduct, look: Look, high: Dp, off: () -> Float, clock: () -> Float, still: Boolean, onClose: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(high).clipToBounds()) {
        val idle = if (still) null else rememberInfiniteTransition()
        val drift = idle?.animateFloat(0f, 1f, infiniteRepeatable(tween(3_000, easing = FastOutSlowInEasing), RepeatMode.Reverse))
        val shot = painterResource(if (product == PcProduct.PEEK) "promo/peek.jpg" else "promo/reddot.jpg")
        val wide = 324.dp * 1.18f
        Image(
            shot, null, contentScale = ContentScale.FillBounds,
            modifier = Modifier.align(Alignment.TopStart).offset(x = 46.dp, y = 40.dp)
                .graphicsLayer {
                    val here = if (still) 1f else PromoMotion.came(clock(), 0.12f, 0.7f)
                    val o = off()
                    val d = drift?.value ?: 0f
                    alpha = here
                    // It travels more than the card it is on, which is what gives it depth.
                    translationX = (o * 70f - 10f * d).dp.toPx()
                    translationY = ((1f - here) * 90f - 8f * d).dp.toPx()
                    rotationY = -16f + 3f * d + 10f * o
                    rotationX = 7f - 2f * d
                    rotationZ = 2f
                    cameraDistance = 14f
                }
                .anchored(wide, wide * (shot.intrinsicSize.height / shot.intrinsicSize.width))
                .clip(RoundedCornerShape(11.dp)),
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.42f to look.mid.copy(alpha = 0f), 0.98f to look.mid)))
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = 18.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val mark = Modifier.size(50.dp).graphicsLayer {
                val s = if (still) 1f else PromoMotion.pop(clock(), 0.3f, 0.5f)
                scaleX = s
                scaleY = s
                translationX = off() * 24.dp.toPx()
            }
            when (product) {
                PcProduct.PEEK -> PeekEye(mark.clip(RoundedCornerShape(12.dp)), look, idle)
                PcProduct.REDDOT -> RedDotMark(mark, look, idle)
            }
            Txt(
                product.label, 31, Color.White, bold = true,
                modifier = Modifier.padding(end = 4.dp).graphicsLayer { translationX = off() * 44.dp.toPx() }
                    .drawWithContent {
                        if (still) drawContent()
                        else clipRect(right = size.width * PromoMotion.came(clock(), 0.45f, 0.5f)) { this@drawWithContent.drawContent() }
                    },
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(9.dp).size(36.dp).clip(CircleShape).semantics { contentDescription = "Close" }.clickable(onClick = onClose),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Color.Black.copy(alpha = 0.44f))
                drawCircle(Color.White.copy(alpha = 0.18f), radius = size.minDimension / 2 - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                val a = size.width * 13f / 36f
                val b = size.width * 23f / 36f
                drawLine(Color.White, Offset(a, a), Offset(b, b), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(Color.White, Offset(b, a), Offset(a, b), 1.8.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

/** A size larger than the place it is in, held by its top left corner: a required size is centred on its place. */
private fun Modifier.anchored(w: Dp, h: Dp): Modifier = layout { measurable, _ ->
    val placed = measurable.measure(Constraints.fixed(w.roundToPx(), h.roundToPx()))
    layout(placed.width, placed.height) { placed.place(0, 0) }
}

/** RedDot's mark with the rings it sends out. */
@Composable
private fun RedDotMark(modifier: Modifier, look: Look, idle: InfiniteTransition?) {
    val rings = idle?.animateFloat(0f, 1f, infiniteRepeatable(tween(1_800, easing = LinearEasing)))
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val t = rings?.value ?: return@Canvas
            for (n in 0..1) {
                val w = (t + n * 0.5f) % 1f
                drawCircle(look.accent.copy(alpha = (1f - w) * 0.7f), size.minDimension / 2 * (0.7f + w * 0.9f), style = Stroke(2.dp.toPx()))
            }
        }
        Image(painterResource("promo/reddot_icon.png"), null, Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)))
    }
}

/** Peek's mark, from its own drawing (944 units square), blinking and looking about as it does on its home page. */
@Composable
private fun PeekEye(modifier: Modifier, look: Look, idle: InfiniteTransition?) {
    val lid: State<Float>? = idle?.animateFloat(
        1f, 1f,
        infiniteRepeatable(keyframes { durationMillis = 4_600; 1f at 4_300 using LinearEasing; 0.06f at 4_450 using LinearEasing; 1f at 4_600 }),
    )
    val gaze: State<Float>? = idle?.animateFloat(
        0f, 0f,
        infiniteRepeatable(
            keyframes {
                durationMillis = 9_000
                0f at 2_000 using FastOutSlowInEasing
                -70f at 2_250
                -70f at 3_400 using FastOutSlowInEasing
                0f at 3_650
                0f at 5_000 using FastOutSlowInEasing
                70f at 5_250
                70f at 6_400 using FastOutSlowInEasing
                0f at 6_650
            },
        ),
    )
    Canvas(modifier) {
        val k = size.width / 944f
        fun at(x: Float, y: Float) = Offset(x * k, y * k)
        val g = gaze?.value ?: 0f
        drawRect(Brush.verticalGradient(listOf(look.top, look.menu)))
        scale(1f, lid?.value ?: 1f, at(472f, 560f)) {
            drawCircle(Color.White, 320 * k, at(472f, 530f))
            drawCircle(look.bottom, 132 * k, at(472f + g, 460f))
            drawCircle(Color.White, 36 * k, at(532f + g, 406f))
        }
        drawRect(look.accent, at(0f, 560f), Size(size.width, 384 * k))
    }
}

/** A line through [points] on a 24 by 24 grid. */
private fun DrawScope.stroke(color: Color, wide: Float, vararg points: Pair<Float, Float>) {
    val u = size.width / 24f
    val path = Path().apply {
        points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * u, y * u) else lineTo(x * u, y * u) }
    }
    drawPath(path, color, style = Stroke(wide * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
