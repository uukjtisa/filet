package dev.niccc2007.filet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A cover with no colour keeps its own neutral, and every word on the player stays readable. */
class CoverShadeTest {

    @Test
    fun `a light word on a bright wash goes white, never dark`() {
        // The dark theme's title over a strip washed light green: it was turned dark grey.
        val green = 0x5DBE7A
        val ink = CoverShade.stripInk(0xE8E6E1, green, CoverShade.TITLE_RATIO, lighter = true)
        assertEquals(0xFFFFFF, ink.rgb)
        assertTrue("white alone cannot clear 4.5 on that green, so it is shadowed", ink.halo)
    }

    @Test
    fun `a word that already reads is left alone`() {
        val ink = CoverShade.stripInk(0xE8E6E1, 0x161614, CoverShade.TITLE_RATIO, lighter = true)
        assertEquals(0xE8E6E1, ink.rgb)
        assertFalse(ink.halo)
    }

    @Test
    fun `a dark word on the light theme goes darker, never light`() {
        val ink = CoverShade.stripInk(0x2A2925, 0x8FA0B0, CoverShade.TITLE_RATIO, lighter = false)
        assertTrue(ArtPalette.luminance(ink.rgb) <= ArtPalette.luminance(0x2A2925))
    }

    @Test
    fun `the dark theme's quiet grey goes lighter on a wash, never dark`() {
        // fg3 sits below the middle of the scale; chosen by its own luminance it went to black.
        for (wash in listOf(0x5DBE7A, 0x3A4A5C, 0x8FA0B0, 0x2B2622)) {
            val ink = CoverShade.stripInk(fg3, wash, ArtPalette.WORD_RATIO, lighter = true)
            assertTrue("%06X on %06X".format(ink.rgb, wash), ArtPalette.luminance(ink.rgb) >= ArtPalette.luminance(fg3))
        }
    }

    @Test
    fun `the theme's side comes from its main ink`() {
        assertTrue(CoverShade.lightWords(fg))
        assertFalse(CoverShade.lightWords(0x1C1B18))
    }

    /** The dark side's ground (Slate) and its three word colours. */
    private val ground = 0x161614
    private val fg = 0xE8E6E1
    private val fg2 = 0x9A968D
    private val fg3 = 0x6B6860

    private fun cover(tone: Double, bands: List<Double>, mean: Int) =
        ArtPalette.Result(0, 0, usable = false, tone = tone, bands = bands, mean = mean)

    private val black = cover(0.08, listOf(0.09, 0.10, 0.07), 0x141414)
    private val grey = cover(0.43, listOf(0.78, 0.45, 0.17), 0x6E6E6E)
    private val white = cover(0.93, listOf(0.95, 0.90, 0.92), 0xEDEDEA)

    private fun lum(rgb: Int) = ArtPalette.luminance(rgb)

    /** The scene a face draws for [cover], as AudioScreen builds it. */
    private fun scene(cover: ArtPalette.Result, halo: Boolean, beat: Boolean = true): CoverShade.Scene {
        val strength = if (halo) 1f else GLOW_OVER_ART
        return CoverShade.Scene(
            ground = CoverShade.ground(ground, cover),
            mean = cover.mean,
            backdrop = if (halo) 0.0 else CoverShade.BACKDROP * CoverShade.backdropShare(cover),
            lights = CoverShade.lights(cover, dark = true, halo = halo).map { it.copy(alpha = it.alpha * strength) },
            halo = halo,
            beat = beat,
        )
    }

    @Test
    fun `a colourless cover is read, not dropped`() {
        val top = IntArray(192) { 0xF0F0F0 }
        val middle = IntArray(192) { 0x808080 }
        val foot = IntArray(192) { 0x101010 }
        val r = ArtPalette.of(top + middle + foot)
        assertFalse(r.usable)
        assertTrue(r.neutral)
        assertEquals(3, r.bands.size)
        assertTrue("the gradient runs top to foot", r.bands[0] > r.bands[1] && r.bands[1] > r.bands[2])
        assertEquals((r.bands[0] + r.bands[1] + r.bands[2]) / 3, r.tone, 0.01)
    }

    @Test
    fun `no cover is not a neutral one`() {
        assertFalse(ArtPalette.NONE.neutral)
        assertFalse(ArtPalette.of(IntArray(0)).read)
    }

    @Test
    fun `a coloured cover keeps its hue and is read too`() {
        val r = ArtPalette.of(IntArray(576) { 0xC0392B })
        assertTrue(r.usable)
        assertFalse(r.neutral)
        assertTrue(r.read)
    }

    @Test
    fun `a black sleeve takes the ground deeper, nothing else does`() {
        assertTrue(lum(CoverShade.ground(ground, black)) < lum(ground))
        assertEquals(ground, CoverShade.ground(ground, grey))
        assertEquals(ground, CoverShade.ground(ground, white))
        assertEquals(ground, CoverShade.ground(ground, ArtPalette.of(IntArray(576) { 0x1D0B0C })))
    }

    @Test
    fun `a white sleeve is drawn dimmer behind the dark player`() {
        assertEquals(0.45f / 0.93f, CoverShade.backdropShare(white), 0.001f)
        assertEquals(1f, CoverShade.backdropShare(grey))
        assertEquals(1f, CoverShade.backdropShare(black))
    }

    @Test
    fun `on a dark ground every light is brighter than the ground, a black sleeve's too`() {
        for (c in listOf(black, grey, white)) for (halo in listOf(false, true)) {
            for (light in CoverShade.lights(c, dark = true, halo = halo)) {
                assertTrue("$c halo=$halo", lum(light.rgb) > lum(CoverShade.ground(ground, c)))
            }
        }
    }

    @Test
    fun `on a light ground the lights are darker than it`() {
        val light = 0xF5F4F0
        for (l in CoverShade.lights(white, dark = false, halo = false)) assertTrue(lum(l.rgb) < lum(light))
    }

    @Test
    fun `the lights follow the cover's gradient, and Halo's sit a step dimmer`() {
        val lights = CoverShade.lights(grey, dark = true, halo = false)
        assertTrue(lum(lights[0].rgb) > lum(lights[1].rgb) && lum(lights[1].rgb) > lum(lights[2].rgb))
        val halo = CoverShade.lights(grey, dark = true, halo = true)
        for (i in 0..2) assertTrue(lum(halo[i].rgb) < lum(lights[i].rgb))
    }

    @Test
    fun `a beat brightens what is behind the words`() {
        val s = scene(black, halo = false)
        assertTrue(lum(CoverShade.behind(s, 0.44f, peak = true)) > lum(CoverShade.behind(s, 0.44f, peak = false)))
    }

    @Test
    fun `the veil deepens the foot on Ambient and Halo has none`() {
        val ambient = scene(white, halo = false, beat = false)
        assertTrue(lum(CoverShade.behind(ambient, 0.97f, false)) < lum(CoverShade.behind(ambient, 0.62f, false)))
        val halo = scene(white, halo = true, beat = false)
        // No veil: the foot keeps the light nearest it.
        assertTrue(lum(CoverShade.behind(halo, 0.80f, false)) > lum(CoverShade.ground(ground, white)))
    }

    @Test
    fun `every word clears its ratio at rest and on a beat, for every colourless cover and both faces`() {
        for (c in listOf(black, grey, white)) for (halo in listOf(false, true)) {
            val s = scene(c, halo)
            for ((top, bottom) in listOf(0.02f to 0.10f, 0.55f to 0.97f)) {
                val inks = CoverShade.inks(s, top, bottom, fg, fg2, fg3, eyebrow = 0xECEBE7)
                for (y in listOf(top, (top + bottom) / 2f, bottom)) for (peak in listOf(false, true)) {
                    val g = CoverShade.behind(s, y, peak)
                    val where = "tone=${c.tone} halo=$halo y=$y peak=$peak"
                    assertTrue("title $where", ArtPalette.contrast(inks.title, g) >= CoverShade.TITLE_RATIO)
                    assertTrue("sub $where", ArtPalette.contrast(inks.sub, g) >= ArtPalette.WORD_RATIO)
                    assertTrue("quiet $where", ArtPalette.contrast(inks.quiet, g) >= ArtPalette.WORD_RATIO)
                    assertTrue("eyebrow $where", ArtPalette.contrast(inks.eyebrow, g) >= ArtPalette.WORD_RATIO)
                }
            }
        }
    }

    @Test
    fun `a word that already reads keeps its colour`() {
        val s = scene(black, halo = false, beat = false)
        assertEquals(fg, CoverShade.inks(s, 0.6f, 0.9f, fg, fg2, fg3, fg).title)
    }

    @Test
    fun `the shade's card stays dark enough for white text on every tone`() {
        for (tone in listOf(0.0, 0.43, 0.93, 1.0)) {
            val card = ArtPalette.neutralGround(tone)
            assertTrue("tone $tone", ArtPalette.contrast(0xFFFFFF, card) > ArtPalette.contrast(0x000000, card))
        }
        assertTrue(lum(ArtPalette.neutralGround(0.93)) > lum(ArtPalette.neutralGround(0.08)))
    }

    @Test
    fun `black or white picks the one that reads`() {
        assertEquals(0xFFFFFF, CoverShade.blackOrWhite(0x202020))
        assertEquals(0x12110F, CoverShade.blackOrWhite(0xE0E0E0))
    }
}
