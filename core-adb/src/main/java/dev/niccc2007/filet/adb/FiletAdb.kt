package dev.niccc2007.filet.adb

import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Filet's adb client: one identity (an RSA key and its certificate) that pairs with the phone's
 * own Wireless debugging once and connects to it after that.
 *
 * The identity is bytes in and bytes out ([Identity]); where they are kept is the caller's
 * business, so this module touches no files.
 */
class FiletAdb private constructor(private val key: PrivateKey, private val cert: Certificate) : AbsAdbConnectionManager() {

    init {
        setApi(Build.VERSION.SDK_INT)
    }

    override fun getPrivateKey(): PrivateKey = key
    override fun getCertificate(): Certificate = cert

    /** The name adbd shows in its list of paired devices. */
    override fun getDeviceName(): String = "Filet"

    /** Run [command] in an adb shell and return what it printed, stdout and stderr together. */
    fun shell(command: String): String {
        openStream("shell:$command").use { stream ->
            val input = stream.openInputStream()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    /** An identity as stored: the key in PKCS#8 and the certificate in DER. */
    class Identity(val key: ByteArray, val cert: ByteArray)

    companion object {
        /** A new identity: a 2048-bit RSA key, as adb's own are. */
        fun newIdentity(): Identity {
            val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            return Identity(keys.private.encoded, SelfCert.der(keys))
        }

        fun of(identity: Identity): FiletAdb {
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(identity.key))
            val cert = CertificateFactory.getInstance("X.509").generateCertificate(identity.cert.inputStream())
            return FiletAdb(key, cert)
        }
    }
}
