package com.harold.tvremote

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TvRemoteWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            updateWidget(context, appWidgetManager, id)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = AppStore(context)
        appWidgetIds.forEach { id ->
            store.deleteWidgetConfig(id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_WIDGET_COMMAND) return

        val appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        val actionName = intent.getStringExtra(EXTRA_WIDGET_ACTION) ?: return
        val action = WidgetAction.values().firstOrNull { it.name == actionName } ?: return

        val pendingResult = goAsync()
        thread(name = "tvremote-widget-cmd") {
            try {
                executeWidgetCommand(context, appWidgetId, action)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun executeWidgetCommand(context: Context, appWidgetId: Int, action: WidgetAction) {
        val store = AppStore(context)
        val devices = store.loadSavedDevices()
        val config = if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            store.loadWidgetConfig(appWidgetId)
        } else {
            null
        }
        val targetDevice = config?.deviceId?.let { id -> devices.firstOrNull { it.id == id } }
            ?: store.selectedSavedDeviceId?.let { id -> devices.firstOrNull { it.id == id } }
            ?: devices.firstOrNull()

        val customRemotes = store.loadCustomIrRemotes()
        val customRemote = targetDevice?.takeIf { it.type == SavedDeviceType.CUSTOM_IR }
            ?.let { d -> customRemotes.firstOrNull { it.id == d.irRemoteId } }

        val plan = WidgetCommandPlanner.plan(targetDevice, action, customRemote)
        val manager = AppWidgetManager.getInstance(context)

        when (plan) {
            is WidgetExecutionPlan.CustomIrKey -> {
                val controller = IrBlasterController(
                    HybridIrTransmitter(context),
                    IrDatabase.defaultProfile(ApplianceCategory.TV)
                )
                val res = controller.sendCustomSignal(IrSignal(plan.button.frequencyHz, plan.button.pattern))
                val feedback = if (res is SendResult.Ok) "Sent ${plan.button.label}" else (res as SendResult.NotSupported).message
                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    updateWidget(context, manager, appWidgetId, subtitleOverride = feedback)
                }
            }
            is WidgetExecutionPlan.WifiKey -> {
                val brand = plan.device.brand
                if (brand == null || !brand.supportsWifi || plan.device.host.isBlank()) {
                    openApp(context)
                    return
                }
                val token = store.tokenFor(brand, plan.device.host)
                if (token == null && brand.protocol == BrandProtocol.ANDROID_TV_V2) {
                    openApp(context)
                    return
                }
                val controller = BrandRegistry.controllerFor(brand, plan.device.host, token)
                if (controller == null) {
                    openApp(context)
                    return
                }
                val pairedLatch = CountDownLatch(1)
                controller.onStatus = { status ->
                    if (status == "Paired") pairedLatch.countDown()
                }
                controller.onToken = { newToken ->
                    store.saveToken(brand, plan.device.host, newToken)
                }
                try {
                    controller.connect()
                    val paired = pairedLatch.await(2_500L, TimeUnit.MILLISECONDS)
                    if (!paired) {
                        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                            updateWidget(context, manager, appWidgetId, subtitleOverride = "Open app to pair")
                        }
                        openApp(context)
                        return
                    }
                    val res = controller.sendKey(plan.key)
                    Thread.sleep(150L)
                    val feedback = if (res is SendResult.Ok) {
                        "Sent ${action.label}"
                    } else {
                        (res as SendResult.NotSupported).message
                    }
                    if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                        updateWidget(context, manager, appWidgetId, subtitleOverride = feedback)
                    }
                } catch (_: Exception) {
                    if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                        updateWidget(context, manager, appWidgetId, subtitleOverride = "Connection failed")
                    }
                } finally {
                    controller.close()
                }
            }
            is WidgetExecutionPlan.OpenAppPrompt -> {
                openApp(context)
            }
        }
    }

    private fun openApp(context: Context) {
        val launch = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        context.startActivity(launch)
    }

    companion object {
        const val ACTION_WIDGET_COMMAND = "com.harold.tvremote.ACTION_WIDGET_COMMAND"
        const val EXTRA_WIDGET_ACTION = "extra_widget_action"

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, TvRemoteWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            ids.forEach { id -> updateWidget(context, manager, id) }
        }

        fun updateWidget(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            subtitleOverride: String? = null
        ) {
            val store = AppStore(context)
            val config = store.loadWidgetConfig(appWidgetId)
            val devices = store.loadSavedDevices()
            val device = config?.deviceId?.let { id -> devices.firstOrNull { it.id == id } }
                ?: store.selectedSavedDeviceId?.let { id -> devices.firstOrNull { it.id == id } }
                ?: devices.firstOrNull()
            val style = config?.style ?: store.inAppCardStyle

            val views = RemoteViews(context.packageName, R.layout.widget_tv_remote)
            val bgRes = when (style) {
                WidgetStyle.LIGHT -> R.drawable.widget_bg_light
                WidgetStyle.DARK -> R.drawable.widget_bg_dark
                WidgetStyle.GLASSMORPHISM -> R.drawable.widget_bg_glass
            }
            val btnRes = when (style) {
                WidgetStyle.LIGHT -> R.drawable.widget_btn_light
                WidgetStyle.DARK -> R.drawable.widget_btn_dark
                WidgetStyle.GLASSMORPHISM -> R.drawable.widget_btn_glass
            }
            val titleColor = when (style) {
                WidgetStyle.LIGHT -> Color.parseColor("#172033")
                WidgetStyle.DARK -> Color.parseColor("#F1F3F8")
                WidgetStyle.GLASSMORPHISM -> Color.WHITE
            }
            val subtitleColor = when (style) {
                WidgetStyle.LIGHT -> Color.parseColor("#56627C")
                WidgetStyle.DARK -> Color.parseColor("#A6AEC6")
                WidgetStyle.GLASSMORPHISM -> Color.parseColor("#E6FFFFFF")
            }

            views.setInt(R.id.widget_root, "setBackgroundResource", bgRes)
            views.setTextViewText(R.id.widget_title, device?.name ?: "RemoteHub")
            views.setTextColor(R.id.widget_title, titleColor)
            val defaultSubtitle = device?.let {
                when (it.type) {
                    SavedDeviceType.WIFI_TV -> "${it.brand?.label ?: "Wi-Fi"} · ${it.host}"
                    SavedDeviceType.WIFI_INPUT -> if (it.id.startsWith("winput:p2p:")) {
                        "Wi-Fi Direct · ${it.host}"
                    } else {
                        "Wi-Fi Input · ${it.host}"
                    }
                    SavedDeviceType.BLUETOOTH_HID -> "Bluetooth · ${it.btAddress}"
                    SavedDeviceType.CUSTOM_IR -> "Custom IR"
                }
            } ?: "Open RemoteHub to save a device"
            views.setTextViewText(R.id.widget_subtitle, subtitleOverride ?: defaultSubtitle)
            views.setTextColor(R.id.widget_subtitle, subtitleColor)

            val buttonViews = listOf(
                R.id.widget_btn_power to WidgetAction.POWER,
                R.id.widget_btn_vol_down to WidgetAction.VOL_DOWN,
                R.id.widget_btn_mute to WidgetAction.MUTE,
                R.id.widget_btn_vol_up to WidgetAction.VOL_UP,
                R.id.widget_btn_back to WidgetAction.BACK,
                R.id.widget_btn_home to WidgetAction.HOME,
                R.id.widget_btn_ok to WidgetAction.OK
            )

            buttonViews.forEach { (viewId, action) ->
                if (action != WidgetAction.POWER) {
                    views.setInt(viewId, "setBackgroundResource", btnRes)
                    views.setTextColor(viewId, titleColor)
                }
                val cmdIntent = Intent(context, TvRemoteWidgetProvider::class.java).apply {
                    this.action = ACTION_WIDGET_COMMAND
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    putExtra(EXTRA_WIDGET_ACTION, action.name)
                }
                val pi = PendingIntent.getBroadcast(
                    context,
                    appWidgetId * 16 + action.ordinal,
                    cmdIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(viewId, pi)
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPi = PendingIntent.getActivity(
                context,
                appWidgetId * 16 + 15,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_title, openPi)

            manager.updateAppWidget(appWidgetId, views)
        }
    }
}
