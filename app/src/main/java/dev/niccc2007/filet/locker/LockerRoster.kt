package dev.niccc2007.filet.locker

import org.json.JSONArray
import org.json.JSONObject

/**
 * The Locker this phone has, by id, with the two things about it that are read while it is
 * locked: its name and whether its card shows what is in it. Pure: [Lockers] keeps it, and the
 * rules for names and for the list running empty are here, where a test reaches them. One entry:
 * there is one Locker, and backups looked inside are not on it.
 *
 * Decision: the name is kept in Filet's settings with the drive names, unsealed, and synced with
 * the settings file where the Home screen's drive names are kept. A name is
 * not one of a Locker's secrets: it is on its card for anyone holding the phone, and it has to be
 * read to draw that card while the Locker is locked. Inside a backup the name is sealed (see
 * [LockerMeta.name]), so the file shows nothing of it to a zip program.
 *
 * The list is never empty. With no Locker made, it holds the first Locker unmade, which is what
 * Home's card offers to set up.
 */
data class LockerRoster(val entries: List<Entry>) {

    data class Entry(
        val id: String,
        val name: String,
        /** "Show what's in it while locked": its count and size on the card. */
        val showCount: Boolean = false,
    )

    init {
        require(entries.isNotEmpty()) { "a roster always has a Locker" }
        require(entries.map { it.id }.toSet().size == entries.size) { "ids repeat" }
    }

    fun of(id: String): Entry? = entries.firstOrNull { it.id == id }

    val ids: List<String> get() = entries.map { it.id }

    fun rename(id: String, name: String): LockerRoster = change(id) { it.copy(name = name) }

    fun showCount(id: String, on: Boolean): LockerRoster = change(id) { it.copy(showCount = on) }

    /**
     * Without [id]. Taking the last one away leaves the first Locker, unmade, in its place: Home
     * then offers to set one up, as on a phone that never had one.
     */
    fun remove(id: String): LockerRoster {
        val left = entries.filterNot { it.id == id }
        return LockerRoster(left.ifEmpty { listOf(Entry(LockerPaths.MAIN, FIRST_NAME)) })
    }

    fun encode(): String = JSONArray().apply {
        for (e in entries) put(JSONObject().put("id", e.id).put("name", e.name).apply { if (e.showCount) put("count", true) })
    }.toString()

    private fun change(id: String, block: (Entry) -> Entry): LockerRoster {
        require(of(id) != null) { "no Locker $id" }
        return LockerRoster(entries.map { if (it.id == id) block(it) else it })
    }

    companion object {
        /** What the first Locker is called until it is renamed: what it was always called. */
        const val FIRST_NAME = "Locker"

        const val MAX_NAME = 40

        /**
         * The list as saved, or the first Locker alone when nothing was saved: the phone had one
         * Locker, kept where it always was. [showCountBefore] is the old setting for all of it,
         * which becomes the first Locker's own. Entries that don't read are left out, not guessed.
         */
        fun decode(text: String?, showCountBefore: Boolean = false): LockerRoster {
            val read = runCatching {
                val a = JSONArray(text ?: return@runCatching null)
                (0 until a.length()).mapNotNull { i ->
                    val o = a.optJSONObject(i) ?: return@mapNotNull null
                    val id = o.optString("id").takeIf { LockerPaths.validId(it) && !LockerPaths.isBackupId(it) } ?: return@mapNotNull null
                    val name = clean(o.optString("name")) ?: if (id == LockerPaths.MAIN) FIRST_NAME else return@mapNotNull null
                    Entry(id, name, o.optBoolean("count", false))
                }.distinctBy { it.id }
            }.getOrNull()
            return if (read.isNullOrEmpty()) LockerRoster(listOf(Entry(LockerPaths.MAIN, FIRST_NAME, showCountBefore))) else LockerRoster(read)
        }

        /** [typed] as a name: trimmed, inner runs of spaces made one, cut to [MAX_NAME]; null if nothing is left. */
        fun clean(typed: String?): String? =
            typed?.trim()?.replace(Regex("\\s+"), " ")?.take(MAX_NAME)?.trim()?.takeIf { it.isNotEmpty() }

        /** Why [typed] can't name a Locker here (other than [self]), or null when it can. */
        fun refusal(roster: LockerRoster, typed: String?, self: String? = null): String? {
            val name = clean(typed) ?: return "Give it a name."
            val taken = roster.entries.any { it.id != self && it.name.equals(name, ignoreCase = true) }
            return if (taken) "Another Locker is called “$name”." else null
        }
    }
}
