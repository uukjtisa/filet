package dev.niccc2007.filet.data

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * @param isDir null for a bookmark saved before this field existed. Those get resolved with a
 *   stat instead of a guess: guessing "folder" is the bug this fixes, and guessing "file"
 *   would break every bookmark anyone already has.
 * @param quickAt when this was added to Quick access by hand, or 0. See `QuickAccess`.
 */
data class Bookmark(val label: String, val path: VPath, val isDir: Boolean? = null, val quickAt: Long = 0)

/**
 * Starred locations, shown in the rail beside the real volumes.
 *
 * Stored as JSON in [Prefs] rather than in a table: this is a list of a dozen strings that is
 * read once at startup, and a database for it would be ceremony. It moves into the index
 * only if bookmarks ever need to be ID-resolved the way pinned shortcuts are.
 */
class Bookmarks(private val prefs: Prefs) {

    /** Set by [load] when it left out a Locker path kept before they were refused. Before [_items], which sets it. */
    private var dropped = false
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Bookmark>> = _items.asStateFlow()

    init {
        // Written again without it, so the old copy does not stay readable in settings.
        if (dropped) save()
    }

    /**
     * @param isDir what this points at, recorded now because now is when it is known for
     *   free. Null only from a caller that genuinely cannot say.
     */
    fun add(
        path: VPath,
        label: String = path.name.ifEmpty { path.scheme },
        isDir: Boolean? = null,
    ) {
        val next = _items.value.adding(Bookmark(label, path, isDir))
        if (next.size == _items.value.size) return
        _items.value = next
        save()
    }

    /** Fill in the flag for a bookmark saved before it existed, so it costs one stat once. */
    fun learnKind(path: VPath, isDir: Boolean) {
        val current = _items.value.firstOrNull { it.path == path } ?: return
        if (current.isDir == isDir) return
        _items.value = _items.value.map { if (it.path == path) it.copy(isDir = isDir) else it }
        save()
    }

    fun remove(path: VPath) {
        _items.value = _items.value.filterNot { it.path == path }
        save()
    }

    fun rename(path: VPath, label: String) {
        _items.value = _items.value.map { if (it.path == path) it.copy(label = label) else it }
        save()
    }

    fun toggle(path: VPath, isDir: Boolean? = null) =
        if (contains(path)) remove(path) else add(path, isDir = isDir)

    fun contains(path: VPath): Boolean = _items.value.any { it.path == path }

    /** Add to Quick access by hand, or take it back out. Folders only; the caller checks. */
    fun setQuick(path: VPath, on: Boolean) {
        val at = if (on) System.currentTimeMillis() else 0L
        _items.value = _items.value.map { if (it.path == path) it.copy(quickAt = at) else it }
        save()
    }

    fun move(from: Int, to: Int) {
        val list = _items.value.toMutableList()
        if (from !in list.indices || to !in list.indices) return
        list.add(to, list.removeAt(from))
        _items.value = list
        save()
    }

    /** Re-read from prefs, for the refresh button. */
    fun reload() {
        _items.value = load()
        if (dropped) save()
    }

    private fun load(): List<Bookmark> = read().let { all -> all.withoutLocker().also { dropped = it.size != all.size } }

    private fun read(): List<Bookmark> {
        val raw = prefs.getString(KEY) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                // a bookmark to nowhere
                val p = runCatching { VPath.parse(o.getString("path")) }.getOrNull() ?: return@mapNotNull null
                Bookmark(
                    o.optString("label", p.name),
                    p,
                    // `has` rather than a bare `optBoolean`: a missing key means unknown, and
                    // optBoolean flattens unknown to false, which would call every old
                    // bookmark a file. Same bug, other direction.
                    if (o.has("dir")) o.optBoolean("dir") else null,
                    o.optLong("quick", 0L),
                )
            }
        }.getOrElse { emptyList() }   // a corrupt blob loses bookmarks, never the app
    }

    private fun save() {
        val arr = JSONArray()
        for (b in _items.value) {
            val o = JSONObject().put("label", b.label).put("path", b.path.toString())
            // Written only when known, so unknown survives a save instead of quietly
            // becoming false on the next write.
            b.isDir?.let { o.put("dir", it) }
            if (b.quickAt > 0) o.put("quick", b.quickAt)
            arr.put(o)
        }
        prefs.putString(KEY, arr.toString())
    }

    private companion object { const val KEY = "bookmarks" }
}

/**
 * [b] added at the end, unless its path is kept already or is in the Locker. Bookmarks are saved in
 * plain settings, so a Locker path is refused here as `Recents.record` refuses it: whatever menu
 * offers Bookmark, the path never reaches the file.
 */
internal fun List<Bookmark>.adding(b: Bookmark): List<Bookmark> =
    if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(b.path) || any { it.path == b.path }) this else this + b

/** Without what is in the Locker: the bookmarks as loaded, for any kept before Locker paths were refused. */
internal fun List<Bookmark>.withoutLocker(): List<Bookmark> =
    filterNot { dev.niccc2007.filet.locker.LockerPaths.isPrivate(it.path) }

/**
 * One entry in the "opened recently" list on the Home overview.
 *
 * @param visits how many times this path has been opened. The MRU de-duplicates by path, so
 *   without a count there is no way to tell a folder opened once from one opened forty times -
 *   which is exactly the question the navigation pane's Quick access asks.
 */
data class RecentEntry(
    val path: VPath,
    val label: String,
    val at: Long,
    val isDir: Boolean,
    val visits: Int = 1,
)

/**
 * A short MRU list, capped and de-duplicated by path.
 *
 * Separate from the index's frecency table on purpose: this survives with no index at all,
 * which matters because Home is the first screen after onboarding and must never be empty
 * just because a crawl has not run yet.
 */
class Recents(private val prefs: Prefs) {

    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<RecentEntry>> = _items.asStateFlow()

    fun record(path: VPath, isDir: Boolean, label: String = path.name) {
        // Nothing in the Locker is remembered as recent: the list is saved in plain settings.
        if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(path)) return
        val now = System.currentTimeMillis()
        // The count carries over from the entry being replaced. Dropping it would reset the
        // total every time the folder was opened, which is the one value it can never have.
        val previous = _items.value.firstOrNull { it.path == path }?.visits ?: 0
        val next = (listOf(RecentEntry(path, label, now, isDir, previous + 1)) +
            _items.value.filterNot { it.path == path }).take(CAP)
        _items.value = next
        save(next)
    }

    /** Drop one entry — used when a Home row turns out to point at a file that is gone. */
    fun remove(path: VPath) {
        val next = _items.value.filterNot { it.path == path }
        _items.value = next
        save(next)
    }

    fun clear() {
        _items.value = emptyList()
        prefs.putString(KEY, null)
    }

    /** Re-read from prefs, for the refresh button. */
    fun reload() { _items.value = load() }

    private fun load(): List<RecentEntry> {
        val raw = prefs.getString(KEY) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val p = runCatching { VPath.parse(o.getString("path")) }.getOrNull() ?: return@mapNotNull null
                RecentEntry(
                    p,
                    o.optString("label", p.name),
                    o.optLong("at"),
                    o.optBoolean("dir"),
                    // A list written before counts existed reads as one visit each, which is
                    // true as far as anything knows and keeps the ordering sane.
                    o.optInt("visits", 1),
                )
            }
        }.getOrElse { emptyList() }
    }

    private fun save(items: List<RecentEntry>) {
        val arr = JSONArray()
        for (r in items) {
            arr.put(
                JSONObject().put("path", r.path.toString()).put("label", r.label)
                    .put("at", r.at).put("dir", r.isDir).put("visits", r.visits)
            )
        }
        prefs.putString(KEY, arr.toString())
    }

    private companion object {
        const val KEY = "recents"
        const val CAP = 40
    }
}
