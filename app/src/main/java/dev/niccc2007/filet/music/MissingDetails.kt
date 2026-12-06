package dev.niccc2007.filet.music

import androidx.lifecycle.viewModelScope
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Clean up's Missing details lookups: the songs with no album ([MusicFill.candidates]) asked of
 * MusicBrainz one a second, with what each answer found kept for the page to list.
 *
 * Held here rather than on the page, so a lookup of a hundred songs, a minute and a half, goes on
 * when the page is left and is there when it is opened again. A song is asked once per run of the
 * app; one with no match is not asked again until then. Only each song's title and artist leave
 * the phone ([MusicFill.lookupFor]).
 */
object MissingDetails {

    /** [found] by file; [asked] every file asked about; [done] of [total] while [running]. */
    data class State(
        val found: Map<VPath, MusicFill.Found> = emptyMap(),
        val asked: Set<VPath> = emptySet(),
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    /** Ask about every song in [songs] with no album that has not been asked about yet. */
    fun start(vm: BrowserViewModel, songs: List<Song>) {
        if (job?.isActive == true) return
        _state.update { it.copy(running = true, done = 0, total = 0) }
        job = vm.viewModelScope.launch {
            try {
                val ask = withContext(Dispatchers.Default) { MusicFill.candidates(songs, _state.value.asked) }
                _state.update { it.copy(total = ask.size) }
                val brainz = MusicBrainz()
                for ((i, pair) in ask.withIndex()) {
                    val (song, lookup) = pair
                    val match = brainz.recording(lookup.title, lookup.artist)
                    // A cover that could not be read counts as there: a cover is only ever added to
                    // a file known to have none.
                    val found = match?.let { MusicFill.Found(it, hasCover = runCatching { vm.metadata.cover(song.path) != null }.getOrDefault(true)) }
                    _state.update { s ->
                        s.copy(
                            found = if (found != null) s.found + (song.path to found) else s.found,
                            asked = s.asked + song.path,
                            done = i + 1,
                        )
                    }
                }
            } finally {
                _state.update { it.copy(running = false) }
            }
        }
    }

    /** Stop asking; what was found stays. */
    fun stop() {
        job?.cancel()
    }
}
