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
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
    genre = row.genre,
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

/**
 * Every song under All Music's filter, as [Song]s: up to [CategoryQuery.LIBRARY_LIMIT]. Null when
 * the index would not answer, which is not the same as no songs.
 */
suspend fun readSongs(context: android.content.Context, key: LibraryCache.Key): List<Song>? =
    readSongsAnswer(context, key).takeIf { it.first !is CategoryResult.Failed }?.second

/**
 * Every song under All Music's filter, and what the index said: a failure comes back as
 * [CategoryResult.Failed] with no songs, never as an empty library.
 *
 * The rows are made into songs off the main thread: a library is thousands of them, and the
 * caller resumes on the main thread after the index's read.
 */
internal suspend fun readSongsAnswer(context: android.content.Context, key: LibraryCache.Key): Pair<CategoryResult, List<Song>> {
    val (result, rows) = try {
        CategoryQuery.readAudio(
            context, "ADDED", descending = true, limit = CategoryQuery.LIBRARY_LIMIT,
            folders = key.folders, minMs = key.minMs, maxMs = key.maxMs,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        CategoryResult.Failed(e.message ?: e::class.java.simpleName) to emptyList()
    }
    if (result is CategoryResult.Failed) return result to emptyList()
    return result to withContext(Dispatchers.Default) { rows.map(::songOf) }
}

/**
 * What a read of the songs does to Albums and Artists, decided apart from the screen.
 *
 * Bug identified here: the index reports a failed query as Failed with no rows rather than
 * throwing, and the read kept only the rows. A failed read was therefore an empty library: it took
 * the place of the one showing and was kept over the good one, so Albums and Artists went blank on
 * a pull, a Refresh or a song arriving whenever the index did not answer. A failed first read
 * said there were no albums when the index had never answered at all.
 */
object LibraryTake {
    enum class Step {
        /** The index answered: its library takes the place of what is there. */
        REPLACE,

        /** The read failed and a library read under the same filter is showing: it stays. */
        KEEP,

        /** The read failed and there is nothing under this filter to keep: the sections say why. */
        FAILED_FIRST,
    }

    /** @param held a library read under the filter asked for is showing. */
    fun step(held: Boolean, got: CategoryResult): Step = when {
        got !is CategoryResult.Failed -> Step.REPLACE
        held -> Step.KEEP
        else -> Step.FAILED_FIRST
    }

    /**
     * What an empty Albums or Artists section says: why the index refused, in All Music's own
     * words for it; that it is still reading; or [none], why there is nothing.
     */
    fun caption(reading: Boolean, failed: String?, none: String): String = when {
        failed != null -> refused(failed)
        reading -> "Reading the media index"
        else -> none
    }

    /** All Music's words for a query the index refused. */
    fun refused(reason: String): String = "The media index refused the query: $reason"
}

/**
 * Albums and Artists as far as they have been read under All Music's filter: the [library] read
 * for [key], or why the index would not give a first one ([failed]). Both null while the first
 * read runs.
 */
data class LibraryState(val key: LibraryCache.Key?, val library: Library?, val failed: String?) {
    companion object {
        val READING = LibraryState(null, null, null)
    }
}

/**
 * One read shared by everything that asks for the same thing while it runs: a second asker waits
 * for the first one's answer rather than reading again. Only a running read is shared; one asked
 * for after it ended reads again, so nothing here goes stale. The read runs in [scope], so an asker
 * that goes away does not cancel it for the others. A read that throws answers null.
 */
class SharedRead<K, V : Any>(private val scope: CoroutineScope) {
    private var running: Pair<K, Deferred<V?>>? = null

    suspend fun get(key: K, fetch: suspend () -> V?): V? {
        val read = synchronized(this) {
            running?.takeIf { it.first == key }?.second
                ?: scope.async { runCatching { fetch() }.getOrNull() }.also { started ->
                    running = key to started
                    started.invokeOnCompletion {
                        synchronized(this@SharedRead) { if (running?.second === started) running = null }
                    }
                }
        }
        return read.await()
    }
}

/**
 * The newest songs under All Music's filter, for the Music page's banner: its four-up, the songs
 * that slide in over a moving wall, and the wall itself.
 *
 * Bug identified here: the banner and the wall each read the same newest [LIMIT] songs from the
 * index, the same query twice on every opening of Music and every change of the songs. One read
 * now serves both, and the answer is kept for the process, so coming back to Music draws the
 * banner from it at once while the index is read again behind it.
 */
object AllMusicHeads {
    /** As many as the wall looks through for distinct covers. */
    const val LIMIT = dev.niccc2007.filet.playback.CoverMosaic.CANDIDATES

    private val shared = SharedRead<Pair<LibraryCache.Key, Int>, List<VPath>>(CoroutineScope(SupervisorJob() + Dispatchers.IO))

    @Volatile
    private var last: Pair<LibraryCache.Key, List<VPath>>? = null

    /** The newest songs last read for [key], or null. */
    fun kept(key: LibraryCache.Key): List<VPath>? = last?.takeIf { it.first == key }?.second

    /** The newest songs for [key] as of the songs' [generation], or null when the index would not answer. */
    suspend fun read(context: android.content.Context, key: LibraryCache.Key, generation: Int): List<VPath>? =
        shared.get(key to generation) {
            val (result, rows) = CategoryQuery.readAudio(
                context, "ADDED", descending = true, limit = LIMIT,
                folders = key.folders, minMs = key.minMs, maxMs = key.maxMs,
            )
            // Kept here rather than by the asker, which may have gone by the time the read lands.
            if (result is CategoryResult.Failed) null else rows.map { it.node.path }.also { last = key to it }
        }
}

/**
 * All Music's newest songs ([AllMusicHeads]), read again when the songs change. The ones last read
 * first, when this process has read them; otherwise null until the first read lands. A read that
 * fails keeps what was there.
 */
@Composable
fun rememberAllMusicHeads(vm: BrowserViewModel): List<VPath>? {
    val ctx = LocalContext.current.applicationContext
    val dirs by vm.prefs.allMusicFolders.collectAsState()
    val minMs by vm.prefs.allMusicMinMs.collectAsState()
    val maxMs by vm.prefs.allMusicMaxMs.collectAsState()
    val generation by LibraryCache.generation.collectAsState()
    val key = LibraryCache.Key(dirs, minMs, maxMs)
    val heads by produceState(AllMusicHeads.kept(key), key, generation) {
        AllMusicHeads.read(ctx, key, generation)?.let { value = it }
    }
    return heads
}

/**
 * Albums and Artists under All Music's filter, null until the first read lands. See
 * [rememberMusicLibraryState] for why a first read failed.
 */
@Composable
fun rememberMusicLibrary(vm: BrowserViewModel): Library? = rememberMusicLibraryState(vm).library

/**
 * Albums and Artists under All Music's filter. The kept library first when there is one, then the
 * index read again, as [LibraryTake] decides: a read that fails keeps the library showing under
 * the same filter, and a first read that fails says why, until the next change of the songs (a
 * pull, Refresh, a song arriving) reads again.
 */
@Composable
fun rememberMusicLibraryState(vm: BrowserViewModel): LibraryState {
    val ctx = LocalContext.current
    val dirs by vm.prefs.allMusicFolders.collectAsState()
    val minMs by vm.prefs.allMusicMinMs.collectAsState()
    val maxMs by vm.prefs.allMusicMaxMs.collectAsState()
    val generation by LibraryCache.generation.collectAsState()
    val key = LibraryCache.Key(dirs, minMs, maxMs)
    val start = LibraryCache.cached(key)?.let { LibraryState(key, it, null) } ?: LibraryState.READING
    val state by produceState(start, key, generation) {
        LibraryCache.cached(key)?.let { value = LibraryState(key, it, null) }
        val (got, songs) = readSongsAnswer(ctx, key)
        when (LibraryTake.step(held = value.library != null && value.key == key, got = got)) {
            LibraryTake.Step.KEEP -> Unit
            LibraryTake.Step.FAILED_FIRST -> value = LibraryState(key, null, (got as? CategoryResult.Failed)?.reason.orEmpty())
            LibraryTake.Step.REPLACE -> {
                val built = withContext(Dispatchers.Default) { MusicLibrary.of(songs) }
                LibraryCache.keep(key, built)
                value = LibraryState(key, built, null)
            }
        }
    }
    return state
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
        // they keep adding songs. wait a bit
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
        // ten seconds max, then we read it anyway
        const val CEILING_MS = 10_000L
    }
}
