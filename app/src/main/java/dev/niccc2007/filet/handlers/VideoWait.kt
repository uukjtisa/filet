package dev.niccc2007.filet.handlers

/**
 * What the video player says it is waiting on, under its spinner ([dev.niccc2007.filet.ui.PictureWait]),
 * or null for no spinner at all.
 *
 * Bug identified here: the player had two bare spinners and a gap. While the file's address was
 * being made (a copy into the play cache, for a drive that cannot seek) it spun with no word; while
 * the engine opened a stream, before its first answer, nothing showed at all, a black screen; and
 * mid-play it spun without saying it was the stream it waited on. Each wait now says which it is.
 */
internal object VideoWait {
    const val GETTING_READY = "Getting the video ready"
    const val OPENING = "Opening the stream"
    const val BUFFERING_STREAM = "Buffering the stream"
    const val BUFFERING = "Buffering"

    /**
     * [haveUri]: the address to play is made. [ready]: the engine has prepared. [stalled]: the
     * engine reports it is waiting for data. [streamed]: the file has no path on this phone (a
     * network drive, another app's drive, a copy). [failed]: an error is showing instead.
     */
    fun captionOf(haveUri: Boolean, ready: Boolean, stalled: Boolean, streamed: Boolean, failed: Boolean): String? = when {
        failed -> null
        !haveUri -> GETTING_READY
        // A file on this phone prepares in a moment; a spinner there would only flash.
        !ready -> if (streamed) OPENING else null
        stalled -> if (streamed) BUFFERING_STREAM else BUFFERING
        else -> null
    }
}
