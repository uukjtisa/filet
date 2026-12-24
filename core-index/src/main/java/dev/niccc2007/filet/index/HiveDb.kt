package dev.niccc2007.filet.index

import io.requery.android.database.sqlite.SQLiteDatabase
// R3 exception, stated: SQLite opens a database by file handle and nothing else. The file is one of the
// app's own, never from a browsed location, and the handle stops here.
import java.io.File
import java.util.UUID

/**
 * What the Filets on a network know of each other's files, `filet-hive.db`.
 *
 * Two halves that never mix. **Own** is this phone's list with a number on each change, which is what others
 * ask for. **Copies** are what others told, a row for each of their files under the saved place it is on, and
 * nothing in here ever answers a question about own from a copy.
 *
 * A file of its own beside the index: a crawl, a sweep of the index or its rebuild must not touch what another
 * device said, and a copy thrown away must not cost the index anything. All of it can be had again, so a
 * broken file is deleted and started anew.
 */
class HiveDb private constructor(private val db: SQLiteDatabase) : AutoCloseable {

    /** A file as it is told, or a folder when [size] is below nought. [path] is whole for own, and inside the share for a copy. */
    data class Entry(val path: String, val size: Long, val mtime: Long, val added: Long)

    class Changes(val epoch: String, val cursor: Long, val full: Boolean, val more: Boolean, val files: List<Entry>, val gone: List<String>)

    data class Copy(val epoch: String, val cursor: Long, val complete: Boolean, val at: Long, val files: Int)

    data class Found(val place: String, val file: Entry)

    // ── own ──

    private var epoch: String = meta("epoch") ?: begin()

    private fun begin(): String {
        val e = UUID.randomUUID().toString()
        put("epoch", e)
        return e
    }

    @get:Synchronized val lastChange: Long get() = one("SELECT coalesce(max(seq), 0) FROM own")
    @get:Synchronized val ownEpoch: String get() = epoch

    /**
     * Own made to say what [now] says: what isn't in it any more is gone, what is new is new from [at].
     * Returns whether anything changed. [added] is asked of a file seen for the first time on a list that is
     * itself new, where "now" would make ten years of photos arrive at once.
     */
    @Synchronized
    fun own(now: Sequence<Entry>, at: Long): Boolean = tx {
        val first = one("SELECT count(*) FROM own") == 0L
        var seq = lastChange
        val before = seq
        db.execSQL("CREATE TEMP TABLE IF NOT EXISTS fresh (path TEXT PRIMARY KEY) WITHOUT ROWID")
        db.execSQL("DELETE FROM fresh")
        val seen = db.compileStatement("INSERT OR IGNORE INTO fresh VALUES (?)")
        val write = db.compileStatement("INSERT OR REPLACE INTO own (path, size, mtime, added, seq, gone) VALUES (?, ?, ?, ?, ?, 0)")
        for (f in now) {
            seen.bindString(1, f.path); seen.executeInsert()
            val was = db.rawQuery("SELECT size, mtime, added, gone FROM own WHERE path = ?", arrayOf(f.path)).use { c ->
                if (c.moveToFirst()) longArrayOf(c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3)) else null
            }
            if (was != null && was[3] == 0L && was[0] == f.size && was[1] == f.mtime) continue
            val added = when {
                first -> f.added
                // Changed where it is: it arrived when it arrived.
                was != null && was[3] == 0L -> was[2]
                else -> at
            }
            write.bindString(1, f.path); write.bindLong(2, f.size); write.bindLong(3, f.mtime); write.bindLong(4, added); write.bindLong(5, ++seq)
            write.executeInsert()
        }
        val left = db.rawQuery("SELECT path FROM own WHERE gone = 0 AND path NOT IN (SELECT path FROM fresh)", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        val drop = db.compileStatement("UPDATE own SET gone = 1, seq = ? WHERE path = ?")
        for (p in left) { drop.bindLong(1, ++seq); drop.bindString(2, p); drop.executeUpdateDelete() }
        db.execSQL("DELETE FROM fresh")
        // What is gone is only remembered for whoever hasn't heard. Past a point the list begins anew, in an
        // epoch of its own: dropping them quietly would leave files in a copy that are nowhere any more.
        if (one("SELECT count(*) FROM own WHERE gone = 1") > MOST_GONE) {
            db.execSQL("DELETE FROM own WHERE gone = 1")
            epoch = begin()
        }
        seq != before
    }

    /** What changed after [since] in the list [epoch], or the list from its beginning for anybody else. */
    @Synchronized
    fun changes(epoch: String?, since: Long, limit: Int): Changes {
        val full = epoch != this.epoch || since <= 0
        val from = if (full) 0 else since
        val files = ArrayList<Entry>()
        val gone = ArrayList<String>()
        var last = from
        var n = 0
        db.rawQuery("SELECT path, size, mtime, added, seq, gone FROM own WHERE seq > ? ORDER BY seq LIMIT ?", arrayOf(from.toString(), (limit + 1).toString())).use { c ->
            while (c.moveToNext()) {
                if (++n > limit) break
                last = c.getLong(4)
                if (c.getLong(5) == 1L) { if (!full) gone += c.getString(0) } else files += Entry(c.getString(0), c.getLong(1), c.getLong(2), c.getLong(3))
            }
        }
        return Changes(this.epoch, last, full, n > limit, files, gone)
    }

    @Synchronized
    fun ownNamed(words: List<String>, limit: Int): List<Entry> {
        val (sql, args) = named(words)
        return db.rawQuery("SELECT path, size, mtime, added FROM own WHERE gone = 0$sql ORDER BY added DESC LIMIT $limit", args.toTypedArray()).use { c ->
            // The words are looked for in the whole path to let SQL do it, and meant of the name.
            buildList { while (c.moveToNext()) add(Entry(c.getString(0), c.getLong(1), c.getLong(2), c.getLong(3))) }
        }.filter { f -> val name = f.path.substringAfterLast('/').lowercase(); words.all { it.lowercase() in name } }
    }

    // ── copies ──

    @Synchronized
    fun copyOf(place: String): Copy? = db.rawQuery(
        "SELECT epoch, cursor, complete, at, (SELECT count(*) FROM copy WHERE copy.place = held.place AND copy.size >= 0) FROM held WHERE place = ?", arrayOf(place),
    ).use { c -> if (c.moveToFirst()) Copy(c.getString(0), c.getLong(1), c.getLong(2) == 1L, c.getLong(3), c.getInt(4)) else null }

    @Synchronized
    fun places(): List<String> = db.rawQuery("SELECT place FROM held", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    /** A page of [place]'s list taken in, whole or not at all, with where to go on from. */
    @Synchronized
    fun take(place: String, epoch: String, cursor: Long, full: Boolean, complete: Boolean, files: List<Entry>, gone: List<String>, at: Long) = tx {
        if (full) db.execSQL("DELETE FROM copy WHERE place = ?", arrayOf<Any>(place))
        val write = db.compileStatement("INSERT OR REPLACE INTO copy (place, path, name, ext, size, mtime, added) VALUES (?, ?, ?, ?, ?, ?, ?)")
        for (f in files) {
            val name = f.path.substringAfterLast('/')
            write.bindString(1, place); write.bindString(2, f.path); write.bindString(3, name.lowercase())
            write.bindString(4, name.substringAfterLast('.', "").lowercase()); write.bindLong(5, f.size); write.bindLong(6, f.mtime)
            // A clock ahead of ours would hold a file at the top of New files for days.
            write.bindLong(7, f.added.coerceAtMost(at)); write.executeInsert()
        }
        val drop = db.compileStatement("DELETE FROM copy WHERE place = ? AND path = ?")
        for (p in gone) { drop.bindString(1, place); drop.bindString(2, p); drop.executeUpdateDelete() }
        db.execSQL("INSERT OR REPLACE INTO held (place, epoch, cursor, complete, at) VALUES (?, ?, ?, ?, ?)", arrayOf<Any>(place, epoch, cursor, if (complete) 1 else 0, at))
    }

    /** Looked, and nothing had changed. */
    @Synchronized
    fun looked(place: String, at: Long) = db.execSQL("UPDATE held SET at = ? WHERE place = ?", arrayOf<Any>(at, place))

    /** One file that turned out not to be there. */
    @Synchronized
    fun drop(place: String, path: String) = db.execSQL("DELETE FROM copy WHERE place = ? AND path = ?", arrayOf<Any>(place, path))

    @Synchronized
    fun forget(place: String) = tx {
        db.execSQL("DELETE FROM copy WHERE place = ?", arrayOf<Any>(place))
        db.execSQL("DELETE FROM held WHERE place = ?", arrayOf<Any>(place))
    }

    /** About what [place]'s copy takes on the phone. */
    @Synchronized
    fun bytesOf(place: String): Long = db.rawQuery("SELECT coalesce(sum(length(path) * 2 + length(name) + 60), 0) FROM copy WHERE place = ?", arrayOf(place)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    @Synchronized
    fun named(places: Collection<String>, words: List<String>, limit: Int): List<Found> {
        if (places.isEmpty()) return emptyList()
        val sql = words.joinToString("") { " AND name LIKE ? ESCAPE '\\'" }
        return found("place IN (${marks(places)})$sql ORDER BY added DESC LIMIT $limit", places + words.map { "%" + like(it.lowercase()) + "%" })
    }

    /**
     * The files of [places] with one of [exts] (or any, when null), newest first by [byAdded] or by their own
     * date. [before] is where the last page ended.
     */
    @Synchronized
    fun newest(places: Collection<String>, exts: Collection<String>?, byAdded: Boolean, before: Long?, limit: Int): List<Found> {
        if (places.isEmpty() || exts?.isEmpty() == true) return emptyList()
        val col = if (byAdded) "added" else "mtime"
        val kind = if (exts == null) "" else " AND ext IN (${marks(exts)})"
        val until = if (before == null) "" else " AND $col < $before"
        return found("size >= 0 AND place IN (${marks(places)})$kind$until ORDER BY $col DESC LIMIT $limit", places + exts.orEmpty())
    }

    @Synchronized
    override fun close() = db.close()

    // ── the rest ──

    private fun found(where: String, args: Collection<String>): List<Found> =
        db.rawQuery("SELECT place, path, size, mtime, added FROM copy WHERE $where", args.toTypedArray()).use { c ->
            buildList { while (c.moveToNext()) add(Found(c.getString(0), Entry(c.getString(1), c.getLong(2), c.getLong(3), c.getLong(4)))) }
        }

    private fun named(words: List<String>): Pair<String, List<String>> =
        words.joinToString("") { " AND path LIKE ? ESCAPE '\\'" } to words.map { "%" + like(it) + "%" }

    private fun like(w: String) = w.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    private fun marks(c: Collection<String>) = c.joinToString(",") { "?" }
    private fun one(sql: String): Long = db.rawQuery(sql, null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
    private fun meta(k: String): String? = db.rawQuery("SELECT v FROM meta WHERE k = ?", arrayOf(k)).use { c -> if (c.moveToFirst()) c.getString(0) else null }
    private fun put(k: String, v: String) = db.execSQL("INSERT OR REPLACE INTO meta (k, v) VALUES (?, ?)", arrayOf<Any>(k, v))

    private fun <T> tx(work: () -> T): T {
        db.beginTransaction()
        try { return work().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }

    companion object {
        const val NAME = "filet-hive.db"
        private const val MOST_GONE = 20_000

        fun open(file: File): HiveDb {
            file.parentFile?.mkdirs()
            return runCatching { start(file) }.getOrElse {
                for (s in listOf("", "-wal", "-shm")) runCatching { File(file.absolutePath + s).delete() }
                start(file)
            }
        }

        private fun start(file: File): HiveDb {
            val db = SQLiteDatabase.openOrCreateDatabase(file, null)
            runCatching { db.rawQuery("PRAGMA journal_mode=WAL", null).use { it.moveToFirst() } }
            db.execSQL("CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT)")
            db.execSQL("CREATE TABLE IF NOT EXISTS own (path TEXT PRIMARY KEY, size INTEGER NOT NULL, mtime INTEGER NOT NULL, added INTEGER NOT NULL, seq INTEGER NOT NULL, gone INTEGER NOT NULL DEFAULT 0) WITHOUT ROWID")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS own_seq ON own(seq)")
            db.execSQL("CREATE TABLE IF NOT EXISTS held (place TEXT PRIMARY KEY, epoch TEXT NOT NULL, cursor INTEGER NOT NULL, complete INTEGER NOT NULL, at INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS copy (place TEXT NOT NULL, path TEXT NOT NULL, name TEXT NOT NULL, ext TEXT NOT NULL, size INTEGER NOT NULL, mtime INTEGER NOT NULL, added INTEGER NOT NULL, PRIMARY KEY (place, path)) WITHOUT ROWID")
            db.execSQL("CREATE INDEX IF NOT EXISTS copy_added ON copy(added)")
            db.execSQL("CREATE INDEX IF NOT EXISTS copy_mtime ON copy(mtime)")
            return HiveDb(db)
        }
    }
}
