package dev.niccc2007.filet.apk.manifest

/**
 * A manifest's decoded XML, read for the form: what it says, and every edit the form makes as a
 * function from text to text. The form, the Code tab and a workspace's AndroidManifest.xml all hold
 * the same thing, the text, so a change made in one is simply there in the others.
 *
 * Attributes are named with the prefix the text binds Android's namespace to (`android:` in every
 * manifest ARSCLib decodes, but a hand-written one may differ).
 */
internal class Manifest(val doc: XmlDoc) {
    val root: XmlEl = doc.root
    val ns: String = root.attrs.firstOrNull { it.name.startsWith("xmlns:") && it.value == ANDROID_NS }
        ?.name?.removePrefix("xmlns:") ?: "android"

    fun a(name: String) = "$ns:$name"

    val app: XmlEl? get() = root.kid("application")
    val sdk: XmlEl? get() = root.kid("uses-sdk")

    val packageName: String get() = root.value("package").orEmpty()
    val versionName: String? get() = root.value(a("versionName"))
    val versionCode: String? get() = root.value(a("versionCode"))
    val installLocation: Install get() = Install.of(root.value(a("installLocation")))
    val label: String? get() = app?.value(a("label"))

    fun sdkOf(which: Sdk): Int? = sdk?.value(a(which.attr))?.toIntOrNull()

    /** Read as Android reads it: the attribute when it is a plain true or false, else the default. */
    fun flag(f: Flag): Boolean = app?.value(a(f.attr))?.toBooleanStrictOrNull() ?: f.default(sdkOf(Sdk.TARGET) ?: sdkOf(Sdk.MIN) ?: 1)

    val permissions: List<Permission>
        get() = root.kids(*PERMISSION_TAGS).map { Permission(it.value(a("name")).orEmpty(), it.value(a("maxSdkVersion"))?.toIntOrNull(), it) }

    val features: List<Feature>
        get() = root.kids("uses-feature").map { el ->
            val name = el.value(a("name")) ?: el.value(a("glEsVersion"))?.let { "OpenGL ES " + glEs(it) } ?: "?"
            Feature(name, el.value(a("required"))?.toBooleanStrictOrNull() ?: true, el)
        }

    val components: List<Component>
        get() = app?.children.orEmpty().mapNotNull { el ->
            val kind = Component.Kind.of(el.name) ?: return@mapNotNull null
            val filters = el.kids("intent-filter")
            Component(
                kind = kind,
                name = el.value(a("name")).orEmpty(),
                exported = el.value(a("exported"))?.toBooleanStrictOrNull() ?: filters.isNotEmpty(),
                enabled = el.value(a("enabled"))?.toBooleanStrictOrNull() ?: true,
                launches = filters.any { launcherIn(it) },
                orientation = el.value(a("screenOrientation")),
                el = el,
            )
        }

    /** [f] has `action MAIN` and `category LAUNCHER`: the activity has an icon in the launcher. */
    fun launcherIn(f: XmlEl): Boolean =
        f.kids("action").any { it.value(a("name")) == MAIN } && f.kids("category").any { it.value(a("name")) == LAUNCHER }

    /** The full class name of [name] as Android reads it: `.Main` and `Main` are inside the package. */
    fun fullName(name: String): String = when {
        name.startsWith(".") -> packageName + name
        !name.contains('.') && name.isNotEmpty() -> "$packageName.$name"
        else -> name
    }

    enum class Install(val value: String?) {
        AUTO("auto"), PHONE("internalOnly"), SD_CARD("preferExternal");

        companion object {
            /** Android's default, with the attribute missing, is internal only. */
            fun of(v: String?): Install = entries.firstOrNull { it.value == v } ?: PHONE
        }
    }

    enum class Sdk(val attr: String) { MIN("minSdkVersion"), TARGET("targetSdkVersion"), MAX("maxSdkVersion") }

    enum class Flag(val attr: String, private val on: (target: Int) -> Boolean) {
        DEBUGGABLE("debuggable", { false }),
        ALLOW_BACKUP("allowBackup", { true }),
        CLEARTEXT("usesCleartextTraffic", { it < 28 }),
        LARGE_HEAP("largeHeap", { false }),
        TEST_ONLY("testOnly", { false }),
        LEGACY_STORAGE("requestLegacyExternalStorage", { false }),
        EXTRACT_NATIVE_LIBS("extractNativeLibs", { true });

        fun default(target: Int) = on(target)
    }

    class Permission(val name: String, val maxSdk: Int?, val el: XmlEl)
    class Feature(val name: String, val required: Boolean, val el: XmlEl)

    class Component(
        val kind: Kind,
        val name: String,
        val exported: Boolean,
        val enabled: Boolean,
        val launches: Boolean,
        val orientation: String?,
        val el: XmlEl,
    ) {
        enum class Kind(val tag: String) {
            ACTIVITY("activity"), ALIAS("activity-alias"), SERVICE("service"), RECEIVER("receiver"), PROVIDER("provider");

            companion object {
                fun of(tag: String) = entries.firstOrNull { it.tag == tag }
            }
        }
    }

    companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val MAIN = "android.intent.action.MAIN"
        const val LAUNCHER = "android.intent.category.LAUNCHER"
        val PERMISSION_TAGS = arrayOf("uses-permission", "uses-permission-sdk-23")

        fun of(text: String) = Manifest(XmlDoc.parse(text))

        /** How many things differ between [a] and [b], each field, flag, permission or component counted once. */
        fun changes(a: Manifest, b: Manifest): Int {
            var n = 0
            fun diff(x: Any?, y: Any?) { if (x != y) n++ }
            diff(a.packageName, b.packageName)
            diff(a.label, b.label)
            diff(a.versionName, b.versionName)
            diff(a.versionCode, b.versionCode)
            diff(a.installLocation, b.installLocation)
            Sdk.entries.forEach { diff(a.sdkOf(it), b.sdkOf(it)) }
            Flag.entries.forEach { diff(a.flag(it), b.flag(it)) }
            val pa = a.permissions.associate { it.name to it.maxSdk }
            val pb = b.permissions.associate { it.name to it.maxSdk }
            (pa.keys + pb.keys).forEach { k -> if (pa.containsKey(k) != pb.containsKey(k) || pa[k] != pb[k]) n++ }
            val fa = a.features.associate { it.name to it.required }
            val fb = b.features.associate { it.name to it.required }
            (fa.keys + fb.keys).forEach { k -> diff(fa[k], fb[k]) }
            val ca = a.components.associateBy { it.kind to a.fullName(it.name) }
            b.components.forEach { c ->
                val o = ca[c.kind to b.fullName(c.name)]
                if (o == null || o.exported != c.exported || o.enabled != c.enabled || o.launches != c.launches || o.orientation != c.orientation) n++
            }
            return n
        }

        /** The text of `@string/[name]` in a `res/values/strings.xml`, or null. */
        fun stringIn(stringsXml: String, ref: String): String? {
            val name = ref.removePrefix("@string/").takeIf { ref.startsWith("@string/") } ?: return null
            val m = Regex("<string\\s+name=\"" + Regex.escape(name) + "\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(stringsXml) ?: return null
            return XmlDoc.unescape(m.groupValues[1]).trim().removeSurrounding("\"")
        }

        private fun glEs(v: String): String {
            val n = (if (v.startsWith("0x")) v.drop(2).toIntOrNull(16) else v.toIntOrNull()) ?: return v
            return "${n shr 16}.${n and 0xffff}"
        }
    }
}

/**
 * The form's edits. Each takes the text and gives the new text, and leaves every character it
 * doesn't need to change as it was. An edit that can't apply (no `<application>` to put a flag on)
 * gives the text back unchanged.
 */
internal object ManifestEdits {

    fun setVersionName(text: String, v: String) = rootAttr(text, "versionName", v)
    fun setVersionCode(text: String, v: String) = rootAttr(text, "versionCode", v)

    fun setInstall(text: String, to: Manifest.Install): String = with(Manifest.of(text)) {
        // android has opinions about where things live
        doc.apply(if (to == Manifest.Install.PHONE) doc.removeAttr(root, a("installLocation")) else doc.setAttr(root, a("installLocation"), to.value!!))
    }

    /** An empty [v] takes the attribute away. */
    private fun rootAttr(text: String, name: String, v: String): String = with(Manifest.of(text)) {
        doc.apply(if (v.isEmpty()) doc.removeAttr(root, a(name)) else doc.setAttr(root, a(name), v))
    }

    /** A null [v] takes the attribute away; a `<uses-sdk>` is made for a value when there is none. */
    fun setSdk(text: String, which: Manifest.Sdk, v: Int?): String = with(Manifest.of(text)) {
        val el = sdk
        when {
            el != null && v == null -> doc.apply(doc.removeAttr(el, a(which.attr)))
            el != null -> doc.apply(doc.setAttr(el, a(which.attr), v.toString()))
            v == null -> text
            else -> doc.apply(doc.insertChild(root, "<uses-sdk ${a(which.attr)}=\"$v\"/>", first = true))
        }
    }

    fun setLabel(text: String, label: String): String = with(Manifest.of(text)) {
        val el = app ?: return text
        doc.apply(doc.setAttr(el, a("label"), label))
    }

    fun setFlag(text: String, f: Manifest.Flag, on: Boolean): String = with(Manifest.of(text)) {
        val el = app ?: return text
        doc.apply(doc.setAttr(el, a(f.attr), on.toString()))
    }

    fun removePermission(text: String, name: String): String = with(Manifest.of(text)) {
        doc.apply(permissions.filter { it.name == name }.map { doc.removeEl(it.el) })
    }

    /** [names] asked for, each on a line after the last permission asked for already. */
    fun addPermissions(text: String, names: Collection<String>): String = with(Manifest.of(text)) {
        val have = permissions.map { it.name }.toSet()
        val add = names.filter { it.isNotBlank() && it !in have }.distinct()
        if (add.isEmpty()) return text
        val xml = add.joinToString("\n") { "<uses-permission ${a("name")}=\"${XmlDoc.escape(it, '"')}\"/>" }
        doc.apply(doc.insertChild(root, xml, after = permissions.lastOrNull()?.el ?: sdk, first = permissions.isEmpty() && sdk == null))
    }

    /** A permission the form took away, back as it was written: [source] is its element from the text as opened. */
    fun restorePermission(text: String, source: String): String = with(Manifest.of(text)) {
        doc.apply(doc.insertChild(root, source, after = permissions.lastOrNull()?.el ?: sdk, first = permissions.isEmpty() && sdk == null))
    }

    /** Asked for only up to Android API [max]; null asks for it on every version. */
    fun setPermissionMax(text: String, name: String, max: Int?): String = with(Manifest.of(text)) {
        doc.apply(
            permissions.filter { it.name == name }.map {
                if (max == null) doc.removeAttr(it.el, a("maxSdkVersion")) else doc.setAttr(it.el, a("maxSdkVersion"), max.toString())
            }.filterNotNull(),
        )
    }

    fun setFeatureRequired(text: String, name: String, required: Boolean): String = with(Manifest.of(text)) {
        doc.apply(features.filter { it.name == name }.map { doc.setAttr(it.el, a("required"), required.toString()) })
    }

    fun setExported(text: String, kind: Manifest.Component.Kind, name: String, on: Boolean) =
        componentAttr(text, kind, name, "exported", on.toString())

    fun setEnabled(text: String, kind: Manifest.Component.Kind, name: String, on: Boolean) =
        componentAttr(text, kind, name, "enabled", on.toString())

    /** A null [orientation] lets the activity turn with the phone's setting. */
    fun setOrientation(text: String, kind: Manifest.Component.Kind, name: String, orientation: String?) =
        componentAttr(text, kind, name, "screenOrientation", orientation)

    private fun componentAttr(text: String, kind: Manifest.Component.Kind, name: String, attr: String, v: String?): String =
        with(Manifest.of(text)) {
            val c = components.firstOrNull { it.kind == kind && it.name == name } ?: return text
            doc.apply(if (v == null) doc.removeAttr(c.el, a(attr)) else doc.setAttr(c.el, a(attr), v))
        }

    /**
     * The activity gets an icon in the launcher, or loses it. Losing it takes the LAUNCHER category
     * out of the filter that has it, and the whole filter when MAIN and LAUNCHER were all it held.
     */
    fun setLaunches(text: String, kind: Manifest.Component.Kind, name: String, on: Boolean): String = with(Manifest.of(text)) {
        val c = components.firstOrNull { it.kind == kind && it.name == name } ?: return text
        if (c.launches == on) return text
        if (on) {
            val xml = "<intent-filter>\n    <action ${a("name")}=\"${Manifest.MAIN}\"/>\n    <category ${a("name")}=\"${Manifest.LAUNCHER}\"/>\n</intent-filter>"
            return doc.apply(doc.insertChild(c.el, xml, first = true))
        }
        doc.apply(
            c.el.kids("intent-filter").filter { launcherIn(it) }.map { f ->
                val only = f.children.all {
                    (it.name == "action" && it.value(a("name")) == Manifest.MAIN) || (it.name == "category" && it.value(a("name")) == Manifest.LAUNCHER)
                }
                if (only) doc.removeEl(f) else doc.removeEl(f.kids("category").first { it.value(a("name")) == Manifest.LAUNCHER })
            },
        )
    }
}
