package dev.niccc2007.filet.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri

/** How Android's media readers are pointed at a file that has no path on this phone. */
object MediaUris {
    /**
     * True for an address a retriever opens by its URL: the stream server's link (http://127.0.0.1).
     *
     * Bug identified here: `MediaMetadataRetriever.setDataSource(context, uri)` opens only content
     * and file addresses. For a link it asks the content resolver, which has no provider for http,
     * and throws. The player's tag reader caught that as "no tags", so a song on a network drive
     * played with no cover, no title from its tags and no picture in the notification.
     */
    fun byUrl(scheme: String?): Boolean = scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)

    /** Where a picture of a file with no path here (a song's cover, a video's poster) is read from. */
    enum class PictureRead { LINK, DOCUMENT, NONE }

    /**
     * Decision: a picture never copies a file and never asks for a password.
     * - A file with a path here is read by it, and a Locker file sealed, by the thumbnail code itself (NONE here).
     * - A file inside an archive is not read: an encrypted one would ask for its password for a picture.
     * - A network drive's file is read through the stream server's link when the drive reads from any
     *   offset, and not at all when it cannot, since the only other way is a copy of the whole file.
     * - Anything else, another app's drive, by the document address that app hands out.
     */
    fun pictureReadOf(scheme: String, hasPath: Boolean, remote: Boolean, ranges: Boolean): PictureRead = when {
        hasPath -> PictureRead.NONE
        scheme == LOCKER || scheme == ARCHIVE -> PictureRead.NONE
        remote -> if (ranges) PictureRead.LINK else PictureRead.NONE
        else -> PictureRead.DOCUMENT
    }

    /**
     * Whether a video opened through another app's documents may be read for its picture: only from
     * Android's own storage app, which is an SD card or a USB stick. Any other may be a cloud's, and
     * nothing says which, so a picture could be a download nobody asked for.
     */
    fun videoPictureFrom(authority: String?): Boolean = authority == STORAGE

    private const val STORAGE = "com.android.externalstorage.documents"

    private const val LOCKER = dev.niccc2007.filet.locker.LockerPaths.SCHEME
    private const val ARCHIVE = dev.niccc2007.filet.vfs.provider.ArchiveProvider.SCHEME
}

/** Point [this] retriever at [uri]: a link by its URL, anything else through the content resolver. See [MediaUris.byUrl]. */
fun MediaMetadataRetriever.setUri(context: Context, uri: Uri) {
    if (MediaUris.byUrl(uri.scheme)) setDataSource(uri.toString(), emptyMap()) else setDataSource(context, uri)
}
