package dev.expensetracker.prototype.data.ledger

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.expensetracker.prototype.data.BackupException
import dev.expensetracker.prototype.data.BackupFailure
import dev.expensetracker.prototype.data.BackupFile
import dev.expensetracker.prototype.data.DatabaseKeyVault
import dev.expensetracker.prototype.data.PreservingCipherFactory
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Moves synthetic ledgers between stores with different keys, as between two phones. */
@RunWith(AndroidJUnit4::class)
class LedgerBackupDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val now = Instant.parse("2026-12-25T09:30:00Z")
    private val today = LocalDate.of(2026, 12, 25)
    private val december = YearMonth.of(2026, 12)
    private val password = "synthetic pass é ₹"

    private inner class Phone {
        val subject = "synthetic-backup-test-${UUID.randomUUID()}"
        var store = open()
        fun open() = ExpenseStore(context, Clock.fixed(now, ZoneOffset.UTC), subject) { }
        suspend fun restart() { store.close(); store = open() }
        suspend fun id(name: String) = store.categories().single { it.name == name }.id
        suspend fun month() = store.observeMonth(december).first()
        suspend fun everything() = listOf(
            month(), store.observeMonth(december.minusMonths(1)).first(), store.observeRepeating().first(),
            store.observeLimits().first(), store.contents(), store.observeCategories().first(),
        )
        suspend fun fill() {
            store.setLimit(id("Groceries"), 15_000)
            store.add(12_345, id("Groceries"), "Synthetic दूध 🥛", today)
            val corrected = store.add(100, id("Transport"), "", today)
            val shown = month().entries.single { it.id == corrected }
            assertTrue(store.edit(shown, 9_900, id("Shopping"), "Corrected", today.minusDays(30)))
            store.addRepeating(2_500_000, id("Housing"), "Synthetic rent", 31)
            store.addCategory("Synthetic pets")
            store.renameCategory(id("Eating out"), "Synthetic cafés")
            store.hideCategory(id("Shopping"))
            assertEquals(listOf(80), store.takeBudgetAlerts().map { it.threshold })
        }
    }

    private fun withPhones(test: suspend (old: Phone, new: Phone, backup: File, copy: File) -> Unit) = runBlocking {
        val old = Phone()
        val new = Phone()
        val folder = File(context.cacheDir, "synthetic-backup-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            test(old, new, File(folder, "backup"), File(folder, "copy.db"))
        } finally {
            for (phone in listOf(old, new)) {
                phone.store.close()
                val file = DatabaseKeyVault(context).databaseFile(phone.subject)
                listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
                listOf(".key", ".key.bak", ".key.new").forEach { File(file.path.removeSuffix(".db") + it).delete() }
            }
            folder.deleteRecursively()
        }
    }

    private fun failure(action: suspend () -> Unit) =
        assertThrows(BackupException::class.java) { runBlocking { action() } }.reason

    /** Opens the unlocked copy directly, as someone who knows the password could. */
    private fun <T> direct(file: File, version: Int, create: (SupportSQLiteDatabase) -> Unit, use: (SupportSQLiteDatabase) -> T): T {
        System.loadLibrary("sqlcipher")
        Logger.setTarget(NoopTarget())
        val callback = object : SupportSQLiteOpenHelper.Callback(version) {
            override fun onCreate(db: SupportSQLiteDatabase) = create(db)
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = error("UNEXPECTED")
        }
        return PreservingCipherFactory.forPassword(password.toByteArray()).create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(file.absolutePath).callback(callback).build(),
        ).use { use(it.writableDatabase) }
    }

    @Test fun everythingMovesToAnotherPhoneAndReplacesWhatWasThere() = withPhones { old, new, backup, copy ->
        old.fill()
        val expected = old.everything()
        new.store.add(777, new.id("Other"), "Replaced", today)
        old.store.makeBackup(password, backup)
        assertEquals("Making a backup changes nothing", expected, old.everything())
        assertEquals(listOf("backup"), backup.parentFile!!.list()!!.toList())

        assertEquals(now, backup.inputStream().use { new.store.readBackup(it, copy) })
        assertEquals(LedgerContents(expenses = 2, repeating = 1, limits = 1, categories = 3), new.store.backupContents(copy, password))
        new.store.restoreBackup(copy, password)
        assertEquals(expected, new.everything())
        assertTrue("The alert already given is not given again", new.store.takeBudgetAlerts().isEmpty())

        new.restart()
        assertEquals(expected, new.everything())
        val entry = new.month().entries.single()
        assertTrue(new.store.edit(entry, 500, entry.categoryId!!, "", today))
        new.store.add(100, new.id("Other"), "", today)
        assertEquals(600L, new.month().netPaise)
        assertEquals("The old phone is untouched", expected, old.everything())
    }

    @Test fun anOpenScreenShowsRestoredExpensesWithoutReopening() = withPhones { old, new, backup, copy ->
        old.fill()
        old.store.makeBackup(password, backup)
        backup.inputStream().use { new.store.readBackup(it, copy) }
        val showing = CompletableDeferred<Unit>()
        coroutineScope {
            val updated = async {
                new.store.observeMonth(december).onEach { showing.complete(Unit) }.first { it.netPaise == 12_345L }
            }
            showing.await()
            new.store.restoreBackup(copy, password)
            assertEquals(1, withTimeout(5_000) { updated.await() }.entries.size)
        }
    }

    @Test fun aShortPasswordMakesNoBackup() = withPhones { old, _, backup, _ ->
        assertThrows(IllegalArgumentException::class.java) { runBlocking { old.store.makeBackup("7 chars", backup) } }
        assertFalse(backup.exists())
    }

    @Test fun aWrongPasswordChangesNothingAndCanBeTriedAgain() = withPhones { old, new, backup, copy ->
        new.store.add(777, new.id("Other"), "Kept", today)
        val kept = new.everything()
        old.store.makeBackup(password, backup)
        backup.inputStream().use { new.store.readBackup(it, copy) }
        assertEquals(BackupFailure.WRONG_PASSWORD, failure { new.store.restoreBackup(copy, "$password ") })
        assertEquals(kept, new.everything())
        new.store.restoreBackup(copy, password)
        assertEquals(old.everything(), new.everything())
    }

    @Test fun anImpossibleAmountUndoesTheWholeRestore() = refused("UPDATE local_transaction SET amountPaise = -5")

    @Test fun aBrokenLinkUndoesTheWholeRestore() =
        refused("UPDATE local_transaction SET categoryId = '${UUID.randomUUID()}'")

    private fun refused(damage: String) = withPhones { old, new, backup, copy ->
        old.fill()
        new.store.add(777, new.id("Other"), "Kept", today)
        val kept = new.everything()
        old.store.makeBackup(password, backup)
        backup.inputStream().use { new.store.readBackup(it, copy) }
        direct(copy, LocalLedgerDatabase.VERSION, { error("UNEXPECTED") }) { db ->
            db.execSQL("DROP TRIGGER local_transaction_amount_update")
            db.execSQL("DROP TRIGGER detected_payment_immutable")
            db.execSQL("PRAGMA foreign_keys = OFF")
            db.execSQL(damage)
        }
        assertThrows(RuntimeException::class.java) { runBlocking { new.store.restoreBackup(copy, password) } }
        assertEquals(kept, new.everything())
        new.store.add(1, new.id("Other"), "Still works", today)
        assertEquals(778L, new.month().netPaise)
    }

    @Test fun aBackupFromTheFirstVersionsIsUpgraded() = withPhones { _, new, backup, copy ->
        val category = UUID.randomUUID()
        val at = LedgerConverters().instantToText(now)
        val old = File(backup.path + "-old.db")
        direct(old, 3, LedgerV3Fixture::create) { db ->
            db.execSQL("INSERT INTO personal_category VALUES (?,?,?,?)", arrayOf<Any?>(category.toString(), "housing", "Housing", null))
            db.execSQL(
                """INSERT INTO local_transaction (id,accountId,amountPaise,kind,reportDate,occurredAt,observedAt,dateSource,
                merchantLabel,categoryId,beneficiaryLabel,localReferenceDigest,confidence,reasonCode,status,refundOfId,
                localVersion,sharedId,shareVersion,shareState,createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                arrayOf<Any?>(UUID.randomUUID().toString(), null, 4550L, "expense", "2026-12-25", null, at, "manual", "Synthetic shop",
                    category.toString(), null, null, "manual", MANUAL_ENTRY, "confirmed", null, 1L, null, null, "private", at, at),
            )
        }
        backup.outputStream().use { BackupFile.write(old, 3, now, it) }
        backup.inputStream().use { new.store.readBackup(it, copy) }
        new.store.restoreBackup(copy, password)
        assertEquals(LedgerContents(expenses = 1, repeating = 0, limits = 0, categories = 0), new.store.contents())
        assertEquals(listOf("Housing" to 4550L), new.month().categories.map { it.name to it.netPaise })
    }
}
