package dev.niccc2007.filet.ops

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.provider.ArchiveKeys
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * The passwords of the encrypted archives open right now (pipe `archive-passwords`).
 *
 * Asked for once, the first time a file in an archive is opened, extracted, copied out or
 * changed, never to look inside it; held in memory only, and forgotten the moment nothing is
 * using the archive. Forgetting one also drops its listing and deletes every copy read out of it
 * ([onForget]), so nothing decrypted outlives the visit. What a Filet that died with an archive
 * open had read out is deleted at the next start (`FiletStore.wipeArchiveOpen`).
 *
 * "Using" is a window with a tab inside the archive, its tree opened into it, or its viewer on a
 * file from it ([occupy]); and any of Filet's own jobs still running ([busy]), so an extract
 * started from outside the archive keeps its password until it ends, and then lets it go.
 *
 * The question is drawn by `ArchivePasswordPrompt`. Nothing on screen to draw it means no answer:
 * a read with no window up (a script, another app's provider call) is refused rather than left
 * waiting on a question nobody can see.
 */
object ArchiveKeyring : ArchiveKeys {

    /** A question on screen, and where its answer goes. */
    class Ask(
        val archiveName: String,
        /** What the password is for, as the end of a sentence: "to open a.m4a". */
        val reason: String,
        /** The password last given did not open it. */
        val wrong: Boolean,
        internal val answer: CompletableDeferred<CharArray?>,
    )

    private val held = HashMap<String, CharArray>()

    /**
     * The archives seen to hold encrypted files ([noticed]): what is read out of one is kept
     * privately whether its password is held yet or not. Bug identified here: a copy's folder was
     * chosen by "is the password held", before the read that asks for it, so the first song or
     * document opened out of an encrypted zip was copied into the shared cache in the clear, and
     * only the ones after it went private.
     */
    private val sealedArchives = HashSet<String>()
    private val occupied = HashMap<Any, Set<String>>()
    @Volatile private var running = false

    /** One question at a time; a second read of the same archive waits, then finds it held. */
    private val asking = Mutex()
    private val _ask = MutableStateFlow<Ask?>(null)
    val ask: StateFlow<Ask?> = _ask.asStateFlow()
    private val drawn = AtomicInteger()

    /**
     * Run with an archive whose password was just forgotten: drop its listing and delete what was
     * read out of it. Set by the app graph, which owns both.
     */
    @Volatile var onForget: (String) -> Unit = {}

    /**
     * A read nobody asked for (a thumbnail): an encrypted file is read with a password already
     * held, and never asks for one. A picture drawn while scrolling must not stop on a question.
     */
    class Quiet : kotlin.coroutines.AbstractCoroutineContextElement(Quiet) {
        companion object Key : kotlin.coroutines.CoroutineContext.Key<Quiet>
    }

    override suspend fun passwordFor(archive: String, reason: String, wrong: Boolean): CharArray? {
        if (kotlin.coroutines.coroutineContext[Quiet] != null) {
            return if (wrong) null else synchronized(held) { held[archive]?.copyOf() }
        }
        return asked(archive, reason, wrong)
    }

    private suspend fun asked(archive: String, reason: String, wrong: Boolean): CharArray? = asking.withLock {
        if (!wrong) synchronized(held) { held[archive]?.let { return it.copyOf() } }
        if (drawn.get() == 0) return null
        val answer = CompletableDeferred<CharArray?>()
        val q = Ask(archive.substringAfterLast('/'), reason, wrong, answer)
        _ask.value = q
        val given = try {
            answer.await()
        } finally {
            withContext(NonCancellable) {
                if (!answer.isCompleted) answer.complete(null)
                _ask.compareAndSet(q, null)
            }
        } ?: return null
        synchronized(held) { held.put(archive, given.copyOf())?.fill('\u0000') }
        given
    }

    override fun noticed(archive: String) {
        synchronized(held) { sealedArchives.add(archive) }
    }

    override fun reject(archive: String) {
        // zero out the password. paranoid but right
        synchronized(held) { held.remove(archive)?.fill('\u0000') }
    }

    /** The prompt's answer: the typed password, or null for Cancel. */
    fun answer(password: CharArray?) {
        val q = _ask.value ?: return
        q.answer.complete(password)
        _ask.compareAndSet(q, null)
    }

    /**
     * Whether [path] is inside an archive that holds encrypted files or whose password is held:
     * whatever is read out of it is private (FiletStore.dirFor, the picture cache).
     */
    fun seals(path: VPath): Boolean {
        if (path.scheme != ArchiveProvider.SCHEME) return false
        // which zip does this belong to
        val archive = runCatching { ArchiveProvider.split(path).first }.getOrNull() ?: return false
        return synchronized(held) { archive in held || archive in sealedArchives }
    }

    /** [seals], for a path kept as text (the thumbnail cache's). */
    fun sealsPath(path: String): Boolean {
        if (!path.startsWith(ArchiveProvider.SCHEME + ":")) return false
        return runCatching { VPath.parse(path) }.getOrNull()?.let(::seals) == true
    }

    /** The archive [path] is inside, by its own path, or null for a path in no archive. */
    fun archiveOf(path: VPath): String? {
        if (path.scheme != ArchiveProvider.SCHEME) return null
        return runCatching { ArchiveProvider.split(path).first }.getOrNull()
    }

    /** Whether the password of the archive [path] is in is held. */
    fun holds(path: VPath): Boolean {
        if (path.scheme != ArchiveProvider.SCHEME) return false
        val archive = runCatching { ArchiveProvider.split(path).first }.getOrNull() ?: return false
        return synchronized(held) { archive in held }
    }

    /** A copy of the password held for the archive [path] is in, or null. The caller blanks it. */
    fun held(path: VPath): CharArray? {
        if (path.scheme != ArchiveProvider.SCHEME) return null
        val archive = runCatching { ArchiveProvider.split(path).first }.getOrNull() ?: return null
        return synchronized(held) { held[archive]?.copyOf() }
    }

    /** The archives [owner] (a window) is inside now; every other one it was in may be let go. */
    fun occupy(owner: Any, archives: Set<String>) {
        synchronized(held) { if (archives.isEmpty()) occupied.remove(owner) else occupied[owner] = archives }
        sweep()
    }

    /** [owner] is gone: it holds nothing open. */
    fun release(owner: Any) = occupy(owner, emptySet())

    /** Whether any of Filet's own jobs is running. While one is, nothing is forgotten. */
    fun busy(any: Boolean) {
        running = any
        if (!any) sweep()
    }

    private fun sweep() {
        if (running) return
        val gone = synchronized(held) {
            val inUse = occupied.values.flatMapTo(HashSet()) { it }
            held.keys.filter { it !in inUse }.onEach { held.remove(it)?.fill('\u0000') }
        }
        // forget the passwords of dead zips
        for (archive in gone) runCatching { onForget(archive) }
    }

    internal fun attach() = drawn.incrementAndGet()
    internal fun detach() = drawn.decrementAndGet()
}
