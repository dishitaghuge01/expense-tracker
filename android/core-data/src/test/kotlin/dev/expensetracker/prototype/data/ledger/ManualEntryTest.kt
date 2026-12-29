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

    private val names = mapOf(groceries to "Groceries", transport to "Transport")
    private val december = YearMonth.of(2026, 12)

    @Test fun `a refund lowers the month it arrives in and not the month of its expense`() {
        val bought = ManualEntry.create(100_000, groceries, "Mixer", LocalDate.of(2026, 11, 28), now, "Mum")
        val back = ManualEntry.refund(bought, 40_000, day, now)
        val view = ExpenseStore.monthView(december, listOf(bought, back), names)
        assertEquals(-40_000L to 40_000L, view.netPaise to view.refundsPaise)
        // The November expense is only there to check the refund, so it is not listed.
        val listed = view.entries.single()
        assertEquals(listOf(back.id, bought.id, "Mixer", "Mum", -40_000L),
            listOf(listed.id, listed.refundOf, listed.note, listed.forWhom, listed.effectPaise))
        assertEquals(100_000L, ExpenseStore.monthView(december.minusMonths(1), listOf(bought, back), names).netPaise)
    }

    @Test fun `a week runs Monday to Sunday across the new year`() {
        val monday = LocalDate.of(2026, 12, 28)
        val rows = listOf(
            ManualEntry.create(5_000, groceries, "", monday.minusDays(1), now), ManualEntry.create(1_000, groceries, "", monday, now),
            ManualEntry.create(2_000, transport, "", monday.plusDays(6), now), ManualEntry.create(9_000, groceries, "", monday.plusDays(7), now),
        )
        val week = ExpenseStore.weekView(monday, rows, names)
        assertEquals(3_000L to 5_000L, week.netPaise to week.weekBeforePaise)
        assertEquals(listOf(1_000L, 0L, 0L, 0L, 0L, 0L, 2_000L), week.days.map { it.netPaise })
        assertEquals(LocalDate.of(2027, 1, 3), week.days.last().date)
        assertEquals(listOf("Transport", "Groceries"), week.categories.map { it.name })
        assertEquals(2, week.entries.size)
    }

    @Test fun `search needs every word and every chosen filter`() {
        val row = ManualEntry.create(1_23_450, groceries, "Atta और दूध", day, now, "Mum")
        val entry = ExpenseStore.monthView(december, listOf(row), names).entries.single()
        fun found(words: String, category: UUID? = null, forWhom: String? = null) =
            ExpenseStore.matches(entry, EntryFilter(words, category, forWhom))
        for (words in listOf("", "  ", "atta", "दूध", "GROC", "mum atta", "1234", "₹1,234.50", "₹")) assertEquals(words, true, found(words))
        for (words in listOf("rice", "atta rice", "234", "refund")) assertEquals(words, false, found(words))
        assertEquals(listOf(true, false), listOf(found("atta", groceries, "mum"), found("atta", transport, "mum")))
        assertEquals(false, found("atta", groceries, "Dad"))
        assertEquals(true, ExpenseStore.matches(entry.copy(refundOf = UUID(0, 9)), EntryFilter("refund")))
    }

    @Test fun `who it was for follows the same privacy rule as notes`() {
        assertEquals("SENSITIVE_LABEL", assertThrows(IllegalArgumentException::class.java) {
            ManualEntry.create(100, groceries, "", day, now, "mum@bank")
        }.message)
        assertNull(ManualEntry.create(100, groceries, "", day, now, "  ").beneficiaryLabel)
    }
}
