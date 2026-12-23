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
        // fifty thousand edits. you can type fast
        val edits = (0 until 50_000).map { Triple(it * 2L, 1L, "bb".toByteArray()) }
        d.replaceAll(edits)
        assertEquals("bb-".repeat(50_000), d.all())
        d.undo()
        assertEquals(text, d.all())
        assertEquals(1, d.pieceCount)
    }

    @Test fun `a slice pastes by reference, at any size, and undoes in one step`() {
        val d = doc("0123456789")
        val clip = d.slice(2, 6)
        d.insertPieces(10, 0, clip)
        assertEquals("01234567892345", d.all())
        d.insertPieces(0, 2, clip)
        assertEquals("234523456789" + "2345", d.all())
        d.undo()
        d.undo()
        assertEquals("0123456789", d.all())
        // From another source: read where it is.
        val other = MemorySource("abc".toByteArray())
        d.insertPieces(5, 0, listOf(Pieces.Piece(false, 0, 3, other)))
        assertEquals("01234abc56789", d.all())
    }

    @Test fun `unsaved is measured from the last save`() {
        val d = doc("abc")
        d.replace(3, 0, "d".toByteArray())
        assertTrue(d.changed)
        d.markSaved()
        assertFalse(d.changed)
        d.replace(4, 0, "e".toByteArray())
        assertTrue(d.changed)
        d.undo()
        assertFalse("back at the save", d.changed)
        d.undo()
        assertTrue("before the save is a change from the file", d.changed)
    }
}
