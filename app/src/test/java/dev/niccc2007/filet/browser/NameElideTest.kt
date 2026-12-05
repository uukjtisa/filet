package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A name cut to one line for Disk map's boxes: never through a letter, a file keeps its end. */
class NameElideTest {

    // Every character 6 px wide: easy to reason about, and the rule never depends on the font.
    private val w: (String) -> Float = { it.length * 6f }

    @Test fun `a name that fits is whole`() {
        assertEquals("Android", NameElide.fit("Android", 60f, isFile = false, width = w))
    }

    @Test fun `a file keeps its extension and the end of its stem`() {
        val out = NameElide.fit("Screen_Recording_20241102_221544_Filet.mp4", 120f, isFile = true, width = w)
        assertTrue(out, out.endsWith(".mp4"))
        assertTrue(out, out.contains("…"))
        assertTrue(out, out.startsWith("Scr"))
        assertTrue(out, out.substringBefore(".mp4").substringAfter("…").isNotEmpty())
        assertTrue(w(out) <= 120f)
    }

    @Test fun `a folder gives up its end`() {
        assertEquals("Notific…", NameElide.fit("Notifications", 48f, isFile = false, width = w))
    }

    @Test fun `too narrow gives nothing, so the box names itself on a hold`() {
        assertEquals("", NameElide.fit("Android", 12f, isFile = false, width = w))
        assertEquals("", NameElide.fit("VID_20250101_123456.mp4", 30f, isFile = true, width = w))
    }

    @Test fun `a long extension is not kept as one`() {
        val out = NameElide.fit("archive.backupfile", 60f, isFile = true, width = w)
        assertTrue(out, !out.endsWith(".backupfile") && w(out) <= 60f)
    }
}
