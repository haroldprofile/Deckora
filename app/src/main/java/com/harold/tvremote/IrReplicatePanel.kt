package com.harold.tvremote

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID

private enum class SignalInputTab(val label: String) {
    RAW_US("Raw µs"),
    PRONTO_HEX("Pronto Hex"),
    STANDARD("Standard")
}

/**
 * Backward-compatible entry point that opens the full-screen [IrReplicateScreen] via ViewModel
 * so accidental outside taps can never discard user progress.
 */
@Composable
fun IrReplicateDialog(
    vm: RemoteViewModel,
    onDismiss: () -> Unit,
    initialRemote: CustomIrRemote? = null
) {
    LaunchedEffect(initialRemote) {
        vm.openIrBuilder(initialRemote)
        onDismiss()
    }
}

/**
 * Full-screen Material 3 Expressive Custom IR & Replicate Remote builder with:
 * - Continuous draft auto-save & Back confirmation (Keep draft / Discard / Continue)
 * - Animated Material 3 Expressive IR capture indicator + side-by-side Test IR
 * - Per-button size, shape, color, and 41-icon customization
 * - Direct `.deckora` file share, offline QR share, and `.deckora`/`.json`/Flipper `.ir` import
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun IrReplicateScreen(
    vm: RemoteViewModel,
    initialRemote: CustomIrRemote? = null,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val palette = LocalTvPalette.current
    val rotate180 = LocalRotateUi180.current

    val restoredDraft = remember(initialRemote) {
        if (initialRemote == null) vm.loadCustomIrDraft() else null
    }
    val seedRemote = initialRemote ?: restoredDraft

    var remoteId by remember(seedRemote) { mutableStateOf(seedRemote?.id ?: UUID.randomUUID().toString()) }
    var remoteName by remember(seedRemote) { mutableStateOf(seedRemote?.name ?: "My Custom Remote") }
    var applianceType by remember(seedRemote) { mutableStateOf(seedRemote?.applianceType ?: "Custom") }
    var columns by remember(seedRemote) { mutableStateOf(seedRemote?.columns ?: 3) }
    val buttons = remember(seedRemote) {
        mutableStateListOf<CustomIrButton>().apply {
            if (seedRemote != null) addAll(seedRemote.buttons)
        }
    }

    var editingButtonId by remember { mutableStateOf<String?>(null) }
    var buttonLabel by remember { mutableStateOf("Power") }
    var buttonRole by remember { mutableStateOf(CustomIrButtonRole.POWER) }
    var buttonSize by remember { mutableStateOf(CustomIrButtonSize.MEDIUM) }
    var buttonShape by remember { mutableStateOf(CustomIrButtonShape.ROUNDED) }
    var buttonColor by remember { mutableStateOf(CustomIrButtonColor.NEUTRAL) }
    var buttonIconId by remember { mutableStateOf<String?>("power") }
    var inputTab by remember { mutableStateOf(SignalInputTab.RAW_US) }
    var freqText by remember { mutableStateOf("38000") }
    var patternText by remember { mutableStateOf("9000, 4500, 560, 560, 560, 1690") }
    var prontoText by remember { mutableStateOf("") }
    var selectedEncoding by remember { mutableStateOf(IrEncoding.NEC) }
    var addressHex by remember { mutableStateOf("04") }
    var commandHex by remember { mutableStateOf("08") }
    var feedback by remember {
        mutableStateOf(if (restoredDraft != null) "Restored saved draft (${restoredDraft.buttons.size} buttons)." else "")
    }
    var hasUnsavedChanges by remember { mutableStateOf(restoredDraft != null) }
    var showLeaveDialog by remember { mutableStateOf(false) }

    var showImportDialog by remember { mutableStateOf(false) }
    var importJsonText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var qrSharePayload by remember { mutableStateOf<String?>(null) }
    var qrShareTitle by remember { mutableStateOf("") }

    fun buildWorkingRemote(): CustomIrRemote = CustomIrRemote(
        id = remoteId,
        name = remoteName.trim().ifEmpty { "My Custom Remote" },
        applianceType = applianceType.trim().ifEmpty { "Custom" },
        columns = columns.coerceIn(1, 4),
        buttons = buttons.toList()
    )

    // Auto-save draft continuously whenever user edits remote metadata or buttons
    LaunchedEffect(remoteName, applianceType, columns, buttons.size, buttons.toList()) {
        if (initialRemote == null && (buttons.isNotEmpty() || remoteName != "My Custom Remote")) {
            vm.saveCustomIrDraft(buildWorkingRemote())
        }
    }

    LaunchedEffect(vm.lastCapturedSignal) {
        val captured = vm.lastCapturedSignal ?: return@LaunchedEffect
        inputTab = SignalInputTab.RAW_US
        freqText = captured.frequencyHz.toString()
        patternText = captured.pattern.joinToString(", ")
        feedback = "Captured ${captured.pattern.size} pulses (${captured.frequencyHz} Hz). Tap Test IR to verify!"
        hasUnsavedChanges = true
        vm.consumeCapturedSignal()
    }

    fun requestBack() {
        if (hasUnsavedChanges) {
            showLeaveDialog = true
        } else {
            onClose()
        }
    }

    BackHandler { requestBack() }

    fun buildCurrentSignal(): Result<IrSignal> = runCatching {
        when (inputTab) {
            SignalInputTab.RAW_US -> {
                val freq = freqText.trim().toIntOrNull()
                    ?: throw IllegalArgumentException("Enter a valid carrier frequency in Hz (20000..60000).")
                val pattern = IrSignalParser.parseMicrosecondPattern(patternText).getOrThrow()
                IrProtocol.encode(IrFrameSpec.Raw(freq, pattern))
            }
            SignalInputTab.PRONTO_HEX -> IrSignalParser.parseProntoHex(prontoText).getOrThrow()
            SignalInputTab.STANDARD -> {
                val addr = addressHex.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
                    ?: throw IllegalArgumentException("Enter a valid hex address (e.g. 04 or 0707).")
                val cmd = commandHex.trim().removePrefix("0x").removePrefix("0X").toIntOrNull(16)
                    ?: throw IllegalArgumentException("Enter a valid hex command (e.g. 08 or 02).")
                IrSignalParser.fromStandardProtocol(selectedEncoding, addr, cmd)
            }
        }
    }

    fun loadButtonForEdit(btn: CustomIrButton) {
        editingButtonId = btn.id
        buttonLabel = btn.label
        buttonRole = btn.role
        buttonSize = btn.size
        buttonShape = btn.shape
        buttonColor = btn.colorRole
        buttonIconId = btn.iconId
        inputTab = SignalInputTab.RAW_US
        freqText = btn.frequencyHz.toString()
        patternText = btn.pattern.joinToString(", ")
        feedback = "Editing button '${btn.label}'."
    }

    fun applyImportedRemote(imported: CustomIrRemote) {
        remoteId = imported.id
        remoteName = imported.name
        applianceType = imported.applianceType
        columns = imported.columns.coerceIn(1, 4)
        buttons.clear()
        buttons.addAll(imported.buttons)
        editingButtonId = null
        hasUnsavedChanges = true
    }

    fun isFlipperIrContent(content: String, fileName: String? = null): Boolean {
        val trimmed = content.trimStart()
        if (fileName?.endsWith(".ir", ignoreCase = true) == true) return true
        return trimmed.startsWith("Filetype: IR signals file", ignoreCase = true) ||
            (trimmed.contains("name:", ignoreCase = true) && trimmed.contains("type:", ignoreCase = true) && !trimmed.startsWith("{"))
    }

    fun deriveRemoteNameFromUri(uriString: String?): String {
        val rawName = uriString?.substringAfterLast('/')?.substringAfterLast(':') ?: return "Flipper IR Remote"
        val base = rawName.substringBeforeLast('.').replace('_', ' ').trim()
        return base.ifEmpty { "Flipper IR Remote" }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            if (content.isNullOrBlank()) {
                feedback = "Selected file is empty."
            } else if (isFlipperIrContent(content, uri.lastPathSegment)) {
                val suggestedName = remoteName.trim().ifEmpty { deriveRemoteNameFromUri(uri.lastPathSegment) }
                FlipperIrParser.toCustomIrRemote(
                    name = suggestedName,
                    rawText = content,
                    applianceType = applianceType,
                    columns = columns
                ).onSuccess { importedRemote ->
                    vm.saveCustomIrRemote(importedRemote)
                    applyImportedRemote(importedRemote)
                    feedback = "Imported ${importedRemote.buttons.size} Flipper .ir buttons."
                }.onFailure { err ->
                    feedback = err.message ?: "Could not import Flipper .ir file."
                }
            } else {
                vm.importCustomIrRemotes(content).onSuccess { imported ->
                    applyImportedRemote(imported.first())
                    feedback = "Imported ${imported.size} custom IR remote(s)."
                }.onFailure { err ->
                    feedback = err.message ?: "Could not import JSON/.deckora file."
                }
            }
        } catch (e: Exception) {
            feedback = "Could not read file: ${e.message}"
        }
    }

    // Leave confirmation dialog (Keep draft / Discard / Continue)
    if (showLeaveDialog) {
        AlertDialog(
            onDismissRequest = { showLeaveDialog = false },
            modifier = Modifier.border(1.dp, BorderSubtle, RoundedCornerShape(28.dp)),
            containerColor = PanelElevated,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Leave Custom Remote Builder?", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Your work is auto-saved as a draft. You can keep the draft to continue later, or discard it.",
                    color = TextDim,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Key3D("Keep draft", Modifier.width(114.dp), base = Accent, faceHeight = 48.dp, fontSize = 13.sp) {
                    vm.saveCustomIrDraft(buildWorkingRemote())
                    showLeaveDialog = false
                    onClose()
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        vm.saveCustomIrDraft(null)
                        showLeaveDialog = false
                        onClose()
                    }) {
                        Text("Discard", color = DangerText, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { showLeaveDialog = false }) {
                        Text("Stay", color = TextDim)
                    }
                }
            }
        )
    }

    if (qrSharePayload != null) {
        val qrMatrix = remember(qrSharePayload) {
            QrCode.encodeMatrix(qrSharePayload!!, maxVersion = 20)
        }
        AlertDialog(
            onDismissRequest = { qrSharePayload = null },
            modifier = Modifier
                .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
                .border(1.dp, BorderSubtle, RoundedCornerShape(28.dp)),
            containerColor = PanelElevated,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Share via QR (Offline)", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Scan with Deckora's QR Scanner on another phone to import \"$qrShareTitle\".",
                        color = TextDim,
                        fontSize = 12.sp
                    )
                    if (qrMatrix != null) {
                        Box(
                            modifier = Modifier
                                .size(220.dp)
                                .background(Color.White, RoundedCornerShape(16.dp))
                                .padding(12.dp)
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val cell = size.minDimension / qrMatrix.size
                                for (y in 0 until qrMatrix.size) {
                                    for (x in 0 until qrMatrix.size) {
                                        if (qrMatrix.get(x, y)) {
                                            drawRect(
                                                color = Color.Black,
                                                topLeft = Offset(x * cell, y * cell),
                                                size = Size(cell + 0.5f, cell + 0.5f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { qrSharePayload = null }) {
                    Text("Done", color = AccentText, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = {
                importError = null
                showImportDialog = false
            },
            modifier = Modifier
                .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
                .border(1.dp, BorderSubtle, RoundedCornerShape(28.dp)),
            containerColor = PanelElevated,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Import IR (.deckora, .json, .ir)", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = importJsonText,
                        onValueChange = {
                            importJsonText = it
                            importError = null
                        },
                        label = { Text("Paste exported JSON or Flipper .ir text") },
                        minLines = 4,
                        maxLines = 7,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!importError.isNullOrEmpty()) {
                        Text(importError!!, color = DangerText, fontSize = 12.sp)
                    }
                    Key3D("Open .deckora / .json / .ir file", Modifier.fillMaxWidth(), faceHeight = 48.dp, fontSize = 13.sp) {
                        importError = null
                        importFileLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/*", "*/*"))
                        showImportDialog = false
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (isFlipperIrContent(importJsonText)) {
                        val suggestedName = remoteName.trim().ifEmpty { "Flipper IR Remote" }
                        FlipperIrParser.toCustomIrRemote(
                            name = suggestedName,
                            rawText = importJsonText,
                            applianceType = applianceType,
                            columns = columns
                        ).onSuccess { importedRemote ->
                            vm.saveCustomIrRemote(importedRemote)
                            applyImportedRemote(importedRemote)
                            importError = null
                            feedback = "Imported ${importedRemote.buttons.size} Flipper .ir buttons."
                            showImportDialog = false
                        }.onFailure { err ->
                            importError = err.message ?: "Invalid Flipper .ir content."
                        }
                    } else {
                        vm.importCustomIrRemotes(importJsonText).onSuccess { imported ->
                            applyImportedRemote(imported.first())
                            importError = null
                            feedback = "Imported ${imported.size} custom IR remote(s)."
                            showImportDialog = false
                        }.onFailure { err ->
                            importError = err.message ?: "Invalid custom IR JSON."
                        }
                    }
                }) {
                    Text("Import", color = AccentText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    importError = null
                    showImportDialog = false
                }) {
                    Text("Cancel", color = TextDim)
                }
            }
        )
    }

    // Full-screen builder layout (no modal dismissal on outside tap!)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgTop)
            .statusBarsPadding()
    ) {
        // Sticky top action bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Key3D("← Back", Modifier.width(92.dp), faceHeight = 48.dp, fontSize = 13.sp) {
                requestBack()
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (initialRemote == null) "Custom IR Builder" else "Edit Custom IR",
                    color = TextMain,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Draft auto-saved · ${buttons.size} buttons",
                    color = TextDim,
                    fontSize = 11.sp
                )
            }
            Key3D("Save", Modifier.width(84.dp), base = Accent, faceHeight = 48.dp, fontSize = 13.sp) {
                val cleanName = remoteName.trim()
                if (cleanName.isEmpty()) {
                    feedback = "Enter a remote name before saving."
                } else if (buttons.isEmpty()) {
                    feedback = "Add at least one button before saving."
                } else {
                    vm.saveCustomIrRemote(buildWorkingRemote())
                    vm.saveCustomIrDraft(null)
                    hasUnsavedChanges = false
                    onClose()
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (feedback.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PanelElevated, RoundedCornerShape(14.dp))
                        .border(1.dp, Accent, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(feedback, color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            // Remote metadata card
            Card3D(cornerRadius = 24.dp) {
                OutlinedTextField(
                    value = remoteName,
                    onValueChange = {
                        remoteName = it
                        hasUnsavedChanges = true
                    },
                    label = { Text("Remote name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = applianceType,
                        onValueChange = {
                            applianceType = it
                            hasUnsavedChanges = true
                        },
                        label = { Text("Appliance") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f)
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Columns", color = TextDim, fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(2, 3, 4).forEach { col ->
                                Key3D(
                                    label = "$col",
                                    modifier = Modifier.weight(1f),
                                    base = if (columns == col) Accent else KeyBase,
                                    faceHeight = 48.dp,
                                    fontSize = 12.sp
                                ) {
                                    columns = col
                                    hasUnsavedChanges = true
                                }
                            }
                        }
                    }
                }
            }

            // Live IR Capture + Side-by-Side Test IR card
            Card3D(cornerRadius = 24.dp, elevated = true) {
                Text("Live IR Capture & Instant Test", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(vm.irLearningCapabilityMessage, color = TextDim, fontSize = 12.sp)

                if (vm.captureBusy) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.primaryContainer, RoundedCornerShape(16.dp))
                            .border(1.dp, palette.accent, RoundedCornerShape(16.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ContainedLoadingIndicator(modifier = Modifier.size(36.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Listening for IR signal...",
                                color = palette.onPrimaryContainer,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Aim your physical remote at the IR receiver and press a button.",
                                color = palette.onPrimaryContainer.copy(alpha = 0.85f),
                                fontSize = 11.sp
                            )
                        }
                        Key3D("Stop", Modifier.width(68.dp), base = Danger, faceHeight = 48.dp, fontSize = 12.sp) {
                            vm.cancelIrCapture()
                        }
                    }
                }

                // Capture IR and Test IR placed right beside each other
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Key3D(
                        label = if (vm.captureBusy) "Listening..." else "Capture IR",
                        modifier = Modifier.weight(1f),
                        base = Accent,
                        faceHeight = 48.dp,
                        fontSize = 13.sp
                    ) {
                        if (!vm.captureBusy) vm.captureIrSignal()
                    }
                    Key3D(
                        label = "Test IR",
                        modifier = Modifier.weight(1f),
                        base = SecondaryAccent,
                        faceHeight = 48.dp,
                        fontSize = 13.sp
                    ) {
                        buildCurrentSignal().onSuccess { sig ->
                            vm.sendCustomIrSignal(sig)
                            feedback = "Blasted ${sig.frequencyHz} Hz (${sig.pattern.size} pulses)."
                        }.onFailure { err ->
                            feedback = err.message ?: "Invalid IR signal."
                        }
                    }
                }
                if (vm.captureStatus.isNotEmpty() && !vm.captureBusy) {
                    Text(vm.captureStatus, color = TextDim, fontSize = 12.sp)
                }
            }

            // Button Editor + Style Customization card
            Card3D(cornerRadius = 24.dp) {
                Text(
                    text = if (editingButtonId == null) "Button Editor & Design" else "Editing Button",
                    color = TextMain,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                OutlinedTextField(
                    value = buttonLabel,
                    onValueChange = { buttonLabel = it },
                    label = { Text("Button label (used for TalkBack when icon is set)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Size picker
                Text("Size", color = TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CustomIrButtonSize.values().forEach { sz ->
                        Key3D(
                            label = sz.label,
                            modifier = Modifier.weight(1f),
                            base = if (buttonSize == sz) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 12.sp
                        ) { buttonSize = sz }
                    }
                }

                // Shape picker
                Text("Shape", color = TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CustomIrButtonShape.values().forEach { sh ->
                        Key3D(
                            label = sh.label,
                            modifier = Modifier.weight(1f),
                            base = if (buttonShape == sh) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 11.sp
                        ) { buttonShape = sh }
                    }
                }

                // Color picker
                Text("Color", color = TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CustomIrButtonColor.values().forEach { c ->
                        val previewBase = when (c) {
                            CustomIrButtonColor.NEUTRAL -> KeyBase
                            CustomIrButtonColor.ACCENT -> Accent
                            CustomIrButtonColor.SECONDARY -> SecondaryAccent
                            CustomIrButtonColor.DANGER -> Danger
                        }
                        Key3D(
                            label = if (buttonColor == c) "✓ ${c.label}" else c.label,
                            modifier = Modifier.weight(1f),
                            base = previewBase,
                            faceHeight = 48.dp,
                            fontSize = 11.sp
                        ) { buttonColor = c }
                    }
                }

                // Icon picker (41 built-in icons + Text-only option)
                Text("Icon (hides text label when selected)", color = TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val noneSelected = buttonIconId == null
                    Box(
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (noneSelected) palette.primaryContainer else KeyBase, RoundedCornerShape(14.dp))
                            .border(1.dp, if (noneSelected) Accent else BorderSubtle, RoundedCornerShape(14.dp))
                            .clickable(role = Role.Button) { buttonIconId = null }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Text",
                            color = if (noneSelected) palette.onPrimaryContainer else TextMain,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    CustomIrButtonIcons.all.forEach { entry ->
                        val selected = buttonIconId == entry.id
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) palette.primaryContainer else KeyBase, RoundedCornerShape(14.dp))
                                .border(1.dp, if (selected) Accent else BorderSubtle, RoundedCornerShape(14.dp))
                                .semantics { contentDescription = entry.label }
                                .clickable(role = Role.Button) { buttonIconId = entry.id },
                            contentAlignment = Alignment.Center
                        ) {
                            CustomIrVectorIcon(
                                iconId = entry.id,
                                tint = if (selected) palette.onPrimaryContainer else TextMain,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                // Signal source tabs
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SignalInputTab.values().forEach { tabItem ->
                        Key3D(
                            label = tabItem.label,
                            modifier = Modifier.weight(1f),
                            base = if (inputTab == tabItem) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 11.sp
                        ) { inputTab = tabItem }
                    }
                }

                when (inputTab) {
                    SignalInputTab.RAW_US -> {
                        OutlinedTextField(
                            value = freqText,
                            onValueChange = { freqText = it.filter(Char::isDigit) },
                            label = { Text("Carrier frequency (Hz)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = patternText,
                            onValueChange = { patternText = it },
                            label = { Text("Raw µs timings (comma/space separated)") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    SignalInputTab.PRONTO_HEX -> {
                        OutlinedTextField(
                            value = prontoText,
                            onValueChange = { prontoText = it },
                            label = { Text("Pronto Hex (starts with 0000 ...)") },
                            minLines = 3,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    SignalInputTab.STANDARD -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(IrEncoding.NEC, IrEncoding.SAMSUNG32, IrEncoding.SONY_SIRC_12, IrEncoding.RC5).forEach { enc ->
                                Key3D(
                                    label = enc.name.replace("_", " "),
                                    modifier = Modifier.weight(1f),
                                    base = if (selectedEncoding == enc) Accent else KeyBase,
                                    faceHeight = 48.dp,
                                    fontSize = 10.sp
                                ) { selectedEncoding = enc }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = addressHex,
                                onValueChange = { addressHex = it },
                                label = { Text("Address (hex)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = commandHex,
                                onValueChange = { commandHex = it },
                                label = { Text("Command (hex)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Key3D(
                    label = if (editingButtonId == null) "Add button to remote" else "Update button",
                    modifier = Modifier.fillMaxWidth(),
                    base = Accent,
                    faceHeight = 50.dp,
                    fontSize = 14.sp
                ) {
                    val cleanLabel = buttonLabel.trim()
                    if (cleanLabel.isEmpty()) {
                        feedback = "Button label cannot be empty."
                        return@Key3D
                    }
                    buildCurrentSignal().onSuccess { sig ->
                        val newBtn = CustomIrButton(
                            id = editingButtonId ?: UUID.randomUUID().toString(),
                            label = cleanLabel,
                            frequencyHz = sig.frequencyHz,
                            pattern = sig.pattern,
                            role = buttonRole,
                            size = buttonSize,
                            shape = buttonShape,
                            iconId = buttonIconId,
                            colorRole = buttonColor
                        )
                        val existingIdx = buttons.indexOfFirst { it.id == newBtn.id }
                        if (existingIdx >= 0) buttons[existingIdx] = newBtn else buttons.add(newBtn)
                        editingButtonId = null
                        hasUnsavedChanges = true
                        feedback = "Saved button '${newBtn.label}' (${sig.pattern.size} pulses)."
                    }.onFailure { err ->
                        feedback = err.message ?: "Could not add button."
                    }
                }
            }

            // Configured buttons list
            if (buttons.isNotEmpty()) {
                Card3D(cornerRadius = 24.dp) {
                    Text("Configured buttons (${buttons.size})", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    buttons.toList().forEach { btn ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PanelElevated, RoundedCornerShape(14.dp))
                                .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (CustomIrButtonIcons.isValid(btn.iconId)) {
                                CustomIrVectorIcon(btn.iconId!!, Accent, Modifier.size(20.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(btn.label, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${btn.size.label} · ${btn.shape.label} · ${btn.frequencyHz} Hz",
                                    color = TextDim,
                                    fontSize = 11.sp
                                )
                            }
                            Key3D("Edit", Modifier.width(64.dp), faceHeight = 48.dp, fontSize = 11.sp) {
                                loadButtonForEdit(btn)
                            }
                            Key3D("Del", Modifier.width(56.dp), base = Danger, faceHeight = 48.dp, fontSize = 11.sp) {
                                buttons.removeAll { it.id == btn.id }
                                hasUnsavedChanges = true
                            }
                        }
                    }
                }
            }

            // Direct Share .deckora, QR Share, and Import row
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key3D("Share .deckora", Modifier.weight(1.2f), base = Accent, faceHeight = 48.dp, fontSize = 12.sp) {
                    val working = buildWorkingRemote()
                    val json = vm.exportCustomIrRemote(working)
                    clipboard.setText(AnnotatedString(json))
                    try {
                        val shareIntent = CustomIrFileShare.createShareIntent(context, working)
                        context.startActivity(Intent.createChooser(shareIntent, "Share ${working.name}.deckora"))
                        feedback = "Sharing ${working.name}.deckora (also copied JSON)."
                    } catch (e: RuntimeException) {
                        feedback = "Could not open share sheet: ${e.message}"
                    }
                }
                Key3D("QR", Modifier.width(64.dp), faceHeight = 48.dp, fontSize = 12.sp) {
                    val working = buildWorkingRemote()
                    val payload = CustomIrQrCodec.encodeToQrPayload(working)
                    if (payload != null) {
                        qrShareTitle = working.name
                        qrSharePayload = payload
                    } else {
                        feedback = "Remote is too large for a single QR code. Use Share .deckora instead."
                    }
                }
                Key3D("Import", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) {
                    importError = null
                    showImportDialog = true
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
