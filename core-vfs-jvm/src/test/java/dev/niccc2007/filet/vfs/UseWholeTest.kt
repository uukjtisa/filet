package dev.niccc2007.filet.vfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class UseWholeTest {
    private val said = ArrayList<String>()

    /** As a network drive's: closing is what makes the file. */
    private inner class Sent : ByteArrayOutputStream(), Abortable {
        override fun close() { said += "made" }
        override fun abort() { said += "dropped" }
    }

    private inner class Local : ByteArrayOutputStream() {
        override fun close() { said += "closed" }
    }

    private fun early(): Int = Sent().useWhole { return 7 }

    @Test
    fun `a file is made only when all of it was written`() {
        assertEquals(3, Sent().useWhole { it.write(1); 3 })
        assertTrue(runCatching { Sent().useWhole<Sent, Unit> { it.write(1); throw IOException("read") } }.exceptionOrNull()?.message == "read")
        assertEquals(7, early())
        runCatching { Local().useWhole<Local, Unit> { throw IOException("read") } }
        assertEquals(listOf("made", "dropped", "made", "closed"), said)
    }
}
