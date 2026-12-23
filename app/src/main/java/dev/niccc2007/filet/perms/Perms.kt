package dev.niccc2007.filet.perms

/**
 * Every permission Filet uses, what it is for, and how it is obtained.
 *
 * ## Why this is a catalogue and not a handful of `checkSelfPermission` calls
 *
 * The reported fault: the Storage access card offered **Grant all files** when all-files
 * access was already granted. A control that offers something you already have is worse than
 * no control, because it makes you doubt that the grant took. The cause was that nothing in
 * the app ever asked what it actually held - it only ever asked for more.
 *
 * So every permission is an entry with a way to READ its state, and the screen is built from
 * the reading rather than from a guess.
 *
 * ## The three shapes, which is the thing that makes this hard
 *
 * Android does not have one kind of permission, it has three, and they cannot be granted the
 * same way. Lumping them together is why "just ask for all of them" does not work:
 *
 *  - [Kind.INSTALL] — granted when the app is installed and never revocable. Internet, Wi-Fi
 *    state, multicast. Listed so the list is honest about everything Filet holds, with no
 *    button, because there is nothing to press.
 *  - [Kind.RUNTIME] — the ordinary dialogue. Notifications, and legacy storage below API 30.
 *    These can be batched into one request.
 *  - [Kind.SPECIAL] — a full-screen Settings page per permission, one at a time, each one
 *    leaving the app. All-files access, install-unknown-apps, battery exemption. **These
 *    cannot be batched and no API exists to request several**, which is the honest answer to
 *    "prompt them all at startup": the best possible version is a guided sequence.
 *
 * ## Revoking
 *
 * There is no API for it, for any of the three. The only thing an app can do is open its own
 * entry in system Settings, which is where the switches are. [Entry.revocable] records which
 * ones that page can actually turn off, so the screen does not send somebody to a page where
 * the thing they wanted is not.
 */
object Perms {

    enum class Kind {
        /** Granted at install. Nothing to ask for and nothing to revoke. */
        INSTALL,

        /** The ordinary runtime dialogue. Can be asked for several at a time. */
        RUNTIME,

        /** A Settings page of its own. One at a time, and the app goes to the background. */
        SPECIAL,

        /**
         * A phone maker's own switch, on a page of that maker's software. Android has no reading
         * of it, so whether it is on is worked out from what happened ([AUTO_START]), and it is
         * listed only on phones whose maker has the switch.
         */
        MAKER,

        /**
         * Filet's own Elevated access: not a permission Android grants but a service Filet starts,
         * on root, Wireless debugging or Filet Desktop. Set up walks through the one route this
         * phone has; the row starts and stops it. See `elevated/Elevated.kt`.
         */
        ELEVATED,
    }

    /**
     * @param id the manifest permission, or a made-up key for the ones that are not manifest
     *   permissions at all - the battery exemption is a device setting, not a permission, and
     *   pretending otherwise in the data would mean pretending in the code.
     * @param needed what stops working without it, in the words the screen uses. Not "allows
     *   Filet to..." - the question somebody has in Settings is what they lose, not what the
     *   app gains.
     * @param minSdk the API this first exists at. Below it, the entry is not shown at all,
     *   rather than shown as permanently granted, because a permission that does not exist on
     *   this phone is noise.
     * @param maxSdk the last API it means anything on. Legacy storage is superseded at 30.
     */
    data class Entry(
        val id: String,
        val label: String,
        val needed: String,
        val kind: Kind,
        val minSdk: Int = 1,
        val maxSdk: Int = Int.MAX_VALUE,
        val revocable: Boolean = true,
        /** Filet still works without it; the screen says so rather than nagging. */
        val optional: Boolean = true,
    )

    // the big scary one
    const val ALL_FILES = "android.permission.MANAGE_EXTERNAL_STORAGE"
    const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
    const val CAMERA = "android.permission.CAMERA"
    /** Android 17's local network: asked for on Remotes and Nearby only. See LocalNetwork. */
    const val LOCAL_NETWORK = dev.niccc2007.filet.nearby.LocalNetwork.PERMISSION
    const val INSTALL_APPS = "android.permission.REQUEST_INSTALL_PACKAGES"
    /** Drawing over other apps: how a send from another Filet shows over the app in front. */
    const val OVERLAY = "android.permission.SYSTEM_ALERT_WINDOW"
    const val READ_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
    const val WRITE_STORAGE = "android.permission.WRITE_EXTERNAL_STORAGE"

    /** Not a permission. A device setting, keyed like one so the screen can list it. */
    const val BATTERY = "filet.batteryExemption"

    /**
     * Not a permission either: the switch several phone makers keep that lets an app start after
     * a restart. Without it the listener behind "Also while Filet is closed" stays down after a
     * restart, and other phones can't see this one until Filet is opened. See AutoStart.
     */
    const val AUTO_START = "filet.autoStart"

    /** Not a permission: Filet's own elevated service (Kind.ELEVATED). On means it runs now. */
    const val ELEVATED = "filet.elevated"

    val CATALOGUE: List<Entry> = listOf(
        Entry(
            ALL_FILES, "All files access",
            "Without it, only granted folders are visible.",
            Kind.SPECIAL, minSdk = 30, optional = false,
        ),
        Entry(
            ELEVATED, "Elevated access",
            "Without it, Android/data and obb stay closed, every install asks first, and the Apps tab can't stop, clear or freeze an app.",
            Kind.ELEVATED,
        ),
        Entry(
            BATTERY, "Unrestricted battery",
            "Without it, shares and long copies may stop with the screen off.",
            Kind.SPECIAL, minSdk = 23,
        ),
        Entry(
            AUTO_START, "Start after a restart",
            "Without it, other phones can't see this one after a restart until Filet is opened.",
            Kind.MAKER, revocable = true,
        ),
        Entry(
            NOTIFICATIONS, "Notifications",
            "Without it, no copy progress, player controls or update notices.",
            Kind.RUNTIME, minSdk = 33,
        ),
        Entry(
            CAMERA, "Camera",
            "Without it, the scanner cannot read a code. A code in a picture still can.",
            Kind.RUNTIME,
        ),
        Entry(
            LOCAL_NETWORK, "Nearby devices",
            "Without it, Remotes and Nearby cannot see this network.",
            Kind.RUNTIME, minSdk = dev.niccc2007.filet.nearby.LocalNetwork.ASKS_FROM,
        ),
        Entry(
            INSTALL_APPS, "Install apps",
            "Without it, APKs can be inspected but not installed.",
            Kind.SPECIAL, minSdk = 26,
        ),
        Entry(
            OVERLAY, "Display over other apps",
            "Without it, a send from another Filet waits in a notification instead.",
            Kind.SPECIAL, minSdk = 23,
        ),
        Entry(
            READ_STORAGE, "Read storage",
            "Older storage access, replaced by All files access.",
            Kind.RUNTIME, maxSdk = 29,
        ),
        Entry(
            WRITE_STORAGE, "Write storage",
            "Older storage writing, replaced by All files access.",
            Kind.RUNTIME, maxSdk = 29,
        ),
        Entry(
            "android.permission.INTERNET", "Internet",
            "Network shares and update checks.",
            Kind.INSTALL, revocable = false,
        ),
        Entry(
            "android.permission.ACCESS_NETWORK_STATE", "Network state",
            "Re-announces shares when the network changes.",
            Kind.INSTALL, revocable = false,
        ),
        Entry(
            "android.permission.ACCESS_WIFI_STATE", "Wi-Fi state",
            "Finds this phone's address for share links.",
            Kind.INSTALL, revocable = false,
        ),
        Entry(
            "android.permission.CHANGE_WIFI_MULTICAST_STATE", "Multicast",
            "Finds other phones running Filet on the network.",
            Kind.INSTALL, revocable = false,
        ),
        Entry(
            "android.permission.QUERY_ALL_PACKAGES", "See installed apps",
            "Lists apps that can open a file, and reads installed APKs.",
            Kind.INSTALL, revocable = false,
        ),
    )

    /** How an entry is asked for. */
    enum class Way {
        /** Android's own dialogue, in place. */
        DIALOGUE,

        /** A settings page of its own, which the app leaves for. */
        PAGE,

        /** Nothing to ask: held from install. */
        NONE,

        /** The phone maker's own page, or its steps where the page can't be opened. */
        MAKER,

        /** Filet's own Set up for Elevated access. */
        SETUP,
    }

    /**
     * The way [entry] is asked for, read off its kind.
     *
     * Bug identified here: Grant on Notifications, Camera and Nearby devices in Settings said
     * "This phone has no settings page for that." Those are runtime permissions, asked for with
     * Android's dialogue, and the card only knew how to open a settings page; a runtime entry had
     * no page, and the empty list fell through to the toast. Every entry now has a way, and
     * PermsTest holds every askable entry to having one.
     */
    fun way(entry: Entry): Way = when (entry.kind) {
        Kind.RUNTIME -> Way.DIALOGUE
        Kind.SPECIAL -> Way.PAGE
        Kind.INSTALL -> Way.NONE
        Kind.MAKER -> Way.MAKER
        Kind.ELEVATED -> Way.SETUP
    }

    /** One settings page: its action, and whether it is opened on Filet's own entry. */
    data class Page(val action: String, val withPackage: Boolean)

    /**
     * The settings pages that grant one special entry, best first.
     *
     * Each per-app page carries a fallback without the package, because some OEM builds refuse
     * the per-app form and the generic list is better than a dead button. Empty for anything that
     * is not special.
     */
    fun pages(id: String): List<Page> = when (id) {
        ALL_FILES -> listOf(
            Page(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, true),
            Page(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION, false),
        )
        INSTALL_APPS -> listOf(
            Page(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, true),
            Page(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, false),
        )
        OVERLAY -> listOf(
            Page(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true),
            Page(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, false),
        )
        // ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS shows a yes/no dialogue and needs a
        // permission in the manifest that Play reviews; the settings LIST needs neither and is
        // one more tap. Worth the tap not to carry a reviewed permission for a setting most people
        // never touch.
        BATTERY -> listOf(
            Page(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, false),
            Page(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true),
        )
        else -> emptyList()
    }

    /**
     * Whether a runtime ask was refused without Android showing its dialogue at all.
     *
     * After a second "Don't allow" Android stops asking and answers no at once, and the only
     * switch left is on Filet's page in Settings. It cannot be read directly; what can is the
     * rationale flag, which is true between the first refusal and the last. Not granted, with the
     * flag false both before and after the ask, is that state: a first ask that is refused turns
     * the flag on, and a second refusal that ends the asking found it on before.
     */
    fun refusedForGood(granted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean): Boolean =
        !granted && !rationaleBefore && !rationaleAfter

    /**
     * The entries that mean anything on this phone: its API level, and [makerGates], whether its
     * maker keeps a switch of its own for starting after a restart (AutoStart). Required, not
     * defaulted: a caller that forgot it would list the maker's entry on one surface and not on
     * another.
     */
    fun shownOn(sdk: Int, makerGates: Boolean): List<Entry> =
        CATALOGUE.filter { sdk >= it.minSdk && sdk <= it.maxSdk && (it.kind != Kind.MAKER || makerGates) }

    /**
     * The order to walk somebody through the ones they have not granted.
     *
     * Runtime first, because they are one dialogue each and never leave the app, so the
     * sequence gets its cheap wins in before it starts bouncing to Settings. Then the
     * specials, most useful first. Install-time entries are never in the queue - there is
     * nothing to ask for.
     *
     * This is the honest version of "prompt them all at startup". Android has no API to
     * request several special permissions, and each one backgrounds the app, so a batch is
     * not available at any price; a queue that resumes where it left off is.
     */
    fun requestQueue(sdk: Int, makerGates: Boolean, granted: Set<String>): List<Entry> {
        // Elevated access is a walk of its own (Set up), not a page to visit in a queue.
        val outstanding = shownOn(sdk, makerGates).filter { it.kind != Kind.INSTALL && it.kind != Kind.ELEVATED && it.id !in granted }
        // ask for the easy ones first
        return outstanding.sortedBy { if (it.kind == Kind.RUNTIME) 0 else 1 }
    }

    /** The one-line summary at the top of the section. */
    fun summary(sdk: Int, makerGates: Boolean, granted: Set<String>): String {
        val shown = shownOn(sdk, makerGates)
        val askable = shown.filter { it.kind != Kind.INSTALL }
        val have = askable.count { it.id in granted }
        return when {
            askable.isEmpty() -> "${shown.size} granted at install."
            have == askable.size -> "All $have granted, plus ${shown.size - have} from install."
            else -> "$have of ${askable.size} granted; the rest are optional."
        }
    }
}
