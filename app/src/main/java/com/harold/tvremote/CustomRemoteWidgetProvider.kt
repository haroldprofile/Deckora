package com.harold.tvremote

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import kotlin.concurrent.thread

/**
 * Resizable home-screen widget displaying a chosen [CustomIrRemote]'s own buttons in a clean
 * Material 3 grid (4x2 default, expanding up to 16 buttons when resized).
 */
class CustomRemoteWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id -> updateWidget(context, appWidgetManager, id) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        updateWidget(context, appWidgetManager, appWidgetId)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = AppStore(context)
        appWidgetIds.forEach { store.removeCustomRemoteWidgetConfig(it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_CUSTOM_WIDGET_BUTTON) return

        val appWidgetId = intent.getIntExtra(EXTRA_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val buttonId = intent.getStringExtra(EXTRA_BUTTON_ID).orEmpty()
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID || buttonId.isEmpty()) return

        val pendingResult = goAsync()
        thread(name = "custom-widget-ir") {
            try {
                val store = AppStore(context)
                val manager = AppWidgetManager.getInstance(context)
                val cfg = store.loadCustomRemoteWidgetConfig(appWidgetId)
                val remote = store.loadCustomIrRemotes().firstOrNull { it.id == cfg?.deviceId }
                val button = remote?.buttons?.firstOrNull { it.id == buttonId }
                if (button == null) {
                    updateWidget(context, manager, appWidgetId, "Button not found")
                    return@thread
                }
                val transmitter = HybridIrTransmitter(context.applicationContext)
                val controller = IrBlasterController(transmitter, IrDatabase.defaultProfile(ApplianceCategory.TV))
                val res = controller.sendCustomSignal(IrSignal(button.frequencyHz, button.pattern))
                val feedback = if (res is SendResult.Ok) {
                    Haptics.vibrateIrBlast(context.applicationContext)
                    "Sent ${button.label}"
                } else {
                    (res as SendResult.NotSupported).message
                }
                updateWidget(context, manager, appWidgetId, feedback)
            } catch (e: Exception) {
                val manager = AppWidgetManager.getInstance(context)
                updateWidget(context, manager, appWidgetId, e.message ?: "IR failed")
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_CUSTOM_WIDGET_BUTTON = "com.harold.tvremote.ACTION_CUSTOM_WIDGET_BUTTON"
        const val EXTRA_WIDGET_ID = "extra_custom_widget_id"
        const val EXTRA_BUTTON_ID = "extra_custom_button_id"

        private val ROW_IDS = intArrayOf(
            R.id.widget_crow_0,
            R.id.widget_crow_1,
            R.id.widget_crow_2,
            R.id.widget_crow_3
        )
        private val BTN_IDS = intArrayOf(
            R.id.widget_cbtn_0, R.id.widget_cbtn_1, R.id.widget_cbtn_2, R.id.widget_cbtn_3,
            R.id.widget_cbtn_4, R.id.widget_cbtn_5, R.id.widget_cbtn_6, R.id.widget_cbtn_7,
            R.id.widget_cbtn_8, R.id.widget_cbtn_9, R.id.widget_cbtn_10, R.id.widget_cbtn_11,
            R.id.widget_cbtn_12, R.id.widget_cbtn_13, R.id.widget_cbtn_14, R.id.widget_cbtn_15
        )

        /** Computes how many rows (2..4) and columns (2..4) fit cleanly at the widget's current dp size. */
        internal fun computeGridDimensions(minWidthDp: Int, minHeightDp: Int): Pair<Int, Int> {
            val cols = when {
                minWidthDp >= 240 -> 4
                minWidthDp >= 170 -> 3
                else -> 2
            }
            val rows = when {
                minHeightDp >= 240 -> 4
                minHeightDp >= 175 -> 3
                else -> 2
            }
            return rows to cols
        }

        fun updateAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, CustomRemoteWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            ids.forEach { id -> updateWidget(context, manager, id) }
        }

        fun updateWidget(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            statusOverride: String? = null
        ) {
            val store = AppStore(context)
            val cfg = store.loadCustomRemoteWidgetConfig(appWidgetId)
            val remotes = store.loadCustomIrRemotes()
            val remote = remotes.firstOrNull { it.id == cfg?.deviceId } ?: remotes.firstOrNull()
            val style = if (cfg?.style == WidgetStyle.LIGHT) WidgetStyle.LIGHT else WidgetStyle.DARK

            val options = manager.getAppWidgetOptions(appWidgetId)
            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
            val (visibleRows, visibleCols) = computeGridDimensions(minW, minH)

            val views = RemoteViews(context.packageName, R.layout.widget_custom_remote)
            val bgRes = if (style == WidgetStyle.LIGHT) R.drawable.widget_bg_light else R.drawable.widget_bg_dark
            val btnRes = if (style == WidgetStyle.LIGHT) R.drawable.widget_btn_light else R.drawable.widget_btn_dark
            val titleColor = if (style == WidgetStyle.LIGHT) Color.parseColor("#0F172A") else Color.parseColor("#F1F5F9")
            val subColor = if (style == WidgetStyle.LIGHT) Color.parseColor("#475569") else Color.parseColor("#94A3B8")

            views.setInt(R.id.widget_custom_root, "setBackgroundResource", bgRes)
            views.setTextViewText(R.id.widget_custom_title, remote?.name ?: "No Custom Remote")
            views.setTextColor(R.id.widget_custom_title, titleColor)
            views.setTextViewText(
                R.id.widget_custom_subtitle,
                statusOverride ?: remote?.let { "${it.applianceType} · ${it.buttons.size} keys" } ?: "Tap to open Deckora"
            )
            views.setTextColor(R.id.widget_custom_subtitle, subColor)

            // Header opens Deckora
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPending = PendingIntent.getActivity(
                context,
                appWidgetId * 100 + 99,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_custom_header, openPending)

            val buttons = remote?.buttons.orEmpty()
            var btnIdx = 0
            for (r in 0 until 4) {
                val rowHasAny = r < visibleRows && btnIdx < buttons.size
                views.setViewVisibility(ROW_IDS[r], if (rowHasAny) View.VISIBLE else View.GONE)
                for (c in 0 until 4) {
                    val slotId = BTN_IDS[r * 4 + c]
                    if (rowHasAny && c < visibleCols && btnIdx < buttons.size) {
                        val button = buttons[btnIdx++]
                        val isPower = button.role == CustomIrButtonRole.POWER
                        views.setViewVisibility(slotId, View.VISIBLE)
                        views.setTextViewText(slotId, button.label)
                        views.setInt(
                            slotId,
                            "setBackgroundResource",
                            if (isPower) R.drawable.widget_btn_power else btnRes
                        )
                        views.setTextColor(slotId, if (isPower) Color.WHITE else titleColor)

                        val cmdIntent = Intent(context, CustomRemoteWidgetProvider::class.java).apply {
                            action = ACTION_CUSTOM_WIDGET_BUTTON
                            putExtra(EXTRA_WIDGET_ID, appWidgetId)
                            putExtra(EXTRA_BUTTON_ID, button.id)
                        }
                        val pi = PendingIntent.getBroadcast(
                            context,
                            appWidgetId * 100 + (r * 4 + c),
                            cmdIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        views.setOnClickPendingIntent(slotId, pi)
                    } else {
                        views.setViewVisibility(slotId, View.GONE)
                    }
                }
            }

            manager.updateAppWidget(appWidgetId, views)
        }
    }
}
