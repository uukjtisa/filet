package dev.niccc2007.filet.hive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is chosen for each device, kept and read back. */
class HivePrefsTest {
    private var kept: String? = null
    private fun prefs() = HivePrefs({ kept }, { kept = it })

    @Test
    fun `a device begins with New files alone, and nothing is written for that`() {
        val p = prefs()
        assertEquals(setOf(HiveList.NEW), p.shownIn("a"))
        p.toggle("a", HiveList.AUDIO)
        p.toggle("a", HiveList.AUDIO)
        assertNull(kept)
    }

    @Test
    fun `choices come back, each device's its own, none at all among them`() {
        prefs().apply { toggle("a", HiveList.VIDEOS); toggle("b", HiveList.NEW); setOff("c", true) }
        val p = prefs()
        assertEquals(setOf(HiveList.NEW, HiveList.VIDEOS), p.shownIn("a"))
        assertTrue(p.shownIn("b").isEmpty())
        assertEquals(setOf("c"), p.off.value)
        assertEquals(setOf(HiveList.NEW), p.shownIn("c"))
        p.keepOnly(setOf("a"))
        assertEquals(setOf("a"), prefs().all.value.keys)
    }

    @Test
    fun `rubbish and lists of another version choose nothing`() {
        kept = "not json"
        assertTrue(prefs().all.value.isEmpty())
        kept = """{"a":{"in":["NEW","HOLOGRAMS"]}}"""
        assertEquals(setOf(HiveList.NEW), prefs().shownIn("a"))
    }
}
