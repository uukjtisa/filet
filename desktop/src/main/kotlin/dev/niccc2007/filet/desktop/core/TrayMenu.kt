package dev.niccc2007.filet.desktop.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dev.niccc2007.filet.desktop.core.TrayItems.Icon
import dev.niccc2007.filet.desktop.core.TrayItems.Row
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.KeyStroke

/**
 * The tray's menu, in the window's look and drawn by hand.
 *
 * It lives in the process that never loads the window's toolkit, which is why it opens at once
 * however long the window has been away: the rows are painted straight onto a small Swing dialog.
 * Windows' own menu could not show a speed, a switch or a QR code, and stood out as somebody else's.
 *
 * Closed by a click outside, Escape, or a row that does something. Arrow keys and Enter work.
 */
internal class TrayMenu(private val now: () -> TrayItems.Now, private val act: (String) -> Unit) {

    private var dialog: JDialog? = null
    private var section: TrayItems.Section? = null
    private var closedAt = 0L

    /** Told when it opens and when it closes. */
    var onOpen: (Boolean) -> Unit = {}
    private val body = Body()

    /** Open beside [at], the tray icon's click; a second click on the icon closes it. */
    fun toggle(at: Point) {
        // The click that closed it by taking the focus is this same click.
        if (dialog != null || System.currentTimeMillis() - closedAt < SAME_CLICK_MS) return close()
        section = null
        body.hot = -1
        body.load()
        dialog = JDialog(null as java.awt.Frame?, "Filet Desktop").apply {
            isUndecorated = true
            isAlwaysOnTop = true
            type = java.awt.Window.Type.POPUP
            background = Color(0, 0, 0, 0)
            contentPane = body
            addWindowFocusListener(object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent) = close()
            })
            body.registerKeyboardAction({ close() }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW)
            body.registerKeyboardAction({ body.step(1) }, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), JComponent.WHEN_IN_FOCUSED_WINDOW)
            body.registerKeyboardAction({ body.step(-1) }, KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), JComponent.WHEN_IN_FOCUSED_WINDOW)
            body.registerKeyboardAction({ body.press(body.hot) }, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), JComponent.WHEN_IN_FOCUSED_WINDOW)
        }
        anchor = at
        place()
        dialog?.isVisible = true
        dialog?.requestFocus()
        onOpen(true)
    }

    private var anchor = Point()

    fun close() {
        val d = dialog ?: return
        dialog = null
        closedAt = System.currentTimeMillis()
        d.isVisible = false
        d.dispose()
        onOpen(false)
    }

    /** The menu as it is drawn, with [open] unfolded, without a window. */
    internal fun picture(open: TrayItems.Section? = null): java.awt.image.BufferedImage {
        section = open
        body.load()
        val s = body.preferredSize
        body.size = s
        return java.awt.image.BufferedImage(s.width, s.height, java.awt.image.BufferedImage.TYPE_INT_ARGB).also { i ->
            i.createGraphics().let { g -> body.paint(g); g.dispose() }
        }
    }

    /** What it shows has changed. Nothing is done while it is closed. */
    fun changed() {
        if (dialog == null) return
        val before = body.preferredSize
        body.load()
        if (body.preferredSize != before) place() else body.repaint()
    }

    /** Above the icon, inside the screen it is on, clear of the taskbar wherever that is. */
    private fun place() {
        val d = dialog ?: return
        val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            .map { it.defaultConfiguration }.firstOrNull { it.bounds.contains(anchor) } ?: d.graphicsConfiguration
        val gaps = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(screen)
        val b = screen.bounds
        val area = Rectangle(b.x + gaps.left, b.y + gaps.top, b.width - gaps.left - gaps.right, b.height - gaps.top - gaps.bottom)
        val s = body.preferredSize
        d.bounds = Rectangle(spot(anchor, s, area), s)
        body.revalidate()
        body.repaint()
    }

    private inner class Body : JComponent() {
        private var rows: List<Row> = emptyList()
        private var tops = IntArray(0)
        private var qr: Pair<String, Array<BooleanArray>>? = null
        var hot = -1

        init {
            isOpaque = false
            val mouse = object : MouseAdapter() {
                override fun mouseMoved(e: MouseEvent) = heat(rowAt(e.y))
                override fun mouseExited(e: MouseEvent) = heat(-1)
                override fun mousePressed(e: MouseEvent) = press(rowAt(e.y))
            }
            addMouseListener(mouse)
            addMouseMotionListener(mouse)
        }

        fun load() {
            rows = TrayItems.rows(now(), section)
            tops = IntArray(rows.size + 1)
            tops[0] = PAD
            for ((i, r) in rows.withIndex()) tops[i + 1] = tops[i] + height(r)
            preferredSize = Dimension(ACROSS, tops.last() + PAD)
            if (hot >= rows.size) hot = -1
        }

        private fun height(r: Row) = when (r) {
            is Row.Status -> if (r.moving != null) 84 else 56
            is Row.Item -> 32
            is Row.Qr -> 136
            is Row.Say -> 28
            Row.Line -> 9
        }

        private fun rowAt(y: Int) = rows.indices.firstOrNull { y >= tops[it] && y < tops[it + 1] } ?: -1

        private fun live(i: Int) = when (val r = rows.getOrNull(i)) {
            is Row.Item -> r.enabled
            is Row.Status -> true
            else -> false
        }

        private fun heat(i: Int) {
            val to = if (live(i)) i else -1
            if (to == hot) return
            hot = to
            cursor = Cursor.getPredefinedCursor(if (to >= 0) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR)
            repaint()
        }

        fun step(by: Int) {
            val on = rows.indices.filter(::live)
            if (on.isEmpty()) return
            val at = on.indexOf(hot)
            hot = on[if (at < 0) (if (by > 0) 0 else on.lastIndex) else (at + by).mod(on.size)]
            repaint()
        }

        fun press(i: Int) {
            if (!live(i)) return
            when (val r = rows[i]) {
                is Row.Status -> { close(); act("open") }
                is Row.Item -> when {
                    r.section != null -> { section = if (section == r.section) null else r.section; load(); place() }
                    r.id == "cancel" -> { section = null; load(); place() }
                    // A switch or a copy leaves the menu up, to show that it was done.
                    r.on != null || r.id.startsWith("copy:") || r.id == "stop" || r.id == "start" -> { act(r.id); changed() }
                    else -> { close(); act(r.id) }
                }
                else -> Unit
            }
        }

        override fun paintComponent(g0: Graphics) {
            val g = g0 as Graphics2D
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val card = RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, 22f, 22f)
            g.color = Look.menu
            g.fill(card)
            g.color = Look.edge
            g.draw(card)
            for ((i, r) in rows.withIndex()) paint(g, r, tops[i], height(r), i == hot)
        }

        private fun paint(g: Graphics2D, r: Row, y: Int, h: Int, hot: Boolean) {
            when (r) {
                is Row.Status -> status(g, r, y, h, hot)
                is Row.Item -> item(g, r, y, h, hot)
                is Row.Say -> text(g, r.text, 28, y, h, Look.small, Look.muted)
                is Row.Qr -> code(g, r, y)
                Row.Line -> { g.color = Look.line; g.fillRect(14, y + 4, width - 28, 1) }
            }
        }

        private fun status(g: Graphics2D, r: Row.Status, y: Int, h: Int, hot: Boolean) {
            box(g, PAD, y, width - 2 * PAD, h - 5, if (hot) Look.tile else Look.panel, Look.line)
            g.color = if (r.on) Look.ok else Look.muted
            g.fillOval(17, y + 13, 8, 8)
            text(g, r.title, 33, y + 6, 22, Look.bold, Look.text)
            right(g, r.address, y + 6, 22, Look.mono, Look.muted)
            text(g, cut(g, r.line, Look.small, width - 33 - 18), 33, y + 27, 18, Look.small, Look.muted)
            if (r.moving != null) {
                val s = r.speed.orEmpty()
                g.font = Look.small
                text(g, cut(g, r.moving, Look.small, width - 36 - 24 - g.fontMetrics.stringWidth(s)), 17, y + 49, 20, Look.small, Look.soft)
                right(g, s, y + 49, 20, Look.small, Look.accent)
            }
        }

        private fun item(g: Graphics2D, r: Row.Item, y: Int, h: Int, hot: Boolean) {
            if (hot) box(g, PAD, y + 1, width - 2 * PAD, h - 2, Look.tile, null)
            val x = if (r.inner) 28 else 16
            val ink = when { !r.enabled -> Look.off; r.danger -> Look.danger; hot -> Look.text; else -> Look.soft }
            if (r.icon != Icon.NONE) Look.icon(g, r.icon, x, y + (h - 15) / 2, if (r.enabled && !r.danger) Look.dim else ink)
            val left = if (r.icon != Icon.NONE) x + 25 else x
            g.font = Look.small
            val room = width - left - 20 - (if (r.on != null) 40 else g.fontMetrics.stringWidth(r.value) + 8)
            text(g, cut(g, r.label, Look.body, room), left, y, h, Look.body, ink)
            when {
                r.on != null -> toggle(g, width - 16 - 34, y + (h - 20) / 2, r.on, r.enabled)
                r.section != null && !r.danger -> Look.chevron(g, width - 24, y + h / 2, r.open)
                r.value.isNotEmpty() -> right(g, r.value, y, h, Look.small, Look.muted)
            }
        }

        private fun toggle(g: Graphics2D, x: Int, y: Int, on: Boolean, enabled: Boolean) {
            g.color = if (!enabled) Look.line else if (on) Look.primary else Look.edge
            g.fillRoundRect(x, y, 34, 20, 20, 20)
            g.color = if (enabled) Color.WHITE else Look.off
            g.fillOval(x + if (on) 17 else 3, y + 3, 14, 14)
        }

        private fun code(g: Graphics2D, r: Row.Qr, y: Int) {
            val made = qr?.takeIf { it.first == r.link } ?: (r.link to cells(r.link)).also { qr = it }
            val n = made.second.size
            val side = 120
            val cell = side / (n + 2)
            val pad = (side - cell * n) / 2
            g.color = Color.WHITE
            g.fillRoundRect(28, y + 8, side, side, 12, 12)
            g.color = Color.BLACK
            for (row in 0 until n) for (col in 0 until n) if (made.second[row][col]) g.fillRect(28 + pad + col * cell, y + 8 + pad + row * cell, cell, cell)
            text(g, cut(g, r.name, Look.bold, width - 178), 162, y + 14, 20, Look.bold, Look.text)
            text(g, "Scan with Filet", 162, y + 36, 18, Look.small, Look.muted)
            text(g, "on your phone", 162, y + 52, 18, Look.small, Look.muted)
        }

        private fun box(g: Graphics2D, x: Int, y: Int, w: Int, h: Int, fill: Color, edge: Color?) {
            val s = RoundRectangle2D.Float(x + 0.5f, y + 0.5f, w - 1f, h - 1f, 14f, 14f)
            g.color = fill
            g.fill(s)
            if (edge != null) { g.color = edge; g.draw(s) }
        }

        private fun text(g: Graphics2D, s: String, x: Int, y: Int, h: Int, font: Font, color: Color) {
            g.font = font
            g.color = color
            val m = g.fontMetrics
            g.drawString(s, x, y + (h - m.height) / 2 + m.ascent)
        }

        private fun right(g: Graphics2D, s: String, y: Int, h: Int, font: Font, color: Color) {
            g.font = font
            text(g, s, width - 18 - g.fontMetrics.stringWidth(s), y, h, font, color)
        }

        private fun cut(g: Graphics2D, s: String, font: Font, room: Int): String {
            val m = g.getFontMetrics(font)
            if (m.stringWidth(s) <= room) return s
            var n = s.length
            while (n > 1 && m.stringWidth(s.take(n) + "…") > room) n--
            return s.take(n) + "…"
        }
    }

    companion object {
        /** Not called WIDTH: every AWT component inherits a WIDTH of 1, which won, and the menu was a line one pixel wide. */
        const val ACROSS = 312
        private const val PAD = 6
        // a click right after a click is the same click
        private const val SAME_CLICK_MS = 250L

        /** Where a menu of [size] goes for a click at [at], kept inside [area]. Pure. */
        fun spot(at: Point, size: Dimension, area: Rectangle, gap: Int = 8): Point {
            val x = (at.x - size.width + 40).coerceIn(area.x + gap, maxOf(area.x + gap, area.x + area.width - size.width - gap))
            val y = (at.y - size.height - gap).coerceIn(area.y + gap, maxOf(area.y + gap, area.y + area.height - size.height - gap))
            return Point(x, y)
        }

        private fun cells(link: String): Array<BooleanArray> {
            val m = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
            return Array(m.height) { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
        }
    }
}

/** The window's colours, type and glyphs, for what the small process draws. */
internal object Look {
    val menu = Color(0x11181B)
    val panel = Color(0x151C1F)
    val line = Color(0x1E282C)
    val edge = Color(0x2A383D)
    val tile = Color(0x1E2A2F)
    val text = Color(0xE4EBEE)
    val soft = Color(0xD6E0E3)
    val dim = Color(0x9FB0B6)
    val muted = Color(0x7E9096)
    val off = Color(0x4A585D)
    val primary = Color(0x4E7382)
    val accent = Color(0x7FA8B8)
    val ok = Color(0x6FCF97)
    val danger = Color(0xE58C80)

    val body = Font("Segoe UI", Font.PLAIN, 13)
    val bold = Font("Segoe UI", Font.BOLD, 13)
    val small = Font("Segoe UI", Font.PLAIN, 12)
    val mono = Font("Consolas", Font.PLAIN, 12)

    private val LINE = BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

    /** Each glyph as strokes on a 24-unit square: pairs of x, y; a negative number starts a new stroke. */
    private val GLYPHS: Map<Icon, List<List<Double>>> = mapOf(
        Icon.OPEN to listOf(listOf(4.0, 5.0, 20.0, 5.0, 20.0, 19.0, 4.0, 19.0, 4.0, 5.0), listOf(4.0, 9.0, 20.0, 9.0)),
        Icon.STOP to listOf(listOf(7.0, 7.0, 17.0, 7.0, 17.0, 17.0, 7.0, 17.0, 7.0, 7.0)),
        Icon.PLAY to listOf(listOf(8.0, 5.0, 19.0, 12.0, 8.0, 19.0, 8.0, 5.0)),
        Icon.FOLDER to listOf(listOf(3.0, 6.0, 9.0, 6.0, 11.0, 8.0, 21.0, 8.0, 21.0, 19.0, 3.0, 19.0, 3.0, 6.0)),
        Icon.DRIVE to listOf(listOf(3.0, 13.0, 21.0, 13.0, 21.0, 19.0, 3.0, 19.0, 3.0, 13.0), listOf(5.0, 13.0, 7.0, 5.0, 17.0, 5.0, 19.0, 13.0), listOf(17.0, 16.0, 17.2, 16.0)),
        Icon.PHONE to listOf(listOf(7.0, 3.0, 17.0, 3.0, 17.0, 21.0, 7.0, 21.0, 7.0, 3.0), listOf(11.0, 18.0, 13.0, 18.0)),
        Icon.COPY to listOf(listOf(8.0, 8.0, 20.0, 8.0, 20.0, 20.0, 8.0, 20.0, 8.0, 8.0), listOf(4.0, 16.0, 4.0, 4.0, 16.0, 4.0)),
        Icon.GEAR to gear(),
    )

    /** Eight teeth and a hole. */
    private fun gear(): List<List<Double>> {
        val rim = ArrayList<Double>()
        for (i in 0..8) {
            val c = Math.PI * 2 * i / 8 - Math.PI / 2
            for ((a, r) in listOf(-0.27 to 6.9, -0.17 to 9.4, 0.17 to 9.4, 0.27 to 6.9)) {
                if (i == 8 && a > -0.27) break
                rim += 12 + r * Math.cos(c + a); rim += 12 + r * Math.sin(c + a)
            }
        }
        val hole = ArrayList<Double>()
        // dotted circles. windows made me do it
        for (i in 0..16) { hole += 12 + 2.9 * Math.cos(Math.PI * i / 8); hole += 12 + 2.9 * Math.sin(Math.PI * i / 8) }
        return listOf(rim, hole)
    }

    fun icon(g: Graphics2D, icon: Icon, x: Int, y: Int, color: Color, size: Int = 15) {
        val k = size / 24.0
        g.color = color
        g.stroke = LINE
        if (icon == Icon.POWER) {
            g.draw(java.awt.geom.Arc2D.Double(x + 5 * k, y + 5 * k, 14 * k, 14 * k, 125.0, 290.0, java.awt.geom.Arc2D.OPEN))
            g.draw(java.awt.geom.Line2D.Double(x + 12 * k, y + 3 * k, x + 12 * k, y + 11 * k))
        }
        for (s in GLYPHS[icon].orEmpty()) {
            val p = Path2D.Double()
            for (i in s.indices step 2) if (i == 0) p.moveTo(x + s[0] * k, y + s[1] * k) else p.lineTo(x + s[i] * k, y + s[i + 1] * k)
            g.draw(p)
        }
        g.stroke = BasicStroke(1f)
    }

    fun chevron(g: Graphics2D, x: Int, y: Int, open: Boolean) {
        g.color = muted
        g.stroke = LINE
        val p = Path2D.Double()
        if (open) { p.moveTo(x - 3.5, y - 1.5); p.lineTo(x.toDouble(), y + 2.0); p.lineTo(x + 3.5, y - 1.5) }
        else { p.moveTo(x - 1.5, y - 3.5); p.lineTo(x + 2.0, y.toDouble()); p.lineTo(x - 1.5, y + 3.5) }
        g.draw(p)
        g.stroke = BasicStroke(1f)
    }
}
