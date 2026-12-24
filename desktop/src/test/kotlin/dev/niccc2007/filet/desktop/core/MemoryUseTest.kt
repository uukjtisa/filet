package dev.niccc2007.filet.desktop.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryUseTest {
    @Test fun `this process has a figure, and it is one a process can have`() {
        val kb = MemoryUse().read()
        assertTrue("$kb KB", kb in 10_000..8_000_000)
    }

    @Test fun `on Linux it is what only this process uses`() {
        assertEquals(51_200L, MemoryUse.kilobytes("Name:\tjava\nVmRSS:\t  200000 kB\nRssAnon:\t   51200 kB\n"))
        assertEquals("an older kernel", 200_000L, MemoryUse.kilobytes("Name:\tjava\nVmRSS:\t  200000 kB\n"))
        assertEquals(0L, MemoryUse.kilobytes(""))
    }

    @Test fun `memory is given back at rest, when there is some, and not again and again`() {
        val mb = 1024L * 1024
        assertTrue("after a copy", HeapRest.worth(111 * mb, 15 * mb, 30_000, Long.MAX_VALUE / 2))
        assertTrue("little to give back", !HeapRest.worth(40 * mb, 20 * mb, 30_000, Long.MAX_VALUE / 2))
        assertTrue("something still moves", !HeapRest.worth(111 * mb, 15 * mb, 0, Long.MAX_VALUE / 2))
        assertTrue("just done", !HeapRest.worth(111 * mb, 15 * mb, 30_000, 60_000))
    }
}
