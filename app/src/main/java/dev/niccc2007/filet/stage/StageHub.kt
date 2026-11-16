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
    private val queue = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    @Volatile
    private var loaded = false

    /** Reads the Stages the first time it is called; free after. */
    suspend fun ensureLoaded() {
        if (loaded) return
        reload()
    }

    /** Reads every Stage again. */
    suspend fun reload() = withContext(Dispatchers.IO) {
        store.load()
        loaded = true
    }

    /** Runs [block] on the store in the write queue. */
    fun write(block: StageStore.() -> Unit) {
        queue.launch { runCatching { store.block() } }
    }

    /** A new, empty Stage, opened. */
    fun createAndOpen() {
        val id = newId()
        write {
            create(id)
            _open.value = id
        }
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
