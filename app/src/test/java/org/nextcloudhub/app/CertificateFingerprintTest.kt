package org.nextcloudhub.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CertificateFingerprintTest {
    @Test
    fun formatsSha256BytesAsColonSeparatedUppercaseHex() {
        assertEquals("", CertificateFingerprint.format(ByteArray(0)))
        assertEquals("00", CertificateFingerprint.format(byteArrayOf(0)))
        assertEquals("AB:CD:EF", CertificateFingerprint.format(byteArrayOf(-85, -51, -17)))
        val digest = ByteArray(32) { 0xAB.toByte() }
        assertEquals(List(32) { "AB" }.joinToString(":"), CertificateFingerprint.format(digest))
    }
}
