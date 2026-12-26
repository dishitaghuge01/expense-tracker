package dev.expensetracker.model

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MonthlyDueTest {
    @Test fun shortMonthsUseTheirLastDay() {
        assertEquals("2027-02-28", MonthlyDue.date(YearMonth.of(2027, 2), 31).toString())
        assertEquals("2028-02-29", MonthlyDue.date(YearMonth.of(2028, 2), 30).toString())
        assertEquals("2027-04-30", MonthlyDue.date(YearMonth.of(2027, 4), 31).toString())
        // The original day comes back afterwards instead of drifting to the 28th.
        assertEquals("2027-03-31", MonthlyDue.date(YearMonth.of(2027, 3), 31).toString())
    }

    @Test fun startsTodayOrLaterAndNeverInThePast() {
        val christmas = LocalDate.of(2026, 12, 25)
        assertEquals(YearMonth.of(2026, 12), MonthlyDue.firstMonth(christmas, 25))
        assertEquals(YearMonth.of(2026, 12), MonthlyDue.firstMonth(christmas, 31))
        assertEquals(YearMonth.of(2027, 1), MonthlyDue.firstMonth(christmas, 5))
        assertEquals(YearMonth.of(2027, 2), MonthlyDue.firstMonth(LocalDate.of(2027, 2, 28), 31))
    }

    @Test fun refusesDaysThatDoNotExist() {
        for (day in listOf(0, 32, -1)) {
            assertEquals("INVALID_DAY", assertThrows(IllegalArgumentException::class.java) {
                MonthlyDue.date(YearMonth.of(2027, 1), day)
            }.message)
        }
    }
}
