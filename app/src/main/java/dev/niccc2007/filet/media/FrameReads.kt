package dev.niccc2007.filet.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The frames being read out of videos right now, so a player can wait for the last of them.
 *
 * A phone's hardware decoder has little room beside a 4K video, and a player started while a frame
 * is still being read may be refused it and play on a slower one. Every reader of a frame that is
 * not the player goes through [reading]: previews in a list, a preview's poster, and the picture a
 * stopped video shows.
 */
class FrameReads {
    private val now = MutableStateFlow(0)

    fun <T> reading(read: () -> T): T = begin().use { read() }

    /** The same for something that ends on another thread: over when what this gives is closed. */
    fun begin(): AutoCloseable {
        now.update { it + 1 }
        val over = java.util.concurrent.atomic.AtomicBoolean(false)
        return AutoCloseable { if (over.compareAndSet(false, true)) now.update { it - 1 } }
    }

    /**
     * Returns at once when nothing is being read, else as the last read ends, and after [MOST_MS]
     * whatever is: a file on a slow drive may take longer, and a player started beside it beats
     * one that never starts.
     */
    suspend fun done() {
        withTimeoutOrNull(MOST_MS) { now.first { it == 0 } }
    }

    companion object {
        // 700 ms for one stupid frame
        const val MOST_MS = 700L
    }
}
