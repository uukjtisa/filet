package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.VPath
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * The size store that survives a restart: the records live in memory ([MemorySizeStore]) and
 * every folder whose record changed is written behind to a [SizeFile] in one transaction per
 * [flush], so a first read of a drive does not write a row per listing.
 *
 * On the next start every record comes back unchecked, so it is shown at once as last known and
 * checked against the folder's time before it is called settled.
 *
 * Only paths [keeps] allows are written: a Locker name must never reach a plain file, and an
 * archive's figures cost nothing to get again.
 *
 * Decision: records in memory with a write-behind row per folder, rather than SQLite as the store
 * itself. The arithmetic is then the same code in the tests and on the phone, and the database
 * does nothing but keep rows, which is the part that has no JVM test. The cost is memory: every
 * folder's record stays resident, which budget B9 measures.
 */
class KeptSizeStore(
    private val file: SizeFile,
    private val keeps: (VPath) -> Boolean,
    private val inner: MemorySizeStore = MemorySizeStore(),
) : SizeStore by inner {

    private val changed = LinkedHashSet<VPath>()
    private val gone = LinkedHashSet<VPath>()

    /** Reads every kept record back, unchecked. A file that will not read is set aside by [SizeFile]. */
    fun load() {
        for (row in file.load()) inner.restore(row.path, row.state, row.facts, row.listedAt)
    }

    override fun put(dir: VPath, facts: DirFacts, folders: Collection<String>, at: Long) = record(dir) {
        val before = inner.children(dir).toSet()
        inner.put(dir, facts, folders, at)
        val after = inner.children(dir).toSet()
        for (name in before - after) gone(dir.child(name))
        for (name in after - before) changed(dir.child(name))
    }

    override fun block(dir: VPath, at: Long) = record(dir) {
        for (name in inner.children(dir)) gone(dir.child(name))
        inner.block(dir, at)
    }

    override fun remove(dir: VPath) {
        synchronized(this) {
            inner.remove(dir)
            gone(dir)
        }
    }

    override fun move(from: VPath, to: VPath): Boolean = synchronized(this) {
        val moved = inner.move(from, to)
        if (moved && from != to) {
            gone(from)
            gone(to)
            for (p in inner.paths(to)) changed(p)
            for (p in ancestorsOf(to)) changed(p)
        }
        moved
    }

    /**
     * Writes every change since the last flush, in one transaction. Rows are read as they are now,
     * so a folder changed five times between flushes is written once.
     */
    fun flush() {
        val (rows, trees) = synchronized(this) {
            if (changed.isEmpty() && gone.isEmpty()) return
            val rows = changed.mapNotNull { p -> inner.get(p)?.let { SizeFile.Row(p, it.state, it.facts, it.listedAt) } }
            val trees = gone.toList()
            changed.clear()
            gone.clear()
            rows to trees
        }
        file.write(rows, trees)
    }

    /** Everything kept is forgotten: the store and the file. */
    fun clear() {
        synchronized(this) {
            // forget everything. start clean
            for (root in inner.tops()) inner.remove(root)
            changed.clear()
            gone.clear()
        }
        file.clear()
    }

    /** Runs [block] on [dir] and marks it, and any folder above it made on the way, changed. */
    private inline fun record(dir: VPath, block: () -> Unit) {
        synchronized(this) {
            val made = ancestorsOf(dir).filter { inner.get(it) == null }
            block()
            changed(dir)
            for (p in made) changed(p)
        }
    }

    private fun changed(p: VPath) {
        if (keeps(p)) changed += p
    }

    private fun gone(p: VPath) {
        if (keeps(p)) gone += p
    }

    private fun ancestorsOf(dir: VPath): List<VPath> = generateSequence(dir.parent) { it.parent }.toList()
}

/** Where kept records are written. On the phone, a table in the app's own database folder. */
interface SizeFile {
    fun load(): List<Row>

    /** Deletes every row at or under each of [trees], then writes [rows], in one transaction. */
    fun write(rows: List<Row>, trees: List<VPath>)

    fun clear()

    data class Row(val path: VPath, val state: DirState, val facts: DirFacts, val listedAt: Long)

    companion object {
        /** The key a row is stored under, and the range that holds every row beneath it. */
        fun key(p: VPath): String = p.toString()

        fun under(p: VPath): Pair<String, String> {
            val k = key(p)
            val prefix = if (k.endsWith("/")) k else "$k/"
            // '0' follows '/' in every collation SQLite uses for TEXT, so this is the range [prefix, prefix+1).
            return prefix to prefix.dropLast(1) + '0'
        }
    }
}

/** The extension and large-file tables of one record, as the bytes a row keeps them in. */
object SizeCodec {
    private const val VERSION = 1

    fun exts(map: Map<String, ExtTally>): ByteArray = ByteArrayOutputStream().also { b ->
        DataOutputStream(b).use { o ->
            o.writeByte(VERSION)
            o.writeInt(map.size)
            for ((ext, t) in map) {
                o.writeUTF(ext)
                o.writeLong(t.bytes)
                o.writeInt(t.count)
            }
        }
    }.toByteArray()

    fun exts(bytes: ByteArray?): Map<String, ExtTally> {
        if (bytes == null || bytes.isEmpty()) return emptyMap()
        DataInputStream(ByteArrayInputStream(bytes)).use { i ->
            require(i.readByte().toInt() == VERSION) { "unknown record version" }
            val n = i.readInt()
            require(n in 0..10_000) { "damaged record" }
            val out = LinkedHashMap<String, ExtTally>(n)
            repeat(n) { out[i.readUTF()] = ExtTally(i.readLong(), i.readInt()) }
            return out
        }
    }

    fun large(list: List<LargeFile>): ByteArray = ByteArrayOutputStream().also { b ->
        DataOutputStream(b).use { o ->
            o.writeByte(VERSION)
            o.writeInt(list.size)
            for (f in list) {
                o.writeUTF(f.name)
                o.writeLong(f.bytes)
                o.writeUTF(f.ext)
            }
        }
    }.toByteArray()

    fun large(bytes: ByteArray?): List<LargeFile> {
        if (bytes == null || bytes.isEmpty()) return emptyList()
        DataInputStream(ByteArrayInputStream(bytes)).use { i ->
            require(i.readByte().toInt() == VERSION) { "unknown record version" }
            val n = i.readInt()
            require(n in 0..1_000_000) { "damaged record" }
            return List(n) { LargeFile(i.readUTF(), i.readLong(), i.readUTF()) }
        }
    }
}
