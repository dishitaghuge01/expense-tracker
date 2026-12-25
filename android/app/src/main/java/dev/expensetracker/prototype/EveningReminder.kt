package dev.expensetracker.prototype

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import androidx.core.content.edit
import dev.expensetracker.model.DailyReminder
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

private const val CHANNEL = "evening_reminder"
private const val NOTIFICATION_ID = 1
private const val DUE_AT = "dueAt"
private const val VISIBLE_FOR_MILLIS = 6 * 60 * 60 * 1000L
private const val WINDOW_MILLIS = 10 * 60 * 1000L

/**
 * One optional nudge a day. It never reads the ledger, so it shows nothing private and works while locked.
 * A system job rather than an alarm: vivo deletes an app's alarms once it freezes the app in the background.
 * Jobs also survive restarts. Timing is approximate on purpose, because exact alarms need a permission.
 */
class EveningReminder(private val context: Context) {
    private val preferences = context.getSharedPreferences("evening_reminder", Context.MODE_PRIVATE)
    private val jobs = context.getSystemService(JobScheduler::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    val enabled: Boolean get() = preferences.getBoolean("enabled", false)
    val time: LocalTime
        get() = LocalTime.ofSecondOfDay(
            preferences.getInt("minuteOfDay", DailyReminder.DEFAULT_TIME.toSecondOfDay() / 60) * 60L,
        )

    fun set(enabled: Boolean, time: LocalTime) {
        preferences.edit {
            putBoolean("enabled", enabled)
            putInt("minuteOfDay", time.toSecondOfDay() / 60)
        }
        jobs.allPendingJobs.filter { it.service.className == ReminderJob::class.java.name }.forEach { jobs.cancel(it.id) }
        if (enabled) schedule() else notifications.cancel(NOTIFICATION_ID)
    }

    /** True when the phone's settings would hide the reminder. */
    fun blocked(): Boolean = !notifications.areNotificationsEnabled() ||
        notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE

    /** A force stop removes the job; opening the app in any way puts it back. */
    fun ensureScheduled() {
        if (enabled && jobs.allPendingJobs.none { it.service.className == ReminderJob::class.java.name }) schedule()
    }

    fun schedule() {
        val now = ZonedDateTime.now()
        val due = DailyReminder.next(now, time)
        val wait = Duration.between(now, due).toMillis()
        // Alternate between two IDs, because scheduling a job under its own running ID would stop it.
        val id = 1 + (due.toLocalDate().toEpochDay() % 2).toInt()
        jobs.schedule(
            JobInfo.Builder(id, ComponentName(context, ReminderJob::class.java))
                .setMinimumLatency(wait)
                .setOverrideDeadline(wait + WINDOW_MILLIS)
                .setPersisted(true)
                .setExtras(PersistableBundle().apply { putLong(DUE_AT, due.toInstant().toEpochMilli()) })
                .build(),
        )
    }

    fun show() {
        if (blocked()) return
        notifications.createNotificationChannel(
            NotificationChannel(
                CHANNEL, context.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        notifications.notify(
            NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_add)
                .setContentTitle(context.getString(R.string.reminder_title))
                .setContentText(context.getString(R.string.reminder_text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(quickAddPendingIntent(context))
                .setAutoCancel(true)
                .setTimeoutAfter(VISIBLE_FOR_MILLIS)
                .build(),
        )
    }
}

class ReminderJob : JobService() {
    override fun onStartJob(parameters: JobParameters): Boolean {
        val reminder = EveningReminder(this)
        if (!reminder.enabled) return false
        val due = Instant.ofEpochMilli(parameters.extras.getLong(DUE_AT))
        if (DailyReminder.isTimely(due, Instant.now())) reminder.show()
        reminder.schedule()
        return false
    }

    override fun onStopJob(parameters: JobParameters): Boolean = false
}
