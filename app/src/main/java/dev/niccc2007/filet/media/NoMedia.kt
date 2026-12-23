package dev.niccc2007.filet.media

/**
 * Whether gallery and music apps can see what is in a folder: the `.nomedia` rule, as Android's
 * media provider applies it.
 *
 * A folder holding a file named `.nomedia` is hidden from every gallery and music app, and so is
 * everything under it. So is a folder whose name starts with a dot. That much is old and
 * well known. What is not is the exceptions, which decide whether "Hide from gallery apps" can
 * keep its word, so they are copied from the media provider's own source
 * (`FileUtils.isDirectoryHidden`, Android 11 and later):
 *
 *  - a `.nomedia` at the top of a volume is ignored, and the provider deletes it;
 *  - so is one in a standard folder directly under the top (DCIM, Pictures, Download, Music and
 *    the rest of [STANDARD]), in DCIM/Camera, and in a Screenshots folder at the top or in a
 *    standard folder.
 *
 * Bug identified here, before it was written: without those, Hide on Download would write a
 * `.nomedia`, say "Hidden", and the provider would delete the file a moment later.
 *
 * Before Android 11 the scanner had none of the exceptions; [modern] says which rules apply.
 *
 * Pure: the folders and whether each holds a `.nomedia` are read by the caller, through the VFS.
 */
object NoMedia {

    /** The marker file's name. */
    const val MARKER = ".nomedia"

    /**
     * The standard folders, by the names Android gives them. A `.nomedia` directly in one of
     * them is ignored. Compared without case, as the provider does.
     */
    val STANDARD = listOf(
        "Music", "Podcasts", "Ringtones", "Alarms", "Notifications", "Pictures", "Movies",
        "Download", "DCIM", "Documents", "Audiobooks", "Recordings",
    )

    /** The top of a volume: `/storage/emulated/0`, `/storage/1A2B-3C4D`. The provider's own pattern. */
    private val TOP = Regex("""^/storage/(emulated/\d+(?=/|$)|(?!self(?:/|$)|emulated(?:/|$))[^/]+)""")

    /** One folder from the top of the volume down: its path, and whether it holds a [MARKER]. */
    data class Folder(val path: String, val marked: Boolean) {
        val name: String get() = path.substringAfterLast('/')
    }

    /** Why something is hidden. */
    enum class Why {
        /** A `.nomedia` in [Seen.Hidden.by]. Showing that folder again takes it away. */
        MARKER,

        /** [Seen.Hidden.by]'s name starts with a dot. Only a rename changes that. */
        DOT,
    }

    sealed interface Seen {
        /** Gallery apps see it. [canHide]: a `.nomedia` written here would be kept. */
        data class Shown(val canHide: Boolean) : Seen

        /** Hidden by [by], a folder (or the file itself, for a name starting with a dot). */
        data class Hidden(val by: String, val why: Why) : Seen
    }

    /**
     * Every folder from the top of [path]'s volume down to [path] itself, top first, or null
     * when [path] is not on a volume the media index covers.
     */
    fun chain(path: String): List<String>? {
        val clean = path.trimEnd('/')
        val top = TOP.find(clean)?.value ?: return null
        val out = mutableListOf(top)
        // build the chain of folders one slash at a time
        clean.removePrefix(top).split('/').filter { it.isNotEmpty() }.forEach { out += out.last() + "/" + it }
        return out
    }

    /**
     * Whether a `.nomedia` in the folder at [index] of [chain] would be honoured: false at the
     * top and in the folders the provider keeps visible.
     */
    fun honoured(chain: List<String>, index: Int, modern: Boolean): Boolean {
        if (!modern) return true
        // the root can't be hidden. think about it
        if (index == 0) return false
        val names = chain.drop(1).take(index).map { it.substringAfterLast('/') }
        val name = names.last()
        val standardTop = names.size == 1 && STANDARD.any { it.equals(name, ignoreCase = true) }
        val camera = names.size == 2 && names[0].equals("DCIM", true) && name.equals("Camera", true)
        val screenshots = name.equals("Screenshots", true) &&
            (names.size == 1 || (names.size == 2 && STANDARD.any { it.equals(names[0], ignoreCase = true) }))
        return !(standardTop || camera || screenshots)
    }

    /**
     * Whether gallery apps see the folder at the end of [chain], which runs from the top of its
     * volume down to it.
     *
     * A dot anywhere wins over a marker, because showing a folder cannot undo a name. Among
     * several of a kind, the one nearest the top is named: taking away any lower one would
     * leave it hidden.
     */
    fun folder(chain: List<Folder>, modern: Boolean): Seen {
        if (chain.isEmpty()) return Seen.Shown(canHide = false)
        val paths = chain.map { it.path }
        chain.drop(1).firstOrNull { it.name.startsWith(".") }?.let { return Seen.Hidden(it.path, Why.DOT) }
        chain.withIndex().firstOrNull { (i, f) -> f.marked && honoured(paths, i, modern) }
            ?.let { return Seen.Hidden(it.value.path, Why.MARKER) }
        return Seen.Shown(canHide = honoured(paths, chain.lastIndex, modern))
    }

    /**
     * Whether gallery apps see a file named [name] in the folder at the end of [chain]. Hidden
     * when its folder is, or when its own name starts with a dot.
     */
    fun file(chain: List<Folder>, name: String, modern: Boolean): Seen =
        when (val f = folder(chain, modern)) {
            is Seen.Hidden -> f
            is Seen.Shown ->
                if (name.startsWith(".")) Seen.Hidden((chain.lastOrNull()?.path ?: "") + "/" + name, Why.DOT)
                else Seen.Shown(canHide = false)
        }

    /** [path] from the top of its volume, `Pictures/Old`, for saying where without the noise. */
    fun shortPath(path: String): String {
        val top = TOP.find(path.trimEnd('/'))?.value ?: return path
        return path.trimEnd('/').removePrefix(top).trimStart('/').ifEmpty { path.substringAfterLast('/') }
    }
}
