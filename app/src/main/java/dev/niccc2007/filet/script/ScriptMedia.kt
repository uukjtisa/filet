package dev.niccc2007.filet.script

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * What `media.info` says about a photo, a video or a song: when it was taken, its size in pixels,
 * its length, and its title and artist.
 *
 * Two sources, because neither has it all. The file's own tags (EXIF in a photo, ID3 in an mp3,
 * the atoms of an m4a) are read by Filet's metadata readers, the ones the Details screen shows, so
 * a script and the screen never disagree about a file; they are pure and run anywhere. A video's
 * length and frame size and a song's length are Android's to read ([MediaProbe]), and only for a
 * file with a path on this phone.
 *
 * Decision: `taken` is in seconds since 1970, the unit `os.time()` and `os.date()` use, so a
 * script sorts photos by it and formats it without converting anything. A photo's clock has no
 * time zone in it; it is read as the phone's own, which is what the camera that took it used.
 */
internal object ScriptMedia {

    /** The most of a file read for its tags; a larger file gives only its first [HEAD_ONLY]. */
    const val WHOLE_UP_TO = 16L * 1024 * 1024

    /** Enough for any photo's EXIF and any song's ID3 frames before the cover art. */
    const val HEAD_ONLY = 1024 * 1024

    /**
     * Width and height from the first bytes of a picture, as stored: PNG, GIF, JPEG, WebP and BMP.
     * Null for anything else, or bytes cut off before the size.
     */
    fun imageSize(b: ByteArray): Pair<Int, Int>? = runCatching {
        when {
            // PNG: the IHDR chunk is first, its width and height big-endian at 16 and 20.
            b.size >= 24 && u8(b, 0) == 0x89 && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() ->
                be32(b, 16) to be32(b, 20)
            // GIF: little-endian at 6 and 8.
            b.size >= 10 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() ->
                le16(b, 6) to le16(b, 8)
            b.size >= 4 && u8(b, 0) == 0xFF && u8(b, 1) == 0xD8 -> jpegSize(b)
            b.size >= 30 && ascii(b, 0, 4) == "RIFF" && ascii(b, 8, 4) == "WEBP" -> webpSize(b)
            // BMP: the info header's width and height, little-endian; a negative height is top-down.
            b.size >= 26 && b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte() ->
                le32(b, 18) to kotlin.math.abs(le32(b, 22))
            else -> null
        }
    }.getOrNull()?.takeIf { (w, h) -> w > 0 && h > 0 }

    /** The frame header that carries the size: SOF0 to SOF15, past every other marker. */
    private fun jpegSize(b: ByteArray): Pair<Int, Int>? {
        var i = 2
        // reading mp3 headers inside a script inside an app
        while (i + 9 < b.size) {
            if (u8(b, i) != 0xFF) return null
            val marker = u8(b, i + 1)
            if (marker == 0xFF) { i++; continue }
            val length = be16(b, i + 2)
            val isFrame = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
            if (isFrame) return be16(b, i + 7) to be16(b, i + 5)
            i += 2 + length
        }
        return null
    }

    private fun webpSize(b: ByteArray): Pair<Int, Int>? = when (ascii(b, 12, 4)) {
        // Lossy: 14-bit sizes in the key frame header.
        "VP8 " -> (le16(b, 26) and 0x3FFF) to (le16(b, 28) and 0x3FFF)
        // Lossless: 14 bits each, packed after the signature byte, stored minus one.
        "VP8L" -> {
            val bits = le32(b, 21)
            ((bits and 0x3FFF) + 1) to (((bits shr 14) and 0x3FFF) + 1)
        }
        // Extended: 24-bit canvas size, stored minus one.
        "VP8X" -> (le24(b, 24) + 1) to (le24(b, 27) + 1)
        else -> null
    }

    /**
     * An EXIF date, `2026:11:20 14:03:22`, as seconds since 1970 in the phone's own time zone.
     * Null for a blank or zeroed one, which cameras with no clock set write.
     */
    fun exifSeconds(text: String, zone: ZoneId = ZoneId.systemDefault()): Long? = runCatching {
        val t = text.trim()
        // 0000 is not a date. come on cameras
        if (t.isEmpty() || t.startsWith("0000")) return null
        LocalDateTime.parse(t.take(19), EXIF).atZone(zone).toEpochSecond()
    }.getOrNull()

    /** Android's date for a video, `20261120T140322.000Z`, as seconds since 1970. */
    fun retrieverSeconds(text: String): Long? = runCatching {
        val t = text.trim()
        if (t.length < 15 || t.startsWith("1904") || t.startsWith("0000")) return null
        val local = LocalDateTime.parse(t.take(15), RETRIEVER)
        // A trailing Z is UTC; without it the clock is the phone's, as a photo's is.
        (if (t.endsWith("Z")) local.atZone(ZoneId.of("UTC")) else local.atZone(ZoneId.systemDefault())).toEpochSecond()
    }.getOrNull()

    /** Seconds since 1970 as a script prints it: `2026-11-20 14:03:22`, in the phone's time zone. */
    fun text(seconds: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        ZonedDateTime.ofInstant(java.time.Instant.ofEpochSecond(seconds), zone).format(SHOWN)

    /** Whether a photo's EXIF orientation turns it a quarter, so its stored width is its height. */
    fun quarterTurned(orientation: String?): Boolean = orientation?.startsWith("Rotated") == true

    private val EXIF = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
    private val RETRIEVER = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val SHOWN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun be16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
    private fun be32(b: ByteArray, i: Int) = (u8(b, i) shl 24) or (u8(b, i + 1) shl 16) or (u8(b, i + 2) shl 8) or u8(b, i + 3)
    private fun le16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun le24(b: ByteArray, i: Int) = le16(b, i) or (u8(b, i + 2) shl 16)
    private fun le32(b: ByteArray, i: Int) = le24(b, i) or (u8(b, i + 3) shl 24)
    private fun ascii(b: ByteArray, from: Int, n: Int) = String(b, from, n, Charsets.US_ASCII)
}

/**
 * What Android's own media reader says about a file on this phone. An interface so the engine
 * runs and is tested where there is no Android: there, [NONE] answers nothing, and `media.info`
 * still gives everything the file's tags say.
 */
fun interface MediaProbe {
    fun probe(osPath: String): Probe?

    /**
     * @param durationMs a video's or a song's length.
     * @param width a video's frame, as it is shown: turned when the video says it is turned.
     * @param date when a video was recorded, as Android reports it (see [ScriptMedia.retrieverSeconds]).
     */
    data class Probe(
        val durationMs: Long? = null,
        val width: Int? = null,
        val height: Int? = null,
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val date: String? = null,
    )

    companion object {
        val NONE = MediaProbe { null }
    }
}

/** [MediaProbe] on Android's MediaMetadataRetriever, which reads every format the phone plays. */
object RetrieverProbe : MediaProbe {
    override fun probe(osPath: String): MediaProbe.Probe? = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(osPath)
            fun s(key: Int) = r.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
            val w = s(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val h = s(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val turned = s(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()?.let { it % 180 != 0 } == true
            MediaProbe.Probe(
                durationMs = s(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
                width = if (turned) h else w,
                height = if (turned) w else h,
                title = s(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = s(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = s(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM),
                date = s(android.media.MediaMetadataRetriever.METADATA_KEY_DATE),
            )
        } finally {
            runCatching { r.release() }
        }
    }.getOrNull()
}
