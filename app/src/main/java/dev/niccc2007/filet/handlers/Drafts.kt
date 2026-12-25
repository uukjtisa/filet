package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Unsaved text, kept so that Filet being killed in the background does not lose it.
 *
 * Bug identified here: the text editor held unsaved edits only in memory. Android ends a
 * backgrounded app whenever it wants the memory, and an edit somebody left mid-way to look
 * something up in another app was gone when they came back. Saving after every line is the
 * workaround nobody should need.
 *
 * Decision: a draft beside the file, not an autosave over it. Writing into the file behind the
 * person's back would turn "I was trying something" into a change, and Save would stop meaning
 * anything. The draft is offered when the file opens again; Restore puts it back as one step
 * Undo takes away.
 *
 * Where it is kept: [plain], Filet's private folder, which no other app can read, except for a
 * file in a Locker. That one's draft is written through the Locker into its own
 * `.filet-bin/drafts/`, so it is encrypted like the file, and every list and the index already
 * skip that folder (BinPaths). A draft of a Locker file in plain storage would be the Locker's
 * text outside the Locker. Both go through the VFS, like every other read and write.
 *
 * @param plain the private folder for every other file's drafts, as a local path.
 */
class Drafts(private val vfs: Vfs, private val plain: VPath) {

    suspend fun write(path: VPath, draft: Draft) = withContext(Dispatchers.IO) {
        val bytes = DraftPlan.encode(path, draft).toByteArray(Charsets.UTF_8)
        val target = placeOf(path)
        // no parent folder? we don't save orphans
        val folder = target.parent ?: return@withContext
        ensure(folder)
        // Written beside and swapped in, so a kill mid-write leaves the last whole draft rather
        // than half of one.
        val part = folder.child(target.name + ".part")
        vfs.openWrite(part).useWhole { it.write(bytes) }
        if (vfs.stat(target) != null) vfs.delete(target)
        vfs.rename(part, target.name)
    }

    /** The draft kept for [path], or null when there is none or it is unreadable. */
    suspend fun read(path: VPath): Draft? = withContext(Dispatchers.IO) {
        val target = placeOf(path)
        val raw = runCatching {
            if (vfs.stat(target) == null) null else vfs.openRead(target).use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull() ?: return@withContext null
        DraftPlan.decode(raw, path)
    }

    suspend fun delete(path: VPath) {
        withContext(Dispatchers.IO) {
            runCatching {
                val target = placeOf(path)
                if (vfs.stat(target) != null) vfs.delete(target)
            }
        }
    }

    /** Where [path]'s draft goes: inside its Locker for a Locker file, else in [plain]. */
    private fun placeOf(path: VPath): VPath {
        val name = DraftPlan.keyOf(path) + ".json"
        val id = if (LockerPaths.isPrivate(path)) LockerPaths.idOf(path) else null
        return if (id != null) LockerPaths.rootOf(id).child(DraftPlan.BIN).child(DraftPlan.DIR).child(name) else plain.child(name)
    }

    private suspend fun ensure(folder: VPath) {
        // folder's still there. ok good
        if (runCatching { vfs.stat(folder) }.getOrNull() != null) return
        folder.parent?.let { ensure(it) }
        runCatching { vfs.create(folder, isDir = true) }
    }
}

/** A kept draft: the text, when it was kept, and the file's size and time as it was opened. */
data class Draft(val text: String, val at: Long, val baseSize: Long, val baseModified: Long)

/** The draft's decisions, pure. */
object DraftPlan {

    /** The Locker's reserved folder (BinPaths.DIR) and the drafts' place in it. */
    const val BIN = dev.niccc2007.filet.vfs.BinPaths.DIR
    const val DIR = "drafts"

    /** How long typing has to stop before the draft is written. */
    const val SETTLE_MS = 1_500L

    /** A file name for [path]'s draft: the path's hash, so no name or folder is written out in it. */
    fun keyOf(path: VPath): String =
        MessageDigest.getInstance("SHA-256").digest(path.toString().toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }

    /** Offered when there is a draft and it is not what the file already says. */
    fun offer(draft: Draft?, fileText: String): Boolean = draft != null && draft.text != fileText

    /** The file was changed since the draft's edits began: restoring puts them over that change. */
    fun changedSince(draft: Draft, size: Long, modified: Long): Boolean =
        draft.baseSize != size || draft.baseModified != modified

    /** How many lines differ, compared line by line: the draft card's measure of what it holds. */
    fun linesDiffering(a: String, b: String): Int {
        val x = a.split('\n')
        val y = b.split('\n')
        var n = 0
        for (i in 0 until maxOf(x.size, y.size)) if (x.getOrNull(i) != y.getOrNull(i)) n++
        return n
    }

    fun encode(path: VPath, d: Draft): String = JSONObject()
        .put("path", path.toString())
        .put("text", d.text)
        .put("at", d.at)
        .put("size", d.baseSize)
        .put("modified", d.baseModified)
        .toString()

    /** Null for anything unreadable, or a draft written for another path (a hash collision). */
    fun decode(raw: String, path: VPath): Draft? = runCatching {
        val o = JSONObject(raw)
        if (o.optString("path") != path.toString()) return null
        Draft(o.getString("text"), o.optLong("at"), o.optLong("size"), o.optLong("modified"))
    }.getOrNull()
}
