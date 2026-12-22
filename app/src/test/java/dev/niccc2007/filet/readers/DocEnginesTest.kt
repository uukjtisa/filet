package dev.niccc2007.filet.readers

import dev.niccc2007.filet.readers.DocEngines.Draw
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.types.FileTypes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocEnginesTest {
    @Test fun `books and comics are read, and other archives are not books`() {
        for (n in listOf("a.epub", "A.EPUB", "a.b.azw3", "a.mobi", "a.prc", "a.kf8", "a.kepub", "a.kepub.epub", "a.fb2.zip", "a.cbz", "a.CBR", "a.cb7", "a.cbt")) assertTrue(n, DocEngines.isBook(n))
        for (n in listOf("a.zip", "a.rar", "a.7z", "a.tar", "epub", ".epub", "a.epub.zip", "a.epub.bak", "a.docx", "")) assertFalse(n, DocEngines.isBook(n))
    }

    @Test fun `a comic in any archive is one kind to the engine`() {
        for (n in listOf("a.cbz", "a.cbr", "a.cb7", "a.cbt")) {
            assertEquals(n, ".cbz", DocEngines.bookKind(n))
            assertTrue(n, DocEngines.isComic(n))
            assertTrue("$n is still offered to look inside", Archives.canList(n))
        }
        assertFalse(DocEngines.isComic("a.epub"))
        assertEquals(".fb2.zip", DocEngines.bookKind("a.fb2.zip"))
    }

    @Test fun `every kind of book is in the type table, under a type the book reader takes`() {
        val taken = Regex("mimeType=\"([^\"]+)\"").findAll(MANIFEST.substringAfter(".open.BookReader").substringBefore("</activity-alias>")).map { it.groupValues[1] }.toSet()
        for (e in listOf("epub", "kepub", "mobi", "prc", "azw", "azw3", "kf8", "fb2", "fbz", "cbz", "cbr", "cb7", "cbt")) {
            assertTrue("$e: ${FileTypes.mime(e)}", FileTypes.mime(e) in taken)
        }
    }

    @Test fun `each type and who draws it`() {
        val want = mapOf("a.docx" to Draw.WORD, "a.pptx" to Draw.SLIDES, "a.XLSX" to Draw.SHEET, "a.csv" to Draw.SHEET, "a.epub" to Draw.BOOK, "a.ods" to Draw.PLAIN, "a.doc" to Draw.PLAIN, "a.md" to Draw.PLAIN, "docx" to Draw.PLAIN)
        for ((n, d) in want) assertEquals(n, d, DocEngines.drawFor(n))
    }

    private companion object {
        val MANIFEST = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").map(::File).first { it.isFile }.readText()
    }
}
