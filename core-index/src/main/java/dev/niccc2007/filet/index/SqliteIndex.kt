package dev.niccc2007.filet.index

import android.content.Context
import android.database.Cursor
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.Vfs
import dev.niccc2007.filet.vfs.types.FileTypes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The index, on bundled SQLite.
 *
 * Everything here runs on one IO dispatcher behind one mutex. SQLite would tolerate more
 * concurrency, but a crawl and a keystroke competing for the same write lock is how a search
 * box starts stuttering, and the crawl is the only writer that matters.
 */
class SqliteIndex(
    context: Context,
    private val vfs: Vfs,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /**
     * What can look inside a file.
     *
     * Empty means `pkg:` `class:` `perm:` `label:` `inzip:` and `member:` find nothing -
     * which [IndexStatus.containerFacts] reports, so the search UI can decline to offer a
     * field that cannot answer rather than returning an empty list and looking broken (R1).
     */
    private val extractors: List<FactExtractor> = emptyList(),
    /**
     * Where to keep the database, as a plain path, or null for the app's own database folder.
     *
     * A String rather than a `File` because R3 counts a storage handle in a SIGNATURE. See
     * `IndexDb.open`.
     */
    private val dbDir: String? = null,
    /**
     * Where the file memory lives ([FileMemory]), or null for none - tests and the desktop.
     *
     * Its own folder and its own file, because it is not derived: see [MemoryDb].
     */
    private val memoryDir: String? = null,
) : FileIndex {

    /** Null when there is no folder for it or it would not open; every write site checks. */
    private val memory: FileMemory? = memoryDir?.let { runCatching { MemoryDb.open(it) }.getOrNull() }

    /**
     * Filet's own working folders, which the memory never records. The parent of the memory's
     * folder is the Filet folder itself, and the index's parent is wherever the cache lives;
     * both, so a cache moved out of the Filet folder is still excluded.
     */
    private val ownRoots: List<String> = listOfNotNull(memoryDir, dbDir)
        .map { MemoryRules.parentOf(it.replace('\\', '/')) }
        .distinct()
        .map { VPath.of("local", it).toString() }

    private fun remembers(path: VPath): Boolean = memory != null && MemoryRules.records(path.toString(), ownRoots)

    // Off the caller's thread: a rename's listener runs wherever the rename did, which can be
    // the main thread, and a history write must not be the thing that janks it.
    private val memoryWrites = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "filet-memory").apply { isDaemon = true }
    }

    init {
        // No memory means nothing to record; the index itself is unaffected either way.
        val memory = memory
        if (memory != null) {
            vfs.onRelocated { from, to, isDir ->
                if (!remembers(from) && !remembers(to)) return@onRelocated
                memoryWrites.execute {
                    runCatching {
                        val at = System.currentTimeMillis()
                        when {
                            // Into Filet's own storage: as far as the user's files go, it left.
                            !remembers(to) -> memory.gone(from.toString(), at)
                            // Out of it: a file arriving.
                            !remembers(from) -> memory.seen(to.toString(), isDir, at, found = false)
                            else -> memory.moved(from.toString(), to.toString(), isDir, at, certain = true)
                        }
                    }
                }
            }
        }
    }

    override suspend fun firstSeenOf(paths: List<VPath>): Map<VPath, Long> = withContext(io) {
        val m = memory ?: return@withContext emptyMap()
        val byString = paths.filter { remembers(it) }.associateBy { it.toString() }
        if (byString.isEmpty()) return@withContext emptyMap()
        runCatching { m.firstSeen(byString.keys.toList()) }.getOrDefault(emptyMap())
            .mapNotNull { (k, v) -> byString[k]?.let { it to v } }.toMap()
    }

    override suspend fun epoch(): String? = withContext(io) { runCatching { dbh.epoch() }.getOrNull() }

    override suspend fun movedTo(last: VPath): VPath? = withContext(io) {
        val m = memory ?: return@withContext null
        if (!remembers(last)) return@withContext null
        runCatching { m.whereNow(last.toString()) }.getOrNull()?.let { runCatching { VPath.parse(it) }.getOrNull() }
    }

    override suspend fun memoryOf(path: VPath): MemoryView? = withContext(io) {
        val m = memory ?: return@withContext null
        if (!remembers(path)) return@withContext null
        val own = runCatching { m.of(path.toString()) }.getOrNull()
        val inside = runCatching { m.earliestUnder(path.toString()) }.getOrNull()
        MemoryView(own, inside)
    }

    /** Extension -> the extractors that claim it, resolved once. */
    private val extractorsByExt: Map<String, List<FactExtractor>> =
        extractors.flatMap { e -> e.extensions.map { it.lowercase() to e } }
            .groupBy({ it.first }, { it.second })

    private val dbh = IndexDb.open(context, dbDir)
    private val db get() = dbh.db
    private val lock = Mutex()

    private val _status = MutableStateFlow(
        IndexStatus(
            available = countFiles() > 0,
            files = countFiles(),
            lastRunAt = dbh.meta(META_LAST_RUN)?.toLongOrNull() ?: 0L,
            lastAttemptAt = dbh.meta(META_LAST_ATTEMPT)?.toLongOrNull() ?: 0L,
            ftsAccelerated = dbh.hasFts,
            containerFacts = extractors.isNotEmpty(),
        )
    )
    override val status: StateFlow<IndexStatus> = _status.asStateFlow()

    // ────────────────────────── retrieval ──────────────────────────

    override suspend fun candidates(req: SearchRequest, parsed: ParsedQuery): List<IndexRow> =
        withContext(io) {
            refoldIfStale()
            val free = Fuzzy.fold(parsed.free).trim()
            val where = StringBuilder()
            val args = ArrayList<Any>()

            // Scope first: it is the cheapest and most selective predicate there is.
            val scopeSql = scopeClause(req, args)
            if (scopeSql != null) where.append(scopeSql)

            // SEARCH.md §2.3 - trigram cannot accelerate a query under 3 characters, so a
            // short one takes the prefix index instead. Both feed the same reranker, and the
            // user never sees the seam.
            //
            // The free text is split into words and each word becomes its own constraint,
            // ANDed. Matching the whole string as one FTS phrase looks equivalent and is not:
            // a phrase is a literal substring, so `quarterly recon` would miss
            // `quarterly-reconciliation-2026.xlsx` - both words are there, the space is not.
            // SQL's job here is only to narrow honestly; deciding which of the survivors is
            // the best answer is the reranker's.
            var ftsJoin = ""
            val words = free.split(' ', '\t').filter { it.isNotEmpty() }
            // Counted in characters, as the trigram tokenizer counts them. Bug identified here:
            // counted in UTF-16 units, two emoji were "long", went to FTS, and found nothing.
            val longWords = words.filter { it.codePointCount(0, it.length) >= 3 }
            val shortWords = words.filter { it.codePointCount(0, it.length) < 3 }

            if (dbh.hasFts && longWords.isNotEmpty()) {
                ftsJoin = " JOIN node_fts f ON f.rowid = n.id"
                if (where.isNotEmpty()) where.append(" AND ")
                where.append("node_fts MATCH ?")
                args += longWords.joinToString(" AND ") { quoteFts(it) }
            } else {
                for (w in longWords) {
                    if (where.isNotEmpty()) where.append(" AND ")
                    where.append("n.name_fold LIKE ? ESCAPE '\\'")
                    args += "%" + Glob.literal(w) + "%"
                }
            }

            for (w in shortWords) {
                if (where.isNotEmpty()) where.append(" AND ")
                if (words.size == 1 && w.all { it.code < 0x80 }) {
                    // The whole query is one or two characters - the "just started typing"
                    // case. A prefix range uses node_pfx; LIKE '%x%' would scan the table.
                    //
                    // Latin only. Bug identified here: two Chinese or Japanese characters are a
                    // whole word, not the start of one, and took this path too, so a word in the
                    // middle of a name was never found.
                    where.append("(n.name_fold >= ? AND n.name_fold < ?)")
                    args += w
                    args += w + "￿"
                } else {
                    where.append("n.name_fold LIKE ? ESCAPE '\\'")
                    args += "%" + Glob.literal(w) + "%"
                }
            }

            for (clause in sqlPredicates(parsed.root, args)) {
                if (where.isNotEmpty()) where.append(" AND ")
                where.append(clause)
            }

            // `dup:` is not a predicate on a row, it is a predicate on a SET of rows, so it
            // runs its own pass and then narrows by id. Run last, because everything above has
            // already made the set it has to hash much smaller.
            if (hasDup(parsed.root)) {
                val ids = duplicateIds(req)
                if (ids.isEmpty()) return@withContext emptyList()
                if (where.isNotEmpty()) where.append(" AND ")
                where.append("n.id IN (").append(ids.joinToString(",")).append(")")
            }

            val sql = buildString {
                append("SELECT n.id, n.name, n.name_fold, n.is_dir, n.size, n.mtime, n.parent_id, n.vol_id, ")
                append("p.origin, IFNULL(u.opens,0), IFNULL(u.last_at,0), IFNULL(u.pinned,0), n.gen ")
                append("FROM node n")
                append(ftsJoin)
                append(" LEFT JOIN provenance p ON p.node_id = n.id")
                append(" LEFT JOIN usage u ON u.node_id = n.id")
                if (where.isNotEmpty()) append(" WHERE ").append(where)
                append(" LIMIT ").append(req.limit)
            }
            val strict = runCatching { db.rawQuery(sql, args.map { it.toString() }.toTypedArray()).map(::readRow) }
                .getOrElse { emptyList() }
            // SEARCH.md §14.4. A mistyped word retrieves nothing strictly, so the gate never meets
            // the file it would have admitted - see TypoRetrieval.
            if (hasDup(parsed.root) || !TypoRetrieval.wanted(words, strict.size)) return@withContext strict
            val seen = strict.mapTo(HashSet()) { it.id }
            val loose = typoCandidates(req, parsed, words).filter { seen.add(it.id) }
            strict + loose.take((req.limit - strict.size).coerceAtLeast(0))
        }

    /**
     * Rows that may hold one of [words] with a slip in it, for the gate to judge.
     *
     * Words under the typo floor stay exact: a slip in "pdf" is a different word, and the gate
     * gives it no budget either.
     */
    private fun typoCandidates(req: SearchRequest, parsed: ParsedQuery, words: List<String>): List<IndexRow> {
        val args = ArrayList<Any>()
        val where = ArrayList<String>()
        scopeClause(req, args)?.let { where += it }
        for (w in words.filter { it.length < TypoRetrieval.MIN_LENGTH }) {
            where += "n.name_fold LIKE ?"
            args += "%$w%"
        }
        val typoable = words.filter { it.length >= TypoRetrieval.MIN_LENGTH }
        // Bug identified in review: this was `n.id IN (SELECT rowid ... ORDER BY rank LIMIT 400)`,
        // which took the best 400 names on the whole phone BEFORE the scope applied. A typo in
        // a Folder, Subtree or Drives search found nothing whenever those 400 sat elsewhere. The
        // match is a join now, scoped in the same WHERE, and ranked after.
        val ranked = dbh.hasFts
        if (ranked) {
            val expr = TypoRetrieval.ftsExpression(typoable) ?: return emptyList()
            where += "node_fts MATCH ?"
            args += expr
        } else {
            for (w in typoable) {
                val pieces = TypoRetrieval.pieces(w)
                if (pieces.isEmpty()) continue
                where += pieces.joinToString(" OR ", "(", ")") { "n.name_fold LIKE ?" }
                for (p in pieces) args += "%$p%"
            }
        }
        where += sqlPredicates(parsed.root, args)
        val sql = buildString {
            append("SELECT n.id, n.name, n.name_fold, n.is_dir, n.size, n.mtime, n.parent_id, n.vol_id, ")
            append("p.origin, IFNULL(u.opens,0), IFNULL(u.last_at,0), IFNULL(u.pinned,0), n.gen ")
            append("FROM node n")
            if (ranked) append(" JOIN node_fts f ON f.rowid = n.id")
            append(" LEFT JOIN provenance p ON p.node_id = n.id")
            append(" LEFT JOIN usage u ON u.node_id = n.id")
            if (where.isNotEmpty()) append(" WHERE ").append(where.joinToString(" AND "))
        }
        val bound = args.map { it.toString() }.toTypedArray()
        // Ranked by bm25 where this SQLite allows it in a join, unranked where it refuses - a
        // typo found in no particular order beats none found.
        val orders = if (ranked) listOf(" ORDER BY f.rank", "") else listOf("")
        for (order in orders) {
            val rows = runCatching { db.rawQuery(sql + order + " LIMIT " + TypoRetrieval.POOL, bound).map(::readRow) }
            if (rows.isSuccess) return rows.getOrThrow()
        }
        return emptyList()
    }

    /**
     * @return a SQL fragment limiting the search to the requested scope, or null for none.
     *
     * The subtree case is a recursive CTE walking DOWN from the scope directory. Walking up
     * from every candidate instead would be 500 round trips through `parent_id`.
     */
    private fun scopeClause(req: SearchRequest, args: MutableList<Any>): String? =
        when (val reach = req.reach) {
            Reach.Folder, Reach.Subtree -> {
                val origin = req.origin ?: return null
                val id = nodeIdFor(origin) ?: return "1 = 0"
                args += id
                if (reach == Reach.Folder) {
                    "n.parent_id = ?"
                } else {
                    "n.parent_id IN (WITH RECURSIVE sub(id) AS (" +
                        "SELECT ? UNION ALL SELECT c.id FROM node c JOIN sub ON c.parent_id = sub.id WHERE c.is_dir = 1" +
                        ") SELECT id FROM sub)"
                }
            }
            // A named set of drives, which is a volume filter rather than a tree one. An empty
            // set is legal and retrieves nothing - every drive it named has been pulled or
            // deleted, and `Reach.prune` has already narrowed it to say so.
            is Reach.Drives -> {
                val ids = volumeIdsFor(reach.keys)
                if (ids.isEmpty()) "1 = 0" else "n.vol_id IN (" + ids.joinToString(",") + ")"
            }
            Reach.Everywhere -> null
        }

    /**
     * The `volume.id`s a set of reach keys names.
     *
     * A key naming no volume contributes nothing, which is the right answer for a share that
     * has never been crawled: an uncrawled drive has no rows, and inventing a clause that
     * matched everything instead would quietly widen the reach the user asked for.
     */
    private fun volumeIdsFor(keys: Set<VolumeKey>): List<Long> {
        if (keys.isEmpty()) return emptyList()
        val marks = keys.joinToString(",") { "?" }
        return runCatching {
            db.rawQuery(
                "SELECT id FROM volume WHERE uuid IN (" + marks + ")",
                keys.map { it.uuid }.toTypedArray(),
            ).map { it.getLong(0) }
        }.getOrDefault(emptyList())
    }

    /** The half of the query that SQL can answer before retrieval, so it costs nothing. */
    private fun sqlPredicates(node: Node, args: MutableList<Any>): List<String> {
        val out = ArrayList<String>()
        fun walk(n: Node, negated: Boolean) {
            when (n) {
                is Node.And -> n.parts.forEach { walk(it, negated) }
                // OR and NOT are left entirely to the post-filter: pushing half of a
                // disjunction into SQL would silently drop rows the other half wanted.
                is Node.Or -> Unit
                is Node.Not -> Unit
                is Node.Text, Node.Everything -> Unit
                is Node.Glob -> if (!negated) {
                    out += "n.name_fold LIKE ? ESCAPE '\\'"
                    args += Glob.like(n.pattern)
                }
                is Node.Field -> if (!negated) pushField(n, out, args)
            }
        }
        walk(node, false)
        return out
    }

    private fun pushField(n: Node.Field, out: MutableList<String>, args: MutableList<Any>) {
        when (n.field) {
            QField.EXT -> {
                val exts = QueryEval.valuesOf(n.value).map { it.removePrefix(".") }
                if (exts.isEmpty()) return
                out += "n.is_dir = 0 AND " + endsWithAny(exts, args)
            }
            QField.SIZE -> {
                val v = QueryEval.parseSize(n.value) ?: return
                out += "n.size ${cmpSql(n.op)} ?"
                args += v
            }
            QField.MODIFIED, QField.CREATED -> {
                val cutoff = QueryEval.parseTime(n.value, System.currentTimeMillis()) ?: return
                // `modified:<7d` means "within the last 7 days", which inverts the operator.
                out += if (n.op == Cmp.GT || n.op == Cmp.GTE) "n.mtime < ?" else "n.mtime >= ?"
                args += cutoff
            }
            // Pushed whole. Bug identified here: only `type:dir` and `type:file` reached SQL, and the
            // index's answers were never checked against the rest, so `type:image` returned the
            // first rows of the table, of every kind. A kind is now its extensions, from the
            // same table the file list draws its icons from.
            QField.TYPE -> {
                val parts = ArrayList<String>()
                for (t in QueryEval.valuesOf(n.value).map { it.lowercase() }) {
                    parts += when {
                        t in QueryEval.FOLDER_WORDS -> "n.is_dir = 1"
                        t in QueryEval.FILE_WORDS -> "n.is_dir = 0"
                        else -> {
                            val kind = QueryEval.typeKind(t)
                            val exts = kind?.let { FileTypes.extensions(it) } ?: listOf(t.removePrefix("."))
                            // Split archive parts carry no archive extension (`.001`, `.z01`, `.r00`):
                            // fetched by shape here and decided by their bytes in QueryEval.
                            val parts = if (kind == dev.niccc2007.filet.vfs.types.TypeKind.ARCHIVE) {
                                PART_SHAPES.joinToString(" OR ", " OR ") { shape ->
                                    args += shape
                                    "n.name_fold LIKE ?"
                                }
                            } else {
                                ""
                            }
                            "(n.is_dir = 0 AND (" + endsWithAny(exts, args) + parts + "))"
                        }
                    }
                }
                if (parts.isNotEmpty()) out += parts.joinToString(" OR ", "(", ")")
            }
            QField.FROM -> {
                out += "p.origin LIKE ?"
                args += "%${n.value}%"
            }
            // What is INSIDE the file. An EXISTS against `inner_fact` rather than a post-filter,
            // because the whole point of retrieve-then-rerank is that SQL hands back few rows:
            // post-filtering `pkg:` would mean fetching 500 unrelated candidates and throwing
            // 499 away.
            QField.PKG, QField.CLASS, QField.PERM, QField.LABEL,
            QField.INZIP, QField.MEMBER, QField.TAG,
            -> {
                val kind = innerKindOf(n.field) ?: return
                out += "EXISTS (SELECT 1 FROM inner_fact i WHERE i.node_id = n.id AND i.kind = ? AND i.value LIKE ?)"
                args += kind
                args += if (n.field == QField.TAG) n.value else "%${n.value}%"
            }
            // Resolved by its own pass: a duplicate is a property of a SET of rows, which no
            // per-row predicate can express.
            QField.DUP -> Unit
            QField.NAME -> {
                out += "n.name_fold LIKE ? ESCAPE '\\'"
                args += "%" + Glob.literal(Fuzzy.fold(n.value)) + "%"
            }
            else -> Unit   // the rest are post-filters over the 500
        }
    }

    /** A name ending in any of [exts], as one parenthesised `OR` of `LIKE`s. */
    /** Names shaped like a split archive's part: `.001`-`.199`, `.z01`, `.r00`. See QField.TYPE. */
    private val PART_SHAPES = listOf("%.0__", "%.1__", "%.z__", "%.r__")

    private fun endsWithAny(exts: List<String>, args: MutableList<Any>): String =
        exts.distinct().joinToString(" OR ", "(", ")") { e ->
            args += "%." + Glob.literal(Fuzzy.fold(e))
            "n.name_fold LIKE ? ESCAPE '\\'"
        }

    private fun cmpSql(op: Cmp) = when (op) {
        Cmp.LT -> "<"
        Cmp.LTE -> "<="
        Cmp.GT -> ">"
        Cmp.GTE -> ">="
        else -> "="
    }

    /** FTS5 treats a bare string as a query language; a filename fragment must be a phrase. */
    private fun hasDup(node: Node): Boolean = when (node) {
        is Node.Field -> node.field == QField.DUP
        is Node.And -> node.parts.any(::hasDup)
        is Node.Or -> node.parts.any(::hasDup)
        is Node.Not -> hasDup(node.part)
        else -> false
    }

    /** Node ids that have at least one byte-identical twin, for a `dup:` query. */
    private fun duplicateIds(req: SearchRequest): List<Long> {
        // A whole-device duplicate hunt is the only one that runs unscoped; anything
        // narrower hashes the subtree the pane is standing in.
        val scope = if (req.reach == Reach.Everywhere) null else req.origin
        val groups = kotlinx.coroutines.runBlocking { duplicates(scope) }
        val out = ArrayList<Long>()
        for (group in groups) for (path in group) nodeIdFor(path)?.let { out += it }
        return out
    }

    /** The `inner_fact.kind` a query field reads. The two names differ where the token reads
     *  better than the storage name - `inzip:` searches entries, `member:` searches members. */
    private fun innerKindOf(f: QField): String? = when (f) {
        QField.PKG -> "pkg"
        QField.CLASS -> "class"
        QField.PERM -> "perm"
        QField.LABEL -> "label"
        QField.INZIP -> "entry"
        QField.MEMBER -> "member"
        QField.TAG -> "tag"
        else -> null
    }

    private fun quoteFts(s: String): String = "\"" + s.replace("\"", "\"\"") + "\""

    private fun readRow(c: Cursor) = IndexRow(
        id = c.getLong(0),
        name = c.getString(1),
        nameFold = c.getString(2),
        isDir = c.getInt(3) != 0,
        size = c.getLong(4),
        mtime = c.getLong(5),
        parentId = if (c.isNull(6)) null else c.getLong(6),
        volumeId = c.getLong(7),
        origin = c.getString(8),
        opens = c.getInt(9),
        lastOpenAt = c.getLong(10),
        pinned = c.getInt(11) != 0,
        gen = if (c.columnCount > 12) c.getLong(12) else 0L,
    )

    // ────────────────────────── identity ──────────────────────────

    override suspend fun idFor(path: VPath): Long? = withContext(io) { nodeIdFor(path) }

    override suspend fun generationsFor(paths: List<VPath>): Map<VPath, Long> =
        withContext(io) {
            if (paths.isEmpty()) return@withContext emptyMap()
            val out = HashMap<VPath, Long>(paths.size)
            // Deliberately not one IN query: the ids have to be resolved per path anyway, and
            // resolving one is a walk up parent_id on an indexed column. Reading the gen in
            // the same step avoids building and parsing a list of a few dozen ids for nothing.
            for (p in paths) {
                val id = nodeIdFor(p) ?: continue
                runCatching {
                    db.rawQuery("SELECT gen FROM node WHERE id = ?", arrayOf(id.toString())).use { c ->
                        if (c.moveToFirst()) out[p] = c.getLong(0)
                    }
                }
            }
            out
        }

    /**
     * Walk `parent_id` up to the volume root, then rebuild the path from the volume's own
     * root path.
     *
     * The volume root node carries only its last segment as a name - it is a node, not a
     * path - so reassembling from names alone would produce `/index-test-x/Download/a.txt`
     * instead of the real location. The volume row is what supplies the rest.
     */
    override suspend fun pathFor(id: Long): VPath? = withContext(io) {
        val segs = ArrayList<String>()
        var cur: Long? = id
        var volId = -1L
        var guard = 0
        while (cur != null && guard++ < 512) {
            val row = db.rawQuery("SELECT name, parent_id, vol_id FROM node WHERE id = ?", arrayOf(cur.toString()))
                .use { c -> if (c.moveToFirst()) Triple(c.getString(0), if (c.isNull(1)) null else c.getLong(1), c.getLong(2)) else null }
                ?: return@withContext null
            volId = row.third
            if (row.second == null) break      // the volume root: its path comes from the volume row
            segs += row.first
            cur = row.second
        }
        val root = volumeRoot(volId) ?: return@withContext null
        segs.reverse()
        var p = root
        for (seg in segs) p = p.child(seg)
        p
    }

    /**
     * Resolve a path to a node id, walking from the VOLUME ROOT rather than from "/".
     *
     * The tree stored in `node` is rooted at the volume, not at the filesystem root: a volume
     * at `/storage/emulated/0` has one row whose parent is NULL, and `Download` hangs off it
     * directly. Walking every segment of the absolute path would look for `storage`,
     * `emulated`, `0` as separate rows and find nothing - which is exactly the bug that
     * silently breaks stable IDs, and with them every pinned shortcut.
     */
    private fun nodeIdFor(path: VPath): Long? {
        val vol = volumeIdFor(path) ?: return null
        val root = volumeRoot(vol) ?: return null
        var id = rootNodeId(vol) ?: return null
        if (path == root) return id

        val rootSegments = root.segments.size
        val segments = path.segments
        if (segments.size < rootSegments) return null
        for (seg in segments.drop(rootSegments)) {
            id = db.rawQuery(
                "SELECT id FROM node WHERE vol_id = ? AND parent_id = ? AND name = ?",
                arrayOf(vol.toString(), id.toString(), seg),
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else null } ?: return null
        }
        return id
    }

    private fun rootNodeId(volId: Long): Long? =
        db.rawQuery(
            "SELECT id FROM node WHERE vol_id = ? AND parent_id IS NULL LIMIT 1",
            arrayOf(volId.toString()),
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

    // Every volume, matched in Kotlin by `VolumeOwner` rather than by a LIKE in SQL: the table
    // holds a handful of rows, and the match is the part that was wrong. See VolumeOwner.
    private fun volumeIdFor(path: VPath): Long? =
        db.rawQuery("SELECT id, root FROM volume", null).use { c ->
            val rows = ArrayList<Pair<Long, String>>()
            while (c.moveToNext()) rows += c.getLong(0) to c.getString(1)
            VolumeOwner.of(rows, path.toString())
        }

    private fun volumeRoot(volId: Long): VPath? =
        db.rawQuery("SELECT root FROM volume WHERE id = ?", arrayOf(volId.toString()))
            .use { c -> if (c.moveToFirst()) runCatching { VPath.parse(c.getString(0)) }.getOrNull() else null }

    private fun allVolumes(): List<Pair<Long, String>> =
        db.rawQuery("SELECT id, root FROM volume", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0) to c.getString(1)) }
        }

    /** The generation [volId] was last walked completely at, or 0. See CrawlScope.completeGen. */
    private fun completeGenOf(volId: Long): Long {
        val uuid = db.rawQuery("SELECT uuid FROM volume WHERE id = ?", arrayOf(volId.toString()))
            .use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: return 0L
        return CrawlScope.completeGen(
            stored = dbh.meta(META_COMPLETE + uuid),
            metaGen = dbh.meta(META_GEN)?.toLongOrNull() ?: 0L,
            rootGen = rootNodeId(volId)?.let(::knownDirGen),
            lastRunAt = dbh.meta(META_LAST_RUN)?.toLongOrNull() ?: 0L,
        )
    }

    override suspend fun completeVolumes(): Set<String> = withContext(io) {
        runCatching {
            allVolumes().filter { (id, _) -> completeGenOf(id) > 0L }.map { it.second }.toSet()
        }.getOrDefault(emptySet())
    }

    /**
     * The unwalked half of an interrupted pass over [root]: its generation and its directories,
     * or null when there is none to continue.
     *
     * Every entry's node has to still exist. A share forgotten and added back between the two
     * halves has lost the rows the entries point at, and continuing would hang new rows off ids
     * that are gone - so one missing node discards the whole frontier and the pass starts clean.
     */
    private fun loadFrontier(root: VPath): Pair<Long, List<Pending>>? {
        val owner = root.toString()
        var gen: Long? = null
        val out = ArrayList<Pending>()
        db.rawQuery(
            "SELECT gen, ord, node_id, path FROM crawl_queue WHERE scheme = ? ORDER BY gen DESC, ord",
            arrayOf(root.scheme),
        ).use { c ->
            while (c.moveToNext()) {
                val path = c.getString(3)
                if (!VolumeOwner.owns(owner, path)) continue
                val g = c.getLong(0)
                if (gen == null) gen = g else if (g != gen) break
                val p = runCatching { VPath.parse(path) }.getOrNull() ?: return null
                out += Pending(c.getLong(1), c.getLong(2), p)
            }
        }
        val g = gen ?: return null
        val alive = out.all { p ->
            db.rawQuery("SELECT 1 FROM node WHERE id = ?", arrayOf(p.nodeId.toString())).use { it.moveToFirst() }
        }
        return if (alive) g to out else null
    }

    private fun saveFrontier(root: VPath, gen: Long, queue: Collection<Pending>) {
        clearFrontier(root)
        if (queue.isEmpty()) return
        // Ordinals are per generation and shared by every share's frontier under it, so this one
        // starts after whatever is already there.
        val base = db.rawQuery("SELECT IFNULL(MAX(ord), -1) + 1 FROM crawl_queue WHERE gen = ?", arrayOf(gen.toString()))
            .use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        db.beginTransaction()
        try {
            var i = 0L
            for (p in queue) {
                db.execSQL(
                    "INSERT INTO crawl_queue(gen, ord, node_id, scheme, path) VALUES(?,?,?,?,?)",
                    arrayOf<Any>(gen, base + i++, p.nodeId, root.scheme, p.path.toString()),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun clearFrontier(root: VPath) {
        val owner = root.toString()
        val keys = db.rawQuery("SELECT gen, ord, path FROM crawl_queue WHERE scheme = ?", arrayOf(root.scheme)).use { c ->
            buildList { while (c.moveToNext()) if (VolumeOwner.owns(owner, c.getString(2))) add(c.getLong(0) to c.getLong(1)) }
        }
        for ((g, o) in keys) db.execSQL("DELETE FROM crawl_queue WHERE gen = ? AND ord = ?", arrayOf<Any>(g, o))
    }

    private fun ensureVolume(root: VPath): Long {
        val uuid = root.toString()
        db.rawQuery("SELECT id FROM volume WHERE uuid = ?", arrayOf(uuid)).use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        db.execSQL(
            "INSERT INTO volume(kind, uuid, label, root, mounted) VALUES(?,?,?,?,1)",
            arrayOf<Any>(root.scheme, uuid, root.name.ifEmpty { root.scheme }, uuid),
        )
        return db.rawQuery("SELECT id FROM volume WHERE uuid = ?", arrayOf(uuid))
            .use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }
    }

    // ────────────────────────── frecency and provenance ──────────────────────────

    override suspend fun recordOpen(path: VPath) = withContext(io) {
        val id = nodeIdFor(path) ?: return@withContext
        db.execSQL(
            "INSERT INTO usage(node_id, opens, last_at) VALUES(?,1,?) " +
                "ON CONFLICT(node_id) DO UPDATE SET opens = opens + 1, last_at = excluded.last_at",
            arrayOf<Any>(id, System.currentTimeMillis()),
        )
    }

    override suspend fun setPinned(path: VPath, pinned: Boolean) = withContext(io) {
        val id = nodeIdFor(path) ?: return@withContext
        db.execSQL(
            "INSERT INTO usage(node_id, pinned) VALUES(?,?) " +
                "ON CONFLICT(node_id) DO UPDATE SET pinned = excluded.pinned",
            arrayOf<Any>(id, if (pinned) 1 else 0),
        )
    }

    override suspend fun putProvenance(path: VPath, record: Provenance) = withContext(io) {
        // Index the file first if it is not known: a biography with nothing to attach to is
        // lost, and the writer is usually telling us about a file that just appeared.
        val id = nodeIdFor(path) ?: indexSingle(path) ?: return@withContext
        db.execSQL(
            "INSERT OR REPLACE INTO provenance(node_id, source_app, origin, page_title, uploader, fmt, at, extra) " +
                "VALUES(?,?,?,?,?,?,?,?)",
            arrayOf(
                id, record.sourceApp, record.origin, record.pageTitle,
                record.uploader, record.format, record.at, record.extra,
            ),
        )
    }

    override suspend fun provenanceOf(path: VPath): Provenance? = withContext(io) {
        val id = nodeIdFor(path) ?: return@withContext null
        db.rawQuery(
            "SELECT source_app, origin, page_title, uploader, fmt, at, extra FROM provenance WHERE node_id = ?",
            arrayOf(id.toString()),
        ).use { c ->
            if (!c.moveToFirst()) null
            else Provenance(
                sourceApp = c.getString(0) ?: "",
                origin = c.getString(1),
                pageTitle = c.getString(2),
                uploader = c.getString(3),
                format = c.getString(4),
                at = c.getLong(5),
                extra = c.getString(6),
            )
        }
    }

    override suspend fun byOrigin(fragment: String, limit: Int): List<IndexRow> = withContext(io) {
        db.rawQuery(
            "SELECT n.id, n.name, n.name_fold, n.is_dir, n.size, n.mtime, n.parent_id, n.vol_id, " +
                "p.origin, IFNULL(u.opens,0), IFNULL(u.last_at,0), IFNULL(u.pinned,0), n.gen " +
                "FROM provenance p JOIN node n ON n.id = p.node_id " +
                "LEFT JOIN usage u ON u.node_id = n.id " +
                "WHERE p.origin LIKE ? LIMIT ?",
            arrayOf("%$fragment%", limit.toString()),
        ).map(::readRow)
    }

    override suspend fun putInner(path: VPath, kind: String, values: List<String>) = withContext(io) {
        val id = nodeIdFor(path) ?: indexSingle(path) ?: return@withContext
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM inner_fact WHERE node_id = ? AND kind = ?", arrayOf<Any>(id, kind))
            for (v in values) {
                db.execSQL("INSERT INTO inner_fact(node_id, kind, value) VALUES(?,?,?)", arrayOf<Any>(id, kind, v))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override suspend fun innerOf(id: Long, kind: String): List<String> = withContext(io) {
        db.rawQuery(
            "SELECT value FROM inner_fact WHERE node_id = ? AND kind = ?",
            arrayOf(id.toString(), kind),
        ).map { it.getString(0) }
    }

    // ────────────────────────── crawl ──────────────────────────

    /**
     * The detour a search has asked for, if any.
     *
     * Volatile and plain rather than a flow: it is written from the UI thread and read once
     * per directory by the crawl coroutine, and a flow would add a collector to a loop whose
     * whole job is to not allocate.
     */
    @Volatile
    private var detour: Detour? = null

    override fun steerCrawl(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            detour = null
            _status.update { it.copy(steeredFor = null) }
            return
        }
        // Only while something is actually running. Steering a crawl that is not happening
        // would put a notice on screen promising work nobody is doing.
        if (!_status.value.running) return
        detour = Detour(trimmed, System.currentTimeMillis())
        _status.update { it.copy(steeredFor = trimmed) }
    }

    /** The detour, or null once it has run out of time. Clears the notice as it expires. */
    private fun liveDetour(now: Long): Detour? {
        val d = detour ?: return null
        if (!d.expired(now)) return d
        detour = null
        _status.update { it.copy(steeredFor = null) }
        return null
    }

    override suspend fun crawl(
        roots: List<VPath>,
        budgetMs: Long,
        onProgress: (Long, VPath?) -> Unit,
    ): CrawlResult =
        lock.withLock {
            withContext(io) {
                refoldIfStale()
                val started = System.currentTimeMillis()
                // A zero or negative budget means "no deadline" - see FileIndex.crawl. Adding
                // it blindly would also overflow on Long.MAX_VALUE and produce a deadline in
                // the past, which is the opposite of what the caller asked for.
                val deadline = if (budgetMs <= 0) Long.MAX_VALUE else started + budgetMs
                val metaGen = dbh.meta(META_GEN)?.toLongOrNull() ?: 0L
                // The drives the VFS actually has. A root that is neither one of these nor inside
                // a volume the index holds has nothing to attach to - a folder on a card no pass
                // has reached yet - and registering it as a volume is the defect CrawlScope is
                // for. Null when the VFS cannot say: nothing is dropped as a stray then, and a
                // root no volume holds is refused rather than guessed at.
                val drives = runCatching { vfs.roots().map { it.path.toString() }.toSet() }.getOrNull()
                // The folder volumes an earlier build registered, dropped before anything is
                // classified against them - see CrawlScope.strays. Judged against the VFS's own
                // drives, so a real mount inside another is never mistaken for one.
                val volumesBefore = allVolumes()
                if (drives != null && roots.any { it.scheme == "local" && it.toString() in drives }) {
                    for (id in CrawlScope.strays(volumesBefore, drives + roots.map { it.toString() })) {
                        runCatching {
                            db.execSQL("DELETE FROM node WHERE vol_id = ?", arrayOf<Any>(id))
                            db.execSQL("DELETE FROM volume WHERE id = ?", arrayOf<Any>(id))
                        }
                    }
                }
                val volumes = allVolumes()
                // One share on its own is the pass that keeps a frontier, so an interrupted walk
                // of a NAS resumes where it stopped instead of at the root. SEARCH.md §14.7.
                val share = roots.singleOrNull()?.takeIf {
                    it.scheme in VolumeKey.REMOTE_SCHEMES && CrawlScope.subtreeOf(volumes, it.toString()) == null
                }
                val frontier = share?.let { loadFrontier(it) }
                // A fresh stamp for every pass, from a counter that only goes up. See [nextStamp]
                // for what reusing one number across folder passes cost.
                val fresh = nextStamp()
                val gen = if (share == null) fresh else CrawlScope.resumeGen(
                    storedGen = frontier?.first,
                    storedRows = frontier?.second?.size ?: 0,
                    volumeCompleteGen = completeGenOf(ensureVolume(share)),
                    fresh = fresh,
                )
                val resumed = frontier != null && frontier.second.isNotEmpty() && gen == frontier.first
                // Read BEFORE anything is touched. This is the number that makes a running
                // update legible: "checked 12,430 of 31,206" instead of a bare 12,430 that
                // reads as an index which just started from nothing.
                val filesBefore = countFiles()
                // Rows inserted by THIS pass have ids above this one: SQLite hands out
                // max(rowid) + 1, and nothing is deleted until the pass has finished.
                //
                // A resumed share pass uses the boundary its first half started from, or every
                // row that half inserted is "not fresh" and a move it found is recorded as a
                // deletion and a new file.
                val maxIdBefore = (if (resumed) dbh.meta(META_FRONTIER_MAXID + share.toString())?.toLongOrNull() else null)
                    ?: db.rawQuery("SELECT IFNULL(MAX(id), 0) FROM node", null)
                        .use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                _status.update {
                    it.copy(
                        running = true, phase = "scanning", scanned = 0, knownAtStart = filesBefore,
                        // Bug identified here, which presented as the index showing nothing while
                        // it updates: `available` gates whether the index is allowed to answer a
                        // search at all, and it was only ever written at init and in this
                        // crawl's `finally`. So a pass that began before the first count had
                        // found anything left it false for the whole pass - and
                        // IndexSearchSource declines outright when it is false, so every row
                        // already written on a previous pass was withheld for the duration.
                        //
                        // What is held is knowable right here: filesBefore was just counted.
                        // An entry written on an earlier pass is a fact until something
                        // disproves it, and refusing to serve it because a newer pass has not
                        // reached that folder yet is choosing to know less than is known.
                        available = filesBefore > 0,
                        files = if (it.files == 0L) filesBefore else it.files,
                        writingGen = gen,
                        lastAttemptAt = started,
                    )
                }
                // Recorded before the work, not after, so a pass that is killed still counts
                // as an attempt. Recording it at the end is the same as not recording it at
                // all for the case that matters - the pass that never reaches the end.
                dbh.putMeta(META_LAST_ATTEMPT, started.toString())

                var visited = 0
                var seen = 0L
                var changed = 0
                var complete = true
                var moved = 0
                var factsWritten = 0
                var removed = 0
                var wroteLastRun = false
                // What this pass walked, split by what it may conclude about it. See CrawlScope.
                val volumeIds = ArrayList<Long>()
                val volumeRoots = ArrayList<VPath>()
                val subtreeIds = ArrayList<Long>()
                // The share's queue, kept reachable from the finally below so an interrupted
                // pass can write it out as the frontier.
                var shareQueue: ArrayDeque<Pending>? = null
                // The directory taken off the queue and not yet finished. Something throwing in
                // the middle of it would otherwise leave it on neither the queue nor the index,
                // and the resumed pass would sweep everything under it as gone.
                var inFlight: Pending? = null
                var swept = false

                try {
                    seedMemory()
                    for (root in roots) {
                        // A folder is walked as a folder of the volume holding it. Registering
                        // it as a volume of its own is what let a folder pass sweep the index.
                        val owner = CrawlScope.subtreeOf(volumes, root.toString())
                        if (owner == null && (drives == null || root.toString() !in drives)) continue
                        val volId = owner ?: ensureVolume(root)
                        val volRoot = if (owner == null) root else (volumeRoot(volId) ?: root)
                        val remote = root.scheme in VolumeKey.REMOTE_SCHEMES
                        // Read before the root row is touched: the fallback for a database older
                        // than the per-volume key reads the root's generation.
                        val volComplete = completeGenOf(volId)
                        // Until a complete pass has been through this volume since the memory
                        // began, every first look is "it was already here", not an arrival.
                        // Keyed by the VOLUME, so a file arriving in a watched folder is an
                        // arrival once the volume has a baseline.
                        val foundHere = memory?.baselined(volRoot.toString()) != true
                        val rootId = if (owner == null) {
                            upsertNode(volId, null, root.name.ifEmpty { root.scheme }, true, -1, 0, gen)
                        } else {
                            nodeIdFor(root) ?: indexSingle(root) ?: continue
                        }
                        if (owner == null) {
                            volumeIds += volId
                            volumeRoots += root
                        } else {
                            subtreeIds += rootId
                        }
                        // Pending entries carry the order they were discovered in, so a
                        // detour is a sort and undoing one is a sort back - see CrawlPriority.
                        var discovered = 0L
                        val queue = ArrayDeque<Pending>()
                        if (resumed && root == share) {
                            queue.addAll(frontier!!.second)
                            discovered = (queue.maxOfOrNull { it.order } ?: 0L) + 1
                        } else {
                            queue.addLast(Pending(discovered++, rootId, root))
                        }
                        if (root == share) shareQueue = queue
                        var failures = 0
                        var steeredFor: String? = null
                        while (queue.isNotEmpty()) {
                            currentCoroutineContext().ensureActive()
                            val now = System.currentTimeMillis()
                            if (now > deadline) { complete = false; break }

                            val want = liveDetour(now)?.query
                            if (want != steeredFor) {
                                // Once per change of query, not once per directory: sorting a
                                // queue of tens of thousands on every step would cost more
                                // than the crawl it is trying to help.
                                val reordered = steer(queue.toList(), want.orEmpty())
                                queue.clear()
                                queue.addAll(reordered)
                                steeredFor = want
                            }

                            val pending = queue.removeFirst()
                            inFlight = pending
                            val parentId = pending.nodeId
                            val dir = pending.path
                            visited++

                            // Directory-mtime validation, SEARCH.md §4.2.
                            //
                            // The rule here was "never skip", and the reasoning for it was
                            // sound: a crawl can be stopped by the user, a flat battery or an
                            // error at any point, and a folder the stopped pass never reached
                            // also has an unchanged modification time. Skipping on mtime alone
                            // would mean the next pass skipped it too, and those files would
                            // stay unindexed until something happened to touch the folder.
                            //
                            // What that reasoning missed is that the two cases ARE
                            // distinguishable. A directory stamped with the generation of the
                            // last pass that ran to completion was definitely walked by a pass
                            // that finished; one that was never reached carries an older
                            // generation, or has no row at all.
                            //
                            // So a skip needs both: the modification time has not moved AND a
                            // completed pass has been in there. If no pass has ever completed
                            // this volume, volComplete is 0, nothing qualifies, and this behaves
                            // exactly as it did before.
                            //
                            // This is the half of "the indexing never stops" that makes an
                            // update finish at all: without it every pass re-lists every folder
                            // on the device, which on a large tree cannot be done inside any
                            // budget worth giving a background job.
                            val dirMtime = runCatching { vfs.stat(dir)?.mtime ?: 0L }.getOrDefault(0L)
                            val known = knownDirMtime(parentId)
                            val unchanged = dirUnchanged(known, dirMtime)
                            if (unchanged && volComplete > 0L && knownDirGen(parentId) == volComplete) {
                                // Carried forward, so the sweep at the end does not delete a
                                // subtree for the crime of not having changed.
                                runCatching { keepSubtree(parentId, gen) }
                                inFlight = null
                                if (visited % 40 == 0) onProgress(seen, dir)
                                continue
                            }

                            // Bug identified here: a folder that could not be listed was skipped
                            // without being stamped, so the sweep at the end deleted everything
                            // under it - an unreadable folder was treated as an empty one. On a
                            // share that meant a dropped connection mid-pass wiped every folder
                            // not yet reached.
                            val children = runCatching { vfs.list(dir) }.getOrNull()?.let(CrawlScope::indexable)
                            if (children == null) {
                                failures++
                                when (CrawlScope.onUnreadable(remote, isRoot = parentId == rootId, consecutiveFailures = failures)) {
                                    CrawlScope.Unreadable.CARRY -> {
                                        runCatching { keepSubtree(parentId, gen) }
                                        inFlight = null
                                        continue
                                    }
                                    CrawlScope.Unreadable.STOP -> {
                                        // Back on the frontier, so the resumed pass starts here.
                                        queue.addFirst(pending)
                                        inFlight = null
                                        complete = false
                                        break
                                    }
                                }
                            }
                            failures = 0

                            db.beginTransaction()
                            val toExtract = ArrayList<Pair<Long, dev.niccc2007.filet.vfs.VNode>>()
                            try { inMemoryBatch {
                                if (!unchanged) changed++
                                for (child in children) {
                                    seen++
                                    val before = if (extractorsByExt.isEmpty()) null else knownStamp(volId, parentId, child.name)
                                    val id = upsertNode(
                                        volId, parentId, child.name, child.isDir,
                                        child.size, child.mtime, gen,
                                        hidden = child.hidden,
                                        inode = child.inode,
                                        memo = child.path,
                                        found = foundHere,
                                    )
                                    if (child.isDir) queue.addLast(Pending(discovered++, id, child.path))
                                    // Look inside only when the file is new or has actually
                                    // changed. Re-parsing every APK on every crawl would turn a
                                    // cheap metadata pass into a minutes-long one.
                                    else if (!child.isDir && extractorsByExt.containsKey(child.extension) &&
                                        before != (child.size to child.mtime)
                                    ) toExtract += id to child
                                }
                                db.execSQL(
                                    "UPDATE node SET dir_mtime = ?, gen = ? WHERE id = ?",
                                    arrayOf<Any>(dirMtime, gen, parentId),
                                )
                                } // inMemoryBatch
                                db.setTransactionSuccessful()
                            } finally {
                                db.endTransaction()
                            }

                            // Outside the transaction: opening an archive is slow, and holding a
                            // write lock across it would stall every read in the app.
                            for ((n, pair) in toExtract.withIndex()) {
                                val (id, child) = pair
                                currentCoroutineContext().ensureActive()
                                if (System.currentTimeMillis() > deadline) {
                                    // Bug identified here: the rows were already written with the
                                    // file's real size and time, so the next pass saw nothing
                                    // changed and never looked inside them. A zero time is the
                                    // one stamp no file has, so the next pass reads them again.
                                    for ((rest, _) in toExtract.drop(n)) {
                                        runCatching { db.execSQL("UPDATE node SET mtime = 0 WHERE id = ?", arrayOf<Any>(rest)) }
                                    }
                                    complete = false
                                    break
                                }
                                for (extractor in extractorsByExt[child.extension].orEmpty()) {
                                    val facts = runCatching { extractor.facts(child) }.getOrNull() ?: continue
                                    for ((kind, values) in facts) writeInner(id, kind, values)
                                    factsWritten++
                                }
                            }
                            inFlight = null
                            if (!complete) break
                            if (visited % 40 == 0) {
                                _status.update {
                                    it.copy(
                                        scanned = seen, reading = dir.path,
                                        // A first-ever crawl starts with nothing and becomes
                                        // able to answer the moment it has written anything.
                                        // Waiting until the pass ends to say so means the
                                        // first crawl - the longest one there is - serves
                                        // nothing at all while it runs.
                                        available = it.available || seen > 0,
                                    )
                                }
                                onProgress(seen, dir)
                            }
                        }
                        if (!complete) break
                    }

                    // Generation sweep, SEARCH.md §4.4. Only after a COMPLETE pass: sweeping
                    // after a truncated one would delete everything the crawl never reached.
                    //
                    // Scoped to what this pass walked - see CrawlScope. It was every row in the
                    // database, so a folder pass deleted every drive it was not standing in, and
                    // a pass over the phone deleted every share's rows.
                    if (complete) {
                        val scope = CrawlScope.sweepSql(volumeIds, subtreeIds)
                        if (scope != null) {
                            // Moves first, THEN the sweep. The other order destroys the very rows
                            // a move needs to carry forward.
                            moved = relinkMoves(gen, maxIdBefore, scope)
                            rememberGone(gen, scope)
                            // Counted, not just executed: "4 gone" is only honest if something
                            // actually counted them.
                            removed = db.compileStatement("DELETE FROM node WHERE gen < ? AND $scope")
                                .use { st -> st.bindLong(1, gen); st.executeUpdateDelete() }
                        }
                        // Only a pass over whole volumes says anything about them. A folder pass
                        // finishing is a fact about the folder.
                        if (volumeRoots.isNotEmpty()) {
                            dbh.putMeta(META_GEN, maxOf(metaGen, gen).toString())
                            for (r in volumeRoots) dbh.putMeta(META_COMPLETE + r.toString(), gen.toString())
                            if (share != null) clearFrontier(share)
                            // "Last indexed" is the phone's. A share finishing does not make the
                            // phone's index any fresher.
                            if (volumeRoots.any { it.scheme !in VolumeKey.REMOTE_SCHEMES }) {
                                dbh.putMeta(META_LAST_RUN, System.currentTimeMillis().toString())
                                wroteLastRun = true
                            }
                            memory?.let { m ->
                                val now = System.currentTimeMillis()
                                for (r in volumeRoots) runCatching { m.markBaselined(r.toString(), now) }
                            }
                        }
                        swept = true
                    }
                } finally {
                    // Whatever stopped the pass - the budget, a share going quiet, or a cancel -
                    // the share's unwalked half is written down, so the next pass continues it.
                    val q = shareQueue
                    if (share != null && q != null && !swept) {
                        inFlight?.let { q.addFirst(it) }
                        runCatching {
                            saveFrontier(share, gen, q)
                            dbh.putMeta(META_FRONTIER_MAXID + share.toString(), maxIdBefore.toString())
                        }
                    }
                    // The detour cannot outlive the crawl it was steering.
                    detour = null
                    val files = countFiles()
                    _status.update {
                        it.copy(
                            running = false, phase = "", scanned = seen, steeredFor = null,
                            files = files, available = files > 0,
                            // Between passes the surviving rows all carry the generation that
                            // completed, so nothing is left labelled as still being checked.
                            writingGen = if (complete) gen else it.writingGen,
                            lastRunAt = if (wroteLastRun) System.currentTimeMillis() else it.lastRunAt,
                            lastAttemptAt = started,
                        )
                    }
                }

                // Added is derived rather than counted at the insert site, because an upsert
                // cannot tell "new file" from "file I already had" without an extra read per
                // row. The arithmetic is exact: whatever the index holds now, minus what
                // survived from before.
                val filesAfter = countFiles()
                val survived = (filesBefore - removed).coerceAtLeast(0L)
                val added = (filesAfter - survived).coerceAtLeast(0L).toInt()

                CrawlResult(
                    visited, seen.toInt(), changed, complete,
                    System.currentTimeMillis() - started, moved, factsWritten,
                    removedFiles = removed, addedFiles = added,
                )
            }
        }

    /**
     * Carry a moved file's identity across a crawl, instead of letting the sweep destroy it.
     *
     * A move is indistinguishable from "deleted over here, created over there" unless
     * something ties the two rows together. Without that tie the generation sweep deletes the
     * old row, its id stops resolving, and every pinned shortcut, provenance record and open
     * count attached to that file dies with it - which is precisely the failure the shortcut
     * rule exists to prevent:
     *
     * > A shortcut never stores a path. It stores a Filet file ID, and Filet resolves ID to
     * > the current path at launch (layer L5).
     *
     * The tie is the **inode**, which a rename inside a filesystem preserves. Where the
     * backend has no such number - archives, SMB, WebDAV - the fallback is an exact
     * `(name, size, mtime)` signature, which a move also preserves.
     *
     * Three rules keep this from doing harm:
     *
     * 1. **Identity moves to the new place; it is never replaced.** The OLD row's id is kept
     *    and repointed. Keeping the new row instead would change the id, which is the one
     *    thing that must not happen.
     * 2. **Only one-to-one matches are relinked.** Two identical files and one deletion is
     *    ambiguous, and guessing would bind a shortcut to the wrong file. Ambiguity is left
     *    to the sweep, so the shortcut dies honestly instead of lying.
     * 3. **Files only.** A moved directory's own row is not carried over: its children are
     *    already re-parented under a fresh row, and re-pointing the old directory at that
     *    same parent collides on `node_uq(vol_id, parent_id, name)`. The files inside still
     *    keep their ids, because each is matched on its own inode wherever it ends up - so a
     *    shortcut to a file survives its whole folder being moved.
     *
     * @return how many files were carried forward.
     */
    private fun relinkMoves(gen: Long, maxIdBefore: Long, scope: String): Int {
        // Rows the sweep is about to delete. Normally empty, which is why this returns before
        // touching anything else - a crawl where nothing vanished must cost nothing.
        val gone = ArrayList<Candidate>()
        db.rawQuery(
            "SELECT id, vol_id, name, size, mtime, IFNULL(inode, 0) FROM node WHERE gen < ? AND is_dir = 0 AND $scope",
            arrayOf(gen.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                gone += Candidate(c.getLong(0), c.getLong(1), c.getString(2), c.getLong(3), c.getLong(4), c.getLong(5))
            }
        }
        if (gone.isEmpty()) return 0

        // Pair each vanished row with the single fresh row that is the same file.
        //
        // "Fresh" means CREATED by this pass, not merely stamped by it. Every surviving row
        // carries the current generation too, so matching on the generation alone let a
        // deleted file's identity - and its shortcut - jump onto an identical twin that had
        // been sitting in another folder all along. A move's destination is always a row this
        // pass had to insert; a file that was already indexed somewhere else is not one.
        val pairs = ArrayList<Pair<Long, Long>>()
        for (old in gone) {
            val fresh = if (old.inode != 0L) {
                query(
                    "SELECT id FROM node WHERE gen = ? AND id > ? AND vol_id = ? AND is_dir = 0 AND inode = ? LIMIT 2",
                    arrayOf(gen.toString(), maxIdBefore.toString(), old.volId.toString(), old.inode.toString()),
                )
            } else {
                query(
                    "SELECT id FROM node WHERE gen = ? AND id > ? AND vol_id = ? AND is_dir = 0 AND " +
                        "name = ? AND size = ? AND mtime = ? LIMIT 2",
                    arrayOf(gen.toString(), maxIdBefore.toString(), old.volId.toString(), old.name, old.size.toString(), old.mtime.toString()),
                )
            }
            // Exactly one candidate, and not the row itself.
            if (fresh.size == 1 && fresh[0] != old.id) pairs += old.id to fresh[0]
        }

        // Rule 2, the other direction: drop any pair whose new row two different old rows both
        // claim. Silence beats a confident wrong answer here.
        val claims = pairs.groupingBy { it.second }.eachCount()
        val unambiguous = pairs.filter { claims[it.second] == 1 }
        if (unambiguous.isEmpty()) return 0

        var relinked = 0
        val forMemory = ArrayList<Triple<String, String, Boolean>>()
        val names = HashMap<Long, String>()
        val byOld = gone.associateBy { it.id }
        db.beginTransaction()
        try {
            for ((oldId, newId) in unambiguous) {
                // Both paths BEFORE the rows change: afterwards the old one no longer exists.
                if (memory != null) {
                    val from = pathString(oldId, names)
                    val to = pathString(newId, names)
                    val newInode = db.rawQuery("SELECT IFNULL(inode, 0) FROM node WHERE id = ?", arrayOf(newId.toString()))
                        .use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                    val certain = MemoryRules.relinkIsCertain(byOld[oldId]?.inode ?: 0L, newInode)
                    if (from != null && to != null) forMemory += Triple(from, to, certain)
                }
                val row = db.rawQuery(
                    "SELECT parent_id, name, name_fold, size, mtime, flags, IFNULL(inode, 0) FROM node WHERE id = ?",
                    arrayOf(newId.toString()),
                ).use { c ->
                    if (!c.moveToFirst()) null
                    else NewPlace(
                        if (c.isNull(0)) null else c.getLong(0),
                        c.getString(1), c.getString(2),
                        c.getLong(3), c.getLong(4), c.getInt(5), c.getLong(6),
                    )
                } ?: continue

                // The fresh row has to go before the old one can take its place - they would
                // otherwise be two rows with the same (vol_id, parent_id, name).
                db.execSQL("DELETE FROM node WHERE id = ?", arrayOf<Any>(newId))
                db.execSQL(
                    "UPDATE node SET parent_id = ?, name = ?, name_fold = ?, size = ?, mtime = ?, " +
                        "flags = ?, gen = ?, inode = ? WHERE id = ?",
                    arrayOf(
                        row.parentId, row.name, row.nameFold, row.size, row.mtime,
                        row.flags, gen, row.inode, oldId,
                    ),
                )
                relinked++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        memory?.let { m ->
            val now = System.currentTimeMillis()
            runCatching {
                m.batch {
                    for ((from, to, certain) in forMemory) {
                        if (MemoryRules.records(from, ownRoots) || MemoryRules.records(to, ownRoots)) {
                            m.moved(from, to, isDir = false, at = now, certain = certain)
                        }
                    }
                }
            }.onFailure { android.util.Log.w("FiletMemory", "relink not recorded", it) }
        }
        return relinked
    }

    private fun query(sql: String, args: Array<String>): List<Long> =
        db.rawQuery(sql, args).use { c ->
            val out = ArrayList<Long>(2)
            while (c.moveToNext()) out += c.getLong(0)
            out
        }

    private class Candidate(
        val id: Long,
        val volId: Long,
        val name: String,
        val size: Long,
        val mtime: Long,
        val inode: Long,
    )

    private class NewPlace(
        val parentId: Long?,
        val name: String,
        val nameFold: String,
        val size: Long,
        val mtime: Long,
        val flags: Int,
        val inode: Long,
    )

    /** Size and mtime as the index last saw them, so an unchanged file is not re-parsed. */
    private fun knownStamp(volId: Long, parentId: Long?, name: String): Pair<Long, Long>? {
        val sql = if (parentId == null) {
            "SELECT size, mtime FROM node WHERE vol_id = ? AND parent_id IS NULL AND name = ?"
        } else {
            "SELECT size, mtime FROM node WHERE vol_id = ? AND parent_id = ? AND name = ?"
        }
        val args = if (parentId == null) arrayOf(volId.toString(), name)
        else arrayOf(volId.toString(), parentId.toString(), name)
        return db.rawQuery(sql, args).use { c -> if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null }
    }

    /** The write half of [putInner], without the path lookup - the crawl already has the id. */
    private fun writeInner(id: Long, kind: String, values: List<String>) {
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM inner_fact WHERE node_id = ? AND kind = ?", arrayOf<Any>(id, kind))
            for (v in values) {
                db.execSQL("INSERT INTO inner_fact(node_id, kind, value) VALUES(?,?,?)", arrayOf<Any>(id, kind, v))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * The three-stage duplicate hunt.
     *
     * Stage 1 is free: SQL groups by size, and any file with a unique size cannot have a twin.
     * On a real device that removes the overwhelming majority before a single byte is read.
     * Stage 2 hashes 4 KB from each end, which separates same-size-different-content files -
     * media containers and archives differ in their headers almost immediately. Only what
     * survives both reaches stage 3 and gets read in full.
     *
     * The order matters more than the hash function. Reading every file and hashing it is the
     * obvious implementation and it is unusable: on a phone it is minutes of IO and a hot
     * battery to answer a question that stage 1 usually answers for free.
     */
    /**
     * One recursive query that carries each row's top-level ancestor down with it.
     *
     * The direct children are the anchor, each its own `top`; every descendant inherits the
     * top of the folder it was reached through. That makes the largest child fall out of the
     * same pass as the totals. The depth bound is a backstop against a corrupt `parent_id`
     * chain, which would otherwise make SQLite recurse until it ran out of memory - the tree
     * itself cannot form a cycle, because a row has one parent.
     */
    override suspend fun subtree(path: VPath, sink: SubtreeSink): Boolean = withContext(io) {
        val id = nodeIdFor(path) ?: return@withContext false
        db.rawQuery(
            """
            WITH RECURSIVE sub(id, top, direct, is_dir, size, ino, mt, depth) AS (
              SELECT id, name, 1, is_dir, IFNULL(size, 0), IFNULL(inode, 0), IFNULL(mtime, 0), 0
                FROM node WHERE parent_id = ?
              UNION ALL
              SELECT c.id, sub.top, 0, c.is_dir, IFNULL(c.size, 0), IFNULL(c.inode, 0), IFNULL(c.mtime, 0), sub.depth + 1
                FROM node c JOIN sub ON c.parent_id = sub.id
               WHERE sub.is_dir = 1 AND sub.depth < 256
            )
            SELECT top, direct, is_dir, size, ino, mt FROM sub
            """.trimIndent(),
            arrayOf(id.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                sink.accept(c.getString(0), c.getInt(1) != 0, c.getInt(2) != 0, c.getLong(3), c.getLong(4), c.getLong(5))
            }
        }
        true
    }

    override suspend fun entriesUnder(path: VPath, sink: EntrySink): Boolean = withContext(io) {
        val id = nodeIdFor(path) ?: return@withContext false
        // The path is built on the way down, from the names the rows already hold: no row stores
        // one (a move is one row's update), and a lookup per row would be a query per file.
        db.rawQuery(
            """
            WITH RECURSIVE sub(id, name, rel, is_dir, size, mt, depth) AS (
              SELECT id, name, name, is_dir, IFNULL(size, 0), IFNULL(mtime, 0), 0
                FROM node WHERE parent_id = ?
              UNION ALL
              SELECT c.id, c.name, sub.rel || '/' || c.name, c.is_dir, IFNULL(c.size, 0), IFNULL(c.mtime, 0), sub.depth + 1
                FROM node c JOIN sub ON c.parent_id = sub.id
               WHERE sub.is_dir = 1 AND substr(sub.name, 1, 1) <> '.' AND sub.depth < 256
            )
            SELECT rel, is_dir, size, mt FROM sub
            """.trimIndent(),
            arrayOf(id.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                currentCoroutineContext().ensureActive()
                sink.accept(c.getString(0), c.getInt(1) != 0, c.getLong(2), c.getLong(3))
            }
        }
        true
    }

    override suspend fun duplicates(scope: VPath?, minSize: Long, limitGroups: Int): List<List<VPath>> =
        withContext(io) {
            val scopeId = scope?.let { nodeIdFor(it) }
            val args = ArrayList<String>()
            val where = StringBuilder("n.is_dir = 0 AND n.size >= ?")
            args += minSize.toString()
            if (scope != null) {
                if (scopeId == null) return@withContext emptyList()
                where.append(
                    " AND n.parent_id IN (WITH RECURSIVE sub(id) AS (" +
                        "SELECT ? UNION ALL SELECT c.id FROM node c JOIN sub ON c.parent_id = sub.id WHERE c.is_dir = 1" +
                        ") SELECT id FROM sub)"
                )
                args += scopeId.toString()
            }

            // Stage 1 - candidates are rows whose size is shared with at least one other row.
            val bySize = LinkedHashMap<Long, MutableList<Long>>()
            db.rawQuery(
                "SELECT n.id, n.size FROM node n WHERE $where AND n.size IN (" +
                    "SELECT size FROM node WHERE is_dir = 0 AND size >= ? GROUP BY size HAVING COUNT(*) > 1)",
                (args + minSize.toString()).toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) bySize.getOrPut(c.getLong(1)) { ArrayList() } += c.getLong(0)
            }

            val groups = ArrayList<List<VPath>>()
            for ((size, ids) in bySize) {
                currentCoroutineContext().ensureActive()
                if (groups.size >= limitGroups) break
                if (ids.size < 2) continue

                // Stage 2 - cheap signature.
                val byEdges = HashMap<Long, MutableList<VPath>>()
                for (id in ids) {
                    val path = pathForSync(id) ?: continue
                    val sig = edgeHash(path, size) ?: continue
                    byEdges.getOrPut(sig) { ArrayList() } += path
                }

                // Stage 3 - full content, only for what survived.
                for ((_, sameEdges) in byEdges) {
                    if (sameEdges.size < 2) continue
                    val byFull = HashMap<Long, MutableList<VPath>>()
                    for (path in sameEdges) {
                        val full = fullHash(path) ?: continue
                        byFull.getOrPut(full) { ArrayList() } += path
                    }
                    for ((_, identical) in byFull) {
                        if (identical.size >= 2) groups += identical
                        if (groups.size >= limitGroups) break
                    }
                }
            }
            groups
        }

    /** FNV-1a over the first and last 4 KB, plus the size. Fast, and never needs to be secure. */
    private fun edgeHash(path: VPath, size: Long): Long? = runCatching {
        val head = ByteArray(EDGE)
        val tail = ByteArray(EDGE)
        var headLen = 0
        var tailLen = 0
        kotlinx.coroutines.runBlocking { vfs.openRead(path) }.use { input ->
            headLen = input.readNBytesCompat(head)
            if (size > EDGE * 2L) {
                var skip = size - EDGE * 2L
                while (skip > 0) {
                    val n = input.skip(skip)
                    if (n <= 0) break
                    skip -= n
                }
                input.readNBytesCompat(ByteArray(EDGE))   // the middle chunk we deliberately drop
            }
            tailLen = input.readNBytesCompat(tail)
        }
        var h = 0xcbf29ce484222325UL.toLong()
        fun mix(b: ByteArray, len: Int) {
            for (i in 0 until len) { h = h xor b[i].toLong(); h *= 0x100000001b3L }
        }
        mix(head, headLen)
        mix(tail, tailLen)
        h = h xor size
        h
    }.getOrNull()

    private fun fullHash(path: VPath): Long? = runCatching {
        var h = 0xcbf29ce484222325UL.toLong()
        val buf = ByteArray(64 * 1024)
        kotlinx.coroutines.runBlocking { vfs.openRead(path) }.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                for (i in 0 until n) { h = h xor buf[i].toLong(); h *= 0x100000001b3L }
            }
        }
        h
    }.getOrNull()

    /** `pathFor` without the coroutine hop, for use inside a pass that is already off-thread. */
    private fun pathForSync(id: Long): VPath? = kotlinx.coroutines.runBlocking { pathFor(id) }

    private fun java.io.InputStream.readNBytesCompat(into: ByteArray): Int {
        var off = 0
        while (off < into.size) {
            val n = read(into, off, into.size - off)
            if (n <= 0) break
            off += n
        }
        return off
    }

    private fun knownDirMtime(id: Long): Long =
        db.rawQuery("SELECT IFNULL(dir_mtime, 0) FROM node WHERE id = ?", arrayOf(id.toString()))
            .use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    /**
     * Carry a subtree forward to [gen] without reading the filesystem.
     *
     * A skipped directory and everything under it were confirmed by the pass that last
     * completed, and the sweep at the end of a pass deletes every row older than the
     * current generation. Without this, skipping a directory would delete it.
     *
     * One statement over the whole subtree rather than a walk: the rows are already
     * linked by parent_id, so SQLite can follow it recursively and nothing is listed.
     */
    private fun keepSubtree(rootId: Long, gen: Long) {
        db.execSQL(
            """
            WITH RECURSIVE sub(id) AS (
              SELECT ? UNION ALL SELECT n.id FROM node n JOIN sub ON n.parent_id = sub.id
            )
            UPDATE node SET gen = ? WHERE id IN (SELECT id FROM sub)
            """.trimIndent(),
            arrayOf<Any>(rootId, gen),
        )
    }

    /**
     * The generation that last stamped this directory.
     *
     * This is what separates "nothing in here has changed" from "nothing has ever
     * looked in here". Both present as an unchanged modification time and only one of
     * them is safe to skip.
     */
    private fun knownDirGen(id: Long): Long =
        db.rawQuery("SELECT IFNULL(gen, 0) FROM node WHERE id = ?", arrayOf(id.toString()))
            .use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    /** Run [block] inside one memory transaction when there is a memory; see [FileMemory.batch]. */
    private inline fun inMemoryBatch(crossinline block: () -> Unit) {
        val m = memory
        if (m == null) block() else m.batch { block() }
    }

    /**
     * A node's full path as a VPath string, walking up `parent_id`, with [cache] shared across
     * a batch so siblings do not each re-walk the same parents.
     */
    private fun pathString(id: Long, cache: HashMap<Long, String>): String? {
        cache[id]?.let { return it }
        val row = db.rawQuery("SELECT name, parent_id, vol_id FROM node WHERE id = ?", arrayOf(id.toString()))
            .use { c -> if (c.moveToFirst()) Triple(c.getString(0), if (c.isNull(1)) null else c.getLong(1), c.getLong(2)) else null }
            ?: return null
        val parentId = row.second
        val out = if (parentId == null) {
            volumeRoot(row.third)?.toString()
        } else {
            val parent = pathString(parentId, cache) ?: return null
            runCatching { VPath.parse(parent).child(row.first).toString() }.getOrNull()
        } ?: return null
        cache[id] = out
        return out
    }

    /**
     * Tell the memory what the sweep is about to delete, while the rows can still be read.
     *
     * After [relinkMoves], so a file that moved is not reported gone from where it used to be.
     */
    private fun rememberGone(gen: Long, scope: String) {
        val m = memory ?: return
        val ids = db.rawQuery("SELECT id FROM node WHERE gen < ? AND $scope", arrayOf(gen.toString()))
            .use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }
        if (ids.isEmpty()) return
        val cache = HashMap<Long, String>()
        val now = System.currentTimeMillis()
        runCatching {
            m.batch {
                for (id in ids) {
                    val p = pathString(id, cache) ?: continue
                    if (MemoryRules.records(p, ownRoots)) m.gone(p, now)
                }
            }
        }
    }

    /**
     * Once, the first time a memory meets an index that already has rows: everything the index
     * knows is recorded as already here. Without it, a file in a folder the crawl skips as
     * unchanged would never get a record at all.
     */
    private fun seedMemory() {
        val m = memory ?: return
        if (runCatching { m.seeded() }.getOrDefault(true)) return
        runCatching {
            db.rawQuery(
                """
                WITH RECURSIVE p(id, path, is_dir) AS (
                  SELECT n.id, v.root, n.is_dir FROM node n JOIN volume v ON v.id = n.vol_id
                   WHERE n.parent_id IS NULL
                  UNION ALL
                  SELECT c.id,
                         CASE WHEN p.path LIKE '%:///' THEN p.path || c.name ELSE p.path || '/' || c.name END,
                         c.is_dir
                    FROM node c JOIN p ON c.parent_id = p.id
                   WHERE p.is_dir = 1
                )
                SELECT path, is_dir FROM p
                """.trimIndent(),
                null,
            ).use { c ->
                val rows = generateSequence { if (c.moveToNext()) c.getString(0) to (c.getInt(1) != 0) else null }
                    .filter { MemoryRules.records(it.first, ownRoots) }
                m.seed(rows, System.currentTimeMillis())
            }
        }
    }

    private fun upsertNode(
        volId: Long,
        parentId: Long?,
        name: String,
        isDir: Boolean,
        size: Long,
        mtime: Long,
        gen: Long,
        hidden: Boolean = false,
        inode: Long = 0,
        /** The node's path, when the memory should hear about it. Null for bookkeeping rows. */
        memo: VPath? = null,
        /** Whether a first look counts as "already here" - see [FileMemory.seen]. */
        found: Boolean = true,
    ): Long {
        val fold = Fuzzy.fold(name)
        val flags = if (hidden) 1 else 0
        // The old size rides along on the lookup that was already being made, so noticing a
        // resize for the memory costs no extra read.
        val sel = if (parentId == null) {
            db.rawQuery(
                "SELECT id, IFNULL(size, -1) FROM node WHERE vol_id = ? AND parent_id IS NULL AND name = ?",
                arrayOf(volId.toString(), name),
            )
        } else {
            db.rawQuery(
                "SELECT id, IFNULL(size, -1) FROM node WHERE vol_id = ? AND parent_id = ? AND name = ?",
                arrayOf(volId.toString(), parentId.toString(), name),
            )
        }
        var oldSize = -1L
        val existing = sel.use { c -> if (c.moveToFirst()) { oldSize = c.getLong(1); c.getLong(0) } else null }
        val m = memory
        if (m != null && memo != null && remembers(memo)) {
            val now = System.currentTimeMillis()
            // On an existing row as well as a new one: a memory younger than the index (or set
            // aside and restarted) has no record of a file the index has known for months, and
            // that file was by definition already here.
            m.seen(memo.toString(), isDir, now, found = found || existing != null)
            if (existing != null && !isDir) m.resized(memo.toString(), oldSize, size, now)
        }
        if (existing != null) {
            db.execSQL(
                "UPDATE node SET size = ?, mtime = ?, gen = ?, flags = ?, is_dir = ?, inode = ? WHERE id = ?",
                arrayOf<Any>(size, mtime, gen, flags, if (isDir) 1 else 0, inode, existing),
            )
            return existing
        }
        db.execSQL(
            "INSERT INTO node(vol_id, parent_id, name, name_fold, is_dir, size, mtime, flags, gen, inode) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?)",
            arrayOf(volId, parentId, name, fold, if (isDir) 1 else 0, size, mtime, flags, gen, inode),
        )
        val q = if (parentId == null) {
            db.rawQuery("SELECT id FROM node WHERE vol_id = ? AND parent_id IS NULL AND name = ?", arrayOf(volId.toString(), name))
        } else {
            db.rawQuery("SELECT id FROM node WHERE vol_id = ? AND parent_id = ? AND name = ?", arrayOf(volId.toString(), parentId.toString(), name))
        }
        return q.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }
    }

    /**
     * Index one path and the ancestors between it and its volume root, so a record can attach
     * to a file nothing has crawled yet.
     *
     * Rooted at the volume for the same reason [nodeIdFor] is: the tree starts there.
     */
    private fun indexSingle(path: VPath): Long? {
        val root = volumeRootFor(path) ?: return null
        val volId = ensureVolume(root)
        val gen = dbh.meta(META_GEN)?.toLongOrNull() ?: 1L
        var parent = upsertNode(volId, null, root.name.ifEmpty { root.scheme }, true, -1L, 0L, gen)
        var cur = root
        val rootSegments = root.segments.size
        val segments = path.segments
        if (segments.size < rootSegments) return parent
        for (seg in segments.drop(rootSegments)) {
            cur = cur.child(seg)
            // is it still there or are we remembering a ghost
            val stat = runCatching { kotlinx.coroutines.runBlocking { vfs.stat(cur) } }.getOrNull()
            parent = upsertNode(
                volId, parent, seg,
                stat?.isDir ?: (cur != path),
                stat?.size ?: -1L,
                stat?.mtime ?: 0L,
                gen,
                stat?.hidden == true,
            )
        }
        return parent
    }

    private fun volumeRootFor(path: VPath): VPath? {
        db.rawQuery("SELECT root FROM volume WHERE ? LIKE root || '%'", arrayOf(path.toString())).use { c ->
            var best: String? = null
            while (c.moveToNext()) {
                val r = c.getString(0)
                if (best == null || r.length > best!!.length) best = r
            }
            if (best != null) return runCatching { VPath.parse(best!!) }.getOrNull()
        }
        // Unknown volume: treat the scheme root as one rather than refusing the record.
        return VPath(path.scheme, "/")
    }

    // ────────────────────────── writes that are not a crawl ──────────────────────────

    /**
     * The generation a write outside a crawl stamps: the one the next pass will write.
     *
     * Not the last complete one. A row stamped with that is older than any running or resumed
     * pass, and the sweep at the end of it would delete a row this wrote a moment earlier - in a
     * folder the pass had already been through and would not revisit.
     */
    private fun writeGen(): Long = nextStamp()

    /**
     * A generation no row carries yet, from a counter that only goes up.
     *
     * Bug identified in review: a pass took `META_GEN + 1`, and only a pass over whole volumes
     * advances META_GEN - correctly, since a folder finishing says nothing about the drive. So
     * every folder pass between two complete passes wrote the SAME number. Open Download and its
     * rows were stamped G; delete a file in it; the watcher's pass over Download also ran at G,
     * the deleted file's row was G and not older than G, and the sweep kept it. Search offered a
     * file that was gone until the next complete pass. The same held for a listing written
     * between two passes. A stamp per pass makes "older than this pass" mean what it says.
     *
     * META_GEN keeps its meaning - the newest generation a complete pass has written - and the
     * stamp is always ahead of it.
     */
    private fun nextStamp(): Long {
        val next = currentStamp() + 1
        dbh.putMeta(META_STAMP, next.toString())
        return next
    }

    /** The newest stamp handed out, or the last complete generation if that is newer. */
    private fun currentStamp(): Long = maxOf(
        dbh.meta(META_GEN)?.toLongOrNull() ?: 0L,
        dbh.meta(META_STAMP)?.toLongOrNull() ?: 0L,
    )

    /**
     * The id of [dir] on [volId], inserting any folder between the volume root and it that the
     * index has never seen. Existing rows are left alone: a folder's size, time and generation are
     * the crawl's to write, and a placeholder overwriting them would lose what the crawl knew.
     */
    private fun ensureDirChain(volId: Long, root: VPath, dir: VPath, gen: Long): Long? {
        var id = rootNodeId(volId) ?: upsertNode(volId, null, root.name.ifEmpty { root.scheme }, true, -1, 0, gen)
        val rootSegments = root.segments.size
        val segments = dir.segments
        if (segments.size < rootSegments) return null
        for (seg in segments.drop(rootSegments)) {
            val found = db.rawQuery(
                "SELECT id FROM node WHERE vol_id = ? AND parent_id = ? AND name = ?",
                arrayOf(volId.toString(), id.toString(), seg),
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            id = found ?: upsertNode(volId, id, seg, true, -1, 0, gen, hidden = seg.startsWith("."))
        }
        return id
    }

    /**
     * Make [dirId]'s children exactly [children]: upsert each, delete what is no longer there.
     *
     * @param memoryFound null to leave the memory out of it; otherwise what a first look counts
     *   as - see [FileMemory.seen].
     */
    private fun reconcile(volId: Long, dirId: Long, children: List<VNode>, gen: Long, memoryFound: Boolean?) {
        val listed = HashSet<String>(children.size * 2)
        for (child in CrawlScope.indexable(children)) {
            listed += child.name
            upsertNode(
                volId, dirId, child.name, child.isDir, child.size, child.mtime, gen,
                hidden = child.hidden,
                inode = child.inode,
                memo = if (memoryFound != null) child.path else null,
                found = memoryFound ?: true,
            )
        }
        val gone = db.rawQuery(
            "SELECT id, name FROM node WHERE vol_id = ? AND parent_id = ?",
            arrayOf(volId.toString(), dirId.toString()),
        ).use { c -> buildList { while (c.moveToNext()) if (c.getString(1) !in listed) add(c.getLong(0)) } }
        val m = memory
        val cache = HashMap<Long, String>()
        for (id in gone) {
            if (m != null && memoryFound != null) {
                pathString(id, cache)?.let { p -> if (MemoryRules.records(p, ownRoots)) m.gone(p, System.currentTimeMillis()) }
            }
            db.execSQL(
                "WITH RECURSIVE sub(id) AS (SELECT ? UNION ALL SELECT c.id FROM node c JOIN sub ON c.parent_id = sub.id) " +
                    "DELETE FROM node WHERE id IN (SELECT id FROM sub)",
                arrayOf<Any>(id),
            )
        }
    }

    override suspend fun putListing(root: VPath, dir: VPath, children: List<VNode>, stillOwned: () -> Boolean) {
        // Dropped, not queued, while a crawl holds the index. A listing written beside a running
        // pass can delete a folder the pass has already queued, and the pass then hangs rows off
        // an id that no longer exists. A listing not written is a folder the next walk writes.
        if (!lock.tryLock()) return
        try { withContext(io) {
            // A share mid-way through its complete pass is that pass's to write: a row written
            // here, newer than the pass's own generation, would outlive its sweep if the file
            // went before the pass got there.
            if (hasFrontier(root)) return@withContext
            // Checked under the lock, which forgetVolumes also takes: a share deleted between
            // the walk listing it and this write must not be registered again.
            if (!stillOwned()) return@withContext
            runCatching {
                val gen = writeGen()
                val volId = ensureVolume(root)
                db.beginTransaction()
                try {
                    val dirId = ensureDirChain(volId, root, dir, gen)
                    if (dirId != null) {
                        reconcile(volId, dirId, children, gen, memoryFound = null)
                        db.setTransactionSuccessful()
                    }
                } finally {
                    db.endTransaction()
                }
            }
        } } finally {
            lock.unlock()
        }
    }

    private fun hasFrontier(root: VPath): Boolean {
        val owner = root.toString()
        return db.rawQuery("SELECT path FROM crawl_queue WHERE scheme = ?", arrayOf(root.scheme)).use { c ->
            var found = false
            while (!found && c.moveToNext()) found = VolumeOwner.owns(owner, c.getString(0))
            found
        }
    }

    override suspend fun refreshFolders(dirs: Collection<VPath>): Int = lock.withLock { withContext(io) {
        refoldIfStale()
        var read = 0
        val volumes = runCatching { allVolumes() }.getOrDefault(emptyList())
        for (dir in dirs.distinctBy { it.toString() }) {
            currentCoroutineContext().ensureActive()
            val volId = VolumeOwner.of(volumes, dir.toString()) ?: continue
            val root = volumeRoot(volId) ?: continue
            // A folder of the bin, or the bin seen from its drive's top, is never indexed (CrawlScope).
            if (dev.niccc2007.filet.vfs.BinPaths.inBin(dir)) continue
            val children = runCatching { vfs.list(dir) }.getOrNull()?.let(CrawlScope::indexable) ?: continue
            runCatching {
                val gen = writeGen()
                val found = memory?.baselined(root.toString()) != true
                db.beginTransaction()
                try {
                    inMemoryBatch {
                        val dirId = nodeIdFor(dir) ?: ensureDirChain(volId, root, dir, gen)
                        if (dirId != null) reconcile(volId, dirId, children, gen, memoryFound = found)
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                read++
            }
        }
        if (read > 0) _status.update { val f = countFiles(); it.copy(files = f, available = it.available || f > 0) }
        read
    } }

    override suspend fun seed(roots: List<VPath>, entries: Sequence<SeedEntry>): Int = lock.withLock { withContext(io) {
        // Not a fresh stamp: older than any pass to come, so the first complete one sweeps
        // whatever the media store listed that is not really there.
        val gen = currentStamp()
        // Only volumes that have never completed: see FileIndex.seed.
        val open = roots.filter { r ->
            runCatching { completeGenOf(ensureVolume(r)) == 0L }.getOrDefault(false)
        }.associateWith { ensureVolume(it) }
        if (open.isEmpty()) return@withContext 0
        val dirIds = HashMap<String, Long>()
        var added = 0
        db.beginTransaction()
        try {
            for (e in entries) {
                val path = e.path.toString()
                val (root, volId) = open.entries.firstOrNull { VolumeOwner.owns(it.key.toString(), path) } ?: continue
                if (e.path == root) continue
                val parent = e.path.parent ?: continue
                val parentId = dirIds[parent.toString()]
                    ?: ensureDirChain(volId, root, parent, gen)?.also { dirIds[parent.toString()] = it }
                    ?: continue
                val exists = db.rawQuery(
                    "SELECT 1 FROM node WHERE vol_id = ? AND parent_id = ? AND name = ?",
                    arrayOf(volId.toString(), parentId.toString(), e.path.name),
                ).use { it.moveToFirst() }
                if (exists) continue
                val id = upsertNode(volId, parentId, e.path.name, e.isDir, e.size, e.mtime, gen, hidden = e.path.name.startsWith("."))
                if (e.isDir) dirIds[path] = id
                added++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (added > 0) _status.update { val f = countFiles(); it.copy(files = f, available = f > 0) }
        added
    } }

    override suspend fun forget(path: VPath) = withContext(io) {
        val id = nodeIdFor(path) ?: return@withContext
        // ON DELETE CASCADE only reaches the side tables; children reference parent_id with
        // no constraint, so the subtree is removed explicitly.
        db.execSQL(
            "WITH RECURSIVE sub(id) AS (SELECT ? UNION ALL SELECT c.id FROM node c JOIN sub ON c.parent_id = sub.id) " +
                "DELETE FROM node WHERE id IN (SELECT id FROM sub)",
            arrayOf<Any>(id),
        )
        _status.update { it.copy(files = countFiles()) }
    }

    /**
     * Under [lock], the way [clear] is, so a sweep cannot land in the middle of a crawl that is
     * writing rows into the volume being dropped.
     *
     * One volume row deleted is the whole subtree gone: `node.vol_id` cascades from the volume,
     * and `inner_fact`, `usage` and `provenance` cascade from the node. The full-text tables
     * follow too, because SQLite fires `node_ad` and `inner_ad` for rows a cascade removes.
     * The one table with no constraint is the crawl frontier, which holds bare node ids, so it
     * is cleared by hand and first.
     */
    override suspend fun forgetVolumes(keep: (uuid: String) -> Boolean): Int = lock.withLock {
        withContext(io) {
            val gone = db.rawQuery("SELECT id, uuid FROM volume", null).use { c ->
                buildList { while (c.moveToNext()) if (!keep(c.getString(1))) add(c.getLong(0)) }
            }
            for (id in gone) {
                db.execSQL(
                    "DELETE FROM crawl_queue WHERE node_id IN (SELECT id FROM node WHERE vol_id = ?)",
                    arrayOf<Any>(id),
                )
                db.execSQL("DELETE FROM volume WHERE id = ?", arrayOf<Any>(id))
            }
            if (gone.isNotEmpty()) _status.update { it.copy(files = countFiles()) }
            gone.size
        }
    }

    override suspend fun clear() = lock.withLock {
        withContext(io) {
            dbh.wipe()
            // A fresh IndexStatus here would silently drop every field not listed - which is
            // how clearing the index used to turn off `pkg:` and `inzip:` until the next app
            // start. Wiping the DATA must not change what the index is CAPABLE of.
            _status.update {
                it.copy(
                    available = false, files = 0, lastRunAt = 0,
                    running = false, phase = "", scanned = 0,
                    ftsAccelerated = dbh.hasFts,
                )
            }
        }
    }

    fun setEnabled(enabled: Boolean) = _status.update { it.copy(enabled = enabled) }

    override fun close() {
        dbh.close()
        // Pending history writes are let finish first: a rename recorded half a second before
        // close is still a rename.
        memoryWrites.shutdown()
        runCatching { memoryWrites.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS) }
        runCatching { memory?.close() }
    }

    private fun countFiles(): Long =
        runCatching {
            db.rawQuery("SELECT COUNT(*) FROM node", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        }.getOrDefault(0L)

    private val EDGE = 4096

    @Volatile private var foldChecked = false

    /**
     * The stored names folded again, once, when [Fuzzy.fold] has changed since they were written
     * ([Fuzzy.FOLD_VERSION]). A row's fold is written when it is first seen and never again, so
     * without this an old row and a new query are folded two ways and never meet.
     *
     * In place, not a rebuild: a rebuild would take the open counts and pins with it. Only names
     * with a character beyond ASCII can fold differently, so only they are read; the triggers keep
     * the trigram table in step with each update.
     */
    @Synchronized
    private fun refoldIfStale() {
        if (foldChecked) return
        foldChecked = true
        val want = Fuzzy.FOLD_VERSION.toString()
        // already done. go home
        if (runCatching { dbh.meta(META_FOLD) }.getOrNull() == want) return
        runCatching {
            val changed = ArrayList<Pair<Long, String>>()
            db.rawQuery(
                "SELECT id, name, name_fold FROM node WHERE length(CAST(name AS BLOB)) <> length(name)",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    val fold = Fuzzy.fold(c.getString(1))
                    if (fold != c.getString(2)) changed += c.getLong(0) to fold
                }
            }
            db.beginTransaction()
            try {
                for ((id, fold) in changed) db.execSQL("UPDATE node SET name_fold = ? WHERE id = ?", arrayOf<Any>(fold, id))
                dbh.putMeta(META_FOLD, want)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private companion object {
        /** The [Fuzzy.FOLD_VERSION] the stored names were folded with. */
        const val META_FOLD = "fold"
        const val META_GEN = "gen"
        const val META_LAST_RUN = "lastRun"

        /** `complete:<volume uuid>` - the generation that volume last completed at. */
        const val META_COMPLETE = "complete:"

        /** The newest generation handed to any pass or listing. See [nextStamp]. */
        const val META_STAMP = "stamp"

        /** A share frontier's move boundary, so its resumed half can still see its first half's inserts. */
        const val META_FRONTIER_MAXID = "frontier.maxid:"
        const val META_LAST_ATTEMPT = "lastAttempt"
    }
}
