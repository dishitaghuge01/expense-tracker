package dev.expensetracker.model

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MonthCityTest {
    private val month = YearMonth.of(2026, 12)
    private fun day(number: Int) = month.atDay(number)
    private fun built(paise: Long, expenses: Int = 1) = CityDay(day(1), paise, List(expenses) { 0 }, false)

    @Test fun `every day of the month has a place`() {
        assertEquals(31, MonthCity.days(month, emptyList(), day(5)).size)
        assertEquals(28, MonthCity.days(YearMonth.of(2027, 2), emptyList(), day(5)).size)
    }

    @Test fun `expenses of a day are added up and counted`() {
        val days = MonthCity.days(month, listOf(CityExpense(day(3), 10_000L), CityExpense(day(3), 2_550L), CityExpense(day(4), 100L)), day(5))
        assertEquals(CityDay(day(3), 12_550, listOf(0, 0), false), days[2])
        assertEquals(1, days[3].expenses)
        assertEquals(0, days[0].expenses)
    }

    @Test fun `each window belongs to a person, and theirs are together`() {
        val spending = listOf(CityExpense(day(3), 100, 2), CityExpense(day(3), 200), CityExpense(day(3), 300, 2), CityExpense(day(3), 400, 1))
        val built = MonthCity.days(month, spending, day(5))[2]
        assertEquals(listOf(0, 1, 2, 2), built.people)
        assertEquals(1_000, built.spentPaise)
    }

    @Test fun `today and later are still open`() {
        val days = MonthCity.days(month, listOf(CityExpense(day(5), 100L)), day(5))
        assertEquals(listOf(false, true, true), days.slice(3..5).map { it.open })
        assertTrue("a past month has no open days", MonthCity.days(month, emptyList(), LocalDate.of(2027, 1, 2)).none { it.open })
    }

    @Test fun `a building grows with spending but stays in the picture`() {
        val heights = listOf(100L, 10_000L, 100_000L, 1_000_000L, 999_999_999_999L).map { MonthCity.height(built(it)) }
        assertEquals(heights.sorted(), heights)
        assertTrue(heights.first() > MonthCity.WINDOW_ROW)
        assertEquals(MonthCity.TALLEST, heights.last())
        assertEquals(0f, MonthCity.height(built(0, expenses = 0)))
    }

    @Test fun `a cheap day with many expenses still has a window for each`() {
        val rows = (MonthCity.height(built(1_000, expenses = 9)) - 9) / MonthCity.WINDOW_ROW
        assertEquals(5f, rows)
    }

    @Test fun `the picture is described in words`() {
        assertEquals("No expenses on any day.", MonthCity.describe(MonthCity.days(month, emptyList(), day(5))))
        val spending = listOf(CityExpense(day(1), 1_248_600L), CityExpense(day(2), 31_250L))
        assertEquals("Expenses on 2 days. Most on the 1st, ₹12,486.", MonthCity.describe(MonthCity.days(month, spending, day(5))))
        assertEquals("Expenses on 1 day. Most on the 12th, ₹0.50.", MonthCity.describe(MonthCity.days(month, listOf(CityExpense(day(12), 50L)), day(5))))
    }
}
