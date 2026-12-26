package dev.expensetracker.prototype.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RawKeyTest {
    @Test fun usesSqlCiphersRawFormSoTheRandomSecretIsNotStretched() {
        val secret = ByteArray(SecretEnvelope.SECRET_BYTES) { (it * 9 - 8).toByte() }
        val expected = "x'" + secret.joinToString("") { "%02x".format(it) } + "'"
        assertEquals(expected, String(rawKey(secret), Charsets.US_ASCII))
        assertEquals(67, expected.length)
    }
}
