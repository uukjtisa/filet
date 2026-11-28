package dev.niccc2007.filet.locker

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.vfs.VPath

/**
 * A Locker file as a file descriptor that Android's own readers can seek in, while the bytes stay
 * sealed on disk: each read the reader makes is answered by opening only the chunks it touches.
 *
 * Bug identified here: Android's media reader takes a path or a descriptor, never a stream, and a
 * Locker file has no plain path - on purpose - so every video and song in the Locker drew the
 * generic icon. The only other way to give the reader something was a decrypted copy on disk,
 * which is the one thing the Locker exists not to leave behind.
 *
 * A descriptor from [StorageManager.openProxyFileDescriptor] is answered by a callback on our own
 * thread and is never a file. A lock cuts its reader, after which every read fails, so a reader
 * still holding one gets errors rather than plain bytes.
 */
object LockerFd {
    private val thread by lazy { HandlerThread("locker-fd").apply { start() } }

    /** A read-only descriptor for the Locker file at [path]; null for any other path or when locked. */
    fun open(context: Context, path: VPath): ParcelFileDescriptor? {
        if (path.scheme != LockerPaths.SCHEME) return null
        val vault = runCatching { FiletApp.graphOf(context).lockers.of(path) }.getOrNull() ?: return null
        val rel = LockerPaths.relOf(path)
        val id = runCatching { vault.read { it.get(rel)?.blob } }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val reader = runCatching { vault.openSealed(id) }.getOrNull() ?: return null
        val storage = context.getSystemService(StorageManager::class.java) ?: run {
            reader.close()
            return null
        }
        return try {
            storage.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY,
                object : ProxyFileDescriptorCallback() {
                    override fun onGetSize(): Long = reader.size

                    override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
                        reader.read(offset, data, 0, size).coerceAtLeast(0)
                    } catch (e: Exception) {
                        throw ErrnoException("read", OsConstants.EIO)
                    }

                    override fun onRelease() = reader.close()
                },
                Handler(thread.looper),
            )
        } catch (e: Exception) {
            reader.close()
            null
        }
    }
}
