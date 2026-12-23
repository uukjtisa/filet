package dev.niccc2007.filet.locker

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Where an Everywhere hold keeps the Locker's key while Filet is closed: sealed under a key the
 * phone's keystore holds and never hands out, so the file it leaves is useless copied off the
 * phone.
 *
 * What it cannot do, and the info button says so: while a hold runs, anyone holding the unlocked
 * phone gets in until the time is up, and root on the phone can ask the keystore to open it. That
 * is what Keep unlocked is; the hold is the owner choosing it.
 */
interface HoldSeal {
    /** [plain] sealed with [aad] bound to it; null when the keystore will not. */
    fun seal(plain: ByteArray, aad: ByteArray): ByteArray?

    /** What [seal] sealed, or null: another key, another [aad], or bytes changed. */
    fun open(sealed: ByteArray, aad: ByteArray): ByteArray?

    /** The key goes, and with it every hold file it sealed. */
    fun clear()
}

/** [HoldSeal] on Android's keystore: AES-256-GCM, no fingerprint asked, made fresh for each hold. */
class KeystoreHoldSeal(private val alias: String = ALIAS) : HoldSeal {

    companion object {
        const val ALIAS = "filet-locker-hold"
    }


    private fun store(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(make: Boolean): SecretKey? {
        (runCatching { store().getKey(alias, null) as? SecretKey }.getOrNull())?.let { return it }
        if (!make) return null
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun seal(plain: ByteArray, aad: ByteArray): ByteArray? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(make = true))
        c.updateAAD(aad)
        val iv = c.iv
        val body = c.doFinal(plain)
        byteArrayOf(iv.size.toByte()) + iv + body
    }.getOrNull()

    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray? = runCatching {
        val k = key(make = false) ?: return null
        val n = sealed[0].toInt()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, sealed, 1, n))
        c.updateAAD(aad)
        c.doFinal(sealed, 1 + n, sealed.size - 1 - n)
    }.getOrNull()

    override fun clear() {
        // used once, burned
        runCatching { store().deleteEntry(alias) }
    }
}

/**
 * The hold file: one line saying what the hold is, then the sealed key. The line is bound to the
 * seal, so a hold's end or its start count cannot be edited without the key failing to open.
 */
object HoldFile {
    private const val MAGIC = "FLH1"

    /** Restarts are told apart by the wall clock to within this, where the start count is missing. */
    const val BOOT_SLACK_MS = 60_000L

    class Saved(val hold: Hold, val boots: Int, val wallBoot: Long, val header: ByteArray, val sealed: ByteArray)

    fun header(h: Hold, boots: Int, wallBoot: Long): ByteArray =
        "$MAGIC ${h.mode.name} ${h.startedElapsed} ${h.endsElapsed} $boots $wallBoot\n".toByteArray(Charsets.US_ASCII)

    fun write(header: ByteArray, sealed: ByteArray): ByteArray = header + sealed

    fun read(bytes: ByteArray): Saved? {
        val nl = bytes.indexOf('\n'.code.toByte()).takeIf { it > 0 } ?: return null
        val parts = String(bytes, 0, nl, Charsets.US_ASCII).split(' ')
        if (parts.size != 6 || parts[0] != MAGIC) return null
        val mode = HoldMode.entries.firstOrNull { it.name == parts[1] } ?: return null
        val started = parts[2].toLongOrNull() ?: return null
        val ends = parts[3].toLongOrNull() ?: return null
        val boots = parts[4].toIntOrNull() ?: return null
        val wallBoot = parts[5].toLongOrNull() ?: return null
        if (bytes.size <= nl + 1) return null
        return Saved(Hold(mode, started, ends), boots, wallBoot, bytes.copyOfRange(0, nl + 1), bytes.copyOfRange(nl + 1, bytes.size))
    }

    /**
     * Whether [saved] still holds: an Everywhere hold whose time is not up, on the same run of the
     * phone. A restart is the start count changing, or - where the phone gives none - the moment
     * it started moving by more than [BOOT_SLACK_MS], which a clock change also does; that locks,
     * which is the safe way to be wrong.
     */
    fun stillGood(saved: Saved, nowElapsed: Long, bootsNow: Int, wallBootNow: Long): Boolean {
        if (saved.hold.mode != HoldMode.EVERYWHERE) return false
        if (nowElapsed < saved.hold.startedElapsed || nowElapsed >= saved.hold.endsElapsed) return false
        return if (saved.boots >= 0 && bootsNow >= 0) {
            saved.boots == bootsNow
        } else {
            kotlin.math.abs(saved.wallBoot - wallBootNow) <= BOOT_SLACK_MS
        }
    }
}
