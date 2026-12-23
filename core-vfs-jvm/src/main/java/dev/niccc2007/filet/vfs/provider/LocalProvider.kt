package dev.niccc2007.filet.vfs.provider

import dev.niccc2007.filet.vfs.elevated.ClosedFolders
import dev.niccc2007.filet.vfs.elevated.ElevatedReach
import dev.niccc2007.filet.vfs.elevated.PrivilegedFs
import dev.niccc2007.filet.vfs.Sizing
import dev.niccc2007.filet.vfs.Capability
import dev.niccc2007.filet.vfs.ListChunks
import dev.niccc2007.filet.vfs.FileSystemProvider
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.VfsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Direct filesystem access for paths this process can touch without SAF.
 *
 * Takes its roots as a parameter rather than reaching for `Environment` itself, so the whole
 * class runs under a plain JVM unit test with a temp directory and needs no Robolectric.
 * The Android wiring lives in [AndroidStorage].
 *
 * Every call hops to [Dispatchers.IO]: a directory listing is a syscall storm and must never
 * touch the main thread.
 */
class LocalProvider(
    private val rootDirs: List<File>,
    override val scheme: String = SCHEME,
    /**
     * Where a row's metadata comes from. See [Stats] for why one call replaced seven.
     *
     * Injected rather than reached for, and defaulting to the reader that has nothing to offer.
     *
     * The platform reader is `OsStats` in `:core-vfs` and the Android wiring passes it; a
     * desktop and a unit test take this default and get the per-field `java.io.File` route.
     * That is not a degraded path off Android - the round trip through a FUSE daemon is what
     * made the per-field listing expensive there, and it is not in the way on a PC.
     *
     * The default used to BE the Android reader, which read better until this file had to
     * compile without `android.system.Os` on the classpath. A default that names a platform is
     * a default that pins the file to that platform.
     */
    private val stats: Stats = Stats.NONE,
    /**
     * Roots that can come and go while the process lives - an SD card or a USB drive plugged in
     * after launch. Asked on every [roots] call, so a drive plugged in later is a drive without a
     * restart. [rootDirs] stays the fixed list a desktop and a test hand over.
     */
    private val liveRoots: () -> List<File> = { emptyList() },
    /**
     * Elevated access's service, while it runs: it reads and writes whatever Filet's own attempt is
     * refused (`/`, system folders, other users' folders, everything as root), and Android/data and
     * Android/obb ([ClosedFolders]) up front, since Android hides other apps' folders there rather
     * than refusing. See [ElevatedReach]. Asked at every call, so it reaches the moment the service
     * starts and stops when it stops. [own] is Filet's package, whose own folders it reads itself.
     */
    private val privileged: () -> PrivilegedFs? = { null },
    private val own: String? = null,
) : FileSystemProvider {

    /** The service for [path], when [path] is a closed folder and the service runs; else null. */
    private fun elevatedFor(path: VPath): PrivilegedFs? =
        if (ClosedFolders.isClosed(path.path, own)) privileged()?.takeIf { it.running() } else null

    /** The service, while it runs: what a refused read of Filet's own is tried again through. */
    private fun service(): PrivilegedFs? = privileged()?.takeIf { it.running() }

    override fun throughElevated(path: VPath, reading: Boolean): Boolean {
        if (path.scheme != scheme) return false
        (if (reading) service() else serviceToWrite(path)) ?: return false
        if (ClosedFolders.isClosed(path.path, own)) return true
        val f = path.toFile()
        // An item is made, renamed and deleted in its folder, so the folder is what must take it.
        return if (reading) !f.canRead() else f.absoluteFile.parentFile?.canWrite() != true
    }

    /** The service for a refused write at [path]; never for the kernel's own folders ([ElevatedReach.mayWrite]). */
    private fun serviceToWrite(path: VPath): PrivilegedFs? = service()?.takeIf { ElevatedReach.mayWrite(path.path) }

    /** [path]'s entries through the service, or null when it doesn't run or refuses too. */
    private fun serviceList(path: VPath): List<VNode>? {
        val svc = service() ?: return null
        return runCatching { svc.list(path.path)?.map { it.toNode(path.path) } }.getOrNull()
    }

    /**
     * Whether Filet can tell for itself that [f] is missing: it may read and search the nearest
     * folder above it that exists (a folder not made yet is Filet's to make). Where it can't, a
     * miss is asked of the service.
     */
    private fun knowsMissing(f: File): Boolean {
        var d = f.parentFile
        while (d != null && !d.exists()) d = d.parentFile
        return d?.let { it.canRead() && it.canExecute() } ?: true
    }

    private fun PrivilegedFs.Entry.toNode(parent: String): VNode {
        val p = if (parent.endsWith("/")) parent + name else "$parent/$name"
        return VNode(path = VPath.of(scheme, p), isDir = isDir, size = if (isDir) -1L else size, mtime = mtime, hidden = name.startsWith("."))
    }

    /** A refusal from the service as the provider's own error for [path]. */
    private fun PrivilegedFs.Refused.forPath(path: VPath): VfsException = when (kind) {
        PrivilegedFs.Refused.Kind.NOT_FOUND -> VfsException.NotFound(path)
        PrivilegedFs.Refused.Kind.DENIED -> VfsException.AccessDenied(path)
        PrivilegedFs.Refused.Kind.EXISTS -> VfsException.AlreadyExists(path)
        PrivilegedFs.Refused.Kind.NOT_EMPTY -> VfsException.Unsupported("directory not empty, pass recursive=true: $path")
        else -> VfsException.Io(path, this)
    }

    private inline fun <T> viaService(path: VPath, block: () -> T): T =
        try { block() } catch (e: PrivilegedFs.Refused) { throw e.forPath(path) } catch (e: IOException) { throw VfsException.Io(path, e) }

    override val sizing: Sizing = Sizing.LOCAL

    override val capabilities: Set<Capability> = setOf(
        Capability.READ, Capability.WRITE, Capability.RENAME,
        Capability.DELETE, Capability.CREATE_DIR, Capability.RANDOM_ACCESS,
    )

    // None for a closed folder, and none, while the service runs, for anything Filet can't read
    // itself: a caller that would hand the path to java.io or to another app takes its streaming
    // route instead, through the service.
    override fun osPath(path: VPath): String? {
        if (path.scheme != scheme || ClosedFolders.isClosed(path.path, own)) return null
        if (service() == null) return path.path
        val f = File(path.path)
        val mine = if (f.exists()) f.canRead() else knowsMissing(f)
        return if (mine) path.path else null
    }

    override suspend fun roots(): List<VNode> = withContext(Dispatchers.IO) {
        (rootDirs + liveRoots()).distinctBy { it.absolutePath }.filter { it.exists() }.map { it.toNode() }
    }

    /**
     * Turn an entry into a row, or null when it cannot be described.
     *
     * The case this exists for is a DRIVE ROOT. `C:\` holds `$Recycle.Bin`,
     * `System Volume Information`, `pagefile.sys` and `hiberfil.sys`, and a stat on several of
     * those throws even from an administrator shell. A loop that lets the first one escape dies
     * part way through building the listing, so the drive root fails while every folder inside
     * it lists perfectly - which reads as "the share is broken" rather than "four entries are
     * not mine to describe".
     *
     * Leaving the entry out is the right answer rather than a compromise. A row the caller
     * cannot open, size, or read is not information, and three such rows are not worth losing
     * the other nine hundred.
     */
    private fun File.toNodeOrNull(perms: PermProbe): VNode? =
        runCatching { toNode(perms) }.getOrNull()

    override suspend fun list(path: VPath): List<VNode> = withContext(Dispatchers.IO) {
        elevatedFor(path)?.let { svc ->
            return@withContext viaService(path) {
                (svc.list(path.path) ?: throw VfsException.NotADirectory(path)).map { it.toNode(path.path) }
            }
        }
        val f = path.toFile()
        if (!f.exists()) {
            // Hidden from Filet by a folder it may not search: the service may see it.
            serviceList(path)?.let { return@withContext it }
            throw VfsException.NotFound(path)
        }
        if (!f.isDirectory) throw VfsException.NotADirectory(path)
        // listFiles() returns null on permission failure, which is indistinguishable from
        // "empty" if you are careless. Treat null as denial, because that is what it means -
        // unless the service reads it (Elevated access), or the folder is above a volume, which
        // is listed by what is known to be in it.
        val own = f.listFiles()
        if (own.isNullOrEmpty()) serviceList(path)?.let { return@withContext it }
        // android hides folders. we ask again, louder
        val kids = (if (own.isNullOrEmpty()) stepsDown(f) ?: ownFolderIn(f) ?: own else own) ?: throw VfsException.AccessDenied(path)
        // One PermProbe per listing, not one per process: a cached answer is only sound while
        // the caller's credentials and the folder's bits are the ones it was taken under, and a
        // listing is the largest span where both are certainly unchanged. Holding it longer
        // would trade a correct padlock for a syscall nobody would have noticed.
        val perms = PermProbe { p -> File(p).let { Perm(it.canRead(), it.canWrite()) } }
        kids.mapNotNull { it.toNodeOrNull(perms) }
    }

    /**
     * A listing in pieces, so a listing abandoned part way stops at the next piece. The pane draws
     * it once, whole, when it is complete; see [ListChunks].
     *
     * The directory read is not the expensive part and never was - it is one syscall and it
     * returns every name at once. The cost is the per-entry stat that turns a name into a row,
     * and that is a loop, so it is the thing that can be interrupted to hand over what it has.
     *
     * Chunk boundaries come from [ListChunks], which also decides that an ordinary folder is not
     * chunked at all. Emitting in the order `listFiles` gave them: sorting here would be a
     * guess at a spec this layer is not allowed to know, and the caller sorts anyway.
     */
    override suspend fun list(path: VPath, onChunk: suspend (List<VNode>) -> Unit) {
        if (elevatedFor(path) != null) {
            onChunk(list(path))
            return
        }
        val kids = withContext(Dispatchers.IO) {
            val f = path.toFile()
            // What only the service can read comes whole, as the closed folders do.
            val own = if (f.isDirectory) f.listFiles() else null
            if (own.isNullOrEmpty() && service() != null) {
                val through = serviceList(path)
                if (through != null) return@withContext null to through
            }
            if (!f.exists()) throw VfsException.NotFound(path)
            if (!f.isDirectory) throw VfsException.NotADirectory(path)
            ((if (own.isNullOrEmpty()) stepsDown(f) ?: ownFolderIn(f) ?: own else own) ?: throw VfsException.AccessDenied(path)) to null
        }.let { (files, through) ->
            if (through != null) {
                onChunk(through)
                return
            }
            files!!
        }
        // Empty folders still get one call, so a caller can tell "read it, it is empty" from
        // "never finished". Without this an empty folder would spin forever waiting for a chunk.
        if (kids.isEmpty()) {
            onChunk(emptyList())
            return
        }
        val perms = PermProbe { p -> File(p).let { Perm(it.canRead(), it.canWrite()) } }
        var at = 0
        for (size in ListChunks.plan(kids.size)) {
            val slice = withContext(Dispatchers.IO) {
                // The stat storm, and the reason every chunk hops to IO rather than the whole
                // loop once: yielding the thread between chunks is what lets the frame that
                // draws the previous chunk actually run.
                (at until at + size).mapNotNull { kids[it].toNodeOrNull(perms) }
            }
            at += size
            onChunk(slice)
        }
    }

    /**
     * Names only, so a count costs one readdir instead of a listing.
     *
     * `list()` here returns the child NAMES; `listFiles()` would allocate a File per entry for
     * nothing. Either way no child is statted, which is the whole saving - on a camera folder
     * that is the difference between about 200 ms and about 700 ms.
     */
    override suspend fun countChildren(path: VPath): Int? = withContext(Dispatchers.IO) {
        elevatedFor(path)?.let { svc -> return@withContext runCatching { svc.list(path.path)?.size }.getOrNull() }
        val f = path.toFile()
        if (!f.isDirectory && f.exists()) return@withContext null
        // Null, not zero: a directory that cannot be read is unknown, and an unknown count shown
        // as "0 items" is a confident lie about a folder that may be full. A folder above a volume
        // counts the steps down to the volumes (readable).
        val names = f.list()
        if (!names.isNullOrEmpty()) return@withContext names.size
        service()?.let { svc -> runCatching { svc.list(path.path)?.size }.getOrNull()?.let { return@withContext it } }
        stepsDown(f)?.size ?: names?.size
    }

    /**
     * The folders known to be in [dir] when its own listing is refused or empty and the service
     * can't read it either: the steps down to a volume ([VolumeAncestors]) and the system folders
     * Android's layout puts there ([SystemFolders]), each kept only when it exists on this phone.
     * `/` lists as `system`, `vendor`, `proc`, `storage` and the rest, and `/storage/emulated` as
     * `0`, although Android refuses both listings to every app. Null when nothing is known.
     *
     * Asked only after the listing failed or came back empty, so an ordinary folder's listing costs
     * what it did.
     */
    /**
     * Filet's own folder in Android/data or Android/obb, which Android lists as empty to every app
     * while Elevated access is off. It is Filet's own, read without any help (APK working copies
     * live there), so it is listed: the way into it from the folder above.
     */
    private fun ownFolderIn(dir: File): Array<File>? {
        val pkg = this.own ?: return null
        if (!ClosedFolders.isTop(dir.absolutePath)) return null
        return File(dir, pkg).takeIf { it.isDirectory }?.let { arrayOf(it) }
    }

    private fun stepsDown(dir: File): Array<File>? {
        val roots = (rootDirs + liveRoots()).map { it.absolutePath }
        val names = (VolumeAncestors.childrenOf(dir.absolutePath, roots) + SystemFolders.childrenOf(dir.absolutePath)).distinct()
        if (names.isEmpty()) return null
        return names.map { File(dir, it) }.filter { it.exists() }.toTypedArray().takeIf { it.isNotEmpty() }
    }

    override suspend fun stat(path: VPath): VNode? = withContext(Dispatchers.IO) {
        elevatedFor(path)?.let { svc ->
            return@withContext viaService(path) { svc.stat(path.path)?.toNode(path.path.substringBeforeLast('/').ifEmpty { "/" }) }
        }
        val f = path.toFile()
        if (f.exists()) return@withContext f.toNode()
        // Missing, or only hidden from Filet: the service tells which, where Filet can't.
        if (knowsMissing(f)) return@withContext null
        val svc = service() ?: return@withContext null
        runCatching { svc.stat(path.path)?.toNode(path.path.substringBeforeLast('/').ifEmpty { "/" }) }.getOrNull()
    }

    override suspend fun openRead(path: VPath): InputStream = withContext(Dispatchers.IO) {
        elevatedFor(path)?.let { svc -> return@withContext viaService(path) { svc.openRead(path.path) } }
        val f = path.toFile()
        if (!f.exists()) {
            if (!knowsMissing(f)) service()?.let { svc -> return@withContext viaService(path) { svc.openRead(path.path) } }
            throw VfsException.NotFound(path)
        }
        if (f.isDirectory) throw VfsException.IsADirectory(path)
        try {
            FileInputStream(f)
        } catch (e: IOException) {
            service()?.let { svc -> return@withContext viaService(path) { svc.openRead(path.path) } }
            throw VfsException.Io(path, e)
        }
    }

    // A local file seeks for free, so the ranged contract is simply true here - and saying so
    // is what lets a caller write one code path that works on a file and on a share.
    override suspend fun supportsRanges(path: VPath): Boolean = true

    override suspend fun readRange(path: VPath, from: Long, until: Long): ByteArray =
        withContext(Dispatchers.IO) {
            require(from >= 0 && until > from) { "bad range $from..$until" }
            elevatedFor(path)?.let { svc -> return@withContext viaService(path) { readThrough(svc, path, from, until) } }
            val own = try {
                java.io.RandomAccessFile(path.toFile(), "r")
            } catch (e: IOException) {
                val svc = service() ?: throw e
                return@withContext viaService(path) { readThrough(svc, path, from, until) }
            }
            own.use { raf ->
                raf.seek(from)
                val want = (until - from).coerceAtMost(raf.length() - from).toInt()
                if (want <= 0) return@use ByteArray(0)
                val buf = ByteArray(want)
                raf.readFully(buf)
                buf
            }
        }

    private fun readThrough(svc: PrivilegedFs, path: VPath, from: Long, until: Long): ByteArray =
        svc.openRead(path.path, from).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var left = until - from
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
            out.toByteArray()
        }

    override suspend fun openWrite(path: VPath, append: Boolean): OutputStream =
        withContext(Dispatchers.IO) {
            elevatedFor(path)?.let { svc -> return@withContext viaService(path) { svc.openWrite(path.path, append) } }
            val f = path.toFile()
            if (f.isDirectory) throw VfsException.IsADirectory(path)
            val parentMade = f.parentFile?.let { it.exists() || it.mkdirs() } ?: true
            val own = if (parentMade) runCatching { FileOutputStream(f, append) } else Result.failure(IOException("parent refused"))
            own.getOrElse { e ->
                // Refused to Filet: the service writes it, where a write may fall through at all.
                val svc = serviceToWrite(path)
                    ?: throw if (!parentMade) VfsException.AccessDenied(path) else VfsException.Io(path, e as? IOException ?: IOException(e))
                viaService(path) {
                    f.parent?.let { runCatching { svc.mkdirs(it) } }
                    svc.openWrite(path.path, append)
                }
            }
        }

    override suspend fun create(path: VPath, isDir: Boolean): VNode = withContext(Dispatchers.IO) {
        elevatedFor(path)?.let { svc ->
            return@withContext viaService(path) {
                if (svc.stat(path.path) != null) throw VfsException.AlreadyExists(path)
                if (isDir) svc.mkdirs(path.path) else svc.openWrite(path.path, append = false).close()
                (svc.stat(path.path) ?: throw VfsException.AccessDenied(path)).toNode(path.path.substringBeforeLast('/').ifEmpty { "/" })
            }
        }
        val f = path.toFile()
        if (f.exists()) throw VfsException.AlreadyExists(path)
        val ok = runCatching {
            if (isDir) f.mkdirs() else {
                f.parentFile?.mkdirs()
                f.createNewFile()
            }
        }.getOrElse { e -> if (serviceToWrite(path) == null) throw VfsException.Io(path, e as? IOException ?: IOException(e)) else false }
        if (!ok) {
            val svc = serviceToWrite(path) ?: throw VfsException.AccessDenied(path)
            return@withContext viaService(path) {
                if (isDir) svc.mkdirs(path.path) else {
                    f.parent?.let { runCatching { svc.mkdirs(it) } }
                    svc.openWrite(path.path, append = false).close()
                }
                (svc.stat(path.path) ?: throw VfsException.AccessDenied(path)).toNode(path.path.substringBeforeLast('/').ifEmpty { "/" })
            }
        }
        f.toNode()
    }

    override suspend fun delete(path: VPath, recursive: Boolean) = withContext(Dispatchers.IO) {
        elevatedFor(path)?.let { svc -> return@withContext viaService(path) { svc.delete(path.path, recursive) } }
        val f = path.toFile()
        if (!f.exists()) {
            if (!knowsMissing(f)) serviceToWrite(path)?.let { svc -> return@withContext viaService(path) { svc.delete(path.path, recursive) } }
            throw VfsException.NotFound(path)
        }
        try {
            if (f.isDirectory && !recursive) {
                val empty = f.list()?.isEmpty() ?: throw VfsException.AccessDenied(path)
                if (!empty) throw VfsException.Unsupported("directory not empty, pass recursive=true: $path")
            }
            f.deleteRecursivelyOrThrow(path)
        } catch (e: VfsException.AccessDenied) {
            // What Filet was refused (part way through a folder, too), the service finishes.
            val svc = serviceToWrite(path) ?: throw e
            viaService(path) { svc.delete(path.path, recursive) }
        }
    }

    override suspend fun rename(path: VPath, newName: String): VNode = withContext(Dispatchers.IO) {
        require(!newName.contains('/') && newName.isNotBlank()) { "invalid name: $newName" }
        elevatedFor(path)?.let { svc ->
            val parent = path.path.substringBeforeLast('/').ifEmpty { "/" }
            val to = parent.trimEnd('/') + "/" + newName
            return@withContext viaService(path) {
                svc.rename(path.path, to)
                (svc.stat(to) ?: throw VfsException.NotFound(path)).toNode(parent)
            }
        }
        val f = path.toFile()
        if (!f.exists()) throw VfsException.NotFound(path)
        val target = File(f.parentFile, newName)
        // Case-only renames are a real operation on case-sensitive filesystems and a no-op
        // trap on case-insensitive ones; refusing an existing DIFFERENT file is the honest guard.
        if (target.exists() && target.absolutePath != f.absolutePath) {
            throw VfsException.AlreadyExists(pathOf(target))
        }
        if (!f.renameTo(target)) {
            val svc = serviceToWrite(path) ?: throw VfsException.AccessDenied(path)
            return@withContext viaService(path) {
                svc.rename(f.path, target.path)
                (svc.stat(target.path) ?: throw VfsException.NotFound(path)).toNode(f.parent ?: "/")
            }
        }
        target.toNode()
    }

    override suspend fun moveWithin(from: VPath, to: VPath): VNode? = withContext(Dispatchers.IO) {
        // Either end in a closed folder: the service renames, wherever the other end is, since it
        // reaches both. Bug identified here: a move with only one end in Android/data was handed
        // back as "can't move in place". A move turned that into a copy and a delete, and the bin,
        // which never copies, refused it: deleting a file there said it could not go to the bin.
        if (elevatedFor(from) != null || elevatedFor(to) != null) {
            val svc = serviceToWrite(from)?.takeIf { ElevatedReach.mayWrite(to.path) } ?: return@withContext null
            return@withContext renameThrough(svc, from, to)
        }
        val src = from.toFile()
        val dst = to.toFile()
        if (!src.exists()) throw VfsException.NotFound(from)
        if (dst.exists()) throw VfsException.AlreadyExists(to)
        dst.parentFile?.mkdirs()
        // renameTo fails across mount points (internal -> SD). Returning null tells Vfs to
        // fall back to copy-then-delete rather than reporting a move that did not happen. A
        // refusal is tried through the service first, where a write may fall through.
        if (src.renameTo(dst)) return@withContext dst.toNode()
        val through = serviceToWrite(from)?.takeIf { ElevatedReach.mayWrite(to.path) }
        if (through != null) return@withContext renameThrough(through, from, to)
        moveSaysWhy(src, dst, from)
    }

    /**
     * The move `renameTo` would not make, asked again of the call that says why. Another volume is
     * null, so the caller copies and deletes. The item itself refused (open in another program, or
     * kept by the system) is [VfsException.AccessDenied] with the reason: copying it and then failing
     * the delete would leave it in both places, and the copy is what a phone deleting a file on a
     * PC's share found in the bin's folder. Atomic, so another volume fails here rather than being
     * copied with no progress and no Stop.
     */
    private fun moveSaysWhy(src: File, dst: File, from: VPath): VNode? = try {
        java.nio.file.Files.move(src.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        dst.toNode()
    } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
        null
    } catch (e: java.nio.file.FileSystemException) {
        when (DeleteRefused.kindOf(e)) {
            DeleteRefused.Kind.IN_USE, DeleteRefused.Kind.DENIED -> throw VfsException.AccessDenied(from, DeleteRefused.of(src, e))
            else -> null
        }
    } catch (e: IOException) {
        null
    }

    /**
     * [from] renamed to [to] by the service. A missing source or a taken name is said as such, as
     * Filet's own rename says it; any other refusal (another volume, where a rename can't reach)
     * is null, so a move copies and deletes instead.
     */
    private fun renameThrough(svc: PrivilegedFs, from: VPath, to: VPath): VNode? {
        try {
            svc.rename(from.path, to.path)
        } catch (e: PrivilegedFs.Refused) {
            when (e.kind) {
                PrivilegedFs.Refused.Kind.NOT_FOUND -> throw VfsException.NotFound(from)
                PrivilegedFs.Refused.Kind.EXISTS -> throw VfsException.AlreadyExists(to)
                else -> return null
            }
        } catch (e: IOException) {
            return null
        }
        return runCatching { svc.stat(to.path) }.getOrNull()?.toNode(to.path.substringBeforeLast('/').ifEmpty { "/" })
    }

    override suspend fun freeSpace(path: VPath): Long? = withContext(Dispatchers.IO) {
        runCatching { path.toFile().usableSpace }.getOrNull()
    }

    // `usableSpace` above, `totalSpace` here - deliberately not `freeSpace`. usable subtracts
    // the reserved blocks an unprivileged app genuinely cannot touch, so used = total - usable
    // matches what the system Storage screen shows.
    override suspend fun totalSpace(path: VPath): Long? = withContext(Dispatchers.IO) {
        runCatching { path.toFile().totalSpace.takeIf { it > 0 } }.getOrNull()
    }

    // ── helpers ──

    private fun VPath.toFile(): File {
        require(scheme == this@LocalProvider.scheme) { "wrong provider for $this" }
        return File(fileString(path))
    }

    private fun pathOf(f: File): VPath = VPath.of(scheme, f.absolutePath.replace('\\', '/'))

    /**
     * One row.
     *
     * @param perms a probe cache shared across a listing, or null for a one-off stat where
     *   there is nothing to share it with.
     *
     * Takes the single-stat route when it can and the old per-field route when it cannot. The
     * fallback is not dead weight: it is what runs under a JVM unit test, and it is what runs
     * for an entry that genuinely cannot be statted, such as a dangling symlink whose name
     * should still appear in the list.
     */
    private fun File.toNode(perms: PermProbe? = null): VNode {
        val st = stats.of(absolutePath)
        if (st == null) return toNodeByField()
        val dir = StatFacts.isDir(st.mode)
        val perm = perms?.of(absolutePath, st) ?: Perm(canRead(), canWrite())
        return VNode(
            path = pathOf(this),
            isDir = dir,
            size = if (dir) -1L else st.size,
            mtime = st.mtimeMillis,
            readable = perm.readable,
            writable = perm.writable,
            hidden = name.startsWith("."),
            inode = st.ino,
        )
    }

    /**
     * A row built the original way, one syscall per field.
     *
     * `stat` and not `lstat`, which is a change from what this used to do and is the point of
     * saying so here. The inode used to come from `lstat` - the link itself - while the size,
     * the type and the time all came from accessors that follow the link to its target. Those
     * two halves described different files whenever a symlink was involved. Following
     * throughout matches what the list has always shown and what a tap has always opened.
     */
    private fun File.toNodeByField() = VNode(
        path = pathOf(this),
        isDir = isDirectory,
        size = if (isDirectory) -1L else length(),
        mtime = lastModified(),
        readable = canRead(),
        writable = canWrite(),
        hidden = name.startsWith("."),
        /**
         * No inode on this route, which is the documented "the backend has none" value every
         * reader of [VNode.inode] already handles for archives and network shares.
         *
         * This used to call `android.system.Os.lstat` directly, and two things were wrong with
         * it. The compile-time one is that naming `android.system.Os` in this file is what
         * stopped it being shared with a desktop build at all. The behavioural one was already
         * written down three lines above and contradicted by the call: this route follows
         * symlinks throughout, deliberately, and `lstat` reports the LINK's inode - so the one
         * case where it returned anything useful was the one case where the number described a
         * different file from every other field in the row.
         *
         * Nothing else is lost. Getting here means [Stats] answered null, and on a device that
         * means `stat` failed for this path; where it succeeds the inode comes from `st_ino` on
         * the fast route above, which is where every real listing goes.
         */
        inode = 0L,
    )

    /** Like deleteRecursively, but reports failure instead of returning a cheerful false. */
    /**
     * Delete this, and everything in it for a folder, or throw saying which file stopped it.
     *
     * Bug identified here: `File.delete` answers only true or false, so a refusal became a bare
     * "access denied" and a network drive reported an IO error. On Windows a file open in
     * another program (a torrent client seeding it, a player) cannot be deleted, nor can a
     * read-only one. The reason is kept now ([DeleteRefused]), and a read-only file on Windows
     * has the flag cleared and is tried again, since deleting it is what was asked.
     */
    private fun File.deleteRecursivelyOrThrow(path: VPath) {
        if (isDirectory && !java.nio.file.Files.isSymbolicLink(toPath())) {
            listFiles()?.forEach { it.deleteRecursivelyOrThrow(path) }
        }
        try {
            java.nio.file.Files.deleteIfExists(toPath())
        } catch (e: java.nio.file.AccessDeniedException) {
            if (File.separatorChar == '\\' && clearReadOnly()) {
                try {
                    java.nio.file.Files.deleteIfExists(toPath()); return
                } catch (again: java.io.IOException) {
                    // even the big guns said no
                    throw VfsException.AccessDenied(path, DeleteRefused.of(this, again))
                }
            }
            throw VfsException.AccessDenied(path, DeleteRefused.of(this, e))
        } catch (e: java.nio.file.DirectoryNotEmptyException) {
            throw VfsException.AccessDenied(path, DeleteRefused.of(this, e))
        } catch (e: java.io.IOException) {
            throw VfsException.AccessDenied(path, DeleteRefused.of(this, e))
        }
    }

    /** Clears Windows' read-only flag; true when it was set and is now cleared. */
    private fun File.clearReadOnly(): Boolean = runCatching {
        val p = toPath()
        if (java.nio.file.Files.getAttribute(p, "dos:readonly") != true) return false
        java.nio.file.Files.setAttribute(p, "dos:readonly", false)
        true
    }.getOrDefault(false)

    companion object {
        const val SCHEME = "local"

        private val DRIVE_ROOT = Regex("^/[A-Za-z]:$")

        /**
         * The string a VPath's file is opened by.
         *
         * Bug identified here: normalising a path drops a root's trailing slash, so `D:/` became
         * `/D:`, and Windows reads a drive letter with no separator as drive-relative - the
         * current folder on that drive, which is wherever the program was started. A share of a
         * whole drive listed the desktop tool's own jar. A bare drive letter here always means
         * the drive's root, so it gets its separator back. Off Windows nothing changes.
         */
        internal fun fileString(path: String, windows: Boolean = File.separatorChar == '\\'): String =
            if (windows && DRIVE_ROOT.matches(path)) path.substring(1) + "\\" else path
    }
}
