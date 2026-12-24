package dev.niccc2007.filet.desktop.window

import dev.niccc2007.filet.desktop.core.IndexFacts
import dev.niccc2007.filet.desktop.index.WhoIndexes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareStartTest {
    @Test fun `whole drives, without the one the system is on`() {
        assertEquals(setOf("D:\\", "E:\\"), ShareStart.ticked(listOf("C:\\", "D:\\", "E:\\"), "C:"))
        assertEquals("with one drive nothing is chosen for you", emptySet<String>(), ShareStart.ticked(listOf("C:\\"), "c:"))
        assertEquals(emptySet<String>(), ShareStart.ticked(listOf("/"), "/"))
    }

    @Test fun `the index says what is wrong and what it is`() {
        assertEquals(listOf("EXPLORER_OFF", "EXPLORER_STOPPED", "EXPLORER_OTHER"), WhoIndexes.entries.filter { IndexWords.explorer(it).second }.map { it.name })
        assertEquals("Deleted", IndexWords.size(IndexFacts(off = true, bytes = 12)))
        assertTrue(IndexWords.size(IndexFacts(bytes = 34_000_000, reading = true)).endsWith("reading"))
    }
}
