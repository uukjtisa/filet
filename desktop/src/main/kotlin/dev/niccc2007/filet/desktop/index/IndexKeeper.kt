package dev.niccc2007.filet.desktop.index

import com.sun.nio.file.ExtendedWatchEventModifier
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.webdav.Hive
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.TimeUnit

/**
 * Keeps the list of what this PC shares, and answers other devices from it.
 *
 * Filled by one of two: Filet Explorer's service where it is installed, which has every name already,
 * and else a slow reading of the shared folders themselves. In between Windows tells of each change in
 * those folders, whoever filled it. Once a day it is compared with a new reading, which finds what no
 * telling did: files that went or came while this tool wasn't running.
 *
 * Nothing is done until a device asks for the first time. A PC nobody searches is never read.
 */
internal class IndexKeeper(
    private val dir: File,
    /** The shared folders, as a share writes them: `/D:/Pictures`. */
    private val shared: () -> List<String>,
    private val who: () -> WhoIndexes,
    private val explorer: IndexSource = ExplorerIndex(),
    /** The same, for the long list: nobody waits for a page of it, so it may take its time. */
    private val pages: IndexSource = explorer,
    private val now: () -> Long = System::currentTimeMillis,
    private val pauseMs: Long = 25,
    private val drivesMs: Long = 20_000,
) : Hive.Source, AutoCloseable {
    private val list by lazy { HiveList(dir, now) }
    private val names = OwnNames(dir)
    private val known = File(dir, "read.txt")
    private val soon = Object()
    private var asked = false
    private var again = false
    @Volatile private var closed = false
    private var worker: Thread? = null

    /** Takes in what Windows told of while a reading is under way, which can last minutes. */
    private var meanwhile: () -> Unit = {}

    /** Whether a reading is under way, for the settings to say. */
    @Volatile var reading = false
        private set

    val bytes: Long get() = (dir.listFiles()?.sumOf { it.length() } ?: 0L)

    init { if (File(dir, HiveList.NAME).isFile) begin() }

    // ── what other devices ask ──

    override fun since(root: VPath, epoch: String?, since: Long, limit: Int): Hive.Page { begin(); return list.since(root, epoch, since, limit) }

    override fun await(epoch: String?, since: Long, ms: Long) { begin(); list.await(epoch, since, ms) }

    override fun find(root: VPath, words: List<String>, limit: Int): List<Hive.Row> {
        begin()
        return when (who()) {
            WhoIndexes.EXPLORER -> asked(root, words, limit) ?: kept(root, words, limit)
            WhoIndexes.OWN -> if (names.bytes > 0) names.find(root.path, words, limit).filter { shows(root.path, it.path) } else kept(root, words, limit)
            WhoIndexes.OFF -> emptyList()
            else -> kept(root, words, limit)
        }
    }

    /** From the list, when nobody who knows every name can be asked. Only what is still there. */
    private fun kept(root: VPath, words: List<String>, limit: Int) = list.find(root.path, words, limit).filter { shows(root.path, it.path) }

    private fun asked(root: VPath, words: List<String>, limit: Int): List<Hive.Row>? {
        val folder = OwnNames.onDisk(root.path).toString()
        val page = explorer.ask(Ask(words.joinToString(" "), folder, IndexOrder.RELEVANCE, (limit * 2).coerceAtMost(ExplorerIndex.MOST))) ?: return null
        return ShareReach.within(folder, page).items
            // It finds by likeness too; here every word has to be in the name.
            .filter { k -> words.all { k.path.substringAfterLast('/').contains(it, ignoreCase = true) } }
            .take(limit).map { Hive.Row(root.path.trimEnd('/') + "/" + it.path, if (it.folder) HiveList.FOLDER else it.size, it.modified * 1_000, maxOf(it.created, it.modified) * 1_000) }
    }

    // ── from the settings ──

    /** What is shared, or who indexes, is another now: looked at again at once. */
    fun changed() { synchronized(soon) { again = true; soon.notifyAll() } }

    /** Turned on again, and read now rather than when a device next asks. */
    fun on() { begin(); changed() }

    /** Deleted, with every device's copy at its next look. It stays empty while [who] says off. */
    fun delete() {
        if (File(dir, HiveList.NAME).isFile || worker != null) list.clear()
        names.clear()
        known.delete()
        changed()
    }

    // ── the work ──

    private fun begin() {
        if (asked) return
        synchronized(soon) {
            if (asked || closed) return
            asked = true
            worker = Thread(::work, "filet-index").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
        }
    }

    /** What the work rests on. [present] are the shared folders that are there: a drive can be away. */
    private data class State(val who: WhoIndexes, val shared: List<String>, val present: List<String>)

    private fun work() {
        var watch: Watch? = null
        var next = if (known.isFile) maxOf(known.lastModified() + SOON_MS, now() + START_MS) else 0L
        var last: State? = null
        var reader: WhoIndexes? = null
        var there = emptyList<String>()
        var looked = 0L
        while (!closed) {
            try {
                val roots = shared()
                val told = synchronized(soon) { again.also { again = false } }
                if (told || roots != last?.shared || now() - looked > drivesMs) { there = present(roots); looked = now() }
                val state = State(who(), roots, there)
                val before = last
                last = state
                if (state.present != before?.present) { watch?.close(); watch = Watch.on(state.present) }
                val came = before != null && (state.shared != before.shared || !before.present.containsAll(state.present))
                // Another source holds other names. One that only didn't answer for a while is the same source.
                val other = state.who in READERS && reader != null && state.who != reader
                // Told, even when nothing looks different: deleted and turned on again in one breath is the same state.
                if (told || came || other) next = 0
                if (state.who in READERS) reader = state.who
                if (state.who == WhoIndexes.OFF && list.size > 0) list.clear()
                if (state.who == WhoIndexes.OFF || state.who == WhoIndexes.EXPLORER) if (names.bytes > 0) names.clear()

                if (now() >= next && state.who in READERS) {
                    reading = true
                    val w = watch
                    var lost = false
                    meanwhile = { w?.take(0)?.let { c -> follow(c, state.present); lost = lost || c.lost } }
                    val whole = try { if (state.who == WhoIndexes.EXPLORER) fromExplorer(state) else fromDisk(state) } finally { reading = false; meanwhile = {} }
                    // Called off because something changed: that is looked at first, and this right after.
                    next = now() + if (!whole) (if (again) 0 else RETRY_MS) else if (lost) RETRY_MS else if (w?.whole == true) DAY_MS else HOUR_MS
                }
                val changes = watch?.take(BATCH_MS) ?: Watch.Changes()
                if (state.who != WhoIndexes.OFF) follow(changes, state.present)
                // Too much at once to be told of, or its drive went: looked at again, once that has quietened down.
                if (changes.lost) { next = minOf(next, now() + RETRY_MS); looked = 0 }
                if (watch == null) synchronized(soon) { if (!again && !closed) soon.wait(LOOK_MS) }
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                System.err.println("index: $e")
                next = maxOf(next, now() + START_MS)
                if (runCatching { Thread.sleep(LOOK_MS) }.isFailure) break
            }
        }
        watch?.close()
    }

    private fun seenBefore(): Set<String> = runCatching { known.readLines().toSet() }.getOrDefault(emptySet())

    private fun present(roots: List<String>) = roots.filter { Files.isDirectory(OwnNames.onDisk(it)) }

    private fun finish(read: List<String>, shared: List<String>) {
        val tops = tops(read)
        list.finish(read, shared) { p -> top(tops, p)?.let { !wanted(it, p) || !shows(it, p) } ?: true }
        dir.mkdirs()
        known.writeText((seenBefore().filter { it in shared } + read).distinct().joinToString("\n"))
    }

    /** One page, asked for again a few times: one busy moment would throw away minutes of reading. */
    private fun page(ask: Ask): Page? {
        repeat(4) {
            pages.ask(ask)?.let { return it }
            if (closed || again) return null
            Thread.sleep(pauseMs * 80)
        }
        return null
    }

    /** The folders to read: each shared one that no other covers. One in a place the other leaves out isn't covered. */
    private fun tops(roots: List<String>) = outermost(roots) { outer, inner -> Noise.on(outer, "$inner/x") || !shows(outer, inner) }

    private fun top(tops: List<String>, path: String) = tops.filter { HiveList.under(it, path) }.maxByOrNull { it.length }

    /** Whether [path] is there and neither it nor a folder on its way from [root] is hidden. What is known goes to [seen]. */
    private fun shows(root: String, path: String, seen: HashMap<String, Boolean> = HashMap()): Boolean {
        if (!HiveList.under(root, path)) return true
        return seen.getOrPut(path) { OwnNames.seen(path) != null } && shows(root, path.substringBeforeLast('/'), seen)
    }

    /** True when it was read to its end. */
    private fun fromExplorer(s: State): Boolean {
        val roots = s.present
        val before = seenBefore()
        list.begin()
        for (root in tops(roots)) {
            // Shared out of a place it leaves out: asked for with everything, and sifted here.
            val quiet = !Noise.on("/", "$root/x")
            val folder = OwnNames.onDisk(root).toString()
            var skip = 0
            while (true) {
                if (closed || again) return false
                val page = page(Ask("", folder, IndexOrder.NEWEST, ExplorerIndex.MOST, skip, quiet)) ?: return false
                if (page.partial) return false
                for (k in page.items) {
                    val path = VPath.of(SCHEME, k.path.replace('\\', '/')).path
                    if (!k.folder && HiveList.under(root, path) && wanted(root, path)) list(root, path, k.size, k.modified * 1_000, k.created * 1_000, first = root !in before)
                }
                list.commit()
                meanwhile()
                skip += page.items.size
                if (page.items.isEmpty() || skip >= page.total) break
                Thread.sleep(pauseMs)
            }
        }
        finish(roots, s.shared)
        return true
    }

    private fun fromDisk(s: State): Boolean {
        val roots = s.present
        val before = seenBefore()
        list.begin()
        names.Writer().use { w ->
            for (root in tops(roots)) if (!walk(root, root, first = root !in before, noiseToo = true, w::folder)) return false
            w.done()
        }
        finish(roots, s.shared)
        return true
    }

    /** A file into the list, and the folders it is in, up to the shared one. */
    private fun list(root: String, path: String, size: Long, mtime: Long, created: Long, first: Boolean) {
        list.put(path, size, mtime, created, first)
        var d = path.substringBeforeLast('/')
        while (HiveList.under(root, d) && !list.keepFolder(d)) {
            val a = OwnNames.seen(d) ?: break
            list.put(d, HiveList.FOLDER, a.lastModifiedTime().toMillis(), a.creationTime().toMillis(), first)
            d = d.substringBeforeLast('/')
        }
    }

    /**
     * Everything in the folder [top], which lies in the shared [root] or is it: listed files into the list,
     * and each folder's names to [all], those left out of the list too when [noiseToo]. False when it was called off.
     */
    private fun walk(root: String, top: String, first: Boolean, noiseToo: Boolean, all: (String, List<String>) -> Unit): Boolean {
        val open = ArrayDeque<Pair<String, ArrayList<String>>>()
        var folders = 0
        val base = OwnNames.onDisk(top)
        fun path(p: Path): String = VPath.of(SCHEME, p.toString().replace('\\', '/')).path
        Files.walkFileTree(base, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(d: Path, a: BasicFileAttributes): FileVisitResult {
                if (closed || again) return FileVisitResult.TERMINATE
                val name = d.fileName?.toString()
                // A drive's own top is marked hidden and system by Windows.
                if (d != base && name != null && (ShareReach.unseen(name) || OwnNames.hidden(a) || (!noiseToo && Noise.on(root, path(d) + "/x")))) return FileVisitResult.SKIP_SUBTREE
                if (name != null) open.lastOrNull()?.second?.add(name)
                open.addLast(path(d) to ArrayList())
                // Gently: somebody is using this PC.
                if (++folders % 100 == 0) { Thread.sleep(pauseMs); list.commit(); if (noiseToo) meanwhile() }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(f: Path, a: BasicFileAttributes): FileVisitResult {
                if (!a.isRegularFile || OwnNames.hidden(a)) return FileVisitResult.CONTINUE
                open.last().second += f.fileName.toString()
                val p = path(f)
                if (wanted(root, p)) list(root, p, a.size(), a.lastModifiedTime().toMillis(), a.creationTime().toMillis(), first)
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(f: Path, e: IOException) = FileVisitResult.CONTINUE
            override fun postVisitDirectory(d: Path, e: IOException?): FileVisitResult {
                val (folder, files) = open.removeLast()
                if (files.isNotEmpty()) all(folder, files)
                return FileVisitResult.CONTINUE
            }
        })
        list.commit()
        return !closed && !again
    }

    /**
     * What Windows told of. A file as it is now, and a folder that came with everything in it. What went is
     * taken first, so that a file that only moved is known by it. Hidden is as good as gone.
     */
    private fun follow(c: Watch.Changes, present: List<String>) {
        if (c.paths.isEmpty()) return
        val tops = tops(present)
        val seen = HashMap<String, Boolean>()
        val came = ArrayList<Pair<String, String>>()
        val went = ArrayList<String>()
        for (p in c.paths) {
            val root = top(tops, p) ?: continue
            if (Noise.on(root, "$p/x")) continue
            if (shows(root, p, seen)) came += root to p
            // Not when it only couldn't be asked about: on a drive that was just pulled everything would go.
            else if (Files.isDirectory(OwnNames.onDisk(root))) { if (list.isFolder(p)) went += p; list.gone(p) }
        }
        list.goneUnder(went)
        for ((root, p) in came) {
            val a = OwnNames.seen(p) ?: continue
            if (!a.isDirectory) { if (wanted(root, p)) list(root, p, a.size(), a.lastModifiedTime().toMillis(), a.creationTime().toMillis(), first = false) }
            else if (p in c.made) walk(root, p, first = false, noiseToo = false) { f, n -> names.add(f, n) }
        }
        list.commit()
        names.add(came.map { it.second }.filter { it in c.made })
    }

    private fun wanted(root: String, path: String): Boolean = Noise.listed(path.substringAfterLast('/')) && !Noise.on(root, path)

    override fun close() {
        closed = true
        synchronized(soon) { soon.notifyAll() }
        worker?.join(3_000)
        if (asked) list.close()
    }

    /** Windows telling of changes in the shared folders, all the way down. */
    private class Watch(private val service: WatchService, private val keys: Map<WatchKey, String>, /** Every folder is watched. */ val whole: Boolean) : AutoCloseable {
        class Changes(val paths: Set<String> = emptySet(), val made: Set<String> = emptySet(), val lost: Boolean = false) { val empty: Boolean get() = paths.isEmpty() && !lost }

        /** What happened in the next [ms], or sooner when a lot does. */
        fun take(ms: Long): Changes {
            val paths = LinkedHashSet<String>()
            val made = HashSet<String>()
            var lost = false
            val until = System.nanoTime() + ms * 1_000_000
            while (paths.size < 5_000) {
                val left = until - System.nanoTime()
                val key = (if (left <= 0) service.poll() else service.poll(left, TimeUnit.NANOSECONDS)) ?: break
                val root = keys[key]
                for (e in key.pollEvents()) {
                    if (e.kind() == StandardWatchEventKinds.OVERFLOW || root == null) { lost = true; continue }
                    val p = root.trimEnd('/') + "/" + e.context().toString().replace('\\', '/')
                    paths += p
                    if (e.kind() == StandardWatchEventKinds.ENTRY_CREATE) made += p
                }
                if (!key.reset()) lost = true
            }
            return Changes(paths, made, lost)
        }

        override fun close() { runCatching { service.close() } }

        companion object {
            fun on(roots: List<String>): Watch? {
                val top = outermost(roots)
                val s = runCatching { java.nio.file.FileSystems.getDefault().newWatchService() }.getOrNull() ?: return null
                val keys = HashMap<WatchKey, String>()
                for (r in top) runCatching {
                    val p = OwnNames.onDisk(r)
                    // Watched, a stick couldn't be taken out: Windows would call it in use.
                    if (Files.getFileStore(p).getAttribute("volume:isRemovable") == true) return@runCatching
                    keys[p.register(s, arrayOf(StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_DELETE, StandardWatchEventKinds.ENTRY_MODIFY), ExtendedWatchEventModifier.FILE_TREE)] = r
                }
                if (keys.isEmpty()) { s.close(); return null }
                return Watch(s, keys, whole = keys.size == top.size)
            }
        }
    }

    companion object {
        private const val SCHEME = "local"
        private val READERS = setOf(WhoIndexes.EXPLORER, WhoIndexes.OWN)
        private const val DAY_MS = 24 * 3_600_000L
        private const val HOUR_MS = 3_600_000L
        private const val RETRY_MS = 5 * 60_000L
        private const val BATCH_MS = 2_000L
        private const val LOOK_MS = 3_000L

        /** After a start, once the PC has had a moment: what came or went while the tool wasn't running. */
        private const val START_MS = 30_000L
        private const val SOON_MS = 10 * 60_000L

        /** Without those that lie in another of them: their files would be read twice. Unless they are [apart] from it. Pure. */
        fun outermost(roots: List<String>, apart: (outer: String, inner: String) -> Boolean = { _, _ -> false }): List<String> =
            roots.distinct().filter { r -> roots.none { it != r && HiveList.under(it, r) && !apart(it, r) } }
    }
}
