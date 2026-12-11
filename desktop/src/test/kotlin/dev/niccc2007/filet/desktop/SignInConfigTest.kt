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

    @Test
    fun `an edit that points the share elsewhere remounts, a new name alone does not`() {
        val p = KnownPhone("p1", "LGN", "LGN", "192.168.5.24", 22222, "tres33", user = "sam")
        assertFalse(MountModel.moves(p, "192.168.5.24", 22222, "tres33", "sam", ""))
        assertFalse(MountModel.moves(p, "192.168.5.24 ", 22222, "tres33", " sam", ""))
        assertTrue(MountModel.moves(p, "192.168.5.30", 22222, "tres33", "sam", ""))
        assertTrue(MountModel.moves(p, "192.168.5.24", 22223, "tres33", "sam", ""))
        assertTrue(MountModel.moves(p, "192.168.5.24", 22222, "new1", "sam", ""))
        assertTrue(MountModel.moves(p, "192.168.5.24", 22222, "tres33", "", ""))
        // A password typed again is a new sign-in, which the drive must be mounted with.
        assertTrue(MountModel.moves(p, "192.168.5.24", 22222, "tres33", "sam", "pw12"))
    }

    @Test
    fun `Edit says what is missing, and asks for the password only when the drive must sign in again`() {
        assertNull(MountModel.editBlocker("LGN", "192.168.5.24", "22222", "tres33", true, "sam", "", moves = false))
        assertEquals("Type the password.", MountModel.editBlocker("LGN", "192.168.5.30", "22222", "tres33", true, "sam", "", moves = true))
        assertEquals("Type a port from 1 to 65535.", MountModel.editBlocker("LGN", "192.168.5.24", "70000", "tres33", false, "", "", moves = true))
        assertEquals("Type the address.", MountModel.editBlocker("LGN", "", "22222", "tres33", false, "", "", moves = true))
        assertEquals("Type a name.", MountModel.editBlocker(" ", "192.168.5.24", "22222", "tres33", false, "", "", moves = false))
    }

    @Test
    fun `a share that asks its prober to sign in is answering, not refused`() {
        val asked = dev.niccc2007.filet.desktop.mount.ProbeResult.Refused("This share needs a user name and password.", 401)
        assertEquals(true, MountModel.nextHealth(null, asked).answering)
        val wrongCode = dev.niccc2007.filet.desktop.mount.ProbeResult.Refused("Wrong access code.", 403)
        assertEquals(false, MountModel.nextHealth(null, wrongCode).answering)
    }

    @Test
    fun `a letter chosen while away is kept, and taken only once the drive answers and the letter is free`() {
        val t = dev.niccc2007.filet.desktop.mount.DavTarget("192.168.5.28", 11111, false, "/a/", "tres3")
        val phone = KnownPhone("p1", "NCO", "NCO", "192.168.5.28", 11111, "tres3", letter = 'X', moveTo = 'Y')
        val row = MountModel.PhoneRow("p1", phone, null, dev.niccc2007.filet.desktop.mount.Attached(t, "X:"))
        assertNull(MountModel.pendingMove(row, answering = false, taken = emptySet()))
        assertNull(MountModel.pendingMove(row, answering = null, taken = emptySet()))
        assertEquals('Y', MountModel.pendingMove(row, answering = true, taken = emptySet()))
        assertNull(MountModel.pendingMove(row, answering = true, taken = setOf('Y')))
        assertNull(MountModel.pendingMove(row.copy(drive = dev.niccc2007.filet.desktop.mount.Attached(t, "Y:")), answering = true, taken = emptySet()))
        assertNull(MountModel.pendingMove(row.copy(phone = phone.copy(moveTo = null)), answering = true, taken = emptySet()))

        val c = Config(account = Account("bcd234fgh5"), deviceId = "dev-1", phones = listOf(phone))
        assertEquals('Y', ConfigCodec.decode(ConfigCodec.encode(c)) { fixed }.config.phones.single().moveTo)
    }
}
