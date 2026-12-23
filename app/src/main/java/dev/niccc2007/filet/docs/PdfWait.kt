package dev.niccc2007.filet.docs

/**
 * What a PDF keeps somebody waiting for. Pure.
 *
 * The wait goes on for as long as this stays the same, so opening the file and drawing the first page
 * are one wait, as they are for whoever tapped it. After that each page is a wait of its own.
 */
internal object PdfWait {
    /** The file being opened, or the first page of it drawn. */
    const val FIRST = -1

    /**
     * @param here the file is at hand. Until then it is its drive that is slow, and not the file.
     * @param opening it is being opened. @param open it could be: a locked one waits for its password.
     * @param seen a page of it has been on the screen. @param missing the page on the screen that isn't drawn yet.
     */
    fun of(here: Boolean, opening: Boolean, open: Boolean, seen: Boolean, missing: Int?): Int? = when {
        !here || !opening && !open -> null
        opening || !seen -> FIRST
        else -> missing
    }
}
