package dev.expensetracker.prototype

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import dev.expensetracker.model.DailyReminder
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

private const val CHANNEL = "evening_reminder"
private const val NOTIFICATION_ID = 1
private const val DUE_AT = "dueAt"
private const val VISIBLE_FOR_MILLIS = 6 * 60 * 60 * 1000L

/**
 * One optional nudge a day. It never reads the ledger, so it shows nothing private and works while locked.
 * Timing is approximate on purpose: exact alarms need a permission this does not justify.
 */
class EveningReminder(private val context: Context) {
    private val preferences = context.getSharedPreferences("evening_reminder", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)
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
        schedule()
    }

    /** True when the phone's settings would hide the reminder. */
    fun blocked(): Boolean = !notifications.areNotificationsEnabled() ||
        notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE

    /** Restores an alarm lost to a force stop, without moving one that is due but running late. */
    fun ensureScheduled() {
        if (enabled && alarm(PendingIntent.FLAG_NO_CREATE) == null) schedule()
    }

    fun schedule() {
        if (!enabled) {
            alarm(PendingIntent.FLAG_NO_CREATE)?.let {
                alarms.cancel(it)
                it.cancel()
            }
            notifications.cancel(NOTIFICATION_ID)
            return
        }
        val due = DailyReminder.next(ZonedDateTime.now(), time).toInstant().toEpochMilli()
        val intent = requireNotNull(alarm(PendingIntent.FLAG_UPDATE_CURRENT, due))
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, intent)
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

    private fun alarm(flag: Int, dueAt: Long? = null): PendingIntent? = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, ReminderReceiver::class.java).apply { dueAt?.let { putExtra(DUE_AT, it) } },
        flag or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** Our own alarm carries its due time. Restarts, updates and clock changes only need the alarm set again. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminder = EveningReminder(context)
        if (!reminder.enabled) return
        val dueAt = intent.getLongExtra(DUE_AT, 0)
        when (intent.action) {
            null -> if (dueAt > 0 && DailyReminder.isTimely(Instant.ofEpochMilli(dueAt), Instant.now())) reminder.show()
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            -> Unit
            else -> return
        }
        reminder.schedule()
    }
}
