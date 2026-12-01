package dev.niccc2007.filet.locker

import dev.niccc2007.filet.locker.LockerHomeLayout.Companion.ALL
import dev.niccc2007.filet.locker.LockerHomeLayout.Companion.CATEGORIES
import dev.niccc2007.filet.locker.LockerHomeLayout.Companion.NEW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockerHomeLayoutTest {
    @Test
    fun `an arrangement reads back as it was written`() {
        val h = LockerHomeLayout(order = listOf(NEW, ALL, CATEGORIES), hidden = setOf(CATEGORIES), folds = setOf(NEW), newCount = 8)
        assertEquals(h, LockerHomeLayout.decode(h.encode()))
    }

    @Test
    fun `nothing kept, or something unreadable, is the default Home`() {
        assertEquals(LockerHomeLayout.DEFAULT, LockerHomeLayout.decode(null))
        assertEquals(LockerHomeLayout.DEFAULT, LockerHomeLayout.decode("not json"))
        assertEquals(listOf(ALL, CATEGORIES, NEW), LockerHomeLayout.DEFAULT.layout.visible)
        assertEquals(LockerHomeLayout.NEW_DEFAULT, LockerHomeLayout.DEFAULT.shown)
    }

    @Test
    fun `a card this build does not know is dropped and a new one is placed`() {
        val h = LockerHomeLayout.decode("""{"order":["new","gone","all"]}""")
        val order = h.layout.order
        assertFalse("gone" in order)
        assertEquals(setOf(ALL, CATEGORIES, NEW), order.toSet())
        assertTrue(order.indexOf(NEW) < order.indexOf(ALL))
    }

    @Test
    fun `a count it does not offer reads as the default, and the default is never stored`() {
        assertEquals(LockerHomeLayout.NEW_DEFAULT, LockerHomeLayout.decode("""{"newCount":7}""").shown)
        assertEquals(12, LockerHomeLayout.DEFAULT.withNewCount(12).shown)
        assertNull(LockerHomeLayout.DEFAULT.withNewCount(12).withNewCount(LockerHomeLayout.NEW_DEFAULT).newCount)
    }

    @Test
    fun `folding twice opens it again`() {
        val h = LockerHomeLayout.DEFAULT.toggleFold(CATEGORIES)
        assertTrue(h.folded(CATEGORIES))
        assertFalse(h.toggleFold(CATEGORIES).folded(CATEGORIES))
    }

    @Test
    fun `the record keeps the Home only while it differs from the default`() {
        val moved = LockerMeta.DEFAULT.withHome(LockerHomeLayout(folds = setOf(NEW)))
        assertEquals(setOf(NEW), LockerHomeLayout.of(moved).folds)
        val back = moved.withHome(LockerHomeLayout.DEFAULT)
        assertNull(back.home)
        assertEquals(LockerMeta.DEFAULT, back)
    }

    @Test
    fun `a Locker added from a backup keeps the Home its backup carried`() {
        val h = LockerHomeLayout(order = listOf(NEW, ALL, CATEGORIES), newCount = 5)
        val meta = LockerMeta.DEFAULT.withHome(h).withShared("""{"x":1}""")
        val added = LockerMeta.decode(meta.encode()).forAdded()
        assertNull(added.shared)
        assertEquals(h, LockerHomeLayout.of(added))
    }
}
