package dev.niccc2007.filet.handlers

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.locker.LockerFd
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.stream.CarefulReads
import dev.niccc2007.filet.stream.DriveBusy
import dev.niccc2007.filet.stream.VfsFd
import dev.niccc2007.filet.vfs.VPath

/**
 * Where Android's own video readers - the glimpse's players, the frame a stopped preview shows -
 * read a video from: a URI for a file with a path, or a sealed descriptor for a Locker file.
 *
 * Bug identified here: the preview screen and a held tile's peek played their glimpse and read
 * their stopped frame only for a file with a path on disk. A Locker file has none, on purpose, so
 * a Locker video stayed black until it was played. A Locker file is read here through
 * [LockerFd], which answers each read from the sealed chunks it touches and leaves no plain copy.
 *
 * One type for every reader, so a path-only check cannot come back at one site and not the others.
 */
internal sealed interface VideoSource {
    data class At(val uri: Uri) : VideoSource

    /** A Locker file. Each reader opens a descriptor of its own; a lock cuts them all. */
    data class Sealed(val path: VPath) : VideoSource

    /**
     * A file on a drive in the local network, read in small pieces as the reader asks for them.
     * Its [size] is carried because opening must not ask the drive: a player is made on the main
     * thread.
     */
    data class Network(val path: VPath, val size: Long) : VideoSource

    /** How a file is read, decided before anything is opened. */
    enum class Read { SEALED, PATH, NETWORK, NONE }

    companion object {
        /**
         * A Locker file is read sealed, a file with a path by its URI, a file on a
         * network drive in pieces when the drive is [local] (nearby/LocalReach), and anything else
         * not at all: over the internet a preview would stream five parts of a video nobody has
         * asked to play.
         */
        fun readOf(path: VPath, osPath: String?, local: Boolean = false): Read = when {
            path.scheme == LockerPaths.SCHEME -> Read.SEALED
            osPath != null -> Read.PATH
            local -> Read.NETWORK
            else -> Read.NONE
        }

        /** The source for [node], or null when [readOf] says it is not read here. */
        suspend fun of(vm: BrowserViewModel, node: VNode): VideoSource? {
            val os = vm.vfs.osPath(node.path)
            val local = os == null && node.size > 0 && vm.vfs.isRemote(node.path) &&
                dev.niccc2007.filet.nearby.LocalReach.of(vm.connections, node.path)
            // locked file, local file or trouble
            return when (readOf(node.path, os, local)) {
                Read.SEALED -> Sealed(node.path)
                Read.PATH -> runCatching { vm.localUriFor(node) }.getOrNull()?.let(::At)
                Read.NETWORK -> Network(node.path, node.size)
                Read.NONE -> null
            }
        }
    }
}

/**
 * The reads of one reader of a file on a drive, for that reader to cancel as it goes; null for a
 * file read here. The limit is on each piece and not on the whole, since a preview goes round for
 * as long as it is looked at; they end when the drive is no longer local.
 */
internal fun VideoSource.reads(context: Context): CarefulReads? = (this as? VideoSource.Network)?.let {
    CarefulReads(totalMs = 0L) {
        DriveBusy.note(path)
        // yes it blocks. it's already a background thread. calm down
        kotlinx.coroutines.runBlocking { dev.niccc2007.filet.nearby.LocalReach.of(context, path) }
    }
}

private fun VideoSource.Network.open(context: Context, reads: CarefulReads?): android.os.ParcelFileDescriptor? =
    VfsFd.open(context, dev.niccc2007.filet.FiletApp.graphOf(context).vfs, path, reads ?: reads(context), size)

/** Point [this] player at [source]. False when a Locker file cannot be opened: locked, or gone. */
internal fun MediaPlayer.setSource(context: Context, source: VideoSource, reads: CarefulReads? = null): Boolean = when (source) {
    is VideoSource.At -> {
        setDataSource(context, source.uri)
        true
    }
    // The player keeps its own copy of the descriptor, so ours closes as soon as it is handed over.
    is VideoSource.Sealed -> LockerFd.open(context, source.path)?.use { setDataSource(it.fileDescriptor); true } ?: false
    is VideoSource.Network -> source.open(context, reads)?.use { setDataSource(it.fileDescriptor); true } ?: false
}

/** Point [this] reader at [source]. False when a Locker file cannot be opened: locked, or gone. */
internal fun MediaMetadataRetriever.setSource(context: Context, source: VideoSource, reads: CarefulReads? = null): Boolean = when (source) {
    is VideoSource.At -> {
        setDataSource(context, source.uri)
        true
    }
    is VideoSource.Sealed -> LockerFd.open(context, source.path)?.use { setDataSource(it.fileDescriptor); true } ?: false
    is VideoSource.Network -> source.open(context, reads)?.use { setDataSource(it.fileDescriptor); true } ?: false
}
