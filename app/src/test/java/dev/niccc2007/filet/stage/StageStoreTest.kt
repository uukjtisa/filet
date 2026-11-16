package dev.niccc2007.filet.stage

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stages kept and read back. See docs/design/specs/filet-stage-spec.md, section 7. */
class StageStoreTest {

    /** Files in memory, with what was set aside. */
    private class Memory : StageFiles {
        val kept = LinkedHashMap<String, String>()
        val aside = LinkedHashMap<String, String>()
        override fun ids() = kept.keys.toList()
        override fun read(id: String) = kept[id]
        override fun write(id: String, text: String) { kept[id] = text }
        override fun setAside(id: String) { kept.remove(id)?.let { aside[id] = it } }
        override fun brokenIds() = aside.keys.toList()
        override fun dropBroken(id: String) { aside.remove(id) }
        override fun delete(id: String) { kept.remove(id) }
    }

    private val tile = StageTile(
        "t1", "local:///v.mp4", TileKind.VIDEO, 10f, 20f, 240f, 135f, turn = 90f, z = 3,
        muted = true, volume = 0.5f, loop = false, speed = 1.5f, fill = true, positionMs = 12_345L, playing = false,
    )
    private val stage = Stage("s1", "Stage 1", listOf(tile), created = 1L, opened = 2L, boardX = 5f, boardY = -6f, zoom = 1.5f, allMuted = true)

    @Test
    fun `a Stage written and read back is equal`() {
        val files = Memory()
        StageStore(files).save(stage)
        val read = StageStore(files).load()
        assertEquals(listOf(StageEntry.Ok(stage)), read)
    }

    @Test
    fun `a field this version does not know is kept on the next write`() {
        val files = Memory()
        val o = StageCodec.write(stage, null)
        o.put("future", "kept")
        o.getJSONArray("tiles").getJSONObject(0).put("glow", 7)
        files.write("s1", o.toString())
        val store = StageStore(files)
        store.load()
        store.rename("s1", "Renamed")
        val after = JSONObject(files.kept.getValue("s1"))
        assertEquals("kept", after.getString("future"))
        assertEquals(7, after.getJSONArray("tiles").getJSONObject(0).getInt("glow"))
        assertEquals("Renamed", after.getString("name"))
    }

    @Test
    fun `a file missing fields reads their defaults`() {
        val files = Memory()
        files.write("s2", """{"id":"s2","tiles":[{"id":"t","path":"local:///a.jpg","kind":"PICTURE"}]}""")
        val read = StageStore(files).load().single() as StageEntry.Ok
        val t = read.stage.tiles.single()
        assertEquals(1f, read.stage.zoom)
        assertTrue(t.loop)
        assertEquals(0f, t.turn)
        assertEquals(1f, t.volume)
    }

    @Test
    fun `a broken file is set aside, not deleted, and listed as broken`() {
        val files = Memory()
        files.write("bad", "{not json")
        val store = StageStore(files)
        assertEquals(listOf(StageEntry.Broken("bad")), store.load())
        assertEquals("{not json", files.aside["bad"])
        // Still listed the next time, until it is deleted on purpose.
        assertEquals(listOf(StageEntry.Broken("bad")), store.load())
        store.dropBroken("bad")
        assertTrue(store.entries.value.isEmpty())
        assertTrue(files.aside.isEmpty())
    }

    @Test
    fun `a file whose id is not its name is set aside rather than read as another Stage`() {
        val files = Memory()
        files.write("a", StageCodec.write(stage, null).toString())
        val read = StageStore(files).load()
        assertEquals(listOf(StageEntry.Broken("a")), read)
    }

    @Test
    fun `new Stages are numbered, newest opened first`() {
        var clock = 100L
        val store = StageStore(Memory()) { clock++ }
        val a = store.create("a")
        val b = store.create("b")
        assertEquals("Stage 1", a.name)
        assertEquals("Stage 2", b.name)
        assertEquals(listOf("b", "a"), store.entries.value.map { it.id })
        store.opened("a")
        assertEquals(listOf("a", "b"), store.entries.value.map { it.id })
    }

    @Test
    fun `a duplicate is named after its original, and delete takes the file`() {
        val files = Memory()
        val store = StageStore(files)
        store.save(stage)
        val copy = store.duplicate("s1", "s9")
        assertNotNull(copy)
        assertEquals("Stage 1 copy", copy!!.name)
        assertEquals(stage.tiles, copy.tiles)
        store.delete("s1")
        assertEquals(listOf("s9"), files.ids())
    }
}
