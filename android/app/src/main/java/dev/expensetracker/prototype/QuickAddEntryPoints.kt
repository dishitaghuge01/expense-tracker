package dev.expensetracker.prototype

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

private fun quickAddIntent(context: Context) =
    Intent(context, QuickAddActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

internal fun quickAddPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 0, quickAddIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/** Swipe down, tap: works on every supported phone, whatever gestures the maker offers. */
class QuickAddTileService : TileService() {
    override fun onStartListening() {
        // A shortcut, not a switch, so it never looks "on".
        qsTile?.apply { state = Tile.STATE_INACTIVE }?.updateTile()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun(::openQuickAdd) else openQuickAdd()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openQuickAdd() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(quickAddPendingIntent(this))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(quickAddIntent(this))
        }
    }
}

class QuickAddWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.quick_add_widget)
        views.setOnClickPendingIntent(R.id.quick_add_button, quickAddPendingIntent(context))
        manager.updateAppWidget(widgetIds, views)
    }
}
