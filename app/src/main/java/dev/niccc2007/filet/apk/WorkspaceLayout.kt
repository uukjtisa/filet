package dev.niccc2007.filet.apk

/**
 * Where each part of an APK sits in its workspace, and how to tell what was changed there. Pure, so
 * the layout and the count of changed files are tested off a phone.
 *
 * The layout is apktool's, the one APK editors share, so a folder opened here reads the way a guide
 * for any of them says it should:
 * ```
 * AndroidManifest.xml          the manifest, as text
 * res/                         the resources, as text where they are XML
 * smali, smali_classes2 ...    one folder per dex
 * lib/ kotlin/ META-INF/ ...   everything else, as it is in the APK
 * unknown/                     an APK file whose name one of the above already takes
 * resources/package_2 ...      a second resource package, which a few apps carry
 * .filet/                      what the workspace was made from
 * ```
 */
object WorkspaceLayout {
    const val MANIFEST = "AndroidManifest.xml"
    const val RES = "res"
    const val PACKAGES = "resources"
    const val UNKNOWN = "unknown"
    const val META = ".filet"

    // smali_classes47. seen it. hated it
    private val SMALI = Regex("smali(_.+)?")

    /**
     * What an entry at the top of a workspace holds: the line its row shows in place of its date
     * and size. [decoded] false is a workspace laid out raw, whose manifest and res/ are still
     * compiled, so they are not called text.
     */
    fun meaning(name: String, isDir: Boolean, decoded: Boolean = true): String = when {
        isDir && name == META -> "Filet's records"
        isDir && SMALI.matches(name) -> (if (name == "smali") "classes" else name.removePrefix("smali_")) + ".dex"
        decoded && !isDir && name == MANIFEST -> "readable text"
        decoded && isDir && name == RES -> "layouts, strings, pictures · as text"
        decoded && isDir && name == PACKAGES -> "more resource packages · as text"
        isDir && name == UNKNOWN -> "APK files whose names are taken here"
        isDir && name == "lib" -> "native libraries"
        else -> "as in the APK"
    }

    /** The names the workspace keeps for itself at its top. */
    fun reserved(top: String): Boolean =
        top == MANIFEST || top == RES || top == PACKAGES || top == UNKNOWN || top == META || SMALI.matches(top)

    /**
     * Where an APK file that is neither code nor a resource goes: its own path, or under unknown/
     * when its first part is a name the workspace keeps. Bug avoided here: an APK can carry a plain
     * file named like one of those, and written at its own path it would land inside the code or
     * the resources and be packed as one of them.
     */
    fun placeRoot(name: String): String = if (reserved(name.substringBefore('/'))) "$UNKNOWN/$name" else name

    /** The APK name of a file added at [path] in the workspace. */
    fun apkNameOf(path: String): String = path.removePrefix("$UNKNOWN/")

    /** The resources' part of the workspace: what a build encodes again when any of it changed. */
    fun isResource(path: String): Boolean = path == MANIFEST || path.startsWith("$RES/") || path.startsWith("$PACKAGES/")

    /** A file inside a code folder. */
    fun isCode(path: String): Boolean = path.contains('/') && SMALI.matches(path.substringBefore('/'))

    /** A file as it was written: its size, its time, and its checksum. */
    data class Rec(val size: Long, val mtime: Long, val crc: Long)

    /** What differs from the workspace as it was made, each as a path inside it. */
    data class Changes(val changed: List<String>, val added: List<String>, val deleted: List<String>) {
        val all: List<String> get() = changed + added + deleted
        val count: Int get() = changed.size + added.size + deleted.size

        companion object {
            val NONE = Changes(emptyList(), emptyList(), emptyList())
        }
    }

    /**
     * What differs between [was], the workspace as it was made, and [now], the size and time of each
     * file there now. A file of the same size and time is the same. One of the same size and
     * another time is asked about by its checksum ([crc]), so a file opened and saved without a
     * change doesn't count as changed.
     */
    fun diff(was: Map<String, Rec>, now: Map<String, Pair<Long, Long>>, crc: (String) -> Long): Changes {
        val changed = ArrayList<String>()
        val added = ArrayList<String>()
        // spot the difference, adult edition
        for ((path, look) in now) {
            val rec = was[path]
            when {
                rec == null -> added += path
                rec.size != look.first -> changed += path
                rec.mtime == look.second -> Unit
                crc(path) != rec.crc -> changed += path
            }
        }
        return Changes(changed.sorted(), added.sorted(), was.keys.filter { it !in now }.sorted())
    }

    /** One line of the index: "size time crc path". The path goes last, since it may hold spaces. */
    fun line(path: String, rec: Rec): String = "${rec.size} ${rec.mtime} ${rec.crc} $path"

    fun parse(line: String): Pair<String, Rec>? {
        val p = line.split(' ', limit = 4)
        if (p.size != 4 || p[3].isEmpty()) return null
        val size = p[0].toLongOrNull() ?: return null
        val mtime = p[1].toLongOrNull() ?: return null
        val crc = p[2].toLongOrNull() ?: return null
        return p[3] to Rec(size, mtime, crc)
    }
}
