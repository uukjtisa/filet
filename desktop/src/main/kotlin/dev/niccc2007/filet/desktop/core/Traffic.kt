package dev.niccc2007.filet.desktop.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDate
import java.util.Properties

/** What the dashboard's figures are drawn from. The graphs draw from the readings themselves ([Readings]). */
data class TrafficView(
    /** How many readings there have been. When it grows the window asks for the ones it hasn't. */
    val readings: Long = 0,
    /** Bytes a second, over the last two seconds. */
    val sentSpeed: Long = 0,
    val receivedSpeed: Long = 0,
    /** The file moving now, or null when nothing is, and which way it goes. */
    val moving: String? = null,
    val movingOut: Boolean = true,
    val sentToday: Long = 0,
    val receivedToday: Long = 0,
    /** By source, a shared folder or a drive: today's bytes, both ways. */
    val today: Map<String, Long> = emptyMap(),
) : java.io.Serializable

/**
 * Counts the bytes this tool moves: what its shares send and take in, and what its drives read and
 * write. A drive Windows mounts by itself goes past this process and is not counted.
 *
 * Counting is an addition under a lock for each block of a file. A reading is taken twice a second
 * while something moves, once a second while the window is there to see it, and every ten seconds
 * otherwise, which is what tells a quiet hour from an hour the PC slept.
 */
internal class Traffic(
    private val file: File? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = LocalDate::now,
) {
    private var day = today()
    private var sentToday = 0L
    private var receivedToday = 0L
    private val sourceToday = HashMap<String, Long>()

    private var sentNow = 0L
    private var receivedNow = 0L
    private val sourceNow = HashMap<Int, LongArray>()
    private var name: String? = null
    private var nameOut = true

    /** The last steps' bytes and lengths, for the speed: one half second alone jumps about. */
    private val lately = ArrayDeque<LongArray>()
    private val sources = ArrayList<String>()
    private val record = Readings()
    private val began = now()
    private var stepped = began
    private var memory = 0

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val _view = MutableStateFlow(TrafficView())
    val view: StateFlow<TrafficView> = _view.asStateFlow()

    init {
        load()
        _view.value = look()
    }

    /** [bytes] of the file called [name] went out ([out]) or came in, through the shared folder or [drive] called [source]. */
    fun moved(name: String, bytes: Int, out: Boolean, source: String? = null) {
        if (bytes <= 0) return
        synchronized(this) {
            turnDay()
            if (out) { sentNow += bytes; sentToday += bytes } else { receivedNow += bytes; receivedToday += bytes }
            if (source != null) {
                var n = sources.indexOf(source)
                if (n < 0) { n = sources.size; sources += source }
                sourceNow.getOrPut(n) { LongArray(2) }[if (out) 0 else 1] += bytes.toLong()
                sourceToday.merge(source, bytes.toLong(), Long::plus)
            }
            this.name = name
            nameOut = out
        }
        wake.trySend(Unit)
    }

    /** Whether anything moved in the last two seconds. */
    @Synchronized
    fun busy(): Boolean = sentNow > 0 || receivedNow > 0 || lately.any { it[0] > 0 || it[1] > 0 }

    /**
     * Takes a reading of the time since the last. [quiet]: up to now nothing had moved, and what has
     * just begun waits for the next one. Without it a file that starts after ten still seconds would
     * be spread thin over all of them.
     */
    @Synchronized
    fun step(quiet: Boolean = false) {
        turnDay()
        val at = now()
        // Longer than any wait: the PC slept, and the time before this step is not this step's.
        val from = maxOf(stepped, at - LONGEST_MS).coerceAtMost(at - 1)
        stepped = at
        val sent = if (quiet) 0 else sentNow
        val received = if (quiet) 0 else receivedNow
        record.add(Reading.step(from, at, sent, received, memory, if (quiet) emptyMap() else sourceNow))
        lately.addLast(longArrayOf(sent, received, at - from))
        while (lately.size > OVER) lately.removeFirst()
        if (quiet) return
        sentNow = 0
        receivedNow = 0
        sourceNow.clear()
    }

    @Synchronized
    fun look(): TrafficView {
        val ms = lately.sumOf { it[2] }.coerceAtLeast(1)
        val out = lately.sumOf { it[0] } * 1_000 / ms
        val into = lately.sumOf { it[1] } * 1_000 / ms
        return TrafficView(record.count, out, into, name.takeIf { out + into > 0 }, nameOut, sentToday, receivedToday, HashMap(sourceToday))
    }

    /** What a window that has seen [n] readings hasn't. */
    @Synchronized
    fun page(n: Long): SessionPage {
        val new = record.since(n)
        val (old, fine) = if (new == null) record.all() else null to new
        return SessionPage(record.count, record.width, old, fine, ArrayList(sources), began)
    }

    /** Off, only the last ten minutes are kept, and what is older goes now. */
    @Synchronized
    fun keepAll(yes: Boolean) { record.keep = yes }

    /** Somebody has just begun to look: say how it is now rather than at the next reading. */
    fun nudge() { wake.trySend(Unit) }

    /** Takes the readings. [watching] is false while nobody can see them: they go on, nothing is published. */
    fun run(scope: CoroutineScope, watching: () -> Boolean, readMemory: () -> Int = { 0 }) {
        scope.launch {
            var memoryAt = 0L
            while (isActive) {
                val was = busy()
                if (was) {
                    wake.tryReceive()
                    delay(STEP_MS)
                } else if (withTimeoutOrNull(if (watching()) WATCHED_MS else IDLE_MS) { wake.receive() } != null) {
                    if (now() - stepped > STEP_MS / 2) step(quiet = true)
                    if (watching()) _view.value = look()
                    delay(STEP_MS)
                }
                if (now() - memoryAt !in 0 until WATCHED_MS - 100) {
                    memory = readMemory()
                    memoryAt = now()
                }
                step()
                // Come to rest: said and saved even with nobody looking, so nothing starts on an old picture.
                val done = was && !busy()
                if (watching() || done) _view.value = look()
                if (done) save()
            }
        }
    }

    private fun turnDay() {
        val now = today()
        if (now == day) return
        day = now
        sentToday = 0
        receivedToday = 0
        sourceToday.clear()
    }

    /** Today's figures outlive a restart. A file that can't be read or written costs only them. */
    @Synchronized
    fun save() {
        val f = file ?: return
        val p = Properties()
        p["day"] = day.toString()
        p["sent"] = sentToday.toString()
        p["received"] = receivedToday.toString()
        for ((k, v) in sourceToday) p[FOLDER + k] = v.toString()
        runCatching { f.parentFile?.mkdirs(); f.writer().use { p.store(it, null) } }
    }

    private fun load() {
        val f = file?.takeIf { it.isFile } ?: return
        val p = Properties()
        if (runCatching { f.reader().use(p::load) }.isFailure || p.getProperty("day") != day.toString()) return
        fun read(key: String) = p.getProperty(key)?.toLongOrNull()?.coerceAtLeast(0) ?: 0
        sentToday = read("sent")
        receivedToday = read("received")
        for (k in p.stringPropertyNames()) if (k.startsWith(FOLDER)) sourceToday[k.removePrefix(FOLDER)] = read(k)
    }

    companion object {
        const val STEP_MS = 500L
        const val WATCHED_MS = 1_000L
        const val IDLE_MS = 10_000L
        private const val LONGEST_MS = 15_000L
        private const val OVER = 4
        private const val FOLDER = "folder."

        /** A drive's name as a source, apart from every folder's path. [where] is its letter. */
        fun drive(where: String, label: String) = DRIVE + where + "/" + label
        fun isDrive(source: String) = source.startsWith(DRIVE)
        fun driveAt(source: String): String = source.removePrefix(DRIVE).substringBefore('/')

        /** How the graphs call [source]: a drive by its letter and phone, a folder by [folder]'s answer or its own last part. */
        fun nameOf(source: String, folder: (String) -> String?): String =
            if (isDrive(source)) driveAt(source) + " " + source.removePrefix(DRIVE).substringAfter('/')
            else folder(source) ?: source.replace('\\', '/').trimEnd('/').substringAfterLast('/').ifEmpty { source }

        // no path starts like this. i checked
        private const val DRIVE = "drive>"

        /** Which of the shared [folders] holds [path]: the innermost, whichever way its slashes go. Pure. */
        fun folderOf(path: String, folders: List<String>): String? {
            val p = path.replace('\\', '/')
            return folders.filter { f ->
                val root = f.replace('\\', '/').trimEnd('/')
                p.equals(root, ignoreCase = true) || p.startsWith("$root/", ignoreCase = true)
            }.maxByOrNull { it.length }
        }
    }
}
