package dev.niccc2007.filet.storage

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class DiskListHeadTest {

    private val utc = ZoneOffset.UTC
    // 2026-12-06 00:00 UTC
    private val now = 1_796_515_200_000L
    private val day = 86_400_000L
    private val hour = 3_600_000L
    private val root = "local:///storage/emulated/0"

    @Test fun `the head names what shares are of, and the kept map changes run from`() {
        assertEquals("% OF DOWNLOAD", DiskHeadWords.of("Download"))
        assertEquals("% OF INTERNAL STORAGE", DiskHeadWords.of("Internal storage"))
        assertEquals("SINCE 28 NOV ▾", DiskHeadWords.since("28 Nov"))
        assertEquals("Filet keeps the last 5 maps of each drive.", DiskHeadWords.KEEPS)
    }

    @Test fun `a kept map is its day, with the year only when it is another`() {
        assertEquals("28 Nov", DiskHeadWords.day(now - 8 * day, now, utc))
        assertEquals("1 Oct", DiskHeadWords.day(now - 66 * day, now, utc))
        assertEquals("3 Dec 2025", DiskHeadWords.day(now - 368 * day, now, utc))
    }

    @Test fun `two maps on one day add the time they finished`() {
        val kept = listOf(
            MapHistory.Kept(3, root, now - 8 * day + 14 * hour + 5 * 60_000),
            MapHistory.Kept(2, root, now - 8 * day + 9 * hour),
            MapHistory.Kept(1, root, now - 22 * day),
        )
        assertEquals(listOf("28 Nov · 14:05", "28 Nov · 09:00", "14 Nov"), DiskHeadWords.labels(kept, now, utc))
        assertEquals(emptyList<String>(), DiskHeadWords.labels(emptyList(), now, utc))
    }
}
