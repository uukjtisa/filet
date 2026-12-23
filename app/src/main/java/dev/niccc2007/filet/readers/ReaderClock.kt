package dev.niccc2007.filet.readers

import android.os.SystemClock
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.readers.engine.DocReport

/**
 * Where the time goes when a document is opened and moved, in Filet's log under "reader".
 *
 * Every line says what kind of file it is, its size and how much there is of it, and times. Never a
 * name, a folder or a word out of it: a log is made to be handed to somebody.
 *
 * @param what the kind and size, from [kind].
 */
class ReaderClock(private val what: String, private val now: () -> Long = SystemClock::elapsedRealtime, private val say: (String) -> Unit = { FiletLog.i("reader", it) }) {
    // start counting. no pressure
    private val begun = now()
    private var asked = 0L

    private fun since(): Long = now() - begun

    /** The engine is about to be asked for: its own times count from here. */
    fun asking() { asked = since() }

    fun took(t: DocReport.Took, pages: Int) {
        val steps = listOf("engine up" to t.ready, "read" to t.read, "parsed" to t.parsed, "first page" to t.shown, "drawn" to t.drawn, "all of it" to t.all)
        line("asked at $asked ms", steps.filter { it.second >= 0 }.map { (name, at) -> name to asked + at }, pages)
    }

    fun pan(p: DocReport.Pan) = say("$what: moved for ${p.ms} ms, ${if (p.ms > 0) p.frames * 1000L / p.ms else 0} frames a second, ${p.missed} missed, longest ${p.worst} ms")

    fun stopped(s: DocReport.Stopped) = say("$what: stood still for ${s.ms} ms at ${s.at}, ${s.doing.name.lowercase()}")

    /** A viewer without an engine: [step] is reached now. */
    fun at(step: String, pages: Int = 0) = line(null, listOf(step to since()), pages)

    private fun line(first: String?, steps: List<Pair<String, Long>>, pages: Int) =
        say("$what${if (pages > 0) ", $pages pages or sheets" else ""}: " + (listOfNotNull(first) + steps.map { (name, at) -> "$name $at" }).joinToString(", ") + " (ms from the tap)")

    companion object {
        /** `docx, 812 KB`. Only an ending Filet knows is said: anything else could be part of a name. Pure. */
        fun kind(name: String, size: Long): String {
            val ending = name.substringAfterLast('.', "").lowercase()
            val known = if (dev.niccc2007.filet.vfs.types.FileTypes.of(ending) != null) ending else "a file"
            return known + if (size > 0) ", ${(size + 1023) / 1024} KB" else ""
        }
    }
}
