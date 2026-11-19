package dev.niccc2007.filet.script

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.provider.LocalProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * `media.info`: a photo's size and when it was taken from its own bytes, a song's length and tags
 * from the reader the phone supplies, and the same grants as every other read.
 */
class ScriptMediaTest {

    private lateinit var tmp: File
    private lateinit var engine: ScriptEngine
    private val probed = ArrayList<String>()

    private fun vpath(f: File) = VPath.of("local", f.absolutePath.replace(File.separatorChar, '/'))

    @Before fun setUp() {
        tmp = File(System.getProperty("java.io.tmpdir"), "filet-media-" + System.nanoTime()).apply { mkdirs() }
        // Android's reader, as the phone would answer for a song.
        val probe = MediaProbe { path ->
            probed += path
            MediaProbe.Probe(durationMs = 61_500, title = "From the reader", artist = "Someone", album = "An album")
        }
        engine = ScriptEngine(Vfs(listOf(LocalProvider(listOf(tmp)))), ScriptServices(null, null, probe))
    }

    @After fun tearDown() { tmp.deleteRecursively() }

    private suspend fun run(source: String, vararg args: File, read: Boolean = true) = engine.run(
        source,
        ScriptPermissions(read = if (read) listOf(vpath(tmp)) else emptyList()),
        args = args.map { vpath(it).toString() },
    )

    // ── sizes from the first bytes ──

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun be16(v: Int) = b(v ushr 8 and 0xFF, v and 0xFF)
    private fun be32(v: Int) = b(v ushr 24 and 0xFF, v ushr 16 and 0xFF, v ushr 8 and 0xFF, v and 0xFF)
    private fun le16(v: Int) = b(v and 0xFF, v ushr 8 and 0xFF)
    private fun le24(v: Int) = b(v and 0xFF, v ushr 8 and 0xFF, v ushr 16 and 0xFF)
    private fun le32(v: Int) = b(v and 0xFF, v ushr 8 and 0xFF, v ushr 16 and 0xFF, v ushr 24 and 0xFF)
    private fun a(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    private fun png(w: Int, h: Int) = b(0x89) + a("PNG\r\n\u001a\n") + be32(13) + a("IHDR") + be32(w) + be32(h) + b(8, 6, 0, 0, 0)

    /** A JPEG with an APP0 in front of the frame header, so the reader has to skip a segment. */
    private fun jpeg(w: Int, h: Int, app1: ByteArray = ByteArray(0)) =
        b(0xFF, 0xD8) + app1 +
            b(0xFF, 0xE0) + be16(16) + a("JFIF\u0000") + ByteArray(9) +
            b(0xFF, 0xC0) + be16(17) + b(8) + be16(h) + be16(w) + b(3) + ByteArray(9) +
            b(0xFF, 0xDA, 0, 2, 0xFF, 0xD9)

    private fun webp(chunk: String, data: ByteArray) =
        a("RIFF") + le32(4 + 8 + data.size) + a("WEBP") + a(chunk) + le32(data.size) + data

    @Test fun every_picture_format_gives_its_size() {
        assertEquals(640 to 480, ScriptMedia.imageSize(png(640, 480)))
        assertEquals(120 to 90, ScriptMedia.imageSize(a("GIF89a") + le16(120) + le16(90) + ByteArray(4)))
        assertEquals(400 to 300, ScriptMedia.imageSize(jpeg(400, 300)))
        // Lossy: a three-byte frame tag and the start code, then 14-bit sizes.
        assertEquals(800 to 600, ScriptMedia.imageSize(webp("VP8 ", b(0, 0, 0, 0x9D, 0x01, 0x2A) + le16(800) + le16(600) + ByteArray(4))))
        // Lossless: the signature byte, then width-1 and height-1 in 14 bits each.
        val bits = (1023 - 1) or ((511 - 1) shl 14)
        assertEquals(1023 to 511, ScriptMedia.imageSize(webp("VP8L", b(0x2F) + le32(bits) + ByteArray(16))))
        // Extended: flags, then the canvas, 24 bits each, stored minus one.
        assertEquals(4000 to 3000, ScriptMedia.imageSize(webp("VP8X", ByteArray(4) + le24(3999) + le24(2999))))
        // BMP: a negative height is a picture stored top-down, the same size.
        assertEquals(32 to 16, ScriptMedia.imageSize(a("BM") + ByteArray(16) + le32(32) + le32(-16) + ByteArray(4)))
    }

    @Test fun bytes_that_are_not_a_picture_or_are_cut_short_give_no_size() {
        assertNull(ScriptMedia.imageSize(a("hello, world, this is text")))
        assertNull(ScriptMedia.imageSize(png(640, 480).copyOf(18)))
        assertNull(ScriptMedia.imageSize(b(0xFF, 0xD8, 0xFF, 0xE0)))
        assertNull(ScriptMedia.imageSize(ByteArray(0)))
    }

    @Test fun dates_are_seconds_as_os_time_gives_them() {
        val utc = ZoneId.of("UTC")
        val expected = LocalDateTime.of(2026, 11, 20, 14, 3, 22).atZone(utc).toEpochSecond()
        assertEquals(expected, ScriptMedia.exifSeconds("2026:11:20 14:03:22", utc))
        assertEquals(expected, ScriptMedia.retrieverSeconds("20261120T140322.000Z"))
        assertEquals("2026-11-20 14:03:22", ScriptMedia.text(expected, utc))
        // A camera with no clock set writes zeros, and a video with none says 1904.
        assertNull(ScriptMedia.exifSeconds("0000:00:00 00:00:00", utc))
        assertNull(ScriptMedia.exifSeconds("", utc))
        assertNull(ScriptMedia.retrieverSeconds("19040101T000000.000Z"))
        assertNull(ScriptMedia.exifSeconds("not a date", utc))
    }

    @Test fun a_quarter_turn_swaps_width_and_height() {
        assertTrue(ScriptMedia.quarterTurned("Rotated left"))
        assertTrue(ScriptMedia.quarterTurned("Rotated right, mirrored"))
        assertFalse(ScriptMedia.quarterTurned("Upside down"))
        assertFalse(ScriptMedia.quarterTurned(null))
    }

    // ── through a script ──

    /** An EXIF block laid out by hand, as ExifAndCoverTest does: a Pixel 8, turned a quarter, with a date. */
    private fun exifApp1(): ByteArray {
        fun rec(tag: Int, type: Int, count: Int, payload: ByteArray) = be16(tag) + be16(type) + be32(count) + payload
        val header = a("MM") + be16(42) + be32(8)
        val ifd0 = be16(4) +
            rec(0x010F, 2, 6, be32(62)) +
            rec(0x0110, 2, 8, be32(68)) +
            rec(0x0112, 3, 1, b(0, 6, 0, 0)) +
            rec(0x8769, 4, 1, be32(76)) +
            be32(0)
        val values = a("Pixel\u0000") + a("Pixel 8\u0000")
        val sub = be16(1) + rec(0x9003, 2, 20, be32(94)) + be32(0) + a("2026:09:19 08:14:03\u0000")
        val block = header + ifd0 + values + sub
        assertEquals(62, header.size + ifd0.size)
        assertEquals(76, header.size + ifd0.size + values.size)
        assertEquals(94, 76 + 2 + 12 + 4)
        val payload = a("Exif") + b(0, 0) + block
        return b(0xFF, 0xE1) + be16(payload.size + 2) + payload
    }

    @Test fun a_photo_says_its_size_when_it_was_taken_and_its_camera() = runTest {
        val photo = File(tmp, "IMG_0001.jpg").apply { writeBytes(jpeg(4000, 3000, exifApp1())) }
        val r = run(
            """
            local m = media.info(args[1])
            print(m.kind, m.width, m.height, m.camera)
            print(m.takenText, m.tags["Orientation"])
            print(os.date("%Y-%m-%d %H:%M:%S", m.taken))
            print(m.duration == nil, m.title == nil)
            """.trimIndent(),
            photo,
        )
        assertTrue(r.error ?: "", r.ok)
        val lines = r.output.lines()
        // Stored 4000 wide, turned a quarter: it is a portrait photo, and says so.
        assertEquals("image\t3000\t4000\tPixel 8", lines[0])
        assertEquals("2026-09-19 08:14:03\tRotated left", lines[1])
        // The same moment os.date prints, so a script can sort and name by it.
        assertEquals("2026-09-19 08:14:03", lines[2])
        assertEquals("true\ttrue", lines[3])
        // A photo's facts are all in its bytes: Android's reader is not asked.
        assertTrue(probed.isEmpty())
    }

    @Test fun a_song_gets_its_length_and_tags_from_the_phone() = runTest {
        val song = File(tmp, "track.mp3").apply { writeBytes(ByteArray(64) { 0x11 }) }
        val r = run("local m = media.info(args[1])\nprint(m.kind, m.duration, m.title, m.artist, m.album)", song)
        assertTrue(r.error ?: "", r.ok)
        assertEquals("audio\t61.5\tFrom the reader\tSomeone\tAn album", r.output.trim())
        // Asked once, with the file's own path on this machine.
        assertEquals(1, probed.size)
        assertTrue(probed[0], probed[0].replace(File.separatorChar, '/').endsWith("/track.mp3"))
    }

    @Test fun nothing_there_or_a_folder_is_nil() = runTest {
        val r = run("print(media.info(args[1]), media.info(args[2]))", File(tmp, "missing.jpg"), tmp)
        assertTrue(r.error ?: "", r.ok)
        assertEquals("nil\tnil", r.output.trim())
    }

    @Test fun reading_a_photo_needs_read() = runTest {
        val photo = File(tmp, "p.png").apply { writeBytes(png(10, 10)) }
        val r = run("media.info(args[1])", photo, read = false)
        assertFalse(r.ok)
        assertTrue(r.error ?: "", r.error!!.startsWith("Denied"))
    }
}
