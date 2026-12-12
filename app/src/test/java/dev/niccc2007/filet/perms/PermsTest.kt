package dev.niccc2007.filet.perms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermsTest {

    @Test
    fun `every entry is unique and says what going without it costs`() {
        val ids = Perms.CATALOGUE.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (e in Perms.CATALOGUE) {
            assertTrue("${e.id} has no label", e.label.isNotBlank())
            assertTrue("${e.id} has no reason", e.needed.length > 20)
            assertTrue("${e.id} has a backwards range", e.minSdk <= e.maxSdk)
        }
    }

    @Test
    fun `an install-time permission is never revocable and never in the queue`() {
        for (e in Perms.CATALOGUE.filter { it.kind == Perms.Kind.INSTALL }) {
            assertFalse("${e.id} claims to be revocable", e.revocable)
        }
        // Nothing granted at all: the queue still refuses to ask for install-time entries,
        // because there is no dialogue and no settings page behind them.
        val queue = Perms.requestQueue(34, false, emptySet())
        assertTrue(queue.none { it.kind == Perms.Kind.INSTALL })
    }

    @Test
    fun `a permission that does not exist on this phone is not shown`() {
        // Notifications arrive at 33 and legacy storage dies at 29. An old phone must not be
        // shown a permission it cannot have, and a new one must not be shown a dead one.
        val old = Perms.shownOn(28, makerGates = false).map { it.id }
        assertFalse(Perms.NOTIFICATIONS in old)
        assertFalse(Perms.ALL_FILES in old)
        assertTrue(Perms.READ_STORAGE in old)

        val new = Perms.shownOn(34, makerGates = false).map { it.id }
        assertTrue(Perms.NOTIFICATIONS in new)
        assertTrue(Perms.ALL_FILES in new)
        assertFalse("legacy storage is superseded at 30", Perms.READ_STORAGE in new)
    }

    @Test
    fun `the queue puts the cheap asks first`() {
        // Runtime permissions are one dialogue and never leave the app; a special is a whole
        // Settings page. Front-loading the dialogues means the sequence banks what it can
        // before it starts backgrounding the app.
        val queue = Perms.requestQueue(34, false, emptySet())
        val firstSpecial = queue.indexOfFirst { it.kind == Perms.Kind.SPECIAL }
        val lastRuntime = queue.indexOfLast { it.kind == Perms.Kind.RUNTIME }
        assertTrue(queue.isNotEmpty())
        if (firstSpecial >= 0 && lastRuntime >= 0) assertTrue(lastRuntime < firstSpecial)
    }

    @Test
    fun `granting something empties it out of the queue`() {
        val all = Perms.requestQueue(34, false, emptySet())
        val one = Perms.requestQueue(34, false, setOf(Perms.ALL_FILES))
        assertEquals(all.size - 1, one.size)
        assertTrue(one.none { it.id == Perms.ALL_FILES })
    }

    @Test
    fun `the summary never claims more than is held`() {
        val none = Perms.summary(34, false, emptySet())
        assertTrue(none.startsWith("0 of "))

        val askable = Perms.shownOn(34, makerGates = false).filter { it.kind != Perms.Kind.INSTALL }
        val everything = Perms.summary(34, false, askable.map { it.id }.toSet())
        assertTrue("all granted should say so", everything.contains("All ${askable.size} granted"))
    }

    @Test
    fun `everything that can be asked for has a way to be asked`() {
        // The fault this holds shut: Notifications, Camera and Nearby devices had no settings
        // page, and Grant on them said the phone had none. A runtime entry is asked in place; a
        // special one needs at least one page.
        for (sdk in listOf(23, 29, 30, 33, 34, 37)) for (gates in listOf(false, true)) {
            for (e in Perms.shownOn(sdk, gates).filter { it.kind != Perms.Kind.INSTALL }) {
                when (Perms.way(e)) {
                    Perms.Way.DIALOGUE -> assertEquals(Perms.Kind.RUNTIME, e.kind)
                    Perms.Way.MAKER -> assertEquals(Perms.Kind.MAKER, e.kind)
                    Perms.Way.SETUP -> assertEquals(Perms.Kind.ELEVATED, e.kind)
                    Perms.Way.PAGE -> assertTrue("${e.id} has no settings page", Perms.pages(e.id).isNotEmpty())
                    Perms.Way.NONE -> throw AssertionError("${e.id} can be asked for but has no way")
                }
            }
        }
        assertEquals(Perms.Way.NONE, Perms.way(Perms.CATALOGUE.first { it.kind == Perms.Kind.INSTALL }))
    }

    @Test
    fun `display over other apps is listed and opened on its own page`() {
        val e = Perms.shownOn(34, makerGates = false).first { it.id == Perms.OVERLAY }
        assertEquals(Perms.Kind.SPECIAL, e.kind)
        val pages = Perms.pages(Perms.OVERLAY)
        assertTrue(pages.first().withPackage)
        assertTrue("a fallback without the package", pages.any { !it.withPackage })
        assertFalse(Perms.OVERLAY in Perms.shownOn(22, makerGates = false).map { it.id })
    }

    @Test
    fun `a refusal is for good only when Android asked nothing`() {
        // First ask, refused: the rationale flag turns on, Android will ask again.
        assertFalse(Perms.refusedForGood(granted = false, rationaleBefore = false, rationaleAfter = true))
        // Second refusal: the flag was on before, so the dialogue was shown and answered.
        assertFalse(Perms.refusedForGood(granted = false, rationaleBefore = true, rationaleAfter = false))
        // Every ask after that: off before and after, and no dialogue at all.
        assertTrue(Perms.refusedForGood(granted = false, rationaleBefore = false, rationaleAfter = false))
        // Granted is never refused.
        assertFalse(Perms.refusedForGood(granted = true, rationaleBefore = false, rationaleAfter = false))
    }

    @Test
    fun `the maker's start-after-restart switch is listed only where the maker has one`() {
        assertFalse(Perms.AUTO_START in Perms.shownOn(34, makerGates = false).map { it.id })
        val e = Perms.shownOn(34, makerGates = true).first { it.id == Perms.AUTO_START }
        assertEquals(Perms.Kind.MAKER, e.kind)
        assertEquals(Perms.Way.MAKER, Perms.way(e))
        // Asked for like the other pages, after the dialogues, and never by Android's own list.
        val queue = Perms.requestQueue(34, true, emptySet())
        assertTrue(Perms.AUTO_START in queue.map { it.id })
        assertTrue(Perms.pages(Perms.AUTO_START).isEmpty())
        assertTrue(queue.indexOfFirst { it.id == Perms.AUTO_START } > queue.indexOfLast { it.kind == Perms.Kind.RUNTIME })
    }

    @Test
    fun `all files access is the one the page does not call optional`() {
        val required = Perms.CATALOGUE.filter { !it.optional }.map { it.id }
        assertEquals(listOf(Perms.ALL_FILES), required)
    }

    @Test
    fun `the battery exemption is carried as a setting, not pretended to be a permission`() {
        val e = Perms.CATALOGUE.first { it.id == Perms.BATTERY }
        // Deliberately not an `android.permission.` id: it is a device setting, and a fake
        // permission id here would be passed to checkSelfPermission by the next person.
        assertFalse(e.id.startsWith("android.permission."))
        assertEquals(Perms.Kind.SPECIAL, e.kind)
    }
}
