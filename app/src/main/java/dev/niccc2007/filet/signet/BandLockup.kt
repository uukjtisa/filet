package dev.niccc2007.filet.signet

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.niccc2007.filet.icons.AppIconSwitch
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The icon's box: its 108-unit canvas at a size where the default icon's folder is as big as the
 * band's mock draws it (46 dp across, inside the drawable's own 0.8 scale and margins).
 */
private val ICON_BOX = 82.dp

/** How tall [BandLockup] is, for a band deciding whether it has the room. */
val LOCKUP_DP = ICON_BOX

/** The arrival plays once per process, like the opening; after that the band starts settled. */
private object Arrival {
    @Volatile
    var played = false
}

/**
 * Filet in one-handed mode's band: the picked app icon and the traced name, arriving on the
 * opening's own timeline, then idling (the icon floats, its front breathes, a light crosses the
 * name, the letters wave) and answering a touch:
 *  - a tap on the icon opens it, and three files hop out from between its back and its front;
 *  - a drag on the icon tugs it, and a spring takes it home;
 *  - a tap on a letter makes it jump while its outline is traced again;
 *  - a hold on the name plays the arrival again.
 *
 * Motion is [LockupMotion]'s. Drawing is the opening's own ([IconArt], [NamePath.draw]), so the
 * band shows the same mark the opening does, in whatever design and colour are picked.
 *
 * It idles for twenty seconds, then rests until it is touched or the band opens again.
 *
 * It runs only while [live] (the band is open) and the app is on screen; with the phone's
 * animations off it is drawn settled and still, and answers nothing. A screen reader skips it:
 * it is a mark, not a control.
 */
@Composable
fun BandLockup(live: () -> Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val choice = remember { AppIconSwitch.current(context) }
    val art = remember(choice) { IntroArt.load(context, choice) }
    val light = colorResource(IntroArt.lightOf(choice.colour))
    val ink = MaterialTheme.colorScheme.onSurface
    val colors = Filet.colors
    val still = remember { LaunchIntro.animationsOff(context) }
    val name = remember(density) {
        NamePath.of(
            context, IntroMotion.NAME,
            textPx = with(density) { 40.sp.toPx() },
            strokePx = with(density) { 1.3.dp.toPx() },
            risePx = with(density) { 11.8.dp.toPx() },
        )
    }

    // One clock, in ms from the start of the arrival; the idle and the touches read it too.
    val clock = remember {
        val first = !still && !Arrival.played
        Arrival.played = true
        mutableFloatStateOf(if (first) 0f else LockupMotion.SETTLED_AT)
    }
    val touches = remember { Touches() }
    val tug = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scope = rememberCoroutineScope()

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    // Through the latest [live], never the first: a pane has one band per page, and this mark
    // stays composed when the page changes. Bug identified here: the remembered derivation kept
    // reading the first page's band, so a page left with its band closed (scrolled away) during
    // the arrival paused the clock for good, and the name stopped at the tip of its first stroke.
    val liveNow = rememberUpdatedState(live)
    val shown by remember { derivedStateOf { liveNow.value() } }
    val running = !still && shown && state.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        fun idle() = clock.floatValue - LockupMotion.SETTLED_AT
        fun startAgain() {
            touches.shift(-idle())
            clock.floatValue = LockupMotion.SETTLED_AT
        }
        // The band has just opened, or the app has come back to it.
        if (idle() > 0f) startAgain()
        // ENDLESS: twenty seconds of idling at a time; at rest it waits for a touch and asks for no frame
        while (isActive) {
            var last = 0L
            // logo's still moving. let it finish
            while (!LockupMotion.resting(idle())) {
                withFrameNanos { now ->
                    if (last != 0L) clock.floatValue = IntroMotion.step(clock.floatValue, (now - last) / 1_000_000f)
                    last = now
                }
            }
            // A touch while it was settling counts too. A hold sets the clock back to the arrival
            // itself, and then there is nothing to start again.
            snapshotFlow { !LockupMotion.resting(idle()) || touches.lastAt > LockupMotion.SETTLED_AT + LockupMotion.IDLE_MS }.first { it }
            if (LockupMotion.resting(idle())) startAgain()
        }
    }

    val px = density.density
    // STANDARD OK: the files are part of the mark's artwork, like the icon's own colours (which come from its drawable, not the theme): paper is off-white in every theme, and the hairline below keeps it apart from a light ground.
    val paper = Color(0xFFE8E6E1)
    val edge = colors.fg3
    val inside = remember(art, edge) {
        IconInside(
            front = {
                val t = clock.floatValue
                val since = t - touches.openedAt
                when {
                    LockupMotion.opening(since) -> LockupMotion.open(since)
                    LockupMotion.settled(t) -> LockupMotion.breathe(t - LockupMotion.SETTLED_AT)
                    else -> 1f
                }
            },
            between = {
                val since = clock.floatValue - touches.openedAt
                val u = size.width / 108f
                // The drawable's own 0.8 about the middle, so the files sit where its folder does.
                scale(0.8f, 0.8f, center) {
                    for (i in LockupMotion.PAPERS.indices) {
                        val hop = LockupMotion.hop(since, i)
                        if (hop.alpha <= 0f) continue
                        val r = LockupMotion.PAPERS[i]
                        val x = r[0]
                        val y = r[1]
                        val w = r[2]
                        val h = r[3]
                        val foot = Offset((x + w / 2f) * u, (y + h) * u)
                        translate(0f, -hop.lift * LockupMotion.HOP_UNITS * u) {
                            rotate(hop.turn, foot) {
                                val corner = CornerRadius(LockupMotion.PAPER_CORNER * u)
                                drawRoundRect(paper.copy(alpha = hop.alpha), Offset(x * u, y * u), Size(w * u, h * u), corner)
                                // A hairline, so a file still reads as one on a light ground.
                                drawRoundRect(
                                    edge.copy(alpha = 0.45f * hop.alpha), Offset(x * u, y * u), Size(w * u, h * u), corner,
                                    style = Stroke(width = 1.dp.toPx() / 0.8f),
                                )
                            }
                        }
                    }
                }
            },
        )
    }

    Row(modifier.clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
        val slop = LocalViewConfiguration.current.touchSlop
        IconArt(
            art, choice.design, light,
            modifier = Modifier
                .size(ICON_BOX)
                .graphicsLayer {
                    val t = clock.floatValue
                    val lift = if (LockupMotion.settled(t)) LockupMotion.float(t - LockupMotion.SETTLED_AT) * LockupMotion.FLOAT_DP else 0f
                    translationX = tug.value.x * px
                    translationY = (tug.value.y - lift) * px
                    rotationZ = LockupMotion.tugTurn(tug.value.x)
                }
                .pointerInput(still) {
                    if (still) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var moved = false
                        var travel = Offset.Zero
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            travel += change.positionChange()
                            if (!moved && travel.getDistance() > slop) moved = true
                            if (moved) touches.lastAt = clock.floatValue
                            if (moved) {
                                change.consume()
                                val (x, y) = LockupMotion.tug(travel.x / px, travel.y / px)
                                scope.launch { tug.snapTo(Offset(x, y)) }
                            }
                        }
                        if (moved) {
                            scope.launch {
                                tug.animateTo(Offset.Zero, spring(LockupMotion.SPRING_RATIO, LockupMotion.SPRING_STIFFNESS))
                            }
                        } else {
                            touches.openedAt = clock.floatValue
                            touches.lastAt = clock.floatValue
                        }
                    }
                },
            inside = inside,
        ) { clock.floatValue }
        Spacer(Modifier.width(3.dp))
        Canvas(
            Modifier
                // The name's box keeps room below for a rising letter; lift it to sit level.
                .offset(y = with(density) { (-name.rise / 2f).toDp() })
                .size(with(density) { name.width.toDp() }, with(density) { name.height.toDp() })
                .pointerInput(still) {
                    if (still) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var lifted: androidx.compose.ui.input.pointer.PointerInputChange? = null
                        var moved = false
                        // The pointer scope's own timeout: the finger is still watched while it runs.
                        // A finger that moves is dragging the band, not holding the name, however
                        // long it takes.
                        val inTime = withTimeoutOrNull(LockupMotion.HOLD_MS) {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    lifted = change
                                    break
                                }
                                if ((change.position - down.position).getDistance() > slop) {
                                    moved = true
                                    break
                                }
                            }
                        }
                        val up = lifted
                        if (moved) {
                            // Left to the band.
                        } else if (inTime == null) {
                            // Held: the whole arrival again.
                            touches.reset()
                            clock.floatValue = 0f
                        } else if (up != null && (up.position - down.position).getDistance() <= slop) {
                            // The letter nearest the tap.
                            val i = name.letters.indices.minByOrNull { kotlin.math.abs(name.letters[it].footX - down.position.x) }
                            if (i != null) touches.pokedAt[i] = clock.floatValue
                            touches.lastAt = clock.floatValue
                        }
                    }
                },
        ) {
            val t = clock.floatValue
            val idle = t - LockupMotion.SETTLED_AT
            val settled = LockupMotion.settled(t)
            if (!settled && IntroMotion.letterTrace(t, 0) <= 0f) return@Canvas
            val sheen = if (settled) LockupMotion.sheen(idle) else IntroMotion.sheen(t)
            drawIntoCanvas { c ->
                name.draw(c.nativeCanvas, light, ink, sheen) { i, pose ->
                    if (!settled) {
                        pose.trace = IntroMotion.letterTrace(t, i)
                        pose.fill = IntroMotion.letterFill(t, i)
                        pose.outline = 1f - pose.fill
                        pose.drop = (1f - IntroMotion.letterRise(t, i)) * name.rise
                    } else {
                        pose.drop = -LockupMotion.wave(idle, i) * LockupMotion.WAVE_DP * px
                    }
                    val since = t - touches.pokedAt[i]
                    LockupMotion.retrace(since)?.let { trace ->
                        val poke = LockupMotion.poke(since)
                        pose.drop -= poke.liftDp * px
                        pose.turn = poke.turn
                        pose.trace = trace
                        pose.outline = 1f
                    }
                }
            }
        }
    }
}

/** When the icon was last opened and each letter last tapped, on the lockup's clock. */
private class Touches {
    var openedAt = NEVER
    val pokedAt = FloatArray(IntroMotion.NAME.length) { NEVER }

    /** The last touch of any kind. A state, so a mark at rest can wait for it. */
    var lastAt by mutableFloatStateOf(NEVER)

    fun shift(by: Float) {
        lastAt += by
        openedAt += by
        for (i in pokedAt.indices) pokedAt[i] += by
    }

    fun reset() {
        lastAt = NEVER
        openedAt = NEVER
        pokedAt.fill(NEVER)
    }

    companion object {
        const val NEVER = -1e7f
    }
}
