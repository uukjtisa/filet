package dev.niccc2007.filet.readers.sheet

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetCutTest {
    private fun row(r: Int, word: Int = r) = """<row r="$r"><c r="A$r" t="s"><v>$word</v></c><c r="B$r"><f>A1:A9</f><v>${r * 1000}</v></c></row>"""
    private fun sheet(rows: Int, rest: String = "") = """<worksheet><cols/><sheetData>${(1..rows).joinToString("") { row(it) }}</sheetData>$rest</worksheet>"""
    private fun words(n: Int) = "<sst count=\"$n\">" + (0 until n).joinToString("") { if (it == 1) "<si/>" else "<si><t>w$it</t></si>" } + "</sst>"
    private fun book(vararg parts: Pair<String, String>): ByteArrayInputStream {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((n, s) in parts) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() } }
        return ByteArrayInputStream(out.toByteArray())
    }
    private fun read(b: ByteArray) = ZipInputStream(ByteArrayInputStream(b)).use { z -> generateSequence { z.nextEntry }.associate { it.name to z.readBytes().toString(Charsets.UTF_8) } }
    private val one = "xl/worksheets/sheet1.xml"
    private val list = "xl/sharedStrings.xml"

    @Test fun `the first rows, what follows them, and the words they use`() {
        val got = read(SheetCut.of(book(list to words(9000), "xl/styles.xml" to "<s/>", one to sheet(8000, "<mergeCells/>"), "xl/worksheets/sheet2.xml" to sheet(4)))!!)
        assertEquals(sheet(300, "<mergeCells/>"), got[one])
        assertEquals("a short sheet is as it was", sheet(4), got["xl/worksheets/sheet2.xml"])
        assertEquals("<s/>", got["xl/styles.xml"])
        assertTrue(got[list]!!.endsWith("<si><t>w300</t></si></sst>"))
        assertTrue("an empty one keeps its number", "<si><t>w0</t></si><si/><si><t>w2</t></si>" in got[list]!!)
    }

    @Test fun `the pieces it is read in don't matter`() {
        val whole = sheet(5000).toByteArray()
        for (size in listOf(1, 7, 4096)) {
            val slow = object : ByteArrayInputStream(whole) { override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, size)) }
            val s = SheetCut.sheet(slow, 10)!!
            assertEquals(sheet(10), s.bytes.toString(Charsets.UTF_8))
            assertEquals(4990, s.left)
        }
    }

    @Test fun `a sheet that breaks off right after a tag began, or has a lone one in it`() {
        assertNull(SheetCut.sheet(ByteArrayInputStream((sheet(20).substringBefore("</sheetData>") + "<").toByteArray()), 5))
        val odd = sheet(20).replace("<v>7</v>", "<v>7</v></r></ro<")
        assertEquals("near misses don't count", 15, SheetCut.sheet(ByteArrayInputStream(odd.toByteArray()), 5)!!.left)
    }

    @Test fun `not cut when it isn't worth it, or the first rows need the others`() {
        assertNull("short", SheetCut.of(book(one to sheet(900))))
        for (rest in listOf(
            """<conditionalFormatting sqref="B1:B9"><cfRule type="colorScale"><colorScale/></cfRule></conditionalFormatting>""",
            """<conditionalFormatting><cfRule type="top10" rank="3"/></conditionalFormatting>""",
            """<conditionalFormatting><cfRule type="expression"><formula>B1&gt;AVERAGE(B:B)</formula></cfRule></conditionalFormatting>""",
            """<extLst><ext><x14:conditionalFormattings><x14:cfRule type="dataBar"/></x14:conditionalFormattings></ext></extLst>""",
        )) assertNull(rest, SheetCut.of(book(one to sheet(5000, rest))))
        assertNotNull("one that looks at its own cell", SheetCut.of(book(one to sheet(5000, """<conditionalFormatting><cfRule type="cellIs"><formula>5</formula></cfRule></conditionalFormatting>"""))))
        assertFalse(SheetCut.allowed("""<x14:sparklineGroup type="line">"""))
    }

    @Test fun `what isn't understood is left alone`() {
        assertNull("no workbook", SheetCut.of(ByteArrayInputStream("not a zip".toByteArray())))
        assertNull("written with a prefix", SheetCut.of(book(one to sheet(5000).replace("<", "<x:").replace("<x:/", "</x:"))))
        assertNull("cut off in the middle", SheetCut.of(book(one to sheet(5000).dropLast(40))))
        assertEquals("fewer words than were asked for", words(3), SheetCut.words(words(3).toByteArray(), 7).toString(Charsets.UTF_8))
        assertEquals("""<sst count="3"></sst>""", SheetCut.words(words(3).toByteArray(), 0).toString(Charsets.UTF_8))
    }
}
