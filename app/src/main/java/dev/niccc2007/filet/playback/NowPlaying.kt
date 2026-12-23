package dev.niccc2007.filet.playback

/** What repeat is doing. Off, the whole queue, or this one track. */
enum class Repeat { OFF, ALL, ONE }

/** Whether a track is being played for its pictures as well as its sound. */
enum class Medium { AUDIO, VIDEO }

/**
 * Everything the player is doing, as one value.
 *
 * ## Why this is a state object and not fields on a screen
 *
 * It used to be eleven `remember(node.path)` variables inside `AudioScreen`: the queue, the
 * tags, the duration, the position, whether it was playing, shuffle, repeat. Compose state
 * belongs to the composition that declared it, so leaving the screen destroyed all of it and
 * released the player with it. That is the whole of the reported fault - the playlist exists,
 * and the moment the screen is closed there is nothing left to play it.
 *
 * Moving it here is not a tidying exercise. Three separate things need the same answer at the
 * same time and only one of them is a screen: the full player, the strip that sits above the
 * bottom bar everywhere in the app, and the notification a phone with its screen off is driven
 * from. One of those being the owner means the other two read a copy, and copies of playback
 * state disagree within seconds.
 *
 * @param position where the track is now. Written by the ticker and NOT by the scrub handle -
 *   a scrub in progress is the screen's own state, because committing every intermediate value
 *   would make the player chase the finger.
 */
data class NowPlaying(
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val repeat: Repeat = Repeat.OFF,
    val shuffle: Boolean = false,
    /** A sentence to show, or null. A refusal is an answer, so it lives in the state. */
    val error: String? = null,
    /**
     * True once something has been opened, whether or not it is playing.
     *
     * Distinct from `playing`, and the strip reads this one: a paused track is still the thing
     * you are listening to, and a strip that vanishes on pause takes the Play button with it.
     */
    val active: Boolean = false,
    /**
     * Where this queue came from, in words: a playlist's name, or the folder.
     *
     * On the state rather than derived from the current track's path, because those are
     * different answers and only one of them is true. A queue made from Favourites holds
     * tracks out of six folders, and naming the folder of whichever one is playing would
     * make the line change under you every time it advanced - while never once saying the
     * thing somebody wants to know, which is what Next is going to take them through.
     */
    val from: String = "",
    /** The playlist this queue was started from, by id, or null (a folder, All Music, a search). */
    val fromId: String? = null,
    /**
     * The queue's songs (ids) as it started, or as it last matched its playlist. What the queue's
     * edits are measured against: see [QueueEdit].
     */
    val baseline: List<String> = emptyList(),
    /** The queue's songs when its Apply and Save chips were put away; they come back if it changes again. */
    val dismissed: List<String>? = null,
) {
    val current: Track? get() = queue.getOrNull(index)

    /** The queue's songs by id, in order. */
    val ids: List<String> get() = queue.map { it.id }

    /** Whether the queue's Apply and Save chips show. */
    val offersChanges: Boolean get() = active && QueueEdit.offered(ids, baseline, dismissed)

    /** Human position, one-based, for "3 of 12". */
    val position: Int get() = index + 1

    val size: Int get() = queue.size

    /** Whether stepping is worth offering at all. A queue of one has nowhere to go. */
    val canStep: Boolean get() = size > 1

    /**
     * Whether [other] differs from this in anything but the position. Pure.
     *
     * Written as a copy-and-compare rather than a field list, so a field added to this class
     * later is compared without anybody remembering to add it here.
     */
    fun samePlayback(other: NowPlaying): Boolean = this == other.copy(positionMs = positionMs)

    /** This, with the position zeroed. What `Playback.status` emits; see the note there. */
    fun withoutPosition(): NowPlaying = if (positionMs == 0L) this else copy(positionMs = 0L)
}

/**
 * One thing in the queue.
 *
 * Carries the display fields rather than a `VNode`, because the service and the notification
 * need a title and an artist and have no business holding a filesystem node - and because a
 * track whose tags have been read should not have to be re-read to be drawn again.
 */
data class Track(
    /** `VPath.toString()`, so a track is identifiable without depending on the VFS types here. */
    val id: String,
    val name: String,
    val medium: Medium = Medium.AUDIO,
    val title: String = name.substringBeforeLast('.', name),
    val artist: String? = null,
    val album: String? = null,
)

/**
 * What the strip and the notification say, derived once rather than twice.
 *
 * Pure, and tested, because it is a decision that can be wrong in a way nobody would notice
 * for a while: the two surfaces are looked at in different places - one on screen, one on a
 * lock screen - so two implementations drifting apart produces a notification that says
 * something the app does not, and neither looks wrong on its own.
 */
object PlaybackNotice {

    /** The top line. The track's title, or a holding line when there is nothing. */
    fun title(state: NowPlaying): String = state.current?.title ?: "Nothing playing"

    /**
     * The second line: the artist, or the queue position when there is no artist.
     *
     * Falling back to the position rather than to the filename or to nothing. A tagless folder
     * of recordings is the common case on a phone, and "4 of 37" is the fact that is actually
     * useful there - the filename is already the title line.
     */
    fun subtitle(state: NowPlaying): String {
        val t = state.current ?: return ""
        t.artist?.takeIf { it.isNotBlank() }?.let { artist ->
            return if (state.canStep) "$artist  ·  ${state.position} of ${state.size}" else artist
        }
        return if (state.canStep) "${state.position} of ${state.size}" else ""
    }

    /**
     * The notification's second line: who made it, or what it is.
     *
     * Apart from [subtitle] because the two surfaces have different room. The strip has one
     * narrow line and has to fold the queue position into it; a notification has a third
     * line of its own, so putting "4 of 37" in the second one there wastes the space the
     * artist should be in and then says the position twice.
     */
    fun line2(state: NowPlaying): String {
        val t = state.current ?: return ""
        t.artist?.takeIf { it.isNotBlank() }?.let { artist ->
            return listOfNotNull(artist, t.album?.takeIf { it.isNotBlank() })
                .joinToString("  ·  ")
        }
        // No tags is the common case on a phone full of downloads, and the folder is the
        // honest answer: it is where the thing came from and it is usually the playlist.
        return state.current?.let { folderOf(it) } ?: ""
    }

    /**
     * The third line, which only a notification has: where you are, and what is on.
     *
     * A lock screen is looked at to answer "how far through am I" and "is this on repeat",
     * and neither was anywhere on the card before.
     */
    fun line3(state: NowPlaying): String = listOfNotNull(
        // Where Next is going to take you, which is the question a queue raises and the
        // only one the shade was not answering.
        state.from.takeIf { it.isNotBlank() },
        "${state.position} of ${state.size}".takeIf { state.canStep },
        when (state.repeat) {
            Repeat.ONE -> "Repeating this track"
            Repeat.ALL -> "Repeating the queue"
            Repeat.OFF -> null
        },
        "Shuffled".takeIf { state.shuffle },
    ).joinToString("  ·  ")

    /** The folder a track's id points into, or empty. The id is a path, so this is free. */
    private fun folderOf(track: Track): String =
        track.id.substringBeforeLast('/', "").substringAfterLast('/', "")

    /**
     * The strip's second line: where this is playing from, and how far through.
     *
     * Apart from [subtitle], which is the artist. The strip is the one surface that is on
     * screen while somebody is NAVIGATING - it is what the Next arrow is pressed from - and
     * the useful fact there is which list those arrows are walking, not who recorded the
     * track that happens to be on. The full player has room for both; a 56dp row does not.
     */
    fun strip(state: NowPlaying): String {
        if (state.current == null) return ""
        return listOfNotNull(
            state.from.takeIf { it.isNotBlank() },
            "${state.position} of ${state.size}".takeIf { state.canStep },
        ).joinToString("  ·  ").ifEmpty { subtitle(state) }
    }

    /** What the play/pause control does next, as a label for a content description. */
    fun toggleLabel(state: NowPlaying): String = if (state.playing) "Pause" else "Play"

    /**
     * Whether the foreground service has any business still running.
     *
     * The rule is `active`, not `playing`. A service that stops the moment playback pauses
     * takes its own notification down, which is the one place the Play button exists once the
     * app is in the background - so pausing from the lock screen would leave no way to resume
     * and look exactly like a crash. It stops when the queue is finished or cleared.
     */
    fun shouldKeepService(state: NowPlaying): Boolean = state.active && state.current != null

    /**
     * Whether the shade card has to be rebuilt and posted again. Pure.
     *
     * ## The defect this closes
     *
     * The service posted the card and republished the session - metadata with the full-size
     * artwork twice over, and a playback state - on EVERY emission of the player's state. The
     * ticker writes the position into that state five times a second, so a playing track was
     * five `startForeground` calls, five notification builds, five channel registrations and
     * five metadata bundles carrying the cover across to the system per second. Each of those
     * is a binder transaction into the system server, and each repost makes SystemUI re-inflate
     * and re-render the media card. That is work in two OTHER processes, which is why it read as
     * the whole phone lagging rather than as this app being slow, and why it continued with the
     * app in the background and the screen off. Other players post when the track or the play
     * state changes and let the session's own clock run the progress bar.
     *
     * Nothing on the card shows the position, so a change in the position alone is never a
     * reason to post it.
     */
    fun needsRepost(shown: NowPlaying?, next: NowPlaying): Boolean =
        shown == null || !shown.samePlayback(next)

    /**
     * Whether the session's metadata - title, artist, album, duration, artwork - has to be set
     * again. Pure. The artwork is compared by identity: it is a new bitmap when it changes and
     * the same one when it does not, and comparing pixels would cost more than the bundle.
     */
    fun metadataChanged(
        shown: NowPlaying?,
        shownArt: Any?,
        next: NowPlaying,
        nextArt: Any?,
    ): Boolean = shown == null ||
        shown.current != next.current ||
        shown.durationMs != next.durationMs ||
        shownArt !== nextArt

    /**
     * Whether the session's playback state has to be published again. Pure.
     *
     * The session is handed a position, a rate and the moment they were true, and the lock
     * screen, a watch or a car runs its own clock from them. So it only needs telling again
     * when that clock would now be wrong: the play state or the rate changed, or the real
     * position has left where the clock would put it by more than [SEEK_SLACK_MS] - which is
     * a seek, a track change or a stall.
     *
     * @param rate the rate published, 0 when it was published paused.
     */
    fun sessionStale(
        publishedMs: Long,
        publishedAt: Long,
        publishedRate: Float,
        positionMs: Long,
        now: Long,
        rate: Float,
    ): Boolean {
        if (rate != publishedRate) return true
        val expected = publishedMs + ((now - publishedAt) * publishedRate).toLong()
        // you jumped. don't lie
        return kotlin.math.abs(positionMs - expected) > SEEK_SLACK_MS
    }

    /**
     * How far the real position may drift from the session's clock before it is corrected.
     *
     * A second. The ticker's own reading is up to a tick old and `elapsedRealtime` is stamped
     * when the state is published rather than when the position was read, so a few hundred
     * milliseconds of disagreement is measurement and not a seek. Any seek a person makes is
     * further than this.
     */
    const val SEEK_SLACK_MS = 1_000L

    /**
     * Whether the shade card's colour drift should re-post. Pure.
     *
     * Not while the screen is off: the drift exists to be seen at a glance, and a re-post with
     * the display dark is a wakeup and a bitmap handed to SystemUI for nobody.
     */
    fun driftWanted(glowOn: Boolean, playing: Boolean, interactive: Boolean): Boolean =
        glowOn && playing && interactive
}

/**
 * What a media button means.
 *
 * Earphone and Bluetooth buttons arrive as key events, and the mapping is a decision that can
 * be wrong, so it is a pure function with a test rather than a `when` inside a receiver.
 *
 * The one that is genuinely easy to get wrong is `KEYCODE_HEADSETHOOK`: a cheap wired remote has
 * ONE button and sends that code for everything, with the count of taps carrying the meaning.
 * Treating it as play/pause regardless - which is what a naive mapping does - means a single
 * button that can never skip a track, on precisely the hardware where skipping matters most
 * because there is no screen in your hand.
 */
object MediaButtons {

    enum class Action { TOGGLE, NEXT, PREVIOUS, PLAY, PAUSE, STOP, NONE }

    /**
     * @param taps how many times the hook was pressed in quick succession. Ignored for every
     *   other key, because a dedicated Next button means Next however often it is pressed.
     */
    fun actionOf(keyCode: Int, taps: Int = 1): Action = when (keyCode) {
        KEYCODE_MEDIA_PLAY -> Action.PLAY
        KEYCODE_MEDIA_PAUSE -> Action.PAUSE
        KEYCODE_MEDIA_PLAY_PAUSE -> Action.TOGGLE
        KEYCODE_MEDIA_NEXT -> Action.NEXT
        KEYCODE_MEDIA_PREVIOUS -> Action.PREVIOUS
        KEYCODE_MEDIA_STOP -> Action.STOP
        KEYCODE_HEADSETHOOK -> when {
            taps >= 3 -> Action.PREVIOUS
            taps == 2 -> Action.NEXT
            else -> Action.TOGGLE
        }
        else -> Action.NONE
    }

    /**
     * Whether a press that arrives with nothing playing starts the last queue again
     * ([MediaButtonDoor]): a key that means play, on its press only, never its release or a key
     * held down. Next and Previous with nothing playing have nothing to move through, and a
     * release counted as a second press would start it twice.
     */
    fun startsCold(keyCode: Int, down: Boolean, repeat: Int): Boolean =
        down && repeat == 0 && when (actionOf(keyCode)) {
            Action.PLAY, Action.TOGGLE -> true
            else -> false
        }

    /**
     * How long a tap waits for another one before it is acted on.
     *
     * Long enough that a deliberate double tap is not split, short enough that a single tap
     * does not feel laggy. A pause that arrives 500 ms late is noticeable and forgivable; a
     * double tap read as two single taps pauses and resumes instead of skipping, which is not.
     */
    const val TAP_WINDOW_MS = 450L

    // The framework constants, written out so this file is pure and testable on a plain JVM.
    // `android.view.KeyEvent` is not on a unit-test classpath, and a mapping that can only be
    // checked on a device is a mapping that does not get checked.
    const val KEYCODE_HEADSETHOOK = 79
    const val KEYCODE_MEDIA_PLAY_PAUSE = 85
    const val KEYCODE_MEDIA_STOP = 86
    const val KEYCODE_MEDIA_NEXT = 87
    const val KEYCODE_MEDIA_PREVIOUS = 88
    // 126 means play. somebody decided that
    const val KEYCODE_MEDIA_PLAY = 126
    const val KEYCODE_MEDIA_PAUSE = 127
}
