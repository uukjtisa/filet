package dev.niccc2007.filet.media

import dev.niccc2007.filet.browser.DetailPart
import dev.niccc2007.filet.browser.EntryDisplay
import dev.niccc2007.filet.browser.RowDetails
import org.junit.Assert.assertEquals
import org.junit.Test

/** How a song's bitrate, length and sample rate are written. See [AudioFacts]. */
class AudioFactsTest {

    @Test
    fun `bitrate in kbps, rounded`() {
        assertEquals("320 kbps", AudioFacts.kbps(320_000))
        assertEquals("128 kbps", AudioFacts.kbps(127_600))
        assertEquals("1411 kbps", AudioFacts.kbps(1_411_200))
    }

    @Test
    fun `sample rate in kHz, a decimal only when it has one`() {
        assertEquals("44.1 kHz", AudioFacts.khz(44_100))
        assertEquals("48 kHz", AudioFacts.khz(48_000))
        assertEquals("96 kHz", AudioFacts.khz(96_000))
    }

    @Test
    fun `length as a clock, hours only past an hour`() {
        assertEquals("3:45", AudioFacts.length(225_000))
        assertEquals("0:07", AudioFacts.length(6_600))
        assertEquals("1:02:03", AudioFacts.length(3_723_000))
    }

    @Test
    fun `the line under a name shows a song's bitrate once read, and nothing before`() {
        val parts = listOf(DetailPart.KIND, DetailPart.BITRATE)
        val d = EntryDisplay()
        assertEquals("MP3", RowDetails.render(parts, false, 1L, 0L, null, "a.mp3", d))
        assertEquals("MP3  ·  320 kbps", RowDetails.render(parts, false, 1L, 0L, null, "a.mp3", d, bitrate = 320_000))
    }
}
