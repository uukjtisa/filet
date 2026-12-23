package dev.niccc2007.filet.browser

/**
 * What the refresh button has to re-read, for each kind of pane.
 *
 * Bug identified: every pane except a folder held stale state until the app was killed and
 * restarted. The cause is one line - `PaneController.refresh()` began with
 * `if (s.kind == PaneKind.FOLDER)` and returned otherwise - so on Nearby, Home, Shortcuts,
 * Scripts, Recent and Settings the button was drawn, enabled, tappable, and did nothing at
 * all. That is precisely the dead control R1 exists to forbid, sitting in the toolbar for
 * seven rounds.
 *
 * A table rather than a `when` inside the controller, because the failure mode is a kind
 * nobody thought about, and a table can be checked for holes. [refreshPlan] answers for every
 * [PaneKind] there is, and `RefreshTest` fails the build if a new kind is added without one.
 */
enum class RefreshTarget {
    /** Re-list the folder the pane is showing. */
    LISTING,

    /** Volumes and free space: a card unmounted while the app was backgrounded. */
    VOLUMES,

    /** Recents and new files. */
    HOME_FEED,

    /** The LAN server's own state, which is what makes the sharing button tell the truth. */
    NEARBY,

    /** Peer discovery, which goes stale the moment the network changes. */
    NEARBY_SCAN,

    /** The pinned-shortcut record. */
    SHORTCUTS,

    /** The script list and their approvals. */
    SCRIPTS,

    /** Portal's sends, read again, so one that ran out says so. */
    PORTAL,

    /** Bookmarks, which another pane or a widget may have changed. */
    BOOKMARKS,

    /**
     * Where things were left off.
     *
     * Needed even though the store is written by this process: the player writes it as a
     * track plays, and the list is a snapshot taken when the pane opened - so a pull-down
     * after listening to something is a reader asking for the thing they just did to appear.
     */
    RESUME_POINTS,

    /** Kept queues, which the heart on the player screen writes into. */
    PLAYLISTS,

    /** The Stages, read from their files again: one copied in or set aside since shows. */
    STAGES,

    /** Every drive's bin, read again. */
    BIN,

    /** The recently-opened list. */
    RECENTS,

    /** Index counts and whether a crawl is running. */
    INDEX_STATUS,

    /** Saved network connections. */
    REMOTES,

    /** The installed-app list, which changes whenever anything is installed or removed. */
    INSTALLED_APPS,

    /** The job ledger. */
    JOBS,

    /**
     * Re-query the system's media index for a category pane.
     *
     * Needed, and `RefreshTest` was right to fail the first attempt at this, which claimed a
     * category had nothing to re-read. It has: the media scanner adds rows while the pane is
     * open - take a photo, come back, and the newest thing on the phone is missing from a list
     * whose whole promise is newest first. And a file deleted from somewhere else lingers in
     * the index until the scanner notices, so the stale direction happens too.
     */
    CATEGORY,

    /**
     * Start the scanner's camera again.
     *
     * Not a re-read - there is nothing stored - but not nothing either. A camera session can
     * stall with the preview frozen on its last frame: another app took the camera and handed it
     * back, or the camera service restarted underneath. Rebinding is the one thing that recovers
     * it short of leaving the tab, and a refresh button that did nothing on this one screen
     * would be the dead button the table exists to prevent.
     */
    CAMERA,
}

/**
 * @param label what the toast says afterwards. Refreshing a pane that shows no obvious change
 *   is indistinguishable from the button being broken, which is the state this is fixing, so
 *   every refresh says what it just re-read.
 */
data class RefreshPlan(val targets: Set<RefreshTarget>, val label: String)

/**
 * Whether pulling past either end of [kind]'s pane refreshes it, with the indicator.
 *
 * Read off [refreshPlan] rather than listed again, so the plan is the one registry: a pane kind
 * cannot be added without a plan (the `when` is exhaustive), and a pane with something to
 * re-read cannot end up with the button but not the gesture. That is how the gesture was lost
 * the first time - it was attached to the folder list alone and every other tab went without.
 */
fun pullsToRefresh(kind: PaneKind): Boolean = refreshPlan(kind).targets.isNotEmpty()

// every page refreshes in its own weird way
fun refreshPlan(kind: PaneKind): RefreshPlan = when (kind) {
    PaneKind.FOLDER -> RefreshPlan(setOf(RefreshTarget.LISTING), "Folder")

    // Home is the worst offender: it shows recents, new files and the storage cards, and
    // every one of them was frozen at whenever the tab was opened.
    PaneKind.HOME -> RefreshPlan(
        setOf(
            RefreshTarget.HOME_FEED,
            RefreshTarget.RECENTS,
            RefreshTarget.VOLUMES,
            RefreshTarget.BOOKMARKS,
        ),
        "Home",
    )

    PaneKind.NEARBY -> RefreshPlan(
        setOf(RefreshTarget.NEARBY, RefreshTarget.NEARBY_SCAN),
        "Nearby",
    )

    PaneKind.SHORTCUTS -> RefreshPlan(setOf(RefreshTarget.SHORTCUTS), "Shortcuts")
    PaneKind.SCRIPTS -> RefreshPlan(setOf(RefreshTarget.SCRIPTS), "Scripts")
    // An app installed or removed while this was on screen is exactly what a refresh here is
    // for, and the list is read from PackageManager rather than cached - so the target exists
    // to re-enter that read rather than to invalidate anything.
    PaneKind.APPS -> RefreshPlan(setOf(RefreshTarget.INSTALLED_APPS), "Apps")
    PaneKind.BOOKMARKS -> RefreshPlan(setOf(RefreshTarget.BOOKMARKS), "Bookmarks")
    PaneKind.MUSIC -> RefreshPlan(setOf(RefreshTarget.PLAYLISTS), "Music")
    PaneKind.STAGES -> RefreshPlan(setOf(RefreshTarget.STAGES), "Stages")
    PaneKind.BIN -> RefreshPlan(setOf(RefreshTarget.BIN), "Bin")
    PaneKind.RESUME -> RefreshPlan(setOf(RefreshTarget.RESUME_POINTS), "Carry on")
    PaneKind.CATEGORY -> RefreshPlan(setOf(RefreshTarget.CATEGORY), "Category")
    PaneKind.SCAN -> RefreshPlan(setOf(RefreshTarget.CAMERA), "Scanner")
    // A network drive's code carries this phone's addresses, which move with the network.
    PaneKind.QR_MAKER -> RefreshPlan(setOf(RefreshTarget.REMOTES), "QR maker")
    // Listening again is what a pull can do; the page's own "Check again" re-measures.
    PaneKind.NETCHECK -> RefreshPlan(setOf(RefreshTarget.NEARBY_SCAN, RefreshTarget.REMOTES), "Network check")
    // Whether Trawl is installed is the one thing on the page that changes; ToolsScreen
    // re-checks it on the revision the refresh bumps.
    PaneKind.TOOLS -> RefreshPlan(setOf(RefreshTarget.INSTALLED_APPS), "Tools")
    PaneKind.PORTAL -> RefreshPlan(setOf(RefreshTarget.PORTAL), "Portal")
    PaneKind.RECENT -> RefreshPlan(setOf(RefreshTarget.RECENTS), "Opened")

    // The expanded new-files history is the same feed the home card shows, so refreshing it
    // re-runs the same pass rather than a second one of its own.
    PaneKind.HISTORY -> RefreshPlan(setOf(RefreshTarget.HOME_FEED), "New files")
    PaneKind.ACTIVITY -> RefreshPlan(setOf(RefreshTarget.JOBS), "Activity")
    PaneKind.REMOTES -> RefreshPlan(setOf(RefreshTarget.REMOTES), "Remotes")

    // Settings shows the index readout and the volume list, both of which move underneath it.
    PaneKind.SETTINGS -> RefreshPlan(
        setOf(RefreshTarget.INDEX_STATUS, RefreshTarget.VOLUMES),
        "Settings",
    )

    // About carries the version and the update state. Little to re-read, and re-reading
    // nothing would put the dead button back on one screen instead of seven.
    PaneKind.ABOUT -> RefreshPlan(setOf(RefreshTarget.INDEX_STATUS), "About")
}
