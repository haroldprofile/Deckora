package com.harold.tvremote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun FileTransferPanel(vm: RemoteViewModel) {
    val ctx = LocalContext.current
    val snapshot = vm.transportSnapshot
    val available = vm.availableTransports
    val btDevices = BluetoothAudioSupport.inspect(ctx).bondedDevices

    LaunchedEffect(Unit) {
        vm.ensureFileReceiverAndHubRunning()
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            vm.setSelectedTransferFiles(uris)
        }
    }

    val selectedSummary = when {
        vm.selectedTransferFiles.isEmpty() -> ""
        vm.selectedTransferFiles.size == 1 -> {
            val f = vm.selectedTransferFiles.first()
            "${f.name} (${formatTransferBytes(f.sizeBytes)})"
        }
        else -> {
            val total = vm.selectedTransferFiles.sumOf { it.sizeBytes }
            "${vm.selectedTransferFiles.size} files (${formatTransferBytes(total)})"
        }
    }

    val detailText = vm.fileTransferDetail.ifBlank {
        if (available.isEmpty()) {
            FileTransferTransportSelector.describeUnavailableReason(snapshot)
        } else {
            "Fastest available: ${available.first().label}. Select files and a target device or use Web Hub."
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        FileTransferPanelContent(
            selectedTransport = vm.preferredFileTransport,
            availableTransports = available,
            transferInProgress = vm.fileTransferInProgress,
            transferProgress = vm.fileTransferProgress,
            transferDetail = detailText,
            selectedFileName = selectedSummary,
            onSelectTransport = { vm.selectPreferredFileTransport(it) },
            onPickFile = { filePickerLauncher.launch(arrayOf("*/*")) },
            onSendFile = {
                vm.sendSelectedFiles(
                    onBluetoothOppFallback = { oppIntent ->
                        try {
                            ctx.startActivity(oppIntent)
                        } catch (_: Exception) {
                        }
                    }
                )
            },
            onCancelTransfer = { vm.cancelFileTransfer() },
            speedLabel = vm.fileTransferSpeedLabel,
            fallbackNotice = vm.fileTransferFallbackNotice,
            activeTransportLabel = vm.fileTransferActiveTransport?.label ?: available.firstOrNull()?.label ?: "Web Hub"
        )

        // Target Host / Bluetooth / P2P Configuration
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Text(
                text = "Target Device & Receiver",
                color = TextMain,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (PcToolsState.fileReceiverRunning) {
                    "Receiver active on port ${PcToolsState.fileReceiverPort} (TCP & Bluetooth RFCOMM)."
                } else {
                    "Starting local file receiver..."
                },
                color = if (PcToolsState.fileReceiverRunning) Good else TextDim,
                fontSize = 12.sp
            )

            OutlinedTextField(
                value = vm.fileTransferTargetHost,
                onValueChange = { vm.updateFileTransferTargetHost(it) },
                label = { Text("Target phone / peer IP (LAN, Hotspot, or Wi-Fi Direct)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )

            if (vm.wifiDirectState.groupOwnerIp.isNotBlank()) {
                Key3D(
                    label = "Use Wi-Fi Direct IP (${vm.wifiDirectState.groupOwnerIp})",
                    modifier = Modifier.fillMaxWidth(),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    vm.updateFileTransferTargetHost(vm.wifiDirectState.groupOwnerIp)
                }
            }

            if (vm.wifiInputDiscoveredPeers.isNotEmpty()) {
                Text("Discovered LAN Peers", color = TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    vm.wifiInputDiscoveredPeers.forEach { peer ->
                        val active = vm.fileTransferTargetHost == peer.ip
                        Key3D(
                            label = "${peer.name} (${peer.ip})",
                            modifier = Modifier.width(160.dp),
                            base = if (active) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 11.sp
                        ) {
                            vm.updateFileTransferTargetHost(peer.ip)
                        }
                    }
                }
            }

            if (btDevices.isNotEmpty()) {
                Text("Bluetooth Fallback Device", color = TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    btDevices.take(4).forEach { dev ->
                        val active = vm.fileTransferTargetBtAddress.equals(dev.address, ignoreCase = true)
                        val shape = RoundedCornerShape(12.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(shape)
                                .background(if (active) PrimaryContainer else PanelElevated, shape)
                                .border(1.dp, if (active) Accent else BorderSubtle, shape)
                                .clickable { vm.updateFileTransferTargetBtAddress(dev.address) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                dev.name,
                                color = if (active) OnPrimaryContainer else TextMain,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                dev.address,
                                color = if (active) OnPrimaryContainer else TextDim,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }

        // Zero-Install Web Hub /files Bridge for PC / Laptop / Any Browser
        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Text(
                text = "Web Hub Browser Transfer (/files)",
                color = TextMain,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Send to or receive from any PC/laptop/phone browser with zero desktop app required:",
                color = TextDim,
                fontSize = 12.sp
            )
            val urlShape = RoundedCornerShape(14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PanelElevated, urlShape)
                    .border(1.dp, BorderSubtle, urlShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = vm.webHubFilesUrl,
                    color = AccentText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    maxLines = 1
                )
                Key3D(
                    label = "Copy Link",
                    modifier = Modifier.width(96.dp),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    try {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Web Hub Files", vm.webHubFilesUrl))
                        Toast.makeText(ctx, "Copied ${vm.webHubFilesUrl}", Toast.LENGTH_SHORT).show()
                    } catch (_: Exception) {
                    }
                }
            }
            if (!vm.webHubFilesUrl.contains("<phone-ip>")) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    QrCodeBox(content = vm.webHubFilesUrl, modifier = Modifier.size(144.dp))
                }
            }
            if (vm.selectedTransferFiles.isNotEmpty()) {
                Key3D(
                    label = "Clear Staged Files (${vm.selectedTransferFiles.size})",
                    modifier = Modifier.fillMaxWidth(),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    vm.clearSelectedTransferFiles()
                }
            }
            if (vm.stagedSharedFiles.isNotEmpty()) {
                var selectedIds by remember(vm.stagedSharedFiles) { mutableStateOf(emptySet<String>()) }
                val allSelected = selectedIds.size == vm.stagedSharedFiles.size && vm.stagedSharedFiles.isNotEmpty()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .clickable {
                                selectedIds = if (allSelected) emptySet() else vm.stagedSharedFiles.map { it.id }.toSet()
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = allSelected,
                            onCheckedChange = { checked ->
                                selectedIds = if (checked) vm.stagedSharedFiles.map { it.id }.toSet() else emptySet()
                            }
                        )
                        Text(
                            text = "Select All (${selectedIds.size}/${vm.stagedSharedFiles.size})",
                            color = TextMain,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Key3D(
                        label = "Share Selected",
                        modifier = Modifier.width(126.dp),
                        base = if (selectedIds.isNotEmpty()) Accent else KeyBase,
                        faceHeight = 42.dp,
                        fontSize = 11.sp
                    ) {
                        val chosen = vm.stagedSharedFiles.filter { it.id in selectedIds && it.file.isFile }
                        if (chosen.isNotEmpty()) {
                            try {
                                val uris = ArrayList<Uri>(chosen.map { f ->
                                    FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f.file)
                                })
                                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                    type = "*/*"
                                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(intent, "Share ${chosen.size} files"))
                            } catch (e: Exception) {
                                Toast.makeText(ctx, "Could not share files: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                vm.stagedSharedFiles.take(12).forEach { file ->
                    val checked = file.id in selectedIds
                    val rowShape = RoundedCornerShape(12.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(if (checked) PrimaryContainer else PanelElevated, rowShape)
                            .border(1.dp, if (checked) Accent else BorderSubtle, rowShape)
                            .clickable {
                                selectedIds = if (checked) selectedIds - file.id else selectedIds + file.id
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                selectedIds = if (isChecked) selectedIds + file.id else selectedIds - file.id
                            }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.fileName,
                                color = if (checked) OnPrimaryContainer else TextMain,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = formatTransferBytes(file.sizeBytes),
                                color = if (checked) OnPrimaryContainer else TextDim,
                                fontSize = 11.sp
                            )
                        }
                        Badge3D(
                            text = if (file.isReceived) "RECEIVED" else "STAGED",
                            tone = if (file.isReceived) Good else Accent
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FileTransferPanelContent(
    selectedTransport: FileTransportType?,
    availableTransports: List<FileTransportType>,
    transferInProgress: Boolean,
    transferProgress: Float?,
    transferDetail: String,
    selectedFileName: String,
    onSelectTransport: (FileTransportType?) -> Unit,
    onPickFile: () -> Unit,
    onSendFile: () -> Unit,
    onCancelTransfer: () -> Unit,
    speedLabel: String = "",
    fallbackNotice: String = "",
    activeTransportLabel: String = availableTransports.firstOrNull()?.label ?: "Auto"
) {
    val palette = LocalTvPalette.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(DeckoraTestTags.FILE_TRANSFER_PANEL),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DeckoraTransferProgressCard(
            title = selectedFileName.ifBlank { "Transferring file" },
            transportLabel = activeTransportLabel,
            progress = transferProgress,
            detail = transferDetail,
            active = transferInProgress,
            speedLabel = speedLabel,
            fallbackNotice = fallbackNotice,
            onCancel = onCancelTransfer
        )

        Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp, elevated = true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Fast File Send",
                        color = palette.textMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Priority: LAN > Hotspot > Wi-Fi Direct > Bluetooth",
                        color = palette.textDim,
                        fontSize = 12.sp
                    )
                }
                Badge3D(
                    text = availableTransports.firstOrNull()?.label ?: "WEB HUB",
                    tone = if (availableTransports.isNotEmpty()) palette.good else palette.warn
                )
            }

            // Transport selector strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val autoSelected = selectedTransport == null
                Key3D(
                    label = "Auto (Fastest)",
                    modifier = Modifier.width(122.dp),
                    base = if (autoSelected) palette.accent else palette.keyBase,
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) {
                    onSelectTransport(null)
                }
                FileTransportType.values().forEach { transport ->
                    val isSelected = selectedTransport == transport
                    val isAvail = transport in availableTransports
                    Key3D(
                        label = if (isAvail) transport.label else "${transport.label} (Off)",
                        modifier = Modifier.width(126.dp),
                        base = when {
                            isSelected -> palette.accent
                            isAvail -> palette.panelElevated
                            else -> palette.keyBase
                        },
                        faceHeight = 48.dp,
                        fontSize = 11.sp
                    ) {
                        onSelectTransport(transport)
                    }
                }
            }

            // File selection box
            val boxShape = RoundedCornerShape(14.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.panelElevated, boxShape)
                    .border(1.dp, palette.borderSubtle, boxShape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = selectedFileName.ifBlank { "No file selected" },
                    color = palette.textMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (transferDetail.isNotBlank()) {
                    Text(
                        text = transferDetail,
                        color = palette.textDim,
                        fontSize = 12.sp
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = "Pick Files",
                    modifier = Modifier.weight(1f),
                    faceHeight = 48.dp,
                    fontSize = 13.sp,
                    onClick = onPickFile
                )
                Key3D(
                    label = if (transferInProgress) "Sending..." else "Send Fast",
                    modifier = Modifier.weight(1f),
                    base = palette.accent,
                    faceHeight = 48.dp,
                    fontSize = 13.sp,
                    enabled = !transferInProgress,
                    onClick = onSendFile
                )
            }
        }
    }
}

private fun formatTransferBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}
