package dev.niccc2007.filet.text.big

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The piece table: edits read back exactly, and undo returns the very bytes that were there. */
class PiecesTest {

    private fun doc(s: String) = Pieces(MemorySource(s.toByteArray()))

    private fun Pieces.all(): String {
        val b = ByteArray(length.toInt())
        read(0, b, 0, b.size)
        return String(b)
    }

    @Test fun `inserts, deletes and replaces read back as the text they make`() {
        val d = doc("hello world")
        d.replace(5, 0, ",".toByteArray())
        assertEquals("hello, world", d.all())
        d.replace(0, 1, "J".toByteArray())
        assertEquals("Jello, world", d.all())
        d.replace(7, 5, ByteArray(0))
        assertEquals("Jello, ", d.all())
        d.replace(d.length, 0, "there".toByteArray())
        assertEquals("Jello, there", d.all())
        // A read across piece edges, starting inside one.
        val b = ByteArray(6)
        assertEquals(6, d.read(3, b, 0, 6))
        assertEquals("lo, th", String(b))
    }

    @Test fun `undo puts back exactly what was there and redo does it again`() {
        val d = doc("abcdef")
        d.replace(2, 2, "XYZ".toByteArray())
        d.replace(0, 1, ByteArray(0))
        assertEquals("bXYZef", d.all())
        d.undo()
        assertEquals("abXYZef", d.all())
        d.undo()
        assertEquals("abcdef", d.all())
        assertFalse("back to the file as opened", d.changed)
        assertEquals(1, d.pieceCount)
        d.redo()
        assertEquals("abXYZef", d.all())
        assertTrue(d.changed)
    }

    @Test fun `a run of typing undoes as one step, and a new edit clears redo`() {
        val d = doc("ab")
        for ((i, c) in "xyz".withIndex()) d.replace(1L + i, 0, c.toString().toByteArray(), typing = true)
        assertEquals("axyzb", d.all())
        d.undo()
        assertEquals("ab", d.all())
        d.redo()
        d.undo()
        d.replace(0, 0, "Q".toByteArray())
        assertFalse(d.canRedo)
    }

    @Test fun `replace all is one pass and one undo, over many matches`() {
        val text = "a-".repeat(50_000)
        val d = doc(text)
        val edits = (0 until 50_000).map { Triple(it * 2L, 1L, "bb".toByteArray()) }
        d.replaceAll(edits)
        assertEquals("bb-".repeat(50_000), d.all())
        d.undo()
        assertEquals(text, d.all())
        assertEquals(1, d.pieceCount)
    }
}
