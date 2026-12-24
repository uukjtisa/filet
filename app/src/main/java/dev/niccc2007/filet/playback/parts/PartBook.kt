package dev.niccc2007.filet.playback.parts

import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/** A named place in a film or a song, from its beginning in ms. */
data class Chapter(val at: Long, val name: String) {
    /** The same one read back out of a file: containers keep the time in units of their own. */
    fun same(o: Chapter): Boolean = abs(at - o.at) <= NEAR && name.trim() == o.name.trim()

    companion object {
        const val MOST_NAME = 200
        private const val NEAR = 60L
    }
}

/** A stretch that is played over and over. */
data class MediaPart(val from: Long, val to: Long, val name: String = "") {
    fun sameStretch(o: MediaPart): Boolean = from == o.from && to == o.to

    /** With its beginning at [ms]: never past its end, nor nearer to it than [LEAST]. */
    fun startingAt(ms: Long): MediaPart = copy(from = ms.coerceIn(0, (to - LEAST).coerceAtLeast(0)))

    fun endingAt(ms: Long, duration: Long): MediaPart = copy(to = ms.coerceIn(from + LEAST, duration.coerceAtLeast(from + LEAST)))

    /** Kept inside a file of [duration], or null when there is no room for it: the file under this name may be another now. */
    fun within(duration: Long): MediaPart? = if (from + LEAST > duration) null else copy(to = to.coerceAtMost(duration)).takeIf { it.to - it.from >= LEAST }

    /** One end taken to [ms] by a finger. */
    fun moved(end: PartEnd, ms: Long, duration: Long): MediaPart = if (end == PartEnd.FROM) startingAt(ms) else endingAt(ms, duration)

    /**
     * What is heard once a finger lets go of [end]: the beginning, or the last moments before the end, so
     * that the join is judged at once and not after the whole part has gone by.
     */
    fun heardAfter(end: PartEnd): Long = if (end == PartEnd.FROM) from else (to - TAIL).coerceAtLeast(from)

    companion object {
        /** The nearest its two ends come. */
        const val LEAST = 200L

        /** What the first part of a file is: from here, for as long as there is something to hear of it. */
        fun around(at: Long, duration: Long): MediaPart? {
            if (duration < LEAST) return null
            val long = FIRST.coerceAtMost(duration)
            val from = at.coerceIn(0, duration - long)
            return MediaPart(from, from + long)
        }

        private const val FIRST = 15_000L
        private const val TAIL = 1_500L
    }
}

/** One end of a [MediaPart], as a handle on the bar. */
enum class PartEnd { FROM, TO }

/** What a finger on the bar has hold of, and where the bar is cut for chapters. Pure, in the bar's own pixels. */
object PartBar {
    /**
     * The handle within [reach] of a touch at [x], or null for the bar itself. The nearer one; and when both
     * stand on the same spot, the one on the touch's side, so that they can always be drawn apart again.
     */
    fun grabbed(x: Float, from: Float, to: Float, reach: Float): PartEnd? {
        val a = abs(x - from)
        val b = abs(x - to)
        if (minOf(a, b) > reach) return null
        return if (a == b) (if (x < (from + to) / 2 || from >= to && x < from) PartEnd.FROM else PartEnd.TO) else if (a < b) PartEnd.FROM else PartEnd.TO
    }

    /**
     * Where the bar is cut, from the beginning of each chapter. Cuts nearer than [least] to the one before
     * are left out: a book of two hundred chapters would be all gaps and no bar.
     */
    fun cuts(starts: List<Long>, duration: Long, width: Float, least: Float): List<Float> {
        if (duration <= 0 || width <= 0f) return emptyList()
        val out = ArrayList<Float>()
        var last = 0f
        for (s in starts) {
            val x = (s.toDouble() / duration * width).toFloat()
            if (x - last >= least && width - x >= least) { out.add(x); last = x }
        }
        return out
    }
}

/** A chapter as a list and the bar show it. [own]: made here, so it can be renamed and taken off. */
data class ShownChapter(val at: Long, val name: String, val own: Boolean)

/**
 * What is remembered for one film or song: the chapters made here, the parts kept, and the last one repeated.
 *
 * [written] are the ones of [own] that Save has put into the file. They stay in [own] so that they can still
 * be renamed; and since the file then has them too, they are taken out of what is read from it.
 */
data class PartBook(
    val own: List<Chapter> = emptyList(),
    val written: List<Chapter> = emptyList(),
    val favourites: List<MediaPart> = emptyList(),
    val last: MediaPart? = null,
) {
    val empty: Boolean get() = own.isEmpty() && written.isEmpty() && favourites.isEmpty() && last == null

    /** The file's own chapters, without the ones Save put there. */
    private fun base(inFile: List<Chapter>): List<Chapter> = inFile.filterNot { f -> written.any { it.same(f) } }

    fun shown(inFile: List<Chapter>): List<ShownChapter> =
        (base(inFile).map { ShownChapter(it.at, it.name, own = false) } + own.map { ShownChapter(it.at, it.name, own = true) }).sortedBy { it.at }

    /** Everything the file is to have after a Save. */
    fun toSave(inFile: List<Chapter>): List<Chapter> = (base(inFile) + own).sortedBy { it.at }

    /** Whether Save has anything to do. A file that lost what was saved into it has to be saved again. */
    fun unsaved(inFile: List<Chapter>): Boolean = own != written || written.any { w -> inFile.none { it.same(w) } }

    fun saved(): PartBook = copy(written = own)

    /**
     * One more at [at]. The first one of a file with none gets one at the beginning too: what is before it
     * is a chapter like the rest.
     */
    fun added(at: Long, name: String, inFile: List<Chapter>, start: String): PartBook {
        val first = shown(inFile).isEmpty() && at > 0
        return copy(own = (own.filterNot { it.at == at } + listOfNotNull(Chapter(0, start).takeIf { first }, Chapter(at, name.take(Chapter.MOST_NAME)))).sortedBy { it.at })
    }

    fun renamed(at: Long, name: String): PartBook {
        val to = name.trim().take(Chapter.MOST_NAME)
        return if (to.isEmpty()) this else copy(own = own.map { if (it.at == at) it.copy(name = to) else it })
    }

    fun without(at: Long): PartBook = copy(own = own.filterNot { it.at == at })

    fun isFavourite(p: MediaPart): Boolean = favourites.any { it.sameStretch(p) }

    /** [p] kept, or no longer. */
    fun favourited(p: MediaPart): PartBook = copy(favourites = if (isFavourite(p)) favourites.filterNot { it.sameStretch(p) } else (favourites + p).sortedBy { it.from })

    fun partNamed(p: MediaPart, name: String): PartBook {
        val to = name.trim().take(Chapter.MOST_NAME)
        return if (to.isEmpty()) this else copy(favourites = favourites.map { if (it.sameStretch(p)) it.copy(name = to) else it })
    }

    fun write(): String = JSONObject()
        .put("own", chapters(own)).put("written", chapters(written))
        .put("favourites", JSONArray(favourites.map { json(it) })).put("last", last?.let { json(it) }).toString()

    companion object {
        private const val MOST = 2_000

        /** The chapter [at] is in: the last one that has begun, or -1 before the first. */
        fun chapterAt(all: List<ShownChapter>, at: Long): Int = all.indexOfLast { it.at <= at + 30 }

        /**
         * Where Previous chapter goes: the beginning of this one, or of the one before when this one has only
         * just begun, as Previous does with songs.
         */
        fun before(all: List<ShownChapter>, at: Long): Long? {
            val i = chapterAt(all, at)
            if (i < 0) return if (all.isEmpty()) null else 0
            return if (at - all[i].at > AGAIN || i == 0) all[i].at else all[i - 1].at
        }

        fun after(all: List<ShownChapter>, at: Long): Long? = all.getOrNull(chapterAt(all, at) + 1)?.at

        private const val AGAIN = 2_500L

        private fun chapters(l: List<Chapter>) = JSONArray(l.map { JSONObject().put("t", it.at).put("n", it.name) })
        private fun json(p: MediaPart) = JSONObject().put("a", p.from).put("b", p.to).put("n", p.name)
        private fun part(o: JSONObject?): MediaPart? = o?.let { MediaPart(it.optLong("a", -1), it.optLong("b", -1), it.optString("n").take(Chapter.MOST_NAME)) }?.takeIf { it.from >= 0 && it.to - it.from >= MediaPart.LEAST }

        fun read(raw: String?): PartBook {
            val o = runCatching { JSONObject(raw.orEmpty()) }.getOrNull() ?: return PartBook()
            fun <T : Any> list(name: String, one: (JSONObject) -> T?): List<T> =
                o.optJSONArray(name)?.let { a -> (0 until minOf(a.length(), MOST)).mapNotNull { i -> a.optJSONObject(i)?.let(one) } }.orEmpty()
            val chapter = { c: JSONObject -> Chapter(c.optLong("t", -1), c.optString("n").take(Chapter.MOST_NAME)).takeIf { it.at >= 0 } }
            return PartBook(list("own", chapter), list("written", chapter), list("favourites", ::part), part(o.optJSONObject("last")))
        }
    }
}

/** When a repeated part has to go back to its beginning. Pure. */
object PartLoop {
    /**
     * How long to wait before looking again, or 0 when it is time to go back. Slept in two steps: most of
     * the way, and then the rest by the player's own clock, since a sleep and a playhead drift apart.
     */
    fun waitMs(at: Long, part: MediaPart, speed: Float): Long {
        val left = ((part.to - at) / speed.coerceAtLeast(0.05f)).toLong()
        return when {
            left <= EARLY -> 0
            left > ROUGH * 2 -> (left - ROUGH).coerceAtMost(LONGEST)
            else -> (left - EARLY).coerceAtLeast(1)
        }
    }

    /** A seek takes a moment to be heard, so it is asked for this much before the end. */
    private const val EARLY = 8L
    private const val ROUGH = 120L

    /** Never longer in one go: the speed may have been changed meanwhile. */
    private const val LONGEST = 1_000L
}
