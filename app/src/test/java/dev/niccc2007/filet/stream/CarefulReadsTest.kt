package dev.niccc2007.filet.stream

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class CarefulReadsTest {
    private val file = ByteArray(3_000_000) { (it % 251).toByte() }
    private val opens = mutableListOf<Long>()
    private fun source(open: (Long) -> InputStream = { ByteArrayInputStream(file, it.toInt(), file.size - it.toInt()) }) =
        RangeReads(file.size.toLong()) { at -> synchronized(opens) { opens += at }; open(at) }

    private fun CarefulReads.Blocks.bytes(at: Long, n: Int) = ByteArray(n).let { it.copyOf(read(at, it, n)) }

    @Test
    fun `going back and forth between the index and the picture asks the drive once for each`() {
        val careful = CarefulReads(5_000)
        careful.over(file.size.toLong(), source()).use { r ->
            repeat(20) {
                assertArrayEquals(file.copyOfRange(2_900_000, 2_900_100), r.bytes(2_900_000, 100))
                assertArrayEquals(file.copyOfRange(10, 60), r.bytes(10, 50))
            }
            assertEquals(2, opens.size)
        }
        assertFalse(careful.failed)
    }

    @Test
    fun `a read over the edge of a block, and one at the end, are whole`() {
        CarefulReads(5_000).over(file.size.toLong(), source()).use { r ->
            assertArrayEquals(file.copyOfRange(131_000, 400_000), r.bytes(131_000, 269_000))
            assertEquals(40, r.bytes(2_999_960, 100).size)
            assertEquals(0, r.bytes(3_000_000, 100).size)
        }
    }

    @Test
    fun `a drive that never answers ends the wait, and says it was the drive`() {
        val never = CountDownLatch(1)
        val careful = CarefulReads(200)
        val r = careful.over(file.size.toLong(), source { never.await(); throw IOException() })
        assertThrows(IOException::class.java) { r.bytes(0, 10) }
        assertTrue(careful.failed)
        assertThrows(IOException::class.java) { r.bytes(0, 10) }
        r.close()
    }

    @Test
    fun `cancel ends a read that is waiting`() {
        val never = CountDownLatch(1)
        val started = CountDownLatch(1)
        val careful = CarefulReads(60_000, readMs = 60_000)
        val r = careful.over(file.size.toLong(), source { started.countDown(); never.await(); throw IOException() })
        thread { started.await(); careful.cancel() }
        assertThrows(IOException::class.java) { r.bytes(0, 10) }
        assertTrue(careful.failed)
        r.close()
    }

    @Test
    fun `a drive no longer allowed is not read`() {
        val careful = CarefulReads(5_000, allowed = { false })
        val r = careful.over(file.size.toLong(), source())
        assertThrows(IOException::class.java) { r.bytes(0, 10) }
        assertTrue(opens.isEmpty())
        r.close()
    }

    @Test
    fun `a drive being played from is waited for, another is not`() {
        val a = VPath.of("webdav", "/busy-one/a.mp4")
        DriveBusy.note(a, now = 1_000)
        assertEquals(1_000L, DriveBusy.waitMs(VPath.of("webdav", "/busy-one/dir/b.mp4"), now = 1_500))
        assertEquals(0L, DriveBusy.waitMs(a, now = 1_000 + DriveBusy.QUIET_MS))
        assertEquals(0L, DriveBusy.waitMs(VPath.of("webdav", "/other-one/a.mp4"), now = 1_000))
    }
}
