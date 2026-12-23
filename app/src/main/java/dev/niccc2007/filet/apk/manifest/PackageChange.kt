package dev.niccc2007.filet.apk.manifest

/**
 * The manifest's package changed, and with it what has to match it.
 *
 * Android tells apps apart by package, so a new one installs beside the original with its own data.
 * Three things break if only the `package` attribute moves:
 * - **class names written short** (`.MainActivity`) are read inside the package, so they would point
 *   into the new one, where the code isn't. They are written out in full first;
 * - **provider authorities** are unique on the phone, so the copy's would clash with the original's
 *   and Android refuses the install;
 * - **permissions the app declares for itself** are the same: two apps can't declare one name.
 *
 * The code inside keeps its names: only the manifest changes, so nothing is rebuilt.
 */
internal object PackageChange {

    /** What [apply] renames to match, to say before it is done. */
    data class Plan(val authorities: Int, val permissions: Int)

    /** Why [pkg] can't be a package name, or null when it can. */
    fun refuse(pkg: String): String? = when {
        pkg.isBlank() -> "Type a package name."
        !pkg.contains('.') -> "A package has at least two parts, like com.example."
        pkg.split('.').any { it.isEmpty() } -> "A part of the name is empty."
        pkg.split('.').any { !it.first().isLetter() } -> "Each part starts with a letter."
        pkg.any { !(it.isLetterOrDigit() || it == '_' || it == '.') || it.code > 127 } -> "Only letters, digits, _ and dots."
        else -> null
    }

    fun plan(text: String, to: String): Plan = with(Manifest.of(text)) {
        // remember who you used to be
        val old = packageName
        Plan(
            authorities = providers().sumOf { el -> el.value(a("authorities")).orEmpty().split(';').count { moves(it, old) } },
            permissions = declared().count { moves(it.value(a("name")).orEmpty(), old) },
        )
    }

    /** [text] with its package [to], everything above renamed to match, and the label [label] when it's given. */
    fun apply(text: String, to: String, label: String? = null): String {
        val m = Manifest.of(text)
        val old = m.packageName
        if (old == to && label == null) return text
        val renamed = m.declared().mapNotNull { it.value(m.a("name")) }.filter { moves(it, old) }.toSet()
        val splices = ArrayList<Splice>()
        fun walk(el: XmlEl) {
            for (attr in el.attrs) {
                val v = attr.value
                val now = when {
                    el === m.root && attr.name == "package" -> to
                    attr.name in m.classAttrs() && el.name in CLASS_HOLDERS -> m.fullName(v)
                    attr.name == m.a("authorities") && el.name == "provider" ->
                        v.split(';').joinToString(";") { if (moves(it, old)) to + it.removePrefix(old) else it }
                    attr.name in m.permissionAttrs() && v in renamed -> to + v.removePrefix(old)
                    // permissions named after the package. of course
                    attr.name == m.a("name") && el.name in PERMISSION_NAMED && v in renamed -> to + v.removePrefix(old)
                    attr.name == m.a("label") && el.name == "application" && label != null -> label
                    else -> v
                }
                if (now != v) splices += m.doc.setAttr(el, attr.name, now)
            }
            el.children.forEach(::walk)
        }
        walk(m.root)
        var out = m.doc.apply(splices)
        if (label != null && m.label == null) out = ManifestEdits.setLabel(out, label)
        return out
    }

    private fun moves(name: String, old: String) = name == old || name.startsWith("$old.")

    private fun Manifest.providers() = app?.kids("provider").orEmpty()
    private fun Manifest.declared() = root.kids("permission", "permission-group", "permission-tree")
    private fun Manifest.classAttrs() = setOf(a("name"), a("targetActivity"), a("backupAgent"), a("manageSpaceActivity"), a("parentActivityName"))
    private fun Manifest.permissionAttrs() = setOf(a("permission"), a("readPermission"), a("writePermission"), a("permissionGroup"))

    /** The elements whose class-name attributes are read inside the package. */
    private val CLASS_HOLDERS = setOf("application", "activity", "activity-alias", "service", "receiver", "provider", "instrumentation")

    /** Elements whose own name is a permission's. */
    private val PERMISSION_NAMED = setOf("permission", "permission-group", "permission-tree", "uses-permission", "uses-permission-sdk-23")
}
