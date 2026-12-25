package dev.expensetracker.model

import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyReminderTest {
    private val nine = LocalTime.of(21, 0)
    private fun next(now: String, time: LocalTime = nine) =
        DailyReminder.next(ZonedDateTime.parse(now), time).toLocalDateTime().toString()

    @Test fun isLaterTodayUntilTheTimeArrives() {
        assertEquals("2026-12-25T21:00", next("2026-12-25T20:59:59+05:30[Asia/Kolkata]"))
        assertEquals("2026-12-25T00:05", next("2026-12-25T00:00+05:30[Asia/Kolkata]", LocalTime.of(0, 5)))
    }

    @Test fun movesToTomorrowAtOrAfterTheTimeAcrossYearEnd() {
        assertEquals("2026-12-26T21:00", next("2026-12-25T21:00+05:30[Asia/Kolkata]"))
        assertEquals("2027-01-01T21:00", next("2026-12-31T23:10+05:30[Asia/Kolkata]"))
    }

    @Test fun keepsTheClockTimeWhenClocksChange() {
        // London moves forward at 01:00 on 28 March 2027, so that day is 23 hours long.
        val now = ZonedDateTime.parse("2027-03-27T21:00Z[Europe/London]")
        val due = DailyReminder.next(now, nine)
        assertEquals("2027-03-28T21:00", due.toLocalDateTime().toString())
        assertEquals(23, java.time.Duration.between(now, due).toHours())
    }

    @Test fun staysQuietWhenDeliveredTooLate() {
        val due = Instant.parse("2026-12-25T15:30:00Z")
        assertTrue(DailyReminder.isTimely(due, due))
        assertTrue(DailyReminder.isTimely(due, due.plusSeconds(3 * 3600)))
        assertFalse(DailyReminder.isTimely(due, due.plusSeconds(3 * 3600 + 1)))
    }
}
