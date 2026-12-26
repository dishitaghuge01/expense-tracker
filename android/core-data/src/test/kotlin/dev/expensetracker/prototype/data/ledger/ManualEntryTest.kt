package dev.expensetracker.prototype.data.ledger

import dev.expensetracker.model.TransactionStatus
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ManualEntryTest {
    private val now = Instant.parse("2026-12-25T09:30:00Z")
    private val day = LocalDate.of(2026, 12, 25)
    private val groceries = UUID(0, 1)
    private val transport = UUID(0, 2)

    @Test fun `typed entries are confirmed private and claim no event time`() {
        val entry = ManualEntry.create(45_000, groceries, "  Synthetic shop ", day, now)
        assertEquals(TransactionStatus.CONFIRMED, entry.status)
        assertEquals("private", entry.shareState)
        assertEquals("Synthetic shop", entry.merchantLabel)
        assertEquals(day, entry.reportDate)
        assertNull(entry.occurredAt)
        assertNull(ManualEntry.create(45_000, groceries, "   ", day, now).merchantLabel)
    }

    @Test fun `notes are normalized and identifiers are refused`() {
        assertEquals("Caf\u00e9", ManualEntry.cleanLabel("Cafe\u0301"))
        for (note in listOf("someone@bank", "call 9876543210")) {
            assertEquals("SENSITIVE_LABEL", assertThrows(IllegalArgumentException::class.java) {
                ManualEntry.create(45_000, groceries, note, day, now)
            }.message)
        }
        assertThrows(IllegalArgumentException::class.java) { ManualEntry.create(0, groceries, "", day, now) }
    }

    @Test fun `month view totals typed entries and lists the newest first`() {
        val older = ManualEntry.create(10_000, groceries, "", day.minusDays(1), now)
        val first = ManualEntry.create(20_000, transport, "", day, now)
        val latest = ManualEntry.create(5_000, groceries, "", day, now.plusSeconds(60))
        val hidden = ManualEntry.create(99_900, groceries, "", day, now).copy(status = TransactionStatus.EXCLUDED)
        val view = ExpenseStore.monthView(
            YearMonth.of(2026, 12), listOf(older, first, latest, hidden),
            mapOf(groceries to "Groceries", transport to "Transport"),
        )
        assertEquals(35_000L, view.netPaise)
        assertEquals(listOf(CategoryTotal(transport, "Transport", 20_000), CategoryTotal(groceries, "Groceries", 15_000)), view.categories)
        assertEquals(listOf(latest.id, first.id, older.id), view.entries.map { it.id })
    }

    @Test fun `limits show beside spending and before anything is spent`() {
        val view = ExpenseStore.monthView(
            YearMonth.of(2026, 12), listOf(ManualEntry.create(45_000, groceries, "", day, now)),
            mapOf(groceries to "Groceries", transport to "Transport"),
            limits = mapOf(groceries to 40_000L, transport to 20_000L, UUID(0, 9) to 1_000L),
        )
        assertEquals(
            listOf(CategoryTotal(groceries, "Groceries", 45_000, 40_000), CategoryTotal(transport, "Transport", 0, 20_000)),
            view.categories,
        )
        assertEquals(45_000L, view.netPaise)
    }

    @Test fun `base categories are valid and unique`() {
        val rows = ExpenseStore.BASE_CATEGORIES.map { (code, name) -> PersonalCategoryEntity(UUID.randomUUID(), code, name) }
        assertEquals(10, rows.map { it.name.lowercase() }.toSet().size)
        assertEquals(10, rows.map { it.seedCode }.toSet().size)
    }
}
