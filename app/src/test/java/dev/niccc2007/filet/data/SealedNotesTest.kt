package dev.niccc2007.filet.data

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SealedNotesTest {

    @Test
    fun `kept counts the texts and their size, and nothing else`() {
        val all = mapOf("/a/b.mp4" to "{\"x\":1}", "/c.mp3" to "{}", "flag" to true, "n" to 3)
        val k = Kept.of(all)
        assertEquals(2, k.files)
        assertEquals(("/a/b.mp4".length + 7 + "/c.mp3".length + 2).toLong(), k.bytes)
    }

    @Test
    fun `kept of nothing is nothing`() {
        assertEquals(Kept(0, 0), Kept.of(emptyMap<String, Any>()))
    }

    @Test
    fun `kept counts bytes as stored, not characters`() {
        assertEquals(2L + 2L, Kept.of(mapOf("é" to "é")).bytes)
    }

    @Test
    fun `a renamed file's key is rewritten`() {
        assertEquals(mapOf("/m/a.mp4" to "/m/b.mp4"), SealedNotes.rekey(listOf("/m/a.mp4", "/m/c.mp4"), "/m/a.mp4", "/m/b.mp4"))
    }

    @Test
    fun `a moved folder takes everything inside it and not a neighbour with the same start`() {
        val moved = SealedNotes.rekey(listOf("/m/f/a.mp4", "/m/f/s/b.mp4", "/m/f2/c.mp4", "/m/f"), "/m/f", "/n/g")
        assertEquals(mapOf("/m/f/a.mp4" to "/n/g/a.mp4", "/m/f/s/b.mp4" to "/n/g/s/b.mp4", "/m/f" to "/n/g"), moved)
        assertFalse("/m/f2/c.mp4" in moved)
    }

    @Test
    fun `rekey finds nothing for an unrelated path`() {
        assertTrue(SealedNotes.rekey(listOf("/x/y"), "/m", "/n").isEmpty())
    }

    @Test
    fun `only a file in the store's own folder inside the bin folder is its own step`() {
        val dir = dev.niccc2007.filet.vfs.BinPaths.DIR
        val own = VPath.parse("local:///s/$dir/parts/abc.parts.json.part")
        assertTrue(SealedNotes.isOwnStep(own, "parts"))
        assertFalse(SealedNotes.isOwnStep(own, "marks"))
        assertFalse(SealedNotes.isOwnStep(VPath.parse("local:///s/parts/abc.json"), "parts"))
    }
}
