package dev.niccc2007.filet.desktop.index

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class IndexTest {
    private fun known(path: String) = Known(path, 1, 2, 3, folder = false)

    @Test fun `a share shows only what is in its folder, by the path below it`() {
        assertEquals("2026/a.jpg", ShareReach.below("D:\\Pictures", "d:\\pictures\\2026\\a.jpg"))
        assertEquals("a whole drive", "x/y", ShareReach.below("D:\\", "D:\\x\\y"))
        assertNull("a longer name beside it", ShareReach.below("D:\\Pictures", "D:\\Pictures2\\a.jpg"))
        assertNull("another drive", ShareReach.below("D:\\", "C:\\x"))
        assertNull("the folder itself", ShareReach.below("D:\\Pictures", "D:\\Pictures\\"))
        assertNull("a way up", ShareReach.below("D:\\Pictures", "D:\\Pictures\\..\\Money\\a"))
        assertEquals("letters count elsewhere", null, ShareReach.below("/home/me", "/HOME/me/a"))
    }

    @Test fun `what isn't the share's is left out with its count, and so are the bins`() {
        val page = Page(900, false, listOf(known("D:\\Work\\a"), known("C:\\secret"), known("D:\\Work\\\$Recycle.Bin\\b")))
        assertEquals(Page(1, false, listOf(known("a"))), ShareReach.within("D:\\Work", page))
        val mine = Page(900, true, listOf(known("D:\\Work\\a")))
        assertEquals(900L, ShareReach.within("D:\\Work", mine).total)
    }

    @Test fun `one program indexes`() {
        val none = WhoIndexes.Service.NONE
        val run = WhoIndexes.Service.RUNNING
        assertEquals(WhoIndexes.OWN, WhoIndexes.of(none, null))
        assertEquals(WhoIndexes.EXPLORER, WhoIndexes.of(run, ExplorerIndex.Said.READY))
        assertEquals("what it has so far is an answer", WhoIndexes.EXPLORER, WhoIndexes.of(run, ExplorerIndex.Said.BUILDING))
        assertEquals(WhoIndexes.EXPLORER_OFF, WhoIndexes.of(run, ExplorerIndex.Said.OFF))
        assertEquals(WhoIndexes.EXPLORER_OTHER, WhoIndexes.of(run, ExplorerIndex.Said.OTHER_VERSION))
        assertEquals("never beside it", WhoIndexes.EXPLORER_STOPPED, WhoIndexes.of(WhoIndexes.Service.STOPPED, null))
        assertEquals(WhoIndexes.EXPLORER_STOPPED, WhoIndexes.of(run, null))
    }

    private fun answer(write: ByteBuffer.() -> Unit): ByteBuffer {
        val b = ByteBuffer.allocate(4_096).order(ByteOrder.LITTLE_ENDIAN).apply(write)
        return ByteBuffer.wrap(b.array().copyOf(b.position())).order(ByteOrder.LITTLE_ENDIAN)
    }

    @Test fun `a question is what the service reads`() {
        val b = ByteArrayOutputStream()
        fun int(v: Int) = b.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        int(3); b.write(2); int(3); b.write("pdf".toByteArray()); int(7); b.write("D:\\Work".toByteArray())
        int(0); b.write(1); int(1_000); int(2_000); b.write(2)
        assertArrayEquals(b.toByteArray(), ExplorerIndex.searchQuestion(Ask("pdf", "D:/Work", IndexOrder.NEWEST, 5_000, 2_000, quiet = true)))
    }

    @Test fun `an answer is read whole or not at all`() {
        val path = "D:\\Work\\résumé.pdf".toByteArray()
        fun page(cut: Int = 0) = answer {
            put(0); putInt(3_000_000); put(1); putInt(1)
            putInt(path.size); put(path); putLong(5_000_000_000); putInt(-1); putInt(7); put(1); put(9)
        }.let { ByteBuffer.wrap(it.array().copyOf(it.array().size - cut)).order(ByteOrder.LITTLE_ENDIAN) }
        assertEquals(Page(3_000_000, true, listOf(Known("D:\\Work\\résumé.pdf", 5_000_000_000, 4_294_967_295, 7, folder = true))), ExplorerIndex.readPage(page()))
        assertNull(ExplorerIndex.readPage(page(cut = 4)))
        assertNull("a length past its end", ExplorerIndex.readPage(answer { put(0); putInt(1); put(0); putInt(1); putInt(Int.MAX_VALUE) }))
        assertNull("refused", ExplorerIndex.readPage(answer { put(1) }))
    }

    @Test fun `its state is read from its drives`() {
        fun said(vararg states: Int) = ExplorerIndex.readStatus(answer { put(0); put(states.size.toByte()); for (s in states) { put('C'.code.toByte()); put(s.toByte()); put(50); putInt(9) } })
        assertEquals(ExplorerIndex.Said.READY, said(1, 1))
        assertEquals("a drive that can't be read doesn't hold up the rest", ExplorerIndex.Said.READY, said(1, 2))
        assertEquals(ExplorerIndex.Said.BUILDING, said(1, 0))
        assertEquals(ExplorerIndex.Said.OFF, said(3, 3))
        assertEquals(ExplorerIndex.Said.OTHER_VERSION, ExplorerIndex.readStatus(answer { put(2) }))
    }

    @Test fun `a service that hangs is given up on`() {
        val began = System.nanoTime()
        assertNull(ExplorerIndex(waitMs = 100) { Thread.sleep(5_000); it }.status())
        assertTrue((System.nanoTime() - began) / 1_000_000 < 2_000)
    }
}
