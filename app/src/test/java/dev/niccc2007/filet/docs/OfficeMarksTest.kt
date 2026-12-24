package dev.niccc2007.filet.docs

import dev.niccc2007.filet.readers.marks.Hue
import dev.niccc2007.filet.readers.marks.Mark
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OfficeMarksTest {

    private fun word(bytes: ByteArray) = OfficeEditSession.load(bytes, presentation = false)
    private fun deck(bytes: ByteArray) = OfficeEditSession.load(bytes, presentation = true)
    private fun body(bytes: ByteArray, name: String = WordReader.BODY) = ZipPatch.read(bytes, name)!!.toString(Charsets.UTF_8)
    private fun mark(words: String, hue: Hue = Hue.YELLOW, under: Boolean = false, note: String = "", item: Int = 0) = Mark("m-$words", words, hue = hue, under = under, note = note, item = item)
    private fun seen(s: OfficeEditSession) = OfficeMarks.read(s).map { Triple(it.mark.words, it.mark.hue, it.mark.under) }
    private fun OfficeEditSession.with(vararg m: Mark, off: List<Mark> = emptyList()) = OfficeMarks.save(this, m.toList(), off, 0L)

    private val two = OfficeFixtures.docx(
        "<w:p><w:r w:rsidR=\"0A\"><w:rPr><w:b/><w:sz w:val=\"24\"/><w:vertAlign w:val=\"baseline\"/></w:rPr><w:t>The beds along the north wall</w:t></w:r>" +
            "<w:r><w:t xml:space=\"preserve\"> get the morning light &amp; the rain.</w:t></w:r></w:p>" + OfficeFixtures.para("A second paragraph."),
    )

    @Test fun `part of a run is split and keeps its look`() {
        val out = word(two).with(mark("along the"))
        val xml = body(out.bytes)
        assertTrue(xml, xml.contains("<w:r w:rsidR=\"0A\"><w:rPr><w:b/><w:sz w:val=\"24\"/><w:highlight w:val=\"yellow\"/><w:vertAlign w:val=\"baseline\"/></w:rPr><w:t>along the</w:t></w:r>"))
        assertEquals(3, Regex("<w:b/>").findAll(xml).count())
        assertEquals(listOf(Triple("along the", Hue.YELLOW, false)), seen(word(out.bytes)))
        assertEquals(emptyList<Mark>(), out.lost)
    }

    @Test fun `across two runs and two paragraphs`() {
        val out = word(two).with(mark("wall get the morning", Hue.PINK), mark("rain. A second", Hue.BLUE))
        assertEquals(listOf(Triple("wall get the morning", Hue.PINK, false), Triple("rain.", Hue.BLUE, false), Triple("A second", Hue.BLUE, false)), seen(word(out.bytes)))
        assertEquals(word(two).sections[0].paragraphs.map { it.text }, word(out.bytes).sections[0].paragraphs.map { it.text })
    }

    @Test fun `every colour and the line come back as they went in`() {
        val names = listOf("beds", "along", "north", "wall", "morning")
        val marks = Hue.entries.mapIndexed { i, h -> mark(names[i], h) } + Hue.entries.mapIndexed { i, h -> mark(listOf("The", "get", "light", "rain", "second")[i], h, under = true) }
        val out = word(two).with(*marks.toTypedArray())
        assertEquals(marks.map { Triple(it.words, it.hue, it.under) }.toSet(), seen(word(out.bytes)).toSet())
    }

    @Test fun `taken off again, the file says what it said`() {
        val once = word(two).with(mark("along the", Hue.ORANGE, note = "Why"), mark("light", under = true)).bytes
        val s = word(once)
        val back = OfficeMarks.save(s, emptyList(), OfficeMarks.read(s).map { it.mark }, 0L).bytes
        assertEquals(emptyList<Any>(), seen(word(back)))
        val xml = body(back)
        for (gone in listOf("highlight", "w:shd", "<w:u ", "comment")) assertFalse(gone, xml.contains(gone))
        assertFalse(body(back, "word/comments.xml").contains("Why"))
    }

    @Test fun `the author's own underline and shade are not highlights and stay`() {
        val file = OfficeFixtures.docx(OfficeFixtures.para("Plain underlined words", rPr = "<w:u w:val=\"single\"/><w:shd w:val=\"clear\" w:fill=\"D9D9D9\"/>"))
        assertEquals(emptyList<Any>(), seen(word(file)))
        val on = word(file).with(mark("underlined"))
        val s = word(on.bytes)
        val off = body(OfficeMarks.save(s, emptyList(), OfficeMarks.read(s).map { it.mark }, 0L).bytes)
        assertFalse(off.contains("highlight"))
        assertEquals(3, Regex("<w:u w:val=\"single\"/>").findAll(off).count())
        assertEquals(3, Regex("D9D9D9").findAll(off).count())
    }

    @Test fun `a note is a comment on the words, tied into the package`() {
        val out = word(two).with(mark("north wall", note = "Ask about <this>\nand that")).bytes
        val f = OfficeMarks.read(word(out)).single()
        assertEquals("Ask about <this>\nand that", f.mark.note)
        assertTrue(body(out, "[Content_Types].xml").contains("PartName=\"/word/comments.xml\""))
        assertTrue(body(out, "word/_rels/document.xml.rels").contains("Target=\"/word/comments.xml\""))
        val more = word(out).with(mark("morning", note = "Second")).bytes
        assertEquals(listOf("Ask about <this>\nand that", "Second"), OfficeMarks.read(word(more)).map { it.mark.note })
        assertEquals(1, Regex("comments\\+xml").findAll(body(more, "[Content_Types].xml")).count())
    }

    @Test fun `highlights made in Word are read, whatever its colour`() {
        val file = OfficeFixtures.docx("<w:p>" + listOf("darkGreen", "cyan", "red", "lightGray").joinToString("") { "<w:r><w:rPr><w:highlight w:val=\"$it\"/></w:rPr><w:t xml:space=\"preserve\">$it </w:t></w:r>" } + "</w:p>")
        assertEquals(listOf("darkGreen" to Hue.GREEN, "cyan" to Hue.BLUE, "red" to Hue.PINK), seen(word(file)).map { it.first to it.second })
    }

    @Test fun `tabs, breaks, links and tracked insertions stay what they are`() {
        val file = OfficeFixtures.docx(
            "<w:p><w:r><w:t>left</w:t><w:tab/><w:t>right side</w:t><w:br/><w:t>below</w:t></w:r><w:ins w:id=\"9\" w:author=\"x\"><w:r><w:t>inserted text</w:t></w:r></w:ins>" +
                "<w:hyperlink r:id=\"rId1\"><w:r><w:rPr><w:rStyle w:val=\"Hyperlink\"/></w:rPr><w:t>a link here</w:t></w:r></w:hyperlink></w:p>",
        )
        val out = word(file).with(mark("side below inserted"), mark("link", Hue.GREEN), mark("left", Hue.PINK, note = "n")).bytes
        val xml = body(out)
        assertEquals(1, Regex("<w:tab/>").findAll(xml).count())
        assertEquals(1, Regex("<w:br/>").findAll(xml).count())
        assertTrue(xml.contains("<w:hyperlink r:id=\"rId1\"><w:r>"))
        assertEquals(word(file).sections[0].paragraphs.single().text, word(out).sections[0].paragraphs.single().text)
        assertEquals(setOf(Hue.YELLOW, Hue.GREEN, Hue.PINK), seen(word(out)).map { it.second }.toSet())
    }

    @Test fun `nothing else in the archive changes, and lost words are named`() {
        val out = word(two).with(mark("beds"), mark("words that are nowhere in it"))
        assertEquals(listOf("words that are nowhere in it"), out.lost.map { it.words })
        ZipPatch.check(two, out.bytes, mapOf(WordReader.BODY to ZipPatch.read(out.bytes, WordReader.BODY)!!))
        assertArrayEquals(two, word(two).with().bytes)
    }

    @Test fun `a signed file is refused`() {
        val signed = ZipPatch.add(two, mapOf("_xmlsignatures/sig1.xml" to "<x/>".toByteArray()))
        try { word(signed).with(mark("beds")); fail("saved into a signed file") } catch (e: ZipPatch.Refused) { assertTrue(e.message!!.contains("signed")) }
    }

    @Test fun `slides take the exact colour, on the slide it was made on, with a note`() {
        val s = { t: String -> OfficeFixtures.slide(OfficeFixtures.shape(OfficeFixtures.aPara(t, rPr = "<a:rPr lang=\"en-US\"><a:solidFill/><a:latin typeface=\"x\"/></a:rPr>"))) }
        val file = OfficeFixtures.pptx(mapOf("slide1.xml" to s("Agenda for today"), "slide2.xml" to s("Agenda for later")))
        val out = deck(file).with(mark("Agenda for", Hue.ORANGE, note = "Say & this", item = 1)).bytes
        assertFalse(body(out, "ppt/slides/slide1.xml").contains("highlight"))
        assertTrue(body(out, "ppt/slides/slide2.xml").contains("<a:solidFill/><a:highlight><a:srgbClr val=\"FFCFA8\"/></a:highlight><a:latin"))
        val f = OfficeMarks.read(deck(out)).single().mark
        assertEquals(listOf("Agenda for", Hue.ORANGE, 1, "Say & this"), listOf(f.words, f.hue, f.item, f.note))
        val off = OfficeMarks.save(deck(out), emptyList(), listOf(f), 0L).bytes
        assertFalse(body(off, "ppt/slides/slide2.xml").contains("highlight"))
        assertFalse(body(off, "ppt/comments/comment1.xml").contains("Say"))
    }

    @Test fun `a colour of someone else's goes to the nearest, and grey to none`() {
        assertEquals(listOf(Hue.YELLOW, Hue.GREEN, Hue.BLUE, Hue.PINK, Hue.ORANGE, null, null), listOf(0xFFFF00, 0x00FF00, 0x00FFFF, 0xFF00FF, 0xFFA040, 0xC0C0C0, 0xFFFFFF).map(OfficeMarks::hueOf))
        for ((h, c) in listOf(Hue.YELLOW to 0xFFE98A, Hue.GREEN to 0xBFEAB0, Hue.BLUE to 0xB0DFF6, Hue.PINK to 0xFBC6DD, Hue.ORANGE to 0xFFCFA8)) assertEquals(h, OfficeMarks.hueOf(c))
    }
}
