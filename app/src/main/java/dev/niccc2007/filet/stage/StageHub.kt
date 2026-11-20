package dev.niccc2007.filet.stage

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Every Stage, and the one open over the app. One per process, on the graph, so the Stages page,
 * the board and every Add to Stage › read the same list.
 *
 * Writes go through one queue on the IO threads, in the order they were asked for: two saves of
 * the same Stage arriving out of order would keep the older one.
 */
class StageHub(files: StageFiles) {

    val store = StageStore(files)

    private val _open = MutableStateFlow<String?>(null)

    /** The Stage on screen, or null. A Stage is drawn over everything, as the video player is. */
    val open: StateFlow<String?> = _open.asStateFlow()

    private val _playing = MutableStateFlow<String?>(null)

    /** The Stage that is playing, or null. One at a time: see the spec's decision 14. */
    val playing: StateFlow<String?> = _playing.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val lane = Dispatchers.IO.limitedParallelism(1)
    private val queue = CoroutineScope(SupervisorJob() + lane)

    @Volatile
    private var loaded = false

    /** Reads the Stages the first time it is called; free after. */
    suspend fun ensureLoaded() {
        if (loaded) return
        reload()
    }

    /** Starts reading the Stages in [scope] if nothing has yet, so a menu built a moment later lists them. */
    fun preload(scope: CoroutineScope) {
        if (!loaded) scope.launch { ensureLoaded() }
    }

    /**
     * Reads every Stage again, in the write queue's lane.
     *
     * Bug identified here: the read ran beside the queue, so a read started a moment before a
     * New Stage was written could finish after it and publish the list from disk without the
     * new one; the open Stage then found itself missing and closed. In the lane, a read sees
     * every write asked for before it.
     */
    suspend fun reload() = withContext(lane) {
        store.load()
        loaded = true
    }

    /** Runs [block] on the store in the write queue. */
    fun write(block: StageStore.() -> Unit) {
        queue.launch { runCatching { store.block() } }
    }

    /** A file on its way to a Stage, and where in it to start playing. */
    data class Arrival(val path: String, val positionMs: Long = 0L)

    private val arrivals = HashMap<String, MutableList<Arrival>>()

    private val _arrived = MutableStateFlow(0)

    /** Counts up each time files are brought to a Stage, so an open one picks them up. */
    val arrived: StateFlow<Int> = _arrived.asStateFlow()

    /**
     * Queues [items] for Stage [id]. They are placed by the Stage itself once it is on screen,
     * because a new tile lands in the free space nearest the middle of what is shown, and only
     * the open Stage knows what that is.
     */
    fun bring(id: String, items: List<Arrival>) {
        if (items.isEmpty()) return
        synchronized(arrivals) { arrivals.getOrPut(id) { mutableListOf() } += items }
        _arrived.value++
    }

    /** What is waiting for Stage [id], handed over once. */
    fun take(id: String): List<Arrival> = synchronized(arrivals) { arrivals.remove(id).orEmpty() }

    /** A new Stage holding [items], opened. */
    fun createAndOpen(items: List<Arrival> = emptyList()) {
        val id = newId()
        bring(id, items)
        write {
            create(id)
            _open.value = id
        }
    }

    /** [items] added to Stage [id], which opens to show them where they landed. */
    fun addAndOpen(id: String, items: List<Arrival>) {
        bring(id, items)
        open(id)
    }

    /** Changes the stored Stage [id] without opening it, as the Stages page hold menu does. */
    fun change(id: String, f: (Stage) -> Stage) {
        write { get(id)?.let { save(f(it)) } }
    }

    fun open(id: String) {
        write { opened(id) }
        _open.value = id
    }

    fun close() {
        _open.value = null
    }

    fun setPlaying(id: String?) {
        _playing.value = id
    }

    companion object {
        /** Sixteen hex digits: an id that is only ever letters and digits, as the file name needs. */
        fun newId(): String = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
    }
}
