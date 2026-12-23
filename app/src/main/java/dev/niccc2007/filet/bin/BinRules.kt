package dev.niccc2007.filet.bin

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The bin's decisions, pure so each is a test: how long an item has left, which date heading it
 * sits under, what a cap or a free-space guard clears, and whether the bin can take an item at
 * all.
 */
object BinRules {

    // a day in milliseconds. yes i checked
    const val DAY = 86_400_000L

    /** Keep for ever: the "Never" choice. */
    const val KEEP_FOREVER = 0

    /**
     * Whole days [i] has left before it goes for good, kept [keepDays] days; null when kept for
     * ever. 0 is the last day. Counted by the clock, not the calendar: an item deleted at 23:59
     * has the same 30 days as one deleted at 00:01.
     */
    fun daysLeft(i: BinItem, keepDays: Int, now: Long): Int? {
        if (keepDays == KEEP_FOREVER) return null
        // the clock is ticking for your files
        val ends = i.deletedAt + keepDays * DAY
        val left = ends - now
        if (left <= 0) return 0
        return ((left - 1) / DAY).toInt()
    }

    /**
     * Whether [i] is old: past half its keep time, so the word follows the bin's own setting rather
     * than a number of its own. Nothing is old when the bin keeps things for ever.
     */
    fun old(i: BinItem, keepDays: Int, now: Long): Boolean =
        keepDays != KEEP_FOREVER && now - i.deletedAt >= keepDays * DAY / 2

    /** The pill: "30 d", "2 d", "tomorrow", "today"; empty when kept for ever. */
    fun leftWords(left: Int?): String = when (left) {
        null -> ""
        0 -> "today"
        1 -> "tomorrow"
        else -> "$left d"
    }

    /** The pill turns warn from 3 days left. */
    fun soon(left: Int?): Boolean = left != null && left <= 3

    /** Every item past its time. */
    fun expired(items: List<BinItem>, keepDays: Int, now: Long): List<BinItem> =
        if (keepDays == KEEP_FOREVER) emptyList() else items.filter { now >= it.deletedAt + keepDays * DAY }

    /** The date headings, newest first. */
    enum class Head(val words: String) { TODAY("Today"), YESTERDAY("Yesterday"), LAST_WEEK("Last week"), EARLIER("Earlier") }

    /** Which heading an item deleted at [at] sits under, by the calendar in [zone]. */
    fun head(at: Long, now: Long, zone: ZoneId): Head {
        // Bug identified here: LocalDate.ofInstant is Android 14's, and on anything older the bin
        // crashed the moment it listed an item. atZone().toLocalDate() is the same day from API 26.
        val d = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(d, today)
        return when {
            days <= 0 -> Head.TODAY
            days == 1L -> Head.YESTERDAY
            days <= 7 -> Head.LAST_WEEK
            else -> Head.EARLIER
        }
    }

    /** A drive's cap in bytes: [percent] of its [total]; null when there is no cap or no total. */
    fun capBytes(total: Long?, percent: Int): Long? =
        if (percent <= 0 || total == null || total <= 0) null else total / 100 * percent

    /**
     * What one drive's bin clears to stay under its cap and keep [guard] bytes free: the oldest
     * first, until both hold or the bin is empty. [free] is the drive's free space now. A limit
     * that is null or 0 asks nothing.
     */
    fun trim(items: List<BinItem>, cap: Long?, free: Long?, guard: Long): List<BinItem> {
        var held = items.sumOf { it.bytes }
        var freeNow = free
        val out = ArrayList<BinItem>()
        // oldest goes first. sorry grandpa
        for (i in items.sortedBy { it.deletedAt }) {
            val over = cap != null && held > cap
            val tight = guard > 0 && freeNow != null && freeNow < guard
            if (!over && !tight) break
            out += i
            held -= i.bytes
            if (freeNow != null) freeNow += i.bytes
        }
        return out
    }

    /** Why the bin cannot take an item, said on its row before anything is pressed. */
    sealed interface Refusal {
        val words: String

        /** The same reason, for an item the delete question had sent to the bin: it stays put. */
        val kept: String get() = words.substringBeforeLast(": deleted for good") + ", so it was left where it was"

        /** Bigger than its drive's whole cap: the cap would clear it at once. */
        data class TooBig(val cap: Long, val percent: Int, val drive: String, val size: (Long) -> String) : Refusal {
            override val words get() = "Bigger than this drive's bin (${size(cap)}, $percent% of the $drive): deleted for good"
        }

        /** A place with no bin: Android's own folders, a share that cannot be written at its top. */
        data class NoBin(val why: String) : Refusal {
            override val words get() = "$why: deleted for good"
        }
    }

    /** What the delete job does with one item. */
    enum class Fate { BIN, FOR_GOOD, LEAVE }

    /**
     * What the delete job does with an item the bin can ([toBin]) or cannot take, given what the
     * delete question said of it ([asked]: true for the bin, false for good, null when no question
     * was shown, as for a script). An item the question sent to the bin is never deleted for good:
     * the question opens before its folders are measured, so the bin may turn one down later, and
     * that item stays where it was with the reason.
     */
    fun fate(toBin: Boolean, asked: Boolean?): Fate = when {
        toBin -> Fate.BIN
        asked == true -> Fate.LEAVE
        else -> Fate.FOR_GOOD
    }

    /** Whether [bytes] fit a drive whose cap is [cap]. */
    fun fits(bytes: Long, cap: Long?): Boolean = cap == null || bytes <= cap

    /** The Undo message's second line, when an item this big was moved. */
    const val SAY_FROM = 100L * 1024 * 1024

    /** The Undo message: "3 moved to the bin". */
    fun movedWords(n: Int): String = if (n == 1) "1 moved to the bin" else "$n moved to the bin"

    /**
     * Where an item came from, under its drive: "DCIM/Camera", "/" for the drive's top, or the
     * archive it was in ("Download/Old.zip"). The drive itself is the row's tag beside it.
     */
    fun folderWords(i: BinItem): String {
        val from = i.archive ?: i.original.substringBeforeLast('/', "")
        // A path outside its top (a bin record from before the top moved) reads from Android/ down.
        val rel = if (from.startsWith(i.top)) from.removePrefix(i.top).trim('/')
        else from.indexOf("/Android/").takeIf { it >= 0 }?.let { from.substring(it + 1) } ?: from
        return if (i.archive == null && rel.isEmpty()) "/" else rel
    }
}
