package com.harold.tvremote

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * 1x1 widget that toggles [AppStore.forceRotate180] on tap and reflects the on/off
 * state with a teal ON / gray OFF glass tile, icon, and status text.
 */
class RotationToggleWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            updateWidget(context, appWidgetManager, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_ROTATE_TOGGLE) return

        // Flip synchronously on the main thread. The previous async version raced:
        // refreshAll() repainted the widget with the OLD state before the flip landed.
        val store = AppStore(context)
        store.forceRotate180 = !store.forceRotate180
        refreshAll(context)
    }

    companion object {
        const val ACTION_ROTATE_TOGGLE = "com.harold.tvremote.ACTION_ROTATE_TOGGLE"

        /** Accent teal used when forceRotate180 is ON (matches the app's dark-theme accent). */
        private val ICON_ON_COLOR = 0xFF22A99A.toInt()
        /** Dim gray used when forceRotate180 is OFF. */
        private val ICON_OFF_COLOR = 0xFF9AA0AA.toInt()

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, RotationToggleWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            ids.forEach { id -> updateWidget(context, manager, id) }
        }

        fun updateWidget(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            val store = AppStore(context)
            val isOn = store.forceRotate180

            val bgRes = if (isOn) R.drawable.widget_bg_dark else R.drawable.widget_bg_light
            val iconRes = if (isOn) R.drawable.widget_ic_rotate_on else R.drawable.widget_ic_rotate_off
            val tint = if (isOn) ICON_ON_COLOR else ICON_OFF_COLOR

            val views = RemoteViews(context.packageName, R.layout.widget_rotation_toggle)
            views.setInt(R.id.widget_root, "setBackgroundResource", bgRes)
            views.setImageViewResource(R.id.widget_rotate_icon, iconRes)
            views.setInt(R.id.widget_rotate_icon, "setColorFilter", tint)
            views.setTextViewText(R.id.widget_rotate_label, "Rotate")
            views.setTextViewText(R.id.widget_rotate_state, if (isOn) "ON" else "OFF")

            val toggleIntent = Intent(context, RotationToggleWidgetProvider::class.java).apply {
                action = ACTION_ROTATE_TOGGLE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                appWidgetId,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            // Whole tile is the tap target (bigger hit area than the icon alone).
            views.setOnClickPendingIntent(R.id.widget_root, pi)

            manager.updateAppWidget(appWidgetId, views)
        }
    }
}
