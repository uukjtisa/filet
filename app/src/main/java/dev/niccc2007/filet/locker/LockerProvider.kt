package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.Sizing
import dev.niccc2007.filet.vfs.Capability
import dev.niccc2007.filet.vfs.FileSystemProvider
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.VfsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * The Lockers as a drive: `locker:///<id>/`, one root per Locker (see [LockerPaths.rootOf]), browsed by the same file list as everything else.
 *
 * Decision: a drive, not a gallery or a screen of its own. Everything the list already does -
 * folders, sorting, the grid, select, rename, move, delete, search - works inside it with no
 * second implementation, and anything added to the list later works there too. A gallery would
 * have been a second file manager with half the features, and a Locker holds documents as well
 * as pictures.
 *
 * Every read and write goes through [LockerVault]: names from the sealed index, bytes from sealed
 * blobs. Locked, every call refuses with [VfsException.AccessDenied], and the pane draws the
 * unlock card instead of the error.
 *
 * No [roots]: the Locker is reached from its own card, never listed as a volume. A volume is
 * crawled, measured, offered in pickers and walked by search - all of which would either fail
 * against a locked Locker or remember what is inside an open one.
 */
class LockerProvider(private val vaultOf: (id: String) -> LockerVault?) : FileSystemProvider {

    /** One Locker alone: every path names it, or nothing. */
    constructor(vault: LockerVault) : this({ id -> vault.takeIf { it.id == id } })

    override val scheme: String = LockerPaths.SCHEME
    override val sizing: Sizing = Sizing.PRIVATE

    override val capabilities: Set<Capability> = setOf(
        Capability.READ, Capability.WRITE, Capability.RENAME, Capability.DELETE,
        Capability.CREATE_DIR, Capability.RANDOM_ACCESS,
    )

    override suspend fun roots(): List<VNode> = emptyList()

    /**
     * The Locker [path] is in, and the path inside it. The bare `locker:///` is no Locker: it lists
     * nothing (an id is not a name to show), and every Locker is reached from its own card.
     */
    private fun at(path: VPath): Pair<LockerVault, String> {
        // not a locker i know
        val id = LockerPaths.idOf(path) ?: throw VfsException.NotFound(path)
        val v = vaultOf(id) ?: throw VfsException.NotFound(path)
        return v to LockerPaths.relOf(path)
    }

    /** A write into a backup being looked inside is refused, with why. */
    private fun writable(v: LockerVault, path: VPath) {
        if (v.readOnly) throw VfsException.AccessDenied(path, dev.niccc2007.filet.vfs.RemoteRefusal(READ_ONLY))
    }

    override suspend fun list(path: VPath): List<VNode> = guarded(path) {
        if (LockerPaths.idOf(path) == null) return@guarded emptyList()
        val (v, p) = at(path)
        v.read { i ->
            val e = i.get(p) ?: throw VfsException.NotFound(path)
            if (!e.dir) throw VfsException.NotADirectory(path)
            i.children(p).map { node(v, it) }
        }
    }

    override suspend fun stat(path: VPath): VNode? = guarded(path) {
        if (LockerPaths.idOf(path) == null) return@guarded VNode(path, isDir = true, size = -1, mtime = 0)
        val (v, p) = at(path)
        v.read { i -> i.get(p)?.let { node(v, it) } }
    }

    override suspend fun countChildren(path: VPath): Int? =
        runCatching { val (v, p) = at(path); v.read { it.children(p).size } }.getOrNull()

    override suspend fun openRead(path: VPath): InputStream = openReadAt(path, 0)

    override suspend fun openReadAt(path: VPath, offset: Long): InputStream = guarded(path) {
        val (v, p) = at(path)
        val e = v.read { it.get(p) } ?: throw VfsException.NotFound(path)
        if (e.dir) throw VfsException.IsADirectory(path)
        // Past the end is an empty read, not a damaged file: the format has no chunk there.
        if (offset >= e.size) return@guarded ByteArrayInputStream(ByteArray(0))
        withContext(Dispatchers.IO) { v.openBlob(e.blob, offset) }
    }

    override suspend fun supportsRanges(path: VPath): Boolean = true

    override suspend fun readRange(path: VPath, from: Long, until: Long): ByteArray {
        if (until <= from) return ByteArray(0)
        return openReadAt(path, from).use { input ->
            val want = (until - from).toInt()
            val out = ByteArray(want)
            var got = 0
            while (got < want) {
                val r = input.read(out, got, want - got)
                if (r < 0) break
                got += r
            }
            if (got == want) out else out.copyOf(got)
        }
    }

    /**
     * Sealed as it is written, into a new blob; the entry points at it only once the stream is
     * closed, so a reader never sees half a file and a replaced file's old blob goes only then.
     */
    override suspend fun openWrite(path: VPath, append: Boolean): OutputStream = guarded(path) {
        // appending to encrypted stuff. absolutely fucking not
        if (append) throw VfsException.Unsupported("appending to a file in the Locker")
        val (v, p) = at(path)
        writable(v, path)
        val parent = LockerIndex.parentOf(p) ?: throw VfsException.IsADirectory(path)
        v.read { i ->
            if (i.get(parent)?.dir != true) throw VfsException.NotFound(LockerPaths.of(v.id, parent))
            if (i.get(p)?.dir == true) throw VfsException.IsADirectory(path)
        }
        val origin = v.takeOrigin(p)
        withContext(Dispatchers.IO) {
            v.newBlob { id, size ->
                val old = v.change { i ->
                    val was = i.get(p)
                    i.put(
                        LockerIndex.Entry(
                            path = p, dir = false, blob = id, size = size, mtime = System.currentTimeMillis(),
                            added = was?.added ?: System.currentTimeMillis(),
                            origin = origin ?: was?.origin,
                        ),
                    )
                    if (origin != null) i.note(LockerIndex.Event(LockerIndex.Entry(p, false).name, placeOf(origin), System.currentTimeMillis(), released = false))
                    was?.blob?.takeIf { it.isNotEmpty() && it != id }
                }
                old?.let { v.deleteBlobs(listOf(it)) }
            }
        }
    }

    override suspend fun create(path: VPath, isDir: Boolean): VNode = guarded(path) {
        val (v, p) = at(path)
        writable(v, path)
        if (!isDir) {
            openWrite(path, append = false).close()
            return@guarded stat(path) ?: throw VfsException.NotFound(path)
        }
        val origin = v.takeOrigin(p)
        v.change { i ->
            if (i.get(p) != null) throw VfsException.AlreadyExists(path)
            val parent = LockerIndex.parentOf(p) ?: throw VfsException.AlreadyExists(path)
            if (i.get(parent)?.dir != true) throw VfsException.NotFound(LockerPaths.of(v.id, parent))
            val now = System.currentTimeMillis()
            i.put(LockerIndex.Entry(p, dir = true, mtime = now, added = now, origin = origin))
            if (origin != null) i.note(LockerIndex.Event(LockerIndex.Entry(p, true).name, placeOf(origin), now, released = false))
            node(v, i.get(p)!!)
        }
    }

    override suspend fun delete(path: VPath, recursive: Boolean) = guarded(path) {
        val (v, p) = at(path)
        writable(v, path)
        val blobs = v.change { i ->
            val e = i.get(p) ?: throw VfsException.NotFound(path)
            if (e.dir && !recursive && i.children(p).isNotEmpty()) {
                throw VfsException.Io(path, java.io.IOException("folder not empty"))
            }
            i.remove(p)
        }
        withContext(Dispatchers.IO) { v.deleteBlobs(blobs) }
    }

    override suspend fun rename(path: VPath, newName: String): VNode = guarded(path) {
        val (v, p) = at(path)
        writable(v, path)
        val parent = LockerIndex.parentOf(p) ?: throw VfsException.Unsupported("renaming the Locker")
        val to = LockerIndex.childOf(parent, newName)
        v.change { i ->
            if (i.get(to) != null) throw VfsException.AlreadyExists(LockerPaths.of(v.id, to))
            node(v, i.move(p, to))
        }
    }

    /**
     * Within one Locker, a change to its list. Between two, null: Vfs copies and deletes instead,
     * which reads each file out under one Locker's key and seals it under the other's.
     */
    override suspend fun moveWithin(from: VPath, to: VPath): VNode? = guarded(from) {
        if (LockerPaths.idOf(from) != LockerPaths.idOf(to)) return@guarded null
        val (v, p) = at(from)
        writable(v, from)
        val q = LockerPaths.relOf(to)
        v.change { i ->
            if (i.get(q) != null) throw VfsException.AlreadyExists(to)
            node(v, i.move(p, q))
        }
    }

    /** A backup being looked inside has no room: nothing can be put in it. */
    override suspend fun freeSpace(path: VPath): Long? =
        runCatching { at(path).first }.getOrNull()?.let { if (it.readOnly) 0L else it.free() }

    override suspend fun totalSpace(path: VPath): Long? = runCatching { at(path).first.total() }.getOrNull()

    /** Never: a Locker file has no path a kernel facility could be handed. */
    override fun osPath(path: VPath): String? = null

    private fun node(v: LockerVault, e: LockerIndex.Entry) = VNode(
        path = LockerPaths.of(v.id, e.path),
        isDir = e.dir,
        size = if (e.dir) -1 else e.size,
        mtime = e.mtime,
    )

    /** Locked is refused as a permission, so the list says so instead of reporting a fault. */
    private inline fun <T> guarded(path: VPath, block: () -> T): T = try {
        block()
    } catch (e: LockerVault.Locked) {
        throw VfsException.AccessDenied(path, e, unauthenticated = true)
    } catch (e: IllegalArgumentException) {
        throw VfsException.Io(path, e)
    }

    companion object {
        /** Why a write into a backup being looked inside is refused. */
        const val READ_ONLY = "A backup is read only. Copy to Locker brings files in."

        /** A place for the history: the folder something came from, without the drive's root. */
        fun placeOf(origin: String): String =
            origin.substringAfter("://").trimEnd('/').substringBeforeLast('/', "").removePrefix("/storage/emulated/0").trimStart('/')
                .ifEmpty { "the top of the drive" }
    }
}
