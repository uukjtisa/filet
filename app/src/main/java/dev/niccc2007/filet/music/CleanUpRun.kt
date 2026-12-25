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
import dev.niccc2007.filet.vfs.useWhole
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

    /**
     * Writes [edits], and the [covers] (file to the cover's source: a MusicBrainz release, or a
     * Deezer or iTunes address) the lookups found: a cover is fetched as its file is reached, and
     * written after the tags. A cover written over one the file had keeps the old one in the app's
     * storage, so Undo puts it back. With [rename], a local file whose tags this writes is then
     * named "Artist - Title" ([Relabel.fileName]); a name another file already has is left, and
     * said.
     */
    fun apply(vm: BrowserViewModel, edits: List<CleanUp.Edit>, covers: Map<VPath, String> = emptyMap(), rename: Boolean = false) {
        val byPath = edits.associateBy { it.path }
        val paths = (edits.map { it.path } + covers.keys).distinct()
        if (paths.isEmpty() || _state.value is State.Running) return
        _state.value = State.Running(false, 0, paths.size)
        vm.viewModelScope.launch {
            val dir = dirOf(vm)
            val safe = SafeCopies(vm.vfs, dir.child(HELD))
            safe.recover().takeIf { it.isNotEmpty() }?.let(vm::wrote)
            val ctx = vm.appContext
            val id = vm.ledger.start(
                "Saving tags", plural(paths.size, "file", "files"),
                kind = JobKind.SAVE, page = dev.niccc2007.filet.jobs.JobPage.CLEAN_UP, cancel = coroutineContext[kotlinx.coroutines.Job], totalItems = paths.size,
            )
            val online = if (covers.isEmpty()) null else OnlineTags()
            val renamed = LinkedHashMap<VPath, VPath>()
            val entries = ArrayList<CleanUpJournal.Entry>()
            val failed = ArrayList<Pair<VPath, String>>()
            writeJournal(vm.vfs, dir, CleanUpJournal(System.currentTimeMillis(), emptyList()))
            // A new clean-up is the one Undo knows: the covers the last one kept go with it.
            dropCovers(vm, dir)
            try {
                for ((i, path) in paths.withIndex()) {
                    coroutineContext.ensureActive()
                    val edit = byPath[path]
                    val fields = edit?.fields.orEmpty().entries.associate { (field, change) -> labelOf(field, path) to change.new }
                    val now = vm.metadata.read(path).toMap()
                    val before = beatKey(ctx, path)
                    var wrote = emptyMap<String, String>()
                    var why: String? = null
                    if (fields.isNotEmpty()) {
                        // The ids ride with the tags. A format with no place for them refuses the
                        // whole write, so it is tried again without them.
                        val ids = edit?.ids.orEmpty()
                        var r = vm.metadata.putAll(path, fields + ids, safe)
                        var put = fields + ids
                        if (ids.isNotEmpty() && r is MetadataStore.Result.Refused) {
                            r = vm.metadata.putAll(path, fields, safe)
                            put = fields
                        }
                        when (r) {
                            MetadataStore.Result.Ok -> wrote = put
                            MetadataStore.Result.Unchanged -> Unit
                            is MetadataStore.Result.Refused -> why = r.why
                            is MetadataStore.Result.Failed -> why = r.why
                        }
                    }
                    // The cover after the tags, and only into a file whose tags could be written.
                    val ref = covers[path]
                    if (ref != null && online != null && why == null) {
                        val bytes = online.cover(ref)
                        val mime = bytes?.let { dev.niccc2007.filet.metadata.Cover.sniff(it) }
                        if (bytes != null && mime != null) {
                            // keep the old cover. they'll want it back
                            val old = runCatching { vm.metadata.cover(path) }.getOrNull()
                            when (val r = vm.metadata.putCover(path, dev.niccc2007.filet.metadata.Cover(mime, bytes = bytes))) {
                                MetadataStore.Result.Ok -> {
                                    wrote = wrote + (CleanUpJournal.COVER to ref)
                                    if (old != null) keepCover(vm, dir, old.bytes)?.let { wrote = wrote + (CleanUpJournal.OLD_COVER to it) }
                                }
                                MetadataStore.Result.Unchanged -> Unit
                                is MetadataStore.Result.Refused -> why = r.why
                                is MetadataStore.Result.Failed -> why = r.why
                            }
                        }
                    }
                    // The name last, once the tags are written and the original is no longer held.
                    if (rename && why == null && path.scheme == "local" && (wrote.isNotEmpty() || edit != null)) {
                        val title = fields[TagField.TITLE.label] ?: now["Title"]
                        val artist = fields[TagField.ARTIST.label] ?: now["Artist"]
                        val name = Relabel.fileName(artist, title, path.name.substringAfterLast('.', ""))
                        if (name != null && name != path.name) {
                            val to = path.parent?.child(name)
                            val there = to != null && name.lowercase() != path.name.lowercase() &&
                                withContext(Dispatchers.IO) { runCatching { vm.vfs.stat(to) != null }.getOrDefault(true) }
                            if (to == null || there) {
                                failed += path to "renamed: a file named “$name” is already there"
                            } else {
                                val moved = withContext(Dispatchers.IO) { runCatching { vm.vfs.rename(path, name).path } }
                                moved.onSuccess { n ->
                                    renamed[path] = n
                                    wrote = wrote + (CleanUpJournal.RENAME to name)
                                }.onFailure { failed += path to "not renamed: ${it.message ?: "the name was refused"}" }
                            }
                        }
                    }
                    if (wrote.isNotEmpty()) {
                        val entry = CleanUpJournal.Entry(path, wrote.keys.associateWith { now[it].orEmpty() }, wrote)
                        entries += entry
                        appendJournal(vm.vfs, dir, entry)
                        AudioCache.carryOver(ctx, before, beatKey(ctx, path))
                    }
                    if (why != null) failed += path to why
                    vm.ledger.progress(id, (i + 1f) / paths.size, doneItems = i + 1)
                    _state.value = State.Running(false, i + 1, paths.size)
                }
                if (failed.isEmpty()) vm.ledger.finish(id, plural(entries.size, "file", "files") + " changed")
                else vm.ledger.fail(id, plural(failed.size, "file was", "files were") + " not changed")
            } finally {
                withContext(NonCancellable) {
                    if (renamed.isNotEmpty()) vm.playlists.follow(renamed)
                    ended(vm, entries.map { it.path } + renamed.values)
                    // The written files leave the lookup's list; the next Look up reads their new tags.
                    MissingDetails.forget(entries.map { it.path } + renamed.values)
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
                kind = JobKind.SAVE, page = dev.niccc2007.filet.jobs.JobPage.CLEAN_UP, cancel = coroutineContext[kotlinx.coroutines.Job], totalItems = total,
            )
            val back = ArrayList<VPath>()
            val failed = ArrayList<Pair<VPath, String>>()
            val unnamed = LinkedHashMap<VPath, VPath>()
            try {
                for ((i, entry) in journal.files.withIndex()) {
                    coroutineContext.ensureActive()
                    // A renamed file gets its name back first; its tags are then put back where
                    // the journal knows it.
                    val name = entry.new[CleanUpJournal.RENAME]
                    val now = name?.let { entry.path.parent?.child(it) }
                    if (now != null && now != entry.path) {
                        val r = withContext(Dispatchers.IO) { runCatching { vm.vfs.rename(now, entry.path.name) } }
                        if (r.isFailure) {
                            failed += entry.path to "not renamed back: ${r.exceptionOrNull()?.message ?: "the name was refused"}"
                            vm.ledger.progress(id, (i + 1f) / total, doneItems = i + 1)
                            continue
                        }
                        unnamed[now] = entry.path
                        back += now
                    }
                    val fields = CleanUpJournal.undo(entry, vm.metadata.read(entry.path).toMap())
                    val before = beatKey(ctx, entry.path)
                    var put = false
                    if (fields.isNotEmpty()) {
                        when (val r = vm.metadata.putAll(entry.path, fields, safe)) {
                            MetadataStore.Result.Ok -> put = true
                            MetadataStore.Result.Unchanged -> Unit
                            is MetadataStore.Result.Refused -> failed += entry.path to r.why
                            is MetadataStore.Result.Failed -> failed += entry.path to r.why
                        }
                    }
                    // A cover the clean-up wrote: the one it replaced goes back, or, where the file
                    // had none, it goes again.
                    val oldCover = entry.new[CleanUpJournal.OLD_COVER]?.let { keptCover(vm, dir, it) }
                    if (oldCover != null) {
                        when (val r = vm.metadata.putCover(entry.path, oldCover)) {
                            MetadataStore.Result.Ok -> put = true
                            MetadataStore.Result.Unchanged -> Unit
                            is MetadataStore.Result.Refused -> failed += entry.path to r.why
                            is MetadataStore.Result.Failed -> failed += entry.path to r.why
                        }
                    } else if (CleanUpJournal.addedCover(entry)) {
                        when (val r = vm.metadata.removeCover(entry.path)) {
                            MetadataStore.Result.Ok -> put = true
                            MetadataStore.Result.Unchanged -> Unit
                            is MetadataStore.Result.Refused -> failed += entry.path to r.why
                            is MetadataStore.Result.Failed -> failed += entry.path to r.why
                        }
                    }
                    if (put) {
                        back += entry.path
                        AudioCache.carryOver(ctx, before, beatKey(ctx, entry.path))
                    }
                    vm.ledger.progress(id, (i + 1f) / total, doneItems = i + 1)
                    _state.value = State.Running(true, i + 1, total)
                }
                // Undone whole: there is nothing left to undo. A file that failed keeps its line.
                val left = journal.files.filter { e -> failed.any { it.first == e.path } }
                if (left.isEmpty()) {
                    deleteJournal(vm.vfs, dir)
                    dropCovers(vm, dir)
                } else {
                    writeJournal(vm.vfs, dir, journal.copy(files = left))
                }
                _undoable.value = left.isNotEmpty()
                if (failed.isEmpty()) vm.ledger.finish(id, plural(back.size, "file", "files") + " put back")
                else vm.ledger.fail(id, plural(failed.size, "file was", "files were") + " not put back")
            } finally {
                withContext(NonCancellable) {
                    if (unnamed.isNotEmpty()) vm.playlists.follow(unnamed)
                    ended(vm, (back + unnamed.values).distinct())
                    // Put back to their old tags: what a lookup found against the written ones is stale.
                    MissingDetails.forget(back + unnamed.keys + unnamed.values)
                    _state.value = State.Done(true, back.size, failed)
                }
            }
        }
    }

    /**
     * The label [field] is written under in [path]'s tag. A year is "Year" in an MP3, whose tag is
     * written as ID3v2.3 (TYER); MP4 and Vorbis tags have only a date ("Date"), which a year is.
     */
    internal fun labelOf(field: TagField, path: VPath): String =
        if (field == TagField.YEAR && !path.name.endsWith(".mp3", ignoreCase = true)) "Date" else field.label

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
            vfs.openWrite(beside).useWhole { it.write(journal.encode().toByteArray()) }
            // undo is over. burn the receipt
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

    /**
     * Keeps a cover the clean-up is about to write over, under a name of its own in the clean-up's
     * folder, and returns that name; null when it could not be kept (Undo then leaves the new cover).
     */
    private suspend fun keepCover(vm: BrowserViewModel, dir: VPath, bytes: ByteArray): String? = withContext(Dispatchers.IO) {
        runCatching {
            val folder = dir.child(COVERS)
            if (vm.vfs.stat(folder) == null) vm.vfs.create(folder, isDir = true)
            val name = "${System.currentTimeMillis()}-${bytes.contentHashCode().toUInt()}.bin"
            vm.vfs.openWrite(folder.child(name)).useWhole { it.write(bytes) }
            name
        }.getOrNull()
    }

    /** A cover [keepCover] kept. */
    private suspend fun keptCover(vm: BrowserViewModel, dir: VPath, name: String): dev.niccc2007.filet.metadata.Cover? = withContext(Dispatchers.IO) {
        if ('/' in name || '\\' in name) return@withContext null
        runCatching { vm.vfs.openRead(dir.child(COVERS).child(name)).use { it.readBytes() } }.getOrNull()
            ?.let { dev.niccc2007.filet.metadata.Cover.of(it) }
    }

    /** The covers the last clean-up kept: gone with a new clean-up, or with an Undo done whole. */
    private suspend fun dropCovers(vm: BrowserViewModel, dir: VPath) = withContext(Dispatchers.IO) {
        runCatching { vm.vfs.delete(dir.child(COVERS), recursive = true) }
        Unit
    }

    private const val COVERS = "covers"
    private const val JOURNAL = "last-cleanup.json"
    private const val HELD = "held"
}
