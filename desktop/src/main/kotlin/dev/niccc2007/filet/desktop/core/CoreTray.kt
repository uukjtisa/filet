package dev.niccc2007.filet.desktop.core

import dev.niccc2007.filet.desktop.ui.TrayWords
import java.awt.MouseInfo
import java.awt.Point
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.awt.datatransfer.StringSelection
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

/** The icon by the clock, its menu and its card. Called from anywhere; the drawing is on Swing's thread. */
internal class CoreTray(private val now: () -> TrayItems.Now, act: (String) -> Unit, private val open: () -> Unit) {
    val supported: Boolean = runCatching { SystemTray.isSupported() }.getOrDefault(false)

    private val menu = TrayMenu(now, act)
    private var icon: TrayIcon? = null
    private var card: TrayNote? = null

    @Volatile var isOpen = false
        private set

    init {
        menu.onOpen = { isOpen = it }
    }

    fun put() = draw {
        if (!supported || icon != null) return@draw
        val picture = javax.imageio.ImageIO.read(javaClass.getResource("/filet.png") ?: return@draw)
        icon = TrayIcon(picture, TIP).apply {
            isImageAutoSize = true
            addMouseListener(object : MouseAdapter() {
                override fun mouseReleased(e: MouseEvent) {
                    // The event's own place is in the screen's pixels; the pointer's is in the units windows use.
                    val at = MouseInfo.getPointerInfo()?.location ?: Point(e.x, e.y)
                    if (e.button == MouseEvent.BUTTON1) { menu.close(); open() } else menu.toggle(at)
                }
            })
        }
        // no tray on this desktop. fine. be like that
        runCatching { SystemTray.getSystemTray().add(icon) }.onFailure { icon = null; System.err.println("tray: $it") }
    }

    fun changed() = draw {
        menu.changed()
        icon?.toolTip = now().let { TrayWords.status(it.sharing, it.folders.size, it.address) }.let { "$TIP\n$it" }.take(127)
    }

    fun card(already: Boolean) = draw {
        card?.end()
        card = TrayNote(now(), already, onOpen = open, onGone = { card = null }).also { it.show() }
    }

    fun cardGone() = draw { card?.end() }

    fun gone() = draw {
        menu.close()
        card?.end()
        icon?.let { SystemTray.getSystemTray().remove(it) }
        icon = null
    }

    fun copy(text: String) = draw { runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) } }

    private fun draw(act: () -> Unit) {
        if (supported) SwingUtilities.invokeLater { runCatching(act).onFailure { System.err.println("tray: $it") } }
    }

    private companion object {
        const val TIP = "Filet Desktop"
    }
}
