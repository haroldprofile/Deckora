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
import androidx.compose.ui.graphics.toArgb
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TvRemoteWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            updateWidget(context, appWidgetManager, id)
        }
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
            is WidgetExecutionPlan.OpenKeyboard -> {
                openKeyboard(context, plan.device?.id)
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

    private fun openKeyboard(context: Context, deviceId: String?) {
        val launch = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_KEYBOARD, true)
            if (!deviceId.isNullOrBlank()) {
                putExtra(MainActivity.EXTRA_TARGET_DEVICE_ID, deviceId)
            }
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

        private val ROW_IDS = intArrayOf(
            R.id.widget_crow_0,
            R.id.widget_crow_1,
            R.id.widget_crow_2,
            R.id.widget_crow_3,
            R.id.widget_crow_4
        )
        private val BTN_IDS = intArrayOf(
            R.id.widget_cbtn_0, R.id.widget_cbtn_1, R.id.widget_cbtn_2, R.id.widget_cbtn_3, R.id.widget_cbtn_4,
            R.id.widget_cbtn_5, R.id.widget_cbtn_6, R.id.widget_cbtn_7, R.id.widget_cbtn_8, R.id.widget_cbtn_9,
            R.id.widget_cbtn_10, R.id.widget_cbtn_11, R.id.widget_cbtn_12, R.id.widget_cbtn_13, R.id.widget_cbtn_14,
            R.id.widget_cbtn_15, R.id.widget_cbtn_16, R.id.widget_cbtn_17, R.id.widget_cbtn_18, R.id.widget_cbtn_19,
            R.id.widget_cbtn_20, R.id.widget_cbtn_21, R.id.widget_cbtn_22, R.id.widget_cbtn_23, R.id.widget_cbtn_24
        )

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
            val isLight = style == WidgetStyle.LIGHT
            val palette = if (isLight) LightTvPalette else DarkTvPalette
            val selectedButtons = config?.buttons?.ifEmpty { WidgetAction.defaultButtons } ?: WidgetAction.defaultButtons

            val options = manager.getAppWidgetOptions(appWidgetId)
            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120)
            val (visibleRows, visibleCols) = CustomRemoteWidgetProvider.computeGridDimensions(minW, minH)

            val views = RemoteViews(context.packageName, R.layout.widget_custom_remote)
            val bgRes = if (isLight) R.drawable.widget_bg_light else R.drawable.widget_bg_dark
            val titleColor = if (isLight) Color.parseColor("#0F172A") else Color.parseColor("#F1F5F9")
            val subtitleColor = if (isLight) Color.parseColor("#475569") else Color.parseColor("#94A3B8")

            views.setInt(R.id.widget_custom_root, "setBackgroundResource", bgRes)
            views.setViewVisibility(R.id.widget_custom_header, if (visibleRows == 1) View.GONE else View.VISIBLE)
            views.setTextViewText(R.id.widget_custom_title, device?.name ?: "Deckora")
            views.setTextColor(R.id.widget_custom_title, titleColor)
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
            } ?: "Open Deckora to save a device"
            views.setTextViewText(R.id.widget_custom_subtitle, subtitleOverride ?: defaultSubtitle)
            views.setTextColor(R.id.widget_custom_subtitle, subtitleColor)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPi = PendingIntent.getActivity(
                context,
                appWidgetId * 64 + 63,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_custom_header, openPi)

            var btnIdx = 0
            val cellW = (minW / visibleCols).coerceIn(56, 140) * 2
            val cellH = ((minH - 28).coerceAtLeast(48) / visibleRows).coerceIn(48, 120) * 2
            for (r in 0 until 5) {
                val rowHasAny = r < visibleRows && btnIdx < selectedButtons.size
                views.setViewVisibility(ROW_IDS[r], if (rowHasAny) View.VISIBLE else View.GONE)
                for (c in 0 until 5) {
                    val slotId = BTN_IDS[r * 5 + c]
                    if (rowHasAny && c < visibleCols && btnIdx < selectedButtons.size) {
                        val action = selectedButtons[btnIdx++]
                        val colorRole = when (action) {
                            WidgetAction.POWER -> CustomIrButtonColor.DANGER
                            WidgetAction.OK, WidgetAction.TEXT_INPUT -> CustomIrButtonColor.ACCENT
                            else -> CustomIrButtonColor.NEUTRAL
                        }
                        val baseCompose = colorRole.resolveColor(palette, CustomIrButtonRole.NAV)
                        val fgCompose = resolveKeyLabelColor(baseCompose, palette)
                        val pseudoButton = CustomIrButton(
                            id = action.name,
                            label = action.label,
                            role = if (action == WidgetAction.POWER) CustomIrButtonRole.POWER else CustomIrButtonRole.NAV,
                            frequencyHz = 38000,
                            pattern = intArrayOf(),
                            colorRole = colorRole
                        )
                        val bmp = CustomIrWidgetButtonRenderer.renderButtonBitmap(
                            button = pseudoButton,
                            widthPx = cellW,
                            heightPx = cellH,
                            bgColorInt = baseCompose.toArgb(),
                            fgColorInt = fgCompose.toArgb(),
                            borderColorInt = palette.borderSubtle.toArgb()
                        )
                        views.setViewVisibility(slotId, View.VISIBLE)
                        views.setImageViewBitmap(slotId, bmp)
                        views.setContentDescription(slotId, action.label)

                        val pi = if (action == WidgetAction.TEXT_INPUT) {
                            val kbIntent = Intent(context, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                putExtra(MainActivity.EXTRA_OPEN_KEYBOARD, true)
                                if (device != null) {
                                    putExtra(MainActivity.EXTRA_TARGET_DEVICE_ID, device.id)
                                }
                            }
                            PendingIntent.getActivity(
                                context,
                                appWidgetId * 64 + action.ordinal,
                                kbIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                        } else {
                            val cmdIntent = Intent(context, TvRemoteWidgetProvider::class.java).apply {
                                this.action = ACTION_WIDGET_COMMAND
                                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                                putExtra(EXTRA_WIDGET_ACTION, action.name)
                            }
                            PendingIntent.getBroadcast(
                                context,
                                appWidgetId * 64 + action.ordinal,
                                cmdIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                        }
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
