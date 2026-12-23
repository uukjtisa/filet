package dev.niccc2007.filet.nearby

import android.content.Context
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * One entry in the shared set.
 *
 * @param linked true when this is a **proxy**: a pointer at a file that lives somewhere else
 *   on the device rather than a copy inside the shared folder. A 4 GB video is shared by
 *   pointing at it, which costs zero bytes and starts instantly.
 */
data class SharedEntry(
    val token: String,
    val path: VPath,
    val alias: String,
    val addedAt: Long,
    val linked: Boolean,
    val expires: Long = 0,
    /** Stays listed and keeps its link; a download gets "Paused by the owner" and is not counted. */
    val paused: Boolean = false,
    /** The first finished download stops sharing it. */
    val oneTime: Boolean = false,
    /** An extra lock on top of the access code: opening it asks for the share's lock code. */
    val locked: Boolean = false,
    /** Finished downloads, and when the last one was. */
    val downloads: Int = 0,
    val lastDownload: Long = 0,
) {
    fun isExpired(now: Long): Boolean = expires in 1..now
}

/**
 * A fast share: files handed out under one key, by a QR or a push.
 *
 * The key opens these files and nothing else, never the access code, and works until the fast
 * share is stopped or [expires], so several people can scan the same QR.
 */
data class FastShare(
    val key: String,
    val tokens: List<String>,
    val at: Long,
    val expires: Long = 0,
    /** One folder, which a browser gets as a zip of its own. */
    val oneFolder: Boolean = false,
    /**
     * Saved by an earlier Filet: the [tokens] that fast share put on the Share page itself. A
     * fast share now puts nothing there - see [items] - so this is only read, to take them off.
     */
    val added: List<String> = emptyList(),
    /**
     * The fast share's own entries, one per file handed out, opened by its key alone.
     *
     * Bug identified here: a fast share shared each file on the Share page as well, so a hand-over
     * meant for one phone left the files in the list of shared files - on the network, to every
     * paired phone, until the day ran out - unless Stop was pressed on the sheet that started it.
     * A fast share is a one-off; its files live here and go with it.
     */
    val items: List<SharedEntry> = emptyList(),
) {
    fun isExpired(now: Long): Boolean = expires in 1..now

    companion object {
        /**
         * A fast share saved by an earlier Filet, moved over: its files become its own entries,
         * found by its tokens among the Share page's [entries], and the second of the pair is what
         * comes off the Share page - only what that fast share put there itself.
         */
        fun adopt(old: FastShare, entries: List<SharedEntry>): Pair<FastShare, Set<String>> {
            if (old.items.isNotEmpty() || old.added.isEmpty()) return old to emptySet()
            val byToken = entries.associateBy { it.token }
            val items = old.tokens.mapNotNull { byToken[it] }.map { it.copy(expires = old.expires) }
            return old.copy(items = items, added = emptyList()) to old.added.toSet()
        }

        /**
         * What stopping [stopped] takes off the Share page: what it put there itself, unless a
         * fast share still running hands it out too. A file that was shared before the fast share
         * stays shared - stopping a fast share is not unsharing what was there already.
         */
        fun toRevoke(stopped: FastShare, running: List<FastShare>): Set<String> {
            val still = running.filter { it.key != stopped.key }.flatMap { it.tokens }.toSet()
            return stopped.added.filterNot { it in still }.toSet()
        }
    }
}

/**
 * What this device is offering.
 *
 * > A Shared set is the union of a **real folder** and a set of **proxy entries**, rendered
 * > as one listing (NEARBY.md §1.1).
 *
 * Two rules carry the security of the whole feature:
 *
 * 1. **Serve by token, never by path.** The HTTP surface is `/f/<token>`. A path never enters
 *    a URL, so path traversal is not mitigated - it is *unrepresentable*.
 * 2. **Nothing is exposed by default.** Sharing is a mode you enter. The server does not run
 *    until it is turned on, and the set is empty until something is put in it.
 *
 * Proxies store the path today; layer L1's stable IDs make that a node id once the index is
 * the source of truth for identity, at which point a moved file keeps its share automatically.
 */
class SharedSet(
    context: Context,
    private val vfs: Vfs,
    private val prefs: Prefs,
    /**
     * The real folder half of the set.
     *
     * On the shared volume rather than app-specific storage: the point is that other apps and
     * the user can drop things into it, and app-specific storage is invisible to both. A
     * parameter rather than a constant so a test can point it at a fixture - the alternative
     * is a server test that writes into the user's actual shared folder.
     */
    val folder: VPath = VPath.of("local", "/storage/emulated/0/Filet/Shared"),
    /** Where an accepted incoming file lands. Never the shared set itself. */
    val quarantine: VPath = VPath.of("local", "/storage/emulated/0/Filet/Received"),
) {

    private val random = SecureRandom()

    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<SharedEntry>> = _entries.asStateFlow()

    /**
     * The keys of the fast shares made by this process. A Locker's sealed record can still hold a
     * fast share from before a restart; its next open brings back only these. See [restoreLocker].
     * Declared before the init below, which ends the fast shares an earlier process left.
     */
    private val liveKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val _fast = MutableStateFlow(loadFast())
    val fast: StateFlow<List<FastShare>> = _fast.asStateFlow()

    init {
        // Fast shares saved by an earlier Filet still have their files on the Share page; they
        // move into the fast share itself, and the Share page is left with what was shared there.
        val moved = _fast.value.map { FastShare.adopt(it, _entries.value) }
        val off = moved.flatMap { it.second }.toSet()
        if (off.isNotEmpty()) {
            _fast.value = moved.map { it.first }
            saveFast()
            _entries.value = _entries.value.filterNot { it.token in off }
            save()
        }
        // A fast share lasts as long as its dialogue (or the wait for the phones taking it), and
        // neither outlives the process. Bug identified here: one still saved at a start was left by
        // a Filet closed or killed with it open, and went on handing its files out under its key
        // for the rest of its day. It ends here, with anything it put on the Share page.
        for (k in _fast.value.map { it.key }) stopFast(k)
    }

    // -- the Locker's own shares --
    //
    // A Locker file shared here, or handed out by a fast share, is never written to plain
    // settings: its entry goes to the Locker's own sealed record ([lockerRecord]) while the Locker
    // is open, comes off this set at each lock ([withdrawLocker]) - links, expiries and counts
    // with it - and comes back as it was at the next open ([restoreLocker]). See `LockerShares`.

    /**
     * Where a Locker's entries and fast shares are written whenever they change: that Locker's
     * sealed record, set by `LockerShares`. Called once per Locker with that Locker's part only,
     * by its id: each Locker keeps its own shares, as it keeps everything else.
     */
    @Volatile var lockerRecord: ((id: String, entries: String?, fast: String?) -> Unit)? = null

    /** A hold on the open Locker a send reads [path] from, set by `LockerShares`. See [holdSend]. */
    @Volatile var lockerHold: ((path: VPath) -> AutoCloseable?)? = null

    private val _lockerAway = MutableStateFlow<Map<String, Int>>(emptyMap())

    /**
     * By Locker id: how many Share page entries its last lock took off, until its open brings them
     * back. By Locker, because each Locker says for itself whether its count shows while locked.
     */
    val lockerAway: StateFlow<Map<String, Int>> = _lockerAway.asStateFlow()

    private fun away(id: String, n: Int) {
        _lockerAway.update { m -> if (n > 0) m + (id to n) else m - id }
    }

    /**
     * For the server, around a read of [path]: a hold that keeps its Locker open until the read
     * ends, so a lock asked for during a send waits for it. Null for a file outside the Lockers.
     */
    fun holdSend(path: VPath): AutoCloseable? = if (isLocker(path)) lockerHold?.invoke(path) else null

    /** At the lock of Locker [id]: its every entry and fast share item comes off, and the count stays. */
    fun withdrawLocker(id: String) {
        val count = _entries.value.count { inLocker(it.path, id) }
        _entries.update { all -> all.filterNot { inLocker(it.path, id) } }
        _fast.update { all -> all.mapNotNull { withoutLocker(it, id) } }
        recorded.remove(id)
        away(id, count)
    }

    /**
     * At the open of Locker [id]: [entries] and [fast], as [lockerRecord] was last given them for
     * it, back as they were, links and keys and all. What ran out while it was locked stays off,
     * and so does anything not in that Locker.
     */
    fun restoreLocker(id: String, entries: String?, fast: String?) {
        val now = System.currentTimeMillis()
        val back = decodeEntries(entries).filter { inLocker(it.path, id) && !it.isExpired(now) }
        val backFast = decodeFast(fast).filter { !it.isExpired(now) && it.key in liveKeys }
            .map { f -> f.copy(items = f.items.filter { inLocker(it.path, id) }) }.filter { it.items.isNotEmpty() }
        _entries.update { all -> all + back.filter { b -> all.none { it.token == b.token || it.path == b.path } } }
        _fast.update { all ->
            val merged = all.map { f ->
                val more = backFast.firstOrNull { it.key == f.key } ?: return@map f
                val add = more.items.filter { m -> f.items.none { it.token == m.token } }
                f.copy(items = f.items + add, tokens = f.tokens + add.map { it.token })
            }
            merged + backFast.filter { b -> all.none { it.key == b.key } }
        }
        if (back.isNotEmpty() || backFast.isNotEmpty()) recorded.add(id)
        away(id, 0)
    }

    /** [f] without its items from Locker [id] (every Locker's for null), or null when nothing of it is left. */
    private fun withoutLocker(f: FastShare, id: String? = null): FastShare? {
        val gone = f.items.filter { if (id == null) isLocker(it.path) else inLocker(it.path, id) }.map { it.token }.toSet()
        if (gone.isEmpty()) return f
        val kept = f.copy(items = f.items.filterNot { it.token in gone }, tokens = f.tokens - gone)
        return kept.takeIf { it.tokens.isNotEmpty() || it.added.isNotEmpty() }
    }

    /** [f]'s part from Locker [id], or null when it has none. */
    private fun lockerPart(f: FastShare, id: String): FastShare? {
        val mine = f.items.filter { inLocker(it.path, id) }
        if (mine.isEmpty()) return null
        return f.copy(items = mine, tokens = mine.map { it.token }, added = emptyList())
    }

    private fun isLocker(path: VPath) = dev.niccc2007.filet.locker.LockerPaths.isPrivate(path)

    private fun inLocker(path: VPath, id: String) = dev.niccc2007.filet.locker.LockerPaths.idOf(path) == id

    /** The Lockers whose part was last handed on non-empty: told once more when theirs empties. */
    private val recorded = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Hands each Locker its part, to [lockerRecord]: null for an empty part, so the record stays
     * lean. A Locker whose last share just went is told so, once.
     */
    private fun recordLocker() {
        val sink = lockerRecord ?: return
        val ids = (_entries.value.map { it.path } + _fast.value.flatMap { f -> f.items.map { it.path } })
            .mapNotNull { if (isLocker(it)) dev.niccc2007.filet.locker.LockerPaths.idOf(it) else null }
            .toSet()
        for (id in ids + recorded.toSet()) {
            val entries = _entries.value.filter { inLocker(it.path, id) }
            val fast = _fast.value.mapNotNull { lockerPart(it, id) }
            sink(id, entries.takeIf { it.isNotEmpty() }?.let(::encodeEntries), fast.takeIf { it.isNotEmpty() }?.let(::encodeFast))
            if (entries.isEmpty() && fast.isEmpty()) recorded.remove(id) else recorded.add(id)
        }
    }

    /**
     * The lock code: what a locked file asks for, on top of the access code. One per phone,
     * shown on the share card under the access code. Made the first time it is asked for.
     */
    val lockCode: String
        get() = prefs.getString(KEY_LOCK) ?: (1000 + random.nextInt(9000)).toString().also { prefs.putString(KEY_LOCK, it) }

    suspend fun ensureFolders() {
        for (p in listOf(folder, quarantine)) {
            runCatching { if (vfs.stat(p) == null) vfs.create(p, isDir = true) }
        }
    }

    /** Add a proxy entry: shared in place, never copied. */
    fun share(node: VNode, alias: String = node.name, expires: Long = 0): SharedEntry {
        _entries.value.firstOrNull { it.path == node.path }?.let { return it }
        val entry = SharedEntry(newToken(), node.path, alias, System.currentTimeMillis(), linked = true, expires = expires)
        _entries.value = _entries.value + entry
        save()
        return entry
    }

    fun revoke(token: String) = revokeMany(setOf(token))

    /** Stop sharing every one of [tokens], and close the fast shares left with nothing in them. */
    fun revokeMany(tokens: Set<String>) {
        _entries.value = _entries.value.filterNot { it.token in tokens }
        save()
        val left = _fast.value.mapNotNull { f -> f.copy(tokens = f.tokens - tokens).takeIf { it.tokens.isNotEmpty() } }
        if (left != _fast.value) { _fast.value = left; saveFast() }
    }

    fun revokeAll() {
        _entries.value = emptyList()
        save()
        _fast.value = emptyList()
        saveFast()
    }

    private fun change(token: String, f: (SharedEntry) -> SharedEntry) {
        val next = _entries.value.map { if (it.token == token) f(it) else it }
        if (next != _entries.value) { _entries.value = next; save() }
    }

    /** The name others see. Blank goes back to the file's own. */
    fun rename(token: String, alias: String) = change(token) { it.copy(alias = alias.trim().ifEmpty { it.path.name }) }
    fun setExpires(token: String, at: Long) = change(token) { it.copy(expires = at) }
    fun setPaused(token: String, on: Boolean) = change(token) { it.copy(paused = on) }
    fun setOneTime(token: String, on: Boolean) = change(token) { it.copy(oneTime = on) }
    fun setLocked(token: String, on: Boolean) = change(token) { it.copy(locked = on) }

    /**
     * A download of what [token] opens finished. Counted on the shared entry it is in, and a
     * one-time entry stops being shared. Returns that entry as it was, or null for a file of
     * Filet/Shared, which has no entry to count on.
     */
    fun served(token: String, now: Long = System.currentTimeMillis()): SharedEntry? {
        val entry = governing(token) ?: return null
        if (entry.oneTime) revoke(entry.token) else change(entry.token) { it.copy(downloads = it.downloads + 1, lastDownload = now) }
        return entry
    }

    /** The shared entry [token] is, or is inside: what its pause, lock and expiry come from. */
    fun governing(token: String): SharedEntry? {
        byToken(token)?.let { return it }
        val path = resolve(token) ?: return null
        return (_entries.value + liveFastItems()).filter { it.path == path || it.path.contains(path) }.maxByOrNull { it.path.toString().length }
    }

    /** Every running fast share's own entries; none of them is on the Share page. */
    private fun liveFastItems(now: Long = System.currentTimeMillis()): List<SharedEntry> =
        _fast.value.filter { !it.isExpired(now) }.flatMap { it.items }

    /**
     * Hand [nodes] out under one new key until [expires]. Nothing is added to the Share page: the
     * files are the fast share's own entries ([FastShare.items]), opened by its key and gone with it.
     */
    fun fastShare(nodes: List<VNode>, expires: Long): FastShare {
        val now = System.currentTimeMillis()
        val items = nodes.map { SharedEntry(newToken(), it.path, it.name, now, linked = true, expires = expires) }
        val f = FastShare(newToken().take(12), items.map { it.token }, now, expires, oneFolder = nodes.size == 1 && nodes[0].isDir, items = items)
        _fast.value = _fast.value.filterNot { it.isExpired(now) } + f
        liveKeys += f.key
        saveFast()
        return f
    }

    /** The fast share [key] opens, while it lasts. */
    fun fastByKey(key: String?, now: Long = System.currentTimeMillis()): FastShare? =
        key?.takeIf { it.isNotEmpty() }?.let { k -> _fast.value.firstOrNull { it.key == k && !it.isExpired(now) } }

    /** Whether [key] opens [token]: one of its files, or something inside one of its folders. */
    fun keyOpens(key: String?, token: String): Boolean {
        val f = fastByKey(key) ?: return false
        if (token in f.tokens) return true
        val path = resolve(token) ?: return false
        return f.tokens.mapNotNull { byToken(it)?.path }.any { root -> root.contains(path) }
    }

    /**
     * Bug identified here: stopping a fast share only forgot its key. The files it had put on the
     * Share page stayed there, shared on the network to every paired phone for the rest of the
     * day, so the phone went on sharing after Stop. They come off with it now - see
     * [FastShare.toRevoke].
     */
    fun stopFast(key: String) {
        liveKeys -= key
        val f = _fast.value.firstOrNull { it.key == key } ?: return
        val drop = FastShare.toRevoke(f, _fast.value)
        _fast.value = _fast.value.filterNot { it.key == key }
        saveFast()
        if (drop.isNotEmpty()) revokeMany(drop)
    }

    fun isShared(path: VPath) = _entries.value.any { it.path == path }

    /** The Share page's entry for [token], or a running fast share's own. */
    fun byToken(token: String): SharedEntry? =
        _entries.value.firstOrNull { it.token == token } ?: liveFastItems().firstOrNull { it.token == token }

    /**
     * Everything a peer or browser may see: the real folder's contents plus the proxies.
     *
     * The real folder is read live rather than cached, so dropping a file into it with the
     * other pane makes it appear without any "refresh shares" step.
     */
    suspend fun listing(): List<SharedView> {
        val out = ArrayList<SharedView>()
        // show them what's really in there
        val real = runCatching { vfs.list(folder) }.getOrElse { emptyList() }
        for (node in real) {
            if (node.hidden) continue
            out += SharedView(tokenForRealFile(node.path), node, linked = false)
        }
        for (e in _entries.value) {
            if (e.isExpired(System.currentTimeMillis())) continue
            val node = runCatching { vfs.stat(e.path) }.getOrNull()
            // An unavailable source fails cleanly: the row simply is not offered, and a fetch
            // of its token answers 410 Gone rather than hanging.
            if (node == null) continue
            out += SharedView(e.token, node.copy(), linked = true, alias = e.alias)
        }
        return out.sortedWith(compareByDescending<SharedView> { it.node.isDir }.thenBy { it.name.lowercase() })
    }

    /**
     * List INSIDE a shared folder.
     *
     * The browser needs to walk a shared directory the way the app does - a shared folder is
     * a folder, not an opaque bundle. Tokens are minted for the children as they are listed,
     * which is what keeps the serve-by-token rule intact: a subfolder is reachable only
     * because something already reachable listed it, and a path still never appears in a URL.
     *
     * @param token a directory token previously handed out.
     * @return null when the token is not a directory this set has offered.
     */
    suspend fun listingIn(token: String): List<SharedView>? {
        val dir = resolve(token) ?: return null
        // only share things that are real
        val node = runCatching { vfs.stat(dir) }.getOrNull() ?: return null
        if (!node.isDir) return null
        if (!isReachable(dir)) return null

        val kids = runCatching { vfs.list(dir) }.getOrElse { return emptyList() }
        return kids
            .filterNot { it.hidden }
            .map { SharedView(tokenForRealFile(it.path), it, linked = false) }
            .sortedWith(compareByDescending<SharedView> { it.node.isDir }.thenBy { it.name.lowercase() })
    }

    /**
     * Is this path inside something that was actually shared?
     *
     * Tokens are minted only for things that were listed, so a token IS the permission - but
     * a token outliving a revoke would otherwise keep a subtree reachable. Checking the
     * ancestry on every walk means un-sharing a folder closes everything under it at once.
     *
     * The decision itself lives in [ShareReach] with a test on it, because the version inlined
     * here was wrong in a way only visible from another device: it refused the quarantine
     * folder by name even when the folder had been deliberately shared, so the listing offered
     * **Received** and opening it answered `{"error":"gone"}`.
     */
    fun isReachable(path: VPath): Boolean =
        ShareReach.isReachable(path, folder, quarantine, ShareReach.roots(_entries.value, _fast.value, System.currentTimeMillis()))

    /** Where a directory token sits relative to the share root, for the browser's breadcrumb. */
    fun trailTo(token: String): List<Pair<String, String>> {
        val target = resolve(token) ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        var cur: VPath? = target
        while (cur != null && cur != folder && !_entries.value.any { it.path == cur }) {
            out += tokenForRealFile(cur) to cur.name
            cur = cur.parent
        }
        cur?.takeIf { it != folder }?.let { out += tokenForRealFile(it) to it.name }
        return out.reversed()
    }

    /**
     * Tokens for files that live in the real folder.
     *
     * Derived and remembered per session rather than persisted: a file that was in the folder
     * last week and is there again gets a fresh token, which is the safer default for a URL
     * that may have been pasted somewhere.
     */
    @Synchronized
    private fun tokenForRealFile(path: VPath): String =
        realTokens.getOrPut(path.toString()) { newToken() }

    private val realTokens = HashMap<String, String>()

    @Synchronized
    fun resolve(token: String): VPath? {
        byToken(token)?.let { return it.path }
        realTokens.entries.firstOrNull { it.value == token }?.let {
            return runCatching { VPath.parse(it.key) }.getOrNull()
        }
        return null
    }

    /** Invalidate every URL handed out so far. Called when sharing stops. */
    @Synchronized
    fun endSession() = realTokens.clear()

    private fun newToken(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    // A Locker entry found in plain settings is dropped, never served: it should not be there.
    private fun load(): List<SharedEntry> = decodeEntries(prefs.getString(KEY)).filterNot { isLocker(it.path) }

    private fun decodeEntries(raw: String?): List<SharedEntry> {
        if (raw == null) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val p = runCatching { VPath.parse(o.getString("path")) }.getOrNull() ?: return@mapNotNull null
                SharedEntry(
                    token = o.getString("token"),
                    path = p,
                    alias = o.optString("alias", p.name),
                    addedAt = o.optLong("at"),
                    linked = o.optBoolean("linked", true),
                    expires = o.optLong("expires"),
                    paused = o.optBoolean("paused"),
                    oneTime = o.optBoolean("oneTime"),
                    locked = o.optBoolean("locked"),
                    downloads = o.optInt("downloads"),
                    lastDownload = o.optLong("lastDownload"),
                )
            }
        }.getOrElse { emptyList() }
    }

    private fun save() {
        prefs.putString(KEY, encodeEntries(_entries.value.filterNot { isLocker(it.path) }))
        recordLocker()
    }

    private fun encodeEntries(list: List<SharedEntry>): String {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject()
                    .put("token", e.token).put("path", e.path.toString())
                    .put("alias", e.alias).put("at", e.addedAt)
                    .put("linked", e.linked).put("expires", e.expires)
                    .put("paused", e.paused).put("oneTime", e.oneTime).put("locked", e.locked)
                    .put("downloads", e.downloads).put("lastDownload", e.lastDownload)
            )
        }
        return arr.toString()
    }

    private fun loadFast(): List<FastShare> = decodeFast(prefs.getString(KEY_FAST)).mapNotNull { withoutLocker(it) }

    private fun decodeFast(raw: String?): List<FastShare> = runCatching {
        val arr = JSONArray(raw ?: return emptyList())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val t = o.getJSONArray("tokens")
            val a = o.optJSONArray("added")
            val its = o.optJSONArray("items")
            FastShare(
                o.getString("key"), (0 until t.length()).map { t.getString(it) }, o.optLong("at"), o.optLong("expires"), o.optBoolean("folder"),
                added = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) },
                items = if (its == null) emptyList() else (0 until its.length()).mapNotNull { i ->
                    val e = its.getJSONObject(i)
                    val p = runCatching { VPath.parse(e.getString("path")) }.getOrNull() ?: return@mapNotNull null
                    SharedEntry(e.getString("token"), p, e.optString("alias", p.name), e.optLong("at"), linked = true, expires = e.optLong("expires"))
                },
            )
        }
    }.getOrElse { emptyList() }

    private fun saveFast() {
        val plain = _fast.value.mapNotNull { withoutLocker(it) }
        prefs.putString(KEY_FAST, if (plain.isEmpty()) null else encodeFast(plain))
        recordLocker()
    }

    private fun encodeFast(list: List<FastShare>): String {
        val arr = JSONArray()
        for (f in list) {
            val items = JSONArray()
            for (e in f.items) {
                items.put(JSONObject().put("token", e.token).put("path", e.path.toString()).put("alias", e.alias).put("at", e.addedAt).put("expires", e.expires))
            }
            arr.put(
                JSONObject().put("key", f.key).put("tokens", JSONArray(f.tokens)).put("at", f.at).put("expires", f.expires)
                    .put("folder", f.oneFolder).put("added", JSONArray(f.added)).put("items", items),
            )
        }
        return arr.toString()
    }

    private companion object {
        const val KEY = "nearby.shares"
        const val KEY_FAST = "nearby.fast"
        const val KEY_LOCK = "nearby.lockCode"
    }
}

/** A row as the server and the peer see it. */
data class SharedView(
    val token: String,
    val node: VNode,
    val linked: Boolean,
    val alias: String? = null,
) {
    val name: String get() = alias ?: node.name
    val size: Long get() = node.size
    val isDir: Boolean get() = node.isDir
}
