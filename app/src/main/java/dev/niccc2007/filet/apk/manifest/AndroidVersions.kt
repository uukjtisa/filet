package dev.niccc2007.filet.apk.manifest

/** The Android version an API level is, the way people know it ("Android 8.0" for 26). */
internal object AndroidVersions {
    private val names = arrayOf(
        "", "1.0", "1.1", "1.5", "1.6", "2.0", "2.0.1", "2.1", "2.2", "2.3", "2.3.3",
        "3.0", "3.1", "3.2", "4.0", "4.0.3", "4.1", "4.2", "4.3", "4.4", "4.4W",
        "5.0", "5.1", "6.0", "7.0", "7.1", "8.0", "8.1", "9", "10", "11",
        "12", "12L", "13", "14", "15", "16",
    )

    /** "Android 8.0", or "API 40" for a level this list doesn't know yet. */
    fun name(api: Int): String = names.getOrNull(api)?.takeIf { it.isNotEmpty() }?.let { "Android $it" } ?: "API $api"
}
