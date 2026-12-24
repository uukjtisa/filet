package dev.niccc2007.filet.handlers

/**
 * The editors that save through [SaveChoice], each with its own When saving. The big-file mode
 * is the text editor's: one editor in two sizes, so one choice. Picture edits and turns are the
 * picture editor's.
 *
 * Decision: the choice is per editor, not per file and not one for the whole app. A choice
 * remembered for every file would replace a file in an editor where that was never meant (a
 * byte edit in the hex editor saved over an executable because the text editor's notes are set
 * to replace); per file is a setting nobody finds again. One per editor is set once and is right
 * for what that editor is used for.
 */
enum class SaveEditor(val key: String, val word: String) {
    TEXT("text", "Text editor"),
    HEX("hex", "Hex editor"),
    PICTURE("picture", "Picture editor"),
    MARKS("marks", "Highlights"),
}

/** What Save does in an editor. [ASK] is the menu, and the default. */
enum class SaveWay(val label: String, val short: String) {
    ASK("Ask each time", "Ask"),
    REPLACE("Replace the file", "Replace"),
    NEW("Save as new", "Save as new"),
    ;

    companion object {
        /** A stored name back to its way; anything unknown, or nothing, is [ASK]. */
        fun parse(raw: String?): SaveWay = entries.firstOrNull { it.name == raw } ?: ASK
    }
}

/**
 * What one tap on Save does. Pure, because it decides whether a file is overwritten.
 *
 * Decision: a remembered Replace that cannot replace now - nothing has changed, the folder cannot
 * be written to, or the format cannot be written back - opens the menu, never something else
 * silently. The menu says why Replace is missing and still offers Save as new; quietly saving a
 * new file instead would put a copy somewhere nobody asked for.
 */
object SavePlan {

    enum class Step { MENU, REPLACE, NEW }

    // three ways to save. people still lose files
    fun of(way: SaveWay, canReplace: Boolean): Step = when (way) {
        SaveWay.ASK -> Step.MENU
        SaveWay.REPLACE -> if (canReplace) Step.REPLACE else Step.MENU
        SaveWay.NEW -> Step.NEW
    }

    /**
     * What the picture viewer's "Edit here" says it leads to. Bug identified here: it always said
     * "Saved as a copy.", which a remembered Replace made untrue; it now names the remembered way,
     * and nothing when Save asks.
     */
    fun editHereDetail(way: SaveWay): String = "Crop, draw, turn, resize." + when (way) {
        SaveWay.ASK -> ""
        SaveWay.REPLACE -> " Replaces the file."
        SaveWay.NEW -> " Saved as a copy."
    }

    /** The word after an editor's choice is remembered: "Text editor: always replace". */
    fun rememberedWord(editor: SaveEditor, way: SaveWay): String = when (way) {
        SaveWay.ASK -> "${editor.word}: asks each time"
        SaveWay.REPLACE -> "${editor.word}: always replace"
        SaveWay.NEW -> "${editor.word}: always save as new"
    }
}
