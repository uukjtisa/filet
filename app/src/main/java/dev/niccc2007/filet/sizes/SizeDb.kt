package dev.niccc2007.filet.sizes

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import dev.niccc2007.filet.vfs.VPath
import java.io.File

/**
 * The kept size records on the phone: one row per folder in `filet-sizes.db`, in the app's own
 * database folder, never a browsed path. See [KeptSizeStore] for what is written when.
 *
 * Platform SQLite: nothing here needs FTS or a newer engine, so the index's bundled SQLite is not
 * pulled in. A file that will not open or read is renamed aside and a new one started - the
 * figures come back on their own from the next measure, and a damaged cache must never stop the
 * lists from opening.
 */
class SizeDb private constructor(private val path: File) : SizeFile {

    private var db: SQLiteDatabase = open()

    private fun open(): SQLiteDatabase = try {
        create()
    } catch (e: Exception) {
        setAside()
        create()
    }

    private fun create(): SQLiteDatabase =
        SQLiteDatabase.openOrCreateDatabase(path, null).also { d ->
            d.execSQL(
                "CREATE TABLE IF NOT EXISTS dir (" +
                    "path TEXT PRIMARY KEY NOT NULL, state INTEGER NOT NULL, bytes INTEGER NOT NULL, " +
                    "files INTEGER NOT NULL, folders INTEGER NOT NULL, unsized INTEGER NOT NULL, " +
                    "mtime INTEGER NOT NULL, inode INTEGER NOT NULL, listed_at INTEGER NOT NULL, " +
                    "exts BLOB, large BLOB) WITHOUT ROWID",
            )
            d.version = SCHEMA
        }

    private fun setAside() {
        // close the db like you never opened it
        runCatching { db.close() }
        for (suffix in listOf("", "-journal", "-wal", "-shm")) {
            val f = File(path.path + suffix)
            if (f.exists()) f.renameTo(File(path.path + ".broken" + suffix))
        }
    }

    @Synchronized
    override fun load(): List<SizeFile.Row> = try {
        read()
    } catch (e: Exception) {
        setAside()
        db = create()
        emptyList()
    }

    private fun read(): List<SizeFile.Row> {
        val out = ArrayList<SizeFile.Row>()
        db.rawQuery("SELECT path, state, bytes, files, folders, unsized, mtime, inode, listed_at, exts, large FROM dir", null).use { c ->
            while (c.moveToNext()) {
                // skip the rows from another universe
                val path = runCatching { VPath.parse(c.getString(0)) }.getOrNull() ?: continue
                val state = DirState.entries.getOrNull(c.getInt(1)) ?: continue
                val facts = DirFacts(
                    bytes = c.getLong(2), files = c.getInt(3), folders = c.getInt(4), unsized = c.getInt(5),
                    exts = SizeCodec.exts(c.getBlob(9)), large = SizeCodec.large(c.getBlob(10)),
                    mtime = c.getLong(6), inode = c.getLong(7),
                )
                out += SizeFile.Row(path, state, facts, c.getLong(8))
            }
        }
        return out
    }

    @Synchronized
    override fun write(rows: List<SizeFile.Row>, trees: List<VPath>) {
        try {
            db.beginTransaction()
            try {
                for (t in trees) {
                    val (from, to) = SizeFile.under(t)
                    db.delete("dir", "path = ? OR (path >= ? AND path < ?)", arrayOf(SizeFile.key(t), from, to))
                }
                for (r in rows) {
                    val v = ContentValues(11).apply {
                        put("path", SizeFile.key(r.path))
                        put("state", r.state.ordinal)
                        put("bytes", r.facts.bytes)
                        put("files", r.facts.files)
                        put("folders", r.facts.folders)
                        put("unsized", r.facts.unsized)
                        put("mtime", r.facts.mtime)
                        put("inode", r.facts.inode)
                        put("listed_at", r.listedAt)
                        put("exts", SizeCodec.exts(r.facts.exts))
                        put("large", SizeCodec.large(r.facts.large))
                    }
                    db.insertWithOnConflict("dir", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            // A write that fails loses this batch of rows, which the next measure puts back.
            // The lists keep working from memory either way.
        }
    }

    @Synchronized
    override fun clear() {
        runCatching { db.delete("dir", null, null) }
    }

    companion object {
        const val NAME = "filet-sizes.db"
        private const val SCHEMA = 1

        fun open(context: Context): SizeDb = SizeDb(context.getDatabasePath(NAME).apply { parentFile?.mkdirs() })
    }
}
