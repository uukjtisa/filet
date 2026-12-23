package dev.niccc2007.filet.webdav

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One address lookup at a time, whoever asks, and none that can stop the rest. */
class LookupLineTest {
    private val line = LookupLine<String>()
    private fun next(wanted: (String) -> Boolean = { true }) = line.next(wanted)

    @Test
    fun `one runs at a time, in the order they came`() {
        line.add("a", "A"); line.add("b", "B")
        val a = next()!!
        assertEquals("A", a.ask)
        assertNull("one is running", next())
        assertTrue(line.end(a, LookupLine.End.ANSWERED))
        assertEquals("B", next()!!.ask)
    }

    @Test
    fun `one without an answer is let go of, and stands behind the others from then on`() {
        line.add("gone", "gone"); line.add("phone", "phone")
        val gone = next()!!
        assertTrue(line.end(gone, LookupLine.End.SILENT))
        assertFalse("its answer comes too late to end another's turn", line.end(gone, LookupLine.End.ANSWERED))
        val phone = next()!!
        assertEquals("phone", phone.ask)
        line.end(phone, LookupLine.End.ANSWERED)
        assertNull("it isn't asked again by itself", next())
        // The next round hears both again, the dead one first.
        line.add("gone", "gone"); line.add("phone", "phone")
        assertEquals("phone", next()!!.ask)
    }

    @Test
    fun `a refused one goes again, but not for ever`() {
        line.add("a", "A")
        repeat(LookupLine.TRIES) { line.end(next()!!, LookupLine.End.REFUSED) }
        assertNull(next())
    }

    @Test
    fun `a closed list takes no time, and the same service twice is one lookup`() {
        line.add("a", "closed"); line.add("b", "old"); line.add("b", "new")
        val b = next { it != "closed" }!!
        assertEquals("new", b.ask)
        line.end(b, LookupLine.End.ANSWERED)
        assertNull(next { it != "closed" })
    }

    @Test
    fun `nothing else in the app looks a service up by itself`() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val by = main.walkTopDown().filter { it.extension == "kt" && ".resolveService(" in it.readText() }.map { it.name }.toList()
        assertEquals(listOf("NsdLookup.kt"), by)
    }
}
