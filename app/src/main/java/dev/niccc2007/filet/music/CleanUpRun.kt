package dev.niccc2007.filet.music

import androidx.lifecycle.viewModelScope
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.plural
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.metadata.MetadataStore
import dev.niccc2007.filet.metadata.SafeCopies
import dev.niccc2007.filet.playback.AudioCache
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Writes a clean-up, and undoes the last one: one job in Activity each, under Saving.
 *
 * For every file, in this order: its tags read as they are (what Undo puts back), its beat-map key
 * taken, the new tags written in one safe rewrite ([MetadataStore.putAll] with [SafeCopies]), the
 * journal brought up to date, and the beat map carried to the file's new key. When the batch ends,
 * however it ends, the files it changed go through the one door for written files,
 * `BrowserViewModel.wrote`, once, so the media index reads their new tags, and Music reads its
 * library again.
 *
 * Decision: the journal gains a line as each file is written rather than being written once at
 * the end. A clean-up cut short (stopped, or the process killed) has still changed the files it
 * reached, and those are exactly the ones Undo must know about.
 */
object CleanUpRun {

    sealed interface State {
        data object Idle : State
        data class Running(val undoing: Boolean, val done: Int, val total: Int) : State

        /** [written] files changed; [failed] the ones that were not, and why. */
        data class Done(val undoing: Boolean, val written: Int, val failed: List<Pair<VPath, String>>) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _undoable = MutableStateFlow(false)

    /** Whether there is a last clean-up to undo. Brought up to date by [refresh]. */
    val undoable: StateFlow<Boolean> = _undoable.asStateFlow()

    /** The Done note has been shown; back to Idle. */
    fun seen() {
        if (_state.value is State.Done) _state.value = State.Idle
    }

    /** Put back any original a cut-short write left held, and learn whether Undo has anything. */
    suspend fun refresh(vm: BrowserViewModel) {
        val dir = dirOf(vm)
        val back = SafeCopies(vm.vfs, dir.child(HELD)).recover()
        if (back.isNotEmpty()) vm.wrote(back)
        _undoable.value = readJournal(vm.vfs, dir)?.files?.isNotEmpty() == true
    }

    fun apply(vm: BrowserViewModel, edits: List<CleanUp.Edit>) {
        if (edits.isEmpty() || _state.value is State.Running) return
        _state.value = State.Running(false, 0, edits.size)
        vm.viewModelScope.launch {
            val dir = dirOf(vm)
            val safe = SafeCopies(vm.vfs, dir.child(HELD))
            safe.recover().takeIf { it.isNotEmpty() }?.let(vm::wrote)
            val ctx = vm.appContext
            val id = vm.ledger.start(
                "Saving tags", plural(edits.size, "file", "files"),
                kind = JobKind.SAVE, cancel = coroutineContext[kotlinx.coroutines.Job], totalItems = edits.size,
            )
            val entries = ArrayList<CleanUpJournal.Entry>()
            val failed = ArrayList<Pair<VPath, String>>()
            writeJournal(vm.vfs, dir, CleanUpJournal(System.currentTimeMillis(), emptyList()))
            try {
                for ((i, edit) in edits.withIndex()) {
                    coroutineContext.ensureActive()
                    val fields = edit.fields.entries.associate { (field, change) -> field.label to change.new }
                    val now = vm.metadata.read(edit.path).toMap()
                    val before = beatKey(ctx, edit.path)
                    when (val r = vm.metadata.putAll(edit.path, fields, safe)) {
                        MetadataStore.Result.Ok -> {
                            val entry = CleanUpJournal.Entry(edit.path, fields.keys.associateWith { now[it].orEmpty() }, fields)
                            entries += entry
                            appendJournal(vm.vfs, dir, entry)
                            AudioCache.carryOver(ctx, before, beatKey(ctx, edit.path))
                        }
                        MetadataStore.Result.Unchanged -> Unit
                        is MetadataStore.Result.Refused -> failed += edit.path to r.why
                        is MetadataStore.Result.Failed -> failed += edit.path to r.why
                    }
                    vm.ledger.progress(id, (i + 1f) / edits.size, doneItems = i + 1)
                    _state.value = State.Running(false, i + 1, edits.size)
                }
                if (failed.isEmpty()) vm.ledger.finish(id, plural(entries.size, "file", "files") + " changed")
                else vm.ledger.fail(id, plural(failed.size, "file was", "files were") + " not changed")
            } finally {
                withContext(NonCancellable) {
                    ended(vm, entries.map { it.path })
                    _undoable.value = entries.isNotEmpty() || _undoable.value
                    _state.value = State.Done(false, entries.size, failed)
                }
            }
        }
    }

    /** Undo the last clean-up: every field that still says what it wrote goes back. */
    fun undo(vm: BrowserViewModel) {
        if (_state.value is State.Running) return
        vm.viewModelScope.launch {
            val dir = dirOf(vm)
            val journal = readJournal(vm.vfs, dir) ?: return@launch
            val safe = SafeCopies(vm.vfs, dir.child(HELD))
            safe.recover().takeIf { it.isNotEmpty() }?.let(vm::wrote)
            val ctx = vm.appContext
            val total = journal.files.size
            _state.value = State.Running(true, 0, total)
            val id = vm.ledger.start(
                "Saving tags", "Undoing the clean-up",
                kind = JobKind.SAVE, cancel = coroutineContext[kotlinx.coroutines.Job], totalItems = total,
            )
            val back = ArrayList<VPath>()
            val failed = ArrayList<Pair<VPath, String>>()
            try {
                for ((i, entry) in journal.files.withIndex()) {
                    coroutineContext.ensureActive()
                    val fields = CleanUpJournal.undo(entry, vm.metadata.read(entry.path).toMap())
                    if (fields.isNotEmpty()) {
                        val before = beatKey(ctx, entry.path)
                        when (val r = vm.metadata.putAll(entry.path, fields, safe)) {
                            MetadataStore.Result.Ok -> {
                                back += entry.path
                                AudioCache.carryOver(ctx, before, beatKey(ctx, entry.path))
                            }
                            MetadataStore.Result.Unchanged -> Unit
                            is MetadataStore.Result.Refused -> failed += entry.path to r.why
                            is MetadataStore.Result.Failed -> failed += entry.path to r.why
                        }
                    }
                    vm.ledger.progress(id, (i + 1f) / total, doneItems = i + 1)
                    _state.value = State.Running(true, i + 1, total)
                }
                // Undone whole: there is nothing left to undo. A file that failed keeps its line.
                val left = journal.files.filter { e -> failed.any { it.first == e.path } }
                if (left.isEmpty()) deleteJournal(vm.vfs, dir) else writeJournal(vm.vfs, dir, journal.copy(files = left))
                _undoable.value = left.isNotEmpty()
                if (failed.isEmpty()) vm.ledger.finish(id, plural(back.size, "file", "files") + " put back")
                else vm.ledger.fail(id, plural(failed.size, "file was", "files were") + " not put back")
            } finally {
                withContext(NonCancellable) {
                    ended(vm, back)
                    _state.value = State.Done(true, back.size, failed)
                }
            }
        }
    }

    /** The one notice for written files, the cached tags and the library: once per batch. */
    private fun ended(vm: BrowserViewModel, touched: List<VPath>) {
        if (touched.isEmpty()) return
        vm.wrote(touched)
        vm.trackCards.clear()
        LibraryCache.changed()
    }

    /** A local file's beat-map key; null for anything else, which keeps no beat map. */
    private suspend fun beatKey(ctx: android.content.Context, path: VPath): String? =
        if (path.scheme != "local") {
            null
        } else {
            withContext(Dispatchers.IO) {
                AudioCache.keyFor(ctx, android.net.Uri.Builder().scheme("file").path(path.path).build())
            }
        }

    private fun dirOf(vm: BrowserViewModel): VPath = dev.niccc2007.filet.data.AppFiles(vm.appContext).cleanUpDir

    private suspend fun readJournal(vfs: Vfs, dir: VPath): CleanUpJournal? = withContext(Dispatchers.IO) {
        runCatching { vfs.openRead(dir.child(JOURNAL)).use { String(it.readBytes()) } }.getOrNull()?.let(CleanUpJournal::decode)
    }

    /** Written beside and renamed into place, so a write cut short leaves the last whole journal. */
    private suspend fun writeJournal(vfs: Vfs, dir: VPath, journal: CleanUpJournal) = withContext(Dispatchers.IO) {
        runCatching {
            val beside = dir.child("$JOURNAL.part")
            vfs.openWrite(beside).use { it.write(journal.encode().toByteArray()) }
            runCatching { vfs.delete(dir.child(JOURNAL)) }
            vfs.rename(beside, JOURNAL)
        }
        Unit
    }

    private suspend fun appendJournal(vfs: Vfs, dir: VPath, entry: CleanUpJournal.Entry) = withContext(Dispatchers.IO) {
        runCatching { vfs.openWrite(dir.child(JOURNAL), append = true).use { it.write(CleanUpJournal.line(entry).toByteArray()) } }
        Unit
    }

    private suspend fun deleteJournal(vfs: Vfs, dir: VPath) = withContext(Dispatchers.IO) {
        runCatching { vfs.delete(dir.child(JOURNAL)) }
        Unit
    }

    private const val JOURNAL = "last-cleanup.json"
    private const val HELD = "held"
}
