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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class CustomRemoteWidgetConfigureActivity : ComponentActivity() {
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
        val remotes = store.loadCustomIrRemotes()
        val existing = store.loadCustomRemoteWidgetConfig(appWidgetId)

        setContent {
            val useDark = resolveDarkTheme(store.themeMode, isSystemInDarkTheme())
            DeckoraTheme(darkTheme = useDark) {
                CustomRemoteWidgetConfigureScreen(
                    remotes = remotes,
                    initialRemoteId = existing?.deviceId ?: store.selectedCustomIrRemoteId ?: remotes.firstOrNull()?.id,
                    initialStyle = if (existing?.style == WidgetStyle.LIGHT) WidgetStyle.LIGHT else WidgetStyle.DARK,
                    onSave = { remote, style ->
                        store.saveCustomRemoteWidgetConfig(WidgetConfig(appWidgetId, remote.id, style))
                        val manager = AppWidgetManager.getInstance(this)
                        CustomRemoteWidgetProvider.updateWidget(this, manager, appWidgetId)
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
private fun CustomRemoteWidgetConfigureScreen(
    remotes: List<CustomIrRemote>,
    initialRemoteId: String?,
    initialStyle: WidgetStyle,
    onSave: (CustomIrRemote, WidgetStyle) -> Unit,
    onOpenApp: () -> Unit
) {
    var selectedRemoteId by remember { mutableStateOf(initialRemoteId) }
    var selectedStyle by remember { mutableStateOf(initialStyle) }

    GlassScaffoldBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                "Configure Custom Remote Widget",
                color = TextMain,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )

            SectionCardPublic("Widget Theme") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WidgetStyle.selectableStyles.forEach { style ->
                        Key3D(
                            label = style.label,
                            modifier = Modifier.weight(1f),
                            base = if (selectedStyle == style) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) { selectedStyle = style }
                    }
                }
            }

            SectionCardPublic("Select Custom IR Remote") {
                if (remotes.isEmpty()) {
                    Text(
                        "No custom IR remotes saved yet. Open Deckora, create or import a custom IR remote first.",
                        color = TextDim,
                        fontSize = 13.sp
                    )
                    Key3D("Open Deckora", Modifier.fillMaxWidth(), base = Accent) {
                        onOpenApp()
                    }
                } else {
                    remotes.forEach { remote ->
                        val selected = remote.id == selectedRemoteId
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PanelElevated, RoundedCornerShape(18.dp))
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) Accent else BorderSubtle,
                                    shape = RoundedCornerShape(18.dp)
                                )
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(remote.name, color = TextMain, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                "${remote.applianceType} · ${remote.buttons.size} buttons",
                                color = TextDim,
                                fontSize = 12.sp
                            )
                            Key3D(
                                label = if (selected) "Selected" else "Choose",
                                modifier = Modifier.fillMaxWidth(),
                                base = if (selected) Accent else KeyBase,
                                faceHeight = 48.dp,
                                fontSize = 13.sp
                            ) { selectedRemoteId = remote.id }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    val chosen = remotes.firstOrNull { it.id == selectedRemoteId } ?: remotes.first()
                    Key3D("Save widget", Modifier.fillMaxWidth(), base = Accent) {
                        onSave(chosen, selectedStyle)
                    }
                }
            }
        }
    }
}
