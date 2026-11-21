package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Test

/** The delete question names what it deletes. See [DeleteWords]. */
class DeleteWordsTest {

    @Test
    fun `one file is named in the title, so the body is the warning alone`() {
        assertEquals(DeleteWords.WARNING, DeleteWords.body(listOf("a.jpg"), 1))
    }

    @Test
    fun `several files are listed, the rest counted`() {
        val names = (1..7).map { "f$it.txt" }
        assertEquals(
            "\u2022 f1.txt\n\u2022 f2.txt\n\u2022 f3.txt\n\u2022 f4.txt\n\u2022 f5.txt\nand 2 more\n\n" + DeleteWords.WARNING,
            DeleteWords.body(names, 7),
        )
        assertEquals("\u2022 a\n\u2022 b\n\n" + DeleteWords.WARNING, DeleteWords.body(listOf("a", "b"), 2))
    }

    @Test
    fun `the question and its button say how many of the ticked will go`() {
        assertEquals("Delete 100 items?", DeleteWords.title(100, 100))
        assertEquals("Delete 97 of 100 items?", DeleteWords.title(97, 100))
        assertEquals("Delete 1 of 100 items?", DeleteWords.title(1, 100))
        assertEquals("Nothing ticked to delete", DeleteWords.title(0, 100))
        assertEquals("Delete", DeleteWords.confirm(100, 100))
        assertEquals("Delete 97", DeleteWords.confirm(97, 100))
    }
}
