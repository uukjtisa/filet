package dev.niccc2007.filet.locker

import dev.niccc2007.filet.data.SectionLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * How one Locker's Home is laid out: which of its cards show and in what order, which are folded,
 * and how many of the newest files New in the Locker lists. Edited with Home's own edit state
 * (`HomeEditCards`), the same cards-and-strip screen, over the Locker's cards.
 *
 * Decision: kept in the Locker's sealed record ([LockerMeta.home]) beside its view, not in Filet's
 * settings. A backup carries the record, so a Locker brought back on another phone has the Home it
 * had, and nothing about how a Locker is arranged can be read while it is locked. The folds moved
 * here from Home's fold store for the same reason; folds kept there before are left unread, so a
 * Locker's cards start open once.
 *
 * The header and the wrong-tries line are not cards: they say what state the Locker is in and stay
 * above, as Home's edit header does.
 */
data class LockerHomeLayout(
    /** Every card in the order last arranged, or empty for the default order. */
    val order: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
    /** Cards drawn folded. Absent means open, as on Home. */
    val folds: Set<String> = emptySet(),
    /** How many of the newest files New in the Locker lists, or null for [NEW_DEFAULT]. */
    val newCount: Int? = null,
) {

    /** The cards in order, reconciled with this build's cards (see [SectionLayout.of]). */
    val layout: SectionLayout get() = SectionLayout.of(CARDS, order, hidden)

    /** How many new files the card lists: a stored count this build does not offer reads as the default. */
    val shown: Int get() = newCount?.takeIf { it in COUNTS } ?: NEW_DEFAULT

    fun withLayout(l: SectionLayout): LockerHomeLayout = copy(order = l.order, hidden = l.hidden)

    fun folded(id: String): Boolean = id in folds

    fun toggleFold(id: String): LockerHomeLayout = copy(folds = if (id in folds) folds - id else folds + id)

    fun withNewCount(n: Int): LockerHomeLayout = copy(newCount = n.takeIf { it != NEW_DEFAULT })

    fun encode(): String = JSONObject().apply {
        if (order.isNotEmpty()) put(ORDER, JSONArray(order))
        if (hidden.isNotEmpty()) put(HIDDEN, JSONArray(hidden.sorted()))
        if (folds.isNotEmpty()) put(FOLDS, JSONArray(folds.sorted()))
        newCount?.let { put(NEW_COUNT, it) }
    }.toString()

    companion object {
        const val ALL = "all"
        const val CATEGORIES = "categories"
        const val NEW = "new"

        /** The Locker Home's cards, in their default order. */
        val CARDS = listOf(ALL, CATEGORIES, NEW)

        /** The counts New in the Locker offers. */
        val COUNTS = listOf(3, 5, 8, 12)
        const val NEW_DEFAULT = 3

        val DEFAULT = LockerHomeLayout()

        private const val ORDER = "order"
        private const val HIDDEN = "hidden"
        private const val FOLDS = "folds"
        private const val NEW_COUNT = "newCount"

        /** What [json] holds; anything unreadable is left at the default, never thrown. */
        fun decode(json: String?): LockerHomeLayout {
            // layout is broken. have the normal one
            val o = runCatching { JSONObject(json ?: return DEFAULT) }.getOrNull() ?: return DEFAULT
            fun strings(key: String): List<String> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotEmpty() } }
            }
            return LockerHomeLayout(
                order = strings(ORDER).distinct(),
                hidden = strings(HIDDEN).toSet(),
                folds = strings(FOLDS).toSet(),
                newCount = if (o.has(NEW_COUNT)) o.optInt(NEW_COUNT, NEW_DEFAULT) else null,
            )
        }

        /** The layout kept in [meta], the Locker's record. */
        fun of(meta: LockerMeta): LockerHomeLayout = decode(meta.home)
    }
}

/** [meta] with [home] as its Locker's Home; the record drops the entry when it is all defaults. */
fun LockerMeta.withHome(home: LockerHomeLayout): LockerMeta =
    withHome(if (home == LockerHomeLayout.DEFAULT) null else home.encode())
