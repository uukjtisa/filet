package dev.niccc2007.filet.pick

/**
 * Which pane the pick's card is drawn in.
 *
 * A one-line rule in a composable, pulled out here because it has already been wrong: the card
 * was pinned to the pane the pick STARTED in, so walking off to the Photos tab to find a picture
 * left the question behind - nothing on screen said a pick was running, nothing confirmed it and
 * nothing cancelled it either.
 *
 * Generic in the pane type, which is the whole reason this is testable. The decision is about
 * which pane and nothing else, so it needs no `PaneController`, no graph and no composition to
 * exercise, and the test reads it with strings. A pane compares as itself - `PaneController`
 * declares no `equals` - so `==` here is identity.
 */
object PickCard {

    /**
     * Whether the card belongs in [pane].
     *
     * Exactly one pane says yes, which is what keeps split view from drawing two cards for one
     * question.
     *
     * Every pick follows the eye: a file pick, a folder pick and a save alike. Bug identified
     * here: a folder or save pick was pinned to the tab it started in, on the reasoning that its
     * answer is a pane's location. Switching tabs then left nothing on screen that said a pick was
     * running, and nothing to confirm or cancel it, so the link file's folder pick could only be
     * answered from the one tab it opened in. The answer is now the location of the pane the card
     * is in - the one being looked at - so there is no second folder for it to disagree with.
     *
     * @param focused the pane being looked at.
     * @param shows whether [pane] is a place a pick can be answered from ([shows] by kind): a
     *   folder, Home, a category. Elsewhere (Settings, Music, Tools) the card steps aside while
     *   that page is in front and is back the moment a place is.
     * @param inApp true when Filet is picking for itself.
     * @param external true when another app is asking. Then there is one pane and it is this
     *   one, whatever the rest says.
     */
    fun <T> shownIn(
        focused: T?,
        pane: T,
        shows: Boolean,
        inApp: Boolean,
        external: Boolean,
    ): Boolean {
        // FIRST, and it is the whole reason this takes both flags.
        //
        // Bug identified here: the pane test used to be `the pick's pane === this pane`, which
        // answered false by itself when there was no pick - a null pane is no pane. Rewriting it
        // as "the focused pane" lost that for free, because the focused pane is always SOME
        // pane: with nothing being picked at all the card appeared anyway, in whichever pane was
        // in front, carrying the sentence a pick with no caller produces - "Choose a file / Tap
        // a file / Use this one". A chooser for nothing, that nothing could answer, covering the
        // bottom of the listing.
        //
        // The lesson is in the shape rather than the line: the old test conflated "which pane"
        // with "is anything running", and that was load-bearing by accident. Separating them
        // means the second has to be stated.
        if (!inApp && !external) return false
        if (external) return true
        return focused == pane && shows
    }

    /**
     * Whether a pane of [kind] is a place a pick can be answered from: somewhere files and
     * folders are listed to be chosen or walked through. Every other page hides the card while it
     * is in front, and the pick goes on.
     */
    fun shows(kind: dev.niccc2007.filet.browser.PaneKind): Boolean = when (kind) {
        dev.niccc2007.filet.browser.PaneKind.HOME,
        dev.niccc2007.filet.browser.PaneKind.FOLDER,
        dev.niccc2007.filet.browser.PaneKind.CATEGORY,
        dev.niccc2007.filet.browser.PaneKind.RECENT,
        dev.niccc2007.filet.browser.PaneKind.HISTORY,
        dev.niccc2007.filet.browser.PaneKind.BOOKMARKS,
        -> true
        dev.niccc2007.filet.browser.PaneKind.ABOUT,
        dev.niccc2007.filet.browser.PaneKind.SETTINGS,
        dev.niccc2007.filet.browser.PaneKind.ACTIVITY,
        dev.niccc2007.filet.browser.PaneKind.SCRIPTS,
        dev.niccc2007.filet.browser.PaneKind.NEARBY,
        dev.niccc2007.filet.browser.PaneKind.REMOTES,
        dev.niccc2007.filet.browser.PaneKind.SHORTCUTS,
        dev.niccc2007.filet.browser.PaneKind.PORTAL,
        dev.niccc2007.filet.browser.PaneKind.MUSIC,
        dev.niccc2007.filet.browser.PaneKind.STAGES,
        dev.niccc2007.filet.browser.PaneKind.APPS,
        dev.niccc2007.filet.browser.PaneKind.RESUME,
        dev.niccc2007.filet.browser.PaneKind.BIN,
        dev.niccc2007.filet.browser.PaneKind.SCAN,
        dev.niccc2007.filet.browser.PaneKind.QR_MAKER,
        dev.niccc2007.filet.browser.PaneKind.NETCHECK,
        dev.niccc2007.filet.browser.PaneKind.TOOLS,
        -> false
    }
}
