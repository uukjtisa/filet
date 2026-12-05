package dev.niccc2007.filet.browser

/**
 * Names a release has changed, read from what an older one stored.
 *
 * A stored name outlives the build that wrote it: a saved tab, a bar slot, an exported settings
 * file, and above all a home-screen shortcut, which a launcher keeps for years and hands back
 * word for word. So an old name is read as the new one for good, and only the new one is written.
 * Every reader of a stored name goes through here, which keeps one list of what was renamed.
 *
 * The Playlists tab became Music on 2026-12-05: it holds All Music and the playlists, and albums
 * and artists next. What was renamed is the page. A playlist itself is still a playlist, and the
 * playlists' own stores (`playlists.v1`, `playlists.json`, `playlists.grid`) keep their names.
 */
object Renames {

    /** A [PaneKind] by its stored name, as this build calls it. */
    private val KINDS = mapOf("PLAYLISTS" to "MUSIC")

    /** A tab's id (`TabTarget.id`, `BarItem.id`, a tab shortcut's payload) and its icon's id. */
    private val TAB_IDS = mapOf("playlists" to "music")

    /** A page's own title, saved with its tab, by the kind that carries it. */
    private val TITLES = mapOf(PaneKind.MUSIC to mapOf("Playlists" to "Music"))

    /** A screen's keys in a tab's memory: a list's kept position, a kept view choice. */
    private val KEYS = mapOf("playlists" to "music", "playlists.open" to "music.open")

    /**
     * A home-screen shortcut's name that was a renamed tab's default (`TabTarget.home`) or its
     * label, by the tab's stored id. A name typed by hand is not in here and stays.
     */
    private val PIN_NAMES = mapOf("playlists" to mapOf("Filet Playlists" to "Filet Music", "Playlists" to "Music"))

    /** The prefix a tab carries in a shortcut's id and payload (`shortcuts.TAB_PREFIX`). */
    private const val TAB = "tab:"

    /** [stored], a [PaneKind]'s name, as this build names it; unchanged when it was never renamed. */
    fun paneKind(stored: String): String = KINDS[stored] ?: stored

    /** [stored], a tab's id or its icon's id, as this build names it. */
    fun tabId(stored: String): String = TAB_IDS[stored] ?: stored

    /** A tab's saved [stored] title, for a tab of [kind]: the page's old name becomes its new one. */
    fun title(kind: PaneKind, stored: String?): String? = stored?.let { TITLES[kind]?.get(it) ?: it }

    /** A key in a tab's memory ([PaneMemory]): a place's scroll or a screen's kept choice. */
    fun key(stored: String): String = KEYS[stored] ?: stored

    /**
     * A stored `tab:<id>`, a hold-menu choice or a shortcut's id, with its tab named as this build
     * names it; anything else unchanged. For comparing and for choices Filet writes again. Never
     * for a pinned shortcut's own id: the launcher keeps that one, and a renamed id would be a
     * different shortcut.
     */
    fun tabRoute(stored: String): String = if (stored.startsWith(TAB)) TAB + tabId(stored.removePrefix(TAB)) else stored

    /** A tab shortcut's [stored] name, for a shortcut to the tab stored as [tabId]: an old default becomes the new one. */
    fun pinName(tabId: String, stored: String): String = PIN_NAMES[tabId]?.get(stored) ?: stored
}
