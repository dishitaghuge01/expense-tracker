package dev.expensetracker.prototype.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant

enum class BackupFailure { NOT_A_BACKUP, DAMAGED, NEWER_VERSION, WRONG_PASSWORD }

/** Bounded reason only: no paths, file names or contents. */
class BackupException(val reason: BackupFailure) : IllegalStateException(reason.name)

/**
 * A short readable header in front of a password-encrypted database. The header holds no expenses. Its checksum
 * tells a damaged or half-copied file from a wrong password; protection against tampering comes from SQLCipher.
 */
object BackupFile {
    private const val NAME = "EXPBKUP"
    private const val FORMAT = '1'.code
    private const val MAX_BYTES = 512L * 1024 * 1024

    internal fun write(database: File, schema: Int, madeAt: Instant, output: OutputStream) {
        val made = madeAt.epochSecond
        val data = DataOutputStream(output)
        data.write(NAME.toByteArray(Charsets.US_ASCII))
        data.writeByte(FORMAT)
        data.writeInt(schema)
        data.writeLong(made)
        data.writeLong(database.length())
        val sum = digest(schema, made, database.length())
        database.inputStream().use { source ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) sum.update(buffer, 0, source.read(buffer).takeIf { it >= 0 } ?: break)
        }
        data.write(sum.digest())
        database.inputStream().use { it.copyTo(data) }
        data.flush()
    }

    /** Copies the encrypted database out to [database] and returns when the backup was made. */
    internal fun read(input: InputStream, supportedSchema: Int, database: File): Instant {
        val data = DataInputStream(input)
        try {
            val name = ByteArray(NAME.length)
            try {
                data.readFully(name)
            } catch (_: EOFException) {
                throw BackupException(BackupFailure.NOT_A_BACKUP)
            }
            if (!name.contentEquals(NAME.toByteArray(Charsets.US_ASCII))) throw BackupException(BackupFailure.NOT_A_BACKUP)
            if (data.readUnsignedByte() != FORMAT) throw BackupException(BackupFailure.NEWER_VERSION)
            val schema = data.readInt()
            val made = data.readLong()
            val length = data.readLong()
            val expected = ByteArray(32).also(data::readFully)
            if (length !in 1..MAX_BYTES) throw BackupException(BackupFailure.DAMAGED)
            val sum = digest(schema, made, length)
            var left = length
            database.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (left > 0) {
                    val count = data.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (count < 0) throw BackupException(BackupFailure.DAMAGED)
                    output.write(buffer, 0, count)
                    sum.update(buffer, 0, count)
                    left -= count
                }
            }
            if (data.read() >= 0 || !MessageDigest.isEqual(expected, sum.digest())) {
                throw BackupException(BackupFailure.DAMAGED)
            }
            if (schema > supportedSchema) throw BackupException(BackupFailure.NEWER_VERSION)
            return Instant.ofEpochSecond(made)
        } catch (failure: Exception) {
            database.delete()
            throw if (failure is EOFException) BackupException(BackupFailure.DAMAGED) else failure
        }
    }

    private fun digest(schema: Int, made: Long, length: Long) =
        MessageDigest.getInstance("SHA-256").apply {
            update(ByteBuffer.allocate(20).putInt(schema).putLong(made).putLong(length).array())
        }
}
