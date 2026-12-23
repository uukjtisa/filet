package dev.niccc2007.filet.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import dev.niccc2007.filet.browser.FileKind
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * What an audio file says about itself: its bitrate, its length and its sample rate, read from
 * the file by Android's own reader and kept for the files already asked about.
 *
 * Read on demand, never during a listing: a list shows the bitrate once a row has settled on
 * screen, as a thumbnail is made, so a fling through a thousand songs reads none of them. Kept by
 * path, size and modified time, so a file that changes is read again and one that does not is
 * read once.
 */
object AudioFacts {
    data class Facts(val bitrate: Int?, val durationMs: Long?, val sampleRate: Int?)

    // 2048 songs of memory. more than i have
    private const val KEEP = 2048

    /** Most recently asked last, so the oldest goes first when the cache is full. */
    private val kept = object : LinkedHashMap<String, Facts>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Facts>?): Boolean = size > KEEP
    }

    /** Two at a time: each read opens the file and parses its header, and a list asks for many. */
    private val lane = Semaphore(2)

    fun isAudio(node: VNode): Boolean = !node.isDir && FileKind.of(node) == FileKind.AUDIO

    private fun keyOf(node: VNode) = "${node.path}|${node.size}|${node.mtime}"

    /** What was read already, without reading. */
    fun known(node: VNode): Facts? = synchronized(kept) { kept[keyOf(node)] }

    /**
     * Read [node], or null when it is not audio or cannot be read here.
     *
     * @param anyDrive false reads only a file with a real path on this phone, which is what a
     *   list row asks for: a document on another app's drive is opened through that app, which
     *   may fetch it, and a list must not set off a download per row. Details passes true.
     */
    suspend fun read(context: Context, vfs: Vfs, node: VNode, anyDrive: Boolean): Facts? {
        if (!isAudio(node)) return null
        known(node)?.let { return it }
        val path = vfs.osPath(node.path)
        val uri = if (path == null && anyDrive) runCatching { vfs.contentUri(node.path) }.getOrNull() else null
        if (path == null && uri == null) return null
        val facts = lane.withPermit {
            withContext(Dispatchers.IO) {
                val r = MediaMetadataRetriever()
                try {
                    if (path != null) r.setDataSource(path) else r.setDataSource(context, Uri.parse(uri))
                    Facts(
                        bitrate = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()?.takeIf { it > 0 },
                        durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 },
                        sampleRate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()?.takeIf { it > 0 }
                        } else {
                            null
                        },
                    )
                } catch (e: Exception) {
                    // A file the reader cannot parse is kept as having nothing to say, so a list
                    // does not ask it again on every scroll past.
                    Facts(null, null, null)
                } finally {
                    // release or leak. always release
                    runCatching { r.release() }
                }
            }
        }
        synchronized(kept) { kept[keyOf(node)] = facts }
        return facts
    }

    /** "320 kbps": thousands of bits a second, as players and tag editors print it. */
    fun kbps(bitsPerSecond: Int): String = "${(bitsPerSecond + 500) / 1000} kbps"

    /** "3:45", or "1:02:03" past an hour. */
    fun length(ms: Long): String {
        val s = (ms + 500) / 1000
        val h = s / 3600
        val m = s % 3600 / 60
        val sec = s % 60
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')}" else "$m:${sec.toString().padStart(2, '0')}"
    }

    /** "44.1 kHz", "48 kHz". */
    fun khz(hz: Int): String {
        val tenths = (hz + 50) / 100
        return if (tenths % 10 == 0) "${tenths / 10} kHz" else "${tenths / 10}.${tenths % 10} kHz"
    }
}
