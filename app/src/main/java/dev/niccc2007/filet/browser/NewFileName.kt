package dev.niccc2007.filet.browser

/**
 * The name New file makes (#88): what was typed, with the suggested ending added only when the
 * typed name carries none of its own.
 *
 * Decision: one field, with the ending as a faint suggestion at its end, rather than a separate
 * type picker. A name typed with its own ending ("build.gradle.kts", ".bashrc") is made exactly as
 * typed, so the field is a plain name field for anyone who knows endings; a bare name gets the
 * suggested one, so nobody makes a file with no type by accident. The alternative, a required
 * type list, fails the first group: it puts a step between them and a name they already know.
 *
 * Only text-shaped types are offered. The file is made empty, and an empty .docx or .png is a
 * broken file rather than a new one.
 */
object NewFileName {

    /** One choice in the ending's list: a type by its name, for whoever doesn't know endings. */
    data class Type(val label: String, val ending: String)

    val TYPES = listOf(
        Type("Text", ".txt"),
        Type("Markdown", ".md"),
        Type("JSON", ".json"),
        Type("Web page", ".html"),
        Type("Table", ".csv"),
        Type("Script", ".sh"),
    )

    /** What the field suggests before anything is chosen. */
    const val DEFAULT = ".txt"

    /**
     * Whether [typed] carries its own ending, so the suggestion steps aside. Any dot counts: a dot
     * typed is an ending being typed, and a dot file (".bashrc") is a name that wants nothing
     * added.
     */
    fun ownEnding(typed: String): Boolean = typed.trim().contains('.')

    /** The name the file is made with. */
    fun of(typed: String, ending: String): String {
        // spaces at the end. every time
        val name = typed.trim()
        return if (name.isEmpty() || ownEnding(name)) name else name + ending
    }
}
