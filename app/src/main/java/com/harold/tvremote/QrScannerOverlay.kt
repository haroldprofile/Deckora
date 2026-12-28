package com.harold.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import android.view.TextureView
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.atomic.AtomicBoolean

private class QrCameraSessionHolder {
    var thread: HandlerThread? = null
    var handler: Handler? = null
    var device: CameraDevice? = null
    var session: CameraCaptureSession? = null
    var reader: ImageReader? = null
    var previewSurface: Surface? = null
    var previewSize: Size = Size(640, 480)
    var hasFlash: Boolean = false
    val mainHandler = Handler(Looper.getMainLooper())
    val delivered = AtomicBoolean(false)
    val released = AtomicBoolean(false)

    fun updateTorch(torchOn: Boolean) {
        val cam = device ?: return
        val sess = session ?: return
        val surf = previewSurface ?: return
        val rdr = reader ?: return
        val h = handler ?: return
        if (!hasFlash) return
        try {
            val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surf)
                addTarget(rdr.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(
                    CaptureRequest.FLASH_MODE,
                    if (torchOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
                )
            }
            sess.setRepeatingRequest(req.build(), null, h)
        } catch (_: Exception) {
        }
    }

    fun release() {
        released.set(true)
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { device?.close() } catch (_: Exception) {}
        device = null
        try { reader?.close() } catch (_: Exception) {}
        reader = null
        try { previewSurface?.release() } catch (_: Exception) {}
        previewSurface = null
        try { thread?.quitSafely() } catch (_: Exception) {}
        thread = null
        handler = null
    }
}

private fun extractTightYPlane(image: Image): ByteArray {
    val w = image.width
    val h = image.height
    val yPlane = image.planes[0]
    val buf = yPlane.buffer
    val rowStride = yPlane.rowStride
    val pixelStride = yPlane.pixelStride
    val out = ByteArray(w * h)
    if (pixelStride == 1 && rowStride == w) {
        buf.rewind()
        buf.get(out, 0, w * h)
        return out
    }
    var pos = 0
    for (row in 0 until h) {
        val rowStart = row * rowStride
        if (pixelStride == 1) {
            buf.position(rowStart)
            buf.get(out, pos, w)
            pos += w
        } else {
            for (col in 0 until w) {
                out[pos++] = buf.get(rowStart + col * pixelStride)
            }
        }
    }
    return out
}

private fun rotateY90Cw(src: ByteArray, w: Int, h: Int): ByteArray {
    val dst = ByteArray(src.size)
    for (y in 0 until h) {
        val rowOffset = y * w
        val newCol = h - 1 - y
        for (x in 0 until w) {
            dst[x * h + newCol] = src[rowOffset + x]
        }
    }
    return dst
}

private fun decodeQrFromYuv(
    reader: QRCodeReader,
    yBytes: ByteArray,
    width: Int,
    height: Int,
    tryRotated: Boolean
): String? {
    val hints = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8"
    )
    fun attempt(data: ByteArray, w: Int, h: Int): String? {
        return try {
            val source = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            reader.decode(bitmap, hints).text
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }
    attempt(yBytes, width, height)?.let { return it }
    if (tryRotated) {
        val rotated = rotateY90Cw(yBytes, width, height)
        attempt(rotated, height, width)?.let { return it }
    }
    return null
}

private fun chooseScannerSize(choices: Array<Size>?): Size {
    if (choices == null || choices.isEmpty()) return Size(640, 480)
    val preferred = choices
        .filter { it.width in 480..1280 && it.height in 360..960 }
        .minByOrNull { kotlin.math.abs(it.width * it.height - 960 * 720) }
    return preferred ?: choices.minByOrNull { kotlin.math.abs(it.width - 640) } ?: Size(640, 480)
}

private fun cameraAccessErrorMessage(e: CameraAccessException): String = when (e.reason) {
    CameraAccessException.CAMERA_IN_USE,
    CameraAccessException.MAX_CAMERAS_IN_USE ->
        "Camera is currently in use (stop PC Webcam or paste the pairing URI below)."
    CameraAccessException.CAMERA_DISABLED ->
        "Camera is disabled by device policy. Paste the pairing URI below."
    else ->
        "Camera unavailable right now. Paste the pairing URI below."
}

private fun cameraDeviceErrorMessage(error: Int): String = when (error) {
    CameraDevice.StateCallback.ERROR_CAMERA_IN_USE,
    CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE ->
        "Camera is currently in use (stop PC Webcam or paste the pairing URI below)."
    CameraDevice.StateCallback.ERROR_CAMERA_DISABLED ->
        "Camera is disabled by device policy. Paste the pairing URI below."
    else ->
        "Camera error ($error). You can still paste the pairing URI below."
}

@SuppressLint("MissingPermission")
private fun startCameraScanner(
    context: Context,
    surfaceTexture: SurfaceTexture,
    holder: QrCameraSessionHolder,
    torchOn: Boolean,
    onStatus: (String) -> Unit,
    onFlashSupport: (Boolean) -> Unit,
    onQrDecoded: (String) -> Unit
) {
    holder.release()
    holder.released.set(false)
    val mgr = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    if (mgr == null) {
        onStatus("Camera service is unavailable. Paste the pairing URI below.")
        return
    }
    try {
        val ids = mgr.cameraIdList
        if (ids.isEmpty()) {
            onStatus("No camera detected on this device. Paste the pairing URI below.")
            return
        }
        val cameraId = ids.firstOrNull { id ->
            mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.first()

        val chars = mgr.getCameraCharacteristics(cameraId)
        val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        holder.hasFlash = hasFlash
        onFlashSupport(hasFlash)

        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val chosenSize = chooseScannerSize(map?.getOutputSizes(ImageFormat.YUV_420_888))
        holder.previewSize = chosenSize
        surfaceTexture.setDefaultBufferSize(chosenSize.width, chosenSize.height)

        val previewSurface = Surface(surfaceTexture)
        holder.previewSurface = previewSurface

        val thread = HandlerThread("qr-scanner-camera").apply { start() }
        val handler = Handler(thread.looper)
        holder.thread = thread
        holder.handler = handler

        val qrReader = QRCodeReader()
        var lastAnalyzeMs = 0L
        var frameCounter = 0

        val imageReader = ImageReader.newInstance(
            chosenSize.width,
            chosenSize.height,
            ImageFormat.YUV_420_888,
            2
        )
        imageReader.setOnImageAvailableListener({ ir ->
            val img = try {
                ir.acquireLatestImage()
            } catch (_: Exception) {
                null
            } ?: return@setOnImageAvailableListener
            try {
                if (holder.delivered.get()) return@setOnImageAvailableListener
                val now = SystemClock.elapsedRealtime()
                if (now - lastAnalyzeMs < 140L) return@setOnImageAvailableListener
                lastAnalyzeMs = now
                frameCounter++
                val yBytes = extractTightYPlane(img)
                val decoded = decodeQrFromYuv(
                    reader = qrReader,
                    yBytes = yBytes,
                    width = img.width,
                    height = img.height,
                    tryRotated = (frameCounter % 2 == 0)
                )
                if (!decoded.isNullOrBlank()) {
                    holder.mainHandler.post { onQrDecoded(decoded) }
                }
            } catch (_: Exception) {
            } finally {
                img.close()
            }
        }, handler)
        holder.reader = imageReader

        onStatus("Starting camera...")
        mgr.openCamera(cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (holder.released.get()) {
                    try { camera.close() } catch (_: Exception) {}
                    return
                }
                holder.device = camera
                try {
                    val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(previewSurface)
                        addTarget(imageReader.surface)
                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                        if (hasFlash && torchOn) {
                            set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                        }
                    }
                    @Suppress("DEPRECATION")
                    camera.createCaptureSession(
                        listOf(previewSurface, imageReader.surface),
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                if (holder.released.get()) {
                                    try { session.close() } catch (_: Exception) {}
                                    return
                                }
                                holder.session = session
                                try {
                                    session.setRepeatingRequest(req.build(), null, handler)
                                    holder.mainHandler.post {
                                        onStatus("Point camera at the PC QR code")
                                    }
                                } catch (e: CameraAccessException) {
                                    holder.mainHandler.post { onStatus(cameraAccessErrorMessage(e)) }
                                } catch (_: Exception) {
                                    holder.mainHandler.post {
                                        onStatus("Camera stream interrupted. Paste the pairing URI below.")
                                    }
                                }
                            }

                            override fun onConfigureFailed(session: CameraCaptureSession) {
                                holder.mainHandler.post {
                                    onStatus("Could not configure camera preview. Paste the pairing URI below.")
                                }
                            }
                        },
                        handler
                    )
                } catch (e: CameraAccessException) {
                    holder.mainHandler.post { onStatus(cameraAccessErrorMessage(e)) }
                } catch (_: Exception) {
                    holder.mainHandler.post { onStatus("Camera session error. Paste the pairing URI below.") }
                }
            }

            override fun onDisconnected(camera: CameraDevice) {
                camera.close()
                if (holder.device === camera) holder.device = null
            }

            override fun onError(camera: CameraDevice, error: Int) {
                camera.close()
                if (holder.device === camera) holder.device = null
                holder.mainHandler.post { onStatus(cameraDeviceErrorMessage(error)) }
            }
        }, handler)
    } catch (e: CameraAccessException) {
        onStatus(cameraAccessErrorMessage(e))
    } catch (_: SecurityException) {
        onStatus("Camera permission denied. Allow Camera or paste the pairing URI below.")
    } catch (_: Exception) {
        onStatus("Camera unavailable. Paste the pairing URI below.")
    }
}

/**
 * Glassmorphic Camera2 + ZXing QR Scanner overlay with torch toggle and an always-usable
 * manual `tvremote://pair?...` URI input fallback.
 */
@Composable
fun QrScannerOverlay(
    onParsed: (PcPairingQrPayload) -> Unit,
    onDismiss: () -> Unit,
    onCustomIrQr: ((String) -> Unit)? = null
) {
    val ctx = LocalContext.current
    val rotate180 = LocalRotateUi180.current
    val palette = LocalTvPalette.current

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permRequestedOnce by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var cameraStatus by remember {
        mutableStateOf(
            if (PcToolsState.webcamRunning) {
                "PC Webcam is active — camera may be busy. You can still paste the pairing URI below."
            } else {
                "Initializing camera..."
            }
        )
    }
    var isErrorStatus by remember { mutableStateOf(false) }
    var manualUri by remember { mutableStateOf("") }
    var manualError by remember { mutableStateOf("") }
    var availableTexture by remember { mutableStateOf<SurfaceTexture?>(null) }

    val holder = remember { QrCameraSessionHolder() }

    fun deliverPayload(payload: PcPairingQrPayload) {
        if (!holder.delivered.compareAndSet(false, true)) return
        holder.release()
        onParsed(payload)
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPerm = granted
        if (!granted) {
            isErrorStatus = true
            cameraStatus = "Camera permission denied. Grant permission or paste the pairing URI below."
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm && !permRequestedOnce) {
            permRequestedOnce = true
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(hasCameraPerm, availableTexture) {
        val st = availableTexture
        if (hasCameraPerm && st != null && !holder.delivered.get()) {
            isErrorStatus = false
            startCameraScanner(
                context = ctx,
                surfaceTexture = st,
                holder = holder,
                torchOn = torchOn,
                onStatus = { msg ->
                    cameraStatus = msg
                    isErrorStatus = msg.contains("denied", ignoreCase = true) ||
                        msg.contains("in use", ignoreCase = true) ||
                        msg.contains("unavailable", ignoreCase = true) ||
                        msg.contains("error", ignoreCase = true) ||
                        msg.contains("disabled", ignoreCase = true) ||
                        msg.contains("No camera", ignoreCase = true)
                },
                onFlashSupport = { hasFlash = it },
                onQrDecoded = { raw ->
                    if (onCustomIrQr != null && CustomIrQrCodec.isQrPayload(raw)) {
                        if (holder.delivered.compareAndSet(false, true)) {
                            holder.release()
                            onCustomIrQr(raw)
                        }
                    } else {
                        val parsed = PcPairingQrCodec.parse(raw)
                        if (parsed != null) {
                            deliverPayload(parsed)
                        } else {
                            isErrorStatus = true
                            cameraStatus = "Scanned QR is not a valid Deckora pairing or remote code."
                        }
                    }
                }
            )
        }
    }

    LaunchedEffect(torchOn) {
        holder.updateTorch(torchOn)
    }

    DisposableEffect(Unit) {
        onDispose {
            holder.release()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
                .background(palette.bgTop)
                .statusBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Scan PC Pairing QR",
                            color = palette.textMain,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Zero-account setup via tvremote://pair",
                            color = palette.textDim,
                            fontSize = 12.sp
                        )
                    }
                    if (hasCameraPerm && hasFlash) {
                        Key3D(
                            label = if (torchOn) "Torch ON" else "Torch",
                            modifier = Modifier.width(88.dp),
                            base = if (torchOn) Warn else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 12.sp
                        ) {
                            torchOn = !torchOn
                        }
                    }
                    Key3D(
                        label = "Close",
                        modifier = Modifier.width(84.dp),
                        base = KeyBase,
                        faceHeight = 48.dp,
                        fontSize = 12.sp
                    ) {
                        onDismiss()
                    }
                }

                // Camera Preview Card
                Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, elevated = true) {
                    val previewShape = RoundedCornerShape(16.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(250.dp)
                            .clip(previewShape)
                            .background(Color(0xFF0F172A), previewShape)
                            .border(1.dp, palette.borderSubtle, previewShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (hasCameraPerm) {
                            AndroidView(
                                factory = { viewCtx ->
                                    TextureView(viewCtx).apply {
                                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                            override fun onSurfaceTextureAvailable(
                                                surface: SurfaceTexture,
                                                width: Int,
                                                height: Int
                                            ) {
                                                availableTexture = surface
                                            }

                                            override fun onSurfaceTextureSizeChanged(
                                                surface: SurfaceTexture,
                                                width: Int,
                                                height: Int
                                            ) {}

                                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                                availableTexture = null
                                                holder.release()
                                                return true
                                            }

                                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                            // Reticle overlay
                            Box(
                                modifier = Modifier
                                    .size(168.dp)
                                    .border(2.dp, palette.accent, RoundedCornerShape(18.dp))
                            )
                        } else {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Camera permission is needed to scan the QR code.",
                                    color = Color(0xFFF1F5F9),
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center
                                )
                                Key3D(
                                    label = "Grant Camera Permission",
                                    modifier = Modifier.width(210.dp),
                                    base = Accent,
                                    faceHeight = 48.dp,
                                    fontSize = 12.sp
                                ) {
                                    permLauncher.launch(Manifest.permission.CAMERA)
                                }
                            }
                        }
                    }

                    Text(
                        text = cameraStatus,
                        color = if (isErrorStatus) palette.warn else palette.textDim,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Always-usable manual URI paste & Connect card
                Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                    Text(
                        text = "Manual Pairing URI",
                        color = palette.textMain,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Paste the tvremote://pair?... URI shown by your PC companion if camera is unavailable.",
                        color = palette.textDim,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = manualUri,
                        onValueChange = {
                            manualUri = it
                            if (manualError.isNotEmpty()) manualError = ""
                        },
                        label = { Text("tvremote://pair?v=1&h=...&p=...&t=...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (manualError.isNotEmpty()) {
                        Text(
                            text = manualError,
                            color = palette.dangerText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Key3D(
                            label = "Paste",
                            modifier = Modifier.weight(1f),
                            base = KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            try {
                                val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val text = cb?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty().trim()
                                if (text.isNotEmpty()) {
                                    manualUri = text
                                    manualError = ""
                                } else {
                                    manualError = "Clipboard is empty."
                                }
                            } catch (_: Exception) {
                                manualError = "Could not read clipboard."
                            }
                        }
                        Key3D(
                            label = "Connect",
                            modifier = Modifier.weight(1f),
                            base = Accent,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            val parsed = PcPairingQrCodec.parse(manualUri)
                            if (parsed != null) {
                                manualError = ""
                                deliverPayload(parsed)
                            } else {
                                manualError = "Invalid pairing URI. Expected tvremote://pair?v=1&h=...&p=...&t=..."
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}
