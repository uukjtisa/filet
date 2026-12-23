package dev.niccc2007.filet.storage

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Disk map's files and kept walks on the phone: `filet-diskmap.db`, in the app's own database
 * folder, never a browsed path.
 *
 * A folder's path is stored once (`dirs`) and its files point at it, since a path repeated for
 * every file it holds was most of the bytes. "Under a folder" is the folder itself or a path in
 * the range `[folder/, folder0)`, the range trick [dev.niccc2007.filet.sizes.SizeFile] uses: '0'
 * follows '/', so the range holds every path below and nothing beside it.
 *
 * Platform SQLite, like the size records. A file that will not open is set aside and a new one
 * started: the next walk fills it again, and a damaged cache must never stop Disk map opening.
 * Every answer is the same as [MemoryMapFiles]'s for the same files; that class is the reference
 * the rules are tested on.
 */
class MapDb(private val path: File) : MapHistory {

    private var db: SQLiteDatabase = open()

    private fun open(): SQLiteDatabase = try {
        create()
    } catch (e: Exception) {
        setAside()
        create()
    }

    private fun create(): SQLiteDatabase =
        SQLiteDatabase.openOrCreateDatabase(path, null).also { d ->
            d.execSQL("CREATE TABLE IF NOT EXISTS dirs (id INTEGER PRIMARY KEY, root TEXT NOT NULL, path TEXT NOT NULL UNIQUE)")
            d.execSQL("CREATE INDEX IF NOT EXISTS dirs_root ON dirs(root)")
            d.execSQL(
                "CREATE TABLE IF NOT EXISTS files (dir INTEGER NOT NULL, name TEXT NOT NULL, bytes INTEGER NOT NULL, " +
                    "mtime INTEGER NOT NULL, kind INTEGER NOT NULL, ext TEXT NOT NULL)",
            )
            d.execSQL("CREATE INDEX IF NOT EXISTS files_dir ON files(dir)")
            d.execSQL("CREATE INDEX IF NOT EXISTS files_bytes ON files(bytes)")
            d.execSQL("CREATE TABLE IF NOT EXISTS walks (id INTEGER PRIMARY KEY AUTOINCREMENT, root TEXT NOT NULL, at INTEGER NOT NULL)")
            d.execSQL(
                "CREATE TABLE IF NOT EXISTS walk_dirs (walk INTEGER NOT NULL, path TEXT NOT NULL, bytes INTEGER NOT NULL, " +
                    "PRIMARY KEY (walk, path)) WITHOUT ROWID",
            )
            d.version = SCHEMA
        }

    private fun setAside() {
        runCatching { db.close() }
        for (suffix in listOf("", "-journal", "-wal", "-shm")) {
            val f = File(path.path + suffix)
            if (f.exists()) f.renameTo(File(path.path + ".broken" + suffix))
        }
    }

    /** Runs [block], setting the file aside and starting again if the database itself fails. */
    private inline fun <T> guarded(fallback: T, block: (SQLiteDatabase) -> T): T = synchronized(this) {
        try {
            block(db)
        } catch (e: android.database.sqlite.SQLiteException) {
            setAside()
            db = create()
            onlyHeld = null
            fallback
        }
    }

    /** The set [FileQuery.only] last put in `only_paths`, by identity. */
    private var onlyHeld: Set<String>? = null

    /**
     * Puts [q]'s named files in the temporary table its WHERE clause reads, when it names any.
     * Called inside [guarded], so the table and the query that reads it share one lock.
     *
     * Decision: a table, not `IN (?, ?, …)`. A hint can name thousands of files (a phone's
     * thumbnail caches), and Android's SQLite refuses a statement with more than 999 arguments;
     * a table has no such ceiling. It is filled again only when the set is another one, so the
     * map's many reads of one applied hint cost one fill.
     */
    private fun holdOnly(d: SQLiteDatabase, q: FileQuery) {
        val only = q.only ?: return
        if (onlyHeld === only) return
        d.execSQL("CREATE TEMP TABLE IF NOT EXISTS only_paths (p TEXT PRIMARY KEY) WITHOUT ROWID")
        d.beginTransaction()
        try {
            d.execSQL("DELETE FROM only_paths")
            val row = d.compileStatement("INSERT OR IGNORE INTO only_paths (p) VALUES (?)")
            for (p in only) {
                row.bindString(1, p)
                row.executeInsert()
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        onlyHeld = only
    }

    /** The files of the drive at [root]. */
    fun files(root: String): MapFiles = Files(SizeMap.norm(root))

    private inner class Files(private val root: String) : MapFiles {
        private val pending = ArrayList<Pair<String, List<MapFile>>>()
        private var pendingRows = 0

        override fun begin() {
            synchronized(this@MapDb) { pending.clear(); pendingRows = 0 }
            guarded(Unit) { d ->
                d.beginTransaction()
                try {
                    d.execSQL("DELETE FROM files WHERE dir IN (SELECT id FROM dirs WHERE root = ?)", arrayOf(root))
                    d.execSQL("DELETE FROM dirs WHERE root = ?", arrayOf(root))
                    d.setTransactionSuccessful()
                } finally {
                    d.endTransaction()
                }
            }
        }

        override fun add(folder: String, files: List<MapFile>) {
            if (files.isEmpty()) return
            val flush = synchronized(this@MapDb) {
                pending += SizeMap.norm(folder) to files
                pendingRows += files.size
                pendingRows >= BATCH
            }
            if (flush) flush()
        }

        /** Writes what the walk handed over since the last write, in one transaction. */
        private fun flush() = guarded(Unit) { d ->
            if (pending.isEmpty()) return@guarded
            d.beginTransaction()
            try {
                val dir = d.compileStatement("INSERT OR IGNORE INTO dirs (root, path) VALUES (?, ?)")
                val idOf = d.compileStatement("SELECT id FROM dirs WHERE path = ?")
                val file = d.compileStatement("INSERT INTO files (dir, name, bytes, mtime, kind, ext) VALUES (?, ?, ?, ?, ?, ?)")
                // save the pile in one go
                for ((folder, fs) in pending) {
                    dir.bindString(1, root); dir.bindString(2, folder); dir.executeInsert()
                    idOf.bindString(1, folder)
                    val id = idOf.simpleQueryForLong()
                    for (f in fs) {
                        file.bindLong(1, id); file.bindString(2, f.name); file.bindLong(3, f.bytes)
                        file.bindLong(4, f.mtime); file.bindLong(5, f.kind.ordinal.toLong()); file.bindString(6, f.ext)
                        file.executeInsert()
                    }
                }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
                pending.clear()
                pendingRows = 0
            }
        }

        override fun remove(path: String, isDir: Boolean) {
            flush()
            val p = SizeMap.norm(path)
            guarded(Unit) { d ->
                if (isDir) {
                    val (lo, hi) = range(p)
                    val ids = "SELECT id FROM dirs WHERE root = ? AND (path = ? OR (path >= ? AND path < ?))"
                    d.execSQL("DELETE FROM files WHERE dir IN ($ids)", arrayOf(root, p, lo, hi))
                    d.execSQL("DELETE FROM dirs WHERE root = ? AND (path = ? OR (path >= ? AND path < ?))", arrayOf(root, p, lo, hi))
                } else {
                    val folder = p.substringBeforeLast('/').ifEmpty { "/" }
                    d.execSQL(
                        "DELETE FROM files WHERE name = ? AND dir IN (SELECT id FROM dirs WHERE path = ?)",
                        arrayOf(p.substringAfterLast('/'), folder),
                    )
                }
            }
        }

        /** The WHERE clause and its arguments for [q], over `files f JOIN dirs d`. */
        private fun where(q: FileQuery): Pair<String, Array<String>> {
            val u = SizeMap.norm(q.under)
            val (lo, hi) = range(u)
            val sql = StringBuilder("d.root = ? AND (d.path = ? OR (d.path >= ? AND d.path < ?))")
            val args = arrayListOf(root, u, lo, hi)
            if (q.changedBefore != null) { sql.append(" AND f.mtime > 0 AND f.mtime < ?"); args += q.changedBefore.toString() }
            if (q.atLeast > 0) { sql.append(" AND f.bytes >= ?"); args += q.atLeast.toString() }
            if (q.kinds.isNotEmpty()) sql.append(" AND f.kind IN (" + q.kinds.joinToString(",") { it.ordinal.toString() } + ")")
            if (q.ext != null) { sql.append(" AND f.ext = ?"); args += q.ext }
            // A named set (FileQuery.only) is read from the table holdOnly fills. The path is
            // joined as MapFile.path joins it, so a name matches exactly what the list showed.
            if (q.only != null) {
                sql.append(
                    " AND (CASE WHEN substr(d.path, -1) = '/' THEN d.path || f.name ELSE d.path || '/' || f.name END)" +
                        " IN (SELECT p FROM only_paths)",
                )
            }
            return sql.toString() to args.toTypedArray()
        }

        override fun files(q: FileQuery, limit: Int, offset: Int): List<MapFile> {
            flush()
            val (w, a) = where(q)
            return guarded(emptyList()) { d ->
                holdOnly(d, q)
                d.rawQuery(
                    "SELECT d.path, f.name, f.bytes, f.mtime, f.kind FROM files f JOIN dirs d ON f.dir = d.id " +
                        "WHERE $w ORDER BY f.bytes DESC, d.path, f.name LIMIT $limit OFFSET $offset",
                    a,
                ).use { c ->
                    val out = ArrayList<MapFile>(c.count)
                    while (c.moveToNext()) out += MapFile(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3), SizeKind.entries[c.getInt(4)])
                    out
                }
            }
        }

        override fun count(q: FileQuery): FileCount {
            flush()
            val (w, a) = where(q)
            return guarded(FileCount.NONE) { d ->
                holdOnly(d, q)
                d.rawQuery("SELECT COUNT(*), COALESCE(SUM(f.bytes), 0) FROM files f JOIN dirs d ON f.dir = d.id WHERE $w", a).use { c ->
                    if (c.moveToFirst()) FileCount(c.getInt(0), c.getLong(1)) else FileCount.NONE
                }
            }
        }

        override fun extensions(q: FileQuery): List<ExtTally> {
            flush()
            val (w, a) = where(q)
            return guarded(emptyList()) { d ->
                holdOnly(d, q)
                // Per extension and kind, then folded to one row per extension in the shared rule,
                // so an extension's kind is chosen exactly as the reference chooses it.
                d.rawQuery(
                    "SELECT f.ext, f.kind, COUNT(*), SUM(f.bytes) FROM files f JOIN dirs d ON f.dir = d.id WHERE $w GROUP BY f.ext, f.kind",
                    a,
                ).use { c ->
                    val out = ArrayList<ExtTally>()
                    while (c.moveToNext()) out += ExtTally(c.getString(0), SizeKind.entries[c.getInt(1)], c.getInt(2), c.getLong(3))
                    out.groupBy { it.ext }.map { (ext, ts) ->
                        val kind = ts.maxWith(compareBy<ExtTally> { it.bytes }.thenByDescending { -it.kind.ordinal }).kind
                        ExtTally(ext, kind, ts.sumOf { it.files }, ts.sumOf { it.bytes })
                    }.sortedWith(compareByDescending<ExtTally> { it.bytes }.thenBy { it.ext })
                }
            }
        }

        override fun bytesIn(q: FileQuery, children: Collection<String>): Map<String, FileCount> {
            flush()
            val (w, a) = where(q)
            return guarded(emptyMap()) { d ->
                holdOnly(d, q)
                d.rawQuery("SELECT d.path, SUM(f.bytes), COUNT(*) FROM files f JOIN dirs d ON f.dir = d.id WHERE $w GROUP BY d.path", a).use { c ->
                    val out = HashMap<String, FileCount>()
                    val wanted = children.map { SizeMap.norm(it) }.toHashSet()
                    while (c.moveToNext()) {
                        val child = FileQuery.childOf(c.getString(0), q.under) ?: continue
                        if (child.isNotEmpty() && child !in wanted) continue
                        out[child] = (out[child] ?: FileCount.NONE) + FileCount(c.getInt(2), c.getLong(1))
                    }
                    out
                }
            }
        }

        override fun sameSize(q: FileQuery, min: Long): List<List<MapFile>> {
            flush()
            val (w, a) = where(q.copy(atLeast = maxOf(q.atLeast, min)))
            return guarded(emptyList()) { d ->
                holdOnly(d, q)
                d.rawQuery(
                    "SELECT d.path, f.name, f.bytes, f.mtime, f.kind FROM files f JOIN dirs d ON f.dir = d.id " +
                        "WHERE $w AND f.bytes IN (SELECT f.bytes FROM files f JOIN dirs d ON f.dir = d.id WHERE $w GROUP BY f.bytes HAVING COUNT(*) > 1) " +
                        "ORDER BY f.bytes DESC, d.path, f.name",
                    a + a,
                ).use { c ->
                    val all = ArrayList<MapFile>()
                    while (c.moveToNext()) all += MapFile(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3), SizeKind.entries[c.getInt(4)])
                    all.groupBy { it.bytes }.values.filter { it.size > 1 }.sortedByDescending { it[0].bytes * (it.size - 1) }
                }
            }
        }
    }

    override fun save(root: String, at: Long, totals: Map<String, Long>): MapHistory.Kept {
        val r = SizeMap.norm(root)
        return guarded(MapHistory.Kept(-1, r, at)) { d ->
            d.beginTransaction()
            try {
                val id = d.compileStatement("INSERT INTO walks (root, at) VALUES (?, ?)").run {
                    bindString(1, r); bindLong(2, at); executeInsert()
                }
                val row = d.compileStatement("INSERT OR REPLACE INTO walk_dirs (walk, path, bytes) VALUES (?, ?, ?)")
                for ((p, b) in totals) {
                    row.bindLong(1, id); row.bindString(2, SizeMap.norm(p)); row.bindLong(3, b); row.executeInsert()
                }
                // The oldest past KEEP go, with their rows.
                val old = ArrayList<Long>()
                d.rawQuery("SELECT id FROM walks WHERE root = ? ORDER BY at DESC, id DESC LIMIT -1 OFFSET ${MapHistory.KEEP}", arrayOf(r)).use { c ->
                    while (c.moveToNext()) old += c.getLong(0)
                }
                for (o in old) {
                    d.execSQL("DELETE FROM walk_dirs WHERE walk = ?", arrayOf(o))
                    d.execSQL("DELETE FROM walks WHERE id = ?", arrayOf(o))
                }
                d.setTransactionSuccessful()
                MapHistory.Kept(id, r, at)
            } finally {
                d.endTransaction()
            }
        }
    }

    override fun kept(root: String): List<MapHistory.Kept> = guarded(emptyList()) { d ->
        val r = SizeMap.norm(root)
        d.rawQuery("SELECT id, at FROM walks WHERE root = ? ORDER BY at DESC, id DESC", arrayOf(r)).use { c ->
            val out = ArrayList<MapHistory.Kept>()
            while (c.moveToNext()) out += MapHistory.Kept(c.getLong(0), r, c.getLong(1))
            out
        }
    }

    override fun totals(id: Long, paths: Collection<String>): Map<String, Long> = guarded(emptyMap()) { d ->
        val out = HashMap<String, Long>()
        val q = d.compileStatement("SELECT bytes FROM walk_dirs WHERE walk = ? AND path = ?")
        for (p in paths) {
            q.bindLong(1, id); q.bindString(2, SizeMap.norm(p))
            // ask the db how big. it knows
            runCatching { q.simpleQueryForLong() }.onSuccess { out[p] = it }
        }
        out
    }

    override fun forget(root: String) {
        val r = SizeMap.norm(root)
        guarded(Unit) { d ->
            d.execSQL("DELETE FROM walk_dirs WHERE walk IN (SELECT id FROM walks WHERE root = ?)", arrayOf(r))
            d.execSQL("DELETE FROM walks WHERE root = ?", arrayOf(r))
        }
    }

    companion object {
        private const val SCHEMA = 1
        const val NAME = "filet-diskmap.db"

        /** The database in the app's own database folder. */
        fun open(context: android.content.Context): MapDb = MapDb(context.getDatabasePath(NAME).apply { parentFile?.mkdirs() })

        /** Rows the walk hands over before they are written, as one transaction. */
        private const val BATCH = 2_000

        /** The range that holds every path below [p], and nothing beside it. */
        fun range(p: String): Pair<String, String> {
            val prefix = if (p.endsWith("/")) p else "$p/"
            return prefix to prefix.dropLast(1) + '0'
        }
    }
}
