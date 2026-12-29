package dev.expensetracker.prototype.data

import dev.expensetracker.prototype.data.ledger.FamilyReply
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun interface Web {
    /** Throws [IOException] when no answer arrives. Every answer comes back, also a refusal. */
    suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): FamilyReply
}

/** The only class that may use the internet; check-prototype-boundary.py enforces that. */
internal object Https : Web {
    private const val CONNECT_MILLIS = 15_000
    private const val READ_MILLIS = 30_000
    private const val LONGEST_ANSWER = 4 * 1024 * 1024

    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): FamilyReply =
        withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as? HttpsURLConnection ?: throw IOException("HTTPS_ONLY")
            try {
                connection.requestMethod = method
                connection.connectTimeout = CONNECT_MILLIS
                connection.readTimeout = READ_MILLIS
                connection.useCaches = false
                // A redirect could carry the sign-in to another address.
                connection.instanceFollowRedirects = false
                headers.forEach(connection::setRequestProperty)
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val status = connection.responseCode
                val answer = if (status >= 400) connection.errorStream else connection.inputStream
                FamilyReply(status, answer?.use { read(it, LONGEST_ANSWER) }.orEmpty())
            } finally {
                connection.disconnect()
            }
        }

    internal fun read(input: InputStream, longest: Int): String {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return bytes.toString(Charsets.UTF_8.name())
            if (bytes.size() + count > longest) throw IOException("ANSWER_TOO_LONG")
            bytes.write(buffer, 0, count)
        }
    }
}
