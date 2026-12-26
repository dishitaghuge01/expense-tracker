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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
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

    private fun refusal(action: suspend () -> Unit) =
        assertThrows(IllegalArgumentException::class.java) { runBlocking { action() } }.message

    @Test fun hidingACategoryKeepsItsExpensesAndStopsItsLimitUntilItIsBack() = withStore { store ->
        val december = YearMonth.of(2026, 12)
        val today = LocalDate.of(2026, 12, 25)
        val shopping = store.id("Shopping")
        store.setLimit(shopping, 100_000)
        store.add(50_000, shopping, "", today)
        store.hideCategory(shopping)
        val hidden = store.observeMonth(december).first()
        assertEquals("Shopping", hidden.entries.single().categoryName)
        assertEquals("Shopping" to null, hidden.categories.single().let { it.name to it.limitPaise })
        assertTrue(store.categories().none { it.id == shopping } && store.observeLimits().first().none { it.categoryId == shopping })
        // Correcting the old expense may keep its category, even past the paused limit.
        assertEquals(1, store.observeChoices(keep = shopping).first().count { it.id == shopping })
        assertTrue(store.edit(hidden.entries.single(), 90_000, shopping, "", today))
        assertTrue(store.takeBudgetAlerts().isEmpty())
        assertTrue(store.exportCsv(december).contains("Shopping"))
        store.bringBackCategory(shopping)
        assertEquals(mapOf("Shopping" to 100_000L), store.limits(december))
        assertEquals(listOf(shopping to 80), store.takeBudgetAlerts().map { it.categoryId to it.threshold })
    }

    @Test fun ownAndRenamedCategoriesWorkEverywhereAndSurviveRestart() = withStore { store ->
        val today = LocalDate.of(2026, 12, 25)
        store.addCategory("  Pets ")
        assertEquals(listOf("Pets", "Other"), store.categories().map { it.name }.takeLast(2))
        val groceries = store.id("Groceries")
        store.add(1_000, groceries, "", today)
        store.renameCategory(groceries, "किराना")
        assertEquals("किराना", store.observeMonth(YearMonth.of(2026, 12)).first().entries.single().categoryName)
        // The old name is free again, and the two are never mixed up.
        store.addCategory("Groceries")
        store.setLimit(store.id("Groceries"), 100)
        assertTrue(store.takeBudgetAlerts().isEmpty())
        store.close()
        assertEquals(12, store.categories().size)
        assertEquals(LedgerContents(expenses = 1, repeating = 0, limits = 1, categories = 3), store.contents())
    }

    @Test fun categoriesInUseByARepeatingExpenseOrTheLastOneCannotBeHidden() = withStore { store ->
        val housing = store.id("Housing")
        store.addRepeating(2_500_000, housing, "Synthetic rent", 5)
        assertEquals("CATEGORY_REPEATS", refusal { store.hideCategory(housing) })
        val rent = store.observeRepeating().first().single()
        val other = store.id("Other")
        assertTrue(store.editRepeating(rent, rent.amountPaise, other, "Synthetic rent", 5))
        store.hideCategory(housing)
        assertEquals("CATEGORY_UNAVAILABLE", refusal { store.addRepeating(100, housing, "", 5) })
        val moved = store.observeRepeating().first().single()
        assertEquals("CATEGORY_UNAVAILABLE", refusal { store.editRepeating(moved, 100, housing, "", 5) })
        assertEquals("CATEGORY_NAME_HIDDEN", refusal { store.addCategory("housing") })
        assertEquals("CATEGORY_NAME_USED", refusal { store.renameCategory(other, "TRANSPORT") })
        store.renameCategory(other, "OTHER")
        assertTrue(store.deleteRepeating(store.observeRepeating().first().single()))
        store.categories().dropLast(1).forEach { store.hideCategory(it.id) }
        assertEquals("LAST_CATEGORY", refusal { store.hideCategory(store.categories().single().id) })
    }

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
        val heading = "\uFEFFDate,Amount (INR),Category,Note,For,Type\r\n"
        val inDecember = "2026-12-01,5.00,Transport,'=1+1,,Expense\r\n2026-12-25,123.45,Groceries,\"दूध, bread\",,Expense\r\n"
        assertEquals(heading + inDecember, store.exportCsv(YearMonth.of(2026, 12)))
        assertEquals(heading + "2025-11-30,7.00,Groceries,,,Expense\r\n" + inDecember, store.exportCsv(null))
        assertEquals(heading, store.exportCsv(YearMonth.of(2026, 11)))
        assertEquals(12_845L, store.observeMonth(YearMonth.of(2026, 12)).first().netPaise)
    }

    @Test fun refundsStayWithinTheirExpenseAndFollowIt() = withStore { store ->
        val december = YearMonth.of(2026, 12)
        val today = LocalDate.of(2026, 12, 25)
        val shopping = store.id("Shopping")
        val groceries = store.id("Groceries")
        store.setLimit(shopping, 100_000)
        val id = store.add(100_000, shopping, "Shoes", LocalDate.of(2026, 11, 28), "Mum")
        suspend fun expense() = checkNotNull(store.expense(id))
        suspend fun net(month: YearMonth) = store.observeMonth(month).first().netPaise

        assertTrue(store.addRefund(expense(), 60_000, today))
        assertTrue(store.addRefund(expense(), 40_000, today))
        assertEquals("REFUND_TOO_LARGE", refusal { store.addRefund(expense(), 1, today) })
        assertEquals("REFUND_BEFORE_EXPENSE", refusal { store.addRefund(expense(), 1, LocalDate.of(2026, 11, 27)) })
        assertEquals("FUTURE_DATE", refusal { store.addRefund(expense(), 1, today.plusDays(1)) })
        assertEquals(listOf(-100_000L, 100_000L), listOf(net(december), net(december.minusMonths(1))))
        assertEquals("BELOW_REFUNDS", refusal { store.edit(expense(), 99_999, shopping, "Shoes", today) })
        val late = store.add(500, shopping, "", LocalDate.of(2026, 12, 1))
        store.addRefund(checkNotNull(store.expense(late)), 100, LocalDate.of(2026, 12, 2))
        val moved = checkNotNull(store.expense(late))
        assertEquals("REFUND_BEFORE_EXPENSE", refusal { store.edit(moved, 500, shopping, "", LocalDate.of(2026, 12, 3)) })
        assertTrue(store.delete(late, moved.version))

        // Moving the expense moves its refunds, so category totals never disagree.
        assertTrue(store.edit(expense(), 100_000, groceries, "Boots", LocalDate.of(2026, 11, 28), "Dad"))
        val refunds = store.observeRefunds(id).first()
        assertEquals(setOf(listOf("Boots", "Groceries", "Dad")), refunds.map { listOf(it.note, it.categoryName, it.forWhom) }.toSet())
        assertEquals(-100_000L, store.observeMonth(december).first().categories.single { it.name == "Groceries" }.netPaise)
        assertFalse(store.edit(refunds.first(), 1, shopping, "", today))

        // Removing a refund raises spending again.
        val before = changes
        assertTrue(store.removeRefund(refunds.first()))
        assertEquals(before + 1, changes)
        assertFalse(store.removeRefund(refunds.first()))
        assertFalse(store.delete(id, version = 1))
        assertEquals(1, store.observeRefunds(id).first().size)
        assertTrue(store.delete(id, expense().version))
        assertEquals(listOf(0L, 0L), listOf(net(december), net(december.minusMonths(1))))
        assertTrue(store.contents().expenses == 0)
    }

    @Test fun searchWeekAndPeopleReadTheSameEntries() = withStore { store ->
        val today = LocalDate.of(2026, 12, 25)
        val groceries = store.id("Groceries")
        store.add(10_000, groceries, "Atta", today, "Mum")
        val milk = store.add(5_000, groceries, "Milk", today.minusDays(1), "mum")
        store.add(7_000, store.id("Transport"), "Auto", LocalDate.of(2026, 11, 3), "Dad")
        store.addRefund(checkNotNull(store.expense(milk)), 2_000, today)
        assertEquals(2, store.observeForLabels().first().size)
        val forMum = store.search(EntryFilter(forWhom = "Mum")).first()
        assertEquals(3 to 13_000L, forMum.entries.size to forMum.netPaise)
        assertEquals(1, store.search(EntryFilter("auto")).first().entries.size)
        assertEquals(0, store.search(EntryFilter("auto", month = YearMonth.of(2026, 12))).first().entries.size)
        val week = store.observeWeek(today).first()
        assertEquals(LocalDate.of(2026, 12, 21) to 13_000L, week.days.first().date to week.netPaise)
        assertTrue(store.exportCsv(null).contains("2026-12-25,-20.00,Groceries,Milk,mum,Refund"))
        store.close()
        assertEquals(13_000L, store.observeMonth(YearMonth.of(2026, 12)).first().netPaise)
    }
}
