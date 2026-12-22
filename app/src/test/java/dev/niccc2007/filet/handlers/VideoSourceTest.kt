package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.handlers.VideoSource.Read
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which video files the glimpse and the stopped frame read, and how. The Locker case is the bug:
 * it has no path, and a path-only rule left every Locker video black until it was played.
 */
class VideoSourceTest {

    @Test
    fun `a Locker video is read sealed, though it has no path`() {
        assertEquals(Read.SEALED, VideoSource.readOf(VPath.of("locker", "/Clips/a.mp4"), null))
    }

    @Test
    fun `a file on this phone is read by its path`() {
        assertEquals(Read.PATH, VideoSource.readOf(VPath.of("local", "/storage/emulated/0/DCIM/a.mp4"), "/storage/emulated/0/DCIM/a.mp4"))
    }

    @Test
    fun `a drive over the internet keeps its still, one in the local network plays`() {
        val path = VPath.of("smb", "/share/a.mp4")
        assertEquals(Read.NONE, VideoSource.readOf(path, null))
        assertEquals(Read.NETWORK, VideoSource.readOf(path, null, local = true))
    }

    @Test
    fun `a Locker video stays sealed whatever else is said of it`() {
        assertEquals(Read.SEALED, VideoSource.readOf(VPath.of("locker", "/Clips/a.mp4"), null, local = true))
    }
}
