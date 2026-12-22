package dev.niccc2007.filet.desktop.core

import dev.niccc2007.filet.desktop.core.TrayItems.Row
import dev.niccc2007.filet.desktop.core.TrayItems.Section
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle

/** What the tray menu says, where it opens, and how long the window is kept. */
class CoreTest {

    private val now = TrayItems.Now(
        sharing = true, address = "192.168.1.20:8080",
        folders = listOf(TrayItems.Folder("D:/Pictures", "Pictures", false), TrayItems.Folder("D:/Work", "Work", true)),
        drives = listOf(TrayItems.Drive("Z:", "Living room phone")),
        devices = listOf("Living room phone", "Old tablet"), autostart = true, link = "http://x/a/code/", linkName = "Pictures",
    )

    private fun items(n: TrayItems.Now, open: Section? = null) = TrayItems.rows(n, open).filterIsInstance<Row.Item>()
    private fun status(n: TrayItems.Now) = TrayItems.rows(n, null).first() as Row.Status

    @Test fun `closed, it has its main rows and nothing of the sections`() {
        assertEquals(
            listOf("open", "stop", "section:FOLDERS", "section:CONNECT", "section:QUICK", "section:QUIT"), items(now).map { it.id },
        )
    }

    @Test fun `one section at a time, with what it holds`() {
        assertEquals(listOf("Pictures", "Work", "Living room phone"), items(now, Section.FOLDERS).filter { it.inner }.map { it.label })
        assertEquals(listOf("Read only", "Read+write", "Z:"), items(now, Section.FOLDERS).filter { it.inner }.map { it.value })
        assertTrue(TrayItems.rows(now, Section.CONNECT).any { it is Row.Qr })
        assertFalse(TrayItems.rows(now, Section.QUICK).any { it is Row.Qr })
    }

    @Test fun `the status says who is there, and the speed only while something moves`() {
        assertEquals("Living room phone, Old tablet", status(now).line)
        assertEquals("a, b and 2 more", status(now.copy(devices = listOf("a", "b", "c", "d"))).line)
        assertNull(status(now).speed)
        assertEquals("24.6 MB/s", status(now.copy(speed = 24_600_000, moving = "Holiday.mp4")).speed)
        assertEquals("310 KB/s", TrayItems.speed(310_400))
    }

    @Test fun `not sharing, it offers Start, and only with a folder to share`() {
        val off = now.copy(sharing = false, link = null)
        assertTrue(items(off).first { it.id == "start" }.enabled)
        assertFalse(items(off.copy(folders = emptyList())).first { it.id == "start" }.enabled)
        assertEquals("", status(off).address)
        val say = TrayItems.rows(off, Section.CONNECT).filterIsInstance<Row.Say>().single().text
        assertEquals("Start sharing first", say)
    }

    @Test fun `start in the tray only makes sense with the start itself on`() {
        assertTrue(items(now, Section.QUICK).first { it.id == "set:tray" }.enabled)
        assertFalse(items(now.copy(autostart = false), Section.QUICK).first { it.id == "set:tray" }.enabled)
    }

    @Test fun `shutting down is asked first`() {
        assertEquals(listOf("quit", "cancel"), items(now, Section.QUIT).filter { it.inner }.map { it.id })
        assertFalse(items(now).any { it.id == "quit" })
    }

    @Test fun `the menu is drawn, at its full width, in every state`() {
        for (open in listOf(null) + Section.entries) {
            val p = TrayMenu({ now.copy(speed = 24_600_000, moving = "Holiday.mp4") }, {}).picture(open)
            java.io.File("build/pictures").apply { mkdirs() }.let { javax.imageio.ImageIO.write(p, "png", it.resolve("menu-${open ?: "closed"}.png")) }
            assertEquals(312, p.width)
            assertTrue("$open: ${p.height} tall", p.height > 250)
            // Its ground is there, and so are words on it.
            assertEquals(255, p.getRGB(p.width / 2, 4) ushr 24)
            val light = (0 until p.width).sumOf { x -> (0 until p.height).count { y -> java.awt.Color(p.getRGB(x, y)).green > 200 } }
            assertTrue("$open: $light light points", light > 500)
        }
    }

    @Test fun `it opens above the icon and inside the screen, whichever side the taskbar is on`() {
        val size = Dimension(312, 400)
        val below = Rectangle(0, 0, 1920, 1040)
        assertEquals(Point(1600, 632), TrayMenu.spot(Point(1900, 1060), size, below))
        assertEquals("taskbar on top", Point(1600, 48), TrayMenu.spot(Point(1900, 20), size, Rectangle(0, 40, 1920, 1040)))
        assertEquals("taskbar on the left", Point(56, 592), TrayMenu.spot(Point(20, 1000), size, Rectangle(48, 0, 1872, 1080)))
    }

    @Test fun `a closed window is kept ready, then ended, and only then`() {
        assertEquals(WindowLife.Do.Start, WindowLife.open(WindowLife.State.NONE))
        assertEquals(WindowLife.Do.Show, WindowLife.open(WindowLife.State.WARM))
        assertEquals("pressed twice", WindowLife.Do.Nothing, WindowLife.open(WindowLife.State.STARTING))
        assertEquals(WindowLife.Do.Nothing, WindowLife.rest(WindowLife.State.WARM, WindowLife.WARM_MS - 1))
        assertEquals(WindowLife.Do.End, WindowLife.rest(WindowLife.State.WARM, WindowLife.WARM_MS))
        assertEquals("never while it is on screen", WindowLife.Do.Nothing, WindowLife.rest(WindowLife.State.SHOWN, Long.MAX_VALUE))
    }

    @Test fun `the window starts from the same install, and its key is never on the command line`() {
        val installed = WindowLife.command("C:\\F\\Filet Desktop Network Tool.exe", "java", "a.jar", { it.endsWith(WindowLife.EXE) }, "about")
        assertTrue(installed.first().endsWith("Filet Desktop.exe"))
        assertEquals(listOf("--window", "--page=about"), installed.drop(1))
        val built = WindowLife.command(null, "java", "a.jar", { false }, null)
        assertEquals("java", built.first())
        assertTrue(built.containsAll(listOf("-cp", "a.jar", WindowLife.MAIN, "--window")))
        assertFalse((installed + built).any { it.contains("TOKEN") || it.contains(WindowLife.PORT) })
    }
}
