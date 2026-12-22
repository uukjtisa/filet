package dev.niccc2007.filet.readers.word

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class WordCutTest {

    private fun p(text: String, setup: String = "") = "<w:p>${if (setup.isEmpty()) "" else "<w:pPr>$setup</w:pPr>"}<w:r><w:t>$text</w:t></w:r></w:p>"
    private fun setup(n: Int) = """<w:sectPr w:rsidR="$n"><w:pgSz w:w="$n"/></w:sectPr>"""
    private fun doc(vararg blocks: String, last: String = setup(1)) = """<?xml version="1.0"?><w:document xmlns:w="w"><w:body>${blocks.joinToString("")}$last</w:body></w:document>"""
    private val long = "x".repeat(1_000)
    private fun complex(vararg pieces: String) = """<w:r><w:fldChar w:fldCharType="begin"/></w:r>${pieces.joinToString("") { "<w:r><w:instrText xml:space=\"preserve\">$it</w:instrText></w:r>" }}<w:r><w:fldChar w:fldCharType="separate"/></w:r><w:r><w:t>1</w:t></w:r><w:r><w:fldChar w:fldCharType="end"/></w:r>"""

    @Test fun `the first blocks and their page setup are kept`() {
        val cut = WordCut.cut(doc(*Array(30) { p("$it$long") }), 3_000)!!
        assertTrue(p("0$long") in cut && p("2$long") in cut)
        assertFalse(p("4$long") in cut)
        assertTrue(cut.endsWith(setup(1) + "</w:body></w:document>"))
    }

    @Test fun `a section's setup stands at its end, so the next one after the cut is used`() {
        val cut = WordCut.cut(doc(p(long), p(long), p(long), p("end of one", setup(7)), *Array(12) { p(long) }), 1_500)!!
        assertEquals(1, Regex("w:sectPr w:rsidR=\"7\"").findAll(cut).count())
        assertFalse("rsidR=\"1\"" in cut)
    }

    @Test fun `a table is kept or left whole, whatever is in its attributes`() {
        val table = """<w:tbl w:name="a > b"><w:tr><w:tc>${p(long)}${p(long)}</w:tc></w:tr></w:tbl>"""
        val cut = WordCut.cut(doc(table, *Array(12) { p(long) }), 100)!!
        assertTrue(table in cut)
        assertEquals(cut.split("<w:tbl").size, cut.split("</w:tbl>").size)
    }

    @Test fun `short files, and files not understood, are not cut`() {
        assertNull(WordCut.cut(doc(p(long), p(long))))
        assertNull(WordCut.cut("<w:document/>"))
        assertNull(WordCut.cut(doc("<!-- a -->", *Array(30) { p(long) })))
        assertNull(WordCut.cut(doc(*Array(30) { p(long) }).removeSuffix("</w:body></w:document>")))
        assertNull(WordCut.of(ByteArray(40)))
    }

    @Test fun `a page number is safe, and a page count is not, however it is written`() {
        fun ok(xml: String) = WordCut.allowed(mapOf("word/document.xml" to doc(p("a")), "word/footer1.xml" to xml))
        assertTrue(ok("<w:ftr>${complex(" PAGE ")}</w:ftr>"))
        assertTrue(ok("""<w:ftr><w:fldSimple w:instr=" PAGE \* MERGEFORMAT "/></w:ftr>"""))
        assertFalse(ok("<w:ftr>${complex(" NUMPAGES ")}</w:ftr>"))
        assertFalse("split over runs", ok("<w:ftr>${complex(" NUM", "PAGES ")}</w:ftr>"))
        assertFalse("hidden behind a safe start", ok("<w:ftr>${complex(" PAGE", "REF here ")}</w:ftr>"))
        assertFalse(ok("""<w:ftr><w:fldSimple w:instr="SECTIONPAGES"/></w:ftr>"""))
        assertFalse("never closed", ok("""<w:ftr><w:fldChar w:fldCharType="begin"/><w:instrText>PAGE</w:instrText></w:ftr>"""))
        assertFalse("one inside another", ok("""<w:ftr><w:fldChar w:fldCharType="begin"/><w:instrText>PAGE</w:instrText>${complex("NUMPAGES")}<w:fldChar w:fldCharType="end"/></w:ftr>"""))
    }

    @Test fun `notes, contents, references and anything unknown are not cut`() {
        for (x in listOf(
            """<w:footnoteReference w:id="1"/>""", """<w:endnoteReference w:id="1"/>""", """<w:docPartGallery w:val="Table of Contents"/>""",
            complex(""" TOC \o "1-3" """), complex(" PAGEREF _Toc1 "), complex(" REF a "), complex(" INDEX "), complex(" SOMETHING "), complex(""), """<w:altChunk r:id="1"/>""",
        )) assertFalse(x, WordCut.allowed(mapOf("word/document.xml" to doc(p("a"), x))))
    }

    @Test fun `the copy is the same file but for its body`() {
        val out = ByteArrayOutputStream()
        val body = doc(*Array(60) { p("$it$long") })
        ZipOutputStream(out).use { z -> for ((n, s) in listOf("[Content_Types].xml" to "t", "word/document.xml" to body, "word/styles.xml" to "s", "word/media/a.png" to "p")) { z.putNextEntry(ZipEntry(n)); z.write(s.toByteArray()); z.closeEntry() } }
        val copy = WordCut.of(out.toByteArray())
        assertNotNull(copy)
        val got = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(copy)).use { z -> while (true) { val e = z.nextEntry ?: break; got[e.name] = z.readBytes().toString(Charsets.UTF_8) } }
        assertEquals(listOf("[Content_Types].xml", "word/document.xml", "word/styles.xml", "word/media/a.png"), got.keys.toList())
        assertEquals("s", got["word/styles.xml"])
        assertTrue(got["word/document.xml"]!!.length < body.length / 2)
    }
}
