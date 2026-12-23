package dev.niccc2007.filet.browser

/**
 * Which selection actions sit on the bar, and which are behind More.
 *
 * ## Why the choice between a bar and a menu is gone
 *
 * There used to be a setting picking one of two renderings of the same list. It was a messy
 * question to ask - both answers were incomplete on their own. The bar could not hold fifteen
 * actions, so it scrolled sideways and the ones past the edge were invisible; the menu held
 * all fifteen but put every one of them two taps away, including the four anybody actually
 * uses. Neither was better, which is why the setting existed and why it was the wrong setting.
 *
 * One bar now, holding the actions worth one tap, with More opening the rest. The setting that
 * remains is the useful one: WHICH actions are worth one tap, which differs per person in a way
 * that bar-versus-menu never did.
 *
 * ## The invariant
 *
 * [split] partitions. Every live action lands on the bar or behind More, exactly once, never
 * both and never neither - an action that falls out of the partition is unreachable, and an
 * action in both places is two buttons that do the same thing. Both are silent failures, so the
 * partition is a pure function with a test rather than two filters written next to each other.
 */
object SelectionBarConfig {

    /**
     * Everything that may be put on the bar, with the words Settings uses for it.
     *
     * A fixed table rather than something derived from [selectionActions], because that
     * function needs a live selection and real callbacks to produce a list at all. A test
     * asserts this table and that function agree, which is the drift that would otherwise
     * appear as an action nobody can find.
     *
     * The extract actions are absent on purpose: they exist only when the selection is one
     * readable archive, so a permanent bar slot for them would be empty almost always.
     */
    val CHOOSABLE: List<Pair<String, String>> = listOf(
        "copy" to "Copy",
        "move" to "Move",
        "rename" to "Rename",
        "delete" to "Delete",
        "compress" to "Compress",
        "openwith" to "Open with",
        "foldericon" to "Change icon",
        "details" to "Details",
        "bookmark" to "Bookmark",
        "share" to "Share",
        "shortcut" to "Shortcut",
        "install" to "Install",
        "metadata" to "Metadata",
        "gallery" to "Send to native index",
        "copypath" to "Copy as path",
    )

    val IDS: List<String> = CHOOSABLE.map { it.first }

    fun labelFor(id: String): String? = CHOOSABLE.firstOrNull { it.first == id }?.second

    /** What a selection is usually for. Anyone who never opens Settings sees this. */
    val DEFAULT = listOf("copy", "move", "rename", "delete", "share", "compress")

    /**
     * Read a stored bar, dropping anything that no longer exists.
     *
     * Duplicates collapse rather than reject: two copies of one button is a bar that looks
     * broken, and a stored value can pick them up from a bad edit.
     *
     * Any number. The bar used to stop at five, because past five there was no room left for
     * More, the one button that must never be pushed off the edge. The buttons slide sideways
     * now, between ends that stay where they are, so More cannot be pushed anywhere and the
     * limit only got in the way of somebody who wants more of them a tap away.
     */
    fun normalise(stored: String?): List<String> {
        // a list saved as text. classy
        val parsed = stored.orEmpty()
            .split(',')
            .map { it.trim() }
            .map { RENAMED[it] ?: it }
            .filter { it.isNotEmpty() }
            .filter { it in IDS }
            .distinct()
        // An empty bar is a mistake rather than a configuration - most likely every stored id
        // having been renamed. Falling back beats a strip with nothing in it.
        return parsed.ifEmpty { DEFAULT }
    }

    /**
     * Ids that became another. Nearby and Fast share went under one Share entry, and Send
     * followed them as Send to, so a bar that held any of them holds Share in that place rather
     * than losing the button. Two of them on one bar make one Share, where the first stood.
     */
    private val RENAMED = mapOf("nearby" to "share", "fastshare" to "share", "send" to "share")

    fun encode(ids: List<String>): String = ids.joinToString(",")

    /**
     * Add or remove one entry.
     *
     * Removing the last is refused: a bar with nothing on it is one More button and a count,
     * which reads as a failure to load. Adding is never refused; see [normalise].
     */
    fun toggled(ids: List<String>, id: String): List<String> = when {
        id !in IDS -> ids
        id !in ids -> ids + id
        ids.size <= 1 -> ids
        else -> ids - id
    }

    /**
     * Move one entry, for the up and down buttons in Settings.
     *
     * The bar's order used to be the order things were switched on in, which is an order
     * nobody chose: putting Delete first meant switching off everything ahead of it and on
     * again. Out of range is a no-op rather than a clamp, as for the bottom bar - a top
     * button that silently swaps the first two is worse than a dead one.
     */
    fun moved(ids: List<String>, from: Int, to: Int): List<String> {
        if (from !in ids.indices || to !in ids.indices || from == to) return ids
        val list = ids.toMutableList()
        // musical chairs but buttons
        list.add(to, list.removeAt(from))
        return list
    }

    /**
     * The icon row across the top of the long-press menu, for a stored bar.
     *
     * The same verbs in the same order as the bar, once the bar has been arranged: the setting
     * says which actions are worth one tap, and two surfaces holding those verbs in two orders
     * means neither position is ever learnt. Topped up from [QUICK_IDS] to its length, because
     * the row is a fixed width and a bar of two would otherwise leave it mostly empty, and cut
     * to that length too: the bar slides and holds any number, the row does not slide and
     * splits its width between its buttons, so a bar of nine there would be nine slivers.
     *
     * Never arranged - the key absent - is the row exactly as it was. "Never configured" is
     * the absence of the key, as for the bottom bar, so nobody's Delete moves under their
     * thumb unless they moved it.
     */
    fun contextQuick(stored: String?): List<String> {
        if (stored.isNullOrBlank()) return QUICK_IDS
        val bar = normalise(stored)
        return (bar + QUICK_IDS.filterNot { it in bar }).take(QUICK_IDS.size)
    }

    /**
     * Partition [all] into the ones on the bar and the ones behind More.
     *
     * @param onBar ids in the order they should appear. An id with no live action is skipped
     *   rather than drawn as a gap - `install` is only there for an APK, and a hole in the bar
     *   for every other selection would be worse than a shorter bar.
     *
     * Bar order follows [onBar], because that order was chosen. The rest keep the order
     * [selectionActions] produced, because that order carries the grouping.
     */
    fun split(
        all: List<SelectionAction>,
        onBar: List<String>,
    ): Pair<List<SelectionAction>, List<SelectionAction>> {
        val bar = onBar.mapNotNull { id -> all.firstOrNull { it.id == id } }
        val taken = bar.map { it.id }.toSet()
        return bar to all.filterNot { it.id in taken }
    }
}
