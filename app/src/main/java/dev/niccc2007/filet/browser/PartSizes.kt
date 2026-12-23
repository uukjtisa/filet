package dev.niccc2007.filet.browser

/**
 * The part sizes "Split into parts" offers, and the reading of a size typed by hand.
 *
 * Chosen for what people send things over rather than for round numbers: 5 and 10 MB fit the
 * smallest attachment limits and a slow upload that has to be resumable, 25 MB is a common mail
 * limit, 100 MB a common chat one, 700 MB a CD, 4 GB the largest file a FAT32 card will hold -
 * the one that catches people out with a phone's SD card. Anything else is typed.
 */
object PartSizes {

    // a megabyte. the real one
    private const val MB = 1024L * 1024

    val PRESETS: List<Pair<String, Long>> = listOf(
        "5 MB" to 5 * MB,
        "10 MB" to 10 * MB,
        "25 MB" to 25 * MB,
        "100 MB" to 100 * MB,
        "700 MB" to 700 * MB,
        "4 GB" to 4L * 1024 * MB - 1,
    )

    /** The units a typed size can be in, as their label and their size in bytes. */
    enum class Unit(val label: String, val bytes: Long) { MB_UNIT("MB", MB), GB_UNIT("GB", 1024 * MB) }

    /**
     * [text] in [unit] as bytes, or null when it is not a size: blank, not a number, zero or
     * less. A comma is read as a decimal point, as a phone keyboard in many languages types it.
     * Whether the size suits the format (too small, too many parts) is a separate question,
     * answered by `ArchiveCapabilities.splitProblem`.
     */
    fun bytesOf(text: String, unit: Unit): Long? {
        // people type commas. deal
        val number = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (number.isNaN() || number <= 0.0) return null
        val bytes = number * unit.bytes
        if (bytes >= Long.MAX_VALUE.toDouble()) return null
        return bytes.toLong().takeIf { it > 0 }
    }
}

/** The part size a Split sheet opens on. */
object SplitPick {
    /**
     * The index into [PartSizes.PRESETS] to light first: the size a set was cut at when it is one
     * of them, else the largest that still makes two parts or more, else the smallest.
     */
    fun presetFor(totalBytes: Long, setPartBytes: Long?): Int {
        if (setPartBytes != null) {
            val same = PartSizes.PRESETS.indexOfFirst { it.second == setPartBytes }
            if (same >= 0) return same
        }
        val fits = PartSizes.PRESETS.indexOfLast { it.second < totalBytes }
        return if (fits >= 0) fits else 0
    }
}
