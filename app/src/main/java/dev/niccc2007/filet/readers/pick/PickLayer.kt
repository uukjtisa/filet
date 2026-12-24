package dev.niccc2007.filet.readers.pick

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.marks.MarkLayer
import dev.niccc2007.filet.readers.marks.MarkPad
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.page.ReaderMail
import dev.niccc2007.filet.readers.page.ReaderState
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import kotlinx.coroutines.delay

/** Where the bar of a selection stands. One place to change it for every reader. */
internal enum class PickBar { BESIDE, FOOT }

internal val PICK_BAR = PickBar.BESIDE

/**
 * What a selection wears in every reader: two handles, and a bar with Highlight where the document
 * takes one, Copy, Select all and Share.
 *
 * Laid over the engine's page, which marks what is selected and says where it is; nothing here knows
 * what kind of document it is. It takes no touch but those on the handles and the bar.
 *
 * @param onward an end held at a side of the page brings the next one.
 */
@Composable
fun PickLayer(vm: BrowserViewModel, state: ReaderState, modifier: Modifier = Modifier, onward: Boolean = false, all: String = "Select all", marks: MarkPad? = null) {
    val p = state.picked
    if (p != null) {
        PickLayer(vm, p, state::ask, state::text, modifier, onward, all, onMark = marks?.takeIf { it.ready }?.let { pad ->
            {
                val box = floatArrayOf(p.left, p.top, p.right, p.bottom)
                state.marking { m ->
                    state.ask(DocOrder.Unpick)
                    if (m == null) vm.toast("Nothing to highlight") else pad.open = pad.add(m) to box
                }
            }
        })
    } else if (marks != null) {
        val hit = state.marked
        LaunchedEffect(hit) { if (hit != null) marks.open = hit.id to floatArrayOf(hit.left, hit.top, hit.right, hit.bottom) }
        // Gone once the page moves under it. What it stood at when it came is where it still belongs.
        val spot = state.place?.let { it.item to it.whole }
        val came = remember(marks.open?.first) { spot }
        LaunchedEffect(spot) { if (marks.open != null && spot != came) marks.open = null }
        MarkLayer(vm, marks, modifier)
    }
}

/** The same over pages the app draws itself: where [p] is, who takes the orders, and who has the text. [all]: what the middle button takes, where that is less than everything. */
@Composable
fun PickLayer(vm: BrowserViewModel, p: DocReport.Picked, ask: (DocOrder) -> Unit, text: ((String) -> Unit) -> Unit, modifier: Modifier = Modifier, onward: Boolean = false, all: String = "Select all", onMark: (() -> Unit)? = null) {
    val context = LocalContext.current
    val touch = LocalHapticFeedback.current
    LaunchedEffect(Unit) { touch.performHapticFeedback(HapticFeedbackType.LongPress) }
    BackHandler { ask(DocOrder.Unpick) }

    var held by remember { mutableStateOf<Boolean?>(null) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val room = IntSize(constraints.maxWidth, constraints.maxHeight)
        val cells = p.kind != DocReport.Picked.Kind.TEXT
        // it's two dots and a bar. took forever
        for (end in listOf(false, true)) {
            Handle(end, p, room, cells, onward, ask, busy = held == !end, onHeld = { held = if (it) end else null })
        }
        if (held == null && !p.moving) {
            Bar(p, room, PickText.label(p), all, marks = onMark != null && !cells) { act ->
                when (act) {
                    Act.MARK -> onMark?.invoke()
                    Act.ALL -> ask(DocOrder.PickAll)
                    Act.COPY -> text { t ->
                        if (t.isEmpty()) vm.toast("Nothing to copy") else vm.copyText(t, PickText.copied(t.length, ReaderMail.MOST_PICKED))
                        ask(DocOrder.Unpick)
                    }
                    Act.SHARE -> text { t ->
                        if (t.isEmpty()) vm.toast("Nothing to share")
                        else runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), null)) }
                            .onFailure { vm.toast("No app took it") }
                        ask(DocOrder.Unpick)
                    }
                }
            }
        }
    }
}

private enum class Act(val label: String, val icon: ImageVector) {
    MARK("Highlight", FiletIcons.Marker), COPY("Copy", FiletIcons.Copy), ALL("Select all", FiletIcons.SelectAll), SHARE("Share", FiletIcons.Share)
}

/** One end. It stays for as long as a finger is on it, wherever its end has gone. */
@Composable
private fun Handle(end: Boolean, p: DocReport.Picked, room: IntSize, cells: Boolean, onward: Boolean, ask: (DocOrder) -> Unit, busy: Boolean, onHeld: (Boolean) -> Unit) {
    val colors = Filet.colors
    val density = LocalDensity.current
    val now by rememberUpdatedState(p)
    val order by rememberUpdatedState(ask)
    val tell by rememberUpdatedState(onHeld)
    var mine by remember { mutableStateOf(false) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var side by remember { mutableStateOf(0) }
    // The handle moves under the finger, so what the finger does is counted on the screen, not on the handle.
    val own = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // Dragged past the other end, it is that end it holds.
    val at = PickText.end(p, end, mine)
    LaunchedEffect(side) {
        while (side != 0) {
            // hold it at the edge and it keeps going
            delay(EDGE_MS)
            order(DocOrder.Onward(side))
            delay(EDGE_MS / 2)
            order(DocOrder.Reach(end, finger.x, finger.y, done = false))
        }
    }
    if (at == null && !mine) return
    val spot = at ?: DocReport.Picked.End(finger.x, finger.y, 0f)
    val left = end == p.back
    val box = with(density) { TOUCH.toPx() }
    val x = spot.x * room.width - if (cells) box / 2 else if (left) box else 0f
    val y = spot.y * room.height - if (cells) box / 2 else 0f
    Box(
        Modifier
            .offset { IntOffset(x.toInt(), y.toInt()) }
            .size(TOUCH)
            .alpha(if (busy || p.moving && !mine) 0f else 1f)
            .onGloballyPositioned { own[0] = it }
            .pointerInput(end, room) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val from = PickText.end(now, end, false) ?: return@awaitEachGesture
                    // Where the finger is taken to point: into the line above the handle, or just inside a cell.
                    val inside = if (now.kind == DocReport.Picked.Kind.TEXT) 0f else 4.dp.toPx() * if (end) -1 else 1
                    var px = from.x * room.width + inside
                    var py = (from.y - from.height / 2) * room.height + inside
                    var sent = 0L
                    var was = own[0]?.localToRoot(down.position) ?: return@awaitEachGesture
                    var moved = false
                    fun reach(done: Boolean) {
                        finger = Offset((px / room.width).coerceIn(0f, 1f), (py / room.height).coerceIn(0f, 1f))
                        order(DocOrder.Reach(end, finger.x, finger.y, done))
                    }
                    // follow the finger until it's gone
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        val on = own[0]?.takeIf { it.isAttached }?.localToRoot(c.position) ?: was
                        val by = on - was
                        was = on
                        if (by != Offset.Zero) {
                            if (!moved) { moved = true; mine = true; tell(true) }
                            px += by.x
                            py += by.y
                        }
                        c.consume()
                        if (onward) side = if (px > room.width - EDGE.toPx()) 1 else if (px < EDGE.toPx()) -1 else 0
                        if (moved && c.uptimeMillis - sent >= 16) { sent = c.uptimeMillis; reach(false) }
                    }
                    side = 0
                    if (moved) reach(true)
                    mine = false
                    tell(false)
                }
            },
        contentAlignment = if (cells) Alignment.Center else if (left) Alignment.TopEnd else Alignment.TopStart,
    ) {
        if (cells) Box(Modifier.size(14.dp).clip(CircleShape).background(colors.accent).border(2.dp, Color.White, CircleShape))
        else Box(Modifier.size(19.dp).clip(if (left) RoundedCornerShape(50, 0, 50, 50) else RoundedCornerShape(0, 50, 50, 50)).background(colors.accent))
    }
}

@Composable
private fun Bar(p: DocReport.Picked, room: IntSize, label: String, all: String, marks: Boolean, onAct: (Act) -> Unit) {
    val colors = Filet.colors
    val density = LocalDensity.current
    val shape = RoundedCornerShape(14.dp)
    var own by remember { mutableStateOf(IntSize.Zero) }
    val at = with(density) {
        PickText.bar(PICK_BAR, floatArrayOf(p.left * room.width, p.top * room.height, p.right * room.width, p.bottom * room.height), room.width, room.height, own.width, own.height, gap = 12.dp.roundToPx(), handle = 34.dp.roundToPx(), side = 8.dp.roundToPx())
    }
    Row(
        Modifier
            .offset { IntOffset(at.first, at.second) }
            .onSizeChanged { own = it }
            // Its place isn't known before its size is.
            .alpha(if (own == IntSize.Zero) 0f else 1f)
            .clip(shape)
            .background(colors.high)
            .border(1.dp, colors.lineSoft, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (label.isNotEmpty()) Text(label, fontSize = 11.5.sp, color = colors.accent, maxLines = 1, modifier = Modifier.padding(start = 14.dp))
        // Four with their words are wider than a phone, so with Highlight the last one is its icon alone.
        Act.entries.filter { marks || it != Act.MARK }.forEachIndexed { i, act ->
            val bare = marks && act == Act.SHARE
            if (i > 0) Box(Modifier.width(1.dp).height(40.dp).background(colors.seam))
            Row(Modifier.clickable { onAct(act) }.height(40.dp).padding(horizontal = if (marks) 10.dp else 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(act.icon, if (bare) act.label else null, Modifier.size(16.dp), tint = colors.accent)
                if (!bare) Text(if (act == Act.ALL) all else act.label, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, modifier = Modifier.padding(start = 7.dp))
            }
        }
    }
}

private val TOUCH = 40.dp
private val EDGE = 22.dp
private const val EDGE_MS = 700L
