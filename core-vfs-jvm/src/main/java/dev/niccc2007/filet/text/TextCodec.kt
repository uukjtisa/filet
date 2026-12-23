package dev.niccc2007.filet.text

/**
 * How a text file's bytes become text and go back, so a file is saved in the encoding it came in.
 *
 * Bug identified here: every text file was read as UTF-8 and written as UTF-8. A file saved by
 * Windows Notepad as "Unicode" is UTF-16 with a byte order mark, which is how a Hindi, Chinese or
 * Arabic text file often reaches a phone; read as UTF-8 it was a screen of boxes and NULs, and a
 * save wrote those boxes back over it. A UTF-8 file with a byte order mark kept the mark as an
 * invisible first character, which a save then doubled into the text.
 *
 * Read: a byte order mark names the encoding. Without one, a file whose bytes are mostly NULs in
 * every other place is UTF-16 (the shape of mostly-Latin UTF-16); anything else is UTF-8, as
 * before. Write: the same encoding, and the mark only when the file had one.
 */
object TextCodec {

    /** The charset's name as Java knows it, and whether the file starts with a byte order mark. */
    data class Encoding(val charset: String, val bom: Boolean) {
        companion object {
            val UTF8 = Encoding("UTF-8", false)
        }
    }

    class Decoded(val text: String, val encoding: Encoding)

    fun decode(bytes: ByteArray): Decoded {
        val n = bytes.size
        fun at(i: Int) = bytes[i].toInt() and 0xFF
        if (n >= 3 && at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF) {
            return Decoded(String(bytes, 3, n - 3, Charsets.UTF_8), Encoding("UTF-8", true))
        }
        if (n >= 2 && at(0) == 0xFF && at(1) == 0xFE) {
            return Decoded(String(bytes, 2, n - 2, Charsets.UTF_16LE), Encoding("UTF-16LE", true))
        }
        if (n >= 2 && at(0) == 0xFE && at(1) == 0xFF) {
            return Decoded(String(bytes, 2, n - 2, Charsets.UTF_16BE), Encoding("UTF-16BE", true))
        }
        unmarked16(bytes)?.let { cs -> return Decoded(String(bytes, java.nio.charset.Charset.forName(cs)), Encoding(cs, false)) }
        return Decoded(String(bytes, Charsets.UTF_8), Encoding.UTF8)
    }

    fun encode(text: String, encoding: Encoding): ByteArray {
        val body = text.toByteArray(java.nio.charset.Charset.forName(encoding.charset))
        if (!encoding.bom) return body
        val mark = when (encoding.charset) {
            "UTF-16LE" -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            "UTF-16BE" -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            else -> byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        }
        return mark + body
    }

    /**
     * UTF-16 with no mark, told by its NULs: Latin text in UTF-16 has a NUL in every other byte,
     * and UTF-8 text has none. Read over the first 4 KB; null when it is not that shape.
     */
    private fun unmarked16(bytes: ByteArray): String? {
        // half of four thousand something. even bytes only
        val n = minOf(bytes.size, 4096) and 1.inv()
        if (n < 4) return null
        var evenNul = 0
        var oddNul = 0
        for (i in 0 until n) {
            if (bytes[i].toInt() != 0) continue
            if (i % 2 == 0) evenNul++ else oddNul++
        }
        val pairs = n / 2
        return when {
            oddNul * 10 >= pairs * 4 && evenNul * 20 <= pairs -> "UTF-16LE"
            evenNul * 10 >= pairs * 4 && oddNul * 20 <= pairs -> "UTF-16BE"
            else -> null
        }
    }

    /**
     * How many of the first [length] bytes of [bytes] end on a whole UTF-8 character: a buffer cut
     * at a fixed size can end inside one, and decoding that tail gives a replacement character.
     */
    fun wholeUtf8(bytes: ByteArray, length: Int): Int {
        var i = length - 1
        var back = 0
        // don't cut a letter in half
        while (i >= 0 && back < 4 && (bytes[i].toInt() and 0xC0) == 0x80) {
            i--
            back++
        }
        if (i < 0) return length
        val lead = bytes[i].toInt() and 0xFF
        val need = when {
            lead < 0x80 -> 1
            lead >= 0xF0 -> 4
            lead >= 0xE0 -> 3
            lead >= 0xC0 -> 2
            else -> 1
        }
        return if (length - i >= need) length else i
    }
}
