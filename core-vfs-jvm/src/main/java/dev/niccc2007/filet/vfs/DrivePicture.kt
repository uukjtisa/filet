package dev.niccc2007.filet.vfs

/**
 * A video's picture sent by the Filet that holds the file, rather than made by the one looking at
 * it: a small JPEG in one answer, where reading a frame across the network is several.
 *
 * It is the file's own GET with one header added, so it goes through the same code, sign-in and
 * path as the file does and can answer for nothing the file would not. A server that can do it
 * says so on its listings; one that never said so is never asked, since an older Filet would
 * ignore the header and send the whole video.
 *
 * Here, where both ends can see it, so the two cannot drift apart.
 */
object DrivePicture {
    /** Asked with the size wanted, answered with [VERSION]; a listing carries [VERSION] too. */
    const val HEADER = "X-Filet-Picture"
    const val VERSION = "1"

    /** The longest edge that is sent, whatever is asked for. */
    const val MOST_PX = 720
    private const val LEAST_PX = 96

    /** The size a request's header asks for; null when it does not ask for a picture. */
    fun asked(value: String?): Int? = value?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.coerceIn(LEAST_PX, MOST_PX)
}
