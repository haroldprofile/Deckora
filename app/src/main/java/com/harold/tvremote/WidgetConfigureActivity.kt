package com.harold.tvremote

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class WidgetConfigureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)

        val appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val store = AppStore(this)
        val devices = store.loadSavedDevices()
        val existing = store.loadWidgetConfig(appWidgetId)

        setContent {
            val useDark = when (store.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            TvTheme(darkTheme = useDark) {
                WidgetConfigureScreen(
                    devices = devices,
                    initialDeviceId = existing?.deviceId ?: store.selectedSavedDeviceId ?: devices.firstOrNull()?.id,
                    initialStyle = existing?.style ?: store.inAppCardStyle,
                    initialButtons = existing?.buttons ?: WidgetAction.dpadAndTextButtons,
                    onSave = { device, style, buttons ->
                        store.saveWidgetConfig(WidgetConfig(appWidgetId, device.id, style, buttons))
                        val manager = AppWidgetManager.getInstance(this)
                        TvRemoteWidgetProvider.updateWidget(this, manager, appWidgetId)
                        setResult(
                            RESULT_OK,
                            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        )
                        finish()
                    },
                    onOpenApp = {
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    }
                )
            }
        }
    }
}

@Composable
private fun WidgetConfigureScreen(
    devices: List<SavedDevice>,
    initialDeviceId: String?,
    initialStyle: WidgetStyle,
    initialButtons: List<WidgetAction>,
    onSave: (SavedDevice, WidgetStyle, List<WidgetAction>) -> Unit,
    onOpenApp: () -> Unit
) {
    var selectedDeviceId by remember { mutableStateOf(initialDeviceId) }
    var selectedStyle by remember {
        mutableStateOf(if (initialStyle == WidgetStyle.LIGHT) WidgetStyle.LIGHT else WidgetStyle.DARK)
    }
    var selectedButtons by remember { mutableStateOf(initialButtons.ifEmpty { WidgetAction.defaultButtons }) }

    GlassScaffoldBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("Configure Deckora widget", color = TextMain, fontSize = 22.sp, fontWeight = FontWeight.Bold)

            SectionCardPublic("Appearance") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WidgetStyle.selectableStyles.forEach { style ->
                        Key3D(
                            label = style.label,
                            modifier = Modifier.weight(1f),
                            base = if (selectedStyle == style) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 12.sp
                        ) { selectedStyle = style }
                    }
                }
            }

            SectionCardPublic("Buttons to display (${selectedButtons.size})") {
                Text(
                    text = "Pick any keys including arrow D-Pad (▲ ▼ ◀ ▶) and ⌨ Text (opens keyboard input). Resize the widget on your home screen to show more rows.",
                    color = TextDim,
                    fontSize = 12.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Key3D(
                        label = "D-Pad + Text",
                        modifier = Modifier.weight(1f),
                        base = if (selectedButtons == WidgetAction.dpadAndTextButtons) Accent else KeyBase,
                        faceHeight = 42.dp,
                        fontSize = 11.sp
                    ) { selectedButtons = WidgetAction.dpadAndTextButtons }
                    Key3D(
                        label = "Compact",
                        modifier = Modifier.weight(1f),
                        base = if (selectedButtons == WidgetAction.defaultButtons) Accent else KeyBase,
                        faceHeight = 42.dp,
                        fontSize = 11.sp
                    ) { selectedButtons = WidgetAction.defaultButtons }
                    Key3D(
                        label = "All Keys",
                        modifier = Modifier.weight(1f),
                        base = if (selectedButtons.size == WidgetAction.values().size) Accent else KeyBase,
                        faceHeight = 42.dp,
                        fontSize = 11.sp
                    ) { selectedButtons = WidgetAction.values().toList() }
                }
                WidgetAction.values().toList().chunked(3).forEach { rowActions ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rowActions.forEach { action ->
                            val enabled = action in selectedButtons
                            Key3D(
                                label = if (enabled) "✓ ${action.label}" else action.label,
                                modifier = Modifier.weight(1f),
                                base = if (enabled) Accent else KeyBase,
                                faceHeight = 44.dp,
                                fontSize = 11.sp
                            ) {
                                selectedButtons = if (enabled) {
                                    if (selectedButtons.size > 1) selectedButtons - action else selectedButtons
                                } else {
                                    selectedButtons + action
                                }
                            }
                        }
                        repeat(3 - rowActions.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            SectionCardPublic("Select saved device") {
                if (devices.isEmpty()) {
                    Text(
                        "No saved devices found yet. Open Deckora, connect or build a device, and save it in the Devices tab first.",
                        color = TextDim,
                        fontSize = 13.sp
                    )
                    Key3D("Open Deckora", Modifier.fillMaxWidth(), base = Accent) {
                        onOpenApp()
                    }
                } else {
                    devices.forEach { device ->
                        val selected = device.id == selectedDeviceId
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PanelElevated, RoundedCornerShape(16.dp))
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) Accent else BorderSubtle,
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(device.name, color = TextMain, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(device.type.label, color = TextDim, fontSize = 12.sp)
                            Key3D(
                                label = if (selected) "Selected" else "Choose",
                                modifier = Modifier.fillMaxWidth(),
                                base = if (selected) Accent else KeyBase,
                                faceHeight = 48.dp,
                                fontSize = 13.sp
                            ) { selectedDeviceId = device.id }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    val chosen = devices.firstOrNull { it.id == selectedDeviceId } ?: devices.first()
                    Key3D("Save widget", Modifier.fillMaxWidth(), base = Accent) {
                        onSave(chosen, selectedStyle, selectedButtons)
                    }
                }
            }
        }
    }
}
