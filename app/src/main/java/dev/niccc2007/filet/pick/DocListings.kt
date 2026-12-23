package dev.niccc2007.filet.pick

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A folder's listing for Android's file picker, which must be answered quickly or not at all.
 *
 * Android calls an app stuck when its provider takes twenty seconds over one call, and a network
 * drive that is waking up takes that long honestly. So a listing is waited for only so long; after
 * that the picker is told it is still being read, shows its own progress line, and asks again when
 * [of]'s `landed` says the answer is here. That second ask gets the answer already read. Nothing
 * is kept past it: the next look at the folder reads the folder.
 */
internal class DocListings(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val words: (Throwable) -> String,
    private val read: suspend (VPath) -> List<VNode>,
) {
    sealed interface Answer {
        data class Here(val nodes: List<VNode>) : Answer
        data class Failed(val why: String) : Answer
        data object Reading : Answer
    }

    private class Run {
        val job = CompletableDeferred<Answer>()
        @Volatile var endedAt = 0L
        @Volatile var told = false
    }

    private val runs = HashMap<VPath, Run>()

    suspend fun of(path: VPath, waitMs: Long, landed: () -> Unit): Answer {
        val run = synchronized(runs) {
            val held = runs[path]
            // asked a second ago. same answer
            if (held != null && (held.endedAt == 0L || now() - held.endedAt < KEEP_MS)) held
            else start(path).also { runs[path] = it }
        }
        val got = withTimeoutOrNull(waitMs) { run.job.await() }
        if (got != null) {
            synchronized(runs) { if (runs[path] === run) runs.remove(path) }
            return got
        }
        val first = synchronized(runs) { !run.told.also { run.told = true } }
        if (first) run.job.invokeOnCompletion { landed() }
        return Answer.Reading
    }

    private fun start(path: VPath): Run {
        val run = Run()
        scope.launch {
            // here it is, or here's why not
            val answer = runCatching { Answer.Here(read(path)) }.getOrElse { Answer.Failed(words(it)) }
            run.endedAt = now()
            run.job.complete(answer)
        }
        return run
    }

    private companion object {
        /** A listing nobody came back for is not shown as the folder later on. */
        const val KEEP_MS = 20_000L
    }
}
