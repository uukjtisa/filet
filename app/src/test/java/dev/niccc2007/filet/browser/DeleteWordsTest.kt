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
}
