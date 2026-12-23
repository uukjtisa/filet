package dev.niccc2007.filet.locker

/**
 * The recovery key: 24 characters, shown once at set-up, that open the Locker without the
 * password and on another phone.
 *
 * Decision: 24 characters from Crockford's 32-letter alphabet, 120 bits, grouped in fours. That is
 * past guessing on any hardware, so the code needs no slow stretching the way a password does, and
 * it is short enough to copy by hand. The alphabet leaves out I, L, O and U, and reading forgives
 * them (I and L as 1, O as 0), so a code written on paper and typed back in still opens.
 */
object LockerRecovery {
    const val LENGTH = 24
    // no I, L, O or U. your handwriting is terrible
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val INFO = "filet-locker-recovery".toByteArray()

    /** A new code, grouped for reading: `7KQM-2XRD-H9WP-4TBN-C3LF-V8JA`. */
    fun newCode(): String {
        val bytes = LockerCrypto.randomBytes(LENGTH)
        val plain = String(CharArray(LENGTH) { ALPHABET[bytes[it].toInt() and 31] })
        return grouped(plain)
    }

    fun grouped(code: String): String = code.chunked(4).joinToString("-")

    /**
     * [typed] as the bare 24 letters, or null when it cannot be a code. Spaces, dashes and case are
     * ignored; I and L read as 1, O as 0.
     */
    fun normalize(typed: String): String? {
        val out = StringBuilder(LENGTH)
        // people type O for 0. i let them
        for (c in typed.uppercase()) {
            val d = when (c) {
                ' ', '-', '\t', '\n' -> continue
                'I', 'L' -> '1'
                'O' -> '0'
                else -> c
            }
            // that letter isn't even in here
            if (d !in ALPHABET) return null
            out.append(d)
        }
        return out.toString().takeIf { it.length == LENGTH }
    }

    /** The key that seals the recovery slot, from a normalized [code] and the slot's [salt]. */
    fun keyOf(code: String, salt: ByteArray): ByteArray = LockerCrypto.hkdf(code.toByteArray(), salt, INFO)
}
