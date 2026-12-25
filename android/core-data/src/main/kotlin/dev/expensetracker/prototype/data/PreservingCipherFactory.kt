package dev.expensetracker.prototype.data

import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteOpenHelper
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper

/**
 * SQLCipher's standard Room adapter passes a null corruption handler, whose default
 * can delete a database. Keep the same SQLCipher/Room API but explicitly refuse deletion.
 */
internal class PreservingCipherFactory private constructor(private val newKey: () -> ByteArray) :
    SupportSQLiteOpenHelper.Factory {
    constructor(secret: ByteArray) : this({ rawKey(secret) }) {
        require(secret.size == SecretEnvelope.SECRET_BYTES) { "INVALID_SECRET_SIZE" }
    }

    companion object {
        /** SQLCipher stretches the password itself: 256,000 rounds of PBKDF2 with a salt kept in the file. */
        fun forPassword(password: ByteArray) = PreservingCipherFactory { password.copyOf() }
    }

    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val preserveFile = DatabaseErrorHandler { database, _ ->
            try {
                database.close()
            } finally {
                throw SQLiteException("DATABASE_OPEN_FAILED")
            }
        }
        val key = newKey()
        return object : SQLiteOpenHelper(
            configuration.context, configuration.name, key, null, configuration.callback.version,
            0, preserveFile, null, false,
        ) {
            override fun onCreate(db: SQLiteDatabase) = configuration.callback.onCreate(db)
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
                configuration.callback.onUpgrade(db, oldVersion, newVersion)
            override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
                configuration.callback.onDowngrade(db, oldVersion, newVersion)
            override fun onConfigure(db: SQLiteDatabase) = configuration.callback.onConfigure(db)
            override fun onOpen(db: SQLiteDatabase) = configuration.callback.onOpen(db)
            override fun close() {
                try {
                    super.close()
                } finally {
                    key.fill(0)
                }
            }
        }
    }
}

/**
 * SQLCipher's raw key form, x'<64 hex digits>'. The secret is already 256 random bits, so password
 * stretching adds no protection and would slow every pooled connection, and so the quick-add pop-up.
 */
internal fun rawKey(secret: ByteArray): ByteArray {
    val digits = "0123456789abcdef".toByteArray(Charsets.US_ASCII)
    val key = ByteArray(secret.size * 2 + 3)
    key[0] = 'x'.code.toByte()
    key[1] = '\''.code.toByte()
    secret.forEachIndexed { index, byte ->
        key[2 + index * 2] = digits[(byte.toInt() shr 4) and 0xf]
        key[3 + index * 2] = digits[byte.toInt() and 0xf]
    }
    key[key.lastIndex] = '\''.code.toByte()
    return key
}
