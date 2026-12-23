package dev.niccc2007.filet.portal

import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException

/** What a check found for one piece of a send, or for one copy of its list of files. */
enum class Found { THERE, GONE, NOT_SURE }

/** One answer, and why when it is not plain: a host that did not answer, a piece that is something else now. */
data class PieceCheck(val found: Found, val why: String = "")

/** One file of a checked send: its name, the host of each piece, and each piece's answer, null until it comes. */
data class FileCheck(val name: String, val hosts: List<String>, val pieces: List<PieceCheck?>) {
    val gone: Int get() = pieces.count { it?.found == Found.GONE }
    val unsure: Int get() = pieces.count { it?.found == Found.NOT_SURE }
    val pending: Boolean get() = pieces.any { it == null }
    val whole: Boolean get() = pieces.all { it?.found == Found.THERE }
}

/**
 * What the last check of a send found, kept with the send so its sheet and its row on the Portal
 * page say it without asking again. [at] is when it started and [ms] how long it took; while
 * [running], answers still to come are null. [failed] says why a check could not run at all.
 */
data class PortalReport(
    val at: Long,
    val ms: Long,
    val running: Boolean,
    val lists: List<PieceCheck?>,
    val listHosts: List<String>,
    val files: List<FileCheck>,
    val attachment: FileCheck? = null,
    val failed: String = "",
) {
    /** Pieces gone, the attachment's included. */
    val piecesGone: Int get() = files.sumOf { it.gone } + (attachment?.gone ?: 0)
    val filesGone: Int get() = files.count { it.gone > 0 }
    val unsure: Int get() = files.sumOf { it.unsure } + (attachment?.unsure ?: 0) + lists.count { it?.found == Found.NOT_SURE }

    /** Every copy of the list of files is gone: the link opens nothing. */
    val listGone: Boolean get() = lists.isNotEmpty() && lists.all { it?.found == Found.GONE }

    /** Something is known to be gone, so the link is worth replacing. Not sure never counts. */
    val anyGone: Boolean get() = piecesGone > 0 || listGone

    fun json(): JSONObject = JSONObject().apply {
        put("at", at)
        put("ms", ms)
        if (failed.isNotEmpty()) put("why", failed)
        put("l", answers(lists))
        put("lh", JSONArray(listHosts))
        put("f", JSONArray().apply { files.forEach { put(fileJson(it)) } })
        attachment?.let { put("a", fileJson(it)) }
    }

    companion object {
        /** A saved report, or null when it is damaged. A report saved while it ran reads as finished. */
        fun of(o: JSONObject?): PortalReport? = runCatching {
            if (o == null) return null
            val f = o.getJSONArray("f")
            PortalReport(
                o.getLong("at"), o.optLong("ms"), running = false,
                lists = answersOf(o.getJSONArray("l")),
                listHosts = strings(o.optJSONArray("lh")),
                files = (0 until f.length()).map { fileOf(f.getJSONObject(it)) },
                attachment = o.optJSONObject("a")?.let { fileOf(it) },
                failed = o.optString("why"),
            )
        }.getOrNull()

        private fun fileJson(f: FileCheck) = JSONObject().put("n", f.name).put("h", JSONArray(f.hosts)).put("p", answers(f.pieces))

        private fun fileOf(o: JSONObject): FileCheck {
            val pieces = answersOf(o.getJSONArray("p"))
            val hosts = strings(o.optJSONArray("h"))
            return FileCheck(o.getString("n"), List(pieces.size) { hosts.getOrElse(it) { "a host" } }, pieces)
        }

        /** Each answer as one string: "T", "G", "N", then "|why" when there is one; "" for none. */
        private fun answers(list: List<PieceCheck?>) = JSONArray().apply {
            list.forEach { c ->
                put(if (c == null) "" else c.found.name.take(1) + if (c.why.isEmpty()) "" else "|" + c.why)
            }
        }

        private fun answersOf(a: JSONArray): List<PieceCheck?> = (0 until a.length()).map { i ->
            val text = a.getString(i)
            val found = when (text.take(1)) {
                "T" -> Found.THERE
                "G" -> Found.GONE
                "N" -> Found.NOT_SURE
                else -> null
            }
            // An answer that never came, saved by a check cut short, is a host that did not answer.
            found?.let { PieceCheck(it, text.substringAfter('|', "")) } ?: PieceCheck(Found.NOT_SURE, PortalCheck.NO_ANSWER)
        }

        private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    }
}

/**
 * Check: is every piece of a send still on its host? Each piece and each copy of the list of
 * files is asked for its first [HEAD] bytes, never the whole file, so a send of any size is
 * checked in seconds.
 *
 * Decision: a range read of 16 bytes, not HEAD. Litterbox answers HEAD with 200 for a file that
 * does not exist (checked 2026-12-02), so HEAD would call a gone piece there. Every sealed piece
 * starts with [PortalCrypto.MAGIC] and has a size known to the byte ([PortalCrypto.sealedSize]),
 * so the four bytes and the size in Content-Range together catch a host that answers with
 * something else in the file's place: tmpfiles began answering saved links with its web page.
 *
 * Decision: a host that does not answer, or answers busy, is Not sure, never Gone. Calling a piece
 * gone on a timeout would have Share again send up what is still there.
 */
object PortalCheck {
    /** How much of each piece is asked for. */
    const val HEAD = 16

    /** How long one answer is waited for. */
    const val TIMEOUT_MS = 10_000

    /**
     * Requests in flight at once, over every send being checked: as many as a send puts up at
     * once ([PortalUpload.AT_ONCE]), so checking a send takes no longer per piece than sending it.
     */
    const val AT_ONCE = PortalUpload.AT_ONCE

    /**
     * Rows shown one by one in a report before the rest that are all there share one row: the
     * same cap as the list before a check, so checking a send never hides a file of it.
     *
     * Bug identified here: it was 3, so after Check a send of sixteen files showed three of them
     * and "… and 12 more", and the twelve lost their rows and their Open location with them.
     */
    const val SHOWN = 200

    const val NO_ANSWER = "did not answer in 10 s"
    const val NOT_FOUND_HERE = "can't be found from this network"
    const val OTHER = "holds something else now"
    const val LIST_NOT_KEPT = "This send's list of files was not kept on this phone, so a new one can't be written."

    /** How a host answered a range read: its code, its Content-Range, its length and the bytes it sent. */
    class Peek(val code: Int, val contentRange: String?, val length: Long, val first: ByteArray)

    /**
     * What [p], [host]'s answer for a piece, says about it. [expected] is the piece's sealed size,
     * or -1 when it is not known (a list fetched from a host rather than kept on the phone).
     */
    fun verdict(host: PortalHost?, p: Peek, expected: Long): PieceCheck {
        val code = p.code
        return when {
            code == 206 || code == 200 -> {
                // A host that ignores Range sends the whole file with 200; its length is the size.
                val total = if (code == 206) total(p.contentRange) else p.length.takeIf { it >= 0 }
                when {
                    !sealed(p.first) -> PieceCheck(Found.GONE, OTHER)
                    expected >= 0 && total != null && total != expected -> PieceCheck(Found.GONE, OTHER)
                    else -> PieceCheck(Found.THERE)
                }
            }
            code in 200..299 -> PieceCheck(Found.GONE, OTHER)
            // 416: shorter than 16 bytes, so not a piece; 451: taken down.
            code == 404 || code == 410 || code == 416 || code == 451 -> PieceCheck(Found.GONE)
            // x0.at answers a missing file with 403.
            code == 403 && host == PortalHost.X0AT -> PieceCheck(Found.GONE)
            code == 429 -> PieceCheck(Found.NOT_SURE, "is busy")
            else -> PieceCheck(Found.NOT_SURE, "answered $code")
        }
    }

    /** A request that failed before any answer. A host this network cannot find is still Not sure: another network may. */
    fun failed(e: Throwable): PieceCheck = PieceCheck(
        Found.NOT_SURE,
        when {
            e is SocketTimeoutException -> NO_ANSWER
            PortalUpload.notFound(e) -> NOT_FOUND_HERE
            else -> "could not be reached"
        },
    )

    /** The total in a Content-Range such as `bytes 0-15/1234`, or null when it is `*` or missing. */
    fun total(contentRange: String?): Long? = contentRange?.substringAfterLast('/', "")?.trim()?.toLongOrNull()

    /** Whether [head] starts as a sealed piece does. */
    fun sealed(head: ByteArray): Boolean =
        head.size >= PortalCrypto.MAGIC.size && PortalCrypto.MAGIC.indices.all { head[it] == PortalCrypto.MAGIC[it] }

    // ── what the sheet and the row say ──

    enum class Tone { GOOD, WARN, BAD }

    /** A row's second line, its tag, and whether the line is bad news. A null [tag] is still being checked. */
    data class Verdict(val line: String, val tag: String?, val tone: Tone, val lineTone: Tone? = null)

    /** One file's row: "1 piece · Litterbox" and There, "piece 7 gone on Litterbox" and 10 of 12. */
    fun file(f: FileCheck): Verdict {
        val n = f.pieces.size
        val there = f.pieces.count { it?.found == Found.THERE }
        return when {
            f.gone > 0 -> {
                val gone = f.pieces.withIndex().filter { it.value?.found == Found.GONE }
                val words = gone.take(3).map { (i, c) ->
                    val which = if (n == 1) "" else "piece ${i + 1} "
                    if (c!!.why.isEmpty()) "${which}gone on ${f.hosts[i]}" else "${which}on ${f.hosts[i]} ${c.why}"
                }
                val more = if (gone.size > 3) " · ${gone.size - 3} more gone" else ""
                Verdict(words.joinToString(" · ") + more, if (there == 0) "Gone" else "$there of $n", Tone.BAD, Tone.BAD)
            }
            f.pending -> Verdict(plural(n, "piece", "pieces") + " · " + f.hosts.distinct().joinToString(", "), null, Tone.GOOD)
            f.unsure > 0 -> {
                val i = f.pieces.indexOfFirst { it?.found == Found.NOT_SURE }
                Verdict("${f.hosts[i]} ${f.pieces[i]!!.why}", "Not sure", Tone.WARN, Tone.WARN)
            }
            else -> Verdict(plural(n, "piece", "pieces") + " · " + f.hosts.distinct().joinToString(", "), "There", Tone.GOOD)
        }
    }

    /** The list of files' row: how many of its copies are there. */
    fun list(r: PortalReport): Verdict {
        val n = r.lists.size
        val there = r.lists.count { it?.found == Found.THERE }
        val what = "the first thing the link asks for"
        return when {
            r.listGone -> Verdict("gone, so the link opens nothing", "Gone", Tone.BAD, Tone.BAD)
            r.lists.any { it == null } -> Verdict(what, null, Tone.GOOD)
            there == n -> Verdict(what, if (n == 1) "There" else "$there of $n copies", Tone.GOOD)
            there > 0 -> {
                val i = r.lists.indexOfFirst { it?.found != Found.THERE }
                val host = r.listHosts.getOrElse(i) { "a host" }
                val word = if (r.lists[i]?.found == Found.GONE) "is gone" else r.lists[i]!!.why
                Verdict("the copy on $host $word; the link opens from the other", "$there of $n copies", Tone.WARN)
            }
            else -> {
                val i = r.lists.indexOfFirst { it?.found == Found.NOT_SURE }
                Verdict("${r.listHosts.getOrElse(i) { "a host" }} ${r.lists[i]!!.why}", "Not sure", Tone.WARN, Tone.WARN)
            }
        }
    }

    /** The banner over a report, or null when nothing is known to be gone. */
    fun headline(r: PortalReport): String? = when {
        r.failed.isNotEmpty() -> r.failed
        r.listGone -> "The list of files is gone, so the link opens nothing. Share again makes a new one."
        r.filesGone > 0 -> {
            val n = r.files.size
            "${plural(r.piecesGone - (r.attachment?.gone ?: 0), "piece", "pieces")} of ${plural(r.filesGone, "file", "files")} " +
                "${if (r.piecesGone - (r.attachment?.gone ?: 0) == 1) "is" else "are"} gone: anyone opening the link gets ${n - r.filesGone} of $n files."
        }
        r.piecesGone > 0 -> "The picture with the message is gone. The files are all there."
        else -> null
    }

    /** A send's tag on the Portal page, or null while it is being checked. */
    fun row(r: PortalReport): Verdict? = when {
        r.running -> null
        r.failed.isNotEmpty() -> Verdict("", "Not checked", Tone.WARN)
        r.listGone -> Verdict("", "Link dead", Tone.BAD)
        r.piecesGone > 0 -> Verdict("", plural(r.piecesGone, "piece gone", "pieces gone"), Tone.BAD)
        r.unsure > 0 -> Verdict("", "Not sure", Tone.WARN)
        else -> Verdict("", "All there", Tone.GOOD)
    }

    /**
     * Which files of a report get a row each, and which share the last row: every file with
     * something wrong, and files that are all there until [SHOWN] rows are used, in the send's
     * order. The rest share one row, unless that is one file, which gets its own.
     */
    fun rows(files: List<FileCheck>, shown: Int = SHOWN): Pair<List<Int>, List<Int>> {
        val wrong = files.indices.filter { files[it].gone > 0 || files[it].unsure > 0 }
        val room = (shown - wrong.size).coerceAtLeast(0)
        val fine = files.indices.filterNot { it in wrong }
        var single = (wrong + fine.take(room)).sorted()
        var tail = fine.drop(room)
        if (tail.size == 1) {
            single = (single + tail).sorted()
            tail = emptyList()
        }
        return single to tail
    }

    /** The shared last row: "IMG_2032.jpg … and 10 more", all there. */
    fun tail(files: List<FileCheck>, tail: List<Int>): Verdict =
        if (tail.any { files[it].pending }) Verdict("being checked", null, Tone.GOOD)
        else Verdict("all there", "${tail.size} files", Tone.GOOD)

    // ── Share again ──

    /**
     * What Share again can do for a checked send. [onlyGone] when every gone piece can be sealed
     * again from its file on this phone; else [why] says what stops it, and only Everything
     * again is offered.
     */
    data class Again(val onlyGone: Boolean, val why: String, val pieces: Int, val bytes: Long, val names: List<String>, val kept: Int)

    /**
     * [r] against the send's parts ([lengths], each file's piece lengths in order, and
     * [attachment]'s), read from its list of files when [listKept]: without the list the new one
     * cannot be written, whatever is gone. [blocked] is, per file, why its bytes cannot be read
     * again ("is not on this phone any more"), null when they can; [attachmentBlocked] the same
     * for the picture; [hostsWhy] why no host can take the pieces now, null when one can.
     */
    fun again(
        r: PortalReport,
        listKept: Boolean,
        lengths: List<List<Long>>,
        attachment: List<Long>,
        blocked: List<String?>,
        attachmentBlocked: String?,
        hostsWhy: String?,
    ): Again {
        var pieces = 0
        var bytes = 0L
        var total = 0
        val names = ArrayList<String>()
        var why: String? = if (!listKept) LIST_NOT_KEPT else hostsWhy
        fun count(f: FileCheck, parts: List<Long>, stop: String?) {
            total += f.pieces.size
            val gone = f.pieces.indices.filter { f.pieces[it]?.found == Found.GONE }
            if (gone.isEmpty()) return
            pieces += gone.size
            bytes += gone.sumOf { parts.getOrElse(it) { 0L } }
            names += f.name
            if (why == null && stop != null) why = stop
        }
        r.files.forEachIndexed { i, f -> count(f, lengths.getOrElse(i) { emptyList() }, blocked.getOrNull(i)) }
        r.attachment?.let { count(it, attachment, attachmentBlocked) }
        // which pieces do we send again
        return Again(why == null, why.orEmpty(), pieces, bytes, names, total - pieces)
    }

    /**
     * What Only what's gone sends: "2 pieces of trip.mp4 go up (16 MB). The other 42 stay where
     * they are. The new link lasts until 18:40, as the old one." [until] is null for no end.
     */
    fun againLine(a: Again, size: String, until: String?): String {
        val up = when {
            // nothing's missing. go to bed
            a.pieces == 0 -> "Only the list of files goes up again. All ${plural(a.kept, "piece stays", "pieces stay")} where they are."
            else -> {
                val of = if (a.names.size == 1) a.names[0] else plural(a.names.size, "file", "files")
                "${plural(a.pieces, "piece", "pieces")} of $of ${if (a.pieces == 1) "goes" else "go"} up ($size). " +
                    if (a.kept == 0) "" else "The other ${a.kept} stay where they are. "
            }
        }
        val ends = if (until == null) "has no end date" else "lasts until $until"
        return up.trimEnd() + " The new link $ends, as the old one."
    }

    /** How long a check took: "1.8 s", "12 s", "1 min 4 s". */
    fun took(ms: Long): String = when {
        ms < 10_000 -> String.format(java.util.Locale.ROOT, "%.1f s", ms / 1000.0)
        ms < 60_000 -> "${ms / 1000} s"
        else -> "${ms / 60_000} min ${ms % 60_000 / 1000} s"
    }

    private fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
}
