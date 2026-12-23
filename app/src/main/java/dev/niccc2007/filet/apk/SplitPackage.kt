package dev.niccc2007.filet.apk

import java.util.Locale

/** The phone a bundle is read for. [abis] and [languages] are in its own order of preference. */
data class BundlePhone(val sdk: Int, val abis: List<String>, val density: String, val languages: List<String>)

/**
 * An `.xapk`, `.apkm` or `.apks`, read: every APK in it and what each one is ([BundleReader.read]).
 *
 * @param pieces the APKs that belong to this app, the main one first. Never empty.
 * @param gameData its OBB files. They are not APKs and are never merged.
 * @param icon the entry holding its picture, or null when only the main APK has one.
 */
data class AppBundle(
    val type: String,
    val packageName: String,
    val versionCode: Long,
    val pieces: List<Piece>,
    val gameData: List<GameData> = emptyList(),
    val icon: String? = null,
    /** It held several builds of the app, made by bundletool, and [pieces] is the one for this phone. */
    val oneBuild: Boolean = false,
) {
    enum class Kind { BASE, MODULE, PROCESSOR, SCREEN, LANGUAGE, OTHER }

    /**
     * One APK of it.
     *
     * @param entry its name inside the bundle, folders included: what to open it by.
     * @param split the name Android knows it by, null for the main APK.
     * @param module the feature module it is or belongs to, null for the main app.
     * @param value which processor (`arm64-v8a`), screen (`xxhdpi`) or language (`en`) it is for.
     * @param used this phone installs it.
     */
    data class Piece(
        val entry: String,
        val split: String?,
        val kind: Kind,
        val module: String?,
        val value: String?,
        val size: Long,
        val used: Boolean = false,
    ) {
        val fileName: String get() = entry.substringAfterLast('/')
    }

    /** An OBB. [target] is where the game looks for it, under internal storage; null when its place can't be told. */
    data class GameData(val entry: String, val size: Long, val target: String?)

    val base: Piece get() = pieces.first()

    /** The feature modules, without their processor, screen and language pieces. */
    val modules: List<Piece> get() = pieces.filter { it.kind == Kind.MODULE }

    /** What this phone installs, the main APK first. */
    val used: List<Piece> get() = pieces.filter { it.used }

    /** The processors it has pieces for. Empty says nothing: the main APK can carry its own libraries. */
    val processors: List<String> get() = pieces.filter { it.kind == Kind.PROCESSOR }.mapNotNull { it.value }.distinct()
}

/**
 * What each APK in a bundle is, and which of them a phone installs. Pure, so it is tested off a phone.
 *
 * Getting the choice wrong does not fail at install time. It **succeeds**, and the app then crashes on
 * launch with a native library missing, or comes up in the wrong language. So:
 *
 * - **What a piece is comes from its manifest**, not its file name. Bug identified here: names were
 *   read, and every store names pieces its own way (`split_config.x86_64.apk`, `base-x86_64.apk`).
 *   The name is only the fallback for a piece whose manifest can't be read.
 * - **Each module gets its own pieces.** Bug identified here: one processor piece was taken for the
 *   whole bundle, so a feature module was installed without its native libraries.
 * - **One processor for the whole app.** Android runs an app as one, so a module can't be given
 *   another than the main app's.
 * - **Density is nearest, never dropped**, and a language nobody asked for falls back to English.
 * - **Anything unrecognised is installed.** A few spare kilobytes cost less than a missing piece.
 */
object SplitPackage {

    /** What an APK's manifest says about its place in a bundle. */
    data class Manifest(
        val packageName: String?,
        val versionCode: Long,
        val split: String?,
        val feature: Boolean,
        val configForSplit: String?,
    )

    /** An APK found in a bundle; [manifest] null when it couldn't be read. */
    data class Found(val entry: String, val size: Long, val manifest: Manifest?)

    private val DENSITIES = listOf("ldpi", "mdpi", "tvdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
    private val DPI = mapOf("ldpi" to 120, "mdpi" to 160, "tvdpi" to 213, "hdpi" to 240, "xhdpi" to 320, "xxhdpi" to 480, "xxxhdpi" to 640)

    /** Android's processor names by how split names write them, since a split name can't hold a hyphen. */
    private val ABIS = listOf("arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86", "mips64", "mips", "riscv64")
        .associateBy { it.replace('-', '_') }

    /** Texture formats, which look like languages: `atc` is not one. */
    private val TEXTURES = setOf("atc", "astc", "latc", "etc1", "etc2", "pvrtc", "s3tc", "dxt1", "3dc", "paletted", "etc1_rgb8")

    /** The codes Java kept for three languages, by the ones used now: a bundle can hold either, or both. */
    private val OLD_CODES = mapOf("in" to "id", "iw" to "he", "ji" to "yi")

    /** Whether [name] is a bundle by its ending. */
    fun isSplitBundle(name: String): Boolean = BundleRoute.isBundle(name)

    fun languageCode(tag: String): String {
        val c = tag.lowercase(Locale.ROOT).split('-', '_').first()
        // old codes for old countries
        return OLD_CODES[c] ?: c
    }

    /** What `config.` is followed by: its kind and value. */
    internal fun config(raw: String): Pair<AppBundle.Kind, String> {
        val v = raw.lowercase(Locale.ROOT)
        ABIS[v.replace('-', '_')]?.let { return AppBundle.Kind.PROCESSOR to it }
        if (v in DENSITIES) return AppBundle.Kind.SCREEN to v
        // is this a language or did someone sneeze
        if (v !in TEXTURES && Regex("[a-z]{2,3}([-_][a-z0-9]+)*").matches(v)) return AppBundle.Kind.LANGUAGE to v
        return AppBundle.Kind.OTHER to v
    }

    /** The split name a file name stands for, for a piece whose manifest can't be read. Null for the main APK. */
    private fun splitByName(entry: String): String? {
        val leaf = entry.substringAfterLast('/').let { if (it.endsWith(".apk", true)) it.dropLast(4) else it }
        return when {
            leaf.startsWith("split_") -> leaf.removePrefix("split_")
            leaf.startsWith("config.") -> leaf
            ".config." in leaf -> "config." + leaf.substringAfter(".config.")
            // bundletool: base-master, base-arm64_v8a, maps-master, maps-xxhdpi.
            entry.startsWith("splits/") && '-' in leaf -> {
                val module = leaf.substringBefore('-').takeIf { it != "base" }
                val what = leaf.substringAfter('-').takeIf { it != "master" }
                listOfNotNull(module, what?.let { "config.$it" }).joinToString(".").ifEmpty { null }
            }
            else -> null
        }
    }

    private fun piece(f: Found): AppBundle.Piece {
        val m = f.manifest
        val split = if (m != null) m.split else splitByName(f.entry)
        if (split == null) return AppBundle.Piece(f.entry, null, AppBundle.Kind.BASE, null, null, f.size)
        val at = if (split.startsWith("config.")) 0 else split.indexOf(".config.").let { if (it < 0) -1 else it + 1 }
        if (at < 0 || m?.feature == true) return AppBundle.Piece(f.entry, split, AppBundle.Kind.MODULE, split, null, f.size)
        val (kind, value) = config(split.substring(at + "config.".length))
        val module = m?.configForSplit?.takeIf { it.isNotEmpty() } ?: split.take((at - 1).coerceAtLeast(0)).takeIf { it.isNotEmpty() }
        return AppBundle.Piece(f.entry, split, kind, module, value, f.size)
    }

    /**
     * The pieces of the app in [found], each marked with whether [phone] installs it, the main APK
     * first. Empty when there is no main APK.
     *
     * An APK of another app (a bundle can carry one it depends on) is not a piece. Two under one
     * split name are two builds of the same piece, which Android refuses together: the shorter path
     * is kept, which is the build for the widest range of phones where a store numbers the others.
     */
    fun pieces(found: List<Found>, phone: BundlePhone): List<AppBundle.Piece> {
        val order = compareBy<Found>({ it.entry.length }, { it.entry })
        val bases = found.filter { piece(it).kind == AppBundle.Kind.BASE }
        val base = bases.sortedWith(order).let { all ->
            all.firstOrNull { it.entry.substringAfterLast('/').equals("base.apk", true) }
                ?: all.firstOrNull { it.manifest?.packageName != null && it.entry.substringAfterLast('/') == it.manifest.packageName + ".apk" }
                // bundletool numbers its builds for newer Android, so the plain name is the safe one.
                ?: all.firstOrNull { it.entry.startsWith("splits/") }
                ?: all.maxByOrNull { it.size }
        } ?: return emptyList()
        val pkg = base.manifest?.packageName
        val rest = found.sortedWith(order)
            .filter { it !in bases && (pkg == null || it.manifest?.packageName == null || it.manifest.packageName == pkg) }
            .map(::piece)
            .distinctBy { it.split }
        return choose(listOf(piece(base)) + rest, phone)
            .sortedWith(compareBy({ it.kind != AppBundle.Kind.BASE }, { it.kind != AppBundle.Kind.MODULE }, { it.kind }, { it.module.orEmpty() }, { it.value.orEmpty() }))
    }

    private fun choose(all: List<AppBundle.Piece>, phone: BundlePhone): List<AppBundle.Piece> {
        val used = HashSet<AppBundle.Piece>()
        used += all.filter { it.kind == AppBundle.Kind.BASE || it.kind == AppBundle.Kind.MODULE || it.kind == AppBundle.Kind.OTHER }

        // The first processor of the phone's that every module with native code has, else the first any has.
        val native = all.filter { it.kind == AppBundle.Kind.PROCESSOR }
        val per = native.groupBy { it.module }.values
        val abi = phone.abis.firstOrNull { a -> per.all { m -> m.any { it.value == a } } }
            ?: phone.abis.firstOrNull { a -> native.any { it.value == a } }
        used += native.filter { it.value == abi }

        val want = phone.languages.map(::languageCode)
        for (mine in all.groupBy { it.module }.values) {
            nearest(mine.filter { it.kind == AppBundle.Kind.SCREEN }, phone.density)?.let { used += it }
            val spoken = mine.filter { it.kind == AppBundle.Kind.LANGUAGE }
            used += spoken.filter { languageCode(it.value!!) in want }.ifEmpty {
                spoken.filter { languageCode(it.value!!) == "en" }.ifEmpty { spoken.take(1) }
            }
        }
        return all.map { it.copy(used = it in used) }
    }

    /** The closest density, the sharper of two as close: shrinking a picture looks better than stretching one. */
    private fun nearest(screens: List<AppBundle.Piece>, want: String): AppBundle.Piece? {
        val dpi = DPI[want] ?: 480
        return screens.minWithOrNull(compareBy({ kotlin.math.abs(DPI.getValue(it.value!!) - dpi) }, { -DPI.getValue(it.value!!) }))
    }

    /**
     * Where the OBB at [entry] goes, under internal storage: `Android/obb/<package>/<its name>`.
     * Null when it names another app's folder, so a bundle can't write into somebody else's.
     */
    fun obbTarget(entry: String, packageName: String): String? {
        val leaf = entry.substringAfterLast('/')
        val folder = entry.substringBeforeLast('/', "").substringAfterLast("Android/obb/", "")
        val named = Regex("""^(?:main|patch)\.\d+\.(.+)\.obb$""", RegexOption.IGNORE_CASE).find(leaf)?.groupValues?.get(1)
        // no owner. no mercy
        val owner = folder.ifEmpty { named ?: return null }
        if (owner != packageName || leaf.isEmpty() || leaf == ".." || '\\' in leaf) return null
        return "Android/obb/$packageName/$leaf"
    }

    /** A piece in words: "Main app", "Processor: arm64-v8a", "Language: German · offline maps". */
    fun title(p: AppBundle.Piece, locale: Locale = Locale.ENGLISH): String {
        val module = p.module?.replace('_', ' ')
        val said = when (p.kind) {
            AppBundle.Kind.BASE -> return "Main app"
            AppBundle.Kind.MODULE -> return "Module: $module"
            AppBundle.Kind.PROCESSOR -> "Processor: ${p.value}"
            AppBundle.Kind.SCREEN -> "Screen: ${p.value}"
            AppBundle.Kind.LANGUAGE -> "Language: " + Locale.forLanguageTag(p.value!!.replace('_', '-')).getDisplayName(locale).ifEmpty { p.value }
            AppBundle.Kind.OTHER -> "Other: ${p.value ?: p.split}"
        }
        return if (module == null) said else "$said · $module"
    }
}
