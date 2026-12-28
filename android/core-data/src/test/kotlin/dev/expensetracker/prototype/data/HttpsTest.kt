package dev.expensetracker.prototype.data

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HttpsTest {
    @Test fun `an unprotected address is refused before anything is sent`() {
        val failure = assertThrows(IOException::class.java) {
            runBlocking { Https.send("GET", "http://family.example/", mapOf("Authorization" to "Bearer made-up"), null) }
        }
        assertEquals("HTTPS_ONLY", failure.message)
    }

    @Test fun `an answer is read whole, in any script, up to its limit`() {
        val text = "घर ₹".repeat(5_000)
        val bytes = text.toByteArray()
        assertEquals(text, Https.read(bytes.inputStream(), bytes.size))
        assertThrows(IOException::class.java) { Https.read(bytes.inputStream(), bytes.size - 1) }
    }
}
