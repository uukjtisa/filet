package dev.niccc2007.filet.stream

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import dev.niccc2007.filet.locker.LockerFd
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Any file Filet can read, as a descriptor a reader can seek in: the file itself where it is on
 * this phone, and otherwise a descriptor Android answers by calling us back for each read
 * ([StorageManager.openProxyFileDescriptor]), which reads the drive at that offset. For an engine
 * that opens a descriptor and nothing else (an add-on's libVLC), so a song on a network drive, in
 * an archive or in the Locker plays there as it does on Filet's own player.
 *
 * A Locker file goes through [LockerFd], which keeps its bytes sealed on disk.
 */
object VfsFd {

    /**
     * A `file:` address the player was handed (made from a provider's real path) as a read-only
     * descriptor. Throws when it can't be opened.
     */
    fun local(uri: android.net.Uri): ParcelFileDescriptor {
        // uri without a path. why even call
        val path = uri.path ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    /** The last part of [path], split as this system splits paths (the tests run on Windows). */
    fun lastPart(path: String): String {
        val sep = System.getProperty("file.separator") ?: "/"
        return path.substringAfterLast('/').substringAfterLast(sep)
    }

    /**
     * A read-only descriptor for [path], or null when it cannot be read. May block; never the main
     * thread. [careful] keeps, limits and stops the reads, for a picture or a preview off a drive;
     * another app's reads (pick/DocFds) go without it. [known] is the size where the caller has it.
     */
    fun open(context: Context, vfs: Vfs, path: VPath, careful: CarefulReads? = null, known: Long = -1L): ParcelFileDescriptor? {
        if (LockerPaths.isPrivate(path)) return LockerFd.open(context, path)
        vfs.osPath(path)?.let { return ParcelFileDescriptor.open(File(it), ParcelFileDescriptor.MODE_READ_ONLY) }
        // size unknown. go ask the drive
        val size = known.takeIf { it > 0 } ?: runCatching { runBlocking { vfs.stat(path)?.size } }.getOrNull() ?: return null
        val storage = context.getSystemService(StorageManager::class.java) ?: return null
        val reads = RangeReads(size) { at -> runBlocking { vfs.openReadAt(path, at) } }
        val blocks = careful?.over(size, reads)
        val shut = { if (blocks != null) blocks.close() else reads.close() }
        // Its own thread: a read waits on the network, and a shared thread would make every other
        // descriptor wait behind it.
        val thread = HandlerThread("vfs-fd").apply { start() }
        return try {
            storage.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY,
                object : ProxyFileDescriptorCallback() {
                    override fun onGetSize(): Long = size

                    override fun onRead(offset: Long, length: Int, data: ByteArray): Int = try {
                        if (blocks != null) blocks.read(offset, data, length) else reads.read(offset, data, length)
                    } catch (e: Exception) {
                        throw ErrnoException("read", OsConstants.EIO)
                    }

                    override fun onRelease() {
                        shut()
                        thread.quitSafely()
                    }
                },
                Handler(thread.looper),
            )
        } catch (e: Exception) {
            shut()
            thread.quitSafely()
            null
        }
    }
}

/**
 * Reads of one file at any offset through one stream kept open between them. A reader mostly reads
 * on from where it stopped, which costs nothing more; a short jump forward is read through; any
 * other jump opens the file again at the new place, one request on a network drive. One caller at
 * a time.
 */
internal class RangeReads(private val size: Long, private val openAt: (Long) -> InputStream) : AutoCloseable {
    private var input: InputStream? = null
    private var at = 0L

    /** Up to [length] bytes from [offset] into [into]; fewer only at the end of the file. */
    fun read(offset: Long, into: ByteArray, length: Int): Int {
        if (offset >= size || length <= 0) return 0
        val held = input
        if (held == null || offset < at || offset - at > SKIP_MAX) {
            close()
            input = openAt(offset)
            at = offset
        } else {
            while (at < offset) {
                val skipped = held.skip(offset - at)
                if (skipped <= 0) {
                    if (held.read() < 0) return 0
                    at++
                } else {
                    at += skipped
                }
            }
        }
        val s = input ?: return 0
        val want = minOf(length.toLong(), size - offset).toInt()
        var got = 0
        while (got < want) {
            val n = s.read(into, got, want - got)
            if (n < 0) break
            got += n
        }
        at += got
        return got
    }

    override fun close() {
        runCatching { input?.close() }
        input = null
    }

    companion object {
        /** A jump forward up to this is read through rather than asked for again. */
        const val SKIP_MAX = 256L * 1024
    }
}
