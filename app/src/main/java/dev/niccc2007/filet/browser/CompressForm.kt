package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.provider.ArchiveFormat
import dev.niccc2007.filet.vfs.provider.ArchiveNaming
import dev.niccc2007.filet.vfs.provider.EncryptionMethod
import dev.niccc2007.filet.vfs.provider.SizeEstimate
import java.util.Locale

/**
 * Where a strength sits on its format's own scale, in words.
 *
 * The number beside a strength slider meant nothing on its own: a deflate level, an LZMA2 preset
 * and a bzip2 block size are three scales that happen to be small integers, and 6 is the middle
 * of one and two thirds of another. The words are read off the position on the scale, in thirds,
 * so they mean the same on every format.
 */
enum class StrengthBand(val words: String) {
    LIGHTER("Lighter compression"),
    BALANCED("Balanced compression"),
    TIGHTER("Tighter compression"),
    ;

    companion object {
        /**
         * The lowest third of [min]..[max] is lighter, the top third tighter, and the middle,
         * both edges included, balanced: on 0..9 that is 0–2, 3–6 and 7–9, so the usual default
         * of 6 reads as balanced. Integer arithmetic, so an edge never falls on the wrong side
         * of a rounding.
         */
        fun of(level: Int, min: Int, max: Int): StrengthBand {
            if (max <= min) return BALANCED
            // nobody uses level 7
            val at = level.coerceIn(min, max) - min
            val span = max - min
            return when {
                3 * at < span -> LIGHTER
                3 * at > 2 * span -> TIGHTER
                else -> BALANCED
            }
        }
    }
}

/**
 * The split choice of a Compress form: a size, or one file. [custom] is the Custom chip with
 * what was typed into it, kept so the chip and its field survive the dialogue closing for a
 * folder pick.
 */
data class SplitChoice(
    val bytes: Long? = null,
    val custom: Boolean = false,
    val text: String = "",
    val unit: PartSizes.Unit = PartSizes.Unit.MB_UNIT,
) {
    /** Custom is lit only while a size is set: a lit chip over "one file" would be a lie. */
    val customOn: Boolean get() = custom && bytes != null
}

/**
 * Everything typed and chosen in the Compress dialogue, held outside it.
 *
 * Change, beside where the archive goes, closes the dialogue for Filet's folder pick and opens it
 * again after; a form kept in the dialogue's own memory would come back empty. So the dialogue
 * edits one of these, and the pick carries it across.
 *
 * @param fresh true until the dialogue has been shown once: the suggested name opens selected,
 *   so typing replaces it; back from a pick, the cursor is left at the end of what was there.
 */
data class CompressDraft(
    val name: String,
    val suffix: String,
    val formatId: String,
    val strength: Int? = null,
    val password: String = "",
    val encryption: EncryptionMethod? = null,
    val split: SplitChoice = SplitChoice(),
    val fresh: Boolean = true,
    /**
     * "Delete original files after compression". Off whenever the dialogue opens and never
     * remembered: a box that deletes files and stays ticked from last time is how originals get
     * lost to a habit. Carried only through Change, which is the same compression.
     */
    val deleteOriginals: Boolean = false,
) {
    /**
     * Another format chosen. What belongs to the format goes back to its default: a strength,
     * a cipher and a part size are on the old format's scale and may mean nothing on the new
     * one. The extension follows while it still holds a format's own (see `ArchiveNaming`).
     */
    fun withFormat(to: ArchiveFormat, known: List<ArchiveFormat>): CompressDraft =
        if (to.id == formatId) this
        else copy(
            formatId = to.id,
            suffix = ArchiveNaming.suffixWhenFormatChanges(suffix, to, known),
            strength = null,
            encryption = null,
            split = SplitChoice(),
        )

    companion object {
        fun start(name: String, first: ArchiveFormat): CompressDraft =
            CompressDraft(name = name, suffix = first.suffix, formatId = first.id)
    }
}

/** The pure half of the Compress dialogue: its words and its order. */
object CompressForm {

    /** Under the strength slider, at each end, on every format. */
    const val LOW_END = "Lighter, faster"
    const val HIGH_END = "Tighter, slower"

    /**
     * Each creatable format's card, in grid order: its short name and a note of a few words.
     * Short because three go across a phone; the formats' own labels ("Tar + gzip") are for rows.
     */
    private val CARDS: Map<String, Pair<String, String>> = linkedMapOf(
        "zip" to ("Zip" to "Opens anywhere"),
        "7z" to ("7z" to "Smallest, slow"),
        "tar" to ("Tar" to "No compression"),
        "tar.gz" to ("Tar.gz" to "Linux, quick"),
        "tar.bz2" to ("Tar.bz2" to "Smaller, slower"),
        "tar.xz" to ("Tar.xz" to "Smallest tar"),
    )

    /**
     * [formats] in the grid's order: the six with cards first, as zip, 7z, then the tars from
     * plainest to smallest, so the two that open anywhere sit on the first row. A format added to
     * the table later goes after them rather than being dropped.
     */
    fun ordered(formats: List<ArchiveFormat>): List<ArchiveFormat> {
        val rank = CARDS.keys.withIndex().associate { (i, id) -> id to i }
        return formats.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
    }

    /** A format's name on its card. */
    fun cardName(f: ArchiveFormat): String = CARDS[f.id]?.first ?: f.label

    /** A format's note on its card, or null for one the grid has no words for. */
    fun cardNote(f: ArchiveFormat): String? = CARDS[f.id]?.second

    /** A cipher's name in a segmented control: "ZipCrypto (legacy, weak)" is "ZipCrypto" there, the weakness said under it. */
    fun cipherName(m: EncryptionMethod): String = m.label.substringBefore(" (")

    /**
     * Where an archive goes, in words: "Download › Trips".
     *
     * @param under the folders below the drive's top, outermost first.
     * @param drive the drive's own name: "Internal storage", "SD card".
     * @param primary the phone's own storage, which goes unnamed, since nearly everything is in
     *   it; another drive is named first, so "DCIM" on a card is not read as the phone's.
     */
    fun placeWords(under: List<String>, drive: String, primary: Boolean): String = when {
        under.isEmpty() -> drive
        primary -> under.joinToString(" › ")
        else -> (listOf(drive) + under).joinToString(" › ")
    }

    /**
     * The predicted size in words: "About 22–24 MB", "About 24 MB" when the two ends read the
     * same, "At least 3.1 MB" when a folder in it was never measured. Both ends in the higher
     * end's unit, so the range is read as one figure.
     */
    fun estimateWords(e: SizeEstimate, locale: Locale = Locale.getDefault()): String {
        // the honest answer is no clue
        if (e.partial) return "At least " + bytes(e.low, unitOf(e.low), locale) + " (folders not measured)"
        val unit = unitOf(e.high)
        val low = number(e.low, unit, locale)
        val high = number(e.high, unit, locale)
        return if (low == high) "About $high ${unit.label}" else "About $low–$high ${unit.label}"
    }

    /**
     * How full the estimate's bar is: the middle of the range against what goes in, 0..1. Null
     * when what goes in was not all measured, since a bar of a guess against part of the input
     * would be drawn as though it were known.
     */
    fun estimateBar(e: SizeEstimate): Float? {
        if (e.partial || e.knownBytes <= 0L) return null
        val mid = (e.low + e.high) / 2.0
        return (mid / e.knownBytes).toFloat().coerceIn(0f, 1f)
    }

    /** Said beside the bar when most of what goes in is already compressed: it barely shrinks. */
    fun estimateNote(e: SizeEstimate): String? = if (e.mostlyIncompressible) "already compressed" else null

    private enum class Scale(val label: String, val size: Double) {
        B("B", 1.0), KB("KB", 1024.0), MB("MB", 1024.0 * 1024), GB("GB", 1024.0 * 1024 * 1024)
    }

    private fun unitOf(n: Long): Scale = when {
        n < 1024 -> Scale.B
        n < 1024L * 1024 -> Scale.KB
        n < 1024L * 1024 * 1024 -> Scale.MB
        else -> Scale.GB
    }

    /** Whole figures from 10 up, one decimal under 10: "22", "3.1". */
    private fun number(n: Long, unit: Scale, locale: Locale): String {
        val v = n / unit.size
        return if (unit == Scale.B || v >= 10) String.format(locale, "%.0f", v) else String.format(locale, "%.1f", v)
    }

    private fun bytes(n: Long, unit: Scale, locale: Locale): String = number(n, unit, locale) + " " + unit.label
}
