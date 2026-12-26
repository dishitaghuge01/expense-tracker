package dev.expensetracker.prototype.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupFileTest {
    @get:Rule val folder = TemporaryFolder()
    private val made = Instant.parse("2026-12-25T10:15:30Z")
    private val contents = ByteArray(20_000) { (it * 31).toByte() }

    private fun backup(schema: Int = 4): ByteArray {
        val database = folder.newFile().apply { writeBytes(contents) }
        return ByteArrayOutputStream().also { BackupFile.write(database, schema, made, it) }.toByteArray()
    }

    private fun read(bytes: ByteArray, into: File = File(folder.root, "copy")) = BackupFile.read(bytes.inputStream(), 4, into)

    private fun failure(bytes: ByteArray): BackupFailure {
        val copy = File(folder.root, "copy")
        val thrown = assertThrows(BackupException::class.java) { read(bytes, copy) }
        assertFalse("A refused backup leaves nothing behind", copy.exists())
        return thrown.reason
    }

    @Test fun `contents and date come back exactly`() {
        val copy = File(folder.root, "copy")
        assertEquals(made, read(backup(), copy))
        assertArrayEquals(contents, copy.readBytes())
        read(backup(schema = 3), copy)
        assertArrayEquals(contents, copy.readBytes())
    }

    @Test fun `other files are not backups`() {
        assertEquals(BackupFailure.NOT_A_BACKUP, failure(ByteArray(0)))
        assertEquals(BackupFailure.NOT_A_BACKUP, failure("EXP".toByteArray()))
        assertEquals(BackupFailure.NOT_A_BACKUP, failure(ByteArray(5000) { 7 }))
    }

    @Test fun `every cut short copy is damaged`() {
        val whole = backup()
        for (size in listOf(8, 9, 27, 59, 60, 61, whole.size - 1)) {
            assertEquals("$size bytes", BackupFailure.DAMAGED, failure(whole.copyOf(size)))
        }
        assertEquals(BackupFailure.DAMAGED, failure(whole + 0))
    }

    @Test fun `any changed byte after the name is noticed`() {
        val whole = backup()
        for (index in (8 until 60) + listOf(60, 9_999, whole.lastIndex)) {
            val changed = whole.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertEquals("Byte $index", BackupFailure.DAMAGED, failure(changed))
        }
    }

    @Test fun `a newer app's backup asks for an update`() {
        assertEquals(BackupFailure.NEWER_VERSION, failure(backup(schema = 5)))
        assertEquals(BackupFailure.NEWER_VERSION, failure(backup().also { it[7] = '2'.code.toByte() }))
    }
}
