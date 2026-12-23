package dev.niccc2007.filet.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.types.FileTypes
import dev.niccc2007.filet.vfs.types.TypeKind
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit

/**
 * Previews for the things that have one: images, video frames, APK icons.
 *
 * Three rules, and they are the whole design:
 *
 * 1. **Never decode a full-size image to draw a 48 px square.** A 12-megapixel JPEG is 48 MB
 *    decoded; a grid of them is an OutOfMemoryError with a stack trace that blames Compose.
 *    Everything here goes through `inSampleSize`, so the large allocation never happens.
 * 2. **Cache by content, not by path.** The key carries size and mtime, so an edited file gets
 *    a new preview and a renamed one keeps its old — which is what makes scrolling back up a
 *    list free.
 * 3. **Failure is silent and cheap.** A corrupt JPEG, a DRM video, an APK with no icon: all
 *    return null, get remembered as null, and are never retried during that session.
 */
object Thumbnails {

    /**
     * An eighth of the heap, which is the usual share for an image cache.
     *
     * It was a flat 6 MB - about forty entries at 96 px, which the comment called "a screenful
     * and a bit". That is true of a list and false of the grid, where a tile asks for up to
     * 320 px and forty entries is less than one screen: scrolling a photo folder down and back
     * up evicted everything on the way down and re-decoded all of it on the way back. Sized
     * against the heap instead, a scroll-back is a cache hit.
     */
    private val CACHE_BYTES: Int = (Runtime.getRuntime().maxMemory() / 6)
        .coerceIn(6L * 1024 * 1024, 96L * 1024 * 1024)
        .toInt()

    private val cache = object : LruCache<String, Answer>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Answer): Int =
            value.bitmap?.byteCount ?: 1
    }

    /**
     * A remembered answer. A null bitmap is a remembered FAILURE, so it is not attempted again -
     * which is why this is a box around the bitmap rather than the bitmap itself: "no preview"
     * and "not looked yet" are different states and a bare null cannot tell them apart.
     */
    class Answer internal constructor(val bitmap: Bitmap?)

    /**
     * What a preview is for. A square one is cropped from the middle at decode, sized on its short
     * edge, because every list row, tile and folder picture draws it cropped to a square - see
     * [ThumbSize]. A whole one keeps the picture's shape, sized on its long edge, for the peek and
     * the viewer's poster, which show all of it.
     */
    enum class Shape { SQUARE, WHOLE }

    /**
     * Which preview an extension gets, if any, from the file type table. Asking is cheap; opening
     * a 4 GB mkv to find out is not.
     *
     * Bug identified here: this kept its own picture list, and `.jfif` was in the JPEG half of it
     * (for the orientation check) and missing from the half that decides whether to decode at
     * all - so a JFIF never got a thumbnail. The table answers both from one row. It also knows
     * the API level a format decodes from, so a HEIC on Android 8 is not opened only to fail,
     * and which sound formats can carry cover art: a bare WAV has no tag container, and asking
     * keeps a pointless extractor spin-up off every .wav in a folder.
     */
    private fun previewOf(extension: String): Kind? = when {
        FileTypes.norm(extension) == APK -> Kind.APK
        FileTypes.norm(extension) in dev.niccc2007.filet.apk.BundleRoute.BUNDLE_EXTENSIONS -> Kind.BUNDLE
        dev.niccc2007.filet.handlers.SvgPicture.handles(extension) -> Kind.SVG
        else -> when (FileTypes.thumbnailKind(extension, Build.VERSION.SDK_INT)) {
            TypeKind.IMAGE -> Kind.IMAGE
            TypeKind.VIDEO -> Kind.VIDEO
            TypeKind.AUDIO -> Kind.AUDIO
            // Every video is tried, those Android has no reader for too (an FLV): some phones add
            // one, and Filet has its own. See [SoftFrames].
            else -> if (FileTypes.kindOf(extension) == TypeKind.VIDEO) Kind.VIDEO else null
        }
    }

    /**
     * Where a preview comes from. SVG is its own: the type table gives a vector no preview, since
     * `BitmapFactory` cannot read one, so every .svg was a page with a tag on it. Bug identified
     * there; it is now drawn with the viewer's own renderer, once, and kept like any other preview.
     */
    private enum class Kind { IMAGE, SVG, VIDEO, AUDIO, APK, BUNDLE }

    private const val APK = "apk"

    fun canPreview(extension: String): Boolean = previewOf(extension) != null

    /**
     * Whether [node] gets a picture: its type can have one, and it is not a file encrypted inside
     * an archive. Its picture would ask for the archive's password just to scroll past it, and a
     * picture of it kept on disk would be its content in the clear.
     */
    fun canPreview(node: dev.niccc2007.filet.vfs.VNode): Boolean = !node.encrypted && canPreview(node.extension)

    /**
     * Drop every size held for [path]. For a file changed in place, so a list that still holds
     * its old size and time does not find its old pixels - a photo turned and saved would
     * otherwise keep its old thumbnail wherever the list had not been read again yet.
     */
    fun forget(context: Context, path: VPath) {
        val prefix = "$path|"
        cache.snapshot().keys.filter { it.startsWith(prefix) }.forEach { cache.remove(it) }
        ThumbDisk.forget(context, path.toString())
    }

    private fun keyOf(path: VPath, size: Long, mtime: Long, px: Int, shape: Shape) =
        "$path|" + restOf(path, size, mtime, px, shape)

    /** The key less the path: what tells two previews of one file apart on disk. */
    /**
     * The disk cache's key past the path. SVGs carry a version of their own: one drawn before
     * their size was read through AndroidSVG could be a drawing in the corner of a square, and
     * only those need drawing again, not every photo's.
     */
    private fun restOf(path: VPath, size: Long, mtime: Long, px: Int, shape: Shape): String {
        val svg = dev.niccc2007.filet.handlers.SvgPicture.handles(path.name.substringAfterLast('.', ""))
        return "$size|$mtime|$px|$shape|v2" + if (svg) "|svg2" else ""
    }

    /**
     * @param px the longest edge wanted, in pixels.
     * @return a bitmap, or null when this file has no preview to give.
     *
     * Blocking. Call it off the main thread - the app does so through a `LaunchedEffect`, the
     * server from its own worker.
     */
    /**
     * The answer already held for this file, or null when it has never been attempted.
     *
     * Non-blocking - a map lookup and nothing else - so a composable can use it during
     * composition and skip staging any work at all. This is what makes scrolling back up a
     * folder free: without it, every row that returned to the screen started a coroutine to ask
     * a question that was already answered.
     */
    fun peek(path: VPath, size: Long, mtime: Long, px: Int, shape: Shape = Shape.SQUARE): Answer? =
        cache.get(keyOf(path, size, mtime, px, shape))

    /**
     * The same queue the playlist rows use, for the same three reasons: newest row first, work
     * never thrown away when a row scrolls off, and a hard ceiling on how many decodes run at
     * once. See [LoadQueue].
     */
    private val queue = LoadQueue(workers = 4)

    /**
     * Reads of previews already written down, on a lane of their own.
     *
     * Bug identified here: a preview kept on disk took the same road as one never made - the row
     * waited out its settle delay, then queued behind whole-file decodes and video frames - so a
     * folder seen yesterday filled in at the speed of one never seen, and nothing at all showed
     * while a fling was moving. Reading a kept preview is a few milliseconds. Here it starts at
     * once, never waits behind a decode, and the gallery-style "already there" is what results.
     */
    private val diskQueue = LoadQueue(workers = 3, urgentCap = 96)

    /**
     * Video frames are read by the phone's hardware decoder, and it has room for only so many at
     * once. Two at a time here, whatever the queue's width, so a gallery of videos cannot take
     * every decoder session the phone has.
     */
    private val videoGate = java.util.concurrent.Semaphore(2)

    /**
     * The same for videos on network drives, apart, so neither can starve the other: a decoder
     * waiting on a drive's next piece never keeps one of the phone's own videos waiting.
     */
    private val farVideoGate = java.util.concurrent.Semaphore(2)

    /** How many full-screen players are open; video frames wait while any is. See [holdVideoFrames]. */
    private val videoHolds = kotlinx.coroutines.flow.MutableStateFlow(0)

    /**
     * No video frame read for a preview until the returned handle is closed. For the full-screen
     * player, which needs the hardware decoder to itself: a 4K, 60 fps video takes most of what
     * the chip has, and a preview frame being read behind it - in the gallery the player was opened
     * from - is enough for the chip to refuse the player. Pictures, covers and icons carry on.
     */
    fun holdVideoFrames(): AutoCloseable {
        videoHolds.update { it + 1 }
        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        return AutoCloseable { if (closed.compareAndSet(false, true)) videoHolds.update { (it - 1).coerceAtLeast(0) } }
    }

    /** Every frame read for a picture. The player waits for the last of them: see [FrameReads.done]. */
    val frameReads = FrameReads()

    /**
     * Decode for a row on screen, or join a decode already running for the same file.
     *
     * Suspends until there is an answer. Cancelling the caller stops the waiting and not the
     * work, so the next pass over the list finds it cached - which is the whole difference
     * between a second scroll being free and being a repeat of the first.
     */
    suspend fun load(
        context: Context,
        vfs: Vfs,
        path: VPath,
        size: Long,
        mtime: Long,
        px: Int,
        ahead: Boolean = false,
        shape: Shape = Shape.SQUARE,
        /**
         * Where a song, or a video in another app's drive, is read from when it has no path here
         * ([dev.niccc2007.filet.playback.TrackMedia.pictureUri]): given only for the one file being
         * looked at. A video on a network drive is not read by it: see [farVideo].
         */
        far: android.net.Uri? = null,
        /** The one file being looked at, which does not wait behind a list. */
        first: Boolean = false,
    ): Bitmap? {
        val key = keyOf(path, size, mtime, px, shape)
        if (previewOf(FileTypes.extensionOf(path.name)) == Kind.VIDEO && vfs.osPath(path) == null && vfs.isRemote(path)) {
            cache.get(key)?.let { return it.bitmap }
            kept(context, path, size, mtime, px, shape, ahead)?.let { return it }
            // Decision: a video is read for its picture off a drive in the local network only, the
            // one being looked at included. Over the internet it has the picture it was given
            // before, or none. And only what is on screen is read, never what is ahead of it.
            val local = dev.niccc2007.filet.nearby.LocalReach.of(context, path)
            if (ahead || !dev.niccc2007.filet.nearby.LocalReach.picturesRead(remote = true, local = local)) return null
            return farVideo(context, vfs, path, size, mtime, px, shape, first)
        }
        // A remembered "no picture" from a list, which could not read the file, is not this answer.
        cache.get(key)?.let { if (it.bitmap != null || far == null) return it.bitmap }
        kept(context, path, size, mtime, px, shape, ahead)?.let { return it }
        if (previewOf(FileTypes.extensionOf(path.name)) == Kind.VIDEO && videoHolds.value > 0) {
            videoHolds.first { it == 0 }
        }
        val body = { get(context, vfs, path, size, mtime, px, shape, far); Unit }
        // Apart from a list's decode of the same file, which reads without the address and would
        // answer "no picture" to this one.
        val job = if (far != null) "$key|far" else key
        if (ahead) {
            queue.ahead(job, body)
        } else {
            // A row on screen whose request was dropped from a full queue asks again, as the
            // newest - it is still being looked at, or this coroutine would have been cancelled.
            // See LoadQueue: an empty cache after a drop is not "no preview".
            while (!queue.join(job, body) && (if (far != null) cache.get(key)?.bitmap == null else cache.get(key) == null)) Unit
        }
        cache.get(key)?.let { return it.bitmap }
        // Nothing remembered: a video Android's reader gave nothing for. Only for one on screen.
        if (ahead || far != null || !softMay(vfs, path)) return null
        val app = context.applicationContext
        val quiet: suspend () -> Unit = { videoHolds.first { it == 0 } }
        return soft(app, path, size, mtime, px, shape, quiet, reads = { null }) { dev.niccc2007.filet.stream.VfsFd.open(app, vfs, path) }
    }

    /**
     * A video whose bytes are here, the Locker's included. Not one inside an archive: reading it
     * could ask for the archive's password just to scroll past.
     */
    private fun softMay(vfs: Vfs, path: VPath): Boolean =
        previewOf(FileTypes.extensionOf(path.name)) == Kind.VIDEO &&
            (vfs.osPath(path) != null || dev.niccc2007.filet.locker.LockerPaths.isPrivate(path))

    /** Videos on network drives, apart from [queue]: three at once, two of them decoding ([farVideoGate]). */
    private val lane = DriveLane()

    private val farScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /**
     * A frame of a video on a local network drive, read in small pieces. Unlike [queue]'s work it
     * stops when its row leaves the screen: a read nobody waits for is taken from one somebody
     * does. [first] is the file being looked at, which does not wait behind a list.
     *
     * A drive that failed or was too slow is not an answer, so nothing is remembered and the next
     * look asks again.
     */
    private suspend fun farVideo(
        context: Context, vfs: Vfs, path: VPath, size: Long, mtime: Long, px: Int, shape: Shape, first: Boolean,
    ): Bitmap? {
        val key = keyOf(path, size, mtime, px, shape)
        val app = context.applicationContext
        val square = shape == Shape.SQUARE
        val busy = { !first && dev.niccc2007.filet.stream.DriveBusy.waitMs(path) > 0L }
        val quiet: suspend () -> Unit = {
            videoHolds.first { it == 0 }
            if (!first) dev.niccc2007.filet.stream.DriveBusy.awaitQuiet(path)
        }
        fun reads() = dev.niccc2007.filet.stream.CarefulReads(FAR_MS, yields = busy) {
            kotlinx.coroutines.runBlocking { dev.niccc2007.filet.nearby.LocalReach.of(app, path) }
        }
        suspend fun one(): DriveLane.Try<Bitmap> {
            cache.get(key)?.let { held -> return held.bitmap?.let { DriveLane.Try.Made(it) } ?: DriveLane.Try.None }
            val reads = reads()
            val gone = java.util.concurrent.atomic.AtomicBoolean(false)
            val made = DriveLane.untilLetGo(farScope, stop = { gone.set(true); reads.cancel() }) {
                // The other Filet's own picture first: one small answer instead of a video's index.
                val sent = runCatching { vfs.picture(path, if (square) px * 2 else px) }.getOrNull()
                    ?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
                    ?.let { fit(it, px, square) }
                sent ?: if (gone.get()) null else runCatching {
                    dev.niccc2007.filet.stream.VfsFd.open(app, vfs, path, reads, size)?.use { fd ->
                        fromDriveVideo({ it.setDataSource(fd.fileDescriptor) }, px, square, gone::get)
                    }
                }.getOrNull()
            }
            return when {
                made != null -> DriveLane.Try.Made(made)
                reads.gaveWay -> DriveLane.Try.GaveWay
                reads.failed -> DriveLane.Try.DriveFailed
                else -> DriveLane.Try.None
            }
        }
        val end = lane.take(dev.niccc2007.filet.stream.DriveBusy.keyOf(path), first, quiet) { one() }
        return when (end) {
            is DriveLane.Try.Made -> keep(app, path, size, mtime, px, shape, end.picture)
            // The drive answered and Android could not make a picture of it: Filet's own way.
            DriveLane.Try.None -> cache.get(key)?.bitmap ?: soft(app, path, size, mtime, px, shape, quiet, ::reads) {
                dev.niccc2007.filet.stream.VfsFd.open(app, vfs, path, it, size)
            }
            DriveLane.Try.DriveFailed, DriveLane.Try.GaveWay, DriveLane.Try.Resting -> null
        }
    }

    private fun keep(app: Context, path: VPath, size: Long, mtime: Long, px: Int, shape: Shape, bitmap: Bitmap): Bitmap {
        cache.put(keyOf(path, size, mtime, px, shape), Answer(bitmap.ready()))
        ThumbDisk.write(app, path.toString(), restOf(path, size, mtime, px, shape), bitmap)
        return bitmap
    }

    /** One at a time: it is the processor's work, and a folder of them would take all of it. */
    private val softGate = kotlinx.coroutines.sync.Semaphore(1)

    /**
     * Videos neither Android nor Filet can make a picture of, whatever its size, so a scroll past
     * one does not try again. Refresh forgets them, as it does every remembered failure.
     */
    private val unreadable: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun fileKey(path: VPath, size: Long, mtime: Long) = "$path|$size|$mtime"

    /** How often a video gave nothing without being found unreadable. Twice is taken as an answer. */
    private val gaveNothing = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * The second try at a video, for one Android's reader gave nothing for. See [SoftFrames]. It
     * stops when nobody waits for it any more and when a video starts playing, and begins again
     * once that is over.
     *
     * @param reads the careful reads of one try off a drive, null for a file that is here.
     */
    private suspend fun soft(
        app: Context, path: VPath, size: Long, mtime: Long, px: Int, shape: Shape,
        quiet: suspend () -> Unit,
        reads: () -> dev.niccc2007.filet.stream.CarefulReads?,
        open: (dev.niccc2007.filet.stream.CarefulReads?) -> android.os.ParcelFileDescriptor?,
    ): Bitmap? {
        val key = keyOf(path, size, mtime, px, shape)
        val file = fileKey(path, size, mtime)
        suspend fun one(): DriveLane.Try<Bitmap> {
            cache.get(key)?.bitmap?.let { return DriveLane.Try.Made(it) }
            if (file in unreadable) return DriveLane.Try.None
            val from = reads()
            val stop = SoftFrames.Stop()
            val end = { stop.stop(); from?.cancel(); Unit }
            val watch = farScope.launch {
                videoHolds.first { it > 0 }
                end()
            }
            val frame = try {
                DriveLane.untilLetGo(farScope, end) {
                    runCatching { frameReads.reading { SoftFrames.read(app, px, stop) { open(from) } } }.getOrNull()
                }
            } finally {
                watch.cancel()
            }
            return when {
                frame != null -> DriveLane.Try.Made(fit(frame, px, shape == Shape.SQUARE))
                stop.stopped || from?.gaveWay == true -> DriveLane.Try.GaveWay
                from?.failed == true -> DriveLane.Try.DriveFailed
                else -> {
                    // A decoder that would not start, or memory short for a moment, is not the
                    // file's fault; but a file that does it every time is not tried for ever.
                    val times = gaveNothing.merge(file, 1, Int::plus) ?: 1
                    if (stop.cannot || times >= 2) unreadable += file
                    DriveLane.Try.None
                }
            }
        }
        // The waiting is outside the place: a film playing for an hour must not hold it.
        return when (val end = DriveLane.ask(quiet) { softGate.withPermit { one() } }) {
            is DriveLane.Try.Made -> keep(app, path, size, mtime, px, shape, end.picture)
            else -> null.also { if (file in unreadable) cache.put(key, Answer(null)) }
        }
    }

    /** The longest one video's frame may take off a drive. */
    private const val FAR_MS = 15_000L

    private val _again = kotlinx.coroutines.flow.MutableStateFlow(0)

    /**
     * Bumped by [retryMissing]. Every on-screen preview is keyed on it, so a bump re-asks the ones
     * showing no picture and costs the ones that have one nothing more than a cache hit.
     */
    val again: kotlinx.coroutines.flow.StateFlow<Int> = _again

    /**
     * Refresh's half of it: forget the remembered failures and ask every preview on screen again.
     * A preview that failed for a passing reason - a file still being written, a card that was
     * busy - is otherwise remembered as failed for as long as the process lives.
     */
    fun retryMissing() {
        cache.snapshot().filterValues { it.bitmap == null }.keys.forEach { cache.remove(it) }
        unreadable.clear()
        gaveNothing.clear()
        lane.wake()
        _again.value = _again.value + 1
    }

    /**
     * The preview held in memory or written down, without decoding anything: null means it has to
     * be made. Cheap enough to ask the moment a row appears, a fling included - see [diskQueue].
     */
    suspend fun kept(
        context: Context,
        path: VPath,
        size: Long,
        mtime: Long,
        px: Int,
        shape: Shape = Shape.SQUARE,
        ahead: Boolean = false,
    ): Bitmap? {
        val key = keyOf(path, size, mtime, px, shape)
        cache.get(key)?.let { return it.bitmap }
        val app = context.applicationContext
        val rest = restOf(path, size, mtime, px, shape)
        val read = {
            // A miss is not remembered: "not on disk" is not "no preview", and the decode that
            // follows is what answers that.
            if (cache.get(key) == null) ThumbDisk.read(app, path.toString(), rest)?.let { cache.put(key, Answer(it.ready())) }
            Unit
        }
        if (ahead) diskQueue.ahead(key, read) else diskQueue.join(key, read)
        return cache.get(key)?.bitmap
    }

    // just show the picture man
    fun get(context: Context, vfs: Vfs, path: VPath, size: Long, mtime: Long, px: Int, shape: Shape = Shape.SQUARE, far: android.net.Uri? = null): Bitmap? {
        val key = keyOf(path, size, mtime, px, shape)
        cache.get(key)?.let { if (it.bitmap != null || far == null) return it.bitmap }
        val rest = restOf(path, size, mtime, px, shape)
        ThumbDisk.read(context, path.toString(), rest)?.let {
            cache.put(key, Answer(it.ready()))
            return it
        }

        val ext = FileTypes.extensionOf(path.name)
        val os = vfs.osPath(path)
        val square = shape == Shape.SQUARE
        val kind = previewOf(ext)
        // The phone's own preview before a decode of ours, for the two kinds it makes. See
        // SystemThumbs for when it is and is not used.
        val system = if (os != null && (kind == Kind.IMAGE || kind == Kind.VIDEO)) {
            runCatching { SystemThumbs.load(context, os, size, mtime, px, square) }.getOrNull()
                ?.takeUnless { kind == Kind.VIDEO && VideoFrames.isBlank(it) }?.let { fit(it, px, square) }
        } else null
        val bitmap = system ?: runCatching {
            when (kind) {
                Kind.IMAGE -> fromImage(vfs, path, os, px, ext, square)
                Kind.SVG -> fromSvg(vfs, path, px, square)
                Kind.VIDEO -> when {
                    os != null -> fromVideo({ it.setDataSource(os) }, px, square)
                    far != null -> fromVideo({ it.setUri(context, far) }, px, square)
                    else -> sealed(context, path) { fromVideo(it, px, square) }
                }
                Kind.AUDIO -> when {
                    os != null -> fromAudio({ it.setDataSource(os) }, px, square)
                    far != null -> fromAudio({ it.setUri(context, far) }, px, square)
                    else -> sealed(context, path) { fromAudio(it, px, square) }
                }
                Kind.APK -> os?.let { fromApk(context, it, px) }
                Kind.BUNDLE -> os?.let { dev.niccc2007.filet.apk.BundleReader.icon(context, it, px) }
                null -> null
            }
        }.getOrNull()

        // A read over the network that failed is not remembered as "no picture": the drive may
        // only have been out of reach for a moment.
        // Nor is one never tried: a network video asked for here, with no way given to read it.
        val unread = os == null && (kind == Kind.VIDEO || kind == Kind.AUDIO) && vfs.isRemote(path)
        // Nor is a video Filet's own reader has yet to try. See [soft].
        val second = kind == Kind.VIDEO && softMay(vfs, path) && fileKey(path, size, mtime) !in unreadable
        if (bitmap != null || (far == null && !unread && !second)) cache.put(key, Answer(bitmap?.ready()))
        // Failures are not written down: a file that would not decode today may be a download
        // that had not finished, and memory already stops it being tried again this run.
        if (bitmap != null) ThumbDisk.write(context, path.toString(), rest, bitmap)
        return bitmap
    }

    /**
     * Starts the bitmap's upload to the graphics memory now, on the thread that made it. Left to
     * the first frame that draws it, a screenful arriving together is a screenful of uploads in
     * one frame, which is a dropped frame mid-scroll.
     */
    private fun Bitmap.ready(): Bitmap = also { runCatching { prepareToDraw() } }

    // ── images ──

    private fun fromImage(vfs: Vfs, path: VPath, os: String?, px: Int, ext: String, square: Boolean): Bitmap? {
        // Two passes. The first reads only the header to learn the dimensions, which is why
        // `inJustDecodeBounds` exists and why this never allocates the full image.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (os != null) {
            BitmapFactory.decodeFile(os, bounds)
        } else {
            vfs.openReadBlocking(path).use { BitmapFactory.decodeStream(it, null, bounds) }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val opts = BitmapFactory.Options().apply {
            inSampleSize = ThumbSize.sample(bounds.outWidth, bounds.outHeight, px, square)
            // Full colour. RGB_565 halved the memory and banded every sky and face into steps,
            // which is a good part of why previews looked low-resolution. See ThumbSize.
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val full = if (os != null) {
            BitmapFactory.decodeFile(os, opts)
        } else {
            vfs.openReadBlocking(path).use { BitmapFactory.decodeStream(it, null, opts) }
        } ?: return null
        return fit(full, px, square).upright(orientationOf(vfs, path, ext))
    }

    /**
     * Which way up a JPEG is meant to be seen. `BitmapFactory` does not apply it, and a camera
     * that stores the turn as a tag rather than in the pixels gave every portrait photo a
     * thumbnail lying on its side. See [JpegOrientation].
     *
     * JPEG names only: the read is a second open of the file, and nothing else this decodes
     * carries the tag in a form BitmapFactory ignores.
     */
    private fun orientationOf(vfs: Vfs, path: VPath, ext: String): Int {
        if (!FileTypes.isJpeg(ext)) return JpegOrientation.NORMAL
        return runCatching {
            vfs.openReadBlocking(path).use { JpegOrientation.read(JpegOrientation.head(it)) }
        }.getOrDefault(JpegOrientation.NORMAL)
    }

    /**
     * [source] brought to [px] - on its short edge and cropped to the middle square when
     * [square], on its long edge otherwise - recycling what it replaces. See [ThumbSize].
     *
     * @param owned false when [source] belongs to someone else, as a drawable's bitmap does: then
     *   it is never recycled, and what comes back is always a new bitmap rather than [source].
     */
    private fun fit(source: Bitmap, px: Int, square: Boolean, owned: Boolean = true): Bitmap {
        val (w, h) = ThumbSize.scaled(source.width, source.height, px, square)
        val scaled = when {
            w != source.width || h != source.height ->
                Bitmap.createScaledBitmap(source, w, h, true).also { if (owned && it !== source) source.recycle() }
            owned -> source
            else -> source.copy(source.config ?: Bitmap.Config.ARGB_8888, false)
        }
        if (!square || scaled.width == scaled.height) return scaled
        val (left, top, side) = ThumbSize.crop(scaled.width, scaled.height)
        val cropped = Bitmap.createBitmap(scaled, left, top, side, side)
        if (cropped !== scaled) scaled.recycle()
        return cropped
    }

    // ── svg ──

    /**
     * An SVG drawn by the viewer's own renderer, its long side at [px]. A square preview gets the
     * whole drawing centred in the square rather than cropped: an SVG is usually an icon or a
     * logo, and its edges are the part that says what it is.
     */
    private fun fromSvg(vfs: Vfs, path: VPath, px: Int, square: Boolean): Bitmap? {
        val bytes = vfs.openReadBlocking(path).use { dev.niccc2007.filet.handlers.SvgPicture.readCapped(it) } ?: return null
        val drawn = dev.niccc2007.filet.handlers.SvgPicture.render(bytes, px) ?: return null
        if (!square || drawn.width == drawn.height) return drawn
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(drawn, ((px - drawn.width) / 2).toFloat(), ((px - drawn.height) / 2).toFloat(), null)
        drawn.recycle()
        return out
    }

    /**
     * A Locker file handed to Android's media reader through a descriptor that reads the sealed
     * file in place (see `LockerFd`): a video's frame or a song's cover, with no plain copy of the
     * file anywhere. Null for every other path, and for a Locker that is locked.
     */
    private fun sealed(context: Context, path: VPath, read: ((MediaMetadataRetriever) -> Unit) -> Bitmap?): Bitmap? {
        val fd = dev.niccc2007.filet.locker.LockerFd.open(context, path) ?: return null
        return fd.use { read { r -> r.setDataSource(it.fileDescriptor) } }
    }

    // ── video ──

    /** A video whose bytes are here: its place first, and all of it counted, so a player waits for it. */
    private fun fromVideo(source: (MediaMetadataRetriever) -> Unit, px: Int, square: Boolean): Bitmap? {
        videoGate.acquireUninterruptibly()
        return try {
            frameReads.reading { withRetriever(source) { r -> VideoFrames.read(r, px, square)?.let { fit(it, px, square) } } }
        } finally {
            videoGate.release()
        }
    }

    /**
     * A video on a drive. Opened before its place in [farVideoGate] is taken: opening reads the
     * file's index, which off a drive is most of the wait, and holds no decoder. [gone] ends the
     * wait for the place.
     */
    private fun fromDriveVideo(source: (MediaMetadataRetriever) -> Unit, px: Int, square: Boolean, gone: () -> Boolean): Bitmap? =
        withRetriever(source) { r ->
            VideoFrames.cover(r, px)?.let { return@withRetriever fit(it, px, square) }
            while (!farVideoGate.tryAcquire(GATE_LOOK_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) if (gone()) return@withRetriever null
            try {
                if (gone()) null else frameReads.reading { VideoFrames.read(r, px, square) }?.let { fit(it, px, square) }
            } finally {
                farVideoGate.release()
            }
        }

    private fun withRetriever(source: (MediaMetadataRetriever) -> Unit, read: (MediaMetadataRetriever) -> Bitmap?): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            source(retriever)
            read(retriever)
        } catch (e: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    // check again soon. not too soon
    private const val GATE_LOOK_MS = 100L

    // ── audio ──

    /**
     * Cover art out of the file's own tags.
     *
     * `embeddedPicture` reads the art the file carries, which is the art the user put there.
     * The tempting alternative is MediaStore's album-art table, and it is wrong twice over: it
     * only knows files it has scanned, so anything sideloaded or sitting in a working folder
     * has no entry, and it answers per ALBUM rather than per file, so one mistagged track
     * gives the whole folder somebody else's cover.
     */
    private fun fromAudio(source: (MediaMetadataRetriever) -> Unit, px: Int, square: Boolean): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            source(retriever)
            val bytes = retriever.embeddedPicture ?: return null
            // Two-pass decode, same as an image file: cover art is routinely 1200x1200 and
            // decoding that full-size for a 40dp row is most of a megabyte per track.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = ThumbSize.sample(bounds.outWidth, bounds.outHeight, px, square)
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.let { fit(it, px, square) }
        } catch (e: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    // ── apk ──

    /**
     * The icon inside an APK file, at [px].
     *
     * Public because the inspector's identity block wants it too: a generic package glyph where
     * the app's own icon could be is the inspector failing to say which app this is, which is
     * the first thing the screen is for.
     */
    fun apkIcon(context: Context, os: String, px: Int): Bitmap? = fromApk(context, os, px)

    /** The picture a bundle carries, at [px]. Null when it isn't one, or is too large to be an icon. */
    fun bundlePicture(from: java.io.InputStream, px: Int): Bitmap? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = from.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > PICTURE_MOST) return null
        }
        val bytes = out.toByteArray()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = ThumbSize.sample(bounds.outWidth, bounds.outHeight, px, false) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.let { fit(it, px, square = false) }
    }

    private const val PICTURE_MOST = 8 * 1024 * 1024

    private fun fromApk(context: Context, os: String, px: Int): Bitmap? {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(os, 0) ?: return null
        // The APK is not installed, so its resources have no base path until we give it one.
        // Skip this and every icon lookup silently returns the default Android robot.
        info.applicationInfo?.apply {
            sourceDir = os
            publicSourceDir = os
        } ?: return null
        val drawable = runCatching { info.applicationInfo!!.loadIcon(pm) }.getOrNull() ?: return null
        return drawable.toBitmap(px)
    }

    /**
     * Bug identified here: a [BitmapDrawable]'s bitmap went straight into [fit], which recycles its
     * source once it has scaled it. That bitmap is the drawable's, and Android keeps loaded icon
     * drawables and hands the same bitmap out again, so the next APK whose icon came from that
     * store reached [fit] with a freed bitmap and Filet crashed ("cannot use a recycled source").
     * It is now read as borrowed, and one already freed by something else gives no icon rather
     * than a crash.
     */
    private fun Drawable.toBitmap(px: Int): Bitmap? {
        if (this is BitmapDrawable && bitmap != null) {
            val b = bitmap
            if (b.isRecycled) return null
            return fit(b, px, square = false, owned = false)
        }
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        setBounds(0, 0, px, px)
        draw(canvas)
        return out
    }

    // ── for the LAN server ──

    /** JPEG bytes at a size a browser grid wants, or null when there is no preview. */
    fun forWeb(context: Context, vfs: Vfs, path: VPath): ByteArray? {
        val node = runCatching { kotlinx.coroutines.runBlocking { vfs.stat(path) } }.getOrNull() ?: return null
        val bitmap = get(context, vfs, path, node.size, node.mtime, WEB_PX) ?: return null
        val out = ByteArrayOutputStream(16 * 1024)
        return if (bitmap.compress(Bitmap.CompressFormat.JPEG, 78, out)) out.toByteArray() else null
    }

    private const val WEB_PX = 160

    /** A video's picture for another Filet looking at this phone's files as a drive ([dev.niccc2007.filet.vfs.DrivePicture]). */
    fun forDrive(context: Context, vfs: Vfs, path: VPath, px: Int): ByteArray? {
        if (previewOf(FileTypes.extensionOf(path.name)) != Kind.VIDEO) return null
        val node = runCatching { kotlinx.coroutines.runBlocking { vfs.stat(path) } }.getOrNull() ?: return null
        val bitmap = get(context, vfs, path, node.size, node.mtime, px, Shape.WHOLE) ?: return null
        val out = ByteArrayOutputStream(64 * 1024)
        return if (bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)) out.toByteArray() else null
    }

    fun clear() {
        cache.evictAll()
        SystemThumbs.clear()
    }

    /** Drops every Locker picture held in memory. Called at each lock; none is ever on disk. */
    fun forgetPrivate() {
        cache.snapshot().keys.filter(dev.niccc2007.filet.locker.LockerPaths::isPrivate).forEach { cache.remove(it) }
    }
}

/** Blocking read, for the two-pass decode above. Kept here rather than widening the Vfs API. */
// Quiet: a picture is never a reason to ask for an encrypted archive's password.
private fun Vfs.openReadBlocking(path: VPath) =
    kotlinx.coroutines.runBlocking(dev.niccc2007.filet.ops.ArchiveKeyring.Quiet()) { openRead(path) }
