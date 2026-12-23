package dev.niccc2007.filet.settings

import dev.niccc2007.filet.docs.ReadingSettings
import dev.niccc2007.filet.docs.TableMode
import dev.niccc2007.filet.readers.book.BookLook
import dev.niccc2007.filet.readers.book.Turning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerOptionTest {
    private val first = ViewerSettings()

    @Test fun `every choice of every option can be made, is then in force, and changes nothing else`() {
        for (o in ViewerOption.entries) for (i in 0 until (o.choices?.size ?: 2)) {
            val s = o.with(first, i)
            assertEquals("$o", i, o.at(s))
            assertNull("$o", o.note(s))
            for (other in ViewerOption.entries - o) assertEquals("$o moved $other", other.at(first), other.at(s))
        }
    }

    @Test fun `each opens as it did before there was a choice`() {
        assertEquals("Pages", ViewerOption.WORD_OPENS.now(first))
        assertEquals("Fit the screen", ViewerOption.SHEET_OPENS.now(first))
        assertEquals("Curl", ViewerOption.COMIC_TURNING.now(first))
    }

    @Test fun `a size between the steps is said, and none is lit`() {
        val s = first.copy(book = BookLook(size = 110), reading = ReadingSettings(size = 112, tables = TableMode.COMPACT))
        assertEquals(-1, ViewerOption.BOOK_SIZE.at(s))
        assertEquals("110%", ViewerOption.BOOK_SIZE.now(s))
        assertEquals("Now 110%", ViewerOption.BOOK_SIZE.note(s))
        assertEquals("Now 112%, from a pinch", ViewerOption.DOC_SIZE.note(s))
        assertEquals("Compact, chosen on a document", ViewerOption.DOC_TABLES.note(s))
    }

    @Test fun `every option is on the page, in the search once, and found by what it offers`() {
        for (o in ViewerOption.entries) assertEquals("$o", 1, SETTINGS_INDEX.count { it.key == o.key && it.title == o.label })
        for ((word, o) in listOf("sepia" to ViewerOption.BOOK_PAPER, "curl" to ViewerOption.COMIC_TURNING, "docx" to ViewerOption.WORD_OPENS, "excel" to ViewerOption.SHEET_OPENS)) {
            assertTrue(word, SettingsSearch.find(word).any { it.key == o.key })
        }
        assertEquals("Comics · Ebooks · Viewers", SettingsSearch.pathOf(SETTINGS_INDEX.first { it.key == ViewerOption.COMIC_TURNING.key }))
    }

    @Test fun `comics turn as books do until they have a way of their own`() {
        assertEquals(Turning.INSTANT, Turning.forComics(null, Turning.INSTANT))
        assertEquals("pictures don't scroll", Turning.SLIDE, Turning.forComics(null, Turning.SCROLL))
        assertEquals(Turning.CURL, Turning.forComics("CURL", Turning.INSTANT))
        assertEquals("a settings file can say anything", Turning.CURL, Turning.forComics("SCROLL", Turning.CURL))
    }
}
