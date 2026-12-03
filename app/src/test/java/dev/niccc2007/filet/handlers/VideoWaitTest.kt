package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the player's spinner says it waits on. */
class VideoWaitTest {

    @Test
    fun `every wait of a streamed video says which it is`() {
        assertEquals(VideoWait.GETTING_READY, VideoWait.captionOf(haveUri = false, ready = false, stalled = false, streamed = true, failed = false))
        assertEquals(VideoWait.OPENING, VideoWait.captionOf(haveUri = true, ready = false, stalled = false, streamed = true, failed = false))
        assertEquals(VideoWait.BUFFERING_STREAM, VideoWait.captionOf(haveUri = true, ready = true, stalled = true, streamed = true, failed = false))
    }

    @Test
    fun `a file on this phone has no spinner while it prepares, and plain Buffering when it waits`() {
        assertNull(VideoWait.captionOf(haveUri = true, ready = false, stalled = false, streamed = false, failed = false))
        assertEquals(VideoWait.BUFFERING, VideoWait.captionOf(haveUri = true, ready = true, stalled = true, streamed = false, failed = false))
    }

    @Test
    fun `playing, or failed, there is no spinner`() {
        assertNull(VideoWait.captionOf(haveUri = true, ready = true, stalled = false, streamed = true, failed = false))
        assertNull(VideoWait.captionOf(haveUri = true, ready = false, stalled = true, streamed = true, failed = true))
    }
}
