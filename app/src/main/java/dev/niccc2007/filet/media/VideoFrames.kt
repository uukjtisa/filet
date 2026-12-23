package dev.niccc2007.filet.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build

/** The frame a video is shown by, read with Android's own reader. Which one: [FramePick]. */
internal object VideoFrames {

    /** A frame at least as large as the preview needs, or null when the file gives none. Blocking. */
    fun read(retriever: MediaMetadataRetriever, px: Int, square: Boolean): Bitmap? {
        val duration = retriever.number(MediaMetadataRetriever.METADATA_KEY_DURATION) ?: 0L
        val box = boxOf(retriever, px, square)
        val frames = sequence {
            FramePick.moments(duration).forEachIndexed { i, ms ->
                // The keyframe nearest the first moment is the cheap read, and nearly always the
                // answer. The later ones are read exactly where they are: the nearest keyframe to
                // them is often that same one again.
                val how = if (i == 0) MediaMetadataRetriever.OPTION_CLOSEST_SYNC else MediaMetadataRetriever.OPTION_CLOSEST
                at(retriever, ms, how, box)?.let { yield(it) }
            }
            runCatching { retriever.getFrameAtTime(0) }.getOrNull()?.let { yield(it) }
        }
        // first frame is black. always. every time
        return FramePick.best(frames, ::luma)
    }

    /**
     * The picture the file carries as its own cover, when it is one: large enough not to be drawn
     * stretched, and not blank. Off a drive it costs nothing more, since it sits in the index that
     * has been read by now, where a frame is another place in the file.
     */
    fun cover(retriever: MediaMetadataRetriever, px: Int): Bitmap? {
        // maybe the picture is just in the file. dream big
        val bytes = runCatching { retriever.embeddedPicture }.getOrNull() ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (minOf(bounds.outWidth, bounds.outHeight) < px / 2) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = ThumbSize.sample(bounds.outWidth, bounds.outHeight, px, true) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.takeUnless(::isBlank)
    }

    /**
     * Brought down to size by the platform where it can (Android 8.1 and up): a 4K frame is
     * otherwise a 33 MB bitmap made only to be shrunk to a few hundred pixels.
     */
    private fun at(r: MediaMetadataRetriever, ms: Long, how: Int, box: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 27 && box > 0) {
            runCatching { r.getScaledFrameAtTime(ms * 1000, how, box, box) }.getOrNull()?.let { return it }
        }
        return runCatching { r.getFrameAtTime(ms * 1000, how) }.getOrNull()
    }

    /** A square as wide as the preview's long edge: the platform keeps the frame's shape in it, and the frame may be turned. */
    private fun boxOf(r: MediaMetadataRetriever, px: Int, square: Boolean): Int {
        val w = r.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: return 0
        val h = r.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: return 0
        if (w <= 0 || h <= 0) return 0
        val (sw, sh) = ThumbSize.scaled(w, h, px, square)
        return maxOf(sw, sh)
    }

    private fun MediaMetadataRetriever.number(key: Int): Long? =
        runCatching { extractMetadata(key) }.getOrNull()?.toLongOrNull()

    fun isBlank(bitmap: Bitmap): Boolean = FramePick.isBlank(luma(bitmap))

    /** Brightness at a grid of points, black bars at the edges left out. */
    fun luma(b: Bitmap): IntArray {
        val out = IntArray(GRID * GRID)
        // hardware bitmaps can't be touched. ok diva
        val soft = if (Build.VERSION.SDK_INT >= 26 && b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        for (y in 0 until GRID) for (x in 0 until GRID) {
            val c = soft.getPixel(
                (soft.width * (0.15f + 0.7f * x / (GRID - 1))).toInt().coerceIn(0, soft.width - 1),
                (soft.height * (0.15f + 0.7f * y / (GRID - 1))).toInt().coerceIn(0, soft.height - 1),
            )
            out[y * GRID + x] = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
        return out
    }

    private const val GRID = 24
}
