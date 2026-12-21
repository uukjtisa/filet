package dev.niccc2007.filet

/**
 * Every notification id in Filet, in one place.
 *
 * ## Why this file exists
 *
 * `NearbyService` used `4201` and, from round 8, `UpdateNotifier` used `4_201`. The same
 * number, written two different ways - which is precisely why a grep for `4201` while adding
 * the updater found nothing and the clash shipped.
 *
 * A notification id is a **global key across the whole app**. Posting with an id that is
 * already taken replaces the other notification, and cancelling with it cancels somebody
 * else's. Nearby's is a FOREGROUND SERVICE notification, so the updater cancelling 4201 pulled
 * the notification out from under a running service; Android stops a foreground service whose
 * notification goes away, the service restarted, re-posted, and that loop is what
 * presented as a notification flickering on a home screen.
 *
 * The lesson is not "be careful with numbers". It is that a global key was being declared
 * locally in whichever file happened to need one. They are declared here now, and
 * `tools/check-notifications.mjs` fails the build if two are equal or if a notification is
 * posted with a literal id that did not come from this file.
 */
object Notifications {

    /** Sharing over the network. A foreground service - see above for why that matters. */
    const val NEARBY = 4201

    /** Indexing. Also a foreground service. */
    const val INDEX = 4301

    /**
     * An update is available.
     *
     * Was 4201 and clashed with [NEARBY]. Moved rather than renumbering Nearby, because
     * Nearby's is the one a person may have already dismissed or long-pressed to configure, and
     * the id is what the system remembers that against.
     */
    const val UPDATE = 4401

    /**
     * The track being played. A foreground service, like [NEARBY] and [INDEX].
     *
     * This one is driven hardest of the four - it is re-posted on every track change - which is
     * exactly why it must not share an id with anything. Replacing another foreground service's
     * notification by accident is the fault recorded above, and a notification that updates
     * once a song is the most likely thing to do it.
     */
    const val PLAYBACK = 4501

    /** Another Filet asking to send files, when the card cannot be drawn over other apps. */
    const val INCOMING = 4601

    /** Ready for incoming files with Filet closed. A foreground service at the lowest importance. */
    const val INBOX = 4701

    /**
     * What a script posts with `filet.notify`. Posted with the script's name as its tag, so each
     * script has one notification of its own under this id and none replaces another's.
     */
    const val SCRIPT = 4801

    /** The Locker kept open everywhere, with Lock now. Ongoing while the hold lasts, never a service. */
    const val LOCKER = 4901

    /**
     * Transfers running: copies over the network, Portal sends and receives, with progress and
     * Cancel. A foreground service while any runs (TransferService), like [INDEX].
     */
    const val TRANSFERS = 5001

    /**
     * A long job that ended with Filet off the screen: done or failed (transfer/DoneNote.kt).
     * Posted with the job as its tag, so each ended job has one note of its own under this id.
     */
    const val ACTIVITY_DONE = 5101

    /** Elevated access: it stopped at a restart (with Start), or it is on again. */
    const val ELEVATED = 5201

    /** Elevated access's pairing: the code typed into the reply box, then how pairing went. */
    const val ELEVATED_PAIR = 5202

    /** A copy or move waiting on a taken name, asked from the shade while Filet is away (`clash/ClashGate`). */
    const val CLASH = 5301

    /** Every id above, for the checker and for a test to assert they are distinct. */
    val ALL: List<Pair<String, Int>> = listOf(
        "NEARBY" to NEARBY,
        "INDEX" to INDEX,
        "UPDATE" to UPDATE,
        "PLAYBACK" to PLAYBACK,
        "INCOMING" to INCOMING,
        "INBOX" to INBOX,
        "SCRIPT" to SCRIPT,
        "LOCKER" to LOCKER,
        "TRANSFERS" to TRANSFERS,
        "ACTIVITY_DONE" to ACTIVITY_DONE,
        "ELEVATED" to ELEVATED,
        "ELEVATED_PAIR" to ELEVATED_PAIR,
        "CLASH" to CLASH,
    )
}
