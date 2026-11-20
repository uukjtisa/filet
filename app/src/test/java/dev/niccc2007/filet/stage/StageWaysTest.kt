package dev.niccc2007.filet.stage

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.SelectionCallbacks
import dev.niccc2007.filet.browser.SelectionIcons
import dev.niccc2007.filet.browser.SelectionShape
import dev.niccc2007.filet.browser.StageChoice
import dev.niccc2007.filet.browser.StageOffer
import dev.niccc2007.filet.browser.selectionActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The small decisions around a Stage: its speeds and turns, its arrivals, and the Add to Stage row. */
class StageWaysTest {

    @Test
    fun `speed steps up and comes round to the slowest`() {
        assertEquals(1.25f, nextSpeed(1f))
        assertEquals(2f, nextSpeed(1.5f))
        assertEquals(0.5f, nextSpeed(2f))
        // A speed between two steps goes to the next one up, not back to where it was.
        assertEquals(1.25f, nextSpeed(1.1f))
    }

    @Test
    fun `speed labels drop a needless decimal`() {
        assertEquals("1×", speedLabel(1f))
        assertEquals("1.25×", speedLabel(1.25f))
        assertEquals("0.5×", speedLabel(0.5f))
    }

    @Test
    fun `a quarter turn stays between -180 and 180`() {
        assertEquals(90f, turnedBy90(0f))
        assertEquals(180f, turnedBy90(90f))
        assertEquals(-90f, turnedBy90(180f))
        assertEquals(0f, turnedBy90(-90f))
        // A tile a little off square lands on the square, within the snap reach.
        assertEquals(90f, turnedBy90(3f))
    }

    @Test
    fun `files brought to a Stage are handed over once`() {
        val hub = StageHub(MemoryFiles())
        val before = hub.arrived.value
        hub.bring("a", listOf(StageHub.Arrival("file:///x.mp4", 4_000L)))
        hub.bring("a", listOf(StageHub.Arrival("file:///y.jpg")))
        hub.bring("b", emptyList())
        assertEquals(before + 2, hub.arrived.value)
        val got = hub.take("a")
        assertEquals(listOf("file:///x.mp4", "file:///y.jpg"), got.map { it.path })
        assertEquals(4_000L, got.first().positionMs)
        assertTrue(hub.take("a").isEmpty())
        assertTrue(hub.take("b").isEmpty())
    }

    @Test
    fun `a new Stage holds what it was made with, and a read of every Stage does not lose it`() = runBlocking {
        val hub = StageHub(MemoryFiles())
        hub.createAndOpen(listOf(StageHub.Arrival("file:///x.mp4", 1_500L)))
        // A read asked for after the New Stage sees it: the read waits behind the write.
        hub.reload()
        val id = hub.open.value
        assertNotNull("the new Stage is open", id)
        assertNotNull("and still in the list after the read", hub.store.get(id!!))
        assertEquals(listOf("file:///x.mp4"), hub.take(id).map { it.path })
    }

    @Test
    fun `adding to a Stage that is there queues the files and opens it`() = runBlocking {
        val hub = StageHub(MemoryFiles())
        hub.createAndOpen()
        hub.reload()
        val id = hub.open.value!!
        hub.close()
        hub.addAndOpen(id, listOf(StageHub.Arrival("file:///y.jpg")))
        assertEquals(id, hub.open.value)
        assertEquals(listOf("file:///y.jpg"), hub.take(id).map { it.path })
    }

    @Test
    fun `a hand-off with nothing in it says why`() {
        assertTrue(StageWays.nothing(0).startsWith("No file reached"))
        assertTrue(StageWays.nothing(2).contains("videos, pictures and songs"))
        assertTrue(StageWays.missing(1).startsWith("One file"))
        assertTrue(StageWays.missing(3).startsWith("3 files"))
    }

    private val icon = ImageVector.Builder("x", 1.dp, 1.dp, 1f, 1f).build()
    private val icons = SelectionIcons(icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon, icon)
    private var chosen: String? = "none"
    private val offer = StageOffer("Add to Stage", listOf(StageChoice("s1", "Evening wall", 6), StageChoice("s2", "Gym", 1))) { chosen = it }
    private val callbacks = SelectionCallbacks(
        copy = {}, move = {}, send = {}, delete = {}, compress = {}, rename = {}, openWith = {},
        details = {}, bookmark = {}, nearby = {}, shortcut = {}, toStage = offer,
    )

    private fun row(shape: SelectionShape, picking: Boolean = false, locker: Boolean = false) =
        selectionActions(shape.count, null, icons, callbacks, picking = picking, shape = shape, locker = locker)
            .firstOrNull { it.id == "tostage" }

    @Test
    fun `add to stage lists new stage then every stage, and runs the one chosen`() {
        val r = row(SelectionShape(2, media = 2, stageable = true))
        assertNotNull(r)
        assertEquals(listOf("New Stage", "Evening wall", "Gym"), r!!.children.map { it.label })
        assertEquals("1 tile", r.children[2].detail)
        r.children[0].run()
        assertNull(chosen)
        r.children[1].run()
        assertEquals("s1", chosen)
    }

    @Test
    fun `add to stage is absent when anything selected cannot go on one`() {
        assertNull(row(SelectionShape(2, folders = 1, media = 1, stageable = false)))
        assertNull(row(SelectionShape(1, media = 1, stageable = true), picking = true))
        assertNull(row(SelectionShape(1, media = 1, stageable = true), locker = true))
    }

    /** Stage files kept in memory. */
    private class MemoryFiles : StageFiles {
        private val files = HashMap<String, String>()
        override fun ids() = files.keys.toList()
        override fun read(id: String) = files[id]
        override fun write(id: String, text: String) { files[id] = text }
        override fun setAside(id: String) { files.remove(id) }
        override fun brokenIds() = emptyList<String>()
        override fun dropBroken(id: String) {}
        override fun delete(id: String) { files.remove(id) }
    }
}
