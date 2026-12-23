package dev.niccc2007.filet.metadata

/**
 * EXIF: what the camera recorded, read out of a JPEG's APP1 segment.
 *
 * ## Why a reader and not a writer
 *
 * The support table has listed nine EXIF fields for several rounds with nothing able to read a
 * single one of them, which is the same dead claim the MP3 row was making. This is the half of it
 * that is safe to build.
 *
 * It stays a reader on purpose, and the reason is specific rather than squeamish. EXIF is a TIFF
 * structure: a header, then directories of twelve-byte tag records, and any value longer than four
 * bytes is stored elsewhere in the block with its **byte offset** written into the record. Those
 * offsets are relative to the start of the TIFF header, so changing the length of one string moves
 * every value after it and invalidates every offset that pointed past it - including the one that
 * locates the embedded thumbnail, which is what several gallery apps display instead of decoding
 * the photo. A photo whose thumbnail is garbage looks corrupt in the one place people check.
 *
 * Writing it properly means re-serialising the whole block and recomputing every offset, which is
 * a real piece of work and a separate one. The caveat in the table now says that rather than
 * implying the format is a mystery.
 */
object Exif {

    /** The subset worth showing, with the tag numbers they live at. */
    private const val TAG_MAKE = 0x010F
    // 0x0110 is the camera. sure it is
    private const val TAG_MODEL = 0x0110
    private const val TAG_ORIENTATION = 0x0112
    private const val TAG_SOFTWARE = 0x0131
    private const val TAG_EXIF_IFD = 0x8769
    private const val TAG_GPS_IFD = 0x8825
    private const val TAG_EXPOSURE = 0x829A
    private const val TAG_FNUMBER = 0x829D
    private const val TAG_ISO = 0x8827
    private const val TAG_ISO_NEW = 0x8833
    private const val TAG_DATE_TAKEN = 0x9003
    private const val TAG_FOCAL = 0x920A
    private const val TAG_LENS = 0xA434

    private const val GPS_LAT_REF = 0x0001
    // the bit that says where you live. careful
    private const val GPS_LAT = 0x0002
    private const val GPS_LON_REF = 0x0003
    private const val GPS_LON = 0x0004

    /** Labels in display order, so the screen does not decide the order of a camera's facts. */
    val FIELDS: List<String> = listOf(
        "Camera", "Lens", "Exposure", "Aperture", "ISO", "Focal length",
        "Date taken", "Orientation", "Software", "GPS",
    )

    /** One raw tag record, resolved to where its value actually is. */
    private data class Field(val tag: Int, val type: Int, val count: Int, val valueAt: Int)

    private class Block(val b: ByteArray, val tiffAt: Int, val little: Boolean) {
        fun u16(at: Int): Int = if (little) {
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
        } else {
            ((b[at].toInt() and 0xFF) shl 8) or (b[at + 1].toInt() and 0xFF)
        }

        fun u32(at: Int): Long = if (little) {
            (b[at].toLong() and 0xFF) or ((b[at + 1].toLong() and 0xFF) shl 8) or
                ((b[at + 2].toLong() and 0xFF) shl 16) or ((b[at + 3].toLong() and 0xFF) shl 24)
        } else {
            ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
                ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)
        }

        fun has(at: Int, len: Int): Boolean = at >= 0 && at + len <= b.size
    }

    /** The TIFF header at [tiffAt], or null if what is there is not one. */
    private fun blockAt(b: ByteArray, tiffAt: Int): Block? {
        if (tiffAt + 8 > b.size) return null
        val little = when (String(b, tiffAt, 2, Charsets.ISO_8859_1)) {
            "II" -> true
            "MM" -> false
            else -> return null
        }
        val blk = Block(b, tiffAt, little)
        // The 42 is the whole point of the byte-order mark: if it does not read as 42 then the
        // order was guessed wrong and every number after it would be read backwards.
        return if (blk.u16(tiffAt + 2) == 42) blk else null
    }

    /** Where the TIFF block starts inside a JPEG, and which way round its numbers are. */
    private fun jpegBlock(jpeg: ByteArray): Block? {
        if (!ContainerComments.isJpeg(jpeg)) return null
        var at = 2
        while (at + 4 <= jpeg.size) {
            if ((jpeg[at].toInt() and 0xFF) != 0xFF) return null
            val marker = jpeg[at + 1].toInt() and 0xFF
            if (marker == 0xDA || marker == 0xD9) return null // the image data starts here
            val len = ((jpeg[at + 2].toInt() and 0xFF) shl 8) or (jpeg[at + 3].toInt() and 0xFF)
            if (len < 2 || at + 2 + len > jpeg.size) return null
            if (marker == 0xE1 && len >= 14 &&
                String(jpeg, at + 4, 4, Charsets.ISO_8859_1) == "Exif"
            ) {
                // "Exif" then two zero bytes, then the TIFF header. Offsets inside the block are
                // counted from the TIFF header, not from the file or the segment.
                return blockAt(jpeg, at + 10)
            }
            at += 2 + len
        }
        return null
    }

    /**
     * The TIFF block inside a WebP.
     *
     * The same EXIF a camera writes into a JPEG, in a RIFF chunk instead of a JPEG segment - and
     * with no "Exif\u0000\u0000" preamble in front of it, which is the one difference that matters
     * to a parser. Phones that save WebP write this, so a WebP photo has the same camera facts in
     * it as a JPEG one and there is no reason to show fewer of them.
     */
    private fun riffBlock(b: ByteArray): Block? {
        if (b.size < 16 || String(b, 0, 4, Charsets.ISO_8859_1) != "RIFF") return null
        if (String(b, 8, 4, Charsets.ISO_8859_1) != "WEBP") return null
        var at = 12
        while (at + 8 <= b.size) {
            val type = String(b, at, 4, Charsets.ISO_8859_1)
            val len = (b[at + 4].toInt() and 0xFF) or ((b[at + 5].toInt() and 0xFF) shl 8) or
                ((b[at + 6].toInt() and 0xFF) shl 16) or ((b[at + 7].toInt() and 0xFF) shl 24)
            if (len < 0 || at + 8 + len > b.size) return null
            if (type == "EXIF") return blockAt(b, at + 8)
            // RIFF chunks are padded to an even length, and the pad byte is not counted in the
            // size - skipping it is how a walker ends up one byte out and reads nothing further.
            at += 8 + len + (len and 1)
        }
        return null
    }

    private fun directory(blk: Block, at: Int): List<Field> {
        if (!blk.has(at, 2)) return emptyList()
        val count = blk.u16(at)
        val out = ArrayList<Field>(count)
        for (i in 0 until count) {
            val rec = at + 2 + i * 12
            if (!blk.has(rec, 12)) break
            val type = blk.u16(rec + 2)
            val n = blk.u32(rec + 4).toInt()
            val size = sizeOf(type) * n
            // Four bytes or fewer live in the record; anything longer is an offset from the TIFF
            // header to where the value actually sits.
            val valueAt = if (size <= 4) rec + 8 else blk.tiffAt + blk.u32(rec + 8).toInt()
            out.add(Field(blk.u16(rec), type, n, valueAt))
        }
        return out
    }

    private fun sizeOf(type: Int): Int = when (type) {
        1, 2, 6, 7 -> 1
        3, 8 -> 2
        4, 9, 11 -> 4
        5, 10, 12 -> 8
        else -> 1
    }

    private fun ascii(blk: Block, f: Field): String? {
        if (f.type != 2 || !blk.has(f.valueAt, f.count)) return null
        return String(blk.b, f.valueAt, f.count, Charsets.ISO_8859_1).trimEnd('\u0000', ' ').ifBlank { null }
    }

    private fun number(blk: Block, f: Field): Double? = when (f.type) {
        3 -> if (blk.has(f.valueAt, 2)) blk.u16(f.valueAt).toDouble() else null
        4 -> if (blk.has(f.valueAt, 4)) blk.u32(f.valueAt).toDouble() else null
        5, 10 -> rational(blk, f.valueAt, f.type == 10)
        else -> null
    }

    private fun rational(blk: Block, at: Int, signed: Boolean): Double? {
        if (!blk.has(at, 8)) return null
        var num = blk.u32(at)
        val den = blk.u32(at + 4)
        if (signed && num > Int.MAX_VALUE) num -= 0x100000000L
        if (den == 0L) return null
        return num.toDouble() / den.toDouble()
    }

    private fun trim(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else String.format("%.1f", v)

    /**
     * A shutter speed as a photographer writes it.
     *
     * 0.004 seconds is `1/250`, and showing it as a decimal is technically correct and useless -
     * nobody has ever said "my exposure was nought point nought nought four".
     */
    private fun shutter(v: Double): String = when {
        v <= 0 -> "-"
        v >= 1 -> trim(v) + " s"
        else -> "1/" + Math.round(1.0 / v) + " s"
    }

    private fun orientation(n: Int): String = when (n) {
        1 -> "Normal"
        2 -> "Mirrored"
        3 -> "Upside down"
        4 -> "Mirrored, upside down"
        5 -> "Rotated left, mirrored"
        6 -> "Rotated left"
        7 -> "Rotated right, mirrored"
        8 -> "Rotated right"
        else -> "Unknown ($n)"
    }

    /** Degrees, minutes and seconds as three rationals, which is how EXIF stores a coordinate. */
    private fun coordinate(blk: Block, f: Field, ref: String?): String? {
        if (f.count < 3) return null
        val d = rational(blk, f.valueAt, false) ?: return null
        val m = rational(blk, f.valueAt + 8, false) ?: 0.0
        val s = rational(blk, f.valueAt + 16, false) ?: 0.0
        val value = d + m / 60.0 + s / 3600.0
        val sign = if (ref == "S" || ref == "W") -1 else 1
        return String.format("%.5f", value * sign)
    }

    /** Every readable camera fact in a JPEG. */
    fun readJpeg(jpeg: ByteArray): List<Pair<String, String>> = read(jpegBlock(jpeg))

    /** The same, out of a WebP's EXIF chunk. */
    fun readRiff(webp: ByteArray): List<Pair<String, String>> = read(riffBlock(webp))

    private fun read(block: Block?): List<Pair<String, String>> {
        val blk = block ?: return emptyList()
        val ifd0At = blk.tiffAt + blk.u32(blk.tiffAt + 4).toInt()
        val ifd0 = directory(blk, ifd0At)
        val byTag = HashMap<Int, Field>()
        for (f in ifd0) byTag[f.tag] = f
        // The real camera settings live in a sub-directory that IFD0 points at, which is why a
        // reader that only walks IFD0 finds a make and model and nothing else.
        ifd0.firstOrNull { it.tag == TAG_EXIF_IFD }?.let { sub ->
            val at = blk.tiffAt + blk.u32(sub.valueAt).toInt()
            for (f in directory(blk, at)) byTag[f.tag] = f
        }
        val gps = HashMap<Int, Field>()
        ifd0.firstOrNull { it.tag == TAG_GPS_IFD }?.let { sub ->
            val at = blk.tiffAt + blk.u32(sub.valueAt).toInt()
            for (f in directory(blk, at)) gps[f.tag] = f
        }

        val out = ArrayList<Pair<String, String>>()
        val make = byTag[TAG_MAKE]?.let { ascii(blk, it) }
        val model = byTag[TAG_MODEL]?.let { ascii(blk, it) }
        val camera = when {
            make != null && model != null ->
                // Most phones write the maker into the model as well, so "Google Google Pixel"
                // is the naive join.
                if (model.startsWith(make, ignoreCase = true)) model else "$make $model"
            else -> model ?: make
        }
        if (camera != null) out.add("Camera" to camera)
        byTag[TAG_LENS]?.let { ascii(blk, it) }?.let { out.add("Lens" to it) }
        byTag[TAG_EXPOSURE]?.let { number(blk, it) }?.let { out.add("Exposure" to shutter(it)) }
        byTag[TAG_FNUMBER]?.let { number(blk, it) }?.let { out.add("Aperture" to "f/" + trim(it)) }
        (byTag[TAG_ISO] ?: byTag[TAG_ISO_NEW])?.let { number(blk, it) }
            ?.let { out.add("ISO" to it.toLong().toString()) }
        byTag[TAG_FOCAL]?.let { number(blk, it) }?.let { out.add("Focal length" to trim(it) + " mm") }
        byTag[TAG_DATE_TAKEN]?.let { ascii(blk, it) }?.let { out.add("Date taken" to it) }
        byTag[TAG_ORIENTATION]?.let { number(blk, it) }
            ?.let { out.add("Orientation" to orientation(it.toInt())) }
        byTag[TAG_SOFTWARE]?.let { ascii(blk, it) }?.let { out.add("Software" to it) }

        val lat = gps[GPS_LAT]?.let { coordinate(blk, it, gps[GPS_LAT_REF]?.let { r -> ascii(blk, r) }) }
        val lon = gps[GPS_LON]?.let { coordinate(blk, it, gps[GPS_LON_REF]?.let { r -> ascii(blk, r) }) }
        if (lat != null && lon != null) out.add("GPS" to "$lat, $lon")
        return out
    }

    fun hasJpeg(jpeg: ByteArray): Boolean = jpegBlock(jpeg) != null

    fun hasRiff(webp: ByteArray): Boolean = riffBlock(webp) != null
}
