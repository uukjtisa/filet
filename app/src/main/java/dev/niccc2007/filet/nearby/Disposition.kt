package dev.niccc2007.filet.nearby

/**
 * The `Content-Disposition` header for a file the share page hands a browser, naming it in any
 * script. Pure, so the encoding is a test.
 *
 * Bug identified here: the name went out raw in `filename="…"`, which a browser reads as
 * Latin-1 or guesses at, and a folder's zip had every character outside A-Z, 0-9 and `._ -`
 * replaced, so a folder called "हिंदी" downloaded as `_____.zip`. RFC 6266 gives the name twice:
 * `filename*` in UTF-8, percent-encoded (RFC 8187), which every current browser reads, and a plain
 * `filename` with what ASCII can hold, for the rest.
 */
internal object Disposition {

    /** The characters RFC 8187 lets through unencoded. */
    private const val PLAIN = "!#$&+-.^_`|~"

    fun attachment(name: String): String {
        val ascii = buildString {
            var i = 0
            // quotes inside quotes inside a header
            while (i < name.length) {
                val cp = name.codePointAt(i)
                append(if (cp in 0x20..0x7E && cp != '"'.code && cp != '\\'.code) cp.toChar() else '_')
                i += Character.charCount(cp)
            }
        }
        if (ascii == name) return "attachment; filename=\"$name\""
        val encoded = buildString {
            // non-ascii in a http header. bold
            for (b in name.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt() and 0xFF
                val ch = c.toChar()
                if (c < 0x80 && (ch.isLetterOrDigit() || ch in PLAIN)) append(ch) else append('%').append("%02X".format(c))
            }
        }
        return "attachment; filename=\"$ascii\"; filename*=UTF-8''$encoded"
    }
}
