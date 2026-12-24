package dev.niccc2007.filet.docs

import dev.niccc2007.filet.docs.PdfMarks.Box
import dev.niccc2007.filet.readers.marks.Hue
import dev.niccc2007.filet.readers.marks.Mark
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class PdfMarksTest {

    private fun fixture(name: String) = javaClass.getResourceAsStream("/pdf/$name")!!.readBytes()
    private val files = listOf("plain.pdf", "rc4-40.pdf", "rc4-128.pdf", "aes-128.pdf", "aes-256.pdf", "aes-256-objstm.pdf")
    private fun read(b: ByteArray) = PdfMarks.read(ByteArrayPdf(b), "filet")
    private fun with(b: ByteArray, add: List<Mark>, remove: Set<Int> = emptySet()) = b + PdfMarks.tail(ByteArrayPdf(b), "filet", add, remove, 1_766_500_000_000)
    private val line = Box(0, 0.1f, 0.05f, 0.6f, 0.12f)
    private fun mark(hue: Hue = Hue.YELLOW, under: Boolean = false, note: String = "") = Mark("m", "Words — ñ", spot = PdfMarks.spot(listOf(line, line.copy(top = 0.2f, bottom = 0.25f))), hue = hue, under = under, note = note)

    @Test fun `every kind of file takes them and gives them back, with the old bytes as they were`() {
        val keep = File("build/pdfmarks").apply { mkdirs() }
        for (name in files) {
            val b = fixture(name)
            val out = with(b, listOf(mark(note = "Ask (why) \\ ñ"), mark(Hue.PINK, under = true)))
            assertArrayEquals(name, b, out.copyOf(b.size))
            val back = read(out)
            assertEquals(name, listOf(Hue.YELLOW to false, Hue.PINK to true), back.map { it.hue to it.under })
            assertEquals(name, listOf("Ask (why) \\ ñ", ""), back.map { it.note })
            assertEquals(name, "Words — ñ", back[0].words)
            val boxes = PdfMarks.boxes(back[0].spot)
            assertEquals(2, boxes.size)
            assertEquals(line.left, boxes[0].left, 0.001f)
            assertEquals(line.bottom, boxes[0].bottom, 0.001f)
            // Kept for a reader outside the tests to open.
            File(keep, name).writeBytes(out)
        }
    }

    @Test fun `one is taken off and the other stays, and a second save goes after the first`() {
        for (name in files) {
            val once = with(fixture(name), listOf(mark(), mark(Hue.GREEN)))
            val first = read(once)[0]
            val twice = with(once, listOf(mark(Hue.BLUE)), setOf(first.id.removePrefix("f:").toInt()))
            assertArrayEquals(once, twice.copyOf(once.size))
            assertEquals(name, listOf(Hue.GREEN, Hue.BLUE), read(twice).map { it.hue })
        }
    }

    @Test fun `nothing to do adds nothing`() = assertEquals(0, PdfMarks.tail(ByteArrayPdf(fixture("plain.pdf")), null, emptyList(), emptySet(), 0).size)

    @Test fun `without its password a locked file is left alone`() {
        try { PdfMarks.tail(ByteArrayPdf(fixture("aes-256.pdf")), "nope", listOf(mark()), emptySet(), 0); fail("wrote") } catch (e: PdfMarks.Refused) { assertTrue(e.message!!.contains("password")) }
        assertEquals(emptyList<Mark>(), PdfMarks.read(ByteArrayPdf(fixture("aes-256.pdf")), "nope"))
    }

    @Test fun `a file whose index had to be guessed is not written to`() {
        val cut = fixture("plain.pdf").let { b -> b.copyOf(String(b, Charsets.ISO_8859_1).lastIndexOf("startxref")) }
        try { PdfMarks.tail(ByteArrayPdf(cut), null, listOf(mark()), emptySet(), 0); fail("wrote") } catch (e: PdfMarks.Refused) { assertTrue(e.message!!.contains("index")) }
    }

    @Test fun `a turned and cropped page keeps a box where it is seen`() {
        for (turn in listOf(0, 90, 180, 270)) {
            val f = PdfMarks.Frame(20.0, 30.0, 400.0, 600.0, turn)
            val p = f.points(line)
            assertTrue(p[0] >= 20 && p[1] >= 30 && p[2] <= 420 && p[3] <= 630)
            val back = f.box(0, p[0], p[1], p[2], p[3])
            for ((a, b) in listOf(line.left to back.left, line.top to back.top, line.right to back.right, line.bottom to back.bottom)) assertEquals("$turn", a, b, 0.0001f)
        }
        // Turned a quarter to the right, the top left of what is seen is the page's own bottom left.
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 10.0, 10.0), PdfMarks.Frame(0.0, 0.0, 100.0, 100.0, 90).points(Box(0, 0f, 0f, 0.1f, 0.1f)), 0.001)
        assertArrayEquals(doubleArrayOf(0.0, 90.0, 10.0, 100.0), PdfMarks.Frame(0.0, 0.0, 100.0, 100.0, 0).points(Box(0, 0f, 0f, 0.1f, 0.1f)), 0.001)
    }

    @Test fun `boxes read back from their spot, and nonsense is dropped`() {
        assertEquals(listOf(line), PdfMarks.boxes(PdfMarks.spot(listOf(line)) + ";x;1,2;NaN,0,0,0,0"))
    }
}
