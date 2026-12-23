package dev.niccc2007.filet.qr

import dev.niccc2007.filet.link.MessageLink
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A message locked with a passphrase, for the QR maker. Pure JVM.
 *
 * AES-256-GCM, with the key stretched from the passphrase by PBKDF2-HMAC-SHA256 over a random
 * salt. GCM's tag means a wrong passphrase, or a damaged code, fails to open rather than opening
 * to nonsense - so "wrong passphrase" can be said, not guessed.
 *
 * Decision: the platform's own primitives, nothing added. PBKDF2 is not the strongest stretch
 * there is, but it is in every Android this app runs on and in the JVM its tests run on, and a
 * random passphrase from [passphrase] is long enough that the stretch is not what protects it.
 */
object QrLock {
    /** How many rounds a new code's key takes: a fraction of a second on a phone. */
    const val ROUNDS = 150_000

    /**
     * The most a code may ask for. A code is text a stranger wrote, and one asking for a billion
     * rounds would hold the phone for minutes; past this it is refused, not attempted.
     */
    const val MAX_ROUNDS = 2_000_000

    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128

    /** No 0/o, 1/l/i: a passphrase is read aloud or copied by hand. */
    private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

    private val enc = Base64.getUrlEncoder().withoutPadding()
    private val dec = Base64.getUrlDecoder()

    fun lock(text: String, passphrase: String, rounds: Int = ROUNDS, random: SecureRandom = SecureRandom()): MessageLink {
        require(passphrase.isNotEmpty()) { "empty passphrase" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(passphrase, salt, rounds), GCMParameterSpec(TAG_BITS, nonce))
        val sealed = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return MessageLink(enc.encodeToString(salt), enc.encodeToString(nonce), enc.encodeToString(sealed), rounds)
    }

    /** The text, or null for a wrong passphrase, a damaged code, or one that asks too much. */
    fun unlock(m: MessageLink, passphrase: String): String? = runCatching {
        if (passphrase.isEmpty() || m.rounds > MAX_ROUNDS) return null
        val salt = dec.decode(m.salt)
        val nonce = dec.decode(m.nonce)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(passphrase, salt, m.rounds), GCMParameterSpec(TAG_BITS, nonce))
        String(cipher.doFinal(dec.decode(m.sealed)), Charsets.UTF_8)
    }.getOrNull()

    /** A random passphrase in four groups of four: about 79 bits, and easy to read out. */
    fun passphrase(random: SecureRandom = SecureRandom()): String =
        (1..4).joinToString("-") { (1..4).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("") }

    private fun key(passphrase: String, salt: ByteArray, rounds: Int): SecretKeySpec {
        // slow on purpose. makes guessing hurt
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, rounds, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }
}
