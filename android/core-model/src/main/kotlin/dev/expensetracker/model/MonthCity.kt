package dev.expensetracker.model

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.ceil
import kotlin.math.pow

/**
 * One day of the month as a picture: a building if anything was spent, a tree if not, and a street lamp if the day is
 * still to come. Today without spending is a lamp too, because it is not over. [people] has one number for each expense.
 */
data class CityDay(val date: LocalDate, val spentPaise: Long, val people: List<Int>, val open: Boolean) {
    val expenses: Int get() = people.size
}

/** One expense for the picture. [person] says whose it is: 0 is you. */
data class CityExpense(val date: LocalDate, val paise: Long, val person: Int = 0)

/** The month as a street, one building a day. Sizes are in dp. */
object MonthCity {
    const val TALLEST = 150f
    const val WINDOW_ROW = 7.5f

    /** [spending] holds each expense, without refunds: a refund does not undo that the day had an expense. */
    fun days(month: YearMonth, spending: List<CityExpense>, today: LocalDate): List<CityDay> {
        val byDay = spending.groupBy { it.date }
        return (1..month.lengthOfMonth()).map { month.atDay(it) }.map { date ->
            val spent = byDay[date].orEmpty()
            // One person's windows are next to each other.
            CityDay(date, Inr.sumPaise(spent.map { it.paise }), spent.map { it.person }.sorted(), date >= today)
        }
    }

    /** Compressed, so rent does not flatten every other day, but never too low for one window an expense. */
    fun height(day: CityDay): Float {
        if (day.expenses == 0) return 0f
        val bySpending = 10 + (day.spentPaise / 100.0).pow(0.42).toFloat() * 2.65f
        val byWindows = 9 + ceil(day.expenses / 2f) * WINDOW_ROW
        return maxOf(byWindows, bySpending).coerceAtMost(TALLEST)
    }

    /** What the picture says, for someone who cannot see it. */
    fun describe(days: List<CityDay>): String {
        val built = days.filter { it.expenses > 0 }
        val most = built.maxByOrNull { it.spentPaise } ?: return "No expenses on any day."
        return "Expenses on ${built.size} ${if (built.size == 1) "day" else "days"}. " +
            "Most on the ${ordinal(most.date.dayOfMonth)}, ${Inr.short(most.spentPaise)}."
    }

    private fun ordinal(day: Int) = "$day" + when {
        day in 11..13 -> "th"
        day % 10 == 1 -> "st"
        day % 10 == 2 -> "nd"
        day % 10 == 3 -> "rd"
        else -> "th"
    }
}
