package dev.niccc2007.filet.desktop

import dev.niccc2007.filet.desktop.ui.MountModel
import dev.niccc2007.filet.desktop.ui.WindowEdges
import dev.niccc2007.filet.vfs.HttpDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Dimension
import java.awt.Rectangle

class SignInConfigTest {
    private val fixed = Config(account = Account("bcd234fgh5"), deviceId = "dev-1")

    @Test
    fun `a share's sign-in and a phone's user survive the file, and a file without them has none`() {
        val c = Config(
            shares = listOf(Share("D:\\Media", "Media", true, "media", user = "sam", ha1 = HttpDigest.ha1("sam", "pw12"))),
            account = Account("bcd234fgh5"),
            deviceId = "dev-1",
            phones = listOf(KnownPhone("p1", "LGN", "LGN", "192.168.5.24", 22222, "tres33", user = "sam")),
        )
        val back = ConfigCodec.decode(ConfigCodec.encode(c)) { fixed }
        assertEquals(c, back.config)
        assertFalse(back.repaired)
        assertTrue(back.config.shares.single().signIn)

        val old = Config(shares = listOf(Share("D:\\Media", "Media", true, "media")), account = Account("bcd234fgh5"), deviceId = "dev-1")
        val oldBack = ConfigCodec.decode(ConfigCodec.encode(old)) { fixed }
        assertFalse(oldBack.config.shares.single().signIn)
        assertFalse(oldBack.repaired)
    }

    @Test
    fun `the Mount sheet waits for a sign-in only after the code`() {
        assertEquals("Type the access code shown on the device.", MountModel.mountBlocker(true, "", null, true, false, signInMissing = true))
        assertEquals("Type the user name and password.", MountModel.mountBlocker(true, "tres33", null, true, false, signInMissing = true))
        assertNull(MountModel.mountBlocker(true, "tres33", null, true, false))
    }

    @Test
    fun `a resize by the left edge keeps the right edge still, and never goes below the minimum`() {
        val start = Rectangle(100, 100, 800, 600)
        val min = Dimension(640, 480)
        assertEquals(Rectangle(50, 100, 850, 600), WindowEdges.resized(start, -50, 0, 1, 0, -1, 0, min))
        assertEquals(Rectangle(260, 100, 640, 600), WindowEdges.resized(start, 400, 0, 1, 0, -1, 0, min))
        assertEquals(Rectangle(100, 100, 900, 700), WindowEdges.resized(start, 100, 100, 0, 0, 1, 1, min))
        assertEquals(Rectangle(100, 220, 800, 480), WindowEdges.resized(start, 0, 300, 0, 1, 0, -1, min))
    }
}
