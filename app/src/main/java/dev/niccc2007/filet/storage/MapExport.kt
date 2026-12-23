package dev.niccc2007.filet.storage

import dev.niccc2007.filet.browser.humanSize
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ExportFormat(val label: String, val ext: String, val note: String) {
    CSV("CSV", "csv", "spreadsheets"),
    TREE("Text tree", "txt", "easy reading"),
    JSON("JSON", "json", "for scripts"),
}

/** How far below the folder an export reaches, in levels of rows. */
enum class ExportDepth(val label: String, val levels: Int) {
    HERE("This folder", 1),
    THREE("3 levels", 3),
    ALL("Every folder", Int.MAX_VALUE),
}

enum class ExportColumn(val label: String, val note: String) {
    PATH("Path", "where it is, from the drive's name"),
    SIZE("Size", "in bytes and in words"),
    SHARE("% of its folder", ""),
    FILES("Files inside", "for folders"),
    CHANGED("Last changed", "date and time"),
}

/** What the Export dialogue holds; kept across a trip to pick the folder, as Compress keeps its form. */
data class ExportDraft(
    val format: ExportFormat = ExportFormat.CSV,
    val depth: ExportDepth = ExportDepth.THREE,
    val columns: Set<ExportColumn> = setOf(ExportColumn.PATH, ExportColumn.SIZE, ExportColumn.SHARE, ExportColumn.FILES),
)

/**
 * One row of an export: a folder with everything below it counted, or a file.
 *
 * @param rel the path below the exported folder, "" for the folder itself.
 * @param level 0 for the folder itself, 1 for what is directly in it.
 * @param share of the folder it sits in, 0 to 1.
 * @param changed the newest change of anything in it (a folder) or of it (a file); 0 unknown.
 */
data class ExportRow(
    val rel: String,
    val name: String,
    val isDir: Boolean,
    val bytes: Long,
    val share: Double,
    val files: Int,
    val changed: Long,
    val level: Int,
)

/**
 * The map's files under one folder, counted per folder as they arrive a page at a time, so an
 * export of a whole drive never holds every file at once: every folder's totals are kept, and a
 * file itself only down to [keepFilesTo] levels, the deepest rows asked for.
 */
class ExportTally(under: String, private val keepFilesTo: Int) {
    val top: String = SizeMap.norm(under)
    private val bytes = HashMap<String, Long>()
    private val count = HashMap<String, Int>()
    private val newest = HashMap<String, Long>()
    private val subs = HashMap<String, MutableSet<String>>()
    private val own = HashMap<String, MutableList<MapFile>>()

    /** Every file counted, kept or not. */
    var files = 0
        private set

    /** Folders below the top that hold a counted file somewhere inside them. */
    val folders: Int get() = (bytes.size - 1).coerceAtLeast(0)

    fun add(page: List<MapFile>) {
        for (f in page) {
            val folder = SizeMap.norm(f.folder)
            if (!FileQuery.inside(folder, top)) continue
            files++
            if (levelOf(folder) + 1 <= keepFilesTo) own.getOrPut(folder) { ArrayList() } += f
            var at = folder
            while (true) {
                bytes[at] = (bytes[at] ?: 0L) + f.bytes
                count[at] = (count[at] ?: 0) + 1
                if (f.mtime > (newest[at] ?: 0L)) newest[at] = f.mtime
                if (at == top) break
                // Shorter than the top only when the top is a root (`/`, `local:///`) whose own
                // slash the cut took: the parent is then the top.
                val up = SizeMap.norm(at.substringBeforeLast('/', top)).let { if (it.length < top.length) top else it }
                subs.getOrPut(up) { LinkedHashSet() } += at
                at = up
            }
        }
    }

    /** How many path steps [folder] is below the top: 0 for the top itself. */
    private fun levelOf(folder: String): Int =
        if (folder == top) 0 else MapExport.relOf(folder, top).count { it == '/' } + 1

    /**
     * The rows to [levels] below the top: the top first, then a depth-first walk with each
     * folder's contents biggest first, folders and files together, as the map lists them.
     * [levels] past what was kept lists the deeper folders without their files.
     */
    fun rows(levels: Int): List<ExportRow> {
        val out = ArrayList<ExportRow>()
        out += ExportRow("", top.substringAfterLast('/'), true, bytes[top] ?: 0L, 1.0, count[top] ?: 0, newest[top] ?: 0L, 0)
        fun walk(folder: String, level: Int) {
            if (level > levels) return
            val total = (bytes[folder] ?: 0L).toDouble()
            // The full path rides beside each row, so the walk goes down by it, never by a path
            // put back together from the top (which would double the slash after a root such as `/`).
            val kids = ArrayList<Pair<ExportRow, String?>>()
            // print the tree, branch by branch
            for (d in subs[folder].orEmpty()) {
                kids += ExportRow(MapExport.relOf(d, top), d.substringAfterLast('/'), true, bytes[d] ?: 0L, 0.0, count[d] ?: 0, newest[d] ?: 0L, level) to d
            }
            for (f in own[folder].orEmpty()) {
                kids += ExportRow(MapExport.relOf(f.path, top), f.name, false, f.bytes, 0.0, 0, f.mtime, level) to null
            }
            kids.sortWith(compareByDescending<Pair<ExportRow, String?>> { it.first.bytes }.thenBy { it.first.name.lowercase() }.thenBy { it.first.name })
            for ((k, path) in kids) {
                out += k.copy(share = if (total > 0) k.bytes / total else 0.0)
                if (path != null) walk(path, level + 1)
            }
        }
        walk(top, 1)
        return out
    }

    /** How many rows "every folder" writes, without listing them: the top, each folder, each file. */
    val everyRow: Int get() = 1 + folders + files
}

/**
 * Export the map (K1), pure: the rows the map shows, to the depth asked, and the three ways of
 * writing them. "As shown": the rows come from the files the filter in force matches, so a
 * filtered map exports its filtered sizes, and the order is the map's, biggest first.
 */
object MapExport {

    /** The files a page at a time, as Duplicates reads them. */
    const val PAGE = 5_000

    /** Every file of [files] that [q] matches, counted into one [ExportTally] keeping files to [keepFilesTo] levels. */
    fun tally(files: MapFiles, q: FileQuery, keepFilesTo: Int): ExportTally {
        val t = ExportTally(q.under, keepFilesTo)
        var offset = 0
        while (true) {
            val page = files.files(q, PAGE, offset)
            t.add(page)
            if (page.size < PAGE) break
            offset += PAGE
        }
        return t
    }

    /** The rows for [files] under [under], to [levels] below it. */
    fun rows(files: List<MapFile>, under: String, levels: Int): List<ExportRow> =
        ExportTally(under, levels).apply { add(files) }.rows(levels)

    /** [path] below [top], without the slash between. */
    fun relOf(path: String, top: String): String {
        val prefix = if (top.endsWith("/")) top else "$top/"
        return if (path.startsWith(prefix)) path.substring(prefix.length) else path
    }

    /** A row's path as the export prints it: from the drive's name, a folder ending in "/". */
    fun pathOf(r: ExportRow, root: String): String =
        (if (r.rel.isEmpty()) root else "$root/${r.rel}") + if (r.isDir) "/" else ""

    fun percent(share: Double): String = String.format(Locale.US, "%.1f", share * 100)

    fun changed(at: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        if (at <= 0L) "" else DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).format(Instant.ofEpochMilli(at).atZone(zone))

    /** [rows] written as [format] with [columns]; [root] is what the folder is called (the drive's name and its path). */
    fun write(rows: List<ExportRow>, format: ExportFormat, columns: Set<ExportColumn>, root: String, zone: ZoneId = ZoneId.systemDefault()): String =
        when (format) {
            ExportFormat.CSV -> csv(rows, columns, root, zone)
            ExportFormat.TREE -> tree(rows, columns, root, zone)
            ExportFormat.JSON -> json(rows, columns, root, zone)
        }

    /** One line a row, a header first. A folder's path ends in "/", so a folder and a file never read alike. */
    fun csv(rows: List<ExportRow>, columns: Set<ExportColumn>, root: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val cols = ExportColumn.entries.filter { it in columns }
        val sb = StringBuilder()
        val head = ArrayList<String>()
        for (c in cols) when (c) {
            ExportColumn.PATH -> head += "Path"
            ExportColumn.SIZE -> { head += "Bytes"; head += "Size" }
            ExportColumn.SHARE -> head += "% of its folder"
            ExportColumn.FILES -> head += "Files inside"
            ExportColumn.CHANGED -> head += "Last changed"
        }
        // Without Path a row would have no name: the name stands in.
        if (ExportColumn.PATH !in columns) head.add(0, "Name")
        sb.append(head.joinToString(",") { quote(it) }).append("\r\n")
        for (r in rows) {
            val cells = ArrayList<String>()
            if (ExportColumn.PATH !in columns) cells += r.name + if (r.isDir) "/" else ""
            for (c in cols) when (c) {
                ExportColumn.PATH -> cells += pathOf(r, root)
                ExportColumn.SIZE -> { cells += r.bytes.toString(); cells += humanSize(r.bytes) }
                ExportColumn.SHARE -> cells += percent(r.share)
                ExportColumn.FILES -> cells += if (r.isDir) r.files.toString() else ""
                ExportColumn.CHANGED -> cells += changed(r.changed, zone)
            }
            sb.append(cells.joinToString(",") { quote(it) }).append("\r\n")
        }
        return sb.toString()
    }

    /** RFC 4180: a field with a comma, a quote or a line break is quoted, its quotes doubled. */
    fun quote(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** The folder as `tree` draws it, each line its name and the columns' facts after two spaces. */
    fun tree(rows: List<ExportRow>, columns: Set<ExportColumn>, root: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val sb = StringBuilder()
        // Whether each row is the last of its folder: it draws └── rather than ├──, and no rail
        // runs down past it to the rows below.
        val last = BooleanArray(rows.size)
        for (i in rows.indices) {
            val lv = rows[i].level
            var j = i + 1
            while (j < rows.size && rows[j].level > lv) j++
            last[i] = j >= rows.size || rows[j].level < lv
        }
        // more[k]: the row open at level k has rows after it in its folder, so its rail continues.
        val more = ArrayList<Boolean>()
        for ((i, r) in rows.withIndex()) {
            while (more.size > r.level) more.removeAt(more.lastIndex)
            if (r.level == 0) {
                sb.append(if (ExportColumn.PATH in columns) "$root/" else r.name + "/")
            } else {
                for (k in 1 until r.level) sb.append(if (more[k]) "│   " else "    ")
                sb.append(if (last[i]) "└── " else "├── ")
                sb.append(r.name).append(if (r.isDir) "/" else "")
            }
            val facts = facts(r, columns, zone)
            if (facts.isNotEmpty()) sb.append("  ").append(facts)
            sb.append(NL)
            more += r.level > 0 && !last[i]
        }
        return sb.toString()
    }

    private fun facts(r: ExportRow, columns: Set<ExportColumn>, zone: ZoneId): String {
        val f = ArrayList<String>()
        if (ExportColumn.SIZE in columns) f += humanSize(r.bytes)
        if (ExportColumn.SHARE in columns && r.level > 0) f += percent(r.share) + "%"
        if (ExportColumn.FILES in columns && r.isDir) f += if (r.files == 1) "1 file" else "${r.files} files"
        if (ExportColumn.CHANGED in columns && r.changed > 0) f += changed(r.changed, zone)
        return f.joinToString("  ")
    }

    /** The folder as nested objects, a folder's contents in `children`. */
    fun json(rows: List<ExportRow>, columns: Set<ExportColumn>, root: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val sb = StringBuilder()
        // An object at level L is indented 4L; its fields and its `children` key 4L + 2; the
        // objects in that array 4(L + 1).
        fun close(from: Int, to: Int) {
            var lv = from
            while (lv > to) {
                sb.append(NL).append(pad(lv - 1)).append("  ]").append(NL).append(pad(lv - 1)).append('}')
                lv--
            }
        }
        for ((i, r) in rows.withIndex()) {
            if (i > 0) {
                val prev = rows[i - 1]
                if (r.level > prev.level) {
                    sb.append(',').append(NL).append(pad(prev.level)).append("  \"children\": [").append(NL)
                } else {
                    sb.append(NL).append(pad(prev.level)).append('}')
                    close(prev.level, r.level)
                    sb.append(',').append(NL)
                }
            }
            sb.append(pad(r.level)).append('{').append(NL)
            val fields = ArrayList<String>()
            fields += "\"name\": " + str(r.name)
            fields += "\"type\": " + str(if (r.isDir) "folder" else "file")
            if (ExportColumn.PATH in columns) fields += "\"path\": " + str(pathOf(r, root))
            if (ExportColumn.SIZE in columns) { fields += "\"bytes\": ${r.bytes}"; fields += "\"size\": " + str(humanSize(r.bytes)) }
            if (ExportColumn.SHARE in columns) fields += "\"percentOfFolder\": " + percent(r.share)
            if (ExportColumn.FILES in columns && r.isDir) fields += "\"files\": ${r.files}"
            if (ExportColumn.CHANGED in columns && r.changed > 0) fields += "\"changed\": " + str(changed(r.changed, zone))
            sb.append(fields.joinToString(",$NL") { pad(r.level) + "  " + it })
        }
        if (rows.isNotEmpty()) {
            val lv = rows.last().level
            sb.append(NL).append(pad(lv)).append('}')
            close(lv, 0)
        }
        sb.append(NL)
        return sb.toString()
    }

    private fun pad(level: Int) = "    ".repeat(level)

    /** A line break in the text tree and the JSON: `\n`, as both are read on any system. CSV's is `\r\n` (RFC 4180). */
    private const val NL = "\n"

    /** How many bytes [s] takes as UTF-8, counted without making the bytes. */
    fun utf8Size(s: CharSequence): Long {
        var n = 0L
        var i = 0
        while (i < s.length) {
            val c = s[i]
            n += when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> { i++; 4 }
                else -> 3
            }
            i++
        }
        return n
    }

    private fun str(s: String): String {
        val sb = StringBuilder("\"")
        for (ch in s) when {
            ch == '"' -> sb.append("\\\"")
            ch == '\\' -> sb.append("\\\\")
            ch == '\n' -> sb.append("\\n")
            ch == '\r' -> sb.append("\\r")
            ch == '\t' -> sb.append("\\t")
            ch < ' ' -> sb.append(String.format(Locale.US, "\\u%04x", ch.code))
            else -> sb.append(ch)
        }
        return sb.append('"').toString()
    }

    /** "disk-map-internal-2026-12-05.csv", with the folder's name when it is not the drive's top. */
    fun fileName(driveName: String, hereName: String?, format: ExportFormat, at: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val date = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US).format(Instant.ofEpochMilli(at).atZone(zone))
        val parts = listOfNotNull(slug(driveName.replace(Regex("""\s+storage$""", RegexOption.IGNORE_CASE), "")), hereName?.let(::slug))
            .filter { it.isNotEmpty() }
        return (listOf("disk-map") + parts + date).joinToString("-") + "." + format.ext
    }

    private fun slug(s: String): String = s.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "-").trim('-').take(40)

    /**
     * The depth's caption under the segments: what "3 levels" reaches, named by the biggest folder
     * here and the biggest one in it, and how many rows "every folder" writes.
     */
    fun depthCaption(depth: ExportDepth, rows: List<ExportRow>, everyRow: Int): String = when (depth) {
        ExportDepth.HERE -> "Only the rows on screen now."
        ExportDepth.THREE -> {
            val a = rows.firstOrNull { it.level == 1 && it.isDir }
            val b = a?.let { x -> rows.firstOrNull { it.level == 2 && it.isDir && it.rel.startsWith(x.rel + "/") } }
            when {
                a != null && b != null -> "${a.rel}, ${b.rel} and one level more."
                a != null -> "${a.rel}, what is in it and one level more."
                else -> "The rows here and two levels below them."
            }
        }
        ExportDepth.ALL -> "Every folder and file: ${about(everyRow)}."
    }

    /**
     * What Path's row shows beside it: how a path prints, from the deepest folder of the
     * three-level caption ("Internal storage/DCIM/Camera"), else the folder itself.
     */
    fun examplePath(rows: List<ExportRow>, root: String): String {
        val a = rows.firstOrNull { it.level == 1 && it.isDir } ?: return root
        val b = rows.firstOrNull { it.level == 2 && it.isDir && it.rel.startsWith(a.rel + "/") }
        return "$root/" + (b ?: a).rel
    }

    /** A row count as said before it is written: exact below a thousand, else two figures and "about". */
    fun about(n: Int): String {
        if (n < 1_000) return rowsWords(n)
        var unit = 1
        // steps of ten until it fits the chart
        while (n / unit >= 100) unit *= 10
        val rounded = ((n + unit / 2) / unit) * unit
        return "about ${MapFilter.count(rounded)} rows"
    }

    fun rowsWords(n: Int): String = if (n == 1) "1 row" else "${MapFilter.count(n)} rows"
}
