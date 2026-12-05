package dev.niccc2007.filet.storage

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiskPickerTest {

    private val gb = 1L shl 30
    private val utc = ZoneOffset.UTC
    // 2026-12-06 00:00 UTC
    private val now = 1_796_515_200_000L
    private val day = 86_400_000L

    @Test fun `used is said in the total's unit, the total without a trailing nought`() {
        assertEquals("97.4 of 128 GB used", DiskPickWords.used((97.4 * gb).toLong(), 128 * gb))
        assertEquals("41.0 of 64 GB used", DiskPickWords.used(41 * gb, 64 * gb))
        assertEquals("1.8 of 4 TB used", DiskPickWords.used((1.8 * 1024 * gb).toLong(), 4 * 1024 * gb))
        assertEquals("Size not known", DiskPickWords.used(5, 0))
        assertEquals(0.5f, DiskPickWords.share(32 * gb, 64 * gb))
    }

    @Test fun `mapped says the day, the year only when it is another, and never when it was not`() {
        assertEquals("Mapped 28 Nov", DiskPickWords.mapped(now - 8 * day, now, utc))
        assertEquals("Mapped 3 Dec 2025", DiskPickWords.mapped(now - 368 * day, now, utc))
        assertEquals("Not mapped yet", DiskPickWords.mapped(null, now, utc))
    }

    @Test fun `the estimate is loose, and a network drive says Wi-Fi`() {
        assertEquals("about 40 s", DiskPickWords.estimate(38_000, network = false))
        assertEquals("about 3 min", DiskPickWords.estimate(170_000, network = false))
        assertEquals("a few seconds", DiskPickWords.estimate(4_000, network = false))
        assertEquals("minutes, over Wi-Fi", DiskPickWords.estimate(null, network = true))
        assertEquals("about 12 min, over Wi-Fi", DiskPickWords.estimate(720_000, network = true))
        assertNull(DiskPickWords.estimate(null, network = false))
    }

    @Test fun `the button names the drive without its detail`() {
        assertEquals("Map USB drive", DiskPickWords.button("USB drive · Kingston"))
        assertEquals("Map Internal storage", DiskPickWords.button("Internal storage"))
        assertEquals("3 drives", DiskPickWords.count(3))
        assertEquals("1 drive", DiskPickWords.count(1))
    }
}
