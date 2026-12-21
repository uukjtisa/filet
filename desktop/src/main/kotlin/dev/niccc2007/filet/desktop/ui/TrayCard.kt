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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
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

    /** The card when a second start found the tool running (hub 7cb6296a4d9fdd62): its title and the line under it. */
    fun already(running: Boolean, folders: Int, address: String?): Pair<String, String> = "Already running" to when {
        running && address != null -> "Sharing ${folders(folders)} at $address"
        running -> "Sharing ${folders(folders)}"
        else -> "Not sharing"
    }

    /** The card's last line, under the one that says what the tool is doing. */
    fun hint(already: Boolean): String =
        if (already) "No second copy was started." else "Open it again from the Filet mark in the tray."

    /** The menu's first line: what it is doing, not a button. */
    fun status(running: Boolean, folders: Int, address: String?): String = when {
        running && address != null -> "Sharing · ${folders(folders)} · $address"
        running -> "Sharing · ${folders(folders)}"
        else -> "Not sharing"
    }

    /** The card's countdown, in whole seconds rounded up. */
    fun closingIn(leftMs: Int): String = "Closing in ${(leftMs.coerceAtLeast(0) + 999) / 1000}s"

    /** The time left at [nowNs] of a count that ends at [endNs], never below nothing. */
    fun leftAt(endNs: Long, nowNs: Long): Long = (endNs - nowNs).coerceAtLeast(0)

    /** How much of the bar is left to draw, 1 full to 0 empty. */
    fun bar(leftMs: Long): Float = (leftMs.toFloat() / CARD_MS).coerceIn(0f, 1f)
}

/**
 * The card that says Filet Desktop is in the tray (hub 353c355bbd4a42f1): at a start in the tray,
 * and when the window is put there. Systema Auxilium's start-up card in Filet's colours, bottom
 * right above the taskbar, on top and never taking focus. It counts itself away in
 * [TrayWords.CARD_MS], one continuous run whatever the pointer does; Open and Close end it early.
 *
 * Bug identified here, after two fixes that missed it: the count was held while the pointer was on
 * the card, and it was advanced by a coroutine in the card's composition. Filmed on the real tool,
 * the bar ran smoothly for under a second, then stood still for fifteen until Close, while the
 * drawing thread sat idle and Close still answered: the count had stopped, not the window. The
 * hold is gone (the card is a notice with a fixed life, not a thing to keep open), and the count
 * runs on a Swing timer on that same thread, which Close shows is always free, to a fixed end
 * set when the card is first on screen ([TrayWords.leftAt]). The bar is redrawn alone and the words recompose once a second.
 */
@Composable
fun TrayCard(host: HostService, onOpen: () -> Unit, onGone: () -> Unit, already: Boolean = false) {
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
    // tick redraws the bar and nothing else.
    val left = remember { mutableLongStateOf(TrayWords.CARD_MS.toLong()) }
    val closing by remember { derivedStateOf { TrayWords.closingIn(left.longValue.toInt()) } }
    val gone by rememberUpdatedState(onGone)
    val running by host.running.collectAsState()
    val shares by host.shares.collectAsState()
    val address by host.address.collectAsState()
    val hostPort = address?.let(TrayWords::hostPort)
    // A second start brought the window forward: the card says why, and Open has nothing left to open.
    val (title, line) = if (already) TrayWords.already(running, shares.size, hostPort) else TrayWords.card(running, shares.size, hostPort)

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
        // The count, from the moment the card is on screen: a window shown cold (a start in the
        // tray) can take seconds to appear, and a count begun at composition spent them unseen.
        DisposableEffect(Unit) {
            var end = 0L
            val timer = javax.swing.Timer(15, null)
            timer.addActionListener {
                val now = System.nanoTime()
                if (end == 0L) {
                    if (!window.isShowing) return@addActionListener
                    end = now + TrayWords.CARD_MS * 1_000_000L
                }
                val leftNs = TrayWords.leftAt(end, now)
                left.longValue = leftNs / 1_000_000
                if (leftNs == 0L) {
                    timer.stop()
                    gone()
                }
            }
            timer.start()
            onDispose { timer.stop() }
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
                    Txt(TrayWords.hint(already), 11.5, Ink.muted)
                    Spacer(Modifier.weight(1f))
                    // The count, drawn: it runs down in one go.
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
                        if (!already) Btn("Open", kind = BtnKind.GHOST) { onOpen() }
                        Btn("Close", primary = true) { onGone() }
                    }
                }
            }
        }
    }
}
