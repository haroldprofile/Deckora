package com.harold.tvremote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ClipboardTransferPanel(vm: RemoteViewModel) {
    val ctx = LocalContext.current
    var pendingSafBytes by remember { mutableStateOf<ByteArray?>(null) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.setPhoneScreenshotFromUri(uri)
        }
    }

    val createScreenshotDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val bytes = pendingSafBytes
        pendingSafBytes = null
        if (uri != null && bytes != null && bytes.isNotEmpty()) {
            vm.writeScreenshotToSafUri(uri, bytes)
        }
    }

    val modeLabel = vm.clipboardTargetMode.label
    val peerStatus = vm.clipboardStatusMessage.ifBlank {
        when (vm.clipboardTargetMode) {
            ClipboardTargetMode.PHONE_TO_PC ->
                if (vm.connectionMode == ConnectionMode.WIFI_INPUT && vm.connected) {
                    "Connected to PC (${vm.wifiInputHost.ifBlank { "Remote" }})."
                } else {
                    "Web Hub bridge ready (${vm.webHubClipboardUrl}) — no desktop build needed."
                }
            ClipboardTargetMode.PHONE_TO_PHONE ->
                if (vm.connectionMode == ConnectionMode.WIFI_INPUT && vm.connected) {
                    "Connected to peer phone (${vm.wifiInputHost.ifBlank { "P2P" }})."
                } else {
                    "Connect to peer phone in Devices or use Web Hub (${vm.webHubClipboardUrl})."
                }
            ClipboardTargetMode.WEB_HUB ->
                "Browser bridge active at ${vm.webHubClipboardUrl}"
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Target mode selector
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp, elevated = true) {
            Text(
                text = "Sync Target",
                color = TextMain,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ClipboardTargetMode.values().forEach { mode ->
                    val active = vm.clipboardTargetMode == mode
                    Key3D(
                        label = mode.label,
                        modifier = Modifier.weight(1f),
                        base = if (active) Accent else KeyBase,
                        faceHeight = 48.dp,
                        fontSize = 11.sp
                    ) {
                        vm.setClipboardTargetMode(mode)
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { vm.updateAutoClipboardSync(!vm.autoClipboardSync) }
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Auto-Sync Clipboard (Text & Images)",
                        color = TextMain,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Automatically sync copied text & screenshots between connected phone and PC.",
                        color = TextDim,
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = vm.autoClipboardSync,
                    onCheckedChange = { vm.updateAutoClipboardSync(it) }
                )
            }
        }

        ClipboardTransferPanelContent(
            modeLabel = modeLabel,
            syncInProgress = vm.clipboardSyncing,
            textDraft = vm.clipboardTextDraft,
            peerStatus = peerStatus,
            hasPhoneScreenshot = vm.phoneScreenshotBytes != null,
            hasLaptopScreenshot = vm.laptopScreenshotBytes != null,
            screenshotMode = vm.screenshotSourceMode,
            onTextChange = { vm.updateClipboardTextDraft(it) },
            onSendText = { vm.sendClipboardTextToTarget() },
            onPullText = { vm.pullClipboardFromTarget() },
            onCaptureScreenshot = { source ->
                when (source.lowercase()) {
                    "phone" -> imagePickerLauncher.launch(arrayOf("image/*"))
                    "laptop" -> vm.pullLaptopScreenshot()
                    else -> {
                        vm.setScreenshotSourceMode("Both")
                        vm.pullLaptopScreenshot()
                    }
                }
            },
            onSaveScreenshot = {
                vm.saveScreenshot(vm.screenshotSourceMode) { bytes, _ ->
                    pendingSafBytes = bytes
                    createScreenshotDocLauncher.launch("Deckora-screenshot-${System.currentTimeMillis()}.png")
                }
            },
            onPasteFromPhone = { vm.pasteFromPhoneClipboard() },
            onCopyToPhone = { vm.copyDraftToPhoneClipboard() },
            onSelectScreenshotMode = { vm.setScreenshotSourceMode(it) },
            onPastePhoneClipboardImage = { vm.pasteFromPhoneClipboard() },
            onTriggerPcSnip = { vm.triggerPcSnip() },
            onCopyScreenshot = { vm.copyScreenshotToPhoneClipboard(vm.screenshotSourceMode) },
            onSendScreenshot = { vm.sendScreenshotToTarget(vm.screenshotSourceMode) },
            phoneBitmap = vm.phoneScreenshotBitmap,
            laptopBitmap = vm.laptopScreenshotBitmap,
            webHubUrl = vm.webHubClipboardUrl,
            onCopyHubUrl = {
                try {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Web Hub Clipboard", vm.webHubClipboardUrl))
                    Toast.makeText(ctx, "Copied ${vm.webHubClipboardUrl}", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                }
            }
        )

        if (vm.clipboardHistory.isNotEmpty()) {
            Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
                Text(
                    text = "Recent Clipboard History",
                    color = TextMain,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.clipboardHistory.take(6).forEach { item ->
                        val shape = RoundedCornerShape(14.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(shape)
                                .background(PanelElevated, shape)
                                .border(1.dp, BorderSubtle, shape)
                                .clickable { vm.updateClipboardTextDraft(item.text) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.text,
                                    color = TextMain,
                                    fontSize = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.source,
                                    color = TextDim,
                                    fontSize = 11.sp
                                )
                            }
                            Badge3D(text = "Use", tone = Accent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ClipboardTransferPanelContent(
    modeLabel: String,
    syncInProgress: Boolean,
    textDraft: String,
    peerStatus: String,
    hasPhoneScreenshot: Boolean,
    hasLaptopScreenshot: Boolean,
    screenshotMode: String,
    onTextChange: (String) -> Unit,
    onSendText: () -> Unit,
    onPullText: () -> Unit,
    onCaptureScreenshot: (String) -> Unit,
    onSaveScreenshot: () -> Unit,
    onPasteFromPhone: (() -> Unit)? = null,
    onCopyToPhone: (() -> Unit)? = null,
    onSelectScreenshotMode: ((String) -> Unit)? = null,
    onPastePhoneClipboardImage: (() -> Unit)? = null,
    onTriggerPcSnip: (() -> Unit)? = null,
    onCopyScreenshot: (() -> Unit)? = null,
    onSendScreenshot: (() -> Unit)? = null,
    phoneBitmap: Bitmap? = null,
    laptopBitmap: Bitmap? = null,
    webHubUrl: String = PcToolsState.clipboardUrl(),
    onCopyHubUrl: (() -> Unit)? = null
) {
    val palette = LocalTvPalette.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(DeckoraTestTags.CLIPBOARD_PANEL),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DeckoraAnimatedProgressBanner(
            title = "Syncing clipboard ($modeLabel)",
            detail = peerStatus.ifBlank { "Exchanging payload with target..." },
            active = syncInProgress
        )

        // ----- Interactive Text Copy & Paste -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp, elevated = true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Interactive Copy & Paste",
                        color = palette.textMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = modeLabel,
                        color = palette.accentText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Badge3D(
                    text = if (syncInProgress) "SYNCING" else "READY",
                    tone = if (syncInProgress) palette.warn else palette.good
                )
            }

            if (peerStatus.isNotBlank()) {
                Text(
                    text = peerStatus,
                    color = palette.textDim,
                    fontSize = 12.sp
                )
            }

            OutlinedTextField(
                value = textDraft,
                onValueChange = onTextChange,
                label = { Text("Shared text clipboard") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = "Paste from Phone",
                    modifier = Modifier.weight(1f),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    onPasteFromPhone?.invoke()
                }
                Key3D(
                    label = "Copy to Phone",
                    modifier = Modifier.weight(1f),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    onCopyToPhone?.invoke()
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = "Send to Target",
                    modifier = Modifier.weight(1f),
                    base = palette.accent,
                    faceHeight = 48.dp,
                    fontSize = 13.sp,
                    onClick = onSendText
                )
                Key3D(
                    label = "Pull from Target",
                    modifier = Modifier.weight(1f),
                    base = palette.secondary,
                    faceHeight = 48.dp,
                    fontSize = 13.sp,
                    onClick = onPullText
                )
            }
        }

        // ----- Screenshot Paste (Phone, Laptop, or Both) -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Screenshot Paste",
                        color = palette.textMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Capture, paste, combine, copy, or save screenshots across Phone & Laptop",
                        color = palette.textDim,
                        fontSize = 12.sp
                    )
                }
            }

            val modes = listOf("Phone", "Laptop", "Both")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                modes.forEach { mode ->
                    val selected = screenshotMode.equals(mode, ignoreCase = true)
                    Key3D(
                        label = mode,
                        modifier = Modifier.weight(1f),
                        base = if (selected) palette.accent else palette.keyBase,
                        faceHeight = 48.dp,
                        fontSize = 12.sp
                    ) {
                        onSelectScreenshotMode?.invoke(mode)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = "Pick Phone Shot",
                    modifier = Modifier.weight(1f),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    onCaptureScreenshot("Phone")
                }
                Key3D(
                    label = "Pull Laptop Shot",
                    modifier = Modifier.weight(1f),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    onCaptureScreenshot("Laptop")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = "From Phone Clip",
                    modifier = Modifier.weight(1f),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    onPastePhoneClipboardImage?.invoke()
                }
                Key3D(
                    label = "Trigger PC Snip (Win+Shift+S)",
                    modifier = Modifier.weight(1.2f),
                    base = palette.secondary,
                    faceHeight = 48.dp,
                    fontSize = 11.sp
                ) {
                    onTriggerPcSnip?.invoke()
                }
            }

            // Previews for Phone, Laptop, or Both
            val showPhone = screenshotMode.equals("Phone", ignoreCase = true) ||
                screenshotMode.equals("Both", ignoreCase = true)
            val showLaptop = screenshotMode.equals("Laptop", ignoreCase = true) ||
                screenshotMode.equals("Both", ignoreCase = true)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (showPhone) {
                    ScreenshotPreviewTile(
                        title = "Phone",
                        available = hasPhoneScreenshot,
                        bitmap = phoneBitmap,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (showLaptop) {
                    ScreenshotPreviewTile(
                        title = "Laptop / PC",
                        available = hasLaptopScreenshot,
                        bitmap = laptopBitmap,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = "Copy",
                    modifier = Modifier.weight(1f),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    onCopyScreenshot?.invoke()
                }
                Key3D(
                    label = "Send",
                    modifier = Modifier.weight(1f),
                    base = palette.accent,
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    onSendScreenshot?.invoke()
                }
                Key3D(
                    label = "Save",
                    modifier = Modifier.weight(1f),
                    base = palette.good,
                    faceHeight = 48.dp,
                    fontSize = 12.sp,
                    onClick = onSaveScreenshot
                )
            }
        }

        // ----- Web Hub /clipboard Zero-Install Bridge -----
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Text(
                text = "Web Hub Clipboard Bridge (No PC App Needed)",
                color = palette.textMain,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Open this URL on any laptop or phone browser and press Ctrl+V to paste text or screenshots straight into Deckora:",
                color = palette.textDim,
                fontSize = 12.sp
            )
            val urlShape = RoundedCornerShape(14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.panelElevated, urlShape)
                    .border(1.dp, palette.borderSubtle, urlShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = webHubUrl,
                    color = palette.accentText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    maxLines = 1
                )
                Key3D(
                    label = "Copy URL",
                    modifier = Modifier.width(96.dp),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    onCopyHubUrl?.invoke()
                }
            }
            if (!webHubUrl.contains("<phone-ip>")) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    QrCodeBox(
                        content = webHubUrl,
                        modifier = Modifier.size(144.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ScreenshotPreviewTile(
    title: String,
    available: Boolean,
    bitmap: Bitmap?,
    modifier: Modifier = Modifier
) {
    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.panelElevated, shape)
            .border(1.dp, if (available) palette.accent else palette.borderSubtle, shape)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                color = palette.textMain,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Badge3D(
                text = if (available) "READY" else "EMPTY",
                tone = if (available) palette.good else palette.textDim
            )
        }
        if (bitmap != null && !bitmap.isRecycled) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "$title screenshot preview",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.panel, RoundedCornerShape(10.dp))
                    .border(1.dp, palette.borderSubtle, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (available) "Image loaded" else "No screenshot yet",
                    color = palette.textDim,
                    fontSize = 11.sp
                )
            }
        }
    }
}
