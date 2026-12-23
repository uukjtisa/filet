package dev.niccc2007.filet.vfs.provider

import dev.niccc2007.filet.vfs.Sizing
import dev.niccc2007.filet.vfs.Capability
import dev.niccc2007.filet.vfs.FileSystemProvider
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.VfsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * An archive browsed as a directory tree: zip, tar, the tar-plus-compressor family, 7z, and a
 * single compressed file - and written into like one.
 *
 * Addressing: `zip:///path/to/archive.tar.gz!/inner/path`. The `!` separator is the JAR-URL
 * convention and keeps both halves readable in a breadcrumb. The scheme stays `zip` even for a
 * tar, because it is the *mount* that is being named and every pinned shortcut and saved tab
 * already spells it that way - renaming it to be tidier would break all of them.
 *
 * Which formats, and what each one costs, is [Archives] and `ArchiveReaders.kt`.
 *
 * ## Writing
 *
 * An archive is a folder everywhere, so a paste, a drop, a new folder, a delete and a rename
 * work inside one as they do anywhere - each as an [EditOp], carried out by [ArchiveCommit], the
 * same road an edited member's save takes. Inside a [batch] the edits wait and are written in one
 * rewrite when it ends, all of them or none; outside one, each is written as it is made. What a
 * format allows is [ArchiveWrites], and [writeRefusal] says why when the answer is no, before
 * anything is copied.
 *
 * @param stagedUnder folders whose archives are copies of a file that lives elsewhere - a remote
 *   file staged so its zip reader can seek. Writing into one would change the copy and not the
 *   file, so it is refused.
 * @param ranged zips on another device read where they lie, through a stand-in file. Read-only
 *   for the same reason as a staged copy: see [RangedMounts].
 * @param splitEdits where a change inside a split set is asked about first (Merge first, or
 *   Rebuild the parts); the default refuses, leaving the set as it was. See [SplitTools].
 */
class ArchiveProvider(
    private val stagedUnder: () -> List<String> = { emptyList() },
    private val ranged: RangedMounts = RangedMounts.NONE,
    private val splitEdits: SplitEditHost = SplitEditHost.NONE,
    /** Where an encrypted archive's password comes from. See [ArchiveKeys]. */
    private val keys: ArchiveKeys = ArchiveKeys.NONE,
) : FileSystemProvider {

    override val scheme: String = SCHEME
    override val sizing: Sizing = Sizing.CONTAINER
    override val capabilities: Set<Capability> = setOf(Capability.READ)

    override fun capabilitiesFor(path: VPath): Set<Capability> {
        val host = File(split(path).first)
        if (writeRefusal(path) != null) return capabilities
        return ArchiveWrites.capabilities(ArchiveWrites.kindOf(Archives.of(formatName(host))))
    }

    /** The name the archive's format is read from: a split set's own name, not its part's. */
    private fun formatName(host: File): String = if (ranged.holds(host)) host.name else Sets.of(host)?.archiveName ?: host.name

    override fun writeRefusal(path: VPath): String? {
        val host = File(split(path).first)
        // First, and from the path alone: this is asked every time a menu is drawn, and a
        // stand-in's bytes are on another device.
        if (ranged.holds(host)) return RANGED
        // A split set: writable when it is whole and of a kind Filet writes. Every change is asked
        // about before it is written (Merge first, or Rebuild the parts); see [commitOps].
        Sets.of(host)?.let { set ->
            set.refusal("changed")?.let { return it }
            val name = set.archiveName
            if (Archives.of(name) == null) return "Filet can't tell what kind of archive ${set.setName} is, so it opens it read-only."
            ArchiveWrites.formatRefusal(name)?.let { return it }
            if (ArchiveWrites.kindOf(Archives.of(name)) == ArchiveWrites.Kind.STREAM) {
                return "A ${Archives.of(name)?.label} file holds exactly one file, so Filet can't add, remove or rename anything in it."
            }
            ArchiveWrites.stagedRefusal(host, stagedUnder())?.let { return it }
            return null
        }
        // Opened by its bytes under some other name: readable, and kept read-only, because the
        // writers choose what to write from the name and this name names nothing.
        if (Archives.of(host.name) == null) {
            formatOfFile(host)?.let { f ->
                return "${host.name} is a ${f.label} file under another name, so Filet opens it read-only. " +
                    "Rename it to .${f.extensions.first()} to change what is inside."
            }
        }
        ArchiveWrites.formatRefusal(host.name)?.let { return it }
        if (ArchiveWrites.kindOf(Archives.of(host.name)) == ArchiveWrites.Kind.STREAM) {
            val label = Archives.of(host.name)?.label ?: "compressed"
            return "A $label file holds exactly one file, so Filet can replace it but not add, remove or rename anything in it."
        }
        ArchiveWrites.stagedRefusal(host, stagedUnder())?.let { return it }
        return Refusals.of(host)
    }

    override suspend fun roots(): List<VNode> = emptyList()

    override suspend fun list(path: VPath): List<VNode> = withContext(Dispatchers.IO) {
        val (archive, inner) = split(path)
        val tree = treeOf(archive, path)
        val writable = Capability.WRITE in capabilitiesFor(path)
        // Implicit folders, and which entry wins a name, are [ArchiveTree]'s rules.
        tree.children(inner).map { c -> VNode(path.child(c.name), c.isDir, c.size, c.mtime, writable = writable, encrypted = c.encrypted) }
    }

    override suspend fun stat(path: VPath): VNode? = withContext(Dispatchers.IO) {
        val (archive, inner) = split(path)
        if (inner.isEmpty()) {
            val f = File(archive)
            if (!f.isFile) recover(f)
            return@withContext if (f.isFile) VNode(path, true, -1L, f.lastModified()) else null
        }
        val tree = treeOf(archive, path)
        val writable = Capability.WRITE in capabilitiesFor(path)
        tree.member(inner)?.let {
            return@withContext VNode(path, it.isDir, it.size, it.mtime, writable = writable, encrypted = it.encrypted)
        }
        if (tree.isFolder(inner)) {
            VNode(path, isDir = true, size = -1L, mtime = 0L, writable = writable)
        } else null
    }

    override suspend fun openRead(path: VPath): InputStream = withContext(Dispatchers.IO) {
        val (archive, inner) = split(path)
        // A file put in this batch and not yet written is read from where it waits.
        pending(archive)?.spoolOf(inner)?.let { return@withContext File(it).inputStream() }
        val set = setOf(File(archive))
        val leaf = inner.substringAfterLast('/')
        // Out of a set opened with a part missing, a member that fails is most likely stored in
        // that part, and is said so.
        val missing = set?.memberUnreadable(leaf)
        // An encrypted member is read with the archive's password, asked for the first time a
        // file in it is opened. Listing never asks: see ArchiveKeys. A zip read where it lies on
        // another device has no reader that decrypts, so it is not asked for there: the read
        // below says to copy the zip over instead.
        if (treeOf(archive, path).member(inner)?.encrypted == true && !ranged.holds(File(archive))) {
            return@withContext DamageAware(openSealed(archive, path, inner, set, missing), leaf, missing)
        }
        val reader = readerOf(archive, path, set)
        val stream = runCatching { reader.open(inner) }.getOrElse {
            throw VfsException.Io(path, if (missing != null && it !is VfsException) ArchiveUnreadable(missing, it) else it)
        }
        // A read that fails part way through a member is damage to that member, said so.
        DamageAware(stream ?: throw VfsException.NotFound(path), leaf, missing)
    }

    /**
     * An encrypted member, read with [archive]'s password: the held one, or asked for. A wrong
     * one is forgotten and asked for again, saying so; Cancel opens nothing.
     */
    private suspend fun openSealed(
        archive: String,
        path: VPath,
        inner: String,
        set: MultiPartOpen.Resolution?,
        missing: String?,
    ): InputStream {
        var wrong = false
        while (true) {
            val password = keys.passwordFor(archive, "to open ${path.name}", wrong)
                ?: throw VfsException.Unsupported("Nothing was opened: ${File(archive).name} needs its password.")
            try {
                prove(archive, path, set, password)
                return readerOf(archive, path, set, password).open(inner) ?: throw VfsException.NotFound(path)
            } catch (e: VfsException) {
                throw e
            } catch (e: Exception) {
                if (!ZipLocks.isWrong(e)) throw VfsException.Io(path, if (missing != null) ArchiveUnreadable(missing, e) else e)
                rejected(archive)
                wrong = true
            } finally {
                // The reader has made its key by now; the provider keeps no copy.
                password.fill('\u0000')
            }
        }
    }

    /**
     * A 7z whose names are encrypted ("Encrypt file names" in 7-Zip): nothing in it can be listed
     * without the password, so this is the one way into an archive that asks on the way in. The
     * listing is dropped with the password ([forget]).
     */
    private suspend fun sealedTree(archive: String, path: VPath, set: MultiPartOpen.Resolution?): ArchiveTree {
        val host = File(archive)
        var wrong = false
        while (true) {
            val password = keys.passwordFor(archive, "to see what is inside", wrong)
                ?: throw VfsException.Unsupported("${host.name} hides even its file names behind its password, so nothing in it is shown without it.")
            try {
                return listings.of(host, set?.stamp.orEmpty()) { readerOf(archive, path, set, password).members() }
            } catch (e: Exception) {
                if (!ZipLocks.isWrong(e)) throw if (e is VfsException) e else VfsException.Io(path, e)
                rejected(archive)
                wrong = true
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /**
     * The password a change inside [archive] is written with, or null when nothing in it is
     * encrypted. Proven before anything is rewritten ([prove]): a wrong password found half way
     * through a rewrite would leave new files sealed with a password the rest do not open with.
     */
    private suspend fun passwordToChange(path: VPath, archive: String): CharArray? {
        if (treeOf(archive, path).members.none { it.encrypted && !it.isDir }) return null
        val set = setOf(File(archive))
        var wrong = false
        while (true) {
            val password = keys.passwordFor(archive, "to change what is inside", wrong)
                ?: throw VfsException.Unsupported("Nothing was changed: ${File(archive).name} needs its password.")
            try {
                prove(archive, path, set, password, strict = true)
                return password
            } catch (e: Exception) {
                password.fill('\u0000')
                if (!ZipLocks.isWrong(e)) throw if (e is VfsException) e else VfsException.Io(path, e)
                rejected(archive)
                wrong = true
            }
        }
    }

    /**
     * The archives whose password has been read through to a check, each by a salted hash of
     * that password, so a held one is proven once per visit and a different one again. Dropped
     * with a rejected password and by [forget].
     */
    private val proven = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val provenSalt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }

    private fun provenKey(password: CharArray): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(provenSalt)
        for (c in password) {
            md.update((c.code ushr 8).toByte())
            md.update(c.code.toByte())
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun rejected(archive: String) {
        proven.remove(archive)
        keys.reject(archive)
    }

    /**
     * Proves [password] opens [archive], by reading its smallest encrypted file through to the
     * check at its end. Bug identified here: a zip's own check of a password is a short verifier
     * read before the first byte, and ZipCrypto's is one byte, so one wrong password in 256 passed
     * it. That one was held as right, and every file then failed at its end as an IO error, with
     * no way back to the question. Only zips: a 7z reader proves its own stream as it opens it,
     * and its smallest file can sit at the end of a solid block that would be unpacked whole.
     *
     * A failure that is not the password's (damage in that one small file) does not stop the file
     * asked for from being opened, unless [strict]: a change rewrites every file, so damage
     * anywhere is the change's business.
     */
    private suspend fun prove(archive: String, path: VPath, set: MultiPartOpen.Resolution?, password: CharArray, strict: Boolean = false) {
        val key = provenKey(password)
        if (proven[archive] == key) return
        val probe = treeOf(archive, path).members.filter { it.encrypted && !it.isDir }.minByOrNull { it.size.coerceAtLeast(0L) } ?: return
        withContext(Dispatchers.IO) {
            val reader = readerOf(archive, path, set, password)
            if (reader !is ZipReader && reader !is SplitZipReader) return@withContext
            try {
                reader.open(probe.name)?.use { s ->
                    val buf = ByteArray(64 * 1024)
                    while (s.read(buf) >= 0) Unit
                }
            } catch (e: Exception) {
                if (strict || ZipLocks.isWrong(e)) throw e
                return@withContext
            }
            proven[archive] = key
        }
    }

    /**
     * Drop everything kept about [archive]: its listing, its members, its refusals. For an archive
     * whose password has just been forgotten, so a listing that needed it (a 7z with encrypted
     * names) is not shown again without it.
     */
    fun forget(archive: String) {
        proven.remove(archive)
        val host = File(archive)
        listings.forget(host)
        MemberCache.forget(host)
        Refusals.forget(host)
    }

    /**
     * What was wrong with the archive [path] is in, when it was read anyway: the note above its
     * listing. Known once the archive has been listed, which is what showing it does first.
     */
    override fun notice(path: VPath): String? {
        if (path.scheme != SCHEME) return null
        val host = File(runCatching { split(path).first }.getOrNull() ?: return null)
        val set = setOf(host)
        // A joined set was read from its join, which is where its damage was found.
        val read = set?.join?.let { JoinedSets.peek(set.setName ?: host.name, it, set.fill) } ?: set?.openWith ?: host
        // A part missing first, then what reading found.
        return listOfNotNull(set?.warning, ArchiveDamage.of(read)?.sentence()).joinToString(" ").ifEmpty { null }
    }

    /** The set [host] is a part of; null for a zip read from another device, whose file is a note. */
    private fun setOf(host: File): MultiPartOpen.Resolution? =
        if (ranged.holds(host)) null else runCatching { MultiPartOpen.resolve(host) }.getOrNull()

    // ── front to back ──

    /** A file in an archive, by its path inside it and the size its header gives. */
    data class Held(val name: String, val size: Long)

    /** Every file in the archive [path] is in, in the order it holds them. */
    suspend fun filesIn(path: VPath): List<Held> = withContext(Dispatchers.IO) {
        treeOf(split(path).first, path).members.filter { !it.isDir }.map { Held(it.name, it.size) }
    }

    /**
     * Every file in the archive [path] is in, front to back in one pass: see [ArchiveReader.sweep].
     *
     * For a reader that wants them in turn, where [openRead] would unpack a solid archive again for
     * each. Its password is asked for by the same question, and proven before the first file is
     * handed over.
     *
     * @param reason the end of the sentence the question asks: "to read Issue 1.cb7".
     */
    suspend fun sweep(path: VPath, reason: String, visit: (String, InputStream?, Throwable?) -> Boolean) = withContext(Dispatchers.IO) {
        val archive = split(path).first
        val set = setOf(File(archive))
        val probe = treeOf(archive, path).members.firstOrNull { it.encrypted && !it.isDir }
        if (probe == null) {
            readerOf(archive, path, set).sweep(visit)
            return@withContext
        }
        var wrong = false
        while (true) {
            val password = keys.passwordFor(archive, reason, wrong)
                ?: throw VfsException.Unsupported("Nothing was opened: ${File(archive).name} needs its password.")
            try {
                prove(archive, path, set, password)
                val reader = readerOf(archive, path, set, password)
                // A 7z has no check of a password but its own bytes: see [proven].
                reader.open(probe.name)?.close()
                reader.sweep(visit)
                return@withContext
            } catch (e: Exception) {
                if (!ZipLocks.isWrong(e)) throw e
                rejected(archive)
                wrong = true
            } finally {
                password.fill('\u0000')
            }
        }
    }

    // ── writing ──

    override suspend fun openWrite(path: VPath, append: Boolean): OutputStream {
        if (append) throw VfsException.Unsupported("Filet cannot add to the end of a file inside an archive.")
        val (archive, inner) = split(path)
        refuseWrite(path, inner)
        val session = pending(archive)
        val spool = withContext(Dispatchers.IO) { Spool.create() }
        return object : FilterOutputStream(spool.outputStream().buffered()) {
            private var closed = false
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                if (closed) return
                closed = true
                super.close()
                val op = EditOp.Put(inner, spool.absolutePath, spool.length())
                // close() is not a suspend function, and outside a batch this is where the write
                // happens; Vfs calls it on the IO dispatcher.
                if (session != null) session.add(path, op, spool) else runBlocking { commitNow(path, archive, op, spool) }
            }
        }
    }

    override suspend fun create(path: VPath, isDir: Boolean): VNode {
        val (archive, inner) = split(path)
        refuseWrite(path, inner)
        if (isDir) {
            record(path, archive, EditOp.Mkdir(inner))
        } else {
            val spool = withContext(Dispatchers.IO) { Spool.create() }
            record(path, archive, EditOp.Put(inner, spool.absolutePath, 0L), spool)
        }
        return VNode(path, isDir, if (isDir) -1L else 0L, System.currentTimeMillis())
    }

    override suspend fun delete(path: VPath, recursive: Boolean) {
        val (archive, inner) = split(path)
        refuseWrite(path, inner)
        record(path, archive, EditOp.Delete(inner))
    }

    override suspend fun rename(path: VPath, newName: String): VNode {
        if (newName.isBlank() || newName.contains('/')) throw VfsException.Unsupported("invalid name: $newName")
        val (archive, inner) = split(path)
        refuseWrite(path, inner)
        val parent = inner.substringBeforeLast('/', "")
        val to = if (parent.isEmpty()) newName else "$parent/$newName"
        val isDir = stat(path)?.isDir ?: throw VfsException.NotFound(path)
        record(path, archive, EditOp.Rename(inner, to))
        return VNode(path.parent?.child(newName) ?: path, isDir, -1L, System.currentTimeMillis())
    }

    /** A move from one place in an archive to another in the same archive is a rename of its path. */
    override suspend fun moveWithin(from: VPath, to: VPath): VNode? {
        val (a, innerFrom) = split(from)
        val (b, innerTo) = split(to)
        if (a != b || innerFrom.isEmpty() || innerTo.isEmpty()) return null
        refuseWrite(from, innerFrom)
        val isDir = stat(from)?.isDir ?: throw VfsException.NotFound(from)
        record(from, a, EditOp.Rename(innerFrom, innerTo))
        return VNode(to, isDir, -1L, System.currentTimeMillis())
    }

    /**
     * Everything in [block] as one rewrite of the archive [path] is in, written when it ends.
     *
     * All or none: an edit refused part way, a failure, or a Stop leaves the archive exactly as
     * it was and nothing of the batch in it.
     */
    override suspend fun <T> batch(path: VPath, onCommit: (Float) -> Unit, block: suspend () -> T): T {
        if (path.scheme != SCHEME) return block()
        val (archive, _) = split(path)
        // Already inside one for this archive: the edits join it.
        if (coroutineContext[Batch]?.sessions?.containsKey(archive) == true) return block()
        val host = File(archive)
        val session = withContext(Dispatchers.IO) {
            recover(host)
            // Refused before anything is read or copied: a refusal found after the copy is work
            // thrown away. An encrypted archive's password is asked for here too, for the same
            // reason, and held, so the commit at the end finds it proven.
            writeRefusal(path)?.let { throw VfsException.Unsupported(it) }
            passwordToChange(path, archive)?.fill('\u0000')
            Session(host, membersOf(archive, path))
        }
        val sessions = HashMap(coroutineContext[Batch]?.sessions.orEmpty())
        sessions[archive] = session
        try {
            val result = withContext(Batch(sessions)) { block() }
            if (session.ops.isNotEmpty()) {
                val ctx = coroutineContext
                commitOps(path, host, session.ops, onCommit) { !ctx.isActive }
            }
            return result
        } finally {
            session.discard()
        }
    }

    private fun refuseWrite(path: VPath, inner: String) {
        if (inner.isEmpty()) throw VfsException.Unsupported("That is the archive itself, not something inside it.")
        writeRefusal(path)?.let { throw VfsException.Unsupported(it) }
    }

    private suspend fun pending(archive: String): Session? = coroutineContext[Batch]?.sessions?.get(archive)

    /** Into the open batch for this archive, or written now when there is none. */
    private suspend fun record(path: VPath, archive: String, op: EditOp, spool: File? = null) {
        val session = pending(archive)
        if (session != null) session.add(path, op, spool)
        else commitNow(path, archive, op, spool)
    }

    private suspend fun commitNow(path: VPath, archive: String, op: EditOp, spool: File?) {
        try {
            val ctx = coroutineContext
            commitOps(path, File(archive), listOf(op), {}) { !ctx.isActive }
        } finally {
            spool?.delete()
        }
    }

    /**
     * The one door every change takes: [commit] for one archive file; for a split set, the
     * question first and then the choice.
     *
     * A split set cannot be changed in place by any format here: a renamed member changes the
     * length of its header, every byte after it moves, and the parts are cut at fixed offsets.
     * So the change is either made in a merged copy (the recommended answer, which leaves one
     * ordinary archive) or the set is rebuilt and swapped in part by part. Asked once per batch,
     * with the change, the size and the free space, because the cost scales with the set and not
     * with the change.
     */
    private suspend fun commitOps(path: VPath, host: File, ops: List<EditOp>, onCommit: (Float) -> Unit, cancelled: () -> Boolean) {
        // An encrypted zip's password, proven before anything is rewritten and blanked after:
        // kept files are copied as they are, new ones sealed with it. See ArchiveCommit.
        val password = passwordToChange(path, split(path).first)
        try {
            commitSealed(path, host, ops, onCommit, cancelled, password)
        } finally {
            password?.fill('\u0000')
        }
    }

    private suspend fun commitSealed(
        path: VPath,
        host: File,
        ops: List<EditOp>,
        onCommit: (Float) -> Unit,
        cancelled: () -> Boolean,
        password: CharArray?,
    ) {
        val set = withContext(Dispatchers.IO) { Sets.of(host) }
        if (set == null) {
            withContext(Dispatchers.IO) { commit(path, host, ops, onCommit, cancelled, password) }
            return
        }
        writeRefusal(path)?.let { throw VfsException.Unsupported(it) }
        val ask = SplitEditAsk(set, SplitTools.describe(ops), SplitTools.editNeeds(set), set.dir.usableSpace)
        val choice = splitEdits.ask(ask)
            ?: throw VfsException.Unsupported("Nothing was changed: ${set.archiveName} was left as it was.")
        withContext(Dispatchers.IO) {
            try {
                when (choice) {
                    SplitEditChoice.MERGE_FIRST -> {
                        val into = File(set.dir, SplitTools.freeName(set.dir, set.archiveName))
                        SplitTools.merge(set, into, deleteParts = false, progress = { onCommit(it * 0.5f) }, cancelled = cancelled, password = password)
                        ArchiveCommit.run(into, ops, { onCommit(0.5f + it * 0.5f) }, cancelled, password)
                        splitEdits.merged(set.partPaths, into.absolutePath)
                    }
                    SplitEditChoice.REBUILD -> SplitTools.rebuild(set, ops, onCommit, cancelled, password)
                }
            } catch (e: PlanException) {
                throw planFailure(path, e)
            } catch (e: IOException) {
                throw VfsException.Io(path, e)
            } finally {
                Sets.forget()
                for (p in set.parts) {
                    Refusals.forget(p)
                    listings.forget(p)
                }
            }
        }
    }

    private fun commit(
        path: VPath,
        host: File,
        ops: List<EditOp>,
        onCommit: (Float) -> Unit,
        cancelled: () -> Boolean,
        password: CharArray? = null,
    ) {
        writeRefusal(path)?.let { throw VfsException.Unsupported(it) }
        try {
            ArchiveCommit.run(host, ops, onCommit, cancelled, password)
        } catch (e: PlanException) {
            throw planFailure(path, e)
        } catch (e: IOException) {
            throw VfsException.Io(path, e)
        } finally {
            Refusals.forget(host)
            listings.forget(host)
        }
    }

    /**
     * The edits waiting for one archive in a [batch], checked as they arrive against the archive
     * as it will be, so a clash is refused at the item that caused it.
     */
    private inner class Session(val host: File, base: List<Member>) {
        private val baseMembers = base
        private val plan = ArchivePlan.State(base)
        val ops = ArrayList<EditOp>()
        private val spools = ArrayList<File>()

        /**
         * The batch's archive as a tree, built once per edit rather than once per look.
         *
         * Bug identified here: every stat inside a batch built the whole tree again from every
         * member, and adding one file looks at the archive three or four times (its name, the
         * copy's own checks, the result), so a paste of a few dozen files into an archive of
         * tens of thousands was seconds of CPU before the rewrite began. The tree is read-only
         * once built, so it is kept until the next edit changes what it would say.
         */
        private var tree: ArchiveTree? = null

        @Synchronized
        fun add(path: VPath, op: EditOp, spool: File?) {
            spool?.let { spools += it }
            val format = Archives.of(formatName(host))
            ArchiveWrites.opRefusal(ArchiveWrites.kindOf(format), format?.label ?: "this", baseMembers, op)
                ?.let { throw VfsException.Unsupported(it) }
            try {
                plan.add(op)
            } catch (e: PlanException) {
                throw planFailure(path, e)
            }
            ops += op
            tree = null
        }

        @Synchronized
        fun tree(): ArchiveTree = tree ?: ArchiveTree(members()).also { tree = it }

        @Synchronized
        fun members(): List<Member> = ArchivePlan.view(baseMembers, plan.outcomes, System.currentTimeMillis())

        @Synchronized
        fun spoolOf(inner: String): String? =
            (plan.outcomes.firstOrNull { it.name == inner } as? Outcome.Fresh)?.spool

        @Synchronized
        fun discard() {
            spools.forEach { it.delete() }
            spools.clear()
        }
    }

    private class Batch(val sessions: Map<String, Session>) : AbstractCoroutineContextElement(Batch) {
        companion object Key : CoroutineContext.Key<Batch>
    }

    private fun planFailure(path: VPath, e: PlanException): VfsException = when (e.why) {
        PlanException.Why.NOT_FOUND -> VfsException.NotFound(path)
        PlanException.Why.EXISTS -> VfsException.AlreadyExists(path)
        PlanException.Why.REFUSED -> VfsException.Unsupported(e.message ?: "That cannot go there.")
    }

    /** A swap killed part way, put right before the archive is read or written. See [ArchiveSwap]. */
    private fun recover(host: File) {
        val dir = host.absoluteFile.parentFile ?: return
        // last time died halfway. pick up the pieces
        runCatching { ArchiveSwap.recover(ArchiveSwap.filesIn(dir), host.name) }
        listings.forget(host)
    }

    /**
     * The reader for an archive, or a refusal that names the reason.
     *
     * A format Filet deliberately does not read - RAR - fails with its own sentence rather
     * than with "not found", because "not found" on a file you can see is the least useful
     * error an app can produce.
     */
    private fun readerOf(
        archive: String,
        path: VPath,
        known: MultiPartOpen.Resolution? = null,
        password: CharArray? = null,
    ): ArchiveReader {
        val asked = File(archive)
        // A zip on another device, read where it lies. Before everything below, all of which
        // reads the file at this path, and this file is only a note of where the zip is.
        if (ranged.holds(asked)) {
            val blocks = ranged.blocksOf(asked)
                ?: throw VfsException.Unsupported(
                    "Filet cannot reach ${asked.name} as it was when it was opened. Open it again from the drive.",
                )
            return RangedZipReader(asked, blocks)
        }
        // Opened after a rewrite was killed between moving the original aside and putting the
        // new one in: the original goes back first, so the archive is there to open.
        if (!asked.exists()) recover(asked)
        // A rebuild of a split set killed part way: its journal finishes it first. See [SetSwap].
        if (PartSets.mayBePart(asked.name, bare = true)) Sets.recoverBeside(asked)

        // Tapping any part of a multi-part set opens the whole archive. Which file actually
        // does the opening differs per scheme, and for a numbered set the parts have to be
        // joined first - see MultiPartOpen.
        val set = known ?: MultiPartOpen.resolve(asked)
        set.refusal?.let { throw VfsException.Unsupported(it) }

        val file = when {
            set.join != null -> JoinedSets.materialise(set.setName ?: asked.name, set.join, set.fill)
            else -> set.openWith
        }

        val format = formatOfFile(file)
        format?.refusal?.let { throw VfsException.Unsupported(it) }
        if (format == null) throw VfsException.Unsupported("${asked.name} is not an archive Filet knows.")

        // A zip volume set needs a reader that follows volumes; the ordinary one looks for the
        // central directory in the file it was handed and a set puts it in the last part.
        if (set.style == PartStyle.ZIP_VOLUMES) return SplitZipReader(file, password)

        return readerFor(file, format, password) ?: throw VfsException.Unsupported(format.label + " is not readable here.")
    }

    /** What is in the archive, as this coroutine's batch will leave it when there is one. */
    private suspend fun membersOf(archive: String, path: VPath): List<Member> = treeOf(archive, path).members

    /**
     * The archive as a tree: as this coroutine's batch will leave it when there is one, or else
     * as read - once per version of the file, see [ArchiveListings].
     */
    private suspend fun treeOf(archive: String, path: VPath): ArchiveTree {
        pending(archive)?.let { return it.tree() }
        val host = File(archive)
        // Kept against the set's other parts as well: deleting part 2 changes nothing about part
        // 1, and the listing kept from before came back with no word of the gap.
        val set = setOf(host)
        val tree = runCatching {
            listings.of(host, set?.stamp.orEmpty()) { missingSaid(set) { readerOf(archive, path, set).members() } }
        }.getOrElse {
            if (namesLocked(it)) return sealedTree(archive, path, set).also { keys.noticed(archive) }
            if (it is VfsException) throw it else throw VfsException.Io(path, it)
        }
        // Before anything is read out of it: see ArchiveKeys.noticed.
        if (tree.sealed) keys.noticed(archive)
        return tree
    }

    /**
     * [read], and when it fails for a set opened with a part missing, that said as the reason:
     * "not an archive" about a join whose first part is zeros blames the wrong thing.
     */
    private inline fun <T> missingSaid(set: MultiPartOpen.Resolution?, read: () -> T): T {
        val why = set?.cannotRead() ?: return read()
        return try {
            read()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ArchiveUnreadable(why, e)
        }
    }

    private val listings = ArchiveListings()

    /** [t] is a 7z refusing to list without its password: its names are encrypted. */
    private fun namesLocked(t: Throwable): Boolean {
        var e: Throwable? = t
        while (e != null) {
            if (e is org.apache.commons.compress.PasswordRequiredException) return true
            e = e.cause
        }
        return false
    }

    /**
     * The split set an archive path's file is a part of, kept against the file and its folder:
     * asked every time a menu is drawn, and a folder's date changes when a part is added,
     * deleted or renamed.
     */
    private object Sets {
        private val seen: MutableMap<String, Any> =
            Collections.synchronizedMap(object : LinkedHashMap<String, Any>(16, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>) = size > 32
            })
        private val NONE = Any()

        fun of(host: File): SplitSet? {
            if (!PartSets.mayBePart(host.name, bare = true)) return null
            val dir = host.absoluteFile.parentFile ?: return null
            val key = "${host.absolutePath}|${host.length()}|${host.lastModified()}|${dir.lastModified()}"
            val known = seen[key] ?: (SplitTools.setOf(host) ?: NONE).also { seen[key] = it }
            return known as? SplitSet
        }

        fun forget() = seen.clear()

        /** Finish any rebuild of a set beside [file] that was killed part way. */
        fun recoverBeside(file: File) {
            val dir = file.absoluteFile.parentFile ?: return
            val work = dir.list()?.filter { it.startsWith(".") && it.endsWith(".filet-rebuild") } ?: return
            for (w in work) {
                val setName = w.removePrefix(".").removeSuffix(".filet-rebuild")
                runCatching { SetSwap.recover(SetSwap.filesIn(dir), setName) }
            }
            if (work.isNotEmpty()) forget()
        }
    }

    /**
     * The refusals that need a look inside the archive or beside it - encrypted, split into
     * parts - remembered by path, length and modification time, because the question is asked
     * every time a menu is drawn and the answer only changes when the file does.
     */
    private object Refusals {
        private val seen: MutableMap<String, String> =
            Collections.synchronizedMap(object : LinkedHashMap<String, String>(16, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 16
            })

        fun of(host: File): String? {
            val key = "${host.absolutePath}|${host.length()}|${host.lastModified()}"
            val known = seen[key] ?: (measure(host) ?: "").also { seen[key] = it }
            return known.ifEmpty { null }
        }

        fun forget(host: File) {
            val prefix = host.absolutePath + "|"
            synchronized(seen) { seen.keys.removeAll { it.startsWith(prefix) } }
        }

        private fun measure(host: File): String? {
            if (!host.isFile) return null
            // An encrypted zip is not refused here: its password is asked for when the change is
            // written (passwordToChange), so the menus offer rename, add and delete as for any zip.
            // The editor's sentences end in "save the edited file somewhere else", which is
            // advice for a save and makes no sense on a paste.
            return when (val r = runCatching { EditCosts.refusalFor(host, unlocked = true) }.getOrNull()) {
                EditCosts.ENCRYPTED_7Z -> ENCRYPTED_7Z
                else -> r
            }
        }
    }

    companion object {
        const val SCHEME = "zip"
        private const val SEP = "!"

        private const val RANGED =
            "This archive is being read from another device, not copied. Download it to change what is inside."

        private const val ENCRYPTED_7Z =
            "This 7z is encrypted. Filet cannot rebuild it without the password. Extract what " +
                "you need and change it there."

        /** `zip:///a/b.zip!/x/y` -> ("/a/b.zip", "x/y") */
        fun split(path: VPath): Pair<String, String> {
            val i = path.path.indexOf(SEP)
            val archive = if (i < 0) path.path else path.path.substring(0, i)
            val inner = if (i < 0) "" else path.path.substring(i + 1).trim('/')
            return osPath(archive) to inner
        }

        /**
         * Undo the forced leading separator on hosts that do not use one.
         *
         * Only ever strips it in front of a `X:` drive letter, so a genuine POSIX path such
         * as `/storage/emulated/0/a.zip` is returned untouched.
         */
        private fun osPath(p: String): String =
            if (p.length > 2 && p[0] == '/' && p[2] == ':') p.substring(1) else p

        /**
         * Build the VPath that opens [archivePath] as a directory.
         *
         * The leading separator is forced: a VPath is absolute by contract, and a host whose
         * paths start with a drive letter would otherwise produce an invalid one.
         */
        fun mount(archivePath: String): VPath {
            // A filesystem path, never a VPath's toString(). A scheme here can only be a
            // caller that reached for toString() instead of .path, and the result was a
            // container path nobody could read - the install of a split bundle failed with an
            // IO error naming the bundle, which looked like a broken file rather than a
            // broken address. Refusing outright turns that into a fault at the call site.
            require(!archivePath.contains("://")) {
                "mount() takes a filesystem path, not a VPath: $archivePath"
            }
            val abs = if (archivePath.startsWith("/")) archivePath else "/$archivePath"
            return VPath(SCHEME, "$abs$SEP/")
        }

        /**
         * Extensions treated as browsable containers.
         *
         * Kept for callers that only have an extension to hand. **Prefer
         * [Archives.canList] with the whole name** - this set cannot see a `.tar.gz`, because
         * by the time a name is reduced to its last dot that archive is a "gz".
         */
        val EXTENSIONS: Set<String> =
            Archives.ALL.filter { it.canList }.flatMapTo(HashSet()) { it.extensions }
    }
}
