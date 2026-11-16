package dev.niccc2007.filet.stage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Stage's pure rules. See docs/design/specs/filet-stage-spec.md, section 7. */
class StageRulesTest {

    private fun near(want: Float, got: Float) = assertEquals(want, got, 0.01f)

    private fun tile(id: String, kind: TileKind = TileKind.VIDEO, x: Float = 0f, y: Float = 0f, w: Float = 100f, h: Float = 50f, turn: Float = 0f, z: Int = 0) =
        StageTile(id, "local:///$id", kind, x, y, w, h, turn, z)

    // --- snapAngle

    @Test
    fun `a turn clicks onto the nearest quarter within six degrees`() {
        near(0f, StageRules.snapAngle(3f))
        near(90f, StageRules.snapAngle(87f))
        near(100f, StageRules.snapAngle(100f))
        near(0f, StageRules.snapAngle(-4f))
        near(360f, StageRules.snapAngle(358f))
        near(0f, StageRules.drawnAngle(360f))
        near(270f, StageRules.drawnAngle(-90f))
    }

    // --- snap

    @Test
    fun `an edge snaps to another tile's edge, with a guide`() {
        val other = Area(0f, 0f, 100f, 100f)
        val moving = Area(105f, 300f, 205f, 350f)
        val s = StageRules.snap(moving, listOf(other), grid = 0f, reach = 8f)
        near(100f, s.area.left)
        assertTrue(s.guides.contains(StageRules.Guide(vertical = true, at = 100f)))
    }

    @Test
    fun `a centre snaps to another tile's centre line`() {
        val other = Area(0f, 0f, 100f, 100f)
        // Centre at 53: 3 from the other's centre, and no edge within reach.
        val moving = Area(23f, 400f, 83f, 450f)
        val s = StageRules.snap(moving, listOf(other), grid = 0f, reach = 4f)
        near(50f, s.area.cx)
    }

    @Test
    fun `the grid holds only when no tile is near`() {
        val far = Area(1000f, 1000f, 1100f, 1100f)
        val moving = Area(26f, 50f, 126f, 100f)
        val s = StageRules.snap(moving, listOf(far), grid = 24f, reach = 4f)
        near(24f, s.area.left)
        assertTrue(s.guides.isEmpty())
    }

    @Test
    fun `nothing within reach does not snap`() {
        val other = Area(0f, 0f, 100f, 100f)
        val moving = Area(130f, 131f, 230f, 181f)
        val s = StageRules.snap(moving, listOf(other), grid = 0f, reach = 8f)
        assertEquals(moving, s.area)
        assertTrue(s.guides.isEmpty())
    }

    @Test
    fun `of two lines in reach, the nearer wins`() {
        val a = Area(0f, 0f, 100f, 100f)
        val b = Area(0f, 200f, 104f, 300f)
        val moving = Area(103f, 500f, 203f, 550f)
        val s = StageRules.snap(moving, listOf(a, b), grid = 0f, reach = 8f)
        near(104f, s.area.left)
    }

    @Test
    fun `a turned tile snaps by its turned box`() {
        val t = tile("a", w = 100f, h = 50f, turn = 90f)
        val b = StageRules.bounds(t)
        near(50f, b.width)
        near(100f, b.height)
    }

    // --- place

    @Test
    fun `an empty screen gives the middle`() {
        val view = Area(0f, 0f, 400f, 800f)
        val (x, y) = StageRules.place(view, emptyList(), 100f, 60f)
        near(200f, x)
        near(400f, y)
    }

    @Test
    fun `an occupied middle gives the nearest free spot, clear of the tile there`() {
        val view = Area(0f, 0f, 400f, 800f)
        val middle = Area.around(200f, 400f, 120f, 120f)
        val (x, y) = StageRules.place(view, listOf(middle), 100f, 60f)
        assertFalse(Area.around(x, y, 100f, 60f).overlaps(middle))
        assertTrue(Area.around(x, y, 100f, 60f).let { it.left >= 0f && it.right <= 400f && it.top >= 0f && it.bottom <= 800f })
    }

    @Test
    fun `a full screen gives a place just outside it, on top of nothing`() {
        val view = Area(0f, 0f, 200f, 200f)
        val full = Area(-10f, -10f, 210f, 210f)
        val (x, y) = StageRules.place(view, listOf(full), 100f, 60f)
        val placed = Area.around(x, y, 100f, 60f)
        assertFalse(placed.overlaps(full))
        assertTrue(placed.left >= 200f)
    }

    // --- fitAll

    @Test
    fun `one tile is fitted in the middle`() {
        val v = StageRules.fitAll(listOf(Area(0f, 0f, 100f, 100f)), 400f, 800f, margin = 0f)
        near(3f, v.zoom)
        near(200f, 50f * v.zoom + v.boardX)
        near(400f, 50f * v.zoom + v.boardY)
    }

    @Test
    fun `tiles spread wider than tall are fitted by their width`() {
        val v = StageRules.fitAll(listOf(Area(0f, 0f, 100f, 50f), Area(700f, 0f, 800f, 50f)), 400f, 800f, margin = 0f)
        near(0.5f, v.zoom)
    }

    @Test
    fun `a zoom past three hundred percent stops there`() {
        val v = StageRules.fitAll(listOf(Area(0f, 0f, 10f, 10f)), 400f, 800f)
        near(StageRules.MAX_ZOOM, v.zoom)
    }

    // --- budget

    @Test
    fun `under the limit every video plays`() {
        val tiles = listOf(tile("a"), tile("b"))
        val b = StageRules.budget(tiles, setOf("a", "b"), limit = 3, lastTouched = emptyMap())
        assertEquals(setOf("a", "b"), b.play)
        assertTrue(b.wait.isEmpty())
    }

    @Test
    fun `over it the least recently touched wait, and touching one swaps it in`() {
        val tiles = listOf(tile("a"), tile("b"), tile("c"))
        val touched = mapOf("a" to 1L, "b" to 2L, "c" to 3L)
        val b = StageRules.budget(tiles, setOf("a", "b", "c"), limit = 2, lastTouched = touched)
        assertEquals(setOf("b", "c"), b.play)
        assertEquals(setOf("a"), b.wait)
        val after = StageRules.budget(tiles, setOf("a", "b", "c"), limit = 2, lastTouched = touched + ("a" to 4L))
        assertEquals(setOf("a", "c"), after.play)
        assertEquals(setOf("b"), after.wait)
    }

    @Test
    fun `pictures and songs never count`() {
        val tiles = listOf(tile("a"), tile("p", TileKind.PICTURE), tile("s", TileKind.SONG), tile("b"))
        val b = StageRules.budget(tiles, setOf("a", "p", "s", "b"), limit = 2, lastTouched = emptyMap())
        assertEquals(setOf("a", "b"), b.play)
        assertTrue(b.wait.isEmpty())
    }

    @Test
    fun `the limit is the fewest instances, between two and six`() {
        assertEquals(3, StageRules.decoderLimit(listOf(16, 3, 8)))
        assertEquals(6, StageRules.decoderLimit(listOf(32)))
        assertEquals(2, StageRules.decoderLimit(listOf(1)))
        assertEquals(2, StageRules.decoderLimit(emptyList()))
    }

    // --- controlsFor

    @Test
    fun `controls drop time, then loop, then mute, then the seek line, never play or the menu`() {
        val c = StageRules.Control.entries.toSet()
        assertEquals(c, StageRules.controlsFor(300f))
        assertEquals(c - StageRules.Control.TIME, StageRules.controlsFor(200f))
        assertEquals(c - StageRules.Control.TIME - StageRules.Control.LOOP, StageRules.controlsFor(160f))
        assertEquals(setOf(StageRules.Control.PLAY, StageRules.Control.SEEK, StageRules.Control.MENU), StageRules.controlsFor(130f))
        assertEquals(setOf(StageRules.Control.PLAY, StageRules.Control.MENU), StageRules.controlsFor(60f))
    }

    // --- addable

    @Test
    fun `videos, pictures and songs may be added, anything else stops the lot`() {
        assertTrue(StageRules.addable(listOf("a.mp4" to false, "b.jpg" to false, "c.mp3" to false)))
        assertFalse(StageRules.addable(listOf("a.mp4" to false, "notes.txt" to false)))
        assertFalse(StageRules.addable(listOf("Camera" to true)))
        assertFalse(StageRules.addable(emptyList()))
        assertEquals(TileKind.SONG, StageRules.kindOf("track.flac", false))
    }

    @Test
    fun `a new Stage takes the first free number`() {
        assertEquals("Stage 1", StageRules.newName(emptyList()))
        assertEquals("Stage 2", StageRules.newName(listOf("Stage 1", "Stage 3")))
    }

    // --- miniature

    @Test
    fun `a miniature fits every tile, in drawing order, with its turn`() {
        val stage = Stage(
            "s", "Stage 1",
            listOf(tile("b", x = 300f, y = 0f, z = 2, turn = 90f), tile("a", x = 0f, y = 0f, z = 1)),
            0L, 0L,
        )
        val m = StageRules.miniature(stage, 100f, 60f)
        assertEquals(2, m.size)
        near(0f, m[0].turn)
        near(90f, m[1].turn)
        // The unturned tile lies inside the card; the turned one is fitted by its turned box, so
        // its centre is inside and its unturned box may reach past the edge before it is turned.
        assertTrue(m[0].area.left >= -0.01f && m[0].area.right <= 100.01f)
        m.forEach { assertTrue(it.area.cx in 0f..100f && it.area.cy in 0f..60f) }
    }

    @Test
    fun `an empty Stage draws nothing and divides by nothing`() {
        assertTrue(StageRules.miniature(Stage("s", "Stage 1", emptyList(), 0L, 0L), 100f, 60f).isEmpty())
        assertTrue(StageRules.miniature(Stage("s", "Stage 1", listOf(tile("a", w = 0f, h = 0f)), 0L, 0L), 100f, 60f).size == 1)
    }

    // --- sizes

    @Test
    fun `a new tile's long side is 240 and a song is a slim bar`() {
        StageRules.newSize(TileKind.VIDEO, 16f / 9f).let { (w, h) -> near(240f, w); near(135f, h) }
        assertEquals(135f to 240f, StageRules.newSize(TileKind.VIDEO, 9f / 16f))
        assertEquals(StageTile.SONG_HEIGHT, StageRules.newSize(TileKind.SONG, null).second)
    }
}
