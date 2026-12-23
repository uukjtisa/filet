package dev.niccc2007.filet.desktop.mount.winfsp

/**
 * A phone's file names, as Windows can show them, and back.
 *
 * A phone allows `a:b?.txt` and a name ending in a dot or a space; Windows allows none of them and
 * would hide the file or refuse to open it. Each such character is shown as its stand-in in the
 * private-use block at U+F000, the mapping Windows' own Unix layers use, and turned back on the way
 * to the share. Every other name is untouched.
 */
internal object DriveNames {
    // windows can't have : in a name so we cheat
    private const val BASE = 0xF000
    private const val BAD = "\"*:<>?|\\"

    fun toWindows(name: String): String {
        val end = name.length - 1
        var out: StringBuilder? = null
        for (i in name.indices) {
            val c = name[i]
            if (c in BAD || c.code in 1..31 || (i == end && (c == '.' || c == ' '))) {
                val b = out ?: StringBuilder(name).also { out = it }
                b.setCharAt(i, (BASE + c.code).toChar())
            }
        }
        return out?.toString() ?: name
    }

    fun toShare(name: String): String {
        if (name.none { it.code in BASE + 1..BASE + 127 }) return name
        return String(CharArray(name.length) { i -> name[i].let { if (it.code in BASE + 1..BASE + 127) (it.code - BASE).toChar() else it } })
    }

    /** `\Photos\a.jpg` as its parts. Empty for the drive itself. */
    fun parts(path: String): List<String> = path.split('\\').filter { it.isNotEmpty() }.map(::toShare)

    /**
     * The drive's name on Windows' network, `\Filet\Honor X7d`: what Explorer falls back to when it
     * shows one, and what keeps two drives apart. [taken] are those in use.
     */
    fun prefix(label: String, taken: Set<String>): String {
        val clean = label.map { if (it in BAD || it == '/' || it.code < 32) ' ' else it }.joinToString("").trim().trimEnd('.').take(60).trim().ifEmpty { "Drive" }
        return generateSequence(1) { it + 1 }
            .map { if (it == 1) "\\Filet\\$clean" else "\\Filet\\$clean $it" }
            .first { p -> taken.none { it.equals(p, ignoreCase = true) } }
    }
}
