package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import org.json.JSONObject

/**
 * The last clean-up, kept in the app's own storage so it can be undone: every file it wrote, the
 * tags each had before, and what it wrote over them.
 *
 * One line of JSON per file after a [header] line, appended as each file is written, so a
 * clean-up cut short can still be undone for the files it reached, and a batch of thousands is not
 * the journal written out again a thousand times. A last line cut short is skipped on reading.
 *
 * Decision: Undo restores a field only where the file still says what the clean-up wrote. A tag
 * changed since, by hand or by another app, is the newer word, and Undo puts back the clean-up
 * and nothing else.
 */
data class CleanUpJournal(val atMs: Long, val files: List<Entry>) {

    /** One file: each field's label, what it said before ("" for nothing), and what was written. */
    data class Entry(val path: VPath, val old: Map<String, String>, val new: Map<String, String>)

    fun encode(): String = header(atMs) + files.joinToString("") { line(it) }

    companion object {
        /** The first line: which version wrote it, and when. */
        fun header(atMs: Long): String = JSONObject().put("v", 1).put("at", atMs).toString() + "\n"

        /** One file's line. */
        fun line(e: Entry): String = JSONObject()
            .put("path", e.path.toString())
            .put("old", JSONObject(e.old as Map<*, *>))
            .put("new", JSONObject(e.new as Map<*, *>))
            .toString() + "\n"

        /** The journal in [text], or null when it is not one this version wrote. */
        fun decode(text: String): CleanUpJournal? = runCatching {
            val lines = text.split('\n').filter { it.isNotBlank() }
            val head = JSONObject(lines.firstOrNull() ?: return null)
            if (head.optInt("v") != 1 || !head.has("at")) return null
            val files = lines.drop(1).mapNotNull { l ->
                runCatching {
                    val f = JSONObject(l)
                    // what it said before we fixed it
                    Entry(VPath.parse(f.getString("path")), strings(f.getJSONObject("old")), strings(f.getJSONObject("new")))
                }.getOrNull()
            }
            CleanUpJournal(head.getLong("at"), files)
        }.getOrNull()

        private fun strings(o: JSONObject): Map<String, String> =
            o.keys().asSequence().associateWith { o.optString(it) }

        /**
         * The fields Undo writes to a file whose tags read [now] (label to value): each the
         * clean-up wrote, back to what it was, where the file still says what was written.
         */
        fun undo(entry: Entry, now: Map<String, String>): Map<String, String> =
            entry.new.filter { (label, wrote) -> !label.startsWith(MARK) && same(now[label], wrote) }.mapValues { (label, _) -> entry.old[label].orEmpty() }

        /**
         * The journal's mark for a cover Missing details wrote into a file that had none: under this
         * label, the release it came from. Never a tag's label, so it is never written as one.
         */
        const val COVER = "cleanup.cover"

        /**
         * The name of the file the clean-up kept the cover it wrote over in ("music-cleanup/covers/"),
         * which Undo writes back in place of taking the cover out.
         */
        const val OLD_COVER = "cleanup.cover.old"

        /** The name the clean-up gave the file ("Artist - Title.mp3"), which Undo takes back first. */
        const val RENAME = "cleanup.rename"

        /** What every journal mark starts with: never a tag's label, so never written as one. */
        private const val MARK = "cleanup."

        /** Whether [entry] added a cover, which Undo takes out again. */
        fun addedCover(entry: Entry): Boolean = entry.new.containsKey(COVER)

        // is that a change or just a space
        private fun same(a: String?, b: String): Boolean = a.orEmpty().trim() == b.trim()
    }
}
