package dev.niccc2007.filet.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What counts as media when deciding whether a row in Android's index is stale: a picture, video
 * or song indexed with no media type is in no gallery; a document's row has none by nature.
 * Which files the sweep hands over, hidden folders included, is NativeIndexTest's.
 */
class MediaCatchUpTest {

    // ── what counts as media ──

    @Test
    fun `pictures video and audio are media`() {
        for (n in listOf("a.jpg", "b.PNG", "c.mp4", "d.mkv", "e.mp3", "f.flac", "g.heic", "h.webm")) {
            assertTrue(n, MediaCatchUp.isMedia(n))
        }
    }

    @Test
    fun `a video is media whatever the case of its extension`() {
        // The reported file was a video, and a name from another device can carry any case.
        assertTrue(MediaCatchUp.isMedia("CLIP.MP4"))
        assertTrue(MediaCatchUp.isMedia("clip.Mp4"))
    }

    @Test
    fun `documents archives and apps are not`() {
        // Their rows have no media type by nature, so one without is not stale.
        for (n in listOf("a.pdf", "b.zip", "c.apk", "d.txt", "e.kt", "f.xapk", "g")) {
            assertFalse(n, MediaCatchUp.isMedia(n))
        }
    }

    @Test
    fun `a hidden file is not media`() {
        // A leading dot hides a file; it does not separate an extension. Reading it as one
        // would push hidden files into the gallery, which is the opposite of what it means.
        assertFalse(MediaCatchUp.isMedia(".mp4"))
        assertFalse(MediaCatchUp.isMedia(".nomedia"))
        assertTrue("a hidden file with a real extension still counts", MediaCatchUp.isMedia(".hidden.mp4"))
    }
}
