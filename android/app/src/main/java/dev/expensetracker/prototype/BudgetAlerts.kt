package dev.expensetracker.prototype

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.expensetracker.prototype.data.ledger.BudgetAlert
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CHANNEL = "budget_alerts"
private const val NOTIFICATION_ID = 2

fun notificationsBlocked(context: Context, channel: String): Boolean {
    val notifications = context.getSystemService(NotificationManager::class.java)
    return !notifications.areNotificationsEnabled() ||
        notifications.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE
}

/** Tells the user once a month per category at 80% and at 100%. Names the category, never an amount. */
class BudgetAlerts(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pending: Job? = null

    /** Waits until Undo has gone, so a corrected mistake neither alerts nor uses up the month's alert. */
    fun checkSoon() {
        scope.launch {
            pending?.cancel()
            pending = scope.launch {
                delay(5.seconds)
                check()
            }
        }
    }

    private suspend fun check() {
        // Left unrecorded while blocked, so the alert can still come if notifications are allowed later.
        if (notificationsBlocked(context, CHANNEL)) return
        try {
            context.expenses.takeBudgetAlerts().forEach(::show)
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // Checked again after the next expense; the home screen shows the limit either way.
        }
    }

    private fun show(alert: BudgetAlert) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.budget_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val title = if (alert.threshold == 100) R.string.budget_reached else R.string.budget_near
        val home = PendingIntent.getActivity(
            context, 1,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // One per category, so 100% replaces 80%.
        notifications.notify(
            alert.categoryId.toString(), NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_add)
                .setContentTitle(context.getString(title, alert.name))
                .setContentText(context.getString(R.string.budget_text))
                .setContentIntent(home)
                .setAutoCancel(true)
                .build(),
        )
    }
}
