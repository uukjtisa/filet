package dev.niccc2007.filet.handlers

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.locker.LockerFd
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.VNode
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

    /** How a file is read, decided before anything is opened. */
    enum class Read { SEALED, PATH, NONE }

    companion object {
        /**
         * A Locker file is read sealed, a file with a path by its URI, and anything else not at
         * all: a file on a network drive keeps its still, since a glimpse would stream five
         * pieces of it.
         */
        fun readOf(path: VPath, osPath: String?): Read = when {
            path.scheme == LockerPaths.SCHEME -> Read.SEALED
            osPath != null -> Read.PATH
            else -> Read.NONE
        }

        /** The source for [node], or null when [readOf] says it is not read here. */
        suspend fun of(vm: BrowserViewModel, node: VNode): VideoSource? = when (readOf(node.path, vm.vfs.osPath(node.path))) {
            Read.SEALED -> Sealed(node.path)
            Read.PATH -> runCatching { vm.localUriFor(node) }.getOrNull()?.let(::At)
            Read.NONE -> null
        }
    }
}

/** Point [this] player at [source]. False when a Locker file cannot be opened: locked, or gone. */
internal fun MediaPlayer.setSource(context: Context, source: VideoSource): Boolean = when (source) {
    is VideoSource.At -> {
        setDataSource(context, source.uri)
        true
    }
    // The player keeps its own copy of the descriptor, so ours closes as soon as it is handed over.
    is VideoSource.Sealed -> LockerFd.open(context, source.path)?.use { setDataSource(it.fileDescriptor); true } ?: false
}

/** Point [this] reader at [source]. False when a Locker file cannot be opened: locked, or gone. */
internal fun MediaMetadataRetriever.setSource(context: Context, source: VideoSource): Boolean = when (source) {
    is VideoSource.At -> {
        setDataSource(context, source.uri)
        true
    }
    is VideoSource.Sealed -> LockerFd.open(context, source.path)?.use { setDataSource(it.fileDescriptor); true } ?: false
}
