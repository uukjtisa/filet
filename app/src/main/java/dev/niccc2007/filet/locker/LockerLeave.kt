package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath

/**
 * What may leave the Locker, and how. Pure, so every rule is a test.
 *
 * A file leaves the Locker whenever a plain copy of it lands anywhere the Locker does not seal:
 * a folder outside it, another app, another phone, a host on the internet. Inside the Locker
 * (an archive opened from it, extracted into it, compressed into it, moved between its folders)
 * nothing leaves, and nothing asks.
 *
 * Every way out asks first ([ask]): the password, or a fingerprint when fingerprint unlock is on,
 * unless the Locker's "Ask before a file leaves the Locker" is off. Portal warns either way. A way
 * whose other end reads the file after an automatic lock would have shut it first offers the
 * ways round it before the ask ([handOff]), every one of which obeys the lock.
 */
object LockerLeave {

    /** Whether a copy of [from] landing at [to] would be a plain copy outside the Locker. */
    fun leaves(from: VPath, to: VPath): Boolean = LockerPaths.isPrivate(from) && !LockerPaths.isPrivate(to)

    /** Every way a Locker file can leave it, with its ask's button. */
    enum class Way(val go: String) {
        /** Android's share sheet, to another app. */
        SEND("Send"),
        FAST("Send"),
        NEARBY("Add"),
        PORTAL("Send"),
        /** Open with another app. */
        OPEN("Open"),
        INSTALL("Install"),
        EXTRACT("Extract"),
        COPY("Copy"),
        MOVE("Move"),
        RELEASE("Release"),
    }

    /**
     * What is leaving, in words: the name of one thing, else a count. "passport.jpg", "3 files",
     * "2 folders", "4 items".
     */
    fun what(names: List<String>, folders: Int = 0): String {
        val files = names.size - folders
        return when {
            names.size == 1 -> names[0]
            folders == 0 -> "$files files"
            files == 0 -> "$folders folders"
            else -> "${names.size} items"
        }
    }

    /**
     * One ask, as Filet's dialogue draws it, or as Android's fingerprint sheet carries its
     * [title] and [sub].
     *
     * @param warning Portal's: read before anything is sent, so its ask never goes straight to the
     *   fingerprint sheet, and it shows even with the ask switched off.
     */
    data class Ask(
        val way: Way,
        val title: String,
        val sub: String,
        val body: String?,
        val warning: String?,
    ) {
        val go: String get() = way.go

        /** Straight to the fingerprint sheet when fingerprint is on; Filet's dialogue first otherwise. */
        val fingerprintFirst: Boolean get() = warning == null

        /** The fingerprint sheet's title: the question, said as what is happening. */
        val sheetTitle: String get() = title.removeSuffix("?")
    }

    /**
     * The ask for [way], for [what] ([what] of the names) and [count] things. [into] is the folder a
     * copy, move or extraction lands in, by its name.
     */
    fun ask(way: Way, what: String, count: Int, into: String = ""): Ask {
        val one = count == 1
        val them = if (one) "it" else "them"
        val they = if (one) "It" else "They"
        // share it, open it or copy it. all risky
        return when (way) {
            Way.SEND -> Ask(
                way, "Send out of the Locker?", "$what, to another app",
                "Whoever gets $them can open $them, and the Locker cannot take $them back.", null,
            )
            Way.FAST -> Ask(
                way, "Send out of the Locker?", "$what, by Fast share",
                "Whoever scans the code can download $them while the Locker is open. " +
                    "$they stop${if (one) "s" else ""} at the lock and work${if (one) "s" else ""} again at the next open, until the share runs out.",
                null,
            )
            Way.NEARBY -> Ask(
                way, "Add to nearby share?", "$what, on the Share page",
                "Phones nearby can download $them while the Locker is open. " +
                    "$they leave${if (one) "s" else ""} the list when it locks, and ${if (one) "is" else "are"} back when it opens.",
                null,
            )
            Way.PORTAL -> Ask(
                way, if (one) "Put this on the internet?" else "Put these on the internet?", "$what, by Filet Portal", null,
                "Anyone with the link can download $them until it runs out. " +
                    "Once ${if (one) "it is" else "they are"} sent, the Locker cannot take $them back.",
            )
            Way.OPEN -> Ask(
                way, "Open outside the Locker?", "$what, in another app",
                "That app can read $them, and may keep a copy of its own.", null,
            )
            Way.INSTALL -> Ask(
                way, "Install from the Locker?", what,
                "Filet hands the app to Android's installer itself, so no copy is left behind.", null,
            )
            Way.EXTRACT -> Ask(
                way, "Extract out of the Locker?", "$what, into $into",
                "What comes out lands in $into unsealed.", null,
            )
            Way.COPY -> Ask(
                way, "Copy out of the Locker?", "$what, into $into",
                if (one) "The copy lands unsealed. The Locker keeps its own." else "The copies land unsealed. The Locker keeps its own.",
                null,
            )
            Way.MOVE -> Ask(
                way, "Move out of the Locker?", "$what, into $into",
                "$they land${if (one) "s" else ""} unsealed, and ${if (one) "is" else "are"} no longer in the Locker.", null,
            )
            Way.RELEASE -> Ask(
                way, "Release from the Locker?", "$what, back where ${if (one) "it" else "they"} came from",
                "$they go${if (one) "es" else ""} back unsealed, and ${if (one) "is" else "are"} no longer in the Locker.", null,
            )
        }
    }

    /**
     * Whether [way] stops at its ask or goes on without one. With the ask switched off nothing asks,
     * except that Portal still shows its warning.
     */
    fun asks(way: Way, askOn: Boolean): Boolean = askOn || way == Way.PORTAL

    /** A row of the hand-off dialogue: each a way round the lock that still obeys it. */
    enum class Row(val title: String) {
        /** Plain copies into Download, and those are what goes. */
        COPY_OUT("Copy them out first"),
        /** Send to becomes Fast share, which stays inside Filet. */
        FAST_INSTEAD("Send by Fast share instead"),
        /** Open with becomes Filet's own viewer, which the lock closes. */
        FILET_VIEWER("Open in Filet instead"),
        /** The header's Keep unlocked, set to hold everywhere; then the way goes on. */
        KEEP("Keep unlocked for a while"),
        /** Nearby and Fast share still work while the Locker is open: go on to the ask. */
        GO_ON("Go on"),
    }

    /** The hand-off dialogue: why it is asking, and its [rows], in order. Ends in Change in Locker settings and Cancel. */
    data class HandOff(val title: String, val sub: String, val text: String, val rows: List<Row>) {
        /** A row's words, which depend on the way and the count. */
        fun line(row: Row, way: Way, count: Int): Pair<String, String> {
            val one = count == 1
            val them = if (one) "it" else "them"
            return when (row) {
                Row.COPY_OUT -> (if (one) "Copy it out first" else "Copy them out first") to when (way) {
                    Way.OPEN -> "A plain copy goes to Download and opens from there. It stays there as a normal file."
                    Way.NEARBY -> "Plain ${if (one) "copy goes" else "copies go"} to Download and ${if (one) "is" else "are"} listed instead. " +
                        "${if (one) "It stays" else "They stay"} listed, as normal files, whatever the Locker does."
                    Way.FAST -> "Plain ${if (one) "copy goes" else "copies go"} to Download and ${if (one) "is" else "are"} shared from there, whatever the Locker does."
                    else -> "Plain ${if (one) "copy goes" else "copies go"} to Download and ${if (one) "is" else "are"} sent from there. " +
                        "${if (one) "It stays" else "They stay"} there as normal files, outside the Locker."
                }
                Row.FAST_INSTEAD -> row.title to "A QR, or straight to a Filet nearby, from inside Filet. It stops when the Locker locks."
                Row.FILET_VIEWER -> row.title to "Filet's own viewer, which the lock closes like everything else."
                Row.KEEP -> row.title to "The header's Keep unlocked, set to hold everywhere: it stays open for the time you pick, then locks. Then this goes on."
                Row.GO_ON -> (if (way == Way.NEARBY) "Add $them, listed while it is open" else "Share $them, while it is open") to "Then the ask."
            }
        }
    }

    /**
     * The hand-off dialogue [way] needs before its ask, or null when nothing will lock it early.
     *
     * Send to and Open with hand the file to an app that reads it after Filet is put away, so with
     * [awayLocks] the Locker locks first and that app gets nothing. Nearby and Fast share serve
     * while the Locker is open, so any automatic lock ([leaveLocks] or [awayLocks]) takes them off
     * for a while. Each is already false while a Keep unlocked holds against it: then the lock it
     * would warn about is not coming.
     *
     * Decision (his, 2026-11-21): obey the lock; nothing stays readable after it. So there is no
     * row that keeps a file readable past a lock, only ways round it: a plain copy made on purpose,
     * a way that stays inside Filet, or the Keep unlocked he already has.
     *
     * @param leaveLocks "Lock when you leave the Locker" is on and no Keep unlocked holds.
     * @param awayLocks "Lock when Filet is put away" is on and no Keep unlocked holds everywhere.
     * @param filetOpens Filet has a viewer of its own for the one file being opened.
     */
    fun handOff(way: Way, what: String, count: Int, leaveLocks: Boolean, awayLocks: Boolean, filetOpens: Boolean = false): HandOff? {
        val one = count == 1
        return when (way) {
            Way.SEND -> if (!awayLocks) null else HandOff(
                AWAY, "$what, to another app",
                "Sending to another app puts Filet away, so the Locker locks before that app has read ${if (one) "it" else "them"}, and it gets nothing.",
                listOf(Row.COPY_OUT, Row.FAST_INSTEAD, Row.KEEP),
            )
            Way.OPEN -> if (!awayLocks) null else HandOff(
                AWAY, "$what, in another app",
                "Opening it in another app puts Filet away, so the Locker locks before that app has read it, and it opens nothing.",
                listOfNotNull(Row.COPY_OUT, Row.FILET_VIEWER.takeIf { filetOpens }, Row.KEEP),
            )
            Way.NEARBY, Way.FAST -> if (!leaveLocks && !awayLocks) null else HandOff(
                if (leaveLocks) LEAVE else AWAY,
                if (way == Way.NEARBY) "$what, on the Share page" else "$what, by Fast share",
                if (way == Way.NEARBY) {
                    "Phones nearby can download ${if (one) "it" else "them"} only while the Locker is open. When it locks, " +
                        "${if (one) "it leaves" else "they leave"} the list for a while, and ${if (one) "is" else "are"} back when you open it again."
                } else {
                    "The code works only while the Locker is open. When it locks, the share stops for a while, " +
                        "and works again when you open it, until it runs out."
                },
                listOf(Row.GO_ON, Row.KEEP, Row.COPY_OUT),
            )
            else -> null
        }
    }

    const val AWAY = "The Locker locks when Filet is put away"
    const val LEAVE = "The Locker locks when you leave it"
    const val SETTINGS_LINK = "Change in Locker settings"
}
