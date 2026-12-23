package dev.niccc2007.filet.apk

/**
 * What a bundle Filet writes says about itself, so other installers can read it. Pure text, so each
 * shape is a test.
 *
 * Decision: `.apks` as SAI writes it for an app made of several APKs, since it is the simplest and
 * the only one with a description from its maker; `.xapk` for an app with game data, since its
 * manifest says where that goes. `.apkm` is read and never written: it carries APKMirror's signature.
 */
object BundleWrite {

    /** One APK of the app: [file] as it is named in the bundle, [split] its split name, null for the main one. */
    data class Apk(val file: String, val split: String?, val size: Long)

    /** A game data file: [name], going to [target] under internal storage. */
    data class Obb(val name: String, val target: String, val size: Long)

    data class App(
        val packageName: String,
        val label: String,
        val versionName: String,
        val versionCode: Long,
        val minSdk: Int,
        val targetSdk: Int,
        val apks: List<Apk>,
        val obbs: List<Obb> = emptyList(),
    )

    /** What an app is saved as: one APK as it is, several as `.apks`, any game data as `.xapk`. */
    fun type(apks: Int, gameData: Boolean): String = when {
        gameData -> "xapk"
        apks > 1 -> "apks"
        else -> "apk"
    }

    /** The files that describe [app] in a bundle of [type], by name. */
    fun details(app: App, type: String, at: Long): Map<String, String> = when (type) {
        "apks" -> mapOf(
            "meta.sai_v1.json" to obj(
                "package" to app.packageName, "label" to app.label, "version_name" to app.versionName,
                "version_code" to app.versionCode, "export_timestamp" to at,
            ),
            "meta.sai_v2.json" to obj(
                "meta_version" to 2, "package" to app.packageName, "label" to app.label,
                "version_name" to app.versionName, "version_code" to app.versionCode, "export_timestamp" to at,
                "min_sdk" to app.minSdk, "target_sdk" to app.targetSdk, "split_apk" to (app.apks.size > 1),
                "backup_components" to listOf(Raw(obj("type" to "apk_files", "size" to app.apks.sumOf { it.size }))),
            ),
        )
        "xapk" -> mapOf(
            "manifest.json" to obj(
                "xapk_version" to 2, "package_name" to app.packageName, "name" to app.label,
                // Text, as the files in the wild have them, and as readers expect them.
                "version_code" to app.versionCode.toString(), "version_name" to app.versionName,
                "min_sdk_version" to app.minSdk.toString(), "target_sdk_version" to app.targetSdk.toString(),
                "total_size" to app.apks.sumOf { it.size } + app.obbs.sumOf { it.size },
                "split_configs" to app.apks.mapNotNull { it.split },
                "split_apks" to app.apks.map { Raw(obj("file" to it.file, "id" to (it.split ?: "base"))) },
                "expansions" to app.obbs.map { Raw(obj("file" to it.target, "install_location" to "EXTERNAL_STORAGE", "install_path" to it.target)) },
            ),
        )
        else -> emptyMap()
    }

    private class Raw(val json: String)

    private fun obj(vararg of: Pair<String, Any>): String = of.joinToString(",", "{", "}") { (k, v) -> text(k) + ":" + value(v) }

    private fun value(v: Any): String = when (v) {
        is Raw -> v.json
        is Number, is Boolean -> v.toString()
        is List<*> -> v.joinToString(",", "[", "]") { value(it!!) }
        else -> text(v.toString())
    }

    /** An app's name is any text its author chose: quotes, line breaks and control characters included. */
    private fun text(s: String): String = buildString {
        append('"')
        // json escaping by hand. living the dream
        for (c in s) when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c == '\n' -> append("\\n")
            c < ' ' || c == '\u2028' || c == '\u2029' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }
}
