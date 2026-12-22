package dev.niccc2007.filet.readers

import dev.niccc2007.filet.readers.DocEngines.Draw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocEnginesTest {
    @Test fun `books are read, and other zips and comics in RAR are not books`() {
        for (n in listOf("a.epub", "A.EPUB", "a.b.azw3", "a.mobi", "a.fb2.zip", "a.cbz")) assertTrue(n, DocEngines.isBook(n))
        for (n in listOf("a.zip", "a.cbr", "epub", ".epub", "a.epub.zip", "a.epub.bak", "a.docx", "")) assertFalse(n, DocEngines.isBook(n))
    }

    @Test fun `each type and who draws it`() {
        val want = mapOf("a.docx" to Draw.WORD, "a.pptx" to Draw.SLIDES, "a.XLSX" to Draw.SHEET, "a.csv" to Draw.SHEET, "a.epub" to Draw.BOOK, "a.ods" to Draw.PLAIN, "a.doc" to Draw.PLAIN, "a.md" to Draw.PLAIN, "docx" to Draw.PLAIN)
        for ((n, d) in want) assertEquals(n, d, DocEngines.drawFor(n))
    }
}
