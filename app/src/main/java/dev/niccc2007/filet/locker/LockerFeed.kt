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
 * categories (MediaStore) cannot be asked.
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

    fun shelfOf(name: String): Shelf = when (FileTypes.kindOf(FileTypes.extensionOf(name))) {
        TypeKind.IMAGE -> Shelf.PICTURES
        TypeKind.VIDEO -> Shelf.VIDEOS
        TypeKind.AUDIO -> Shelf.AUDIO
        TypeKind.DOC, TypeKind.CODE -> Shelf.DOCUMENTS
        TypeKind.ARCHIVE, TypeKind.APK, TypeKind.DEX, TypeKind.BINARY, TypeKind.OTHER, null -> Shelf.OTHER
    }

    /** One category: how many files it has, and the newest few, whose pictures make its cover. */
    data class Group(val shelf: Shelf, val count: Int, val newest: List<LockerIndex.Entry>)

    /** How many files a cover is made of: four make a two-by-two, one fills it. */
    const val COVER = 4

    /**
     * The categories that have something in them, in [Shelf] order. An empty one is left out
     * rather than drawn at nought: five cards where two say 0 read as a Locker half broken.
     */
    fun shelves(files: List<LockerIndex.Entry>): List<Group> {
        val by = files.filter { !it.dir }.groupBy { shelfOf(it.name) }
        return Shelf.entries.mapNotNull { s ->
            val all = by[s] ?: return@mapNotNull null
            Group(s, all.size, all.sortedByDescending { it.added }.take(COVER))
        }
    }

    /** How long a file counts as new in the Locker: a week, so a Locker opened weekly sees each once. */
    const val NEW_FOR = 7L * 24 * 60 * 60 * 1000

    /** Every file added in the last [NEW_FOR], newest first. */
    fun added(files: List<LockerIndex.Entry>, now: Long): List<LockerIndex.Entry> =
        files.filter { !it.dir && it.added > 0 && now - it.added in 0..NEW_FOR }.sortedByDescending { it.added }

    /** Every file of [shelf], newest first: what its card opens. */
    fun of(shelf: Shelf, files: List<LockerIndex.Entry>): List<LockerIndex.Entry> =
        files.filter { !it.dir && shelfOf(it.name) == shelf }.sortedByDescending { it.added }

    /** The file as the rest of Filet sees it: the same node the Locker's drive lists. */
    fun node(e: LockerIndex.Entry): VNode =
        VNode(path = VPath(LockerPaths.SCHEME, e.path), isDir = e.dir, size = if (e.dir) -1 else e.size, mtime = e.mtime)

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
