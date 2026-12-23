package dev.niccc2007.filet.vfs

import dev.niccc2007.filet.vfs.transfer.RetryRule
import dev.niccc2007.filet.vfs.transfer.cutOnCancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

/** Progress for a long operation. [total] is -1 when the size is not known up front. */
data class Progress(val done: Long, val total: Long, val currentName: String)

/**
 * The single entry point everything above L0 uses.
 *
 * Routes by scheme, and owns the operations that span two providers — copy and move —
 * because those cannot belong to either side.
 */
class Vfs(providers: List<FileSystemProvider>) {

    private val byScheme: Map<String, FileSystemProvider> =
        providers.associateBy { it.scheme }.also {
            require(it.size == providers.size) { "duplicate provider scheme" }
        }

    val schemes: Set<String> get() = byScheme.keys

    fun provider(scheme: String): FileSystemProvider =
        byScheme[scheme] ?: throw VfsException.Unsupported("no provider for scheme '$scheme'")

    private fun p(path: VPath) = provider(path.scheme)

    /**
     * Every volume, from every backend.
     *
     * **Concurrent callers share one fan-out.** Measured on a cold start: this is asked for twice
     * while the first screen is being built - once to decide which folder a tab opens on, once to
     * build the storage cards - and the two overlapped, taking 387ms and 1020ms for the same
     * answer. Asking a superuser shell and a document provider whether they are there is not free,
     * and doing it twice at once makes both slower.
     *
     * This coalesces callers that arrive while a fan-out is **in flight**, and nothing more. It is
     * deliberately not a cache with a lifetime: a completed answer is never handed back, so
     * granting a folder or saving a remote and then asking for the roots gives the new list. A
     * time window here would be a bug with a stopwatch on it - the SAF grant path asks for the
     * roots immediately after the grant, and a stale answer would leave the new volume missing
     * from Home with nothing to blame.
     */
    suspend fun roots(): List<VNode> {
        inFlightRoots?.let { return it.await() }
        return rootsLock.withLock {
            // Checked again inside the lock: the winner may have been set between the read above
            // and acquiring it, and starting a second fan-out here is the thing being avoided.
            inFlightRoots?.let { return@withLock it.await() }
            val job = kotlinx.coroutines.CompletableDeferred<List<VNode>>()
            inFlightRoots = job
            try {
                val out = byScheme.values.flatMap { it.roots() }
                job.complete(out)
                out
            } catch (t: Throwable) {
                job.completeExceptionally(t)
                throw t
            } finally {
                inFlightRoots = null
            }
        }
    }

    private val rootsLock = kotlinx.coroutines.sync.Mutex()

    @Volatile
    private var inFlightRoots: kotlinx.coroutines.CompletableDeferred<List<VNode>>? = null
    suspend fun list(path: VPath): List<VNode> = p(path).list(path)

    /** How many entries a directory holds. Null when it cannot be counted. */
    suspend fun countChildren(path: VPath): Int? = p(path).countChildren(path)

    /** [FileSystemProvider.list] in pieces. Backends that cannot stream send one chunk. */
    suspend fun list(path: VPath, onChunk: suspend (List<VNode>) -> Unit) =
        p(path).list(path, onChunk)
    suspend fun stat(path: VPath): VNode? = p(path).stat(path)
    suspend fun openRead(path: VPath): InputStream = p(path).openRead(path)
    suspend fun openWrite(path: VPath, append: Boolean = false): OutputStream = p(path).openWrite(path, append)

    /** [FileSystemProvider.openWriteSized]: a new file of exactly [length] bytes. */
    suspend fun openWriteSized(path: VPath, length: Long, resume: WriteResume? = null): OutputStream =
        p(path).openWriteSized(path, length, resume)

    /** Whether part of [path] can be read without reading all of it. See the provider doc. */
    suspend fun supportsRanges(path: VPath): Boolean = p(path).supportsRanges(path)

    /** Bytes `[from, until)` of [path]. Only where [supportsRanges] is true. */
    suspend fun readRange(path: VPath, from: Long, until: Long): ByteArray =
        p(path).readRange(path, from, until)

    /** [path] from byte [offset] on, for streaming. See the provider doc. */
    suspend fun openReadAt(path: VPath, offset: Long): InputStream = p(path).openReadAt(path, offset)
    /** A video's picture from the device holding it. See the provider doc. */
    suspend fun picture(path: VPath, px: Int): ByteArray? = p(path).picture(path, px)
    suspend fun create(path: VPath, isDir: Boolean): VNode = p(path).create(path, isDir)
    suspend fun delete(path: VPath, recursive: Boolean = false) = p(path).delete(path, recursive)
    suspend fun rename(path: VPath, newName: String): VNode =
        p(path).rename(path, newName).also { relocated(path, it.path, it.isDir) }

    /**
     * Told when something is renamed or moved through the VFS, after it succeeded.
     *
     * For the file memory's history: every rename and move Filet makes passes through here,
     * and these are CERTAIN, unlike a move a crawl has to infer. A copy never reports - the
     * original is still where it was, and the copy is a new file with a history of its own.
     *
     * A listener that throws is ignored; a history that cannot be written must not fail the
     * rename the user asked for.
     */
    fun onRelocated(listener: (from: VPath, to: VPath, isDir: Boolean) -> Unit) {
        relocationListeners += listener
    }

    private val relocationListeners = java.util.concurrent.CopyOnWriteArrayList<(VPath, VPath, Boolean) -> Unit>()

    private fun relocated(from: VPath, to: VPath, isDir: Boolean) {
        if (from == to) return
        // tell everyone the file moved. some will ignore it
        for (l in relocationListeners) runCatching { l(from, to, isDir) }
    }
    suspend fun freeSpace(path: VPath): Long? = p(path).freeSpace(path)
    suspend fun totalSpace(path: VPath): Long? = p(path).totalSpace(path)

    /** The OS path behind [path], or null when this backend has none. See the provider doc. */
    fun osPath(path: VPath): String? = p(path).osPath(path)

    /** A `content://` link to [path], or null when its backend has none. See the provider doc. */
    suspend fun contentUri(path: VPath): String? = p(path).contentUri(path)

    /**
     * What the backend behind [path] can do.
     *
     * Exposed so the UI can grey a write action it already knows will be refused, rather than
     * offering it and turning the refusal into an error message (rule R1). Still a
     * capability *declaration*, not a permission check - a writable provider can refuse an
     * individual file, so callers must still handle the failure.
     */
    fun capabilities(path: VPath): Set<Capability> = p(path).capabilitiesFor(path)

    /** Why [path] cannot be written, naming the cause, or null. See [FileSystemProvider.writeRefusal]. */
    fun writeRefusal(path: VPath): String? = p(path).writeRefusal(path)

    /** A note about the place [path] is in, or null. See [FileSystemProvider.notice]. */
    fun notice(path: VPath): String? = runCatching { p(path).notice(path) }.getOrNull()

    /** [block] as one change to what [path] lives in. See [FileSystemProvider.batch]. */
    suspend fun <T> batch(path: VPath, onCommit: (Float) -> Unit = {}, block: suspend () -> T): T =
        p(path).batch(path, onCommit, block)

    /** Whether [path] is reached only through Elevated access. See [FileSystemProvider.throughElevated]. */
    fun throughElevated(path: VPath, reading: Boolean = false): Boolean =
        runCatching { p(path).throughElevated(path, reading) }.getOrDefault(false)

    /** Shorthand for the question every write action asks. */
    fun canWrite(path: VPath): Boolean = Capability.WRITE in capabilities(path)

    /** Whether [path] lives on another device. See [FileSystemProvider.remote]. */
    fun isRemote(path: VPath): Boolean = p(path).remote

    /** How [path]'s folder sizes may be measured. See [Sizing]. */
    fun sizing(path: VPath): Sizing = p(path).sizing

    /**
     * Whether [action] may be attempted on [path], from what the backend declares.
     *
     * The one place an action pipeline asks. Routing by scheme is this class's job, and the
     * question "what is allowed here" is a question about the backend behind a path - so a
     * caller that had to fetch the capabilities and the remote flag itself to ask it would be
     * reaching past the VFS for two facts it owns.
     */
    fun permit(action: FileAction, path: VPath): Denial? =
        ActionGate.check(action, path, capabilities(path), isRemote(path))

    /**
     * Copy [from] to [into], recursing through directories.
     *
     * One [batch] for the destination: a folder copied into an archive is one rewrite of it, and
     * a copy that fails part way - a read error on file nine of twenty - leaves nothing of itself
     * there, where a file-by-file write would have left the first eight and a cut-off ninth.
     *
     * @param into the destination *directory*.
     * @return the created node.
     */
    suspend fun copy(
        from: VPath,
        into: VPath,
        rename: String? = null,
        onProgress: ((Progress) -> Unit)? = null,
    ): VNode = batch(into) {
        val src = stat(from) ?: throw VfsException.NotFound(from)
        val dest = into.child(rename ?: from.name)
        guardNotIntoItself(from, dest)
        val total = if (src.isDir) -1L else src.size
        val counter = ByteCounter(total, onProgress)
        copyNode(src, dest, counter)
    }

    /**
     * Move [from] into the directory [into].
     *
     * Uses the provider's own relocation when both sides share a scheme and it supports it;
     * otherwise copies then deletes. The delete only runs after the copy has fully succeeded,
     * so a failure mid-way never destroys the source.
     *
     * Not inside a [batch] for [into]: there the copy is only written when the batch ends, and
     * the delete here would run before it. A caller batching moves into an archive copies inside
     * the batch and removes the originals after it - see FileOperations.move.
     */
    suspend fun move(
        from: VPath,
        into: VPath,
        rename: String? = null,
        onProgress: ((Progress) -> Unit)? = null,
    ): VNode {
        val dest = into.child(rename ?: from.name)
        guardNotIntoItself(from, dest)
        if (from.scheme == into.scheme) {
            p(from).moveWithin(from, dest)?.let { relocated(from, it.path, it.isDir); return it }
        }
        val copied = copy(from, into, rename, onProgress)
        delete(from, recursive = true)
        relocated(from, copied.path, copied.isDir)
        return copied
    }

    /**
     * Moves [from] to [dest] in place, on the same backend, WITHOUT telling the relocation
     * listeners: the bin's move. To the rest of Filet (playlists, shortcuts, folder styles, the
     * size engine) an item going to the bin is deleted, and one coming back is created - a
     * playlist that followed a song into the bin would play it from there.
     *
     * Null when the backend cannot move it in place (another scheme, another connection, another
     * mount, a refusal). Never a copy: the bin does not copy gigabytes to "delete" them.
     */
    suspend fun moveAside(from: VPath, dest: VPath): VNode? {
        if (from.scheme != dest.scheme) return null
        guardNotIntoItself(from, dest)
        return p(from).moveWithin(from, dest)
    }

    private fun guardNotIntoItself(from: VPath, dest: VPath) {
        if (from == dest) throw VfsException.AlreadyExists(dest)
        if (from.contains(dest)) {
            throw VfsException.Unsupported("cannot copy or move a directory into itself: $from -> $dest")
        }
    }

    private suspend fun copyNode(src: VNode, dest: VPath, counter: ByteCounter): VNode {
        currentCoroutineContext().ensureActive()
        if (stat(dest) != null) throw VfsException.AlreadyExists(dest)

        if (!src.isDir) {
            // The bytes move on the IO dispatcher, not on whoever asked.
            //
            // A provider declaring `withContext(Dispatchers.IO)` on `openWrite` moves only the
            // stream's CONSTRUCTION. Every `write` after it, and the `close` that ends it, run on
            // the calling coroutine - which for a drag or a paste is `viewModelScope`, the main
            // thread. Local files tolerate that; a socket does not, so Android throws
            // `NetworkOnMainThreadException` on the first byte and a copy to a mounted share
            // fails while the same copy between two local folders succeeds.
            //
            // It belongs here rather than in each provider because this is the one place that
            // holds both streams, and a rule kept in one place cannot be half-applied.
            return withContext(Dispatchers.IO) {
                val start = counter.mark()
                val key = WriteResume.newKey()
                var tries = 0
                var stuck = 0
                // Whether the other side keeps what a cut try sent: unknown until a try after one
                // that moved bytes asks it. A side that does not (any server but Filet's own) is
                // not given the extra tries, which for it would be whole files sent again.
                var keeps: Boolean? = null
                var lastMoved = false
                while (true) {
                    tries++
                    val before = counter.mark()
                    val attempt = Attempt()
                    try {
                        writeFile(src, dest, counter, WriteResume(key, ask = tries > 1), attempt)
                        break
                    } catch (e: Throwable) {
                        // A try that moved the file forward on a side that keeps what it got does
                        // not count against the tries: a long copy over a Wi-Fi link that drops
                        // every few minutes still finishes, a few hundred megabytes at a time.
                        val moved = counter.mark() > before + attempt.from
                        if (tries > 1 && lastMoved && attempt.out != null) keeps = attempt.from > 0
                        val kept = attempt.out is Resumable && moved && keeps != false
                        lastMoved = moved
                        stuck = if (kept) 0 else stuck + 1
                        counter.rewind(start)
                        val next = if (tries >= COPY_TRIES_MAX) RetryRule.Next.GiveUp
                            else RetryRule.next(stuck.coerceAtLeast(1), e, COPY_TRIES)
                        val again = next is RetryRule.Next.Again
                        // Nothing of a failed file is left behind: dest did not exist when this
                        // began (checked above), so whatever is there now is this copy's cut-off
                        // part. A cancel cleans up too, which is why this is not cancellable.
                        withContext(NonCancellable) {
                            // not trying again. drop the half we saved
                            if (!again) (attempt.out as? Resumable)?.let { r -> runCatching { r.discard() } }
                            runCatching { if (stat(dest) != null) delete(dest) }
                        }
                        if (next !is RetryRule.Next.Again) throw e
                        delay(next.afterMs)
                    }
                }
                stat(dest) ?: throw VfsException.Io(dest, IllegalStateException("vanished after copy"))
            }
        }

        val node = create(dest, isDir = true)
        for (child in list(src.path)) {
            copyNode(child, dest.child(child.name), counter)
        }
        return node
    }

    /**
     * One try at one file. Closed only once every byte is through: closing is what commits a
     * stream that sends on close, so a failure or a cancel aborts it instead (see [Abortable]).
     */
    private suspend fun writeFile(src: VNode, dest: VPath, counter: ByteCounter, resume: WriteResume, attempt: Attempt) {
        val out = if (src.size >= 0) openWriteSized(dest, src.size, resume) else openWrite(dest)
        attempt.out = out
        var whole = false
        // A write that continues a cut one reads its source from where the other side stands.
        val from = (out as? Resumable)?.startAt ?: 0L
        attempt.from = from
        try {
            counter.skip(from, src.name)
            // A cancel drops the write at once (cutOnCancel), which is what frees a write blocked
            // on a dead connection; the check between reads never comes for one.
            withContext(Dispatchers.IO) {
                cutOnCancel({ drop(out) }) {
                    (if (from > 0) openReadAt(src.path, from) else openRead(src.path)).use { input -> counter.pump(input, out, src.name) }
                }
            }
            whole = true
        } finally {
            if (whole) out.close() else drop(out)
        }
    }

    /** What one try opened, so the loop can ask it what it kept after a failure. */
    private class Attempt {
        var out: OutputStream? = null

        /** Where this try started in the file: what the other side already held. */
        var from = 0L
    }

    private fun drop(out: OutputStream) {
        // closing it would save garbage. kill it instead
        if (out is Abortable) runCatching { out.abort() } else runCatching { out.close() }
    }

    private class ByteCounter(val total: Long, val onProgress: ((Progress) -> Unit)?) {
        private var done = 0L

        /** Where the count is now, to go back to if this file is tried again. */
        fun mark(): Long = done

        fun rewind(to: Long) {
            done = to
        }

        /** Counts [n] bytes the other side already holds from an earlier try. */
        fun skip(n: Long, name: String) {
            if (n <= 0) return
            done += n
            onProgress?.invoke(Progress(done, total, name))
        }
        suspend fun pump(input: InputStream, out: OutputStream, name: String) {
            val buf = ByteArray(DEFAULT_BUFFER)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                done += n
                onProgress?.invoke(Progress(done, total, name))
            }
        }
    }

    private companion object {
        // 64 KB: large enough that syscall overhead stops dominating on flash,
        // small enough that cancellation is still responsive between reads.
        const val DEFAULT_BUFFER = 64 * 1024

        /**
         * Tries per file in a row that get nowhere: the first and two more, for a dropped
         * connection. See [RetryRule].
         */
        const val COPY_TRIES = 3

        /** Tries per file in all, even when each one moves it forward. */
        const val COPY_TRIES_MAX = 12
    }
}
