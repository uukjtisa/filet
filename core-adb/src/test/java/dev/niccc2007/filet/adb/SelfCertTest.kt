package dev.niccc2007.filet.adb

import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfCertTest {
    @Test
    fun `the certificate parses, carries the key, and verifies with it`() {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(SelfCert.der(keys).inputStream()) as X509Certificate
        cert.verify(keys.public)
        assertEquals(keys.public, cert.publicKey)
        assertEquals(3, cert.version)
        assertTrue(cert.subjectX500Principal.name.contains("CN=Filet"))
        cert.checkValidity()
    }

    @Test
    fun `a long body takes the long length form`() {
        val body = ByteArray(300)
        val out = SelfCert.tlv(0x04, body)
        assertEquals(0x82, out[1].toInt() and 0xFF)
        assertEquals(300, ((out[2].toInt() and 0xFF) shl 8) or (out[3].toInt() and 0xFF))
        assertEquals(304, out.size)
    }
}
