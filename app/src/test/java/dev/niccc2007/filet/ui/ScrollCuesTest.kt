package dev.niccc2007.filet.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollCuesTest {

    private val defaults = ScrollCues()

    private fun of(
        cues: ScrollCues = defaults,
        above: Boolean = false,
        below: Boolean = false,
        tab: Boolean = false,
        pill: Boolean = false,
        fileList: Boolean = false,
        scrolled: Boolean = false,
    ) = DownCues.of(cues, above, below, tab, pill, fileList, scrolled)

    @Test
    fun `the defaults are the approved picks`() {
        assertEquals(SideCue.TIGHT, defaults.side)
        assertEquals(DownCue.FADE, defaults.down)
        assertEquals(TopCue.MORPH, defaults.top)
        assertEquals(FileListCue.ALWAYS, defaults.fileList)
    }

    @Test
    fun `a list that fits shows nothing at all`() {
        assertEquals(DownCues.NONE, of())
    }

    @Test
    fun `more below fades the foot and shows the down chevron`() {
        val c = of(below = true)
        assertTrue(c.fadeBottom)
        assertTrue(c.down)
        assertFalse(c.fadeTop)
        assertFalse(c.up)
    }

    @Test
    fun `a dialogue's list shows its up chevron whenever there is more above`() {
        assertTrue(of(above = true).up)
    }

    @Test
    fun `a tab's list hands the up chevron to the Top pill once the pill shows`() {
        assertTrue(of(above = true, tab = true, pill = false).up)
        assertFalse(of(above = true, tab = true, pill = true).up)
        // The fade stays: it says there is more, the pill says how to get there.
        assertTrue(of(above = true, tab = true, pill = true).fadeTop)
    }

    @Test
    fun `under Top only a tab's list never shows the up chevron`() {
        val topOnly = defaults.copy(top = TopCue.PILL)
        assertFalse(of(topOnly, above = true, tab = true, pill = false).up)
        // A list that is not a tab's has no pill, so it keeps its chevron.
        assertTrue(of(topOnly, above = true, tab = false).up)
    }

    @Test
    fun `until a scroll hides a file list's cue once it has been dragged, and only a file list's`() {
        val once = defaults.copy(fileList = FileListCue.ONCE)
        assertEquals(DownCues.NONE, of(once, above = true, below = true, fileList = true, scrolled = true))
        assertTrue(of(once, below = true, fileList = true, scrolled = false).down)
        assertTrue(of(once, below = true, fileList = false, scrolled = true).down)
        assertTrue(of(below = true, fileList = true, scrolled = true).down)
    }

    @Test
    fun `each down style draws what its name says`() {
        fun with(style: DownCue) = of(defaults.copy(down = style), below = true)
        assertTrue(with(DownCue.FADE).let { it.fadeBottom && it.down })
        assertTrue(with(DownCue.CORNER).let { !it.fadeBottom && it.down })
        assertTrue(with(DownCue.FADE_ONLY).let { it.fadeBottom && !it.down })
        assertEquals(DownCues.NONE, with(DownCue.OFF))
    }

    @Test
    fun `every fade never brightens towards its edge and is whole at its inner end`() {
        val tables = SideCue.entries.map { it.stops } + DownCue.entries.map { it.stops }
        for (stops in tables.filter { it.isNotEmpty() }) {
            var last = -1f
            for (i in 0..100) {
                val a = EdgeFade.alphaAt(i / 100f, stops)
                assertTrue("dips at ${i / 100f} in $stops", a >= last - 1e-5f)
                last = a
            }
            assertEquals(1f, EdgeFade.alphaAt(1f, stops), 1e-4f)
        }
    }

    @Test
    fun `tight leaves under half the content under its chevron`() {
        // The chevron's centre stands half its 20 dp tap box in from the edge, 10 of the fade's
        // 18 dp, about 55% across: from the edge to there the content is at 45% at most.
        for (i in 0..55) assertTrue(EdgeFade.alphaAt(i / 100f, SideCue.TIGHT.stops) <= 0.45f + 1e-4f)
    }

    @Test
    fun `a style with no fade has no stops and a style with a fade has some`() {
        for (s in SideCue.entries) assertEquals(s.name, s.fadeDp == 0, s.stops.isEmpty())
        for (s in DownCue.entries) assertEquals(s.name, s.fadeDp == 0, s.stops.isEmpty())
    }

    @Test
    fun `the down chevron stands centred above a floating card, the corner one clear of the edge`() {
        val tap = 22f
        val centred = DownCueGeometry.chevron(top = false, w = 400f, h = 800f, inset = 100f, tap = tap, corner = false, cornerEnd = 35f)
        assertEquals(Offset(200f, 800f - 100f - 11f), centred)
        val corner = DownCueGeometry.chevron(top = false, w = 400f, h = 800f, inset = 0f, tap = tap, corner = true, cornerEnd = 35f)
        assertEquals(Offset(365f, 789f), corner)
        val up = DownCueGeometry.chevron(top = true, w = 400f, h = 800f, inset = 100f, tap = tap, corner = false, cornerEnd = 35f)
        assertEquals(Offset(200f, 11f), up)
    }

    @Test
    fun `the cue stands above the card while the list has room above it for the fade and the chevron`() {
        assertEquals(150f, DownCueGeometry.inset(h = 800f, inset = 150f, room = 76f), 1e-4f)
    }

    @Test
    fun `a list too short for the card's room gives it back, so the fade never covers its rows`() {
        // A 434 px list (Disk map's, under its boxes) with a 300 px card: 134 px left, room 76.
        assertEquals(300f, DownCueGeometry.inset(h = 434f, inset = 300f, room = 76f), 1e-4f)
        // A 340 px list with the same card: only 264 px of the card can be stood above.
        assertEquals(264f, DownCueGeometry.inset(h = 340f, inset = 300f, room = 76f), 1e-4f)
        // A list no taller than the room: the cue sits at the list's own foot.
        assertEquals(0f, DownCueGeometry.inset(h = 60f, inset = 300f, room = 76f), 1e-4f)
    }

    @Test
    fun `a list shorter than its inset keeps the chevron inside it`() {
        val p = DownCueGeometry.chevron(top = false, w = 300f, h = 40f, inset = 60f, tap = 22f, corner = false, cornerEnd = 35f)
        assertEquals(11f, p.y, 1e-4f)
    }

    @Test
    fun `only the chevron's own box takes a tap`() {
        val c = Offset(200f, 789f)
        val reach = Size(44f, 22f)
        assertTrue(DownCueGeometry.hit(c, reach, Offset(200f, 789f)))
        assertTrue(DownCueGeometry.hit(c, reach, Offset(221f, 799f)))
        assertFalse(DownCueGeometry.hit(c, reach, Offset(230f, 789f)))
        assertFalse(DownCueGeometry.hit(c, reach, Offset(200f, 770f)))
    }

    @Test
    fun `a card over the foot stops the fade and the dimming, and the chevron gets its own soft spot`() {
        assertTrue(DownCueGeometry.footFades(0f))
        assertFalse(DownCueGeometry.footFades(120f))
        assertFalse(DownCueGeometry.chevronHalo(styleHalo = false, insetPx = 0f))
        assertTrue(DownCueGeometry.chevronHalo(styleHalo = false, insetPx = 120f))
        assertTrue(DownCueGeometry.chevronHalo(styleHalo = true, insetPx = 0f))
    }
}
