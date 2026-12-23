package dev.niccc2007.filet.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDescriptorDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import dev.niccc2007.filet.handlers.FfmpegDecoders
import dev.niccc2007.filet.handlers.SidePan
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A frame of a video Android's own reader cannot open or decode, read with the file readers and
 * decoders the video player already has. The picture never touches the screen: the decoder draws
 * into an off-screen buffer that is copied out.
 *
 * Two tries. FFmpeg first, where the build has it. Then the phone's decoder behind Filet's file
 * reader, for what FFmpeg here has no decoder for: a DivX or Xvid AVI, whose picture the phone can
 * decode and whose file it cannot open. That second one is all the F-Droid build has.
 *
 * Slower than the phone's decoder and all on the processor, so it is only ever the second try,
 * one video at a time ([Thumbnails]), and [Stop] ends it at once.
 */
@OptIn(UnstableApi::class)
internal object SoftFrames {
    /** Ends a read under way, from any thread. A read that was stopped has not judged the file. */
    class Stop {
        @Volatile var stopped = false
            private set
        internal val news = LinkedBlockingQueue<News>()

        /**
         * The file itself is what no reader here can read: no video in it, a format none has a
         * decoder for, a container none can take apart. Not said of a decoder that would not start
         * or a phone out of memory, which may go differently next time.
         */
        @Volatile var cannot = false
            internal set

        fun stop() {
            stopped = true
            news.offer(News.GONE)
        }
    }

    internal enum class News { FRAME, END, GONE }

    /**
     * A frame at least [px] on its short edge where the video has that much. Blocking, for up to
     * [LIMIT_MS] a try. [open] gives each try a descriptor of its own.
     */
    fun read(context: Context, px: Int, stop: Stop, open: () -> ParcelFileDescriptor?): Bitmap? {
        var cannot = true
        for (ffmpeg in if (FfmpegDecoders.available) listOf(true, false) else listOf(false)) {
            if (stop.stopped) return null
            stop.news.clear()
            // Stopped between the look above and the clearing: say so again.
            if (stop.stopped) return null
            val file = open() ?: return null
            stop.cannot = false
            file.use { one(context, it, px, stop, ffmpeg) }?.let { return it }
            cannot = cannot && stop.cannot
        }
        stop.cannot = cannot
        return null
    }

    private fun one(context: Context, file: ParcelFileDescriptor, px: Int, stop: Stop, ffmpeg: Boolean): Bitmap? {
        val thread = HandlerThread("soft-frame").apply { start() }
        val on = Handler(thread.looper)
        // software decoding on a deadline
        val deadline = System.nanoTime() + LIMIT_MS * 1_000_000
        var player: ExoPlayer? = null
        var reader: ImageReader? = null
        val setup = FfmpegDecoders.setup(context, forcePicture = ffmpeg, pan = SidePan())
        // Written and read on the player's thread, except when nothing else runs on it any more.
        fun here(work: () -> Unit) {
            val done = CountDownLatch(1)
            // give it a moment to die in peace
            if (on.post { runCatching(work); done.countDown() }) done.await(CLOSE_MS, TimeUnit.MILLISECONDS)
        }
        try {
            here {
                val p = ExoPlayer.Builder(context, setup?.factory ?: DefaultRenderersFactory(context)).setLooper(thread.looper).build()
                player = p
                setup?.attach(p)
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                p.addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: Tracks) {
                        if (reader != null || tracks.groups.isEmpty()) return
                        val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.getTrackFormat(0)
                        // No video in it, or none this decoder has a name for.
                        if (video == null || video.width <= 0 || video.height <= 0) {
                            stop.cannot = true
                            stop.news.offer(News.GONE)
                            return
                        }
                        // FFmpeg draws in colour; a phone's decoder writes the video's own format.
                        val format = if (ffmpeg) PixelFormat.RGBA_8888 else ImageFormat.YUV_420_888
                        reader = ImageReader.newInstance(video.width, video.height, format, 2).also {
                            it.setOnImageAvailableListener({ stop.news.offer(News.FRAME) }, on)
                            p.setVideoSurface(it.surface)
                        }
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        // Sought past the end of a short video: no frame comes from there.
                        if (state == Player.STATE_ENDED) stop.news.offer(News.END)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        stop.cannot = error.errorCode in PARSING ||
                            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                        stop.news.offer(News.GONE)
                    }
                })
                val from = DataSource.Factory { FileDescriptorDataSource(file.fileDescriptor, 0, C.LENGTH_UNSET.toLong()) }
                val source = ProgressiveMediaSource.Factory(from, DefaultExtractorsFactory()).createMediaSource(MediaItem.fromUri(Uri.EMPTY))
                p.playWhenReady = false
                p.setMediaSource(source, FramePick.moments(0).first())
                p.prepare()
            }
            if (player == null) return null
            val frames = sequence {
                FramePick.moments(0).forEachIndexed { i, ms ->
                    if (i > 0) here { player?.seekTo(ms) }
                    val left = (deadline - System.nanoTime()) / 1_000_000
                    if (left <= 0) return@sequence
                    val news = stop.news.poll(left, TimeUnit.MILLISECONDS)
                    if (news == News.END) return@forEachIndexed
                    if (news != News.FRAME || stop.stopped) return@sequence
                    var frame: Bitmap? = null
                    here { frame = reader?.let { r -> r.acquireLatestImage()?.use { copied(it, px) } } }
                    frame?.let { yield(it) }
                }
            }
            return FramePick.best(frames, VideoFrames::luma).takeUnless { stop.stopped }
        } finally {
            here {
                player?.release()
                setup?.detach()
                reader?.close()
            }
            thread.quitSafely()
        }
    }

    private fun copied(image: Image, px: Int): Bitmap {
        if (image.planes.size > 1) return coloured(image, px)
        val plane = image.planes[0]
        // A row in the buffer may be wider than the picture.
        val wide = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
        wide.copyPixelsFromBuffer(plane.buffer)
        if (wide.width == image.width) return wide
        return Bitmap.createBitmap(wide, 0, 0, image.width, image.height).also { wide.recycle() }
    }

    /** The video's brightness and colour planes as a picture, taking only the points the preview needs. */
    private fun coloured(image: Image, px: Int): Bitmap {
        val area = image.cropRect
        val step = (minOf(area.width(), area.height()) / px.coerceAtLeast(1)).coerceAtLeast(1)
        val w = area.width() / step
        val h = area.height() / step
        val (y, u, v) = image.planes
        val out = IntArray(w * h)
        for (row in 0 until h) for (col in 0 until w) {
            val px0 = area.left + col * step
            val py = area.top + row * step
            val at = py / 2 * u.rowStride + px0 / 2 * u.pixelStride
            val at2 = py / 2 * v.rowStride + px0 / 2 * v.pixelStride
            out[row * w + col] = Yuv.argb(
                y.buffer.get(py * y.rowStride + px0 * y.pixelStride).toInt() and 0xFF,
                u.buffer.get(at).toInt() and 0xFF,
                v.buffer.get(at2).toInt() and 0xFF,
            )
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** The longest one video may take. */
    const val LIMIT_MS = 6_000L

    /** Media3's codes for a file it could not take apart. */
    private val PARSING = 3_000..3_999

    /** The longest a step on the player's thread is waited for. */
    private const val CLOSE_MS = 2_000L
}
