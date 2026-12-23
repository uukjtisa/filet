package dev.niccc2007.filet.browser

/**
 * Whether a folder pane is showing something that may already be wrong.
 *
 * ## What was actually wrong
 *
 * `navigateTo` re-lists on every open, and `restore` re-lists on back and forward, so opening
 * a folder was never the stale path. The hole was elsewhere: `reportAndRefresh` calls
 * `refreshPanes`, and `refreshPanes` re-lists **only the one or two panes on screen** - a
 * deliberate choice, with the comment "refreshing every tab would be a syscall storm", and it
 * is a fair one. The consequence nobody followed through on is that every OTHER tab keeps its
 * listing, and switching to a tab does not re-read it. So a file moved out of a folder is
 * still drawn in any tab that had that folder open, for as long as the app lives.
 *
 * ## Why a counter and not just "refresh on every tab switch"
 *
 * Re-listing on every switch is a directory read every time a thumb moves across the strip,
 * on a phone, for a folder that usually has not changed. Instead the world carries a revision
 * that every filesystem operation bumps, each pane remembers the revision it read at, and a
 * pane re-reads only when it is **visible** and **behind**. Nothing changed, nothing is read.
 *
 * This is the whole decision, isolated, because getting it wrong is either a stale screen
 * (the bug) or a syscall storm (the reason the bug existed).
 */
object FolderFreshness {

    /** A pane that has never listed anything. Deliberately not 0, which is a real revision. */
    const val NEVER = -1

    /**
     * @param isFolder only folder panes are decided here. Home, Settings, Scripts and the rest
     *   have their own answers in [refreshPlan], and re-listing them on this rule would re-run
     *   a network scan every time a tab was tapped.
     * @param hasPath a folder pane with no path has nothing to read.
     * @param loading a read is already in flight; a second one races it and the loser wins.
     * @param visible panes that are not on screen are left alone until they are, which is what
     *   keeps this from being the syscall storm it replaced.
     * @param listedAtRevision the world revision this pane last completed a listing at.
     * @param worldRevision the current revision, bumped by every operation that writes.
     * @param dragging something is being dragged right now, anywhere in the app.
     *
     * **A re-list under a drag cancels the drag.** Replacing the list replaces the row the
     * finger is on; its pointer handler is torn down with it and the gesture dies. The
     * reported symptom was dragging an item near the bottom of a pane and having it let go by
     * itself - which is the volume poll firing on its own timer, eight seconds after anything,
     * and landing mid-gesture.
     *
     * Deferring is safe and skipping would not be: the revision that made this pane stale is
     * still there when the drag ends, so the next `freshenIfStale` re-lists. The drop itself
     * bumps the revision again, so a drag that changes something re-lists immediately after.
     */
    fun shouldRelist(
        isFolder: Boolean,
        hasPath: Boolean,
        loading: Boolean,
        visible: Boolean,
        listedAtRevision: Int,
        worldRevision: Int,
        dragging: Boolean = false,
    ): Boolean {
        if (!isFolder || !hasPath) return false
        if (loading) return false
        if (!visible) return false
        if (dragging) return false
        return listedAtRevision != worldRevision
    }

    /**
     * The rows a folder shows once its listing stops, or null to leave the rows it shows.
     *
     * A listing is drawn once, whole, when it is complete; never chunk by chunk. The listing
     * arrives in the disk's own order, not the list's, so every chunk drawn is the list re-sorted
     * with rows that land above the ones already on screen.
     *
     * Bug identified here, the second time: a big folder entered with nothing on screen still
     * streamed, and its rows changed places at every chunk until the last one landed (2,328 files
     * in a phone's recycle-bin folder: seven chunks, seven different tops). Streaming was worth it
     * only while the alternative was seconds of nothing. Measured on the phone, a full stat of
     * that folder takes about 160 ms, and of a 1,272-photo camera folder about 400: the spinner
     * covers a wait that short, and a list that moves for it does not read as faster.
     *
     * The first time, on a re-list: a refresh of the folder already on screen - which is what follows
     * every delete - drew its first chunk in place of the full list. A listing arrives in the
     * disk's own order, not the list's, so the first chunk of a big folder is a scattering from
     * all through it; sorted, it replaced the rows on screen with a sparse few, and each chunk
     * after it filled in between them. In a folder of numbered files that is every row jumping
     * at once, several times, before the last chunk put the list back as it had been less one
     * row.
     *
     * A listing that FAILS part way keeps what arrived when nothing was on screen (those rows were
     * really read, and the error says the rest is missing), and otherwise leaves the rows shown.
     */
    fun <T> rowsAfter(shown: List<T>, arrived: List<T>, complete: Boolean): List<T>? = when {
        complete -> arrived
        // new files. act surprised
        shown.isEmpty() && arrived.isNotEmpty() -> arrived
        else -> null
    }
}
