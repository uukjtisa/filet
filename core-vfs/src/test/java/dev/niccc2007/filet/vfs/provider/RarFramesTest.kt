package dev.niccc2007.filet.vfs.provider

import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the native side sends, read. The `.sent` files are its real output for real archives: an
 * ordinary RAR, a solid one, one cut in half, one with a damaged file and one with a password.
 */
class RarFramesTest {
    private fun sent(name: String): ByteArray = javaClass.getResourceAsStream("/rar/$name.sent")!!.readBytes()

    private fun read(bytes: ByteArray, stopAt: Int = Int.MAX_VALUE, take: (InputStream) -> Int = { it.readBytes().size }): List<String> {
        val out = ArrayList<String>()
        RarFrames.read(ByteArrayInputStream(bytes)) { name, s, failed ->
            out += if (s == null) "!${failed?.message}" else name.substringAfterLast('/') + " " + runCatching { take(s) }.getOrElse { "broken: " + it.message }
            out.size < stopAt
        }
        return out
    }

    private val whole = listOf("page1.txt 940", "page2.txt 980", "page3.txt 1020", "page4.txt 1060", "page5.txt 1100", "page6.txt 1140")

    @Test fun `every file, solid or not`() {
        assertEquals(whole, read(sent("plain")))
        assertEquals(whole, read(sent("solid")))
    }

    @Test fun `a file nobody reads, or reads a little of, is passed`() {
        assertEquals(whole.map { it.substringBefore(' ') + " 0" }, read(sent("plain")) { 0 })
        assertEquals(6, read(sent("plain")) { it.read(); 1 }.size)
        assertEquals("stopped when told", 2, read(sent("plain"), stopAt = 2).size)
    }

    @Test fun `one damaged file costs only itself`() {
        val got = read(sent("damaged"))
        assertTrue(got[3], got[3].startsWith("page4.txt broken"))
        assertEquals(whole.filterIndexed { i, _ -> i != 3 }, got.filterIndexed { i, _ -> i != 3 })
    }

    @Test fun `cut short, it gives what came before and says it broke`() {
        val got = read(sent("cut"))
        assertEquals(whole.take(3), got.take(3))
        assertTrue(got.last(), got.last().startsWith("!The archive breaks off"))
    }

    @Test fun `a locked one says it is locked`() {
        assertTrue(read(sent("sealed")).single().contains("ncrypt"))
    }

    @Test fun `ended anywhere, or changed anywhere, it stops and never hangs or runs wild`() {
        val good = sent("damaged")
        for (n in good.indices step 7) read(good.copyOf(n))
        val random = java.util.Random(5)
        repeat(3_000) {
            val b = good.copyOf()
            repeat(1 + random.nextInt(4)) { b[random.nextInt(b.size)] = random.nextInt().toByte() }
            assertTrue(read(b).size < 10_000)
        }
    }

    @Test fun `no length is believed past what is ever sent`() {
        fun frame(kind: Char, n: Int) = byteArrayOf(kind.code.toByte(), (n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        for (n in listOf(-1, Int.MAX_VALUE, RarFrames.MOST_NAME + 1)) assertTrue(read(frame('F', n)).single().startsWith("!"))
        val name = frame('F', 1) + 'a'.code.toByte()
        for (n in listOf(-1, 0, RarFrames.MOST_BLOCK + 1)) assertTrue(read(name + frame('D', n))[0].contains("broken"))
    }
}
