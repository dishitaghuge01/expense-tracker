package dev.expensetracker.prototype.data.ledger

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.expensetracker.prototype.data.DatabaseKeyVault
import dev.expensetracker.prototype.data.PreservingCipherFactory
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Frozen encrypted fixtures of every older version, opened by the current app. */
@RunWith(AndroidJUnit4::class)
class LedgerMigrationDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun rows(db: SupportSQLiteDatabase, query: String): List<List<String?>> = db.query(query).use { cursor ->
        buildList { while (cursor.moveToNext()) add((0 until cursor.columnCount).map { cursor.getString(it) }) }
    }

    @Test fun additiveMigrationPreservesAllOldRowsLabelsMetadataAndTriggers() = migrate(1)

    @Test fun v2ToV3PreservesNineTablesAndDoesNotInitializeConsentOrBudgetAlerts() = migrate(2)

    /** What an installed 0.1.0 or 0.2.0 app holds: typed expenses only. They must stay visible, editable and unchanged. */
    @Test fun v3KeepsTypedExpensesAndStartsWithNothingRepeating() = typedExpensesSurvive(3)

    /** What an installed 0.3.0 to 0.9.0 app holds. */
    @Test fun v4KeepsTypedExpensesAndRepeatingOnesAndStartsWithoutAHousehold() = typedExpensesSurvive(4)

    private fun typedExpensesSurvive(fromVersion: Int) = runBlocking {
        val subject = "synthetic-v$fromVersion-typed-${UUID.randomUUID()}"
        val vault = DatabaseKeyVault(context)
        val file = vault.databaseFile(subject)
        val secret = vault.secret(subject)
        val category = UUID.randomUUID()
        val typed = UUID.randomUUID()
        val at = LedgerConverters().instantToText(Instant.parse("2026-12-25T09:30:00Z"))
        val tables = listOf("personal_category", "local_transaction", "local_settings", "budget_alerts") +
            if (fromVersion == 4) listOf("repeating_entry") else emptyList()
        val before = mutableMapOf<String, List<List<String?>>>()
        try {
            System.loadLibrary("sqlcipher")
            Logger.setTarget(NoopTarget())
            val callback = object : SupportSQLiteOpenHelper.Callback(fromVersion) {
                override fun onCreate(db: SupportSQLiteDatabase) =
                    if (fromVersion == 3) LedgerV3Fixture.create(db) else LedgerV4Fixture.create(db)
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) { error("NOT_A_FROZEN_FIXTURE") }
            }
            PreservingCipherFactory(secret).create(SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(file.absolutePath).callback(callback).build()).use { helper ->
                val db = helper.writableDatabase
                db.execSQL("INSERT INTO personal_category VALUES (?,?,?,?)", arrayOf<Any?>(category.toString(), "housing", "Housing", null))
                db.execSQL("""INSERT INTO local_transaction
                    (id,accountId,amountPaise,kind,reportDate,occurredAt,observedAt,dateSource,merchantLabel,categoryId,
                    beneficiaryLabel,localReferenceDigest,confidence,reasonCode,status,refundOfId,localVersion,sharedId,
                    shareVersion,shareState,createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                    arrayOf<Any?>(typed.toString(), null, 4550L, "expense", "2026-12-25", null, at, "manual", "Synthetic shop",
                        category.toString(), null, null, "manual", MANUAL_ENTRY, "confirmed", null, 1L, null, null, "private", at, at))
                db.execSQL("INSERT INTO budget_alerts VALUES (?,?,?,?,?)", arrayOf<Any?>("personal:$category", category.toString(), "2026-12", 80, at))
                if (fromVersion == 4) {
                    db.execSQL("INSERT INTO repeating_entry VALUES (?,?,?,?,?,?,?,?,?)",
                        arrayOf<Any?>(UUID.randomUUID().toString(), 1500000L, "Synthetic rent", category.toString(), 5, "2027-01", 1L, at, at))
                }
                for (table in tables) before[table] = rows(db, "SELECT * FROM $table ORDER BY 1")
            }
            repeat(2) {
                LocalLedgerDatabase.open(context, subject).use { handle ->
                    val sql = handle.database.openHelper.writableDatabase
                    assertEquals(LocalLedgerDatabase.VERSION, sql.version)
                    for (table in tables) assertEquals("Preserve $table", before[table], rows(sql, "SELECT * FROM $table ORDER BY 1"))
                    if (fromVersion == 3) assertEquals(listOf(listOf("0")), rows(sql, "SELECT COUNT(*) FROM repeating_entry"))
                    assertNull(handle.database.family().household())
                    assertTrue(rows(sql, "PRAGMA foreign_key_check").isEmpty())
                }
            }
            LocalLedgerDatabase.open(context, subject).use {
                val dao = it.database.ledger()
                val now = Instant.parse("2026-12-26T09:30:00Z")
                assertEquals(1, dao.editManual(typed, 5000, null, category, null, java.time.LocalDate.of(2026, 12, 24), 1, now))
                assertEquals(1, dao.deleteManual(typed, 2))
            }
        } finally {
            secret.fill(0)
            listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
            listOf(".key", ".key.bak", ".key.new").forEach { File(file.path.removeSuffix(".db") + it).delete() }
        }
    }

    private fun migrate(fromVersion: Int) = runBlocking {
        val subject = "synthetic-v$fromVersion-migration-${UUID.randomUUID()}"
        val vault = DatabaseKeyVault(context)
        val file = vault.databaseFile(subject)
        val secret = vault.secret(subject)
        val account = UUID.randomUUID()
        val category = UUID.randomUUID()
        val archived = UUID.randomUUID()
        val transaction = UUID.randomUUID()
        val shared = UUID.randomUUID()
        val now = Instant.parse("2026-11-08T12:34:56.123456789Z")
        val timestamp = LedgerConverters().instantToText(now)
        val v1Tables = listOf("account_alias", "personal_category", "personal_budget", "local_transaction", "capture_observation")
        val tables = v1Tables + if (fromVersion == 2) listOf("merchant_rule", "sharing_rule", "correction_undo", "coverage_check") else emptyList()
        val before = mutableMapOf<String, List<List<String?>>>()
        var triggers: List<List<String?>> = emptyList()
        try {
            System.loadLibrary("sqlcipher")
            Logger.setTarget(NoopTarget())
            val callback = object : SupportSQLiteOpenHelper.Callback(fromVersion) {
                override fun onConfigure(db: SupportSQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
                override fun onCreate(db: SupportSQLiteDatabase) {
                    if (fromVersion == 1) LedgerV1Fixture.create(db) else LedgerV2Fixture.create(db)
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) { error("NOT_A_FROZEN_FIXTURE") }
            }
            PreservingCipherFactory(secret).create(SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(file.absolutePath).callback(callback).build()).use { helper ->
                val db = helper.writableDatabase
                assertEquals(fromVersion, db.version)
                db.execSQL("INSERT INTO account_alias VALUES (?,?,?,?,?,?,?)", arrayOf(account.toString(), "SBI", "bank", "1234", "Synthetic salary", "active", timestamp))
                db.execSQL("INSERT INTO personal_category VALUES (?,?,?,?)", arrayOf(category.toString(), "groceries", "Synthetic Café", null))
                db.execSQL("INSERT INTO personal_category VALUES (?,?,?,?)", arrayOf(archived.toString(), null, "Old synthetic label", timestamp))
                db.execSQL("INSERT INTO personal_budget VALUES (?,?,?,?)", arrayOf<Any?>(category.toString(), "2026-11", 123456L, timestamp))
                db.execSQL("""INSERT INTO local_transaction
                    (id,accountId,amountPaise,kind,reportDate,occurredAt,observedAt,dateSource,merchantLabel,categoryId,
                    beneficiaryLabel,localReferenceDigest,confidence,reasonCode,status,refundOfId,localVersion,sharedId,
                    shareVersion,shareState,createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                    arrayOf<Any?>(transaction.toString(), account.toString(), 85000L, "expense", "2026-11-08", timestamp,
                        timestamp, "event", "Synthetic Café", category.toString(), "Household", "b".repeat(64), "high",
                        "SYNTHETIC", "confirmed", null, 7L, shared.toString(), 3L, "shared", timestamp, timestamp))
                db.execSQL("INSERT INTO capture_observation VALUES (?,?,?,?,?,?,?,?,?)", arrayOf<Any?>("a".repeat(64), transaction.toString(), "sms", "synthetic.v1", 1, timestamp, "SBI", "captured", "SYNTHETIC"))
                if (fromVersion == 2) {
                    db.execSQL("INSERT INTO merchant_rule VALUES (?,?,?,?,?)", arrayOf<Any?>(UUID.randomUUID().toString(), "old synthetic café", account.toString(), category.toString(), timestamp))
                    db.execSQL("INSERT INTO sharing_rule VALUES (?,?,?,?,?,?,?)", arrayOf<Any?>(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "old synthetic café", account.toString(), UUID.randomUUID().toString(), 1, timestamp))
                    val undoJson = "{\"transactions\":[{\"transactionId\":\"$transaction\",\"previousCategoryId\":\"$category\",\"postEditVersion\":7}],\"priorRule\":null,\"postRule\":null}"
                    db.execSQL("INSERT INTO correction_undo VALUES (?,?,?,?)", arrayOf<Any?>(UUID.randomUUID().toString(), undoJson, timestamp, LedgerConverters().instantToText(now.plusSeconds(86400))))
                    db.execSQL("INSERT INTO coverage_check VALUES (?,?,?,?,?,?,?,?,?,?)", arrayOf<Any?>(UUID.randomUUID().toString(), account.toString(), "2026-11-01", "2026-11-08", "c".repeat(64), 3, 1, 1, 1, null))
                }
                // An independently named old trigger detects destructive reconstruction even if rows are copied.
                db.execSQL("""CREATE TRIGGER synthetic_v1_sentinel BEFORE DELETE ON account_alias
                    BEGIN SELECT RAISE(ABORT, 'SYNTHETIC_V1_SENTINEL'); END""")
                for (table in tables) before[table] = rows(db, "SELECT * FROM $table ORDER BY 1")
                triggers = rows(db, "SELECT name,sql FROM sqlite_master WHERE type='trigger' ORDER BY name")
                val oldIdentity = if (fromVersion == 1) "381874798e240c3088f5f6a019e16a4a" else "ce301312a207671c27d58e0ea795a580"
                assertEquals(listOf(listOf(oldIdentity)), rows(db, "SELECT identity_hash FROM room_master_table WHERE id=42"))
            }
            assertFalse(file.readBytes().take(16).toByteArray().contentEquals("SQLite format 3\u0000".toByteArray()))
            LocalLedgerDatabase.open(context, subject).use { handle ->
                val db = handle.database
                val sql = db.openHelper.writableDatabase
                assertEquals(LocalLedgerDatabase.VERSION, sql.version)
                assertNull(db.preferences().settings())
                assertEquals(listOf(listOf("0")), rows(sql, "SELECT COUNT(*) FROM budget_alerts"))
                for (table in tables) assertEquals("Preserve $table", before[table], rows(sql, "SELECT * FROM $table ORDER BY 1"))
                val afterTriggers = rows(sql, "SELECT name,sql FROM sqlite_master WHERE type='trigger' ORDER BY name")
                // Deliberately replaced on open so typed entries can be corrected; every other old trigger stays.
                assertTrue(afterTriggers.containsAll(triggers.filter { it[0] != "captured_amount_date_immutable" }))
                assertTrue(afterTriggers.none { it[0] == "captured_amount_date_immutable" })
                assertTrue(afterTriggers.any { it[0] == "detected_payment_immutable" })
                assertTrue(rows(sql, "PRAGMA foreign_key_check").isEmpty())
                assertEquals(7L, db.ledger().transaction(transaction)?.localVersion)
                assertEquals(shared, db.ledger().transaction(transaction)?.sharedId)
                assertEquals(3L, db.ledger().transaction(transaction)?.shareVersion)
                assertEquals(now, db.ledger().category(archived)?.archivedAt)
                assertThrows(RuntimeException::class.java) { sql.execSQL("UPDATE local_transaction SET amountPaise=1") }
                assertThrows(RuntimeException::class.java) { sql.execSQL("UPDATE local_transaction SET reportDate='2026-11-09'") }
                assertThrows(RuntimeException::class.java) { sql.execSQL("UPDATE personal_budget SET limitPaise=0") }
                assertThrows(RuntimeException::class.java) { sql.execSQL("INSERT INTO personal_category VALUES (?,?,?,NULL)", arrayOf(UUID.randomUUID().toString(), null, "synthetic café")) }
                val rule = MerchantRuleEntity(UUID.randomUUID(), "synthetic café", account, category, now)
                db.rules().putMerchantRule(rule)
                assertEquals(rule, db.rules().merchantRule(rule.merchantKey, account))
                for (table in v1Tables) assertEquals("Future-only rule preserves $table", before[table], rows(sql, "SELECT * FROM $table ORDER BY 1"))
                for (table in if (fromVersion == 1) listOf("sharing_rule", "correction_undo", "coverage_check") else emptyList()) {
                    assertEquals(listOf(listOf("0")), rows(sql, "SELECT COUNT(*) FROM $table"))
                }
            }
            LocalLedgerDatabase.open(context, subject).use {
                assertEquals(85000L, it.database.ledger().transaction(transaction)?.amountPaise)
                assertEquals("Synthetic Café", it.database.ledger().transaction(transaction)?.merchantLabel)
            }
        } finally {
            secret.fill(0)
            listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
            listOf(".key", ".key.bak", ".key.new").forEach { File(file.path.removeSuffix(".db") + it).delete() }
        }
    }
}
