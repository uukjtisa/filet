package dev.niccc2007.filet.jobs

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.exp
import kotlin.math.roundToLong

/** How long finished jobs are kept, and what a job left running at a restart becomes. Pure. */
object JobHistory {

    /** The choices in Settings. 0 is forever. */
    val KEEP_CHOICES = listOf(1, 7, 30, 0)
    const val DEFAULT_KEEP_DAYS = 7

    /** However long they are kept, never more than this many rows: the list is drawn, not paged. */
    const val CAP = 300

    const val INTERRUPTED = "Filet closed before it finished"

    // 24 hours. forget daylight saving
    private const val DAY_MS = 24L * 60 * 60 * 1000

    fun keepLabel(days: Int): String = when (days) {
        0 -> "Forever"
        1 -> "1 day"
        else -> "$days days"
    }

    /**
     * What survives: every job still running, and finished ones that ended within [keepDays].
     * Newest first, capped at [CAP].
     */
    fun prune(jobs: List<Job>, now: Long, keepDays: Int): List<Job> {
        val cutoff = if (keepDays <= 0) Long.MIN_VALUE else now - keepDays * DAY_MS
        return jobs.filter { it.running || maxOf(it.endedAt, it.startedAt) >= cutoff }.take(CAP)
    }

    /**
     * A job read back from before a restart that was still running did not finish. It is shown
     * as failed with that reason - not dropped, because the folder it was copying into is half
     * full and somebody coming back to it needs to know why.
     */
    fun afterRestart(jobs: List<Job>): List<Job> = jobs.map {
        if (!it.running) {
            it.copy(cancellable = false, paused = false, canRunAgain = false)
        } else {
            it.copy(
                state = JobState.FAILED, error = INTERRUPTED, endedAt = it.startedAt,
                cancellable = false, paused = false, canRunAgain = false, bytesPerSec = null,
            )
        }
    }

    /** The heading a finished job sits under: Today, Yesterday, or its date. */
    fun dayOf(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (day) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> day.format(
                DateTimeFormatter.ofPattern(if (day.year == today.year) "EEE d MMM" else "d MMM yyyy", locale),
            )
        }
    }

    /** [jobs] in order, under day headings, by when each ended. */
    fun byDay(jobs: List<Job>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Pair<String, List<Job>>> {
        val out = LinkedHashMap<LocalDate, MutableList<Job>>()
        for (j in jobs) {
            val d = Instant.ofEpochMilli(maxOf(j.endedAt, j.startedAt)).atZone(zone).toLocalDate()
            out.getOrPut(d) { ArrayList() } += j
        }
        return out.entries.map { (d, list) ->
            dayOf(d.atStartOfDay(zone).toInstant().toEpochMilli(), now, zone) to list
        }
    }
}

/** Speed and time left. Pure. */
object JobRate {

    /**
     * How quickly the speed follows a change. Three seconds: short enough that a copy moving from
     * a card to a share shows the new speed while it is still true, long enough that one slow
     * read does not make the time left jump.
     */
    private const val TAU_MS = 3_000.0

    /**
     * The smoothed speed after one more sample, in bytes a second.
     *
     * A count that went DOWN is the next file starting from zero - the copy counts per file - and
     * says nothing about speed, so the old value stands.
     */
    fun update(previous: Double?, lastBytes: Long, lastAt: Long, bytes: Long, at: Long): Double? {
        val dt = at - lastAt
        if (dt <= 0 || bytes < lastBytes) return previous
        val instant = (bytes - lastBytes) * 1000.0 / dt
        if (previous == null) return instant
        val alpha = 1.0 - exp(-dt / TAU_MS)
        return previous + alpha * (instant - previous)
    }

    /**
     * The bar's ring: how far everything running has got, together - the average of the jobs that
     * can say. Null with nothing running; negative when nothing running can say, which the ring
     * draws as a turning arc rather than as a number it does not have.
     */
    fun overall(jobs: List<Job>): Float? {
        val running = jobs.filter { it.running }
        if (running.isEmpty()) return null
        val known = running.mapNotNull { it.progress }
        if (known.isEmpty()) return -1f
        return known.average().toFloat().coerceIn(0f, 1f)
    }

    /**
     * Time left in ms, or null when there is nothing honest to say.
     *
     * From bytes and speed when both are known; otherwise from how far it has got and how long
     * that took, once it is far enough in for the guess to mean something.
     */
    fun etaMs(job: Job, now: Long): Long? {
        val total = job.totalBytes
        val done = job.doneBytes
        val rate = job.bytesPerSec
        if (total != null && total > 0 && done != null && rate != null && rate > 1.0) {
            return ((total - done).coerceAtLeast(0) / rate * 1000.0).roundToLong()
        }
        val f = job.progress ?: return null
        if (f < 0.03f || f >= 1f) return null
        val elapsed = now - job.startedAt
        if (elapsed < 2_000) return null
        return (elapsed * (1f - f) / f).toLong()
    }
}

/** The words the activity rows are written in. Pure. */
object JobText {

    fun bytes(n: Long): String {
        if (n < 1024) return "$n B"
        val units = listOf("KB", "MB", "GB", "TB")
        var v = n / 1024.0
        var i = 0
        // bytes on a diet
        while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
        return (if (v >= 100) "%.0f" else "%.1f").format(Locale.US, v) + " " + units[i]
    }

    fun rate(bytesPerSec: Double): String = bytes(bytesPerSec.toLong()) + "/s"

    /**
     * Time left in real numbers: "12 s left", "3 min 20 s left", "1 h 5 min left". A part that is
     * zero is left out ("3 min left"), seconds stop counting once it is hours, and it never says
     * 0 s: a job still running has at least a second to go.
     */
    fun eta(ms: Long): String {
        val s = ((ms.coerceAtLeast(0) + 999) / 1000).coerceAtLeast(1)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        val parts = when {
            h > 0 -> listOf("$h h", if (m > 0) "$m min" else null)
            m > 0 -> listOf("$m min", if (sec > 0) "$sec s" else null)
            else -> listOf("$sec s")
        }
        return parts.filterNotNull().joinToString(" ") + " left"
    }

    /** "12 of 40 files", or null when the count is not known. */
    fun items(job: Job): String? {
        val total = job.totalItems ?: return null
        val done = job.doneItems ?: 0
        return "$done of $total " + if (total == 1) "item" else "items"
    }

    /** "1.2 GB of 3.4 GB", or just what has moved when the total is not known. */
    fun amount(job: Job): String? {
        val done = job.doneBytes ?: return null
        val total = job.totalBytes
        return if (total != null && total > 0) bytes(done) + " of " + bytes(total) else bytes(done) + " so far"
    }

    /**
     * What a running job's bar says under it: how far, how much, how long. "42% · 1.2 GB of
     * 3.4 GB · 2 min 10 s left", each part only when it is known - so a job that cannot measure
     * itself says what it can (a count, an amount so far) and never a made-up percentage. Null
     * when there is nothing at all to say, and for a job that is not running.
     */
    fun progressLine(job: Job, now: Long): String? {
        if (!job.running) return null
        if (job.paused) return listOfNotNull(job.progress?.let { percent(it) }, "paused").joinToString(" · ")
        val parts = listOfNotNull(
            // An open says how long it has waited: what it waits on may give no size at all.
            if (job.kind == JobKind.OPEN) elapsed(now - job.startedAt) else null,
            job.progress?.let { percent(it) },
            amount(job) ?: items(job),
            job.bytesPerSec?.takeIf { it > 1.0 }?.let(::rate),
            JobRate.etaMs(job, now)?.let(::eta),
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** Time gone, as a running clock reads it: "12 s", then "1:05". */
    fun elapsed(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s < 60) "$s s" else "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    /** A fraction as a whole percentage, never 100 before it is done. */
    fun percent(fraction: Float): String = "${(fraction.coerceIn(0f, 1f) * 100).toInt().coerceAtMost(99)}%"

    /** One fact about a job. [path] marks a value that is a location, which the sheet shortens. */
    data class Row(val label: String, val value: String, val path: Boolean = false)

    /**
     * Everything known about a job, in order. The one list both the opened row in Activity and
     * Copy details are made from.
     *
     * Bug identified here: the opened row picked its own few fields and Copy details another,
     * so a job with no From or To opened onto nothing but its buttons, while the text it copied
     * had the times, the source and the result. One list, so they cannot differ again.
     */
    fun rows(job: Job, now: Long, steady: Boolean = false): List<Row> = buildList {
        add(Row("State", job.state.name.lowercase() + if (job.paused) " (paused)" else ""))
        if (job.from.isNotEmpty()) add(Row("From", job.from, path = true))
        if (job.to.isNotEmpty()) add(Row("To", job.to, path = true))
        items(job)?.let { add(Row("Items", it)) }
        amount(job)?.let { add(Row("Data", it)) }
        // [steady]: the rows a running job keeps coming and going, held in place with a dash.
        // See [isLive].
        val held = steady && job.running
        if (job.running) {
            val speed = job.bytesPerSec?.takeIf { it > 1.0 }?.let(::rate)
            if (speed != null || held) add(Row("Speed", speed ?: STILL))
            val left = if (job.paused) "paused" else JobRate.etaMs(job, now)?.let(::eta)
            if (left != null || held) add(Row("Left", left ?: STILL))
        }
        if (job.detail.isNotEmpty() || held) add(Row("Detail", job.detail.ifEmpty { STILL }))
        job.error?.let { add(Row("Error", it)) }
        if (job.startedAt > 0) add(Row("Started", STAMP.format(Instant.ofEpochMilli(job.startedAt))))
        if (job.endedAt > 0) add(Row("Ended", STAMP.format(Instant.ofEpochMilli(job.endedAt))))
        took(job, now)?.let { add(Row("Duration", it)) }
        if (job.opened.isNotEmpty()) add(Row("Result", job.opened, path = true))
        add(Row("Source", job.source))
    }

    /** What a held row says while it has nothing to say yet. */
    const val STILL = "—"

    /**
     * A row whose value changes while the job runs - the file being worked on, the speed, the
     * time left, the counts - which the opened card draws on one line, cut to fit.
     *
     * Bug identified here: the opened card of a running job wrapped every value, so the line
     * naming the file being packed was one line for a short name and three for a long one, and
     * Speed and Left appeared and vanished as the rate dipped and recovered. Names change several
     * times a second while compressing, so the card grew and shrank with each one - with its
     * size animated, it shook. A live row is one line now, and the rows that come and go are
     * held in place with a dash ([rows] with `steady`), so a running card keeps one height.
     * A row that does not change (From, To, an error) still wraps, to be read in full.
     */
    fun isLive(job: Job, row: Row): Boolean = job.running && row.label in LIVE

    private val LIVE = setOf("State", "Items", "Data", "Speed", "Left", "Detail", "Duration")

    /** Everything about a job as plain text, for Copy details: its title, then [rows]. */
    fun details(job: Job, now: Long): String = buildString {
        appendLine(job.title + if (job.subtitle.isNotEmpty()) " - " + job.subtitle else "")
        append(rows(job, now).joinToString("\n") { "${it.label}: ${it.value}" })
    }

    /** How long it ran, or has run so far; null with no start recorded. */
    fun took(job: Job, now: Long): String? {
        if (job.startedAt <= 0) return null
        val end = if (job.endedAt > 0) job.endedAt else if (job.running) now else return null
        val s = ((end - job.startedAt).coerceAtLeast(0)) / 1000
        return when {
            s < 1 -> "under a second"
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min ${s % 60} s"
            else -> "${s / 3600} h ${(s % 3600) / 60} min"
        }
    }

    /** Local time to the second: what the person was looking at the clock for. */
    private val STAMP: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US).withZone(ZoneId.systemDefault())
}

/** The ledger's history as stored. Pure; tolerant of rows it cannot read, which are dropped. */
object JobCodec {

    fun encode(jobs: List<Job>): String {
        val arr = JSONArray()
        for (j in jobs) {
            val o = JSONObject()
                .put("id", j.id).put("title", j.title).put("subtitle", j.subtitle)
                .put("state", j.state.name).put("detail", j.detail)
                .put("startedAt", j.startedAt).put("endedAt", j.endedAt)
                .put("source", j.source).put("opened", j.opened).put("kind", j.kind.name)
                .put("from", j.from).put("to", j.to)
            j.progress?.let { o.put("progress", it.toDouble()) }
            j.error?.let { o.put("error", it) }
            j.doneItems?.let { o.put("doneItems", it) }
            j.totalItems?.let { o.put("totalItems", it) }
            j.doneBytes?.let { o.put("doneBytes", it) }
            j.totalBytes?.let { o.put("totalBytes", it) }
            if (j.made.isNotEmpty()) o.put("made", JSONArray(j.made))
            if (j.openedDir) o.put("openedDir", true)
            if (j.app.isNotEmpty()) o.put("app", j.app)
            j.page?.let { o.put("page", it.name) }
            arr.put(o)
        }
        return arr.toString()
    }

    fun decode(text: String): List<Job> {
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            runCatching {
                val title = o.getString("title")
                val source = o.optString("source", "Filet")
                Job(
                    id = o.getLong("id"),
                    title = title,
                    subtitle = o.optString("subtitle"),
                    state = JobState.valueOf(o.getString("state")),
                    progress = if (o.has("progress")) o.getDouble("progress").toFloat() else null,
                    detail = o.optString("detail"),
                    startedAt = o.optLong("startedAt"),
                    endedAt = o.optLong("endedAt"),
                    source = source,
                    error = if (o.has("error")) o.getString("error") else null,
                    opened = o.optString("opened"),
                    kind = runCatching { JobKind.valueOf(o.getString("kind")) }.getOrDefault(JobKind.guess(title, source)),
                    from = o.optString("from"),
                    to = o.optString("to"),
                    doneItems = if (o.has("doneItems")) o.getInt("doneItems") else null,
                    totalItems = if (o.has("totalItems")) o.getInt("totalItems") else null,
                    doneBytes = if (o.has("doneBytes")) o.getLong("doneBytes") else null,
                    totalBytes = if (o.has("totalBytes")) o.getLong("totalBytes") else null,
                    made = o.optJSONArray("made")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
                    openedDir = o.optBoolean("openedDir", false),
                    app = o.optString("app"),
                    page = JobPage.entries.firstOrNull { it.name == o.optString("page") },
                )
            }.getOrNull()
        }
    }
}
