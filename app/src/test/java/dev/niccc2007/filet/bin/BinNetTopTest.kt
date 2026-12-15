package dev.niccc2007.filet.bin

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a network drive's bin may go, tried from the connection's top down to the item's folder. */
class BinNetTopTest {

    private fun p(s: String) = VPath.parse(s)

    @Test fun `a share under a code is reached by walking down from the connection's top`() {
        val item = p("dav:///conn1/a/code7/Users/Documents/Old game")
        val tops = Bins.netTops(Bins.topOf(item)!!, item).map { it.toString() }
        assertEquals(
            listOf(
                "dav:///conn1",
                "dav:///conn1/a",
                "dav:///conn1/a/code7",
                "dav:///conn1/a/code7/Users",
                "dav:///conn1/a/code7/Users/Documents",
            ),
            tops,
        )
    }

    @Test fun `an item at the connection's top has only the top`() {
        val item = p("smb:///conn2/notes.txt")
        assertEquals(listOf("smb:///conn2"), Bins.netTops(Bins.topOf(item)!!, item).map { it.toString() })
    }

    @Test fun `a top the item is not under gives nothing`() {
        assertTrue(Bins.netTops(p("dav:///other"), p("dav:///conn1/a/b")).isEmpty())
    }
}
