package dev.niccc2007.filet.locker

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * What is in the Locker: every folder and file by its path inside the Locker, where each came
 * from, and the short history of what went in and came out. Pure; the vault seals it.
 *
 * ## Why the names live here and not on the disk
 *
 * A file in the Locker is a blob named by a random id in Filet's private storage. Its name, its
 * folder and where it came from exist only in this index, which is sealed under the same key as
 * the files. So the private folder, read by anything with root, is a heap of random names of
 * random sizes - nothing in it says `bank statement.pdf` or `Camera/`.
 *
 * Paths are `/`-rooted strings inside the Locker: `/`, `/Trips`, `/Trips/a.jpg`.
 *
 * ## Changes as operations
 *
 * Every change is one of four operations ([Op]), and the index notes each as it is made. The vault
 * writes those to a journal instead of writing the whole index again, so adding a file costs one
 * short record whatever the Locker holds. Bug identified here: the whole index was sealed and
 * written on every change, so moving n files in wrote about n²/2 entries - roughly 10 GB of index
 * writes for a folder of 10,000 photos, which is what made a big move into the Locker crawl.
 *
 * ## Folders and totals kept, not counted
 *
 * Each folder knows its children and the index keeps the file count and byte total as it changes,
 * so a listing and the card are a lookup. Both were a scan of every entry before.
 */
class LockerIndex {

    /**
     * One file or folder.
     *
     * @param blob the id of the sealed file on disk; empty for a folder.
     * @param origin where it was before it came in, as a full path, when it came in from outside.
     *   Only the item that was moved carries it: a file inside a folder that came in is found
     *   through the folder - see [originOf].
     */
    data class Entry(
        val path: String,
        val dir: Boolean,
        val blob: String = "",
        val size: Long = 0,
        val mtime: Long = 0,
        val added: Long = 0,
        val origin: String? = null,
    ) {
        val name: String get() = path.substringAfterLast('/')

        /**
         * Whether this is the Locker's bin or inside it (its deleted files and their `info/`
         * records alike). See [dev.niccc2007.filet.vfs.BinPaths].
         */
        val binned: Boolean get() = dev.niccc2007.filet.vfs.BinPaths.inBin(path)

        /**
         * Whether the Locker's own lists show it: a file, outside the bin. The New card, the New
         * page, the category pages and the counts all go by this, so none says more than another
         * lists.
         */
        val listed: Boolean get() = !dir && !binned
    }

    /** What the Locker's pages count: its files outside the bin, their bytes, and its folders. */
    data class Shown(val files: Int, val bytes: Long, val folders: Int)

    /** One line of the history: what, where to or from, when. */
    data class Event(val name: String, val place: String, val at: Long, val released: Boolean)

    /** One change, as the journal keeps it. Replayed in order, they rebuild the index exactly. */
    sealed class Op {
        data class Put(val e: Entry) : Op()
        data class Remove(val path: String) : Op()
        data class Move(val from: String, val to: String) : Op()
        data class Note(val e: Event) : Op()
    }

    private val entries = HashMap<String, Entry>()
    private val kids = HashMap<String, MutableSet<String>>()
    private val events = ArrayList<Event>()
    private var fileCount = 0
    private var byteTotal = 0L

    /** Changes made since the last [drain], in order. */
    private val made = ArrayList<Op>()

    init {
        entries[ROOT] = Entry(ROOT, dir = true)
        kids[ROOT] = HashSet()
    }

    fun get(path: String): Entry? = entries[norm(path)]

    /** The folder's own entries, unsorted: the list sorts. */
    fun children(path: String): List<Entry> = kids[norm(path)]?.mapNotNull { entries[it] }.orEmpty()

    /** Puts [e] in, replacing what was at its path. Its folder must already be there. */
    fun put(e: Entry) {
        val p = norm(e.path)
        // everything has a parent. except the root. poor root
        val parent = parentOf(p) ?: throw IllegalArgumentException("no parent for $p")
        require(entries[parent]?.dir == true) { "no folder at $parent" }
        val old = entries[p]
        // A folder put over a folder keeps what is in it; anything else replaces the entry alone.
        require(old == null || old.dir == e.dir || kids[p].isNullOrEmpty()) { "a folder with things in it cannot become a file" }
        place(e.copy(path = p))
        made += Op.Put(e.copy(path = p))
    }

    /**
     * Takes [path] out, and everything inside it. Returns the blobs that are no longer referred
     * to, for the vault to delete.
     */
    fun remove(path: String): List<String> {
        val p = norm(path)
        if (p == ROOT || entries[p] == null) return emptyList()
        val gone = subtree(p)
        gone.forEach { unplace(it) }
        made += Op.Remove(p)
        return gone.mapNotNull { it.blob.takeIf { b -> b.isNotEmpty() } }
    }

    /**
     * [from] and everything inside it now at [to]. No bytes move: a blob does not know its name.
     * The item keeps its origin, so a renamed file is still released to where it came from.
     */
    fun move(from: String, to: String): Entry {
        val f = norm(from)
        val t = norm(to)
        require(f != ROOT) { "the Locker itself cannot move" }
        require(entries[f] != null) { "nothing at $f" }
        require(entries[t] == null) { "already something at $t" }
        require(!t.startsWith("$f/")) { "a folder cannot go inside itself" }
        val parent = parentOf(t) ?: throw IllegalArgumentException("no parent for $t")
        require(entries[parent]?.dir == true) { "no folder at $parent" }
        // Shallowest first, so every folder is back in place before what goes inside it.
        val moving = subtree(f).sortedBy { it.path.length }
        moving.asReversed().forEach { unplace(it) }
        for (e in moving) place(e.copy(path = t + e.path.substring(f.length)))
        made += Op.Move(f, t)
        return entries.getValue(t)
    }

    /**
     * Where [path] goes back to when released: its own origin, else the nearest folder above it
     * that has one, with the rest of the path below it. Null for something made in the Locker.
     */
    fun originOf(path: String): String? {
        var p = norm(path)
        var tail = ""
        while (true) {
            val e = entries[p] ?: return null
            e.origin?.let { return it + tail }
            if (p == ROOT) return null
            tail = "/" + e.name + tail
            p = parentOf(p) ?: return null
        }
    }

    /**
     * Every file, wherever it is, the bin's included: what the sealed files on disk are checked
     * against. A list to show is [shown].
     */
    fun files(): List<Entry> = entries.values.filter { !it.dir }

    /**
     * Every file the Locker's lists show: outside its bin ([Entry.listed]).
     *
     * Bug identified here: the Locker's New card and pages read [files], and the bin is a folder
     * inside the Locker, so a file deleted in the Locker went on showing as new.
     */
    fun shown(): List<Entry> = entries.values.filter { it.listed }

    /**
     * [Shown] for the Locker's headers. Counted outside the bin, unlike [count] and [bytes], so a
     * header never says more files than its page lists; the bin's space is on the Bin page and in
     * the Disk map.
     */
    fun shownTotals(): Shown {
        var files = 0
        var bytes = 0L
        var folders = 0
        for (e in entries.values) {
            if (e.binned) continue
            if (e.dir) { if (e.path != ROOT) folders++ } else { files++; bytes += e.size }
        }
        return Shown(files, bytes, folders)
    }

    /** How many folders, wherever they are; the Locker's own top is not one of them. */
    fun folders(): Int = entries.values.count { it.dir && it.path != ROOT }

    /** How many files, kept as the index changes. */
    fun count(): Int = fileCount

    /** Their bytes together, kept as the index changes. */
    fun bytes(): Long = byteTotal

    /** The newest first, at most [HISTORY] of them. */
    fun history(): List<Event> = events.toList()

    fun note(e: Event) {
        addEvent(e)
        made += Op.Note(e)
    }

    /** The changes made since the last call, oldest first, and forgets them. */
    fun drain(): List<Op> = made.toList().also { made.clear() }

    /** Makes [op] again, as the journal replays it. Noted like any other change. */
    fun apply(op: Op) {
        when (op) {
            is Op.Put -> put(op.e)
            is Op.Remove -> remove(op.path)
            is Op.Move -> move(op.from, op.to)
            is Op.Note -> note(op.e)
        }
    }

    private fun addEvent(e: Event) {
        events.add(0, e)
        // history has a limit. be boring
        while (events.size > HISTORY) events.removeAt(events.lastIndex)
    }

    /** [p] and everything under it. */
    private fun subtree(p: String): List<Entry> {
        val out = ArrayList<Entry>()
        val todo = ArrayDeque<String>().apply { add(p) }
        while (todo.isNotEmpty()) {
            val at = todo.removeFirst()
            entries[at]?.let { out += it }
            kids[at]?.let { todo.addAll(it) }
        }
        return out
    }

    private fun place(e: Entry) {
        val old = entries.put(e.path, e)
        if (old != null && !old.dir) {
            fileCount--
            byteTotal -= old.size
        }
        if (!e.dir) {
            fileCount++
            byteTotal += e.size
        }
        if (e.dir) kids.getOrPut(e.path) { HashSet() } else kids.remove(e.path)
        parentOf(e.path)?.let { kids.getOrPut(it) { HashSet() }.add(e.path) }
    }

    private fun unplace(e: Entry) {
        entries.remove(e.path) ?: return
        if (!e.dir) {
            fileCount--
            byteTotal -= e.size
        }
        kids.remove(e.path)
        parentOf(e.path)?.let { kids[it]?.remove(e.path) }
    }

    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { o ->
            o.writeInt(VERSION)
            val list = entries.values.filter { it.path != ROOT }.sortedBy { it.path }
            o.writeInt(list.size)
            for (e in list) writeEntry(o, e)
            o.writeInt(events.size)
            for (ev in events) writeEvent(o, ev)
        }
        return bytes.toByteArray()
    }

    companion object {
        const val ROOT = "/"
        const val VERSION = 1

        /** How many lines of history are kept. */
        const val HISTORY = 200

        fun decode(bytes: ByteArray): LockerIndex {
            val index = LockerIndex()
            DataInputStream(ByteArrayInputStream(bytes)).use { i ->
                val v = i.readInt()
                require(v == VERSION) { "Locker index version $v" }
                val read = ArrayList<Entry>()
                repeat(i.readInt()) { read += readEntry(i) }
                // Shallowest first, so a folder is in place before what is in it whatever order
                // the paths sort in ("/a b" sorts before "/a/x").
                for (e in read.sortedBy { it.path.count { c -> c == '/' } }) {
                    // a file with no folder. how did you manage that
                    require(parentOf(e.path)?.let { index.entries[it]?.dir } == true) { "Locker index: no folder for ${e.path}" }
                    index.place(e)
                }
                val evs = ArrayList<Event>()
                repeat(i.readInt()) { evs += readEvent(i) }
                index.events.addAll(evs)
            }
            return index
        }

        /** The bytes of [ops], for one journal record. */
        fun encodeOps(ops: List<Op>): ByteArray {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use { o ->
                o.writeInt(ops.size)
                for (op in ops) when (op) {
                    is Op.Put -> { o.writeByte(1); writeEntry(o, op.e) }
                    is Op.Remove -> { o.writeByte(2); o.writeUTF(op.path) }
                    is Op.Move -> { o.writeByte(3); o.writeUTF(op.from); o.writeUTF(op.to) }
                    is Op.Note -> { o.writeByte(4); writeEvent(o, op.e) }
                }
            }
            return bytes.toByteArray()
        }

        fun decodeOps(bytes: ByteArray): List<Op> = DataInputStream(ByteArrayInputStream(bytes)).use { i ->
            List(i.readInt()) {
                when (val kind = i.readByte().toInt()) {
                    1 -> Op.Put(readEntry(i))
                    2 -> Op.Remove(i.readUTF())
                    3 -> Op.Move(i.readUTF(), i.readUTF())
                    4 -> Op.Note(readEvent(i))
                    else -> throw IllegalArgumentException("Locker journal: unknown change $kind")
                }
            }
        }

        private fun writeEntry(o: DataOutputStream, e: Entry) {
            o.writeUTF(e.path)
            o.writeBoolean(e.dir)
            o.writeUTF(e.blob)
            o.writeLong(e.size)
            o.writeLong(e.mtime)
            o.writeLong(e.added)
            o.writeBoolean(e.origin != null)
            if (e.origin != null) o.writeUTF(e.origin)
        }

        private fun readEntry(i: DataInputStream): Entry {
            val path = i.readUTF()
            val dir = i.readBoolean()
            val blob = i.readUTF()
            val size = i.readLong()
            val mtime = i.readLong()
            val added = i.readLong()
            val origin = if (i.readBoolean()) i.readUTF() else null
            return Entry(path, dir, blob, size, mtime, added, origin)
        }

        private fun writeEvent(o: DataOutputStream, ev: Event) {
            o.writeUTF(ev.name)
            o.writeUTF(ev.place)
            o.writeLong(ev.at)
            o.writeBoolean(ev.released)
        }

        private fun readEvent(i: DataInputStream) = Event(i.readUTF(), i.readUTF(), i.readLong(), i.readBoolean())

        fun norm(path: String): String {
            val p = if (path.startsWith("/")) path else "/$path"
            return if (p.length > 1 && p.endsWith("/")) p.dropLast(1) else p
        }

        fun parentOf(path: String): String? {
            val p = norm(path)
            if (p == ROOT) return null
            val cut = p.lastIndexOf('/')
            return if (cut <= 0) ROOT else p.substring(0, cut)
        }

        fun childOf(parent: String, name: String): String {
            val p = norm(parent)
            return if (p == ROOT) "/$name" else "$p/$name"
        }
    }
}
