package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CleanUpJournalTest {

    private val entry = CleanUpJournal.Entry(
        VPath("local", "/storage/emulated/0/Music/a song.mp3"),
        old = mapOf("Title" to "05 - R U Mine? (Official Video)", "Artist" to "", "Track" to ""),
        new = mapOf("Title" to "R U Mine?", "Artist" to "Arctic Monkeys", "Track" to "5"),
    )

    @Test
    fun `a journal reads back as it was written`() {
        val journal = CleanUpJournal(1_733_000_000_000, listOf(entry, entry.copy(path = VPath("local", "/x/\"quoted\" é.flac"))))
        assertEquals(journal, CleanUpJournal.decode(journal.encode()))
    }

    @Test
    fun `what is not a journal of this version is none`() {
        assertNull(CleanUpJournal.decode(""))
        assertNull(CleanUpJournal.decode("{}"))
        assertNull(CleanUpJournal.decode("""{"v":2,"at":1}"""))
    }

    @Test
    fun `lines appended one by one read back, and a line cut short is skipped`() {
        val text = CleanUpJournal.header(5) + CleanUpJournal.line(entry) + CleanUpJournal.line(entry).take(30)
        assertEquals(CleanUpJournal(5, listOf(entry)), CleanUpJournal.decode(text))
        assertEquals(CleanUpJournal(5, emptyList()), CleanUpJournal.decode(CleanUpJournal.header(5)))
    }

    @Test
    fun `undo puts back every field that still says what was written`() {
        val now = mapOf("Title" to "R U Mine?", "Artist" to "Arctic Monkeys", "Track" to "5", "Album" to "AM")
        assertEquals(
            mapOf("Title" to "05 - R U Mine? (Official Video)", "Artist" to "", "Track" to ""),
            CleanUpJournal.undo(entry, now),
        )
    }

    @Test
    fun `a field changed since is the newer word and stays`() {
        val now = mapOf("Title" to "R U Mine? (2013)", "Artist" to "Arctic Monkeys", "Track" to "5")
        assertEquals(mapOf("Artist" to "", "Track" to ""), CleanUpJournal.undo(entry, now))
        assertEquals(emptyMap<String, String>(), CleanUpJournal.undo(entry, emptyMap()))
    }
}
