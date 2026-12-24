package dev.niccc2007.filet.hive

import dev.niccc2007.filet.index.HiveDb
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.provider.net.HiveAnswer
import dev.niccc2007.filet.vfs.provider.net.NetConnection
import dev.niccc2007.filet.vfs.provider.net.NetProtocol
import dev.niccc2007.filet.webdav.Hive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What a saved place's copy looks like to the screens. */
data class HiveCopy(val files: Int, val bytes: Long, val at: Long, val complete: Boolean, val busy: Boolean = false)

/**
 * This phone as one of the Filets that share what they hold.
 *
 * It answers for its own files ([source]), and keeps a copy of what every saved Filet told it, asking each
 * what changed since the last time. Only Filets: a NAS or somebody's WebDAV server is never asked. Listening
 * goes on while Filet is in front ([front]) and stops with it; a phone in a pocket holds no connections open
 * for this, and catches up when it is taken out again.
 */
class HiveHub(
    private val scope: CoroutineScope,
    private val db: () -> HiveDb?,
    /** This phone's files now: whole paths, with sizes, dates and when each was first seen. */
    private val ownFiles: suspend ((Sequence<HiveDb.Entry>) -> Unit) -> Unit,
    private val places: () -> List<NetConnection>,
    private val ask: suspend (id: String, what: String, waitMs: Long) -> HiveAnswer,
    val prefs: HivePrefs,
    /** This phone's own id: a place saved that turns out to be this phone would list its files twice. */
    private val me: () -> String = { "" },
    private val now: () -> Long = System::currentTimeMillis,
) {
    // ── what this phone tells ──

    private val ownTurn = MutableStateFlow(0L)
    private val ownLock = Mutex()
    private var ownJob: Job? = null

    /** Files on the phone changed. Read again a little later, once for a burst, and only while somebody can ask. */
    fun ownChanged(sharing: Boolean) {
        if (!sharing || ownJob?.isActive == true) return
        ownJob = scope.launch(Dispatchers.IO) {
            // A phone with fifty thousand files takes a moment to go through: never more than a tenth of the time.
            delay(maxOf(SETTLE_MS, lastTook * 10 - (now() - lastRead)))
            readOwn()
        }
    }

    @Volatile private var lastRead = 0L
    @Volatile private var lastTook = 0L

    suspend fun readOwn() = ownLock.withLock {
        val d = db() ?: return@withLock
        val from = now()
        runCatching {
            var changed = false
            ownFiles { files -> changed = d.own(files, now()) }
            lastRead = now()
            lastTook = lastRead - from
            if (changed) ownTurn.value++
        }.onFailure { if (it is CancellationException) throw it; FiletLog.w("hive", "own list: ${it.javaClass.simpleName}") }
    }

    val source: Hive.Source = object : Hive.Source {
        override fun since(root: VPath, epoch: String?, since: Long, limit: Int): Hive.Page {
            val d = db() ?: error("no list")
            // The very first question comes before the list was ever made.
            if (d.lastChange == 0L) runBlocking { if (d.lastChange == 0L) readOwn() }
            val c = d.changes(epoch, since, limit)
            return Hive.Page(c.epoch, c.cursor, c.full, c.more, c.files.map(::row), c.gone)
        }

        override fun find(root: VPath, words: List<String>, limit: Int): List<Hive.Row> =
            db()?.ownNamed(words, limit * 4)?.filter { Hive.shown(root, it.path) != null }?.take(limit)?.map(::row).orEmpty()

        override fun await(epoch: String?, since: Long, ms: Long) {
            val d = db() ?: return
            runBlocking {
                withTimeoutOrNull(ms) {
                    while (true) {
                        val turn = ownTurn.value
                        if (d.ownEpoch != epoch || d.lastChange > since) return@withTimeoutOrNull
                        ownTurn.first { it != turn }
                    }
                }
            }
        }

        private fun row(f: HiveDb.Entry) = Hive.Row(f.path, f.size, f.mtime, f.added)
    }

    // ── what the others told ──

    private val _turn = MutableStateFlow(0)

    /** Goes up whenever a copy changed, for the lists that show them. */
    val turn: StateFlow<Int> = _turn.asStateFlow()

    private val _copies = MutableStateFlow<Map<String, HiveCopy>>(emptyMap())
    val copies: StateFlow<Map<String, HiveCopy>> = _copies.asStateFlow()

    /** Told whenever a place answered, or didn't: [DriveStanding] learns of a device going the moment this does. */
    @Volatile var onAnswer: (VPath, Boolean) -> Unit = { _, _ -> }

    private val listening = HashMap<String, Job>()

    private fun filets(): List<NetConnection> = me().let { own -> places().filter { isFilet(it) && (it.deviceId.isEmpty() || it.deviceId != own) } }
    private fun place(id: String): NetConnection? = filets().firstOrNull { it.id == id }

    /** Filet is on the screen: every Filet saved is asked what is new, and listened to. */
    @Synchronized
    fun front(on: Boolean) {
        inFront = on
        if (!on) {
            listening.values.forEach { it.cancel() }
            listening.clear()
            return
        }
        scope.launch(Dispatchers.IO) { tidy(); show() }
        for (c in filets()) if (listening[c.id]?.isActive != true) listening[c.id] = scope.launch(Dispatchers.IO) { listen(c.id) }
    }

    /** A place was saved, changed or removed. */
    fun placesChanged(id: String) {
        synchronized(this) { listening.remove(id)?.cancel() }
        if (inFront) front(true)
    }

    @Volatile private var inFront = false

    private suspend fun listen(id: String) {
        var misses = 0
        while (true) {
            val c = place(id) ?: return
            if (id in prefs.off.value) return
            when (sync(id)) {
                Outcome.DONE -> {
                    misses = 0
                    val held = db()?.copyOf(keyOf(c)) ?: return
                    val answer = ask(id, "wait?epoch=${held.epoch}&since=${held.cursor}&ms=$LISTEN_MS", LISTEN_MS + 8_000)
                    // Never the cursor of a wait: it only says whether it is worth asking.
                    if (answer !is HiveAnswer.Lines) { onAnswer(rootOf(c), false); delay(RETRY_MS) }
                    // One that always says there is news, and has none, is asked at a walking pace.
                    else delay(BETWEEN_MS)
                }
                Outcome.NONE -> return
                Outcome.AWAY -> { onAnswer(rootOf(c), false); delay(RETRY_MS shl misses.coerceAtMost(4)); misses++ }
            }
        }
    }

    enum class Outcome { DONE, AWAY, NONE }

    private val syncLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    /** Everything [id] has to say since the last time, page by page, each kept before the next is asked for. */
    suspend fun sync(id: String): Outcome = withContext(Dispatchers.IO) {
        val c = place(id)
        val d = db()
        if (c == null || d == null) Outcome.NONE
        else syncLocks.getOrPut(id) { Mutex() }.withLock { follow(c, d) }
    }

    private suspend fun follow(c: NetConnection, d: HiveDb): Outcome {
        val key = keyOf(c)
        var held = d.copyOf(key)
        var changed = false
        try {
            while (true) {
                when (val answer = ask(c.id, "index?epoch=${held?.epoch.orEmpty()}&since=${held?.cursor ?: 0}&limit=${Hive.MOST}", 0)) {
                    HiveAnswer.Away -> return Outcome.AWAY
                    // An older Filet has no list, and one that turned the code away has stopped sharing this:
                    // what it told is not ours to keep.
                    HiveAnswer.Refused -> {
                        if (held != null) { d.forget(key); changed = true }
                        return Outcome.NONE
                    }
                    is HiveAnswer.Lines -> {
                        val page = Hive.read(answer.lines.asSequence()) ?: return Outcome.NONE
                        if (page.full || page.rows.isNotEmpty() || page.gone.isNotEmpty()) changed = true
                        d.take(key, page.epoch, page.cursor, page.full, page.complete, page.rows.map { HiveDb.Entry(it.path, it.size, it.mtime, it.added) }, page.gone, now())
                        // Asked for more and got no further: a list that answers so would be asked for ever.
                        val stuck = held != null && !page.full && page.cursor <= held.cursor
                        if (!page.more || stuck) {
                            onAnswer(rootOf(c), true)
                            return Outcome.DONE
                        }
                        held = d.copyOf(key)
                    }
                }
            }
        } finally {
            if (changed) _turn.value++
            show()
        }
    }

    /** Refresh now, from the device's sheet. Also what turns a deleted copy on again. */
    fun refresh(id: String, done: (Outcome) -> Unit = {}) {
        prefs.setOff(id, false)
        _copies.value = _copies.value.mapValues { (k, v) -> if (k == id) v.copy(busy = true) else v }
        scope.launch {
            val out = sync(id)
            withContext(Dispatchers.Main) { done(out) }
            if (inFront) front(true)
        }
    }

    /** The copy of [id] deleted, and none made again until it is refreshed by hand. */
    fun delete(id: String) {
        prefs.setOff(id, true)
        synchronized(this) { listening.remove(id)?.cancel() }
        scope.launch(Dispatchers.IO) { place(id)?.let { db()?.forget(keyOf(it)) }; _turn.value++; show() }
    }

    /** One file of a copy that turned out not to be there. */
    fun drop(path: VPath) {
        val c = placeOf(path) ?: return
        val rel = path.path.removePrefix(rootOf(c).path + "/")
        scope.launch(Dispatchers.IO) { db()?.drop(keyOf(c), rel); _turn.value++ }
    }

    /** Copies of places that aren't saved any more go. */
    private fun tidy() {
        val d = db() ?: return
        val saved = filets().map(::keyOf).toSet()
        for (p in d.places()) if (p !in saved) { d.forget(p); _turn.value++ }
        prefs.keepOnly(places().map { it.id }.toSet())
    }

    private fun show() {
        val d = db() ?: return
        _copies.value = filets().mapNotNull { c -> val k = keyOf(c); d.copyOf(k)?.let { c.id to HiveCopy(it.files, d.bytesOf(k), it.at, it.complete) } }.toMap()
    }

    // ── reading the copies ──

    /** The saved Filet [path] is on. */
    fun placeOf(path: VPath): NetConnection? = if (path.scheme != SCHEME) null else filets().firstOrNull { path.path.startsWith(rootOf(it).path + "/") }

    /** Whether [id] is a Filet's, so that it has a list to show here. */
    fun isMember(id: String): Boolean = place(id) != null

    /** The other Filet whose drive's top is [root], or null when that drive is something else. */
    fun connectionAt(root: VPath): NetConnection? = if (root.scheme != SCHEME) null else filets().firstOrNull { rootOf(it) == root }

    /** The drives whose files the lists leave out, as [dev.niccc2007.filet.browser.DriveStanding] has them. */
    val hidden = MutableStateFlow<Set<VPath>>(emptySet())

    /** Something the lists should be read again for: a copy, a choice, or a device that came or went. */
    val lists: kotlinx.coroutines.flow.Flow<Any> = kotlinx.coroutines.flow.combine(_turn, prefs.all, hidden) { t, p, h -> Triple(t, p, h) }.distinctUntilChanged()

    private fun shown(list: HiveList): Map<String, NetConnection> =
        filets().filter { list in prefs.shownIn(it.id) && rootOf(it) !in hidden.value }.associateBy(::keyOf)

    fun newest(list: HiveList, exts: Collection<String>?, byAdded: Boolean, before: Long?, limit: Int): List<HiveFile> {
        val from = shown(list)
        return db()?.newest(from.keys, exts, byAdded, before, limit).orEmpty().mapNotNull { file(it, from) }
    }

    /** The names of the devices whose files [list] shows. */
    fun namesIn(list: HiveList): List<String> = shown(list).values.map(::nameOf)

    /** Every copy of [roots], whatever its lists: a search finds what is shared. */
    fun named(roots: Collection<VPath>, words: List<String>, limit: Int): List<HiveFile> {
        val from = among(roots).associateBy(::keyOf)
        return db()?.named(from.keys, words, limit).orEmpty().mapNotNull { file(it, from) }
    }

    /** Asked of the devices of [roots] themselves, for what their copies leave out. */
    suspend fun findOn(root: VPath, words: List<String>): List<HiveFile> {
        val c = among(listOf(root)).firstOrNull() ?: return emptyList()
        val q = java.net.URLEncoder.encode(words.joinToString(" "), "UTF-8").replace("+", "%20")
        val answer = ask(c.id, "find?q=$q", 0) as? HiveAnswer.Lines ?: return emptyList()
        return Hive.read(answer.lines.asSequence())?.rows.orEmpty().map { HiveFile(pathOf(c, it.path), it.size, it.mtime, it.added, HiveMerge.place(nameOf(c), it.path)) }
    }

    /** Those of [roots] whose copy holds less than they share. */
    fun partial(roots: Collection<VPath>): List<VPath> = among(roots).filter { _copies.value[it.id]?.complete == false }.map(::rootOf)

    /**
     * The drives a search needn't walk, as it writes a drive down: there is a copy here, or the device answers
     * for itself. Walked otherwise, one folder after another over Wi-Fi.
     */
    fun covered(): Set<String> = filets().filter { it.id in _copies.value }.map { rootOf(it).toString() }.toSet()

    private fun among(roots: Collection<VPath>): List<NetConnection> = filets().filter { c -> rootOf(c) in roots }

    private fun file(f: HiveDb.Found, from: Map<String, NetConnection>): HiveFile? =
        from[f.place]?.let { HiveFile(pathOf(it, f.file.path), f.file.size, f.file.mtime, f.file.added, HiveMerge.place(nameOf(it), f.file.path)) }

    companion object {
        private const val SETTLE_MS = 4_000L
        private const val LISTEN_MS = 45_000L
        private const val RETRY_MS = 8_000L
        private const val BETWEEN_MS = 700L
        private const val SCHEME = "dav"

        /** A Filet's own share: they all answer under `/a/` and a code, which hardly anybody else's server does. */
        fun isFilet(c: NetConnection): Boolean = c.protocol == NetProtocol.WEBDAV && c.share.trim('/').startsWith("a/")

        /** A copy is one share's: the same place given another code may show another folder. */
        internal fun keyOf(c: NetConnection): String = c.id + "/" + Integer.toHexString(c.share.trim('/').hashCode())

        /** The top of [c] as the lists of drives have it. */
        fun rootOf(c: NetConnection): VPath = VPath.of(SCHEME, "/${c.id}/${c.share}")
        internal fun pathOf(c: NetConnection, rel: String): VPath = VPath(SCHEME, rootOf(c).path + "/" + rel)
        fun nameOf(c: NetConnection): String = c.label.ifEmpty { c.host }
    }
}

/** A file on another device, or a folder when [size] is below nought, by the path that opens it here. [where] says which device, for its row. */
data class HiveFile(val path: VPath, val size: Long, val mtime: Long, val added: Long, val where: String = "") {
    fun node() = dev.niccc2007.filet.vfs.VNode(path, size < 0, size, mtime)
}
