package dev.niccc2007.filet.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.home.CategoryQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** The song a row of the media index is. */
fun songOf(row: CategoryQuery.AudioRow): Song = Song(
    path = row.node.path,
    title = row.title,
    artist = row.artist,
    album = row.album,
    albumArtist = row.albumArtist,
    track = row.track,
    year = row.year,
    addedAtMs = row.addedAtMs,
    durationMs = row.durationMs,
)

/**
 * The last library worked out, kept for the process so Music opens on its shelves at once and
 * reads the index again behind them, rather than drawing empty shelves on every visit.
 *
 * Decision: kept per All Music filter. Albums and Artists hold exactly the songs All Music holds
 * (the same folders and lengths), so a song hidden from All Music never turns up in an album.
 */
object LibraryCache {

    data class Key(val folders: List<String>, val minMs: Long, val maxMs: Long)

    @Volatile
    private var last: Pair<Key, Library>? = null

    private val _generation = MutableStateFlow(0)

    /** Moves on when the songs' tags changed under the library, so every shelf reads it again. */
    val generation: StateFlow<Int> = _generation.asStateFlow()

    /** The tags of songs on the phone changed (Clean up metadata, its Undo): read again. */
    fun changed() {
        _generation.value = _generation.value + 1
    }

    fun cached(key: Key): Library? = last?.takeIf { it.first == key }?.second

    fun keep(key: Key, library: Library) {
        last = key to library
    }
}

/** Every song under All Music's filter, as [Song]s: up to [CategoryQuery.LIBRARY_LIMIT]. */
suspend fun readSongs(context: android.content.Context, key: LibraryCache.Key): List<Song>? =
    runCatching {
        CategoryQuery.readAudio(
            context, "ADDED", descending = true, limit = CategoryQuery.LIBRARY_LIMIT,
            folders = key.folders, minMs = key.minMs, maxMs = key.maxMs,
        ).second.map(::songOf)
    }.getOrNull()

/**
 * Albums and Artists under All Music's filter. The kept library first when there is one, then the
 * index read again; null until the first read lands. A read that fails keeps what was there.
 */
@Composable
fun rememberMusicLibrary(vm: BrowserViewModel): Library? {
    val ctx = LocalContext.current
    val dirs by vm.prefs.allMusicFolders.collectAsState()
    val minMs by vm.prefs.allMusicMinMs.collectAsState()
    val maxMs by vm.prefs.allMusicMaxMs.collectAsState()
    val generation by LibraryCache.generation.collectAsState()
    val key = LibraryCache.Key(dirs, minMs, maxMs)
    val library by produceState(LibraryCache.cached(key), key, generation) {
        LibraryCache.cached(key)?.let { value = it }
        val songs = readSongs(ctx, key) ?: return@produceState
        val built = withContext(Dispatchers.Default) { MusicLibrary.of(songs) }
        LibraryCache.keep(key, built)
        value = built
    }
    return library
}
