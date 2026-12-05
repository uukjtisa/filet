package dev.niccc2007.filet.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.home.CategoryQuery
import dev.niccc2007.filet.home.CategoryResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

    /**
     * Moves on when the songs changed under the library, so every shelf and list of Music reads
     * the index again: a song arrived or went, or its tags changed. Rows are swapped in place on
     * such a read, never cleared first.
     */
    val generation: StateFlow<Int> = _generation.asStateFlow()

    /**
     * The songs on the phone changed: read again now. Clean up metadata and its Undo, a pull or
     * Refresh on Music, and coming back to Filet after another app may have added songs.
     */
    fun changed() {
        _generation.update { it + 1 }
    }

    /** How long the index is let settle after its last change before Music reads it again. */
    const val SETTLE_MS = 2_000L

    /** A start after a stop: short, so two Music panes coming back read once between them. */
    const val RESUME_MS = 250L

    private val settle = Settle(CoroutineScope(SupervisorJob() + Dispatchers.Default), { System.nanoTime() / 1_000_000 }) { changed() }

    /**
     * The index moved (a song scanned in, deleted, re-tagged): read again once it has settled.
     * One timer for the process, so two Music panes that both heard the change read once.
     */
    fun changedSoon(settleMs: Long = SETTLE_MS) = settle.poke(settleMs)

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

/**
 * Keeps Music current while it is on screen: All Music, its banner, Albums and Artists read the
 * index again when songs arrive, go or are re-tagged, without a pull or a close and reopen.
 *
 * Bug identified here: All Music read the index once, when it opened, and nothing moved its read
 * when a song arrived. A downloaded song showed only after All Music was closed and opened again,
 * and a pull or Refresh did not bring it in either.
 *
 * Shaped as [dev.niccc2007.filet.home.KeepNewFilesCurrent]: the index is watched only between
 * start and stop, since an observer on a list nobody is reading is standing cost. Every change
 * goes through [LibraryCache.changedSoon], one timer for the process, so a scan of forty songs is
 * one read and two Music panes read once between them. Filet's own writes are announced after
 * its scan batch ([BrowserViewModel.mediaIndexed]) and take the same timer.
 *
 * Never clears the track cards: every row would draw its file name again until its tags were
 * read. A re-tag outside Filet is the explicit Refresh's job.
 */
@Composable
fun KeepMusicCurrent(vm: BrowserViewModel) {
    val ctx = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, ctx) {
        var handle: AutoCloseable? = null
        var stopped = false
        val watch = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (handle == null) handle = CategoryQuery.observeAudio(ctx) { LibraryCache.changedSoon() }
                    // Nothing was watched while stopped: another app may have added songs. Not
                    // on the first start, which opening already reads for.
                    if (stopped) LibraryCache.changedSoon(LibraryCache.RESUME_MS)
                    stopped = false
                }
                Lifecycle.Event.ON_STOP -> {
                    handle?.close()
                    handle = null
                    stopped = true
                }
                else -> Unit
            }
        }
        // addObserver replays the current state, so a pane opened while started is watched now.
        lifecycle.addObserver(watch)
        onDispose {
            lifecycle.removeObserver(watch)
            handle?.close()
            handle = null
        }
    }
    LaunchedEffect(vm) {
        // The value held now was announced before this pane opened, and opening reads it.
        vm.mediaIndexed.drop(1).collect { LibraryCache.changedSoon() }
    }
}

/**
 * All Music's read, as decisions apart from the screen, so a new song never clears the list it
 * arrives in.
 */
object AllMusicRead {
    /** What the list is a read of. A song arriving changes none of it; a sort or the filter does. */
    data class Key(val sort: String, val descending: Boolean, val folders: List<String>, val minMs: Long, val maxMs: Long)

    /**
     * Whether a read for [now] starts from an empty list: only when what is listed changed since
     * [last]. A read again of the same list swaps its rows in place, so the scroll keeps its row.
     */
    fun clears(last: Key?, now: Key): Boolean = last != now

    /**
     * Whether a read that came back [got] takes the place of the rows on screen. A read again that
     * failed keeps the rows it would have replaced; a first read shows whatever came back, since
     * a failure is what the screen must then say.
     */
    fun takes(showing: Boolean, got: CategoryResult): Boolean = !showing || got !is CategoryResult.Failed
}

/**
 * One timer: each [poke] restarts it, and it ends in one [fire]. A run of pokes still fires
 * [CEILING_MS] after the first unanswered one, so songs copied in one by one for a minute show as
 * they go rather than only when the copying stops.
 *
 * @param now a clock in milliseconds; the tests' is the scheduler's.
 */
class Settle(private val scope: CoroutineScope, private val now: () -> Long, private val fire: () -> Unit) {
    private var job: Job? = null
    private var since = -1L

    @Synchronized
    fun poke(settleMs: Long) {
        val t = now()
        if (since < 0) since = t
        val wait = minOf(settleMs, (since + CEILING_MS - t).coerceAtLeast(0L))
        job?.cancel()
        job = scope.launch {
            delay(wait)
            synchronized(this@Settle) {
                // A poke that came in as this woke has its own timer: this one stands down.
                if (job !== coroutineContext[Job]) return@launch
                since = -1L
                job = null
            }
            fire()
        }
    }

    companion object {
        const val CEILING_MS = 10_000L
    }
}
