package dev.niccc2007.filet.readers

import dev.niccc2007.filet.readers.engine.DocReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ReaderClockTest {
    private var at = 1_000L
    private val said = ArrayList<String>()
    private val clock = ReaderClock("docx, 812 KB", { at }) { said += it }

    @Test fun `the engine's own times are counted from the tap`() {
        at += 40
        clock.asking()
        clock.took(DocReport.Took(300, 320, 900, 1_500, 1_540, -1), pages = 0)
        assertEquals("docx, 812 KB: asked at 40 ms, engine up 340, read 360, parsed 940, first page 1540, drawn 1580 (ms from the tap)", said.single())
    }

    @Test fun `a viewer without an engine, and a move`() {
        at += 250
        clock.at("opened", pages = 12)
        clock.pan(DocReport.Pan(2_000, 100, 20, 48))
        assertEquals(listOf("docx, 812 KB, 12 pages or sheets: opened 250 (ms from the tap)", "docx, 812 KB: moved for 2000 ms, 50 frames a second, 20 missed, longest 48 ms"), said)
    }

    @Test fun `never a name, not even in a strange ending`() {
        assertEquals("pdf, 3 KB", ReaderClock.kind("Salary 2026.PDF", 2_049))
        assertEquals("a file, 1 KB", ReaderClock.kind("notes.My Secret", 1))
        assertEquals("a file", ReaderClock.kind("Salary", -1))
        for (n in listOf("Salary 2026.docx", "a.b.Salary", ".Salary")) assertFalse(n, ReaderClock.kind(n, 9).contains("salary", ignoreCase = true))
    }
}
