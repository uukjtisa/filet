package dev.niccc2007.filet.locker

import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Looking inside a backup (`.filetlocker`) without bringing it in: opened where it is, read only,
 * with the password it was saved with. Hub 6a05f1fc116b8019: a saved backup was a file that sat on
 * disk with no way to see what was in it from the same Filet that made it.
 *
 * Decision: read in place, not unpacked. A backup of several gigabytes opens at once and costs no
 * space; only its key, its list and its record (a few kilobytes) are copied out, into a folder of
 * their own that goes when it closes. Its sealed files are read from inside the zip ([ZipSource]).
 * Adding it as a Locker ([LockerVault.importBackup] into a new id) is the way to change it.
 *
 * The backup must be a file on this phone: a zip is read at random, and over a network drive every
 * jump would be a new request. One there is copied to the phone first.
 *
 * What comes out of a look goes in through Copy to Locker or Import all, re-sealed under the
 * Locker's own key. Nothing is ever written into the backup.
 */
object LockerLook {

    enum class Result { OPEN, WRONG_PASSWORD, NOT_A_BACKUP, FAILED }

    /**
     * A backup opened: its vault, its name as sealed inside it (null for an older backup), and
     * how to let go of what was copied out of it once it closes.
     */
    class Opened(val vault: LockerVault, val name: String?, val discard: () -> Unit = {})

    /** The backup at [path] when it is a file on this phone, or null (a network drive, gone). */
    private fun localBackup(path: dev.niccc2007.filet.vfs.VPath): File? =
        if (path.scheme == dev.niccc2007.filet.vfs.provider.LocalProvider.SCHEME) File(path.path).takeIf { it.isFile } else null

    /**
     * What opens the backup at [path] under a given id, for [Lockers.openLook]: its head copied out
     * under [context]'s look folder, what is read out of it into that id's own scratch folder.
     * Null when [path] is not a file on this phone. [password] is the caller's to zero.
     */
    fun opener(context: android.content.Context, path: dev.niccc2007.filet.vfs.VPath, password: CharArray): ((String) -> Pair<Result, Opened?>)? {
        val backup = localBackup(path) ?: return null
        val store = dev.niccc2007.filet.data.FiletStore
        return { id ->
            open(backup, File(store.lockerLookRoot(context), id), store.lockerScratch(store.privateRoot(context), id), id, password)
        }
    }

    /**
     * Opens [backup] read only as the Locker [id] (a backup id, [LockerPaths.newId] with backup),
     * keeping what it copies out in [work] and what is read out of it in [scratch]. Slow on purpose,
     * as every unlock is: off the main thread.
     */
    /**
     * Whether [password] opens [backup], reading only its key (a few kilobytes): asked before a
     * backup on this phone is copied in, so a wrong password costs nothing however big it is.
     * [work] is used and emptied. [password] is not zeroed.
     */
    fun check(backup: File, work: File, password: CharArray): Result {
        val id = LockerPaths.newId(backup = true)
        val (r, opened) = open(backup, File(work, id), File(work, "$id-scratch"), id, password)
        opened?.vault?.let { v ->
            v.lock()
            v.release()
        }
        work.deleteRecursively()
        return r
    }

    fun open(backup: File, work: File, scratch: File, id: String, password: CharArray): Pair<Result, Opened?> {
        require(LockerPaths.isBackupId(id)) { "not a backup id: $id" }
        // a zip in a trenchcoat
        val zip = runCatching { ZipFile(backup) }.getOrNull() ?: return Result.NOT_A_BACKUP to null
        try {
            val head = LockerBackup.head(zip)
            if (head == null) {
                zip.close()
                return Result.NOT_A_BACKUP to null
            }
            work.deleteRecursively()
            work.mkdirs()
            for (n in listOf("key", "key.bak")) File(work, n).writeBytes(head.key)
            for (n in listOf("index", "index.bak")) File(work, n).writeBytes(head.index)
            head.meta?.let { File(work, "meta").writeBytes(it) }
            val v = LockerVault(work, scratch, id = id, readOnly = true, source = ZipSource(zip))
            if (!v.unlock(password)) {
                v.release()
                work.deleteRecursively()
                return Result.WRONG_PASSWORD to null
            }
            return Result.OPEN to Opened(v, LockerMeta.decode(v.readMeta()).name, discard = { work.deleteRecursively() })
        } catch (e: Exception) {
            runCatching { zip.close() }
            work.deleteRecursively()
            return Result.FAILED to null
        }
    }

    /** A backup's sealed files, read from inside it. */
    class ZipSource(private val zip: ZipFile) : LockerVault.BlobSource {

        private fun entry(id: String): ZipEntry? = zip.getEntry(LockerBackup.FILES + id)

        override fun open(id: String): InputStream = zip.getInputStream(entry(id) ?: throw FileNotFoundException(id))

        override fun sealed(id: String): LockerCrypto.SealedSource = EntrySource(zip, entry(id) ?: throw FileNotFoundException(id))

        override fun length(id: String): Long = entry(id)?.size ?: -1L

        override fun ids(): List<String> =
            zip.entries().toList().filter { !it.isDirectory }.mapNotNull { LockerBackup.safeName(it.name) }

        override fun close() = zip.close()
    }

    /**
     * One sealed file inside a backup, read at any position: forward by reading on, back by
     * starting it again. The backup's files are stored, not compressed, so reading through one is
     * as fast as copying it; a jump back in a long video costs that much once.
     */
    class EntrySource(private val zip: ZipFile, private val e: ZipEntry) : LockerCrypto.SealedSource {
        private var input: InputStream? = null
        private var pos = 0L

        override fun size(): Long = e.size

        @Synchronized
        override fun read(into: ByteBuffer, at: Long): Int {
            if (at >= e.size) return -1
            var s = input
            if (s == null || at < pos) {
                s?.close()
                s = zip.getInputStream(e)
                input = s
                pos = 0
            }
            while (pos < at) {
                val n = s!!.skip(at - pos)
                if (n > 0) {
                    pos += n
                } else {
                    if (s.read() < 0) return -1
                    pos++
                }
            }
            val want = into.remaining()
            val buf = ByteArray(want)
            var got = 0
            while (got < want) {
                val r = s!!.read(buf, got, want - got)
                if (r < 0) break
                got += r
            }
            if (got == 0) return -1
            into.put(buf, 0, got)
            pos += got
            return got
        }

        /** Its own stream only: the backup stays open for the other files. */
        @Synchronized
        override fun close() {
            runCatching { input?.close() }
            input = null
        }
    }
}
