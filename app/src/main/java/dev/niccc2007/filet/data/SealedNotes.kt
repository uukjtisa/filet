package dev.niccc2007.filet.data

import android.content.Context
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.locker.Lockers
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.vfs.BinPaths
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.useWhole
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** How much a store keeps outside any Locker: [files] with something kept, and [bytes] of it as stored. */
data class Kept(val files: Int, val bytes: Long) {
    companion object {
        /** What a preferences file holds: each text under its file's path. Anything else in there is not ours. */
        fun of(all: Map<String, *>): Kept {
            var files = 0
            var bytes = 0L
            for ((k, v) in all) {
                if (v !is String) continue
                files++
                bytes += k.toByteArray(Charsets.UTF_8).size + v.toByteArray(Charsets.UTF_8).size
            }
            return Kept(files, bytes)
        }
    }
}

/**
 * One text kept per file, for a store that must not lose it: in plain settings for an ordinary file, and
 * sealed inside the Locker for a Locker's. Followed when the file is renamed or moved, forgotten from memory
 * on the lock.
 *
 * Decision: the sealing is written once and shared (highlights, the players' parts), because it is the part
 * that is easy to get subtly wrong - the hold that keeps a Locker open until the write ends, the swap by
 * rename, the sealed name that says nothing of its file. A second copy would drift. A store is its
 * preferences file ([prefsName]), its sealed [kind] and the [folder] its sealed files sit in; what is on disk
 * for one never depends on another.
 *
 * [parse] reads the stored text, [text] gives what to keep, or null when there is nothing to keep.
 */
class SealedNotes<T : Any>(
    context: Context,
    prefsName: String,
    private val folder: String,
    private val kind: String,
    private val tag: String,
    private val vfs: Vfs,
    private val lockers: Lockers,
    private val scope: CoroutineScope,
    private val parse: (String?) -> T,
    private val text: (T) -> String?,
) {
    private val sp = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val now = ConcurrentHashMap<String, T>()
    private val line = Mutex()

    suspend fun of(path: VPath): T {
        val key = path.toString()
        now[key]?.let { return it }
        val raw = if (LockerPaths.isPrivate(path)) readSealed(path, kind) else sp.getString(key, null)
        return parse(raw).also { now.putIfAbsent(key, it) }.let { now[key] ?: it }
    }

    fun put(path: VPath, value: T) {
        val key = path.toString()
        now[key] = value
        val kept = text(value)
        if (LockerPaths.isPrivate(path)) writeSealed(path, kind, kept) else sp.edit().run { if (kept == null) remove(key) else putString(key, kept) }.apply()
    }

    /** [from] is now [to]: its own, and for a folder everything's inside it. */
    fun follow(from: VPath, to: VPath) {
        val a = from.toString().trimEnd('/')
        val b = to.toString().trimEnd('/')
        // Our own sealed files are swapped in by a rename, which is not somebody's file moving.
        if (isOwnStep(from, folder)) return
        now.keys.filter { it == a || it.startsWith("$a/") }.forEach(now::remove)
        if (LockerPaths.isPrivate(from) || LockerPaths.isPrivate(to)) {
            scope.launch(Dispatchers.IO) { moveSealed(from, to) }
            return
        }
        val moved = rekey(sp.all.keys, a, b)
        if (moved.isEmpty()) return
        sp.edit().apply { for ((old, new) in moved) { putString(new, sp.getString(old, null)); remove(old) } }.apply()
    }

    /** The lock: what was read out of a Locker is forgotten. */
    fun forgetPrivate() { now.keys.filter { LockerPaths.isPrivate(it) }.forEach(now::remove) }

    /** What is kept for ordinary files. A Locker's own is sealed in it and is not counted. */
    fun kept(): Kept = Kept.of(sp.all)

    /** Forgets everything kept for ordinary files. A Locker's own is left as it is. */
    fun clear() {
        sp.edit().clear().apply()
        now.keys.filter { !LockerPaths.isPrivate(it) }.forEach(now::remove)
    }

    /** Across a Locker's wall, or inside one: a single file, since a sealed name says nothing of what it is for. */
    private suspend fun moveSealed(from: VPath, to: VPath) {
        val inside = LockerPaths.isPrivate(from)
        val raw = if (inside) readSealed(from, kind) else sp.getString(from.toString(), null)
        if (raw == null) return
        put(to, parse(raw))
        if (inside) writeSealed(from, kind, null) else sp.edit().remove(from.toString()).apply()
    }

    // ── inside a Locker ──

    private fun place(path: VPath, what: String): VPath? {
        val id = LockerPaths.idOf(path) ?: return null
        val name = MessageDigest.getInstance("SHA-256").digest(path.toString().toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }
        return LockerPaths.rootOf(id).child(BinPaths.DIR).child(folder).child("$name.$what.json")
    }

    /** The text sealed for [path] under [what], or null. Also for a store's other kinds of text beside its own. */
    suspend fun readSealed(path: VPath, what: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val at = place(path, what)
            if (at == null || vfs.stat(at) == null) null
            else JSONObject(vfs.openRead(at).use { it.readBytes().toString(Charsets.UTF_8) }).let { o -> o.optString("text").takeIf { o.optString("path") == path.toString() } }
        }.getOrNull()
    }

    /** Seals [value] for [path] under [what], or takes it away when null. Written in the background, under a hold on the Locker. */
    fun writeSealed(path: VPath, what: String, value: String?) {
        val at = place(path, what) ?: return
        // Held before the write begins: leaving Filet locks the Locker right after this, and the lock then waits.
        val hold = lockers.holdFor(listOf(path)) ?: return
        scope.launch(Dispatchers.IO) {
            try {
                line.withLock {
                    if (value == null) { if (vfs.stat(at) != null) vfs.delete(at); return@withLock }
                    val dir = at.parent ?: return@withLock
                    ensure(dir)
                    val part = dir.child(at.name + ".part")
                    vfs.openWrite(part).useWhole { it.write(JSONObject().put("path", path.toString()).put("text", value).toString().toByteArray(Charsets.UTF_8)) }
                    if (vfs.stat(at) != null) vfs.delete(at)
                    vfs.rename(part, at.name)
                }
            } catch (e: Exception) {
                FiletLog.w(tag, "could not be kept in the Locker: ${e.javaClass.simpleName}")
            } finally {
                hold.close()
            }
        }
    }

    private suspend fun ensure(dir: VPath) {
        if (runCatching { vfs.stat(dir) }.getOrNull() != null) return
        dir.parent?.let { ensure(it) }
        runCatching { vfs.create(dir, isDir = true) }
    }

    companion object {
        /** Each key at [a], or inside it, with the key it has once [a] is [b]. */
        fun rekey(keys: Collection<String>, a: String, b: String): Map<String, String> =
            keys.filter { it == a || it.startsWith("$a/") }.associateWith { b + it.removePrefix(a) }

        /** Whether [from] is one of a store's own sealed files, swapped in by a rename in the Locker's bin folder. */
        fun isOwnStep(from: VPath, folder: String): Boolean =
            from.parent?.let { it.name == folder && it.parent?.name == BinPaths.DIR } == true
    }
}
