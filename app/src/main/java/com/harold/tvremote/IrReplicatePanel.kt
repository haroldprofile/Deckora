package com.harold.tvremote

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.UUID

private enum class IrInputMode(val label: String) {
    RAW("Raw"),
    PRONTO("Pronto Hex"),
    STANDARD("Standard")
}

@Composable
fun IrReplicateDialog(
    vm: RemoteViewModel,
    onDismiss: () -> Unit,
    initialRemote: CustomIrRemote? = null
) {
    val rotate180 = LocalRotateUi180.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var remoteId by remember(initialRemote) { mutableStateOf(initialRemote?.id ?: UUID.randomUUID().toString()) }
    var remoteName by remember(initialRemote) { mutableStateOf(initialRemote?.name ?: "") }
    var applianceType by remember(initialRemote) { mutableStateOf(initialRemote?.applianceType ?: "Custom") }
    var columns by remember(initialRemote) { mutableStateOf(initialRemote?.columns?.coerceIn(1, 4) ?: 3) }
    val buttons = remember(initialRemote) {
        mutableStateListOf<CustomIrButton>().apply {
            addAll(initialRemote?.buttons.orEmpty())
        }
    }

    var editingButtonId by remember { mutableStateOf<String?>(null) }
    var btnLabel by remember { mutableStateOf("") }
    var btnRole by remember { mutableStateOf(CustomIrButtonRole.CUSTOM) }
    var inputMode by remember { mutableStateOf(IrInputMode.RAW) }
    var freqText by remember { mutableStateOf("38000") }
    var patternText by remember { mutableStateOf("") }
    var prontoText by remember { mutableStateOf("") }
    var stdEncoding by remember { mutableStateOf(IrEncoding.NEC) }
    var stdAddressText by remember { mutableStateOf("0x00") }
    var stdCommandText by remember { mutableStateOf("0x08") }

    var feedback by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var importJsonText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var qrSharePayload by remember { mutableStateOf<String?>(null) }
    var qrShareTitle by remember { mutableStateOf("") }

    LaunchedEffect(vm.lastCapturedSignal) {
        val captured = vm.lastCapturedSignal ?: return@LaunchedEffect
        inputMode = IrInputMode.RAW
        freqText = captured.frequencyHz.toString()
        patternText = captured.pattern.joinToString(", ")
        feedback = "Captured signal loaded into the button editor."
        vm.consumeCapturedSignal()
    }

    fun parseIntToken(raw: String): Int? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        return if (t.startsWith("0x", ignoreCase = true)) {
            t.substring(2).toIntOrNull(16)
        } else {
            t.toIntOrNull()
        }
    }

    fun resolveCurrentSignal(): Result<IrSignal> = when (inputMode) {
        IrInputMode.RAW -> runCatching {
            val freq = freqText.trim().toIntOrNull()
                ?: throw IllegalArgumentException("Enter a carrier frequency in Hz (20000..60000).")
            val pattern = IrSignalParser.parseMicrosecondPattern(patternText).getOrThrow()
            IrProtocol.encode(IrFrameSpec.Raw(freq, pattern))
        }
        IrInputMode.PRONTO -> IrSignalParser.parseProntoHex(prontoText)
        IrInputMode.STANDARD -> runCatching {
            val addr = parseIntToken(stdAddressText)
                ?: throw IllegalArgumentException("Enter a valid address (decimal or 0x hex).")
            val cmd = parseIntToken(stdCommandText)
                ?: throw IllegalArgumentException("Enter a valid command (decimal or 0x hex).")
            IrSignalParser.fromStandardProtocol(stdEncoding, addr, cmd)
        }
    }

    fun loadButtonForEdit(button: CustomIrButton) {
        editingButtonId = button.id
        btnLabel = button.label
        btnRole = button.role
        inputMode = IrInputMode.RAW
        freqText = button.frequencyHz.toString()
        patternText = button.pattern.joinToString(", ")
        feedback = "Editing '${button.label}'."
    }

    fun buildWorkingRemote(): CustomIrRemote = CustomIrRemote(
        id = remoteId,
        name = remoteName.trim().ifEmpty { "Replicated Remote" },
        applianceType = applianceType.trim().ifEmpty { "Custom" },
        columns = columns.coerceIn(1, 4),
        buttons = buttons.toList()
    )

    fun applyImportedRemote(imported: CustomIrRemote) {
        remoteId = imported.id
        remoteName = imported.name
        applianceType = imported.applianceType
        columns = imported.columns.coerceIn(1, 4)
        buttons.clear()
        buttons.addAll(imported.buttons)
    }

    fun isFlipperIrContent(rawText: String, fileHint: String? = null): Boolean {
        if (rawText.contains("Filetype:", ignoreCase = true) &&
            rawText.contains("IR signals file", ignoreCase = true)
        ) {
            return true
        }
        return fileHint?.trim()?.endsWith(".ir", ignoreCase = true) == true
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
                val res = vm.importCustomIrRemotes(content)
                res.onSuccess { imported ->
                    applyImportedRemote(imported.first())
                    feedback = "Imported ${imported.size} custom IR remote(s)."
                }.onFailure { err ->
                    feedback = err.message ?: "Could not import JSON file."
                }
            }
        } catch (e: Exception) {
            feedback = "Could not read file: ${e.message}"
        }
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
                                .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(16.dp))
                                .padding(12.dp)
                        ) {
                            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                                val cell = size.minDimension / qrMatrix.size
                                for (y in 0 until qrMatrix.size) {
                                    for (x in 0 until qrMatrix.size) {
                                        if (qrMatrix.get(x, y)) {
                                            drawRect(
                                                color = androidx.compose.ui.graphics.Color.Black,
                                                topLeft = androidx.compose.ui.geometry.Offset(x * cell, y * cell),
                                                size = androidx.compose.ui.geometry.Size(cell + 0.5f, cell + 0.5f)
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
                .border(1.dp, BorderSubtle, RoundedCornerShape(24.dp)),
            containerColor = PanelElevated,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Import IR (.json or .ir)", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = importJsonText,
                        onValueChange = {
                            importJsonText = it
                            importError = null
                        },
                        label = { Text("Paste exported JSON or Flipper .ir text") },
                        minLines = 5,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!importError.isNullOrEmpty()) {
                        Text(importError!!, color = DangerText, fontSize = 12.sp)
                    }
                    Key3D("Open .json / .ir file", Modifier.fillMaxWidth(), faceHeight = 40.dp, fontSize = 13.sp) {
                        importError = null
                        importFileLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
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
                        val res = vm.importCustomIrRemotes(importJsonText)
                        res.onSuccess { imported ->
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

    AlertDialog(
        onDismissRequest = {
            if (vm.captureBusy) vm.cancelIrCapture()
            onDismiss()
        },
        modifier = Modifier
            .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
            .border(1.dp, GlassBorder, RoundedCornerShape(24.dp)),
        containerColor = PanelElevated,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                if (initialRemote == null) "Build / Replicate IR remote" else "Edit custom IR remote",
                color = TextMain,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = remoteName,
                    onValueChange = { remoteName = it },
                    label = { Text("Remote name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = applianceType,
                    onValueChange = { applianceType = it },
                    label = { Text("Appliance type (TV, Fan, AC, etc.)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Grid columns", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..4).forEach { col ->
                        Key3D(
                            label = "$col",
                            modifier = Modifier.weight(1f),
                            base = if (columns == col) Accent else KeyBase,
                            faceHeight = 36.dp,
                            fontSize = 13.sp
                        ) { columns = col }
                    }
                }

                // Live IR capture capability & button
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PanelElevated, RoundedCornerShape(14.dp))
                        .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Live IR signal capture", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        vm.irLearningCapabilityMessage,
                        color = if (vm.irLearningSupported) Good else Warn,
                        fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Key3D(
                            label = if (vm.captureBusy) "Listening..." else "Capture IR signal",
                            modifier = Modifier.weight(1f),
                            base = if (vm.irLearningSupported) Accent else KeyBase,
                            faceHeight = 40.dp,
                            fontSize = 13.sp
                        ) {
                            if (!vm.captureBusy) vm.captureIrSignal()
                        }
                        if (vm.captureBusy) {
                            Key3D(
                                label = "Cancel",
                                modifier = Modifier.width(90.dp),
                                base = Danger,
                                faceHeight = 40.dp,
                                fontSize = 13.sp
                            ) { vm.cancelIrCapture() }
                        }
                    }
                    if (vm.captureStatus.isNotEmpty()) {
                        Text(vm.captureStatus, color = TextDim, fontSize = 12.sp)
                    }
                }

                // Button builder
                Text("Button editor", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = btnLabel,
                    onValueChange = { btnLabel = it },
                    label = { Text("Button label (e.g. Power, Vol +)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Role", color = TextDim, fontSize = 12.sp)
                CustomIrButtonRole.values().toList().chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { role ->
                            Key3D(
                                label = role.label,
                                modifier = Modifier.weight(1f),
                                base = if (btnRole == role) Accent else KeyBase,
                                faceHeight = 34.dp,
                                fontSize = 11.sp
                            ) { btnRole = role }
                        }
                        repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IrInputMode.values().forEach { mode ->
                        Key3D(
                            label = mode.label,
                            modifier = Modifier.weight(1f),
                            base = if (inputMode == mode) Accent else KeyBase,
                            faceHeight = 36.dp,
                            fontSize = 12.sp
                        ) { inputMode = mode }
                    }
                }

                when (inputMode) {
                    IrInputMode.RAW -> {
                        OutlinedTextField(
                            value = freqText,
                            onValueChange = { freqText = it },
                            label = { Text("Carrier frequency (Hz)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = patternText,
                            onValueChange = { patternText = it },
                            label = { Text("Microsecond pattern (e.g. 9000, 4500, 560, ...)") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    IrInputMode.PRONTO -> {
                        OutlinedTextField(
                            value = prontoText,
                            onValueChange = { prontoText = it },
                            label = { Text("Pronto Hex (0000 ...)") },
                            minLines = 3,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    IrInputMode.STANDARD -> {
                        val encodings = listOf(
                            IrEncoding.NEC,
                            IrEncoding.NEC_EXT,
                            IrEncoding.NEC_EXT16,
                            IrEncoding.NEC42,
                            IrEncoding.NEC42_EXT,
                            IrEncoding.SAMSUNG32,
                            IrEncoding.SONY_SIRC_12,
                            IrEncoding.RC5,
                            IrEncoding.RC5X,
                            IrEncoding.RC6,
                            IrEncoding.KASEIKYO,
                            IrEncoding.PIONEER,
                            IrEncoding.RCA_56,
                            IrEncoding.RCA_38
                        )
                        encodings.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { enc ->
                                    val encLabel = when (enc) {
                                        IrEncoding.NEC -> "NEC"
                                        IrEncoding.NEC_EXT -> "NEC Ext"
                                        IrEncoding.NEC_EXT16 -> "NEC 16"
                                        IrEncoding.NEC42 -> "NEC42"
                                        IrEncoding.NEC42_EXT -> "NEC42e"
                                        IrEncoding.SAMSUNG32 -> "Samsung"
                                        IrEncoding.SONY_SIRC_12 -> "Sony 12"
                                        IrEncoding.RC5 -> "RC5"
                                        IrEncoding.RC5X -> "RC5X"
                                        IrEncoding.RC6 -> "RC6"
                                        IrEncoding.KASEIKYO -> "Kaseikyo"
                                        IrEncoding.PIONEER -> "Pioneer"
                                        IrEncoding.RCA_56 -> "RCA 56k"
                                        IrEncoding.RCA_38 -> "RCA 38k"
                                        else -> enc.name
                                    }
                                    Key3D(
                                        label = encLabel,
                                        modifier = Modifier.weight(1f),
                                        base = if (stdEncoding == enc) Accent else KeyBase,
                                        faceHeight = 34.dp,
                                        fontSize = 11.sp
                                    ) { stdEncoding = enc }
                                }
                                repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = stdAddressText,
                                onValueChange = { stdAddressText = it },
                                label = { Text("Address") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = stdCommandText,
                                onValueChange = { stdCommandText = it },
                                label = { Text("Command") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Key3D("Generate raw pattern", Modifier.fillMaxWidth(), faceHeight = 36.dp, fontSize = 12.sp) {
                            resolveCurrentSignal().onSuccess { sig ->
                                freqText = sig.frequencyHz.toString()
                                patternText = sig.pattern.joinToString(", ")
                                inputMode = IrInputMode.RAW
                                feedback = "Generated ${sig.pattern.size} pulses (${sig.frequencyHz} Hz)."
                            }.onFailure { err ->
                                feedback = err.message ?: "Invalid protocol parameters."
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Key3D("Test IR", Modifier.weight(1f), faceHeight = 40.dp, fontSize = 13.sp) {
                        resolveCurrentSignal().onSuccess { sig ->
                            vm.sendCustomIrSignal(sig)
                            feedback = vm.notice.ifEmpty { "Transmitted ${sig.frequencyHz} Hz test signal." }
                        }.onFailure { err ->
                            feedback = err.message ?: "Invalid IR signal."
                        }
                    }
                    Key3D(
                        label = if (editingButtonId == null) "Add button" else "Update button",
                        modifier = Modifier.weight(1f),
                        base = Accent,
                        faceHeight = 40.dp,
                        fontSize = 13.sp
                    ) {
                        val cleanLabel = btnLabel.trim()
                        if (cleanLabel.isEmpty()) {
                            feedback = "Enter a button label."
                            return@Key3D
                        }
                        resolveCurrentSignal().onSuccess { sig ->
                            val newBtn = CustomIrButton(
                                id = editingButtonId ?: UUID.randomUUID().toString(),
                                label = cleanLabel,
                                frequencyHz = sig.frequencyHz,
                                pattern = sig.pattern,
                                role = btnRole
                            )
                            val existingIdx = buttons.indexOfFirst { it.id == newBtn.id }
                            if (existingIdx >= 0) buttons[existingIdx] = newBtn else buttons.add(newBtn)
                            editingButtonId = null
                            btnLabel = ""
                            feedback = "Saved button '${newBtn.label}'."
                        }.onFailure { err ->
                            feedback = err.message ?: "Invalid IR signal."
                        }
                    }
                }

                if (buttons.isNotEmpty()) {
                    Text("Configured buttons (${buttons.size})", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    buttons.toList().forEach { btn ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PanelElevated, RoundedCornerShape(12.dp))
                                .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(btn.label, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${btn.role.label} · ${btn.frequencyHz} Hz · ${btn.pattern.size} pulses",
                                    color = TextDim,
                                    fontSize = 11.sp
                                )
                            }
                            Key3D("Edit", Modifier.width(64.dp), faceHeight = 32.dp, fontSize = 11.sp) {
                                loadButtonForEdit(btn)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Key3D("Del", Modifier.width(56.dp), base = Danger, faceHeight = 32.dp, fontSize = 11.sp) {
                                buttons.removeAll { it.id == btn.id }
                            }
                        }
                    }
                }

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

                if (feedback.isNotEmpty()) {
                    Text(feedback, color = Warn, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cleanName = remoteName.trim()
                if (cleanName.isEmpty()) {
                    feedback = "Enter a remote name before saving."
                    return@TextButton
                }
                if (buttons.isEmpty()) {
                    feedback = "Add at least one button before saving."
                    return@TextButton
                }
                vm.saveCustomIrRemote(buildWorkingRemote())
                onDismiss()
            }) {
                Text("Save remote", color = AccentText, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (vm.captureBusy) vm.cancelIrCapture()
                onDismiss()
            }) {
                Text("Close", color = TextDim)
            }
        }
    )
}
