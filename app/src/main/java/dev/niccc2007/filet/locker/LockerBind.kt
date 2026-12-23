package dev.niccc2007.filet.locker

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/**
 * Ties the Locker to this phone: a key held in the phone's secure chip, mixed into the password's
 * key, so every guess at the password needs this phone.
 *
 * Without it, a copy of the Locker's folder - taken by root, or by a backup - can be guessed on a
 * PC as fast as PBKDF2 allows there, which for a short password is hours. With it, the stretched
 * password is put through an HMAC whose key never leaves the chip, so a copy is useless anywhere
 * else and guessing has to happen on the phone, one chip operation at a time.
 *
 * Decision: an HMAC over the stretched password, not a second seal around the slot. A second seal
 * can be removed with one call to the keystore by anything with root on the phone, and what is
 * left is guessable on a PC again; the HMAC's output IS the key, so there is nothing to remove.
 *
 * What it cannot do: stop root on the phone itself from asking the chip, so on a rooted phone the
 * guessing is slowed, not stopped - the password still matters. And a phone whose keystore is
 * software only has no chip to tie to; [available] says so and the tie is not offered.
 */
interface LockerBind {
    /** Whether this phone keeps keys in hardware that will not hand them out. */
    fun available(): Boolean

    /** Whether the tie key exists on this phone. */
    fun present(): Boolean

    /** Makes the tie key; replaces one that is there. */
    fun create()

    /** [derived] put through the tie key. Null when the key is gone, as on another phone. */
    fun mix(derived: ByteArray): ByteArray?

    fun delete()
}

/** The tie on Android's keystore: StrongBox where the phone has one, else its TEE. */
class KeystoreBind(private val alias: String = ALIAS) : LockerBind {

    private fun store(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    // the keystore eats keys sometimes
    private fun key(): SecretKey? = runCatching { store().getKey(alias, null) as? SecretKey }.getOrNull()

    override fun present(): Boolean = key() != null

    override fun available(): Boolean {
        // Measured on a throwaway key, so asking never touches the real one.
        val probe = "$alias-probe"
        return try {
            make(probe)
            val k = store().getKey(probe, null) as SecretKey
            val info = SecretKeyFactory.getInstance(k.algorithm, "AndroidKeyStore").getKeySpec(k, KeyInfo::class.java) as KeyInfo
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
                    info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
            } else {
                @Suppress("DEPRECATION")
                info.isInsideSecureHardware
            }
        } catch (e: Exception) {
            false
        } finally {
            // made a key just to see if keys work
            runCatching { store().deleteEntry(probe) }
        }
    }

    override fun create() {
        runCatching { store().deleteEntry(alias) }
        make(alias)
    }

    private fun make(name: String) {
        fun spec(strongBox: Boolean) = KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .apply { if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(true) }
            .build()
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        try {
            gen.init(spec(strongBox = true))
            gen.generateKey()
        } catch (e: Exception) {
            // No StrongBox on this phone, or it refused: the TEE holds it instead.
            gen.init(spec(strongBox = false))
            gen.generateKey()
        }
    }

    override fun mix(derived: ByteArray): ByteArray? {
        val k = key() ?: return null
        return runCatching {
            Mac.getInstance("HmacSHA256").run {
                init(k)
                doFinal(derived)
            }
        }.getOrNull()
    }

    override fun delete() {
        runCatching { store().deleteEntry(alias) }
    }

    companion object {
        const val ALIAS = "filet-locker-tie"
    }
}
