package dev.expensetracker.model

import java.time.LocalDate
import java.time.YearMonth

/** Due dates for something paid once a month, such as rent on the 5th. */
object MonthlyDue {
    fun requireDay(day: Int) = require(day in 1..31) { "INVALID_DAY" }

    /** The 31st means the last day of a shorter month. */
    fun date(month: YearMonth, day: Int): LocalDate {
        requireDay(day)
        return month.atDay(minOf(day, month.lengthOfMonth()))
    }

    /** First due date on or after [today]; an earlier day this month is taken as already dealt with. */
    fun firstMonth(today: LocalDate, day: Int): YearMonth {
        val month = YearMonth.from(today)
        return if (date(month, day).isBefore(today)) month.plusMonths(1) else month
    }
}
