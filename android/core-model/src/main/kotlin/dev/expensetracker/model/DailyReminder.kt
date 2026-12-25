package dev.expensetracker.model

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

/** When the evening reminder is next due, in the phone's own time zone. */
object DailyReminder {
    val DEFAULT_TIME: LocalTime = LocalTime.of(21, 0)

    /** Phones may deliver late to save battery. Past this, "today" could be wrong, so stay quiet. */
    private val LATEST = Duration.ofHours(3)

    /** Strictly after [now], so a reminder that has just been shown is never due again the same day. */
    fun next(now: ZonedDateTime, time: LocalTime): ZonedDateTime {
        val today = now.toLocalDate().atTime(time).atZone(now.zone)
        return if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(time).atZone(now.zone)
    }

    fun isTimely(due: Instant, now: Instant): Boolean = !now.isAfter(due.plus(LATEST))
}
