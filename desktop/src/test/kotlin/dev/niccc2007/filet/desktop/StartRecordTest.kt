package dev.niccc2007.filet.desktop

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class StartRecordTest {
    @Test
    fun `one line says how the window drew and how long it took`() {
        assertEquals(
            "2026-12-20 21:05 | first frame 4210 ms | drawing OPENGL | cards Intel(R) HD Graphics 520 | local | 4 cpus | heap max 2032 MB",
            StartRecord.line(LocalDateTime.of(2026, 12, 20, 21, 5), 4210, "OPENGL", listOf("Intel(R) HD Graphics 520"), false, 4, 2032),
        )
        assertEquals(
            "2026-12-20 21:05 | first frame unknown | drawing SOFTWARE_FAST | cards unknown | remote desktop | 2 cpus | heap max 512 MB",
            StartRecord.line(LocalDateTime.of(2026, 12, 20, 21, 5), null, "SOFTWARE_FAST", emptyList(), true, 2, 512),
        )
    }

    @Test
    fun `the line tells the JVM's start from the app's, and says whether the class archive was mapped`() {
        assertEquals(
            "2026-12-21 10:05 | first frame 1300 ms | main at 95 ms | class archive on | drawing DIRECT3D | cards AMD | local | 12 cpus | heap max 3942 MB",
            StartRecord.line(LocalDateTime.of(2026, 12, 21, 10, 5), 1300, "DIRECT3D", listOf("AMD"), false, 12, 3942, mainMs = 95, archive = true),
        )
        assertEquals(
            "2026-12-21 10:05 | first frame 2200 ms | class archive not made yet | drawing DIRECT3D | cards AMD | local | 12 cpus | heap max 3942 MB",
            StartRecord.line(LocalDateTime.of(2026, 12, 21, 10, 5), 2200, "DIRECT3D", listOf("AMD"), false, 12, 3942, archive = false),
        )
    }

    @Test
    fun `only the last twenty starts are kept`() {
        val old = (1..20).map { "s$it" } + ""
        val kept = StartRecord.appended(old, "new")
        assertEquals(20, kept.size)
        assertEquals("s2", kept.first())
        assertEquals("new", kept.last())
    }
}
