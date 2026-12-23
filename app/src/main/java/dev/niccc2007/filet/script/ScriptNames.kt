package dev.niccc2007.filet.script

/**
 * A script's file is named after the script.
 *
 * Bug identified here: files were named `s` and a timestamp (`s1731412345678.lua`) while the list
 * showed the `@name` line, so the Scripts folder could not be matched against the list - a file
 * that looked like nothing in particular, beside a list of names. Now a script's file carries its
 * name from the start, a rename changes both, and an old timestamp file is renamed once. Pure.
 */
object ScriptNames {
    // old names looked like license plates
    private val LEGACY = Regex("""s\d{10,}""")
    private val BAD = Regex("""[\\/:*?"<>|\u0000-\u001f]""")

    /** Whether [id] is one of the old timestamp names. */
    fun isLegacy(id: String): Boolean = LEGACY.matches(id)

    /** [name] as a file name, without the extension: the characters no file system takes are dropped. */
    fun fileName(name: String): String {
        // clean the name. people put slashes in it
        val clean = name.replace(BAD, " ").replace(Regex("""\s+"""), " ").trim().trim('.').take(MAX)
        return clean.ifEmpty { "Script" }
    }

    /** [base], or "[base] 2", "[base] 3"… - the first that is not [taken], whatever its case. */
    fun unique(base: String, taken: Set<String>): String {
        val lower = taken.mapTo(HashSet()) { it.lowercase() }
        if (base.lowercase() !in lower) return base
        var n = 2
        while ("$base $n".lowercase() in lower) n++
        return "$base $n"
    }

    /**
     * [source] with its `-- @name` line saying [name]: the first one replaced, or a new one put
     * at the top when there is none. Nothing else in the file changes.
     */
    fun withName(source: String, name: String): String {
        val lines = source.lines()
        for ((i, raw) in lines.withIndex()) {
            val t = raw.trim()
            if (t.isNotEmpty() && !t.startsWith("--")) break
            val body = t.removePrefix("--").trim()
            if (body.startsWith("@name")) {
                val indent = raw.substringBefore("--")
                val gap = Regex("""@name(\s+)""").find(raw)?.groupValues?.get(1) ?: "    "
                return (lines.take(i) + "$indent-- @name$gap$name" + lines.drop(i + 1)).joinToString("\n")
            }
        }
        return "-- @name    $name\n$source"
    }

    private const val MAX = 80
}
