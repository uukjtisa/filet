package dev.niccc2007.filet.playback

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.reduceMotion
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VPath
import kotlin.math.ceil
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The banner alive: the wall's rows drifting, and one song at a time sliding in over it. Edit
 * Music › All Music › Options chooses it (Style: Moving); Still is [MosaicBanner] as it always was.
 *
 * Decision: every moving part is a layer whose offset changes, never a redraw and never a
 * recomposition per frame. A row is drawn once, wider than the screen by one turn of its covers,
 * and slid by its layer; the slow clock that slides it is read only inside the layers, so a tick
 * re-places them and touches nothing else. The clock runs at about thirty ticks a second rather
 * than every frame: the rows move a few pixels a second, a step that fine is not seen, and a
 * banner that sits on screen for minutes should not wake the display at its full rate for it.
 */

/** The moving wall's rows and their height: four rows of 52 dp, seven covers across a phone. */
private const val ROWS = 4
private val TILE = 52.dp

/**
 * How long each row takes, in the approved mock, to slide by two turns of seven covers. The rows
 * here hold however many covers the library gives them, so the speed is kept rather than the
 * time: see [loopMs].
 */
private val TURNS_MS = longArrayOf(80_000, 95_000, 110_000, 125_000)
private const val MOCK_TURN = 7

/** One turn of a row of [n] covers, at the mock's speed for that row. */
private fun loopMs(row: Int, n: Int): Long = TURNS_MS[row % TURNS_MS.size] * n / (2 * MOCK_TURN)

/** A song slides in this often, holds this long, and takes these to come and go. */
private const val SLIDE_EVERY_MS = 5_200L
private const val SLIDE_HOLD_MS = 3_600L
private const val SLIDE_IN_MS = 550
private const val SLIDE_OUT_MS = 380

/** The slow clock's step: about thirty ticks a second. */
private const val TICK_MS = 24L

private val EaseOutBack = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
private val EaseIn = CubicBezierEasing(0.42f, 0f, 1f, 1f)
private val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/**
 * Milliseconds of motion, advancing only while [live]: held when the banner is covered, and
 * stopped with the frame clock when Filet is in the background or the banner has scrolled away
 * (its item is gone, and this with it).
 */
@Composable
internal fun rememberWallClock(live: Boolean): LongState {
    val ms = remember { mutableLongStateOf(0L) }
    LaunchedEffect(live) {
        if (!live) return@LaunchedEffect
        var last = -1L
        while (true) {
            withFrameMillis { t ->
                // A long gap (the screen was off) is not a jump across the wall.
                if (last >= 0) ms.longValue += (t - last).coerceAtMost(100)
                last = t
            }
            delay(TICK_MS)
        }
    }
    return ms
}

/**
 * The wall as rows drifting the opposite way to each other, at the wall's faintness and under
 * its fade, with [songs] sliding in at the top right one at a time.
 *
 * Each row holds its own covers - every fourth of the wall's - so no cover is beside itself and
 * none is in two rows at once.
 */
@Composable
internal fun LivingWall(
    mosaic: Mosaic,
    modifier: Modifier,
    shown: () -> Float,
    songs: List<VPath>,
    cards: TrackCards?,
    onSong: (VPath) -> Unit,
    live: Boolean,
    cardTop: Dp,
) {
    val ground = MaterialTheme.colorScheme.background
    val clock = rememberWallClock(live)
    val rows = remember(mosaic.tiles) {
        List(ROWS) { r -> mosaic.tiles.filterIndexed { i, _ -> i % ROWS == r } }.filter { it.isNotEmpty() }
    }
    Box(modifier.clipToBounds().drawWithContent { drawContent(); drawRect(wallFade(ground)) }) {
        rows.forEachIndexed { r, row -> DriftRow(row, r, clock, shown) }
        if (cards != null && songs.isNotEmpty()) SongSlide(songs, cards, live, cardTop, onSong)
    }
}

/**
 * One row, drawn once at the screen's width plus one turn of its covers, and slid by its layer
 * through that turn and back to the start, which looks the same: the covers repeat at the turn.
 */
@Composable
private fun DriftRow(tiles: List<ImageBitmap>, row: Int, clock: LongState, shown: () -> Float) {
    val period = loopMs(row, tiles.size).coerceAtLeast(1L)
    val leftward = row % 2 == 0
    Canvas(
        Modifier.layout { measurable, constraints ->
            val tile = TILE.roundToPx()
            val view = constraints.maxWidth
            val turn = tiles.size * tile
            val placeable = measurable.measure(Constraints.fixed(view + turn, tile))
            layout(view, tile) {
                placeable.placeWithLayer(0, row * tile) {
                    val phase = (clock.longValue % period) / period.toFloat()
                    translationX = -turn * (if (leftward) phase else 1f - phase)
                    alpha = TILE_ALPHA * shown()
                }
            }
        },
    ) {
        val side = size.height
        val px = ceil(side).toInt() + 1
        val count = ceil(size.width / side).toInt()
        for (k in 0 until count) {
            drawImage(
                tiles[k % tiles.size],
                dstOffset = IntOffset((k * side).toInt(), 0),
                dstSize = IntSize(px, px),
            )
        }
    }
}

/**
 * One song at a time, sliding in at the top right over the wall: its cover, "From your songs", its
 * name and who made it, and the play mark. A tap plays it ([onSong]). Songs without a cover are
 * passed over: a grey square sliding in says nothing about the library.
 *
 * A floating card (FILET-STANDARD §5): `high`, 14 dp corners, an 8 dp shadow.
 */
@Composable
private fun BoxScope.SongSlide(songs: List<VPath>, cards: TrackCards, live: Boolean, top: Dp, onSong: (VPath) -> Unit) {
    val colors = Filet.colors
    val density = LocalDensity.current
    var showing by remember { mutableStateOf<Pair<VPath, TrackCard>?>(null) }
    var tappable by remember { mutableStateOf(false) }
    val x = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    val play by rememberUpdatedState(onSong)
    LaunchedEffect(songs, live) {
        if (!live) return@LaunchedEffect
        val order = songs.shuffled()
        var next = 0
        val offRight = with(density) { (232.dp + 16.dp).toPx() }
        val offLeft = with(density) { -36.dp.toPx() }
        while (true) {
            var picked: Pair<VPath, TrackCard>? = null
            for (tries in 0 until 8) {
                val path = order[next++ % order.size]
                val card = runCatching { cards.warm(path) }.getOrNull()
                if (card?.art != null) { picked = path to card; break }
            }
            if (picked == null) { delay(SLIDE_EVERY_MS); continue }
            showing = picked
            x.snapTo(offRight)
            alpha.snapTo(0f)
            tappable = true
            coroutineScope {
                launch { x.animateTo(0f, tween(SLIDE_IN_MS, easing = EaseOutBack)) }
                launch { alpha.animateTo(1f, tween(450, easing = EaseOutBack)) }
            }
            delay(SLIDE_HOLD_MS - SLIDE_IN_MS)
            tappable = false
            coroutineScope {
                launch { x.animateTo(offLeft, tween(SLIDE_OUT_MS, easing = EaseIn)) }
                launch { alpha.animateTo(0f, tween(320, easing = EaseIn)) }
            }
            delay(SLIDE_EVERY_MS - SLIDE_HOLD_MS - SLIDE_OUT_MS)
        }
    }
    val (path, card) = showing ?: return
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .align(Alignment.TopEnd)
            .padding(top = top, end = 12.dp)
            .widthIn(max = 232.dp)
            .graphicsLayer {
                translationX = x.value
                this.alpha = alpha.value
            }
            .shadow(8.dp, shape)
            .clip(shape)
            .background(colors.high)
            .clickable(enabled = tappable) { play(path) }
            .padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        CoverWell(card, size = 46.dp, corner = 10.dp)
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                "FROM YOUR SONGS",
                fontSize = 9.5.sp,
                letterSpacing = 0.8.sp,
                color = colors.accent,
                maxLines = 1,
            )
            Text(
                card.title,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            card.artist?.let {
                Text(it, fontSize = 10.5.sp, color = colors.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(colors.accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(FiletIcons.PlaySolid, "Play ${card.title}", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(10.dp))
        }
    }
}

/**
 * A page with one cover - an album - as its banner: the cover at the wall's faintness, under the
 * wall's fade, drifting and slowly zooming in and back (scale 1 to 1.1, a 3% and 2% drift, 22
 * seconds each way). Still when [moving] is off or Android's Remove animations is on.
 */
@Composable
fun CoverDrift(art: ImageBitmap?, modifier: Modifier, moving: Boolean, live: Boolean = true) {
    val ground = MaterialTheme.colorScheme.background
    val still = !moving || reduceMotion()
    val clock = rememberWallClock(live && !still)
    Box(modifier.clipToBounds().drawWithContent { drawContent(); drawRect(wallFade(ground)) }) {
        if (art != null) {
            Image(
                art, null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val t = if (still) 0f else EaseInOut.transform(pingPong(clock.longValue, DRIFT_MS))
                    // 1.12 first: the mock's cover overhangs the banner by 6% each side, so the
                    // drift never shows an edge.
                    val s = 1.12f * (1f + 0.1f * t)
                    scaleX = s
                    scaleY = s
                    translationX = -0.03f * size.width * t
                    translationY = 0.02f * size.height * t
                    alpha = TILE_ALPHA
                },
            )
        } else {
            Spacer(Modifier.fillMaxSize())
        }
    }
}

private const val DRIFT_MS = 22_000L

/** 0 to 1 over [half], then back over the next. */
private fun pingPong(ms: Long, half: Long): Float {
    val t = (ms % (2 * half)).toFloat() / half
    return if (t <= 1f) t else 2f - t
}
