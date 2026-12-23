package dev.niccc2007.filet.handlers.big

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.locker.LockerCrypto
import dev.niccc2007.filet.locker.LockerFd
import dev.niccc2007.filet.text.big.BigText
import dev.niccc2007.filet.text.big.ByteSource
import dev.niccc2007.filet.text.big.FileSource
import dev.niccc2007.filet.text.big.Pieces
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * A big file opened for big-file mode, and whether its bytes are read from the path itself
 * ([inPlace]): a network drive read in ranges. Anywhere else the bytes it opened stay readable
 * after a save swaps a new copy in (an open handle on the phone, a staged copy, a sealed copy in
 * the Locker), so undo reaches back past the save; read in place, the path holds the new copy and
 * the history starts again from it.
 */
internal class BigOpen(val source: ByteSource, val inPlace: Boolean, val hold: AutoCloseable?)

internal object BigSources {

    /**
     * Opens [node] for big-file mode, by where it lives: the Locker sealed, a real path directly,
     * a network drive in ranges, anything else (a document provider, inside an archive) from a
     * staged copy whose stamp is still the file's own.
     */
    suspend fun open(context: Context, node: VNode): BigOpen = withContext(Dispatchers.IO) {
        val graph = FiletApp.graphOf(context)
        val vfs = graph.vfs
        val path = node.path
        // don't lock while someone's reading
        val hold = runCatching { graph.lockers.holdFor(listOf(path)) }.getOrNull()
        try {
            LockerFd.reader(context, path)?.let { (reader, _) ->
                return@withContext BigOpen(Sealed(reader, context, path), inPlace = false, hold = hold)
            }
            vfs.osPath(path)?.let { os ->
                runCatching { FileSource(os) }.getOrNull()?.let { return@withContext BigOpen(it, inPlace = false, hold = hold) }
            }
            if (vfs.supportsRanges(path)) {
                val size = vfs.stat(path)?.size ?: node.size
                return@withContext BigOpen(Ranged(vfs, path, size), inPlace = true, hold = hold)
            }
            val staged = graph.staging.stage(path, node.size, node.mtime) ?: error("Filet could not read this file.")
            BigOpen(Stamped(FileSource(staged.absolutePath)) { statStamp(vfs, path) }, inPlace = false, hold = hold)
        } catch (t: Throwable) {
            runCatching { hold?.close() }
            throw t
        }
    }

    private fun statStamp(vfs: Vfs, path: VPath): String =
        runBlocking { vfs.stat(path) }?.let { it.size.toString() + ":" + it.mtime } ?: "gone"

    /** A network drive's file, read in ranges as the screen asks; [BigText] caches what is shown. */
    private class Ranged(private val vfs: Vfs, private val path: VPath, override val size: Long) : ByteSource {
        override fun read(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
            if (offset >= size || len <= 0) return 0
            val until = minOf(size, offset + len)
            val got = runBlocking { vfs.readRange(path, offset, until) }
            System.arraycopy(got, 0, dst, dstOff, got.size)
            return got.size
        }
        override fun stamp(): String = statStamp(vfs, path)
    }

    /** A staged copy read locally, stamped by the file it is a copy of. */
    private class Stamped(private val inner: ByteSource, private val stampOf: () -> String) : ByteSource by inner {
        override fun stamp(): String = stampOf()
    }

    /** A Locker file, its chunks opened as read and never written out plain. */
    private class Sealed(private val reader: LockerCrypto.SealedReader, private val context: Context, private val path: VPath) : ByteSource {
        override val size: Long = reader.size
        override fun read(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int =
            reader.read(offset, dst, dstOff, len).coerceAtLeast(0)
        override fun stamp(): String = LockerFd.blobOf(context, path) ?: "gone"
        override fun close() = reader.close()
    }
}

/** Reading back a saved copy against what was meant to be written. */
internal object BigCheck {
    /** Throws unless [back] holds exactly the bytes of [expect]. Both are read 1 MB at a time. */
    fun same(expect: InputStream, back: InputStream) {
        val a = ByteArray(1 shl 20)
        val b = ByteArray(1 shl 20)
        expect.use {
            while (true) {
                val n = fill(expect, a)
                val m = fill(back, b)
                if (n != m) error("The saved copy did not read back as written.")
                if (n == 0) return
                for (i in 0 until n) if (a[i] != b[i]) error("The saved copy did not read back as written.")
            }
        }
    }

    /** Bytes [from] until [to] of [text] as a stream. */
    fun range(text: BigText, from: Long, to: Long): InputStream {
        val src = text.rangeSource(from, to)
        return object : InputStream() {
            private var pos = 0L
            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = src.read(pos, b, off, len)
                if (n <= 0) return -1
                pos += n
                return n
            }
        }
    }

    private fun fill(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val got = input.read(buf, n, buf.size - n)
            if (got < 0) break
            n += got
        }
        return n
    }
}

/**
 * Filet's own clipboard for big-file mode: a selection of any size, copied as the pieces it is
 * made of, so a copy of a gigabyte costs nothing and pastes back at once (`Pieces.insertPieces`).
 *
 * Android passes about 1 MB of text between apps. A selection up to [SHARE_BYTES] is also put on
 * Android's clipboard as text; a bigger one puts an empty clip under [LABEL] there, so the next
 * copy anywhere (which replaces that clip) is what a paste then takes, as people expect. The
 * document a clip came from stays open while the clip, or a paste of it, still reads from it.
 */
internal object BigClip {
    const val LABEL = "Filet big-file selection"

    /** About what Android hands to other apps as text. */
    const val SHARE_BYTES = 1_000_000L

    class Held(val owner: BigText, val pieces: List<Pieces.Piece>, val size: Long)

    private var held: Held? = null
    private val open = HashSet<BigText>()
    private val leaning = HashMap<BigText, MutableSet<BigText>>()

    @Synchronized fun opened(t: BigText) { open += t }

    /** [t]'s editor has gone: it closes once nothing else reads from it. */
    @Synchronized fun closed(t: BigText) {
        open -= t
        leaning.remove(t)?.forEach { maybeClose(it) }
        maybeClose(t)
    }

    /** [from] until [to] of [owner], on Filet's clipboard and (up to [SHARE_BYTES]) Android's. */
    fun put(context: Context, owner: BigText, from: Long, to: Long) {
        val pieces = owner.doc.slice(from, to)
        val size = to - from
        val text = if (size <= SHARE_BYTES) {
            val b = ByteArray(size.toInt())
            owner.doc.read(from, b, 0, b.size)
            owner.enc.decode(b, 0, b.size)
        } else {
            ""
        }
        synchronized(this) {
            val was = held
            held = Held(owner, pieces, size)
            if (was != null && was.owner !== owner) maybeClose(was.owner)
        }
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(LABEL, text))
    }

    /** What a paste takes from Filet's clipboard: null when Android's clipboard has moved on. */
    fun take(context: Context): Held? {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClipDescription
        if (clip?.label?.toString() != LABEL) return null
        return synchronized(this) { held }
    }

    /** [into] now reads from [owner] (a paste from another file): [owner] stays open for it. */
    @Synchronized fun lean(into: BigText, owner: BigText) {
        if (into !== owner) leaning.getOrPut(into) { HashSet() } += owner
    }

    private fun maybeClose(t: BigText) {
        if (t in open || held?.owner === t || leaning.values.any { t in it }) return
        runCatching { t.close() }
    }
}
