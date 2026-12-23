package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.VPath

/** The picture, GIF or video a send can carry beside its message. */
data class PortalAttachment(
    /** Where Filet keeps its copy: an absolute path in the app's own storage. */
    val path: String,
    val name: String,
    val size: Long,
    /** Its MIME type, `image/...` or `video/...`. */
    val type: String,
)

/** What a send may carry beside its message. Read by the manifest's reader too. */
object PortalAttach {
    /**
     * The largest attachment. It is fetched in full to be shown before anything is downloaded,
     * on a phone and in a browser, so it stays small: a picture or a short clip, not a file to
     * send. Anything larger belongs in the send itself.
     */
    const val MAX = 25L * 1024 * 1024

    /** What can be shown beside a message, as MIME patterns: what Filet's picker offers for it. */
    val TYPES = listOf("image/*", "video/*")

    /** The same, in words, for the picker's sentence. */
    const val WHAT = "a picture, GIF or video"

    /** Whether a file of MIME [type] can be shown beside a message: a picture, a GIF or a video. */
    fun shown(type: String): Boolean = type.startsWith("image/") || type.startsWith("video/")
}

/** The sections of the Portal page, in the order they are drawn. */
enum class PortalShelf(val label: String) {
    SENDING("Sending now"),
    LIVE("Live"),
    FAILED("Failed"),
    EXPIRED("Expired"),
}

/** How a host did the last time a send used it, as the dot beside it on the Portal page. */
enum class HostMark {
    /** It took everything it was given. */
    ANSWERED,

    /** It refused or dropped something, which another host then took. */
    REFUSED,

    /** Switched off. */
    OFF,

    /** Not used by a send yet. */
    NEW,
}

/** Where a send's files came from, for the hold menu's Open location. */
sealed interface PortalPlace {
    /** Every file came from [folder]: Open location opens it with all of them selected. */
    data class One(val folder: VPath, val items: List<VPath>) : PortalPlace

    /** From several folders: the link sheet lists each with its own Open location. */
    data object Several : PortalPlace

    /** Nothing to open: every file was shared in from another app, or came from the Locker. */
    data object Nowhere : PortalPlace
}

/** The Portal page's decisions, kept apart from the page so they can be tested. */
object PortalRules {

    /** The section [s] is drawn in, or null for a send still being written (a draft). */
    fun shelf(s: PortalSend, now: Long): PortalShelf? = when {
        s.draft -> null
        s.running -> PortalShelf.SENDING
        // No link: cancelled, or nothing got up.
        s.link.isEmpty() -> PortalShelf.FAILED
        s.expires in 1..now -> PortalShelf.EXPIRED
        // Some of it did not go: the rest is live, and the row says so.
        s.failed.isNotEmpty() -> PortalShelf.FAILED
        else -> PortalShelf.LIVE
    }

    /** The numbers on the summary card: each section's count, and what is live. */
    data class Summary(
        val counts: Map<PortalShelf, Int>,
        val all: Int,
        val liveBytes: Long,
        /** The live send that expires first, or null when none is live. */
        val next: PortalSend?,
    ) {
        val live: Int get() = counts[PortalShelf.LIVE] ?: 0
    }

    fun summary(sends: List<PortalSend>, now: Long): Summary {
        val shelved = sends.mapNotNull { s -> shelf(s, now)?.let { s to it } }
        val live = shelved.filter { it.second == PortalShelf.LIVE }.map { it.first }
        return Summary(
            counts = PortalShelf.entries.associateWith { sh -> shelved.count { it.second == sh } },
            all = shelved.size,
            liveBytes = live.sumOf { it.total },
            next = live.filter { it.expires > now }.minByOrNull { it.expires },
        )
    }

    /** The sends a filter shows: [only] null is All. */
    fun shown(sends: List<PortalSend>, now: Long, only: PortalShelf?): List<PortalSend> =
        sends.filter { s -> shelf(s, now).let { it != null && (only == null || it == only) } }

    /**
     * Where [files] came from. [sharedIn] says whether a path is a copy made of something shared
     * in from another app; a Locker file, saved without its path, has none either.
     */
    fun place(files: List<SentFile>, sharedIn: (VPath) -> Boolean): PortalPlace {
        val paths = files.mapNotNull { f -> f.path.takeIf { it.isNotEmpty() }?.let { runCatching { VPath.parse(it) }.getOrNull() } }
            .filterNot(sharedIn)
        if (paths.isEmpty()) return PortalPlace.Nowhere
        val parents = paths.map { it.parent }.distinct()
        val one = parents.singleOrNull()
        return if (one != null && paths.size == files.size) PortalPlace.One(one, paths) else PortalPlace.Several
    }

    /**
     * How many pieces one zip of [total] bytes goes up in over [hosts], as the send would really
     * cut it: the same planner, so the switch's cost line is never a guess.
     */
    fun pieces(total: Long, hosts: List<PortalHost>, scatter: Boolean): Int =
        if (hosts.isEmpty() || total <= 0) 1 else PortalPlan.plan(listOf(total), hosts, scatter).size.coerceAtLeast(1)

    /** [a] or [b], whichever comes first, where [NO_END] is never. */
    private fun sooner(a: Long, b: Long): Long = when {
        a == NO_END -> b
        b == NO_END -> a
        else -> minOf(a, b)
    }

    /**
     * When the list of files put on [hosts] at [at] stops opening: its longest-kept copy's end, since
     * a link opens from either copy. [NO_END] when one has no end; [at] itself when there is none.
     */
    fun longestOf(hosts: List<PortalHost>, at: Long): Long {
        val ends = hosts.map { it.until(at) }
        return if (NO_END in ends) NO_END else ends.maxOrNull() ?: at
    }

    /**
     * When a file whose pieces went to [hosts] from [at] goes: the first of those hosts to drop a
     * piece, and never after the list the link opens from ([listUntil]); [NO_END] when none ever does.
     */
    fun fileExpires(hosts: Collection<PortalHost>, at: Long, listUntil: Long): Long =
        hosts.fold(listUntil) { end, h -> sooner(end, h.until(at)) }

    /** When a send ends, from its files' ends: its first file's, [NO_END] when none has one. */
    fun sendExpires(ends: List<Long>): Long = ends.fold(NO_END, ::sooner)

    /** A file's end, falling back to its send's for a send saved before files had their own. */
    fun fileEnd(f: SentFile, send: PortalSend): Long = if (f.expires >= 0) f.expires else send.expires

    /** The ends of a send's files that went. */
    fun ends(s: PortalSend): List<Long> = s.files.filterNot { it.failed }.map { fileEnd(it, s) }

    /** Whether every file of [s] ends together, so the send's one time says it all. */
    fun oneEnd(s: PortalSend): Boolean = ends(s).distinct().size <= 1

    /** A length of time as a host keeps a file: "3 hours", "1 day", "7 days", "4 weeks", "2 months". */
    fun span(ms: Long): String {
        val hours = ms / HOUR
        val days = ms / DAY
        return when {
            ms <= 0 -> "moments"
            hours < 1 -> "${ms / 60_000} min"
            days < 1 -> plural(hours, "hour")
            days < 14 -> plural(days, "day")
            days < 60 -> plural(days / 7, "week")
            else -> plural(days / 30, "month")
        }
    }

    private fun plural(n: Long, one: String) = if (n == 1L) "1 $one" else "$n ${one}s"

    /**
     * How long a send's files are kept, from when it went ([at]) and each file's end:
     * "Kept 3 days", "Kept 3 days to 1 month", "Kept 3 days, some with no end date",
     * "Kept with no end date". Empty with no files.
     */
    fun keptRange(at: Long, ends: List<Long>): String {
        if (ends.isEmpty()) return ""
        val dated = ends.filter { it != NO_END }
        if (dated.isEmpty()) return "Kept with no end date"
        val lo = span(dated.min() - at)
        if (dated.size < ends.size) return "Kept $lo, some with no end date"
        val hi = span(dated.max() - at)
        return if (lo == hi) "Kept $lo" else "Kept $lo to $hi"
    }

    /**
     * What a host's row says it keeps: "keeps files 3 days", "keeps files 4 weeks or more" for a
     * host that keeps a small file longer than a full piece, "keeps files with no end date".
     */
    fun keepsLine(h: PortalHost): String = when (val k = h.keeps) {
        null -> "no longer sent to"
        NO_END -> "keeps files with no end date"
        else -> "keeps files " + span(k) + if (h.bySize) " or more" else ""
    }

    /** Why a host Filet used to send to is not offered any more, for the Hosts card. */
    fun whyGone(h: PortalHost): String = when (h) {
        PortalHost.TMPFILES -> "its links open a web page, not the file"
        PortalHost.ZERO_X0 -> "closed to uploads"
        PortalHost.X0AT -> "keeps a file 3 to 100 days by its size, never one exact time"
        else -> ""
    }

    /** How long [ms] is, as the page says a time left: "40 min", "3 h 12 min", "2 days". */
    fun timeLeft(ms: Long): String {
        val min = ms / 60_000
        return when {
            ms <= 0 -> "moments"
            min < 1 -> "under a minute"
            min < 60 -> "$min min"
            min < 24 * 60 -> if (min % 60 == 0L) "${min / 60} h" else "${min / 60} h ${min % 60} min"
            min < 48 * 60 -> "1 day ${(min - 24 * 60) / 60} h".removeSuffix(" 0 h")
            else -> "${min / (24 * 60)} days"
        }
    }

    /** A send's name before one is typed: the item's own name, or the first and how many more. */
    fun defaultName(names: List<String>): String = when (names.size) {
        0 -> "Filet Portal"
        1 -> names[0]
        2 -> "${names[0]} and 1 more"
        else -> "${names[0]} and ${names.size - 1} more"
    }

    /** A zip's file name for [name]: what a send packed into one zip is called. */
    fun zipName(name: String): String {
        // windows hates half the keyboard
        val clean = name.trim().replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").take(100).ifEmpty { "Filet Portal" }
        return if (clean.endsWith(".zip", ignoreCase = true)) clean else "$clean.zip"
    }

    /**
     * The dot for [host]. [last] is how it did last time: true answered, false refused, null not
     * used yet. A [test] still fresh at [now] decides it first, on or off and whatever the length:
     * it is the newest word on the host, and the row says what it was.
     */
    fun mark(host: PortalHost, on: Boolean, last: Boolean?, test: HostTest? = null, now: Long = 0): HostMark = when {
        test != null && test.fresh(now) -> if (test.ok) HostMark.ANSWERED else HostMark.REFUSED
        !on -> HostMark.OFF
        last == true -> HostMark.ANSWERED
        last == false -> HostMark.REFUSED
        else -> HostMark.NEW
    }

    /**
     * How each host in [tried] did in one send: answered when it holds any piece or the list,
     * refused when it turned something down and holds nothing. A host not tried is not judged.
     */
    fun outcomes(tried: Collection<PortalHost>, holding: Collection<PortalHost>, refused: Map<PortalHost, Int>): Map<PortalHost, Boolean> =
        tried.distinct().mapNotNull { h ->
            when {
                h in holding -> h to true
                (refused[h] ?: 0) > 0 -> h to false
                else -> null
            }
        }.toMap()

    /** The saved form of host outcomes: `id:1,id:0`. */
    fun outcomesText(m: Map<PortalHost, Boolean>): String = m.entries.joinToString(",") { "${it.key.id}:${if (it.value) 1 else 0}" }

    fun outcomesOf(text: String?): Map<PortalHost, Boolean> =
        text.orEmpty().split(',').mapNotNull { pair ->
            val host = PortalHost.of(pair.substringBefore(':').trim()) ?: return@mapNotNull null
            when (pair.substringAfter(':', "").trim()) {
                "1" -> host to true
                "0" -> host to false
                else -> null
            }
        }.toMap()
}
