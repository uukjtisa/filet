package dev.niccc2007.filet.adb

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.SecureRandom
import java.security.Signature
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A self-signed X.509 v3 certificate for an RSA key, written as DER by hand.
 *
 * adbd reads only the public key out of the client's TLS certificate (it is matched against the
 * keys paired before), so any well-formed self-signed certificate does. The usual ways to make
 * one are `sun.security.x509`, which Android does not have, or BouncyCastle's PKIX, which is
 * eight megabytes for one certificate. The structure is small and fixed: RFC 5280 §4.1.
 */
object SelfCert {

    /** The certificate's DER bytes for [keys], named [commonName], valid from now until 2049. */
    fun der(keys: KeyPair, commonName: String = "Filet", now: Long = System.currentTimeMillis()): ByteArray {
        val algorithm = seq(oid(SHA256_WITH_RSA), byteArrayOf(0x05, 0x00))
        val name = seq(set(seq(oid(COMMON_NAME), tlv(0x0C, commonName.toByteArray(Charsets.UTF_8)))))
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)
        val tbs = seq(
            tlv(0xA0, integer(BigInteger.valueOf(2))),
            integer(serial),
            algorithm,
            name,
            seq(utcTime(now), utcTime(LAST_UTC_TIME)),
            name,
            keys.public.encoded,
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(keys.private)
            update(tbs)
            sign()
        }
        return seq(tbs, algorithm, tlv(0x03, byteArrayOf(0) + signature))
    }

    /** sha256WithRSAEncryption. */
    private const val SHA256_WITH_RSA = "1.2.840.113549.1.1.11"
    private const val COMMON_NAME = "2.5.4.3"

    /** UTCTime's last day: the type ends at 2049, and a later date would need GeneralizedTime. */
    private const val LAST_UTC_TIME = 2524607999000L

    private fun utcTime(at: Long): ByteArray {
        val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return tlv(0x17, format.format(Date(at)).toByteArray(Charsets.US_ASCII))
    }

    private fun integer(v: BigInteger) = tlv(0x02, v.toByteArray())

    private fun oid(dotted: String): ByteArray {
        val parts = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((parts[0] * 40 + parts[1]).toInt())
        for (p in parts.drop(2)) {
            val bytes = ArrayList<Int>()
            var v = p
            bytes += (v and 0x7F).toInt()
            v = v shr 7
            while (v > 0) {
                bytes += ((v and 0x7F) or 0x80).toInt()
                v = v shr 7
            }
            bytes.asReversed().forEach(out::write)
        }
        return tlv(0x06, out.toByteArray())
    }

    private fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
    private fun set(vararg parts: ByteArray) = tlv(0x31, parts.fold(ByteArray(0)) { a, b -> a + b })

    internal fun tlv(tag: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val n = body.size
        when {
            n < 0x80 -> out.write(n)
            n < 0x100 -> { out.write(0x81); out.write(n) }
            n < 0x10000 -> { out.write(0x82); out.write(n shr 8); out.write(n and 0xFF) }
            else -> { out.write(0x83); out.write(n shr 16); out.write((n shr 8) and 0xFF); out.write(n and 0xFF) }
        }
        out.write(body)
        return out.toByteArray()
    }
}
