package dev.expensetracker.prototype.data.ledger

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.expensetracker.prototype.data.DatabaseKeyVault
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The store the screens use, on a real encrypted database with synthetic entries. */
@RunWith(AndroidJUnit4::class)
class ExpenseStoreDeviceTest {
    private class MovingClock(var now: Instant) : Clock() {
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
    }

    private val clock = MovingClock(Instant.parse("2026-12-25T09:30:00Z"))
    private var changes = 0

    private fun withStore(test: suspend (ExpenseStore) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val subject = "synthetic-store-test-${UUID.randomUUID()}"
        val store = ExpenseStore(context, clock, subject) { changes++ }
        try {
            test(store)
        } finally {
            store.close()
            val file = DatabaseKeyVault(context).databaseFile(subject)
            listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
            listOf(".key", ".key.bak", ".key.new").forEach { File(file.path.removeSuffix(".db") + it).delete() }
        }
    }

    private suspend fun ExpenseStore.id(name: String) = categories().single { it.name == name }.id
    private suspend fun ExpenseStore.limits(month: YearMonth) =
        observeMonth(month).first().categories.filter { it.limitPaise != null }.associate { it.name to it.limitPaise }

    @Test fun limitCarriesForwardUntilChangedAndLeavesEarlierMonthsAlone() = withStore { store ->
        val groceries = store.id("Groceries")
        val december = YearMonth.of(2026, 12)
        store.setLimit(groceries, 800_000)
        assertEquals(mapOf("Groceries" to 800_000L), store.limits(december))
        assertEquals(mapOf("Groceries" to 800_000L), store.limits(december.plusMonths(14)))
        assertTrue(store.limits(december.minusMonths(1)).isEmpty())
        clock.now = Instant.parse("2027-02-03T09:30:00Z")
        store.setLimit(groceries, 900_000)
        assertEquals(800_000L, store.limits(december.plusMonths(1))["Groceries"])
        assertEquals(900_000L, store.limits(december.plusMonths(2))["Groceries"])
        assertEquals(900_000L, store.observeLimits().first().single { it.name == "Groceries" }.limitPaise)
        store.removeLimit(groceries)
        assertTrue(store.limits(december).isEmpty() && store.limits(december.plusMonths(3)).isEmpty())
    }

    @Test fun eachBudgetAlertIsGivenOnceAMonthAndUndoneSpendingNeverCounts() = withStore { store ->
        val groceries = store.id("Groceries")
        val transport = store.id("Transport")
        val today = LocalDate.of(2026, 12, 25)
        suspend fun alerts() = store.takeBudgetAlerts().map { it.name to it.threshold }
        store.setLimit(groceries, 100_000)
        store.setLimit(transport, 100_000)

        store.add(79_999, groceries, "", today)
        assertTrue(alerts().isEmpty())
        val undone = store.add(50_000, groceries, "", today)
        assertTrue(store.delete(undone, 1))
        assertTrue(alerts().isEmpty())
        store.add(1, groceries, "", today)
        assertEquals(listOf("Groceries" to 80), alerts())
        assertTrue(alerts().isEmpty())
        store.add(20_000, groceries, "", today)
        assertEquals(listOf("Groceries" to 100), alerts())
        // Straight past both: one alert, and no late 80% afterwards.
        store.add(150_000, transport, "", today)
        assertEquals(listOf("Transport" to 100), alerts())
        assertTrue(alerts().isEmpty())
        // Last month's spending is not this month's.
        store.add(500_000, groceries, "", today.minusMonths(1))
        assertTrue(alerts().isEmpty())

        clock.now = Instant.parse("2027-01-10T09:30:00Z")
        store.add(80_000, groceries, "", LocalDate.of(2027, 1, 10))
        assertEquals(listOf("Groceries" to 80), alerts())
        assertEquals(7, changes)
    }

    @Test fun aLimitAlreadyPassedWhenSetDoesNotAlert() = withStore { store ->
        val groceries = store.id("Groceries")
        store.add(85_000, groceries, "", LocalDate.of(2026, 12, 25))
        store.setLimit(groceries, 100_000)
        assertTrue(store.takeBudgetAlerts().isEmpty())
        store.add(15_000, groceries, "", LocalDate.of(2026, 12, 25))
        assertEquals(listOf(100), store.takeBudgetAlerts().map { it.threshold })
    }

    @Test fun exportHasTheMonthsExpensesOrAllOfThemOldestFirst() = withStore { store ->
        val groceries = store.id("Groceries")
        val transport = store.id("Transport")
        val december = LocalDate.of(2026, 12, 25)
        assertTrue(store.exportMonths().isEmpty())
        store.add(12_345, groceries, "दूध, bread", december)
        store.add(500, transport, "=1+1", december.withDayOfMonth(1))
        store.add(700, groceries, "", LocalDate.of(2025, 11, 30))
        val removed = store.add(999, groceries, "Removed", december)
        assertTrue(store.delete(removed, 1))

        assertEquals(
            listOf(ExportMonth(YearMonth.of(2026, 12), 2), ExportMonth(YearMonth.of(2025, 11), 1)), store.exportMonths(),
        )
        val heading = "\uFEFFDate,Amount (INR),Category,Note\r\n"
        val inDecember = "2026-12-01,5.00,Transport,'=1+1\r\n2026-12-25,123.45,Groceries,\"दूध, bread\"\r\n"
        assertEquals(heading + inDecember, store.exportCsv(YearMonth.of(2026, 12)))
        assertEquals(heading + "2025-11-30,7.00,Groceries,\r\n" + inDecember, store.exportCsv(null))
        assertEquals(heading, store.exportCsv(YearMonth.of(2026, 11)))
        assertEquals(12_845L, store.observeMonth(YearMonth.of(2026, 12)).first().netPaise)
    }
}
