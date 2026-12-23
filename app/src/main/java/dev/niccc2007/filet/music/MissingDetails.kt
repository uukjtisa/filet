package dev.niccc2007.filet.music

import androidx.lifecycle.viewModelScope
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.plural
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.metadata.BrainzIds
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Clean up's lookups: the songs with no album ([MusicFill.candidates]), or with Relabel on every
 * song in All Music ([MusicFill.relabelLookups]), asked of MusicBrainz, then Deezer, then iTunes
 * ([OnlineTags]), with what each answer found kept for the page to list.
 *
 * Held here rather than on the page, so a lookup of a thousand songs, about twenty minutes, goes
 * on when the page is left, and shows in Activity as a job of its own ("Looking up songs") that
 * keeps the phone awake. Every match is kept on the phone ([LookupCache]), so a run that is
 * stopped, or ended with the app, starts again where it stopped, and a second run asks only for
 * what was not found. A file that carries a MusicBrainz recording id is read by its id rather than
 * searched for. Only titles, artists and ids leave the phone.
 */
object MissingDetails {

    /** [found] by file; [asked] every file asked about; [done] of [total] while [running]. */
    data class State(
        val found: Map<VPath, MusicFill.Found> = emptyMap(),
        val asked: Set<VPath> = emptySet(),
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        /** The last run asked about every song (Relabel), not only the ones with no album. */
        val every: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    /**
     * Ask about the songs in [songs] not asked about yet: every song when [every], else the ones
     * with no album. A run with [every] after one without asks again about the songs the first
     * run left out.
     */
    fun start(vm: BrowserViewModel, songs: List<Song>, every: Boolean) {
        if (job?.isActive == true) return
        // From songs with no album to every song: ask again from the start. The earlier answers did
        // not read the files' genres and ids, and the matches it kept make the second pass quick.
        if (every != _state.value.every) _state.update { it.copy(asked = emptySet(), found = emptyMap(), every = every) }
        _state.update { it.copy(running = true, done = 0, total = 0) }
        job = vm.viewModelScope.launch {
            var ledger: Long? = null
            var finished = false
            try {
                val asked = _state.value.asked
                val asks = withContext(Dispatchers.Default) {
                    if (every) {
                        MusicFill.relabelLookups(songs, asked)
                    } else {
                        MusicFill.candidates(songs, asked).map { (s, l) -> MusicFill.Ask(s, listOf(l to false), version = false) }
                    }
                }
                _state.update { it.copy(total = asks.size) }
                if (asks.isEmpty()) {
                    finished = true
                    return@launch
                }
                val cache = LookupCache.open(vm.vfs, withContext(Dispatchers.IO) { dev.niccc2007.filet.data.AppFiles(vm.appContext).cleanUpDir })
                val jobId = vm.ledger.start(
                    "Looking up songs", plural(asks.size, "song", "songs"),
                    kind = JobKind.FETCH, page = dev.niccc2007.filet.jobs.JobPage.CLEAN_UP, cancel = coroutineContext[Job], totalItems = asks.size,
                )
                ledger = jobId
                val online = OnlineTags()
                var hits = 0
                for ((i, ask) in asks.withIndex()) {
                    coroutineContext.ensureActive()
                    val path = ask.song.path
                    val file = withContext(Dispatchers.IO) { readFile(vm, path, every) }
                    var hit: Pair<MusicFill.Match, Boolean>? = null
                    val id = file.tags.ids[BrainzIds.TRACK]
                    if (id != null && !ask.version) hit = cache.match("id:$id") { online.byId(id) }?.let { it to false }
                    if (hit == null) {
                        for ((lookup, fromTitle) in ask.lookups) {
                            val m = cache.match(LookupCache.key(lookup)) { online.find(lookup) } ?: continue
                            hit = m to fromTitle
                            break
                        }
                    }
                    var found: MusicFill.Found? = null
                    if (hit != null) {
                        var m = hit.first
                        if (every && file.tags.genre.isNullOrBlank() && m.genre == null && m.releaseGroupId != null) {
                            m = m.copy(genre = cache.genre(m.releaseGroupId) { online.genre(m) })
                        }
                        found = MusicFill.Found(m, file.hasCover, file.tags, fromTitle = hit.second, version = ask.version)
                        hits++
                    }
                    _state.update { s ->
                        s.copy(
                            found = if (found != null) s.found + (path to found) else s.found,
                            asked = s.asked + path,
                            done = i + 1,
                        )
                    }
                    vm.ledger.progress(jobId, (i + 1f) / asks.size, doneItems = i + 1)
                }
                vm.ledger.finish(jobId, "found " + plural(hits, "song", "songs"))
                finished = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ledger?.let { vm.ledger.fail(it, e.message ?: "The lookup stopped.") }
                finished = true
            } finally {
                withContext(NonCancellable) {
                    if (!finished) ledger?.let(vm.ledger::cancel)
                    _state.update { it.copy(running = false) }
                }
            }
        }
    }

    /** Stop asking; what was found stays, and the next start goes on from here. */
    fun stop() {
        job?.cancel()
    }

    /**
     * Forget what was found for [paths] and count them as not asked, so the next lookup reads them
     * again against the tags they have now. Called by Clean up's writer when an Apply or an Undo
     * ends, for the files it changed.
     *
     * Bug identified here: a match keeps the file's tags as the lookup read them, so after an Apply
     * every written line still showed its change against the old tags, and with every song already
     * asked the page offered no Look up. The list stayed as it was before Apply. A file that failed
     * is not in [paths] and stays listed.
     */
    fun forget(paths: Collection<VPath>) {
        if (paths.isEmpty()) return
        _state.update { without(it, paths) }
    }

    /** [state] with [paths] neither found nor asked; the rest as it was. */
    internal fun without(state: State, paths: Collection<VPath>): State {
        val gone = paths.toSet()
        return state.copy(found = state.found - gone, asked = state.asked - gone)
    }

    /** What a lookup needs from the file itself: its cover, and with Relabel its genre and ids. */
    private data class Read(val hasCover: Boolean, val tags: MusicFill.FileTags)

    private suspend fun readFile(vm: BrowserViewModel, path: VPath, every: Boolean): Read {
        // A cover that could not be read counts as there: a cover is only ever added to a file
        // known to have none.
        val cover = runCatching { vm.metadata.cover(path) }
        val hasCover = cover.map { it != null }.getOrDefault(true)
        val thumb = cover.getOrNull()?.bytes?.let(Relabel::imageSize)?.let { (w, h) -> Relabel.thumbnail(w, h) } ?: false
        if (!every) return Read(hasCover, MusicFill.FileTags(coverThumb = thumb))
        // what's missing from this poor song
        val tags = runCatching { vm.metadata.read(path) }.getOrDefault(emptyList())
        val genre = tags.firstOrNull { it.first.equals("Genre", ignoreCase = true) }?.second?.takeIf { it.isNotBlank() }
        val ids = tags.mapNotNull { (k, v) -> BrainzIds.labelOf(k)?.let { it to v.trim() } }.filter { it.second.isNotEmpty() }.toMap()
        return Read(hasCover, MusicFill.FileTags(coverThumb = thumb, genre = genre, ids = ids, read = tags))
    }
}

/**
 * Every match a lookup found, kept on the phone ("music-cleanup/lookups.jsonl", one JSON line each),
 * so a lookup cut short starts again where it stopped and a second run is read from here.
 *
 * Decision: a song nothing was found for is not kept. A miss and a lookup that could not reach the
 * network both answer nothing; keeping misses would let one run with no connection mark the
 * library as unknown for good. The cost is that a song no source knows is asked about again on the
 * next run.
 */
class LookupCache private constructor(private val sink: (suspend (String) -> Unit)?) {

    private val matches = HashMap<String, MusicFill.Match>()
    private val genres = HashMap<String, String>()

    /** [key]'s match, kept or asked with [ask]. */
    suspend fun match(key: String, ask: suspend () -> MusicFill.Match?): MusicFill.Match? {
        matches[key]?.let { return it }
        val m = ask() ?: return null
        matches[key] = m
        append(org.json.JSONObject().put("k", key).put("m", MusicFill.encode(m)).toString())
        return m
    }

    /** [releaseGroup]'s genre, kept or asked with [ask]. */
    suspend fun genre(releaseGroup: String, ask: suspend () -> String?): String? {
        genres[releaseGroup]?.let { return it }
        val g = ask() ?: return null
        genres[releaseGroup] = g
        append(org.json.JSONObject().put("g", releaseGroup).put("v", g).toString())
        return g
    }

    private suspend fun append(line: String) {
        val s = sink ?: return
        // write the list down before we crash
        runCatching { s(line + "\n") }
    }

    companion object {
        /** The cache key of a search: the title and the artist, by [MusicNames.key]. */
        fun key(lookup: MusicFill.Lookup): String = "q:" + MusicNames.key(lookup.title) + "\u0000" + MusicNames.key(lookup.artist)

        /** The cache kept in the clean-up's folder [dir] ("lookups.jsonl"), read in and appended to through [vfs]. */
        suspend fun open(vfs: dev.niccc2007.filet.vfs.Vfs, dir: VPath): LookupCache = withContext(Dispatchers.IO) {
            val file = dir.child(FILE)
            val text = runCatching { vfs.openRead(file).use { String(it.readBytes(), Charsets.UTF_8) } }.getOrNull()
            parse(text) { line ->
                withContext(Dispatchers.IO) { vfs.openWrite(file, append = true).use { it.write(line.toByteArray(Charsets.UTF_8)) } }
            }
        }

        /** The cache whose kept lines are [text], each new line written with [sink]; a line that is not whole is skipped. */
        fun parse(text: String?, sink: (suspend (String) -> Unit)? = null): LookupCache {
            val c = LookupCache(sink)
            for (l in text.orEmpty().split('\n')) {
                if (l.isBlank()) continue
                runCatching {
                    val o = org.json.JSONObject(l)
                    if (o.has("k")) MusicFill.decode(o.getString("m"))?.let { c.matches[o.getString("k")] = it }
                    if (o.has("g")) c.genres[o.getString("g")] = o.getString("v")
                }
            }
            return c
        }

        /** One kept nowhere, for tests. */
        fun memory(): LookupCache = LookupCache(null)

        private const val FILE = "lookups.jsonl"
    }
}
