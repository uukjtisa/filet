package dev.niccc2007.filet.desktop.core

import dev.niccc2007.filet.desktop.ui.TrayWords
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.GradientPaint
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.swing.JComponent
import javax.swing.JWindow
import javax.swing.Timer

/**
 * The card that says Filet Desktop is in the tray, bottom right above the taskbar, on top and never
 * taking focus. It counts itself away in [TrayWords.CARD_MS], one run to a fixed end set when it is
 * first on screen, whatever the pointer does; Open and Close end it early.
 */
internal class TrayNote(now: TrayItems.Now, private val already: Boolean, private val onOpen: () -> Unit, private val onGone: () -> Unit) {
    private val sharing = now.sharing
    private val words = if (already) TrayWords.already(sharing, now.folders.size, now.address) else TrayWords.card(sharing, now.folders.size, now.address)
    private var left = TrayWords.CARD_MS * 1_000_000L
    private var hot = 0
    private val openAt = Rectangle(W - 154, H - 40, 62, 28)
    private val closeAt = Rectangle(W - 84, H - 40, 68, 28)
    private var window: JWindow? = null
    private var timer: Timer? = null

    fun show() {
        val area = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val w = JWindow().apply {
            background = Color(0, 0, 0, 0)
            isAlwaysOnTop = true
            focusableWindowState = false
            contentPane = Body()
            bounds = Rectangle(area.x + area.width - W - 16, area.y + area.height - H - 16, W, H)
        }
        window = w
        w.isVisible = true
        val end = System.nanoTime() + left
        timer = Timer(33) {
            left = TrayWords.leftAt(end, System.nanoTime())
            if (left == 0L) end() else w.contentPane.repaint(0, H - 60, W, 60)
        }.apply { start() }
    }

    fun end() {
        val w = window ?: return
        window = null
        timer?.stop()
        w.dispose()
        onGone()
    }

    private inner class Body : JComponent() {
        init {
            preferredSize = Dimension(W, H)
            val mouse = object : MouseAdapter() {
                override fun mouseMoved(e: MouseEvent) = heat(if (!already && e.point in openAt) 1 else if (e.point in closeAt) 2 else 0)
                override fun mouseExited(e: MouseEvent) = heat(0)
                override fun mousePressed(e: MouseEvent) {
                    if (hot == 1) onOpen()
                    if (hot != 0) end()
                }
            }
            addMouseListener(mouse)
            addMouseMotionListener(mouse)
        }

        private fun heat(to: Int) {
            if (to == hot) return
            hot = to
            cursor = Cursor.getPredefinedCursor(if (to != 0) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR)
            repaint()
        }

        override fun paintComponent(g0: Graphics) {
            val g = g0 as Graphics2D
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val card = RoundRectangle2D.Float(0.5f, 0.5f, W - 1f, H - 1f, 24f, 24f)
            g.color = Look.panel
            g.fill(card)
            // The stripe down its left: the two blues while sharing, dimmer while not.
            val clip = g.clip
            g.clip(card)
            g.paint = GradientPaint(0f, 0f, if (sharing) Look.accent else Look.primary, 0f, H.toFloat(), if (sharing) Look.primary else Look.edge)
            g.fillRect(0, 0, 4, H)
            g.clip = clip
            g.color = Look.edge
            g.draw(card)
            fun say(s: String, y: Int, font: java.awt.Font, color: Color, x: Int = 20) { g.font = font; g.color = color; g.drawString(s, x, y) }
            say("FILET DESKTOP", 27, Look.bold.deriveFont(11f), Look.muted)
            g.color = if (sharing) Look.ok else Look.muted
            g.fillOval(W - 24, 19, 7, 7)
            g.color = Look.line
            g.fillRect(20, 40, W - 34, 1)
            say(words.first, 66, Look.bold.deriveFont(15f), Look.text)
            say(words.second, 88, Look.body, Look.dim)
            say(TrayWords.hint(already), 107, Look.small, Look.muted)
            g.color = Look.line
            g.fillRect(20, H - 54, W - 34, 2)
            g.color = Look.accent
            g.fillRect(20, H - 54, ((W - 34) * TrayWords.bar(left / 1_000_000)).toInt(), 2)
            say(TrayWords.closingIn((left / 1_000_000).toInt()), H - 21, Look.small, Look.muted)
            if (!already) button(g, openAt, "Open", if (hot == 1) Look.tile else null, Look.edge, Look.soft)
            button(g, closeAt, "Close", if (hot == 2) Look.accent else Look.primary, Look.accent, Color.WHITE)
        }

        private fun button(g: Graphics2D, r: Rectangle, s: String, fill: Color?, edge: Color, ink: Color) {
            val shape = RoundRectangle2D.Float(r.x + 0.5f, r.y + 0.5f, r.width - 1f, r.height - 1f, 16f, 16f)
            if (fill != null) { g.color = fill; g.fill(shape) }
            g.color = edge
            g.draw(shape)
            g.font = Look.small
            g.color = ink
            val m = g.fontMetrics
            g.drawString(s, r.x + (r.width - m.stringWidth(s)) / 2, r.y + (r.height - m.height) / 2 + m.ascent)
        }
    }

    private companion object {
        const val W = 380
        const val H = 176
    }
}
