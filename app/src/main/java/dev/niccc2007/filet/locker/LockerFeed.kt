package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.types.FileTypes
import dev.niccc2007.filet.vfs.types.TypeKind
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What the Locker's Home shows, worked out from its index alone: nothing is opened to draw it.
 *
 * Decision: by the one file type table, as the By type view and the list's icons are, never by a
 * list of extensions here. The Locker's files are not in Android's media index, so Home's own
 * categories (MediaStore) cannot be asked. Its category pages sort by Home's six categories, by
 * type and Home's own extension list (see [LockerCategory]); [Shelf] is what a file is drawn as.
 */
object LockerFeed {

    /** The Locker's categories, in the order its Home draws them. */
    enum class Shelf(val label: String) {
        PICTURES("Pictures"),
        VIDEOS("Videos"),
        AUDIO("Audio"),
        DOCUMENTS("Documents"),
        OTHER("Other"),
    }

    // photos here, videos there, secrets everywhere
    fun shelfOf(name: String): Shelf = when (FileTypes.kindOf(FileTypes.extensionOf(name))) {
        TypeKind.IMAGE -> Shelf.PICTURES
        TypeKind.VIDEO -> Shelf.VIDEOS
        TypeKind.AUDIO -> Shelf.AUDIO
        TypeKind.DOC, TypeKind.CODE -> Shelf.DOCUMENTS
        TypeKind.ARCHIVE, TypeKind.APK, TypeKind.DEX, TypeKind.BINARY, TypeKind.OTHER, null -> Shelf.OTHER
    }

    /**
     * Every file, the last one put in first: an order, not a window, as Home's New files is. A file
     * with no time put in (an index from before it was kept) goes by its own time, as the New page
     * ([LockerNew]) sorts it, so the card and the page it opens agree.
     *
     * Bug identified here: this was every file put in during the last week, and the Home drew the
     * section only when that list had something, so a week with nothing added hid it whole.
     */
    fun newest(files: List<LockerIndex.Entry>): List<LockerIndex.Entry> =
        files.filter { it.listed }.sortedByDescending { putIn(it) }

    /** When [e] was put in, or its own time when that was never kept. */
    fun putIn(e: LockerIndex.Entry): Long = if (e.added > 0) e.added else e.mtime

    /** The file of the Locker [id] as the rest of Filet sees it: the same node the Locker's drive lists. */
    fun node(id: String, e: LockerIndex.Entry): VNode =
        VNode(path = LockerPaths.of(id, e.path), isDir = e.dir, size = if (e.dir) -1 else e.size, mtime = e.mtime)

    /** A length of time in words, largest part first: "1 hour 30 minutes", "45 seconds". */
    fun spanWords(ms: Long): String {
        val s = ms.coerceAtLeast(0L) / 1000
        fun part(n: Long, unit: String) = if (n == 0L) null else "$n $unit${if (n == 1L) "" else "s"}"
        return listOfNotNull(part(s / 3600, "hour"), part(s % 3600 / 60, "minute"), part(s % 60, "second"))
            .joinToString(" ").ifEmpty { "0 seconds" }
    }

    /** How many of the wrong tries' times the line names; older ones are counted, not listed. */
    const val TRIES_SHOWN = 4

    /**
     * The Home's line about wrong tries made while it was locked:
     * "3 wrong tries since it was last opened · today 08:41, 08:42, 08:42". The day is said once
     * for each run of tries on it, so a night's worth reads "yesterday 23:10, today 08:41".
     */
    fun triesLine(times: List<Long>, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val n = times.size
        val shown = times.takeLast(TRIES_SHOWN)
        // 24 hour clock. fight me
        val clock = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }
        var day: String? = null
        val parts = shown.map { t ->
            val d = dayWord(t, now, zone)
            val time = clock.format(Date(t))
            if (d == day) time else "$d $time".also { day = d }
        }
        val more = if (n > shown.size) "…, " else ""
        return "$n wrong ${if (n == 1) "try" else "tries"} since it was last opened · $more${parts.joinToString(", ")}"
    }

    /** "today", "yesterday", or the date, for [t] as seen at [now]. */
    fun dayWord(t: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val at = Calendar.getInstance(zone).apply { timeInMillis = t }
        val today = Calendar.getInstance(zone).apply { timeInMillis = now }
        fun same(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        if (same(at, today)) return "today"
        today.add(Calendar.DAY_OF_YEAR, -1)
        if (same(at, today)) return "yesterday"
        return SimpleDateFormat("d MMM", Locale.getDefault()).apply { timeZone = zone }.format(Date(t))
    }
}
