package dev.niccc2007.filet.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import dev.niccc2007.filet.desktop.Autostart
import dev.niccc2007.filet.desktop.HostService

/** Whether this launch opens in the tray with no window: a start with this computer that asks for it. Pure. */
fun startsInTray(args: Array<String>, trayAtStart: Boolean, traySupported: Boolean): Boolean =
    Autostart.FLAG in args && trayAtStart && traySupported

/** What the tray's card and menu say. Pure. */
object TrayWords {
    /** How long the card stays, unless a pointer is over it. */
    const val CARD_MS = 5_000

    /** `http://192.168.1.5:8322/` as `192.168.1.5:8322`. */
    fun hostPort(url: String): String = url.removePrefix("http://").removePrefix("https://").trimEnd('/')

    fun folders(n: Int) = "$n folder" + if (n == 1) "" else "s"

    /** The card's title and the line under it. */
    fun card(running: Boolean, folders: Int, address: String?): Pair<String, String> = when {
        running && address != null -> "Sharing from the tray" to "${folders(folders)} at $address"
        running -> "Sharing from the tray" to "${folders(folders)} shared"
        else -> "Running in the tray" to "Not sharing. Phones on this network still show here."
    }

    /** The menu's first line: what it is doing, not a button. */
    fun status(running: Boolean, folders: Int, address: String?): String = when {
        running && address != null -> "Sharing · ${folders(folders)} · $address"
        running -> "Sharing · ${folders(folders)}"
        else -> "Not sharing"
    }

    /** The card's countdown, in whole seconds rounded up. */
    fun closingIn(leftMs: Int): String = "Closing in ${(leftMs.coerceAtLeast(0) + 999) / 1000}s"

    /**
     * The time left after [elapsedNs] more of it: unchanged while [held], never below nothing.
     * Counted from the real clock, so a late frame moves the count by the time that really passed.
     */
    fun after(leftNs: Long, elapsedNs: Long, held: Boolean): Long =
        if (held) leftNs else (leftNs - elapsedNs.coerceAtLeast(0)).coerceAtLeast(0)

    /** How much of the bar is left to draw, 1 full to 0 empty. */
    fun bar(leftMs: Long): Float = (leftMs.toFloat() / CARD_MS).coerceIn(0f, 1f)

    /**
     * Whether the pointer is on the card, which holds its count: [pointer] and [card] in screen
     * coordinates, either null when not known (no pointer, card not shown yet), which never holds.
     */
    fun held(pointer: java.awt.Point?, card: java.awt.Rectangle?): Boolean =
        pointer != null && card != null && card.contains(pointer)
}

/**
 * The card that says Filet Desktop is in the tray (hub 353c355bbd4a42f1): at a start in the tray,
 * and when the window is put there. Systema Auxilium's start-up card in Filet's colours, bottom
 * right above the taskbar, on top and never taking focus. It counts itself away in
 * [TrayWords.CARD_MS]; a pointer over it holds the count.
 *
 * Bug identified here: the hold read Compose's hover state, and a window that never takes focus
 * does not always get the pointer's exit, so a pointer that once crossed the card held the count
 * at its value for good and the card had to be closed by hand. The hold is now where the pointer
 * really is, asked on every tick ([TrayWords.held]).
 *
 * Bug identified here: the count moved in 100 ms steps of a fixed 100 ms, so the bar jumped a
 * fifth of a centimetre ten times a second and read as stopping and starting, and a late tick
 * did not count the time it lost, so any hitch on the drawing thread held the bar still and made
 * the card stay longer. It now advances on every frame of the card's own window by the time that
 * really passed ([TrayWords.after]), and the bar is redrawn alone: the words recompose once a
 * second.
 */
@Composable
fun TrayCard(host: HostService, onOpen: () -> Unit, onGone: () -> Unit) {
    val w = 380
    val h = 196
    val area = remember {
        runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull()
    }
    val state = rememberWindowState(
        size = DpSize(w.dp, h.dp),
        position = if (area != null) {
            WindowPosition((area.x + area.width - w - 16).dp, (area.y + area.height - h - 16).dp)
        } else {
            WindowPosition(Alignment.BottomEnd)
        },
    )
    // The time left, in ms: read by the bar while drawing and by the words through [closing], so a
    // frame redraws the bar and nothing else.
    val left = remember { mutableLongStateOf(TrayWords.CARD_MS.toLong()) }
    val closing by remember { derivedStateOf { TrayWords.closingIn(left.longValue.toInt()) } }
    val running by host.running.collectAsState()
    val shares by host.shares.collectAsState()
    val address by host.address.collectAsState()
    val (title, line) = TrayWords.card(running, shares.size, address?.let(TrayWords::hostPort))

    Window(
        onCloseRequest = onGone,
        state = state,
        title = "Filet Desktop",
        undecorated = true,
        transparent = true,
        resizable = false,
        focusable = false,
        alwaysOnTop = true,
    ) {
        // Every frame of this window, or every 100 ms when it draws none: a hidden or covered
        // window still counts itself away.
        LaunchedEffect(Unit) {
            var leftNs = TrayWords.CARD_MS * 1_000_000L
            var last = System.nanoTime()
            while (leftNs > 0) {
                kotlinx.coroutines.withTimeoutOrNull(100) { withFrameNanos { } }
                val now = System.nanoTime()
                val pointer = runCatching { java.awt.MouseInfo.getPointerInfo()?.location }.getOrNull()
                leftNs = TrayWords.after(leftNs, now - last, TrayWords.held(pointer, window.takeIf { it.isShowing }?.bounds))
                last = now
                left.longValue = leftNs / 1_000_000
            }
            onGone()
        }
        Box(
            Modifier.fillMaxSize()
                .background(Ink.edge, RoundedCornerShape(12.dp)).padding(1.dp),
        ) {
            Row(
                Modifier.fillMaxSize().clip(RoundedCornerShape(11.dp)).background(Ink.panel),
            ) {
                // The stripe down its left: the two Filet blues while sharing, dimmer while not.
                Box(
                    Modifier.width(4.dp).fillMaxHeight().background(
                        Brush.verticalGradient(if (running) listOf(Ink.accent, Ink.primary) else listOf(Ink.primary, Ink.edge)),
                    ),
                )
                Column(Modifier.weight(1f).fillMaxHeight().padding(start = 16.dp, end = 14.dp, top = 13.dp, bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FolderMark(Modifier.size(15.dp))
                        Txt("FILET DESKTOP", 10.5, Ink.muted, bold = true, spaced = true, modifier = Modifier.weight(1f))
                        Box(Modifier.size(7.dp).background(if (running) Ink.ok else Ink.muted, CircleShape))
                    }
                    Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(1.dp).background(Ink.line))
                    Txt(title, 15, bold = true, oneLine = true)
                    Spacer(Modifier.height(4.dp))
                    Txt(line, 12.5, Ink.dim)
                    Spacer(Modifier.height(3.dp))
                    Txt("Open it again from the Filet mark in the tray.", 11.5, Ink.muted)
                    Spacer(Modifier.weight(1f))
                    // The count, drawn: it runs down, and stops while the pointer is on the card.
                    Box(
                        Modifier.fillMaxWidth().height(2.dp).background(Ink.line, RoundedCornerShape(1.dp)).drawBehind {
                            drawRoundRect(
                                Ink.accent,
                                size = Size(size.width * TrayWords.bar(left.longValue), size.height),
                                cornerRadius = CornerRadius(1.dp.toPx()),
                            )
                        },
                    )
                    Row(
                        Modifier.padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Txt(closing, 11, Ink.muted, modifier = Modifier.weight(1f))
                        Btn("Open", kind = BtnKind.GHOST) { onOpen() }
                        Btn("Close", primary = true) { onGone() }
                    }
                }
            }
        }
    }
}
