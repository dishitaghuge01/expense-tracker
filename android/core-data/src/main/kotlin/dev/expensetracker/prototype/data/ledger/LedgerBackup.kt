package dev.expensetracker.prototype.data.ledger

import android.content.Context
import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.expensetracker.prototype.data.BackupException
import dev.expensetracker.prototype.data.BackupFailure
import dev.expensetracker.prototype.data.BackupFile
import dev.expensetracker.prototype.data.EncryptedDatabaseHandle
import dev.expensetracker.prototype.data.EncryptedStorageException
import dev.expensetracker.prototype.data.StorageFailure
import java.io.File
import java.io.InputStream
import java.text.Normalizer
import java.time.Instant

/** [categories] counts the ones added, renamed or hidden by the user. */
data class LedgerContents(val expenses: Int, val repeating: Int, val limits: Int, val categories: Int) {
    val isEmpty get() = expenses == 0 && repeating == 0 && limits == 0 && categories == 0
}

/**
 * The ledger's own key cannot leave this phone, so a backup is a second database locked with the user's password.
 * Rows are copied one by one into a database this app created, in both directions. A restored file therefore never
 * supplies its own tables or triggers, and the usual rules still check every row.
 * The household's copy stays out of backups, because it holds other people's expenses, and restoring leaves it alone.
 */
internal object LedgerBackup {
    const val MIN_PASSWORD = 8
    private val temporary = listOf("", "-wal", "-shm", "-journal")

    fun make(context: Context, ledger: LocalLedgerDatabase, password: String, madeAt: Instant, destination: File) {
        require(password.length >= MIN_PASSWORD) { "PASSWORD_TOO_SHORT" }
        val copy = File(destination.path + ".db")
        remove(copy)
        destination.delete()
        try {
            try {
                open(context, copy, password).use { copyLedger(from = ledger, to = it.database) }
            } catch (_: EncryptedStorageException) {
                throw EncryptedStorageException(StorageFailure.STORAGE_UNAVAILABLE)
            }
            destination.outputStream().use { BackupFile.write(copy, LocalLedgerDatabase.VERSION, madeAt, it) }
        } catch (failure: Exception) {
            destination.delete()
            throw failure
        } finally {
            remove(copy)
        }
    }

    fun read(input: InputStream, database: File): Instant {
        remove(database)
        return BackupFile.read(input, LocalLedgerDatabase.VERSION, database)
    }

    fun contents(context: Context, database: File, password: String): LedgerContents =
        unlock(context, database, password).use { contents(it.database) }

    fun contents(ledger: LocalLedgerDatabase): LedgerContents {
        fun count(what: String) = ledger.openHelper.readableDatabase.query("SELECT COUNT($what").use {
            it.moveToFirst()
            it.getInt(0)
        }
        return LedgerContents(
            expenses = count("*) FROM local_transaction WHERE refundOfId IS NULL"), repeating = count("*) FROM repeating_entry"),
            limits = count("DISTINCT categoryId) FROM personal_budget"), categories = changedCategories(ledger),
        )
    }

    private fun changedCategories(ledger: LocalLedgerDatabase): Int {
        val original = ExpenseStore.BASE_CATEGORIES.toMap()
        return ledger.openHelper.readableDatabase.query("SELECT seedCode, name, archivedAt FROM personal_category").use { rows ->
            var changed = 0
            while (rows.moveToNext()) {
                val asInstalled = rows.isNull(2) && !rows.isNull(0) && original[rows.getString(0)] == rows.getString(1)
                if (!asInstalled) changed++
            }
            changed
        }
    }

    /** Replaces everything in [ledger], or changes nothing if any row is refused. */
    fun restore(context: Context, database: File, password: String, ledger: LocalLedgerDatabase) =
        unlock(context, database, password).use { copyLedger(from = it.database, to = ledger) }

    fun remove(database: File) = temporary.forEach { File(database.path + it).delete() }

    private fun unlock(context: Context, database: File, password: String) = try {
        check(database.isFile) { "BACKUP_FILE_MISSING" }
        // The checksum already passed, so a file that will not open was locked with something else.
        open(context, database, password)
    } catch (_: EncryptedStorageException) {
        throw BackupException(BackupFailure.WRONG_PASSWORD)
    }

    /** Opening also upgrades a backup from an older version of the app, and checks its tables. */
    private fun open(context: Context, file: File, password: String): EncryptedDatabaseHandle<LocalLedgerDatabase> =
        // The same letters can be stored differently by different keyboards.
        LocalLedgerDatabase.openCopy(context, file, Normalizer.normalize(password, Normalizer.Form.NFKC).toByteArray())

    private fun copyLedger(from: LocalLedgerDatabase, to: LocalLedgerDatabase) = from.runInTransaction {
        to.runInTransaction { replaceRows(from.openHelper.writableDatabase, to.openHelper.writableDatabase) }
    }

    private fun replaceRows(from: SupportSQLiteDatabase, to: SupportSQLiteDatabase) {
        // Rows arrive table by table, so links between them are checked at the end.
        to.execSQL("PRAGMA defer_foreign_keys = ON")
        val tables = to.tables()
        check(tables.isNotEmpty() && tables == from.tables()) { "BACKUP_TABLES_DIFFER" }
        tables.forEach { to.execSQL("DELETE FROM `$it`") }
        for (table in tables) {
            val columns = to.columns(table)
            val names = columns.joinToString { "`$it`" }
            var expected = 0L
            from.query("SELECT $names FROM `$table`").use { rows ->
                to.compileStatement("INSERT INTO `$table` ($names) VALUES (${columns.joinToString { "?" }})").use { insert ->
                    while (rows.moveToNext()) {
                        columns.indices.forEach { column ->
                            when (rows.getType(column)) {
                                Cursor.FIELD_TYPE_NULL -> insert.bindNull(column + 1)
                                Cursor.FIELD_TYPE_INTEGER -> insert.bindLong(column + 1, rows.getLong(column))
                                Cursor.FIELD_TYPE_FLOAT -> insert.bindDouble(column + 1, rows.getDouble(column))
                                Cursor.FIELD_TYPE_BLOB -> insert.bindBlob(column + 1, rows.getBlob(column))
                                else -> insert.bindString(column + 1, rows.getString(column))
                            }
                        }
                        insert.executeInsert()
                        expected++
                    }
                }
            }
            val copied = to.query("SELECT COUNT(*) FROM `$table`").use { it.moveToFirst(); it.getLong(0) }
            check(copied == expected) { "BACKUP_ROWS_MISSING" }
        }
        // Checked here because a commit refused for a broken link would leave the transaction open.
        to.query("PRAGMA foreign_key_check").use { check(!it.moveToFirst()) { "BACKUP_LINKS_BROKEN" } }
    }

    private fun SupportSQLiteDatabase.tables(): List<String> = strings(
        """SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite\_%' ESCAPE '\'
            AND name NOT LIKE 'family\_%' ESCAPE '\'
            AND name NOT IN ('android_metadata', 'room_master_table') ORDER BY name""",
    )

    private fun SupportSQLiteDatabase.columns(table: String) = strings("SELECT name FROM pragma_table_info('$table')")

    private fun SupportSQLiteDatabase.strings(sql: String) =
        query(sql).use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }
}
