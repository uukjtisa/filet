package dev.niccc2007.filet.desktop.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.util.Properties

/** What the dashboard's graphs and figures are drawn from. The lists run oldest to newest, one value each half second. */
data class TrafficView(
    val sent: List<Long> = emptyList(),
    val received: List<Long> = emptyList(),
    /** Bytes a second, over the last two seconds. */
    val sentSpeed: Long = 0,
    val receivedSpeed: Long = 0,
    /** The file moving now, or null when nothing is. */
    val moving: String? = null,
    val sentToday: Long = 0,
    val receivedToday: Long = 0,
    /** By shared folder: today's bytes, both ways, and its own graph. */
    val folderToday: Map<String, Long> = emptyMap(),
    val folderGraph: Map<String, List<Long>> = emptyMap(),
) : java.io.Serializable

/**
 * Counts the bytes this tool moves: what its shares send and take in, and what its drives read and
 * write. A drive Windows mounts by itself goes past this process and is not counted.
 *
 * Counting is an addition under a lock for each block of a file. The graph moves twice a second,
 * and only from the first byte until it is flat again; with nothing moving there is no timer at all.
 */
internal class Traffic(private val file: File? = null, private val today: () -> LocalDate = LocalDate::now) {
    private var day = today()
    private var sentToday = 0L
    private var receivedToday = 0L
    private val folderToday = HashMap<String, Long>()

    private var sentNow = 0L
    private var receivedNow = 0L
    private val folderNow = HashMap<String, Long>()
    private var name: String? = null

    private val sent = LongArray(SAMPLES)
    private val received = LongArray(SAMPLES)
    private val folders = HashMap<String, LongArray>()

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val _view = MutableStateFlow(TrafficView())
    val view: StateFlow<TrafficView> = _view.asStateFlow()

    init {
        load()
        _view.value = look()
    }

    /** [bytes] of the file called [name] went out ([out]) or came in, through [folder] when a share moved them. */
    fun moved(name: String, bytes: Int, out: Boolean, folder: String? = null) {
        if (bytes <= 0) return
        synchronized(this) {
            turnDay()
            if (out) { sentNow += bytes; sentToday += bytes } else { receivedNow += bytes; receivedToday += bytes }
            if (folder != null) {
                folderNow.merge(folder, bytes.toLong(), Long::plus)
                folderToday.merge(folder, bytes.toLong(), Long::plus)
            }
            this.name = name
        }
        wake.trySend(Unit)
    }

    /** Moves the graph by one sample. True while there is anything on it to move. */
    @Synchronized
    fun step(): Boolean {
        turnDay()
        push(sent, sentNow)
        push(received, receivedNow)
        for (f in folderNow.keys) folders.getOrPut(f) { LongArray(SAMPLES) }
        for ((f, line) in folders) push(line, folderNow[f] ?: 0)
        folders.values.removeAll { line -> line.all { it == 0L } }
        sentNow = 0
        receivedNow = 0
        folderNow.clear()
        return sent.any { it > 0 } || received.any { it > 0 }
    }

    @Synchronized
    fun look(): TrafficView {
        val out = speed(sent)
        val into = speed(received)
        return TrafficView(
            sent.toList(), received.toList(), out, into, name.takeIf { out + into > 0 },
            sentToday, receivedToday, HashMap(folderToday), folders.mapValues { it.value.toList() },
        )
    }

    /** Runs the graph. [watching] is false while nobody can see it: the count goes on, nothing is published. */
    fun run(scope: CoroutineScope, watching: () -> Boolean) {
        scope.launch {
            while (isActive) {
                wake.receive()
                do {
                    delay(STEP_MS)
                    val more = step()
                    if (watching()) _view.value = look()
                } while (more)
                // Flat: said once more, so a window opened later doesn't start on an old picture.
                _view.value = look()
                save()
            }
        }
    }

    private fun turnDay() {
        val now = today()
        if (now == day) return
        day = now
        sentToday = 0
        receivedToday = 0
        folderToday.clear()
    }

    /** Today's figures outlive a restart. A file that can't be read or written costs only them. */
    @Synchronized
    fun save() {
        val f = file ?: return
        val p = Properties()
        p["day"] = day.toString()
        p["sent"] = sentToday.toString()
        p["received"] = receivedToday.toString()
        for ((k, v) in folderToday) p[FOLDER + k] = v.toString()
        runCatching { f.parentFile?.mkdirs(); f.writer().use { p.store(it, null) } }
    }

    private fun load() {
        val f = file?.takeIf { it.isFile } ?: return
        val p = Properties()
        if (runCatching { f.reader().use(p::load) }.isFailure || p.getProperty("day") != day.toString()) return
        fun read(key: String) = p.getProperty(key)?.toLongOrNull()?.coerceAtLeast(0) ?: 0
        sentToday = read("sent")
        receivedToday = read("received")
        for (k in p.stringPropertyNames()) if (k.startsWith(FOLDER)) folderToday[k.removePrefix(FOLDER)] = read(k)
    }

    companion object {
        /** Half a minute of graph. */
        const val SAMPLES = 60
        const val STEP_MS = 500L
        private const val OVER = 4
        private const val FOLDER = "folder."

        private fun push(line: LongArray, v: Long) {
            line.copyInto(line, 0, 1)
            line[line.lastIndex] = v
        }

        // average it or the number has a seizure
        private fun speed(line: LongArray): Long = line.takeLast(OVER).sum() * 1_000 / (OVER * STEP_MS)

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
