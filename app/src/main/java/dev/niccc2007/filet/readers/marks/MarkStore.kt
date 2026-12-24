package dev.niccc2007.filet.readers.marks

import android.content.Context
import dev.niccc2007.filet.docs.ReadingSpots
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.locker.Lockers
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.vfs.BinPaths
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The highlights and bookmarks of every file, each kept as it is made.
 *
 * Unlike a reading place these never run out: they are something somebody wrote. A file moved or
 * renamed in Filet keeps its own ([follow]).
 *
 * Decision: a Locker file's are sealed inside its Locker, beside the drafts, and nowhere else. They hold
 * the words of a private file and what somebody thought of them. The reading place of such a file is kept
 * the same way ([spots]): it names a chapter.
 */
class MarkStore(context: Context, private val vfs: Vfs, private val lockers: Lockers, private val scope: CoroutineScope) {

    private val sp = context.getSharedPreferences("filet.marks", Context.MODE_PRIVATE)
    private val now = ConcurrentHashMap<String, MarkBook>()
    private val line = Mutex()

    suspend fun of(path: VPath): MarkBook {
        val key = path.toString()
        now[key]?.let { return it }
        val raw = if (LockerPaths.isPrivate(path)) sealed(path, MARKS) else sp.getString(key, null)
        return MarkBook.read(raw).also { now.putIfAbsent(key, it) }.let { now[key] ?: it }
    }

    fun put(path: VPath, book: MarkBook) {
        val key = path.toString()
        now[key] = book
        val text = if (book.empty) null else book.write()
        if (LockerPaths.isPrivate(path)) seal(path, MARKS, text) else sp.edit().run { if (text == null) remove(key) else putString(key, text) }.apply()
    }

    /** [from] is now [to]: its own, and for a folder everything's inside it. */
    fun follow(from: VPath, to: VPath) {
        val a = from.toString().trimEnd('/')
        val b = to.toString().trimEnd('/')
        // Our own sealed files are swapped in by a rename, which is not somebody's file moving.
        if (from.parent?.let { it.name == FOLDER && it.parent?.name == BinPaths.DIR } == true) return
        now.keys.filter { it == a || it.startsWith("$a/") }.forEach(now::remove)
        if (LockerPaths.isPrivate(from) || LockerPaths.isPrivate(to)) {
            scope.launch(Dispatchers.IO) { moveSealed(from, to) }
            return
        }
        val moved = sp.all.keys.filter { it == a || it.startsWith("$a/") }
        if (moved.isEmpty()) return
        sp.edit().apply { for (k in moved) { putString(b + k.removePrefix(a), sp.getString(k, null)); remove(k) } }.apply()
    }

    /** Across a Locker's wall, or inside one: a single file, since a sealed name says nothing of what it is for. */
    private suspend fun moveSealed(from: VPath, to: VPath) {
        val inside = LockerPaths.isPrivate(from)
        val raw = if (inside) sealed(from, MARKS) else sp.getString(from.toString(), null)
        if (raw == null) return
        put(to, MarkBook.read(raw))
        if (inside) seal(from, MARKS, null) else sp.edit().remove(from.toString()).apply()
    }

    /** The lock: what was read out of a Locker is forgotten. */
    fun forgetPrivate() { now.keys.filter { LockerPaths.isPrivate(it) }.forEach(now::remove) }

    /** Where a Locker's own files were left, for [ReadingSpots], which keeps the rest in plain settings. */
    val spots = object : ReadingSpots.Private {
        override fun read(path: String): String? = kotlinx.coroutines.runBlocking(Dispatchers.IO) { runCatching { sealed(VPath.parse(path), SPOT) }.getOrNull() }
        override fun write(path: String, text: String?) = seal(VPath.parse(path), SPOT, text)
    }

    // ── inside a Locker ──

    private fun place(path: VPath, what: String): VPath? {
        val id = LockerPaths.idOf(path) ?: return null
        val name = MessageDigest.getInstance("SHA-256").digest(path.toString().toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }
        return LockerPaths.rootOf(id).child(BinPaths.DIR).child(FOLDER).child("$name.$what.json")
    }

    private suspend fun sealed(path: VPath, what: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val at = place(path, what)
            if (at == null || vfs.stat(at) == null) null
            else JSONObject(vfs.openRead(at).use { it.readBytes().toString(Charsets.UTF_8) }).let { o -> o.optString("text").takeIf { o.optString("path") == path.toString() } }
        }.getOrNull()
    }

    private fun seal(path: VPath, what: String, text: String?) {
        val at = place(path, what) ?: return
        // Held before the write begins: leaving Filet locks the Locker right after this, and the lock then waits.
        val hold = lockers.holdFor(listOf(path)) ?: return
        scope.launch(Dispatchers.IO) {
            try {
                line.withLock {
                    if (text == null) { if (vfs.stat(at) != null) vfs.delete(at); return@withLock }
                    val folder = at.parent ?: return@withLock
                    ensure(folder)
                    val part = folder.child(at.name + ".part")
                    vfs.openWrite(part).use { it.write(JSONObject().put("path", path.toString()).put("text", text).toString().toByteArray(Charsets.UTF_8)) }
                    if (vfs.stat(at) != null) vfs.delete(at)
                    vfs.rename(part, at.name)
                }
            } catch (e: Exception) {
                FiletLog.w("marks", "could not be kept in the Locker: ${e.javaClass.simpleName}")
            } finally {
                hold.close()
            }
        }
    }

    private suspend fun ensure(folder: VPath) {
        if (runCatching { vfs.stat(folder) }.getOrNull() != null) return
        folder.parent?.let { ensure(it) }
        runCatching { vfs.create(folder, isDir = true) }
    }

    private companion object {
        const val FOLDER = "marks"
        const val MARKS = "marks"
        const val SPOT = "spot"
    }
}
