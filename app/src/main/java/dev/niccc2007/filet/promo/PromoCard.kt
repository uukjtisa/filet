package dev.niccc2007.filet.promo

import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.niccc2007.filet.R
import dev.niccc2007.filet.ui.reduceMotion
import dev.niccc2007.filet.ui.theme.FrauncesFamily
import kotlinx.coroutines.launch

/** What one page wears: its product's own colours, never the app's theme. */
private class Look(
    val top: Color, val mid: Color, val bottom: Color, val accent: Color, val on: Color,
    val dim: Color, val menu: Color, val tick: Color, val hue: Color,
)

@Composable
private fun lookOf(p: Product): Look = when (p) {
    Product.FDNT -> Look(
        colorResource(R.color.promo_fdnt_top), colorResource(R.color.promo_fdnt_mid), colorResource(R.color.promo_fdnt_bottom),
        colorResource(R.color.promo_fdnt_accent), colorResource(R.color.promo_fdnt_on), colorResource(R.color.promo_fdnt_dim),
        colorResource(R.color.promo_fdnt_menu), colorResource(R.color.promo_fdnt_tick), colorResource(R.color.promo_fdnt_hue),
    )
    Product.TRAWL -> Look(
        colorResource(R.color.promo_trawl_top), colorResource(R.color.promo_trawl_mid), colorResource(R.color.promo_trawl_bottom),
        colorResource(R.color.promo_trawl_accent), colorResource(R.color.promo_trawl_on), colorResource(R.color.promo_trawl_dim),
        colorResource(R.color.promo_trawl_menu), colorResource(R.color.promo_trawl_tick), colorResource(R.color.promo_trawl_hue),
    )
    Product.PEEK -> Look(
        colorResource(R.color.promo_peek_top), colorResource(R.color.promo_peek_mid), colorResource(R.color.promo_peek_bottom),
        colorResource(R.color.promo_peek_accent), colorResource(R.color.promo_peek_on), colorResource(R.color.promo_peek_dim),
        colorResource(R.color.promo_peek_menu), colorResource(R.color.promo_peek_tick), colorResource(R.color.promo_peek_hue),
    )
}

private fun shotOf(p: Product) = when (p) {
    Product.FDNT -> R.drawable.promo_fdnt
    Product.TRAWL -> R.drawable.promo_trawl
    Product.PEEK -> R.drawable.promo_peek
}

/** Width over height of each picture, which the drawing needs to size one wider than its place. */
private fun shapeOf(p: Product) = when (p) {
    Product.FDNT -> 800f / 502f
    Product.TRAWL -> 560f / 652f
    Product.PEEK -> 800f / 507f
}

private const val ARRIVES_MS = 1_500

/**
 * The card for the maker's other apps, a page for each product in its own colours.
 *
 * It stays until it is sent away: its X, Back, Don't show, or a flick down. The window is the
 * whole phone, so a card that is sent away goes on to the phone's real edge, and with animations
 * off ([reduceMotion]) it appears and goes without moving. [onSee] is told which page's See was
 * tapped; the card then leaves like any other way but Don't show again.
 */
@Composable
fun PromoDialog(pages: List<Product>, onSee: (Product) -> Unit, onLeave: (Leave) -> Unit) {
    if (pages.isEmpty()) return
    val still = reduceMotion()
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var going by remember { mutableStateOf(false) }
    // 0 is in its place, 1 is past the bottom edge.
    val fall = remember { Animatable(if (still) 0f else 1f) }
    // Everything on a card arrives by this one clock, each thing at its own moment.
    val arrive = remember { Animatable(if (still) 1f else 0f) }
    val looks = pages.map { lookOf(it) }
    val leave = { how: Leave, speed: Float ->
        if (!going) {
            going = true
            scope.launch {
                if (!still) fall.animateTo(1f, spring(1f, 130f, 0.002f), initialVelocity = speed.coerceAtLeast(0f))
                onLeave(how)
            }
        }
    }
    LaunchedEffect(Unit) {
        if (!still) {
            launch { fall.animateTo(0f, spring(0.78f, 170f)) }
            arrive.animateTo(1f, tween(ARRIVES_MS, easing = LinearEasing))
        }
    }
    LaunchedEffect(pager.currentPage) { menu = false }
    val whole = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    // STANDARD OK: the card is its own window, so it can turn and leave past the phone's real edge
    Dialog(onDismissRequest = { if (menu) menu = false else leave(Leave.LATER, 0f) }, properties = whole) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.run {
                // The card brings its own coming, going and shade.
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                setWindowAnimations(0)
                setDimAmount(0f)
            }
        }
        val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        BoxWithConstraints(
            Modifier.fillMaxSize().drawBehind {
                val there = (1f - fall.value).coerceIn(0f, 1f)
                drawRect(Color.Black, alpha = 0.66f * there)
                // The page's own colour on the dark around it, turning as one gives way to the next.
                val at = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, (pages.size - 1).toFloat())
                val lo = at.toInt()
                val hi = (lo + 1).coerceAtMost(pages.size - 1)
                val glow = lerp(looks[lo].hue, looks[hi].hue, at - lo)
                drawRect(
                    Brush.radialGradient(
                        listOf(glow.copy(alpha = 0.34f * there), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.46f),
                        radius = size.maxDimension * 0.6f,
                    )
                )
            }
        ) {
            val high = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            HorizontalPager(
                state = pager,
                beyondViewportPageCount = 1,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxSize().draggable(
                    rememberDraggableState { by ->
                        // Down goes with the finger. Up only gives a little.
                        val give = PromoMotion.pullGive(fall.value, by)
                        if (!going) scope.launch { fall.snapTo((fall.value + by * give / high).coerceIn(-0.06f, 1f)) }
                    },
                    Orientation.Vertical,
                    enabled = !going,
                    onDragStopped = { speed ->
                        if (PromoMotion.sendsAway(fall.value, speed)) leave(Leave.LATER, speed / high)
                        else fall.animateTo(0f, spring(0.78f, 170f), initialVelocity = speed / high)
                    },
                ),
            ) { page ->
                // How far this page is from the front, in pages: 1 is just off to the right.
                val off = { if (still) 0f else page - pager.currentPage - pager.currentPageOffsetFraction }
                BoxWithConstraints(
                    Modifier.fillMaxWidth().windowInsetsPadding(insets).padding(horizontal = 20.dp, vertical = 8.dp)
                        // Only the page in front is read out, so a screen reader never walks into one beside it.
                        .then(if (page != pager.currentPage) Modifier.clearAndSetSemantics { } else Modifier)
                        .graphicsLayer {
                            val o = off()
                            translationY = fall.value * (high / 2 + size.height / 2 + 24.dp.toPx())
                            rotationY = PromoMotion.turn(o)
                            rotationZ = if (still) 0f else fall.value.coerceAtLeast(0f) * 4f
                            cameraDistance = 14f
                            scaleX = PromoMotion.size(o)
                            scaleY = scaleX
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    PromoPage(
                        product = pages[page],
                        look = looks[page],
                        page = page,
                        count = pages.size,
                        nextLabel = PromoRule.nextLabel(page, pages),
                        pos = { pager.currentPage + pager.currentPageOffsetFraction },
                        off = off,
                        clock = { arrive.value * ARRIVES_MS / 1000f },
                        still = still,
                        // The picture gives up height before the words do, so a short screen scrolls the words last.
                        artHigh = (maxHeight * 0.36f).coerceIn(88.dp, 196.dp),
                        menu = menu && pager.currentPage == page,
                        onMenu = { menu = it },
                        onClose = { leave(Leave.LATER, 0f) },
                        onSee = {
                            onSee(pages[page])
                            leave(Leave.LATER, 0f)
                        },
                        onNext = {
                            val to = PromoMotion.after(page, pages.size)
                            scope.launch {
                                if (still) pager.scrollToPage(to) else pager.animateScrollToPage(to, animationSpec = spring(0.86f, 230f))
                            }
                        },
                        onLeave = { leave(it, 0f) },
                    )
                }
            }
        }
    }
}

/** One line of a page: it comes in after the one above it, and trails a little when the page is swiped. */
private fun Modifier.line(nth: Int, clock: () -> Float, off: () -> Float, still: Boolean): Modifier =
    if (still) this else graphicsLayer {
        val here = PromoMotion.came(clock(), 0.38f + nth * 0.055f, 0.45f)
        alpha = here
        translationY = (1f - here) * 18.dp.toPx()
        translationX = off() * (20 + nth * 9).dp.toPx()
    }

@Composable
private fun PromoPage(
    product: Product,
    look: Look,
    page: Int,
    count: Int,
    nextLabel: String,
    pos: () -> Float,
    off: () -> Float,
    clock: () -> Float,
    still: Boolean,
    artHigh: Dp,
    menu: Boolean,
    onMenu: (Boolean) -> Unit,
    onClose: () -> Unit,
    onSee: () -> Unit,
    onNext: () -> Unit,
    onLeave: (Leave) -> Unit,
) {
    val shape = MaterialTheme.shapes.extraLarge
    Box(
        Modifier.widthIn(max = 380.dp).fillMaxWidth().clip(shape)
            .background(Brush.verticalGradient(0f to look.top, 0.46f to look.mid, 1f to look.bottom))
            .border(1.dp, Color.White.copy(alpha = 0.11f), shape)
    ) {
        Column {
            PromoArt(product, look, artHigh, off, clock, still, onClose)
            val scroll = rememberScrollState()
            // Only where it does not fit, else it would keep the finger that sends the card away.
            Column(Modifier.verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(start = 18.dp, end = 18.dp, top = 9.dp, bottom = 12.dp)) {
                Text(
                    product.where,
                    fontSize = 11.5.sp,
                    color = Color.White,
                    modifier = Modifier.line(0, clock, off, still)
                        .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape).padding(horizontal = 11.dp, vertical = 3.dp),
                )
                Text(
                    product.title,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.line(1, clock, off, still).semantics { heading() }.padding(top = 11.dp, bottom = 5.dp),
                )
                product.points.forEachIndexed { nth, point ->
                    Row(
                        Modifier.line(2 + nth, clock, off, still).padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Canvas(Modifier.padding(top = 2.dp).size(15.dp)) { tick(look.tick) }
                        Text(point, fontSize = 13.sp, lineHeight = 18.sp, color = Color.White)
                    }
                }
                Text(
                    product.note + "\nBy Niccc2007, the developer of Filet.",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = look.dim,
                    modifier = Modifier.line(5, clock, off, still).padding(top = 7.dp, bottom = 14.dp),
                )
                Row(Modifier.line(6, clock, off, still), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("See ${product.label}", look.accent, look.on, still, Modifier.weight(1f), onSee)
                    if (count > 1) {
                        Pill(nextLabel, Color.White.copy(alpha = 0.11f), Color.White, still, Modifier.weight(1f), onNext)
                    }
                }
                Row(
                    Modifier.line(7, clock, off, still).fillMaxWidth().padding(top = 7.dp).heightIn(min = 38.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (count > 1) {
                            Canvas(
                                Modifier.width((7 * count + 14 + 7 * (count - 1)).dp).height(7.dp)
                                    .semantics { contentDescription = "Page ${page + 1} of $count" }
                            ) {
                                var x = 0f
                                for (n in 0 until count) {
                                    val w = PromoMotion.dot(n, pos())
                                    val wide = (7 + 14 * w).dp.toPx()
                                    drawRoundRect(
                                        if (w > 0.5f) look.accent else Color.White.copy(alpha = 0.2f),
                                        Offset(x, 0f), Size(wide, size.height), CornerRadius(size.height / 2),
                                    )
                                    x += wide + 7.dp.toPx()
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.clip(CircleShape).clickable(role = Role.Button) { onMenu(!menu) }.padding(start = 10.dp, top = 9.dp, bottom = 9.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text("Don't show", fontSize = 12.5.sp, color = look.dim)
                        Canvas(Modifier.size(12.dp)) { chevron(look.dim) }
                    }
                }
            }
        }
        if (menu) {
            // A tap anywhere else on the card closes it.
            Box(
                Modifier.matchParentSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onMenu(false) }
            )
            Column(
                Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 46.dp).widthIn(min = 186.dp)
                    .clip(RoundedCornerShape(14.dp)).background(look.menu)
                    .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(14.dp)).padding(6.dp)
            ) {
                MenuItem("Not now", "Back in 2 weeks") { onMenu(false); onLeave(Leave.LATER) }
                MenuItem("Don't show again", null) { onMenu(false); onLeave(Leave.NEVER) }
            }
        }
    }
}

@Composable
private fun MenuItem(text: String, detail: String?, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 11.dp, vertical = 9.dp)
    ) {
        Text(text, fontSize = 13.5.sp, color = Color.White)
        if (detail != null) Text(detail, fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.7f))
    }
}

@Composable
private fun Pill(label: String, bg: Color, fg: Color, still: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    val press by animateFloatAsState(if (down && !still) 0.95f else 1f, spring(stiffness = 600f), label = "press")
    Box(
        modifier.graphicsLayer {
            scaleX = press
            scaleY = press
        }.heightIn(min = 42.dp).clip(CircleShape).background(bg)
            .clickable(interactionSource = src, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = fg, textAlign = TextAlign.Center)
    }
}

/** The picture end of a page: the product's own screen turning in a frame, its mark, its name, and the X. */
@Composable
private fun PromoArt(
    product: Product,
    look: Look,
    high: Dp,
    off: () -> Float,
    clock: () -> Float,
    still: Boolean,
    onClose: () -> Unit,
) {
    // Clipped: the picture is larger than its place and moves about in it.
    Box(Modifier.fillMaxWidth().height(high).clipToBounds()) {
        // ENDLESS: while the page is in front of the person, and never with reduced motion
        val idle = if (still) null else rememberInfiniteTransition(label = "idle")
        val drift = idle?.animateFloat(0f, 1f, infiniteRepeatable(tween(3_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "drift")
        // A light over the picture: a second of it, then five of nothing.
        val light = idle?.animateFloat(
            0f, 1f,
            infiniteRepeatable(keyframes { durationMillis = 6_000; 0f at 1_200 using LinearEasing; 1f at 2_300; 1f at 6_000 }),
            label = "light",
        )
        val trawl = product == Product.TRAWL
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth * (if (trawl) 0.86f else 1.18f)
            Image(
                painterResource(shotOf(product)),
                null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopStart,
                modifier = Modifier
                    .offset(x = maxWidth * (if (trawl) 0.25f else 0.09f), y = 24.dp)
                    .requiredWidth(wide).requiredHeight(wide / shapeOf(product))
                    .clip(RoundedCornerShape(11.dp))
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
                    .drawWithContent {
                        drawContent()
                        val l = light?.value ?: 0f
                        if (l > 0f && l < 1f) {
                            val x = size.width * (l * 1.8f - 0.4f)
                            val band = size.width * 0.16f
                            drawRect(
                                Brush.linearGradient(
                                    listOf(Color.Transparent, Color.White.copy(alpha = 0.18f), Color.Transparent),
                                    Offset(x - band, 0f), Offset(x + band, band),
                                )
                            )
                        }
                    },
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.42f to look.mid.copy(alpha = 0f), 0.98f to look.mid)))
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = 18.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val mark = Modifier.size(50.dp).graphicsLayer {
                // Past its size and back.
                val s = if (still) 1f else PromoMotion.pop(clock(), 0.3f, 0.5f)
                scaleX = s
                scaleY = s
                translationX = off() * 24.dp.toPx()
            }.clip(RoundedCornerShape(12.dp))
            when (product) {
                Product.FDNT -> Image(painterResource(R.drawable.promo_filet_icon), null, mark)
                Product.TRAWL -> Image(painterResource(R.drawable.promo_trawl_icon), null, mark)
                Product.PEEK -> PeekEye(mark, look, still)
            }
            Text(
                product.label,
                fontSize = 33.sp,
                lineHeight = 36.sp,
                fontWeight = if (trawl) FontWeight.SemiBold else FontWeight.Bold,
                fontFamily = if (trawl) FrauncesFamily else FontFamily.Default,
                letterSpacing = (-1.1).sp,
                color = Color.White,
                modifier = Modifier.padding(end = 4.dp)
                    .graphicsLayer { translationX = if (still) 0f else off() * 44.dp.toPx() }
                    .drawWithContent {
                        if (still) drawContent()
                        else clipRect(right = size.width * PromoMotion.came(clock(), 0.45f, 0.5f)) { this@drawWithContent.drawContent() }
                    },
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(4.dp).size(48.dp).clip(CircleShape)
                .semantics { contentDescription = "Close" }.clickable(role = Role.Button, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(36.dp)) {
                drawCircle(Color.Black.copy(alpha = 0.44f))
                drawCircle(Color.White.copy(alpha = 0.18f), radius = size.minDimension / 2 - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                val a = size.width * 13f / 36f
                val b = size.width * 23f / 36f
                val stroke = 1.8.dp.toPx()
                drawLine(Color.White, Offset(a, a), Offset(b, b), stroke, StrokeCap.Round)
                drawLine(Color.White, Offset(b, a), Offset(a, b), stroke, StrokeCap.Round)
            }
        }
    }
}

/** Peek's mark, from its own drawing (944 units square), blinking and looking about as it does on its home page. */
@Composable
private fun PeekEye(modifier: Modifier, look: Look, still: Boolean) {
    // ENDLESS: while the page is in front of the person, and never with reduced motion
    val blink = if (still) null else rememberInfiniteTransition(label = "eye")
    val lid = blink?.animateFloat(
        1f, 1f,
        infiniteRepeatable(
            keyframes {
                durationMillis = 4_600
                1f at 4_300 using LinearEasing
                0.06f at 4_450 using LinearEasing
                1f at 4_600
            }
        ),
        label = "lid",
    )
    val gaze = blink?.animateFloat(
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
            }
        ),
        label = "look",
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

private fun androidx.compose.ui.graphics.drawscope.DrawScope.tick(color: Color) {
    val u = size.width / 24f
    val path = Path().apply {
        moveTo(5f * u, 12.5f * u)
        lineTo(9.5f * u, 17f * u)
        lineTo(19f * u, 7.5f * u)
    }
    drawPath(path, color, style = Stroke(2.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.chevron(color: Color) {
    val u = size.width / 24f
    val path = Path().apply {
        moveTo(6f * u, 9f * u)
        lineTo(12f * u, 15f * u)
        lineTo(18f * u, 9f * u)
    }
    drawPath(path, color, style = Stroke(2.4f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
