package dev.niccc2007.filet.playback

/**
 * Why the current track started playing. A continue card is right for one of these and wrong
 * for the rest, and only the player knows which happened - so it says, rather than every
 * screen guessing from a position.
 */
enum class OpenedBy {
    /** Opened from a list, a folder or a search: the moment a remembered place is news. */
    OPEN,

    /** A Carry on row: the tap already chose where to start. */
    CARRY_ON,

    /** Next, Previous, the end of a track moving on, repeat-one, or a row of the queue sheet. */
    QUEUE,

    /** The track already playing, opened again, or reloaded under the notification's Play. */
    RETURN,

    /** A video's sound taken over by the music player at the video's own position. */
    HAND_OFF,
}

/**
 * How the current track opened.
 *
 * @param startedAtMs where it actually started.
 * @param stored the remembered place worth offering, read whatever the Resume playback setting
 *   says: null when nothing is stored, it is at 0:00, or it is finished (see [Finished]). With
 *   the setting on and nothing asked for, [startedAtMs] is this place; with it off the track
 *   starts at 0:00 and this is what a card can offer to go back to.
 */
data class Opened(
    val trackId: String,
    val startedAtMs: Long,
    val stored: Long?,
    val by: OpenedBy,
)

/**
 * Whether a track starts at its remembered place, by why it is playing.
 *
 * Bug identified here: the remembered place was applied to every track that loaded with Resume
 * playback on, so Next, the end of a song moving on, a shuffle and Play all each started a song
 * part way through because it had once been left there. Only a song opened on purpose (or the one
 * already playing, opened again) is the moment to carry on; a song the queue moved to starts at
 * 0:00, and the continue card still offers its place (see MediaResume.forTrack).
 */
object ResumeRule {
    // start where you left off, unless you didn't mean to
    fun startsAtRemembered(by: OpenedBy, resumeOn: Boolean): Boolean = resumeOn && when (by) {
        OpenedBy.OPEN, OpenedBy.RETURN -> true
        // A Carry on row and a hand-over bring their own start; the queue moving on starts at 0:00.
        OpenedBy.CARRY_ON, OpenedBy.HAND_OFF, OpenedBy.QUEUE -> false
    }
}
