package dev.niccc2007.filet.browser

/**
 * Filet's pages in Quick access: the Bin, Music, a tool, Settings, beside Home and the bookmarked
 * folders. Kept as [TabTarget] ids in the order they were added, the one registry every way of
 * opening a page already reads (the tab bar, home-screen shortcuts).
 *
 * Decision: a list of page ids of its own, not pages written into the bookmarks as made-up
 * paths. A bookmark is a place on a drive: it is stat'ed, renamed, scrubbed of the Locker and
 * listed in All bookmarks as a folder. A page is none of those, and a fake path would have to be
 * special-cased by every one of them.
 *
 * Decision: a page in Quick access leaves the fold it came from (Collections, Tools, the Filet
 * card), so the side bar never lists it twice. With the Quick access card hidden it is drawn in
 * its own fold again: hiding a card must never make a page unreachable.
 */
object QuickPages {

    /** Home is always first in Quick access; it is never added or taken away. */
    fun canJoin(target: TabTarget): Boolean = target != TabTarget.HOME

    fun decode(raw: String?): List<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun encode(ids: List<String>): String = ids.joinToString(",")

    /** [ids] with [id] added at the end, or taken out. */
    fun toggled(ids: List<String>, id: String, on: Boolean): List<String> =
        if (on) (if (id in ids) ids else ids + id) else ids - id

    /** The pages Quick access draws, in the order added; an id this build does not know is skipped. */
    fun pages(ids: List<String>): List<TabTarget> =
        ids.mapNotNull { id -> TabTarget.entries.firstOrNull { it.id == id && canJoin(it) } }

    /**
     * Whether a fold draws its row for [target]: always, unless the page is in Quick access and
     * the Quick access card is on screen ([quickShown]). A row with no page is always drawn.
     */
    fun inFold(target: TabTarget?, ids: List<String>, quickShown: Boolean): Boolean =
        target == null || !quickShown || target.id !in ids
}
