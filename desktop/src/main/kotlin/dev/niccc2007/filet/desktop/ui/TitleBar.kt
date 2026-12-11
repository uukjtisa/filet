package dev.niccc2007.filet.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState

/** The header strip, darker than the window under it. */
private val BAR = Color(0xFF06090A)
private val BAR_LINE = Color(0xFF121A1D)
private val GLYPH = Color(0xFF9AA0A6)
private val GLYPH_HOT = Color(0xFFE8EAED)
private val CLOSE_HOT = Color(0xFFC42B1C)

/**
 * The window's own header bar, in place of the system's white one: the mark and the title, drag
 * to move, double-click to maximise, and painted minimise, maximise and close.
 *
 * The window is undecorated for it, so the system draws no frame; [ResizeFrame] gives back the
 * edges to resize by.
 */
@Composable
fun WindowScope.TitleBar(
    state: WindowState,
    title: String,
    onClose: () -> Unit,
    /** The gear: opens Settings. */
    onSettings: (() -> Unit)? = null,
    /** Hides the window to the tray; null where the system has no tray. */
    onTray: (() -> Unit)? = null,
) {
    val w = window
    val maximised = state.placement == WindowPlacement.Maximized
    Row(
        Modifier.fillMaxWidth().height(40.dp).background(BAR).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) {
                var lastDown = 0L
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val now = System.currentTimeMillis()
                    if (now - lastDown < DOUBLE_MS) {
                        lastDown = 0L
                        toggleMaximised(state, w)
                        return@awaitEachGesture
                    }
                    lastDown = now
                    // Moved by the pointer's place on the screen, not by the event's offset in a
                    // window that is itself moving under it.
                    val origin = java.awt.MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
                    val from = w.location
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (state.placement != WindowPlacement.Floating) continue
                        val at = java.awt.MouseInfo.getPointerInfo()?.location ?: continue
                        w.setLocation(from.x + at.x - origin.x, from.y + at.y - origin.y)
                        change.consume()
                    }
                }
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FolderMark(Modifier.size(16.dp))
            Spacer(Modifier.width(10.dp))
            Txt(title, 12.5, Ink.soft, bold = true, oneLine = true)
        }
        onSettings?.let { Tip("Settings") { ChromeButton(Chrome.SETTINGS, it) } }
        onTray?.let { Tip("Put in tray") { ChromeButton(Chrome.TRAY, it) } }
        ChromeButton(Chrome.MINIMISE) { state.isMinimized = true }
        ChromeButton(if (maximised) Chrome.RESTORE else Chrome.MAXIMISE) { toggleMaximised(state, w) }
        ChromeButton(Chrome.CLOSE, onClose)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(BAR_LINE))
}

private const val DOUBLE_MS = 400L

/** A glyph's name, shown under the pointer after a moment. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Tip(text: String, content: @Composable () -> Unit) {
    androidx.compose.foundation.TooltipArea(
        tooltip = {
            Box(Modifier.background(Color(0xFF11181B), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
                Txt(text, 12, Ink.soft)
            }
        },
        delayMillis = 400,
    ) { content() }
}

/**
 * Maximised to the work area, not the screen: an undecorated window maximised by the system
 * covers the taskbar.
 */
private fun toggleMaximised(state: WindowState, w: java.awt.Window) {
    if (state.placement == WindowPlacement.Maximized) {
        state.placement = WindowPlacement.Floating
        return
    }
    (w as? java.awt.Frame)?.maximizedBounds = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    state.placement = WindowPlacement.Maximized
}

private enum class Chrome { SETTINGS, TRAY, MINIMISE, MAXIMISE, RESTORE, CLOSE }

/** A boxless glyph button; the close one turns red under the pointer. */
@Composable
private fun ChromeButton(kind: Chrome, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hot by hover.collectIsHoveredAsState()
    val close = kind == Chrome.CLOSE
    Box(
        Modifier.width(42.dp).height(32.dp)
            .background(
                when {
                    hot && close -> CLOSE_HOT
                    hot -> Color(0x0FFFFFFF)
                    else -> Color.Transparent
                },
                RoundedCornerShape(6.dp),
            )
            .hoverable(hover)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val ink = if (hot) (if (close) Color.White else GLYPH_HOT) else GLYPH
        Canvas(Modifier.size(if (kind == Chrome.SETTINGS || kind == Chrome.TRAY) 12.dp else 10.dp)) {
            val s = size.width
            val stroke = Stroke(width = 1.2.dp.toPx())
            when (kind) {
                Chrome.SETTINGS -> {
                    // A gear: a ring and eight short teeth.
                    val c = Offset(s / 2, s / 2)
                    drawCircle(ink, s * 0.26f, c, style = stroke)
                    for (i in 0 until 8) {
                        val a = Math.toRadians(i * 45.0)
                        val dx = kotlin.math.cos(a).toFloat()
                        val dy = kotlin.math.sin(a).toFloat()
                        drawLine(ink, Offset(c.x + dx * s * 0.36f, c.y + dy * s * 0.36f), Offset(c.x + dx * s * 0.5f, c.y + dy * s * 0.5f), stroke.width)
                    }
                }
                Chrome.TRAY -> {
                    // An arrow down into a tray.
                    drawLine(ink, Offset(s / 2, 0f), Offset(s / 2, s * 0.62f), stroke.width)
                    drawLine(ink, Offset(s * 0.25f, s * 0.38f), Offset(s / 2, s * 0.64f), stroke.width)
                    drawLine(ink, Offset(s * 0.75f, s * 0.38f), Offset(s / 2, s * 0.64f), stroke.width)
                    drawLine(ink, Offset(0f, s * 0.7f), Offset(0f, s), stroke.width)
                    drawLine(ink, Offset(0f, s), Offset(s, s), stroke.width)
                    drawLine(ink, Offset(s, s), Offset(s, s * 0.7f), stroke.width)
                }
                Chrome.MINIMISE -> drawLine(ink, Offset(0f, s / 2), Offset(s, s / 2), stroke.width)
                Chrome.MAXIMISE -> drawRect(ink, style = stroke)
                Chrome.RESTORE -> {
                    val d = s * 0.25f
                    drawRect(ink, topLeft = Offset(0f, d), size = androidx.compose.ui.geometry.Size(s - d, s - d), style = stroke)
                    drawLine(ink, Offset(d, d), Offset(d, 0f), stroke.width)
                    drawLine(ink, Offset(d, 0f), Offset(s, 0f), stroke.width)
                    drawLine(ink, Offset(s, 0f), Offset(s, s - d), stroke.width)
                    drawLine(ink, Offset(s, s - d), Offset(s - d, s - d), stroke.width)
                }
                Chrome.CLOSE -> {
                    drawLine(ink, Offset(0f, 0f), Offset(s, s), stroke.width)
                    drawLine(ink, Offset(s, 0f), Offset(0f, s), stroke.width)
                }
            }
        }
    }
}

/**
 * The edges an undecorated window is resized by: thin strips along each side and corner, with
 * the system's resize pointers. Sized from the pointer's place on the screen, never below the
 * window's minimum size, and only while the window is not maximised.
 */
@Composable
fun WindowScope.ResizeFrame(state: WindowState, edge: Dp = 5.dp) {
    val w = window
    if (state.placement != WindowPlacement.Floating) return
    Box(Modifier.fillMaxSize()) {
        // dx/dy: whether that side's edge moves; dw/dh: how width and height follow the pointer.
        Edge(w, java.awt.Cursor.W_RESIZE_CURSOR, 1, 0, -1, 0, Modifier.align(Alignment.CenterStart).width(edge).fillMaxHeight())
        Edge(w, java.awt.Cursor.E_RESIZE_CURSOR, 0, 0, 1, 0, Modifier.align(Alignment.CenterEnd).width(edge).fillMaxHeight())
        Edge(w, java.awt.Cursor.N_RESIZE_CURSOR, 0, 1, 0, -1, Modifier.align(Alignment.TopCenter).height(edge).fillMaxWidth())
        Edge(w, java.awt.Cursor.S_RESIZE_CURSOR, 0, 0, 0, 1, Modifier.align(Alignment.BottomCenter).height(edge).fillMaxWidth())
        val corner = Modifier.size(edge * 2)
        Edge(w, java.awt.Cursor.NW_RESIZE_CURSOR, 1, 1, -1, -1, corner.align(Alignment.TopStart))
        Edge(w, java.awt.Cursor.NE_RESIZE_CURSOR, 0, 1, 1, -1, corner.align(Alignment.TopEnd))
        Edge(w, java.awt.Cursor.SW_RESIZE_CURSOR, 1, 0, -1, 1, corner.align(Alignment.BottomStart))
        Edge(w, java.awt.Cursor.SE_RESIZE_CURSOR, 0, 0, 1, 1, corner.align(Alignment.BottomEnd))
    }
}

@Composable
private fun BoxScope.Edge(w: java.awt.Window, cursor: Int, dx: Int, dy: Int, dw: Int, dh: Int, modifier: Modifier) {
    Box(
        modifier
            .pointerHoverIcon(PointerIcon(java.awt.Cursor(cursor)))
            .pointerInput(cursor) {
                var start = java.awt.Rectangle()
                var origin = java.awt.Point()
                detectDragGestures(
                    onDragStart = {
                        start = w.bounds
                        origin = java.awt.MouseInfo.getPointerInfo()?.location ?: java.awt.Point()
                    },
                ) { change, _ ->
                    change.consume()
                    val at = java.awt.MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                    val r = WindowEdges.resized(start, at.x - origin.x, at.y - origin.y, dx, dy, dw, dh, w.minimumSize)
                    w.setBounds(r.x, r.y, r.width, r.height)
                }
            },
    )
}

/** The arithmetic of a resize by one edge or corner, kept pure so it can be tested. */
object WindowEdges {
    /**
     * [start] moved by the pointer's travel [mx], [my]. [dw], [dh]: +1 when that size grows with
     * the pointer, -1 when it shrinks with it, 0 when it stays. [dx], [dy]: 1 when the left or top
     * edge is the one moving, so the far edge stays put.
     */
    fun resized(
        start: java.awt.Rectangle,
        mx: Int,
        my: Int,
        dx: Int,
        dy: Int,
        dw: Int,
        dh: Int,
        min: java.awt.Dimension,
    ): java.awt.Rectangle {
        val width = (start.width + dw * mx).coerceAtLeast(min.width)
        val height = (start.height + dh * my).coerceAtLeast(min.height)
        val x = if (dx != 0) start.x + start.width - width else start.x
        val y = if (dy != 0) start.y + start.height - height else start.y
        return java.awt.Rectangle(x, y, width, height)
    }
}
