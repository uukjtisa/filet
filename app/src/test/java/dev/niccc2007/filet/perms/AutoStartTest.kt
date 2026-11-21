package dev.niccc2007.filet.perms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which phone maker's auto-start gate applies. See [AutoStart]. */
class AutoStartTest {

    @Test fun `a phone is matched by its maker, case and spaces aside`() {
        assertEquals("huawei", AutoStart.forDevice("HUAWEI", "HUAWEI")?.id)
        assertEquals("xiaomi", AutoStart.forDevice(" Xiaomi ", "Xiaomi")?.id)
        assertEquals("vivo", AutoStart.forDevice("vivo", "vivo")?.id)
        assertEquals("oppo", AutoStart.forDevice("OnePlus", "OnePlus")?.id)
    }

    @Test fun `the brand decides first, so a sub-brand finds its own steps`() {
        // A Redmi reports Xiaomi as maker; a pre-split Honor reports Huawei as maker.
        assertEquals("xiaomi", AutoStart.forDevice("Xiaomi", "Redmi")?.id)
        assertEquals("honor", AutoStart.forDevice("HUAWEI", "HONOR")?.id)
        assertEquals("oppo", AutoStart.forDevice("realme", "realme")?.id)
        assertEquals("transsion", AutoStart.forDevice("TECNO MOBILE LIMITED", "TECNO")?.id)
    }

    @Test fun `a phone with no extra gate has no entry`() {
        assertNull(AutoStart.forDevice("Google", "google"))
        assertNull(AutoStart.forDevice(null, null))
        assertNull(AutoStart.forDevice("", ""))
    }

    @Test fun `every maker can always be explained, and only Samsung has no list of its own`() {
        for (m in AutoStart.MAKERS) {
            assertTrue(m.id, m.steps.isNotEmpty())
            assertTrue(m.id, m.gates == m.pages.isNotEmpty())
        }
        assertFalse(AutoStart.forDevice("samsung", "samsung")!!.gates)
        // Ids are what the setting and the report store, so they must not collide.
        assertEquals(AutoStart.MAKERS.size, AutoStart.MAKERS.map { it.id }.toSet().size)
    }
}
