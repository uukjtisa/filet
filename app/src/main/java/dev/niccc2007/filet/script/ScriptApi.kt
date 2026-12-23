package dev.niccc2007.filet.script

/**
 * One call a script can make, as the reference page, the AI prompt and the editor's suggestions
 * all show it.
 *
 * @param table the global table it lives in, or "" for a global of its own.
 * @param args what goes between the brackets, as a person reads it. Null for a value, which is
 *   read rather than called (`paths.download`).
 * @param needs the header line it depends on, when there is one: the reason a call is refused is
 *   the first thing anyone writing a script needs to know about it.
 */
data class ApiEntry(
    val table: String,
    val name: String,
    val args: String?,
    val returns: String,
    val doc: String,
    val example: String,
    val needs: String = "",
) {
    val qualified: String get() = if (table.isEmpty()) name else "$table.$name"
    val isValue: Boolean get() = args == null

    /** How it is written in a script: `fs.list(path)`, or `paths.download`. */
    val call: String get() = if (args == null) qualified else "$qualified($args)"
}

/**
 * The whole scripting surface, written down once.
 *
 * Decision: one list rather than a doc page, a prompt and a completion table each kept by hand.
 * Three copies of an API drift the first time a call is added to one of them; this way a call is
 * added here or it does not exist anywhere a person can see it, and `ScriptApiTest` fails the
 * build when this list and what the engine actually installs disagree.
 */
object ScriptApi {

    /** The tables, in the order the reference page shows them, with a line on each. */
    val TABLES: List<Pair<String, String>> = listOf(
        "fs" to "Files and folders. The only way a script reaches storage, and every call is checked against the header.",
        "paths" to "Where the usual folders are, so a script need not spell them out.",
        "filet" to "Filet itself: a message, a notification, a file opened, a folder gone to, a share, the clipboard.",
        "ui" to "Asking you something while the script runs. The clock stops while it waits for you.",
        "io" to "The terminal: text written to it without a line break, and a line typed into it.",
        "net" to "The internet: a page fetched, data sent, a file downloaded, the web searched. Needs -- @network true.",
        "zip" to "Archives: listed, extracted and made. Every format Filet opens; zip and the tar family to make.",
        "media" to "What a photo, a video or a song says about itself: when it was taken, its size, its length, its title.",
        "store" to "Values a script keeps between runs, in Filet's own storage. No header line needed.",
        "json" to "Reading and writing JSON text.",
        "" to "Globals.",
    )

    // every function. i typed all of these
    val ENTRIES: List<ApiEntry> = listOf(
        // ── fs ──
        ApiEntry("fs", "list", "path", "array of entries", "The folder's contents. Each entry is { name, path, dir, size, mtime, ext }.",
            "for _, e in ipairs(fs.list(paths.download)) do print(e.name) end", "@read"),
        ApiEntry("fs", "stat", "path", "entry or nil", "One entry, the same shape as fs.list gives, or nil when nothing is there.",
            "local e = fs.stat(p)\nif e then print(e.size) end", "@read"),
        ApiEntry("fs", "exists", "path", "boolean", "Whether anything is there.", "if not fs.exists(dir) then fs.mkdir(dir) end", "@read"),
        ApiEntry("fs", "isdir", "path", "boolean", "Whether it is a folder.", "if fs.isdir(p) then print(\"folder\") end", "@read"),
        ApiEntry("fs", "size", "path", "number", "Its size in bytes, -1 when unknown.", "print(fs.size(p))", "@read"),
        ApiEntry("fs", "read", "path", "string", "The file's text. Up to 8 MB; a larger file is an error, not a crash.", "local text = fs.read(p)", "@read"),
        ApiEntry("fs", "write", "path, text", "true", "Replaces the file with the text, creating it if it is not there.",
            "fs.write(fs.join(paths.download, \"note.txt\"), \"hello\")", "@write"),
        ApiEntry("fs", "append", "path, text", "true", "Adds the text to the end of the file.", "fs.append(log, os.date() .. \"\\n\")", "@write"),
        ApiEntry("fs", "mkdir", "path", "true", "Makes a folder.", "fs.mkdir(fs.join(paths.download, \"Sorted\"))", "@write"),
        ApiEntry("fs", "delete", "path", "true", "Deletes a file, or a folder and everything in it: to the bin where its drive has one, as every delete in Filet.", "fs.delete(p)", "@write"),
        ApiEntry("fs", "rename", "path, newName", "true", "A new name in the same folder: a name, not a path.", "fs.rename(p, \"old \" .. fs.name(p))", "@write"),
        ApiEntry("fs", "copy", "from, intoFolder", "true", "Copies into a folder, keeping the name.", "fs.copy(p, paths.documents)", "@read + @write"),
        ApiEntry("fs", "move", "from, intoFolder", "true", "Moves into a folder. Needs @write on both sides, since the original goes.", "fs.move(p, fs.join(root, \"jpg\"))", "@write"),
        ApiEntry("fs", "find", "root, pattern, depth", "array of entries", "Everything under root whose name matches the pattern: * for any run of characters, ? for one. Case does not matter. Depth defaults to 8.",
            "for _, e in ipairs(fs.find(paths.dcim, \"*.mp4\")) do print(e.path) end", "@read"),
        ApiEntry("fs", "walk", "root, depth, fn", "number visited", "Calls fn(entry) for everything under root, folders included.",
            "fs.walk(paths.download, 4, function(e) print(e.path) end)", "@read"),
        ApiEntry("fs", "type", "path", "table or nil",
            "What the file is, from its first bytes where they say and its name where they do not: { kind, mime, ext, by, agrees }. " +
                "kind is image, video, audio, document, code, text, archive, package, dex, binary, folder or other; by is \"content\" or \"name\"; " +
                "agrees is false when the bytes and the name disagree, a photo saved as .bin for instance.",
            "local t = fs.type(p)\nif t.kind == \"image\" and not t.agrees then print(\"misnamed\", p) end", "@read"),
        ApiEntry("fs", "total", "path", "bytes, files, whole",
            "Everything under a folder added up: its size in bytes and how many files. whole is false when the folder was too big to count to the end, and the figures are a floor. A file gives its own size.",
            "local bytes, files = fs.total(paths.download)\nprint(files .. \" files\", bytes)", "@read"),
        ApiEntry("fs", "hash", "path, algorithm", "string", "The file's checksum in hex: \"sha256\" (the default), \"sha1\" or \"md5\". Reads the whole file.",
            "print(fs.hash(p, \"md5\"))", "@read"),
        ApiEntry("fs", "join", "folder, name", "path", "A path inside a folder, with the separator handled.", "local p = fs.join(paths.download, \"a.txt\")"),
        ApiEntry("fs", "parent", "path", "path or nil", "The folder it is in.", "print(fs.parent(p))"),
        ApiEntry("fs", "name", "path", "string", "The last part of the path.", "print(fs.name(p))"),
        ApiEntry("fs", "ext", "path", "string", "The extension in lower case without the dot, \"\" when there is none.", "if fs.ext(p) == \"jpg\" then end"),

        // ── paths ──
        ApiEntry("paths", "internal", null, "path", "Internal storage, all of it.", "print(paths.internal)"),
        ApiEntry("paths", "download", null, "path", "The Download folder.", "fs.list(paths.download)"),
        ApiEntry("paths", "documents", null, "path", "The Documents folder.", "fs.list(paths.documents)"),
        ApiEntry("paths", "pictures", null, "path", "The Pictures folder.", "fs.list(paths.pictures)"),
        ApiEntry("paths", "dcim", null, "path", "The DCIM folder, where cameras save.", "fs.list(paths.dcim)"),
        ApiEntry("paths", "camera", null, "path", "DCIM/Camera.", "fs.list(paths.camera)"),
        ApiEntry("paths", "screenshots", null, "path", "Pictures/Screenshots.", "fs.list(paths.screenshots)"),
        ApiEntry("paths", "music", null, "path", "The Music folder.", "fs.list(paths.music)"),
        ApiEntry("paths", "movies", null, "path", "The Movies folder.", "fs.list(paths.movies)"),
        ApiEntry("paths", "recordings", null, "path", "The Recordings folder.", "fs.list(paths.recordings)"),

        // ── filet ──
        ApiEntry("filet", "toast", "text", "nothing", "A short message, on a card.", "filet.toast(\"Done: \" .. n .. \" files\")"),
        ApiEntry("filet", "open", "path", "nothing", "Opens a file in Filet's viewer for it, or a folder in the list.", "filet.open(fs.join(paths.download, \"report.pdf\"))", "@read"),
        ApiEntry("filet", "go", "folder", "nothing", "The list goes to the folder.", "filet.go(paths.download)", "@read"),
        ApiEntry("filet", "share", "path or array of paths", "nothing", "Opens the share sheet for them.", "filet.share({ a, b })", "@read"),
        ApiEntry("filet", "copy", "text", "nothing", "Puts the text on the clipboard.", "filet.copy(fs.hash(p))"),
        ApiEntry("filet", "notify", "title, text", "boolean",
            "A notification, which stays when the screen is gone: for a long run, or one started from a shortcut. One per script; " +
                "the next replaces it. False when notifications are off for Filet.",
            "filet.notify(\"Sorted\", n .. \" photos moved\")"),
        ApiEntry("filet", "refresh", "", "nothing", "Reads the open folders again. Filet also does this when the script ends.", "filet.refresh()"),

        // ── ui ──
        ApiEntry("ui", "confirm", "text, title", "boolean", "A yes or no question. False when it is dismissed.",
            "if ui.confirm(\"Delete \" .. n .. \" files?\") then end"),
        ApiEntry("ui", "ask", "question, default", "string or nil", "A line of text typed in, or nil when it is dismissed.",
            "local name = ui.ask(\"Folder name\", \"Sorted\")"),
        ApiEntry("ui", "choose", "title, options", "number or nil", "One of the options, by its position from 1, or nil when it is dismissed.",
            "local i = ui.choose(\"Sort by\", { \"Type\", \"Month\" })"),
        ApiEntry("ui", "pickfile", "title", "path or nil", "One file, chosen in Filet's own picker. The script may read it, and change it with @pick write.",
            "local p = ui.pickfile(\"Choose a photo\")", "@pick"),
        ApiEntry("ui", "pickfiles", "title", "array of paths", "Several files, chosen in Filet's own picker. Empty when it is dismissed.",
            "for _, p in ipairs(ui.pickfiles(\"Files to rename\")) do end", "@pick"),
        ApiEntry("ui", "pickfolder", "title", "path or nil", "A folder, chosen in Filet's own picker, granted with everything in it.",
            "local dir = ui.pickfolder(\"Sort which folder?\")", "@pick"),

        // ── io ──
        ApiEntry("io", "write", "...", "nothing", "Text in the terminal with no line break after it: a prompt, or a line built in pieces.",
            "io.write(\"Folder name: \")"),
        ApiEntry("io", "read", "format", "string, number or nil",
            "A line typed into the terminal. \"n\" reads it as a number, \"L\" keeps its line break. Nil when it is dismissed. The clock stops while it waits.",
            "io.write(\"How many? \")\nlocal n = io.read(\"n\")"),

        // ── net ──
        ApiEntry("net", "get", "url, headers", "body, status",
            "Fetches the page or data at the address: its body as text, and the status. A status of 400 or more is not an error, so check it. headers is an optional table. Up to 8 MB; use net.download for files.",
            "local body, status = net.get(\"https://example.com\")\nif status == 200 then print(#body) end", "@network true"),
        ApiEntry("net", "post", "url, body, type, headers", "body, status",
            "Sends the body - JSON, a form - and gives back the reply as net.get does. type is the body's type, plain text when left out.",
            "local reply = net.post(url, json.encode(t), \"application/json\")", "@network true"),
        ApiEntry("net", "download", "url, intoFolder, name, headers", "path or nil, status",
            "Saves what is at the address into a folder, under the name given or the server's. Nil and the status when it fails; nothing half-written is left behind. Stop and the time limit reach it mid-download.",
            "local p = net.download(url, paths.download)\nif p then filet.open(p) end", "@network true + @write"),
        ApiEntry("net", "search", "query, count", "array of results",
            "Searches the web through DuckDuckGo, with no account and no key. Each result is { title, url, snippet }. count defaults to 10, at most 30.",
            "for _, r in ipairs(net.search(\"lua string patterns\")) do print(r.title, r.url) end", "@network true"),
        ApiEntry("net", "encode", "text", "string", "The text as it goes inside an address, spaces and all. Needs no network.",
            "net.get(\"https://example.com/?q=\" .. net.encode(q))"),

        // ── zip ──
        ApiEntry("zip", "list", "archive", "array of entries",
            "What is inside, folders included: each entry is { name, path, dir, size, mtime, ext, inner }, where inner is its path inside the archive. " +
                "fs.read reads a member's path. The archive must be on this phone's storage.",
            "for _, e in ipairs(zip.list(p)) do print(e.inner, e.size) end", "@read"),
        ApiEntry("zip", "extract", "archive, intoFolder", "folder, files",
            "Extracts into a new folder named after the archive inside intoFolder, numbered when the name is taken, as Filet's Extract does. " +
                "Gives the new folder's path and how many files. A failure leaves nothing half-extracted.",
            "local dir = zip.extract(p, paths.download)\nfilet.go(dir)", "@read + @write"),
        ApiEntry("zip", "make", "paths, archive", "archive, files",
            "Makes an archive of a file, a folder or an array of them. Its name says the type: .zip, .tar, .tar.gz, .tar.bz2 or .tar.xz. " +
                "Refuses a name that is already there. A failure leaves no half archive.",
            "zip.make({ a, b }, fs.join(paths.download, \"photos.zip\"))", "@read + @write"),

        // ── media ──
        ApiEntry("media", "info", "path", "table or nil",
            "{ kind, mime, width, height, taken, takenText, camera, duration, title, artist, album, tags }, each one present when the file says it. " +
                "taken is when a photo or video was taken, in seconds as os.time gives them; duration is in seconds; tags holds every tag by name.",
            "local m = media.info(p)\nif m.taken then print(os.date(\"%Y-%m\", m.taken)) end", "@read"),

        // ── store ──
        ApiEntry("store", "get", "key", "value or nil", "What this script kept under the key on an earlier run, or nil.",
            "local runs = (store.get(\"runs\") or 0) + 1"),
        ApiEntry("store", "set", "key, value", "nothing",
            "Keeps a string, number, boolean or table under the key for the next run; nil forgets it. Up to 256 KB a script.",
            "store.set(\"runs\", runs)"),

        // ── json ──
        ApiEntry("json", "encode", "value", "string", "A table, string, number or boolean as JSON text. A table with keys 1 to n is an array.",
            "fs.write(p, json.encode({ count = n, names = list }))"),
        ApiEntry("json", "decode", "text", "value", "JSON text as a table, string, number or boolean. null becomes nil.",
            "local data = json.decode(fs.read(p))"),

        // ── globals ──
        ApiEntry("", "print", "...", "nothing", "A line in the terminal. Several values are separated by tabs.", "print(\"moved\", n)"),
        ApiEntry("", "sleep", "milliseconds", "nothing", "Waits. Counts towards the time limit, and Stop still stops it.", "sleep(500)"),
        ApiEntry("", "input", "prompt", "string or nil",
            "Prints the prompt and reads a line typed into the terminal, as Python's input does. Nil when it is dismissed. The clock stops while it waits.",
            "local name = input(\"Your name: \")"),
        ApiEntry("", "args", null, "array of strings", "What the script was started with, if anything.", "print(args[1])"),
    )

    /** Standard Lua that still works, for the editor's suggestions: name to what it takes. */
    val LUA_STANDARD: List<Pair<String, String>> = listOf(
        "string.byte" to "s, i", "string.char" to "...", "string.find" to "s, pattern", "string.format" to "fmt, ...",
        "string.gmatch" to "s, pattern", "string.gsub" to "s, pattern, repl", "string.len" to "s", "string.lower" to "s",
        "string.match" to "s, pattern", "string.rep" to "s, n", "string.reverse" to "s", "string.sub" to "s, i, j",
        "string.upper" to "s",
        "table.concat" to "t, sep", "table.insert" to "t, value", "table.remove" to "t, pos", "table.sort" to "t, comp",
        "table.unpack" to "t",
        "math.abs" to "x", "math.ceil" to "x", "math.floor" to "x", "math.max" to "x, ...", "math.min" to "x, ...",
        "math.random" to "m, n", "math.sqrt" to "x", "math.fmod" to "x, y", "math.huge" to "", "math.pi" to "",
        "os.time" to "t", "os.date" to "format, time", "os.clock" to "", "os.difftime" to "t2, t1",
        "pairs" to "t", "ipairs" to "t", "tostring" to "v", "tonumber" to "v, base", "type" to "v", "pcall" to "fn, ...",
        "error" to "message", "select" to "n, ...", "next" to "t, key", "assert" to "v, message",
        "setmetatable" to "t, mt", "getmetatable" to "t", "rawget" to "t, k", "rawset" to "t, k, v",
    )

    fun of(table: String): List<ApiEntry> = ENTRIES.filter { it.table == table }

    /** Names a table holds, for the test that keeps this list and the engine in step. */
    fun names(table: String): Set<String> = of(table).mapTo(HashSet()) { it.name }

    /**
     * The API as the AI prompt states it: every call with what it returns, grouped by table, in
     * one fenced block a model can read as a signature list.
     */
    fun reference(): String = buildString {
        for ((table, about) in TABLES) {
            val rows = of(table)
            if (rows.isEmpty()) continue
            appendLine(if (table.isEmpty()) "### Globals" else "### `$table` - $about")
            appendLine()
            // line them up so it looks professional
            val width = rows.maxOf { it.call.length }.coerceAtMost(34)
            for (e in rows) {
                append("    ").append(e.call.padEnd(width)).append("  -> ").append(e.returns)
                if (e.needs.isNotEmpty()) append("   [needs ").append(e.needs).append(']')
                appendLine()
                append("    ").append(" ".repeat(width)).append("     ").appendLine(e.doc)
            }
            appendLine()
        }
    }.trimEnd()
}
