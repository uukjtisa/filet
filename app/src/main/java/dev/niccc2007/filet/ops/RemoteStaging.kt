package dev.niccc2007.filet.ops

import dev.niccc2007.filet.jobs.JobLedger
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A local copy of a remote file, for the operations that cannot work without one.
 *
 * ## Why anything needs this
 *
 * Three things take a real path rather than a stream, and no amount of protocol work changes
 * it: `getPackageArchiveInfo`, the zip reader used to open an archive, and Android's package
 * installer. Until now the answer on a mounted share was the refusal *"Inspect APKs from local
 * storage"*, which is accurate and unhelpful.
 *
 * ## What it is not
 *
 * Not a download folder and not something the user maintains. It is a **cache**: bounded,
 * evicted oldest-first, and keyed so it can never serve a copy of something that has since
 * changed. See `REMOTE-FILES.md` for where this sits among the three tiers - it is the last
 * one, and the ranged reads that avoid reaching it at all are the first.
 */
class RemoteStaging(
    private val vfs: Vfs,
    /** Says a slow copy in Activity, as the open it is part of. */
    private val opens: dev.niccc2007.filet.jobs.OpenWatch,
    /**
     * Where a Locker file's copy goes: Filet's private cache, which every lock empties
     * (`FiletStore.privateRoot`). Null where there is none, and then a Locker file gets no copy.
     * Before [dirOf] so the call sites' trailing lambda still names the shared folder.
     */
    private val privateDirOf: (() -> File)? = null,
    /**
     * Where a copy of a file in an open encrypted archive goes: that archive's private folder,
     * emptied when its password is forgotten (`FiletStore.dirFor`). Null where there is none,
     * and then such a file gets no copy here rather than one in the shared cache.
     */
    private val sealedDirOf: ((VPath) -> File)? = null,
    /**
     * Where staged copies go.
     *
     * A folder rather than a cache ROOT, and a lambda rather than a File: the folder is
     * `FiletStore`'s to decide and the setting that decides it can change while the app is
     * running, so resolving it once at construction would pin the staging area to wherever the
     * setting happened to be when the object graph was built.
     */
    private val dirOf: () -> File,
) {

    /**
     * Where a staged copy of [path] lives, fetching it if it is not there yet.
     *
     * @param size the remote file's size, used both for the cache key and to decide whether
     *   this is worth announcing.
     * @param mtime the remote file's modification time, which is the other half of the key.
     *
     * @return the local file, or null when [path] has a real path, or is the Locker's and there
     *   is no private place for its copy - a caller can then use the path it already had, and
     *   never pays for a copy of a file already here. See StageRule.
     */
    suspend fun stage(path: VPath, size: Long, mtime: Long): File? = withContext(Dispatchers.IO) {
        val private = dev.niccc2007.filet.locker.LockerPaths.isPrivate(path)
        if (!StageRule.needsCopy(hasPath = vfs.osPath(path) != null, private = private, privateHome = privateDirOf != null)) {
            dev.niccc2007.filet.log.FiletLog.d("staging", "has a path or is the Locker's, nothing to stage: " + path)
            return@withContext null
        }

        // A Locker file's copy goes to Filet's private cache, never to the shared one; so does a
        // file read out of an encrypted archive, into that archive's own folder.
        val sealed = !private && dev.niccc2007.filet.ops.ArchiveKeyring.seals(path)
        if (sealed && sealedDirOf == null) return@withContext null
        val folder = when {
            private -> privateDir(path)
            sealed -> sealedDirOf!!(path)
            else -> dir()
        }
        // name it after its size and birthday
        val target = File(folder, keyFor(path, size, mtime))
        // Already here, and the key guarantees it is a copy of THIS version of the file.
        if (target.isFile && target.length() == size) {
            dev.niccc2007.filet.log.FiletLog.d("staging", "already staged: " + target.name)
            return@withContext target
        }
        dev.niccc2007.filet.log.FiletLog.i("staging", "fetching " + path.name + " (" + size + " bytes)")

        // Said in Activity once it has taken a moment, with a bar, the time gone and Stop, which
        // ends this coroutine. See OpenWatch: a quick copy shows nothing, a slow one of any size
        // says so, where a size threshold let a slow small file wait in silence.
        val opening = opens.begin(path.name, from = path.toString(), cancel = currentCoroutineContext()[kotlinx.coroutines.Job])

        // Written beside the target and moved into place, so an interrupted fetch can never be
        // mistaken for a complete copy by the length check above.
        val part = File(target.absolutePath + ".part")
        runCatching {
            part.delete()
            vfs.openRead(path).use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        opening.progress(done, size)
                    }
                }
            }
            if (!part.renameTo(target)) throw java.io.IOException("could not finish the copy")
        }.onFailure {
            part.delete()
            dev.niccc2007.filet.log.FiletLog.e("staging", "fetch failed for " + path, it)
            opening.failed(FileOperations.readable(it))
            throw it
        }
        dev.niccc2007.filet.log.FiletLog.i("staging", "fetched " + target.length() + " bytes to " + target.name)
        opening.done()
        if (!private && !sealed) evictDownTo(keep = target)
        target
    }

    /** Whether [path] is already staged, so a caller can skip asking about a fetch. */
    fun cached(path: VPath, size: Long, mtime: Long): File? {
        val private = dev.niccc2007.filet.locker.LockerPaths.isPrivate(path)
        if (private && privateDirOf == null) return null
        val sealed = !private && dev.niccc2007.filet.ops.ArchiveKeyring.seals(path)
        if (sealed && sealedDirOf == null) return null
        val folder = when {
            private -> privateDir(path)
            sealed -> sealedDirOf!!(path)
            else -> dir()
        }
        return File(folder, keyFor(path, size, mtime)).takeIf { it.isFile && it.length() == size }
    }

    /**
     * A Locker's copies, in that Locker's own folder of the private cache. Not trimmed: the folder
     * is emptied whole at its lock, which bounds it to what was opened while that Locker was open.
     */
    private fun privateDir(path: VPath): File {
        val root = privateDirOf!!()
        val mine = dev.niccc2007.filet.data.FiletStore.lockerScratchFor(root, path.toString())
        return File(mine, PRIVATE_FOLDER).apply { mkdirs() }
    }

    /**
     * The cache key: where it came from, how big it was, and when it changed.
     *
     * All three, because any one alone is wrong. Path alone serves a stale copy after the far
     * end is edited. Size alone collides constantly. The hash keeps a path with a slash or a
     * colon in it from becoming a directory.
     */
    private fun keyFor(path: VPath, size: Long, mtime: Long): String {
        val basis = path.toString() + "|" + size + "|" + mtime
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(basis.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(32)
        // The real extension is kept on the end: the zip reader and the package parser both
        // sniff content, but a file with no extension is harder to identify in a bug report.
        val ext = path.name.substringAfterLast('.', "")
        return if (ext.isEmpty()) digest else "$digest.$ext"
    }

    private fun dir(): File = dirOf().apply { mkdirs() }

    /**
     * Keep the cache under its ceiling, oldest first.
     *
     * Last-modified rather than last-accessed: Android does not reliably update access times,
     * so sorting by them evicts essentially at random.
     */
    private fun evictDownTo(keep: File) {
        // Never the copy just made. Bug identified here: oldest first until under the ceiling also
        // took the newest when it alone was over it, so a zip bigger than the ceiling was deleted
        // the moment it arrived and the folder it was about to open was gone.
        val files = dir().listFiles()?.filter { it.isFile && it != keep }.orEmpty()
        var total = files.sumOf { it.length() } + keep.length()
        if (total <= MAX_BYTES) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= MAX_BYTES) break
            total -= f.length()
            f.delete()
        }
    }

    companion object {
        /** The Locker's copies' folder inside its private cache. */
        const val PRIVATE_FOLDER = "staged"

        /** The ceiling for staged copies together. */
        const val MAX_BYTES = 512L * 1024 * 1024
    }
}
