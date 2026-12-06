package dev.niccc2007.filet.music

import dev.niccc2007.filet.music.Relabel.Effect
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Relabel's offline reading: plain letters, versions, copies, file names and covers. */
class RelabelTest {

    private fun song(file: String, title: String, artist: String?, ms: Long = 0) =
        Song(VPath("local", "/Music/$file"), title, artist, durationMs = ms)

    @Test
    fun `styled and full-width letters are written as the plain ones`() {
        assertEquals("Consume", Relabel.plain("𝓒𝓸𝓷𝓼𝓾𝓶𝓮"))
        assertEquals("Chase Atlantic", Relabel.plain("𝐂𝐡𝐚𝐬𝐞 𝐀𝐭𝐥𝐚𝐧𝐭𝐢𝐜"))
        assertEquals("ABC 123!", Relabel.plain("ＡＢＣ　１２３！"))
        assertTrue(Relabel.fancy("𝓒onsume"))
    }

    @Test
    fun `accents, other scripts and symbols with a meaning stay`() {
        assertEquals("Beyoncé", Relabel.plain("Beyoncé"))
        assertEquals("残響散歌", Relabel.plain("残響散歌"))
        assertEquals("Song™ ½ x²", Relabel.plain("Song™ ½ x²"))
        assertFalse(Relabel.fancy("Beyoncé"))
        assertFalse(Relabel.fancy(null))
    }

    @Test
    fun `a version is read from a bracket, a dash or the end`() {
        val a = Relabel.version("Consume (Slowed + Reverb)")!!
        assertEquals("Consume", a.base)
        assertEquals("(Slowed + Reverb)", a.words)
        assertEquals(setOf(Effect.SLOWED, Effect.REVERB), a.effects)
        val b = Relabel.version("Swim - sped up")!!
        assertEquals("Swim", b.base)
        assertEquals(setOf(Effect.SPED_UP), b.effects)
        assertEquals(setOf(Effect.SLOWED, Effect.REVERB), Relabel.version("consume slowed reverb")!!.effects)
        assertEquals(setOf(Effect.NIGHTCORE), Relabel.version("Consume [Nightcore]")!!.effects)
        assertEquals(setOf(Effect.EIGHT_D), Relabel.version("Consume (8D Audio)")!!.effects)
        assertEquals(setOf(Effect.BASS), Relabel.version("Consume (Bass Boosted)")!!.effects)
        assertEquals(setOf(Effect.SLOWED, Effect.REVERB), Relabel.version("Consume (slowed x reverb)")!!.effects)
    }

    @Test
    fun `words that say more than an effect are another recording, not a version`() {
        assertNull(Relabel.version("Consume (Live)"))
        assertNull(Relabel.version("Consume (Reverb Remix)"))
        assertNull(Relabel.version("Consume (Extended Mix)"))
        assertNull(Relabel.version("Never Gonna Give You Up"))
        assertNull(Relabel.version("All About That Bass"))
        assertNull(Relabel.effectsOf("acoustic"))
    }

    @Test
    fun `a version is a copy only when its original is here`() = runTest {
        val original = song("a.mp3", "Consume", "Chase Atlantic", 267_000)
        val slowed = song("b.mp3", "Consume (Slowed + Reverb)", "Chase Atlantic", 320_000)
        val lone = song("c.mp3", "Swim (sped up)", "Chase Atlantic", 150_000)
        val copies = Relabel.copies(listOf(original, slowed, lone))
        assertEquals(1, copies.size)
        val c = copies.single()
        assertEquals(slowed.path, c.path)
        assertEquals(original.path, c.original)
        assertFalse(c.twice)
        assertEquals("Playback speed below 1× + Reverb gives it back", Relabel.describe(c))
    }

    @Test
    fun `a slowed copy with no words is found by its length against the recording's`() = runTest {
        val original = song("a.mp3", "Consume", "Chase Atlantic", 268_000)
        val slowed = song("b.mp3", "Consume", "Chase Atlantic", 330_000)
        val copies = Relabel.copies(listOf(original, slowed), lengthOf = { if (it == slowed.path) 267_920L else null })
        assertEquals(listOf(slowed.path), copies.map { it.path })
        assertEquals(setOf(Effect.SLOWED), copies.single().effects)
    }

    @Test
    fun `the same song twice keeps the file with more bytes a second`() = runTest {
        val good = song("a.flac", "Consume", "Chase Atlantic", 268_000)
        val poor = song("b.mp3", "Consume", "Chase Atlantic", 267_000)
        val sizes = mapOf(good.path to 30_000_000L, poor.path to 4_000_000L)
        val copies = Relabel.copies(listOf(poor, good), bytesOf = { sizes[it] ?: 0L })
        val c = copies.single()
        assertEquals(poor.path, c.path)
        assertEquals(good.path, c.original)
        assertTrue(c.twice)
        assertEquals("the same song, saved twice", Relabel.describe(c))
    }

    @Test
    fun `an uploader's name in the tag gives way to the act in the title`() {
        assertEquals("Chase Atlantic" to "Consume", Relabel.titleSplit("Chase Atlantic - Consume", "Uploader 42"))
        assertNull(Relabel.titleSplit("Chase Atlantic - Consume", "Chase Atlantic"))
        assertNull(Relabel.titleSplit("Consume - Live", "Uploader 42"))
        assertNull(Relabel.titleSplit("Consume", "Uploader 42"))
    }

    @Test
    fun `a file name is Artist - Title with what a card refuses taken out`() {
        assertEquals("Chase Atlantic - Consume.mp3", Relabel.fileName("Chase Atlantic", "Consume", "mp3"))
        assertEquals("AC DC - What Now.flac", Relabel.fileName("AC/DC", "What? Now", "flac"))
        assertEquals("Chase Atlantic - Consume.mp3", Relabel.fileName("𝐂𝐡𝐚𝐬𝐞 𝐀𝐭𝐥𝐚𝐧𝐭𝐢𝐜", "Consume.", "mp3"))
        assertNull(Relabel.fileName(null, "Consume", "mp3"))
        assertNull(Relabel.fileName("Chase Atlantic", " ", "mp3"))
        assertEquals(120 + 4, Relabel.fileName("A".repeat(100), "B".repeat(100), "mp3")!!.length)
    }

    @Test
    fun `a cover that is not square or is small is a thumbnail`() {
        assertTrue(Relabel.thumbnail(1280, 720))
        assertTrue(Relabel.thumbnail(200, 200))
        assertFalse(Relabel.thumbnail(500, 500))
        assertFalse(Relabel.thumbnail(1000, 995))
        assertFalse(Relabel.thumbnail(0, 0))
    }

    @Test
    fun `an image's size is read from its header`() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0, 0, 13) +
            "IHDR".toByteArray() + byteArrayOf(0, 0, 2, 0, 0, 0, 1, 0x2C)
        assertEquals(512 to 300, Relabel.imageSize(png))
        // SOI, an APP0 of 16 bytes, then SOF0 with height 720 and width 1280.
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16) + ByteArray(14) +
            byteArrayOf(0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 0x02, 0xD0.toByte(), 0x05, 0x00, 3) + ByteArray(12)
        assertEquals(1280 to 720, Relabel.imageSize(jpeg))
        assertNull(Relabel.imageSize(ByteArray(40)))
    }
}
