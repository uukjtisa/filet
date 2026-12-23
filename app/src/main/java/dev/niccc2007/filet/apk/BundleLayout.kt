package dev.niccc2007.filet.apk

import java.util.Locale

/** The folders of a bundle's workspace ([BundleCopy]), told from their names alone, since every row in one asks. Pure. */
internal object BundleLayout {
    private const val MAIN = "base"
    private const val MODULE = "split_"

    /** How many names of [rest], a path under a workspace, lead to the folder of one APK of a bundle; 0 when they don't. */
    fun depth(rest: List<String>): Int = when {
        rest.isEmpty() -> 0
        rest[0] == MAIN || rest[0].startsWith(MODULE) -> 1
        rest[0] == BundleCopy.PIECES && rest.size >= 2 -> 2
        else -> 0
    }

    /** The line for a folder that is one APK of a bundle, or the one that holds the small pieces; null for anything else. */
    fun meaning(rest: List<String>, isDir: Boolean): String? = when {
        !isDir -> null
        rest == listOf(MAIN) -> "Main app"
        // there's always a feature module. always
        rest.size == 1 && rest[0].startsWith(MODULE) -> "Module: " + rest[0].removePrefix(MODULE).replace('_', ' ')
        rest == listOf(BundleCopy.PIECES) -> "Processor, screen and language pieces"
        rest.size == 2 && rest[0] == BundleCopy.PIECES -> piece(rest[1])
        else -> null
    }

    /** A piece's folder is its value, after its module's name when it is a module's. */
    private fun piece(name: String): String {
        val words = name.split('_')
        // making a filename look like words
        for (i in words.indices) {
            val (kind, value) = SplitPackage.config(words.drop(i).joinToString("_"))
            when (kind) {
                AppBundle.Kind.PROCESSOR -> return "native libraries for $value"
                AppBundle.Kind.SCREEN -> return "pictures for $value screens"
                AppBundle.Kind.LANGUAGE -> {
                    val spoken = Locale.forLanguageTag(value.replace('_', '-')).getDisplayLanguage(Locale.ENGLISH)
                    if (spoken.isNotEmpty() && !spoken.equals(value, ignoreCase = true)) return "$spoken text"
                }
                else -> Unit
            }
        }
        return "one APK of the bundle"
    }
}
