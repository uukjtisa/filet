package dev.niccc2007.filet.jobs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * An Opening row in Activity for a file that takes a while to open, on any drive.
 *
 * Bug identified here: a big video on a drive from another app was tapped and nothing on the
 * screen moved. Google Drive hands a file over only once all of it has downloaded, so the wait
 * was real, and nothing said so: the tap read as a hang. Every open that waits now says it, the
 * same way on every drive - this phone's, a network share, another app's.
 *
 * Decision: the row appears only once an open has taken [SHOW_AFTER_MS]. A picture that opens at
 * once would otherwise put a row up and take it down in the same breath, which reads as a glitch.
 * It shows the time gone, a bar once the size of what is read is known, and Stop when the wait
 * can be stopped. It leaves when the file is open, with no finished card: the file on the screen
 * says that already. A failure stays, saying why.
 */
class OpenWatch(private val ledger: JobLedger, private val scope: CoroutineScope) {

    /** One open, from the tap to the file on screen. Every call is safe from any thread. */
    inner class Opening internal constructor(
        private val name: String,
        private val from: String,
        private val cancel: kotlinx.coroutines.Job?,
    ) {
        private val lock = Any()
        private var id: Long? = null
        private var over = false
        private var read = 0L
        private var size = 0L
        private val shown = scope.launch {
            // only show up if it's slow
            delay(SHOW_AFTER_MS)
            synchronized(lock) {
                if (over) return@launch
                id = ledger.start("Opening $name", cancel = cancel, kind = JobKind.OPEN, from = from)
                report()
            }
        }

        /** [bytes] of [total] read so far; a bar once [total] is known. */
        fun progress(bytes: Long, total: Long) = synchronized(lock) {
            read = bytes
            size = total
            report()
        }

        private fun report() {
            val i = id ?: return
            if (size <= 0) return
            // slow file. show them a number
            ledger.progress(i, (read.toFloat() / size).coerceIn(0f, 1f), name, doneBytes = read, totalBytes = size)
        }

        /** Open: the row goes and nothing is left behind. */
        fun done() = end { ledger.finish(it); ledger.remove(it) }

        /** Could not be opened: a row already up says why and stays. None is put up for it. */
        fun failed(why: String) = end { ledger.fail(it, why) }

        private fun end(close: (Long) -> Unit) = synchronized(lock) {
            if (over) return@synchronized
            over = true
            shown.cancel()
            id?.let(close)
        }
    }

    /**
     * Starts watching an open of [name]. [cancel] is what Stop ends, when the wait is work this
     * app does; [from] is where the file is, for the opened row.
     */
    fun begin(name: String, from: String = "", cancel: kotlinx.coroutines.Job? = null): Opening = Opening(name, from, cancel)

    companion object {
        /** How long an open runs before it is said. */
        const val SHOW_AFTER_MS = 600L
    }
}
