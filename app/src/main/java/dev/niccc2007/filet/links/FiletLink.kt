package dev.niccc2007.filet.links

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.json.JSONObject

/** How far a link may reach from the folder its file sits in. */
enum class LinkReach(val id: String) {
    /**
     * Only that folder and what is below it. The default: a folder of links keeps working wherever
     * it is moved, a network drive included, because nothing in it names anything above it.
     */
    INSIDE("inside"),

    /** Any place. Relative on the same drive, the drive and path on another. Can break if things move. */
    ANYWHERE("anywhere");

    companion object {
        fun of(id: String?): LinkReach? = entries.firstOrNull { it.id == id }
    }
}

/** What a link opens. */
enum class LinkKind(val id: String) {
    FOLDER("folder"),
    FILE("file"),

    /** A folder, with a search run in it: a saved search. */
    SEARCH("search");

    companion object {
        fun of(id: String?): LinkKind? = entries.firstOrNull { it.id == id }
    }
}

/**
 * A link file's content: what it opens and how it finds it.
 *
 * @param to where it points, from the folder the link file is in: `Filet/Received`, `../Music`,
 *   `.` for that folder itself, or a whole address (`smb:///nas/share/x`) for another drive.
 * @param id the index's id for the target, so a target moved or renamed is found again. Null where
 *   the index has none - a network drive.
 * @param was the address it last opened, for the line a broken link shows.
 * @param query for [LinkKind.SEARCH], what is searched for.
 * @param made when the link was made, for its details.
 * @param shown the name the link displays, apart from its file's name. Null shows the file's name
 *   without `.ft_lnk`, which is what every link written before this key shows.
 */
data class FiletLink(
    val kind: LinkKind,
    val reach: LinkReach,
    val to: String,
    val id: Long? = null,
    val was: String? = null,
    val query: String? = null,
    val made: Long = 0,
    val shown: String? = null,
)

/** What a link file's text turned out to be. */
sealed interface LinkText {
    /** Empty: a new link, not pointed anywhere yet. */
    data object Blank : LinkText

    /** Something, but not a link Filet wrote. */
    data object Unreadable : LinkText

    data class Read(val link: FiletLink) : LinkText
}

/**
 * The file format, and the names. Pure.
 *
 * Decision: JSON, written out on several lines. A link is an ordinary file everywhere but Filet,
 * and in Filet it can also be opened in the code editor; text a person can read and correct is
 * worth the hundred bytes it costs over anything denser.
 *
 * Decision: comment lines (`//`) above the JSON say what each key means, so a hand edit does not
 * need this file open beside it. That makes the text strict JSON no longer, and a Filet from
 * before this calls such a link unreadable. Accepted: a link is read by Filet, and what reads it
 * strips the comments first ([decode]). The alternative, a `"help"` key holding the same words,
 * keeps it JSON but puts prose inside the data and is rewritten on every save.
 */
object LinkFormat {
    const val EXT = "ft_lnk"
    const val SUFFIX = ".ft_lnk"
    const val VERSION = 1

    /** Kept short: a link is a few hundred bytes, and anything far past that is not one. */
    const val MAX_BYTES = 64 * 1024

    fun isLink(name: String): Boolean = name.length > SUFFIX.length && name.endsWith(SUFFIX, ignoreCase = true)

    fun isLink(node: VNode): Boolean = !node.isDir && isLink(node.name)

    /** The name a link shows once it points somewhere: its file name without `.ft_lnk`. */
    fun shownName(name: String): String = if (isLink(name)) name.dropLast(SUFFIX.length) else name

    /** A link file's name for [base], which may already end in `.ft_lnk`. */
    fun fileName(base: String): String {
        val stem = shownName(base.trim()).trim().ifEmpty { "Link" }
        return stem + SUFFIX
    }

    /** The first of `X.ft_lnk`, `X 2.ft_lnk`, … not in [taken], compared ignoring case. */
    fun unique(base: String, taken: Collection<String>): String {
        val lower = taken.map { it.lowercase() }.toSet()
        val first = fileName(base)
        if (first.lowercase() !in lower) return first
        val stem = shownName(first)
        var n = 2
        while ("$stem $n$SUFFIX".lowercase() in lower) n++
        return "$stem $n$SUFFIX"
    }

    /** The lines written above the JSON. [decode] skips every line starting with `//`. */
    val HEADER: List<String> = listOf(
        "// A Filet link. Filet opens it; to change it, hold it and choose Edit link,",
        "// or change the lines below by hand.",
        "// kind    folder, file, or search (a folder searched as it opens)",
        "// reach   inside: only inside the folder this file is in; anywhere: any place",
        "// to      where it points, from this file's folder: Filet/Received, ../Music,",
        "//         or a whole address on another drive (smb://nas/share/x)",
        "// search  the words searched for, when kind is search",
        "// shown   the name the link displays; leave it out to show the file's name",
        "// id, was, made  kept by Filet to find a moved target; leave them be",
    )

    fun encode(link: FiletLink): String {
        val o = JSONObject()
            .put("filet", "link")
            .put("version", VERSION)
            .put("kind", link.kind.id)
            .put("reach", link.reach.id)
            .put("to", link.to)
        link.query?.let { o.put("search", it) }
        link.shown?.let { o.put("shown", it) }
        link.id?.let { o.put("id", it) }
        link.was?.let { o.put("was", it) }
        if (link.made > 0) o.put("made", link.made)
        return HEADER.joinToString("\n", postfix = "\n") + o.toString(2) + "\n"
    }

    /** [text] without its `//` lines, whatever their indent. Strings in the JSON never start a line. */
    fun stripComments(text: String): String =
        text.lineSequence().filterNot { it.trimStart().startsWith("//") }.joinToString("\n")

    fun decode(raw: String): LinkText {
        // A file of comments and nothing else is as empty as a file of nothing.
        val text = stripComments(raw)
        if (text.isBlank()) return LinkText.Blank
        // it says .filetlink but it's lying
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return LinkText.Unreadable
        if (o.optString("filet") != "link") return LinkText.Unreadable
        val to = o.optString("to").trim()
        // Made by Filet and never pointed: as good as empty.
        if (to.isEmpty()) return LinkText.Blank
        val kind = LinkKind.of(o.optString("kind")) ?: return LinkText.Unreadable
        val reach = LinkReach.of(o.optString("reach")) ?: LinkReach.INSIDE
        return LinkText.Read(
            FiletLink(
                kind = kind,
                reach = reach,
                to = to,
                id = if (o.has("id")) o.optLong("id").takeIf { it > 0 } else null,
                was = o.optString("was").takeIf { it.isNotBlank() },
                query = o.optString("search").takeIf { it.isNotBlank() },
                made = o.optLong("made"),
                shown = o.optString("shown").trim().takeIf { it.isNotEmpty() },
            ),
        )
    }

    /**
     * A link to [target] for a file in [folder], or null where [reach] cannot get there: an
     * [LinkReach.INSIDE] link to something outside its folder.
     */
    fun make(
        folder: VPath,
        target: VPath,
        isDir: Boolean,
        reach: LinkReach,
        id: Long?,
        query: String?,
        now: Long,
        shown: String? = null,
    ): FiletLink? {
        // the target ran away
        val to = LinkPaths.toOf(folder, target, reach) ?: return null
        val q = query?.trim()?.takeIf { it.isNotEmpty() && isDir }
        return FiletLink(
            kind = when {
                q != null -> LinkKind.SEARCH
                isDir -> LinkKind.FOLDER
                else -> LinkKind.FILE
            },
            reach = reach,
            to = to,
            id = id,
            was = target.toString(),
            query = q,
            made = now,
            shown = shown?.trim()?.takeIf { it.isNotEmpty() },
        )
    }
}

/** How a link's `to` is written and read back. Pure. */
object LinkPaths {

    /**
     * The drive [p] is on, by the shape of its path: `/storage/emulated/0`, `/storage/1A2B-3C4D`,
     * or a network connection's own top. What decides whether a link to it can be relative.
     */
    fun driveOf(p: VPath): VPath {
        val seg = p.segments
        if (p.scheme == "local") {
            if (seg.size >= 3 && seg[0] == "storage" && seg[1] == "emulated") {
                return VPath.of("local", "/storage/emulated/${seg[2]}")
            }
            if (seg.size >= 2 && seg[0] == "storage" && seg[1] != "self" && seg[1] != "emulated") {
                return VPath.of("local", "/storage/${seg[1]}")
            }
            return VPath("local", "/")
        }
        return if (seg.isEmpty()) VPath(p.scheme, "/") else VPath.of(p.scheme, "/" + seg[0])
    }

    fun sameDrive(a: VPath, b: VPath): Boolean = a.scheme == b.scheme && driveOf(a) == driveOf(b)

    /** Whether a link file in [folder] may point at [target]. */
    fun allows(folder: VPath, target: VPath, reach: LinkReach): Boolean =
        reach == LinkReach.ANYWHERE || folder.contains(target)

    /**
     * [target] as a link in [folder] writes it, or null where [reach] cannot get there.
     *
     * Inside the folder: the path down from it. Elsewhere on the same drive: up with `..` and down
     * again, so the pair can move together. On another drive: the whole address, which is the only
     * thing that names it.
     */
    fun toOf(folder: VPath, target: VPath, reach: LinkReach): String? {
        if (folder.contains(target)) {
            return target.segments.drop(folder.segments.size).joinToString("/").ifEmpty { "." }
        }
        if (reach == LinkReach.INSIDE) return null
        if (sameDrive(folder, target)) {
            val a = folder.segments
            val b = target.segments
            var i = 0
            while (i < a.size && i < b.size && a[i] == b[i]) i++
            return (List(a.size - i) { ".." } + b.drop(i)).joinToString("/")
        }
        return target.toString()
    }

    /**
     * Where [link] lands from [folder], or null where it cannot be read or is not allowed to go:
     * an [LinkReach.INSIDE] link that climbs out of its folder, or a relative one that climbs off
     * its drive.
     */
    fun resolve(folder: VPath, link: FiletLink): VPath? {
        val to = link.to.trim()
        if (to.isEmpty()) return null
        if (to.contains("://")) {
            if (link.reach == LinkReach.INSIDE) return null
            return runCatching { VPath.parse(to) }.getOrNull()
        }
        if (to.startsWith("/")) return null
        val p = VPath.of(folder.scheme, folder.path.trimEnd('/') + "/" + to)
        if (link.reach == LinkReach.INSIDE && !folder.contains(p)) return null
        if (!sameDrive(folder, p)) return null
        return p
    }

    /**
     * A place as a link's sheets name it: inside the phone's own storage, the path from its top
     * (`Filet/Received`), or [top] for the top itself; anywhere else, the path.
     */
    fun where(p: VPath, top: String = "Internal storage"): String {
        val drive = driveOf(p)
        if (p.scheme == "local" && drive.path.startsWith("/storage/emulated/")) {
            return p.segments.drop(drive.segments.size).joinToString("/").ifEmpty { top }
        }
        return p.path.trim('/').ifEmpty { top }
    }
}
