package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which drives are away, and which files go off the lists with them. */
class DriveStandingTest {

    private val nas = VPath("smb", "/n1")
    private val other = VPath("smb", "/n10")
    private val card = VPath("local", "/storage/ABCD-1234")

    @Test fun `one miss is a slow moment and two are a drive that is away`() {
        val s = DriveStanding()
        s.missed(nas)
        assertTrue(s.gone.value.isEmpty())
        s.missed(nas)
        assertEquals(setOf(nas), s.gone.value)
        s.answered(nas)
        assertTrue(s.gone.value.isEmpty())
        s.missed(nas)
        assertTrue("counted from the start again", s.gone.value.isEmpty())
    }

    @Test fun `a tap that found it out is believed at once, and so is its answer`() {
        val s = DriveStanding()
        s.lost(nas)
        assertEquals(setOf(nas), s.gone.value)
        s.answered(nas)
        assertTrue(s.gone.value.isEmpty())
    }

    @Test fun `a card pulled out is away until it is back, and a removed connection is nobody's`() {
        val s = DriveStanding()
        s.unplugged(listOf(card))
        s.lost(nas)
        assertEquals(setOf(card, nas), s.gone.value)
        s.keepOnly(listOf(VPath("local", "/storage/emulated/0")))
        assertEquals("a card isn't in the list of drives while it is out", setOf(card), s.gone.value)
        s.unplugged(emptyList())
        assertTrue(s.gone.value.isEmpty())
    }

    @Test fun `only that drive's files go, and what is inside its archives`() {
        val gone = setOf(nas, card)
        val rows = listOf(
            VPath("smb", "/n1/films/a.mp4"), VPath("smb", "/n10/b.txt"), VPath("sftp", "/n1/c.txt"), VPath("local", "/storage/ABCD-1234/d.jpg"),
            VPath("zip", "/storage/ABCD-1234/e.zip!/f.txt"), VPath("local", "/storage/ABCD-12345/g.jpg"), VPath("local", "/storage/emulated/0/h.jpg"),
            VPath("zip", "/n1/i.zip!/j"),
        )
        assertEquals(listOf("b.txt", "c.txt", "g.jpg", "h.jpg", "j"), DriveStanding.without(rows, gone) { it }.map { it.name })
        assertTrue("the same list, untouched, with nothing away", DriveStanding.without(rows, emptySet()) { it } === rows)
        assertTrue(DriveStanding.isOn(nas, gone))
        assertFalse(DriveStanding.isOn(other, gone))
    }

    @Test fun `a file belongs to the innermost drive`() {
        val whole = VPath("local", "/storage/emulated/0")
        val inner = VPath("local", "/storage/emulated/0/lent")
        assertEquals(inner, DriveStanding.driveOf(VPath("local", "/storage/emulated/0/lent/a"), listOf(whole, inner)))
        assertEquals(whole, DriveStanding.driveOf(VPath("local", "/storage/emulated/0/b"), listOf(whole, inner)))
        assertEquals(null, DriveStanding.driveOf(VPath("smb", "/x/b"), listOf(whole, inner)))
        assertEquals("the whole of a connection", VPath("ftp", "/"), DriveStanding.driveOf(VPath("ftp", "/a/b"), listOf(VPath("ftp", "/"))))
    }

    @Test fun `the file is only given up when its drive answers`() {
        val f = DriveStanding.Finding.entries.associateBy { it.name }
        assertEquals(f["THERE"], DriveStanding.finding(file = true, drive = false))
        assertEquals("not mounted says no such file too", f["DRIVE_GONE"], DriveStanding.finding(file = false, drive = false))
        assertEquals(f["DRIVE_GONE"], DriveStanding.finding(file = null, drive = false))
        assertEquals(f["FILE_GONE"], DriveStanding.finding(file = false, drive = true))
        assertEquals(f["SLOW"], DriveStanding.finding(file = null, drive = true))
    }
}
