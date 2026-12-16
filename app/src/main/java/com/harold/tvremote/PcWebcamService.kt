package com.harold.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface

/** Shared Compose-observable state for the PC Webcam and Wi-Fi Speaker Foreground Service. */
object PcToolsState {
    var webcamRunning by mutableStateOf(false)
        internal set
    var speakerRunning by mutableStateOf(false)
        internal set
    var inputReceiverRunning by mutableStateOf(false)
        internal set
    var inputReceiverPin by mutableStateOf("")
    var inputReceiverPort by mutableStateOf(WifiInputConfig.DEFAULT_PORT)
        internal set
    var frontCamera by mutableStateOf(false)
    var hd720p by mutableStateOf(true)
    var torchOn by mutableStateOf(false)
    var localIp by mutableStateOf("")
        internal set
    var viewerCount by mutableStateOf(0)
        internal set
    var audioPackets by mutableStateOf(0L)
        internal set
    var statusMessage by mutableStateOf("")
        internal set

    fun webcamUrl(port: Int = MjpegHttpServer.DEFAULT_PORT): String =
        "http://${localIp.ifBlank { "<phone-ip>" }}:$port"

    fun videoStreamUrl(port: Int = MjpegHttpServer.DEFAULT_PORT): String =
        "${webcamUrl(port)}/video"

    fun refreshLocalIp(): String {
        val ip = detectLocalIpv4()
        localIp = ip
        return ip
    }

    fun detectLocalIpv4(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            interfaces
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
                .orEmpty()
        } catch (_: Exception) {
            ""
        }
    }
}

/**
 * Foreground Service keeping the Camera2 MJPEG PC Webcam and/or Wi-Fi Speaker
 * streaming cleanly in the background and while the phone screen is locked.
 */
class PcWebcamService : Service() {

    companion object {
        const val CHANNEL_ID = "tvremote_pc_tools"
        const val NOTIFICATION_ID = 4102
        const val ACTION_START_WEBCAM = "com.harold.tvremote.START_WEBCAM"
        const val ACTION_STOP_WEBCAM = "com.harold.tvremote.STOP_WEBCAM"
        const val ACTION_START_SPEAKER = "com.harold.tvremote.START_SPEAKER"
        const val ACTION_STOP_SPEAKER = "com.harold.tvremote.STOP_SPEAKER"
        const val ACTION_START_INPUT_RECEIVER = "com.harold.tvremote.START_INPUT_RECEIVER"
        const val ACTION_STOP_INPUT_RECEIVER = "com.harold.tvremote.STOP_INPUT_RECEIVER"
        const val ACTION_STOP_ALL = "com.harold.tvremote.STOP_PC_TOOLS"
        const val ACTION_UPDATE_CAMERA = "com.harold.tvremote.UPDATE_CAMERA"
        const val EXTRA_INPUT_PIN = "extra_input_pin"

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, PcWebcamService::class.java).setAction(action)
            val isStart = action == ACTION_START_WEBCAM ||
                action == ACTION_START_SPEAKER ||
                action == ACTION_START_INPUT_RECEIVER
            if (isStart && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startInputReceiver(context: Context, pin: String = "") {
            val intent = Intent(context, PcWebcamService::class.java)
                .setAction(ACTION_START_INPUT_RECEIVER)
                .putExtra(EXTRA_INPUT_PIN, pin)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopInputReceiver(context: Context) {
            sendAction(context, ACTION_STOP_INPUT_RECEIVER)
        }

        /** Converts YUV_420_888 planes into tightly packed NV21 bytes respecting strides. */
        internal fun yuv420ToNv21(image: Image): ByteArray {
            val width = image.width
            val height = image.height
            val nv21 = ByteArray(width * height * 3 / 2)

            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]

            val yBuf = yPlane.buffer
            val yRowStride = yPlane.rowStride
            var pos = 0
            for (row in 0 until height) {
                yBuf.position(row * yRowStride)
                yBuf.get(nv21, pos, width)
                pos += width
            }

            val vBuf = vPlane.buffer
            val uBuf = uPlane.buffer
            val vRowStride = vPlane.rowStride
            val uRowStride = uPlane.rowStride
            val vPixelStride = vPlane.pixelStride
            val uPixelStride = uPlane.pixelStride

            val chromaHeight = height / 2
            val chromaWidth = width / 2
            for (row in 0 until chromaHeight) {
                val vRowStart = row * vRowStride
                val uRowStart = row * uRowStride
                for (col in 0 until chromaWidth) {
                    nv21[pos++] = vBuf.get(vRowStart + col * vPixelStride)
                    nv21[pos++] = uBuf.get(uRowStart + col * uPixelStride)
                }
            }
            return nv21
        }
    }

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var mjpegServer: MjpegHttpServer? = null
    private var audioReceiver: WifiAudioReceiver? = null
    private var inputReceiver: AndroidInputReceiver? = null
    private var discoveryResponder: PcDiscoveryResponder? = null
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var lastFrameMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        PcToolsState.refreshLocalIp()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        PcToolsState.refreshLocalIp()
        when (intent?.action) {
            ACTION_START_WEBCAM -> startWebcam()
            ACTION_STOP_WEBCAM -> stopWebcam()
            ACTION_UPDATE_CAMERA -> if (PcToolsState.webcamRunning) {
                closeCameraOnly()
                openCamera()
            }
            ACTION_START_SPEAKER -> startSpeaker()
            ACTION_STOP_SPEAKER -> stopSpeaker()
            ACTION_START_INPUT_RECEIVER -> {
                val pin = intent.getStringExtra(EXTRA_INPUT_PIN) ?: AppStore(this).androidInputReceiverPin
                PcToolsState.inputReceiverPin = pin
                startInputReceiverInternal()
            }
            ACTION_STOP_INPUT_RECEIVER -> stopInputReceiverInternal()
            ACTION_STOP_ALL -> {
                stopWebcam()
                stopSpeaker()
                stopInputReceiverInternal()
            }
        }
        if (!PcToolsState.webcamRunning && !PcToolsState.speakerRunning && !PcToolsState.inputReceiverRunning) {
            stopDiscovery()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        ensureDiscoveryRunning()
        promoteForeground()
        return START_STICKY
    }

    override fun onDestroy() {
        stopWebcam()
        stopSpeaker()
        stopInputReceiverInternal()
        stopDiscovery()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun ensureDiscoveryRunning() {
        if (discoveryResponder?.isRunning == true) return
        val responder = PcDiscoveryResponder {
            PcDiscoveryResponder.buildReplyJson(
                deviceName = Build.MODEL ?: "Android Phone",
                webcamPort = MjpegHttpServer.DEFAULT_PORT,
                audioPort = WifiAudioConfig.DEFAULT_PORT,
                webcamRunning = PcToolsState.webcamRunning,
                speakerRunning = PcToolsState.speakerRunning,
                inputPort = PcToolsState.inputReceiverPort,
                inputRunning = PcToolsState.inputReceiverRunning,
                role = "phone",
                platform = "android"
            )
        }
        if (responder.start()) {
            discoveryResponder = responder
        }
    }

    private fun stopDiscovery() {
        discoveryResponder?.stop()
        discoveryResponder = null
    }

    private fun buildHubStatusJson(): String =
        "{\"viewers\":${PcToolsState.viewerCount}," +
            "\"front\":${PcToolsState.frontCamera}," +
            "\"hd720p\":${PcToolsState.hd720p}," +
            "\"torch\":${PcToolsState.torchOn}," +
            "\"speakerRunning\":${PcToolsState.speakerRunning}}"

    private fun handleHubCommand(action: String): String {
        var needsCameraRestart = false
        when (action) {
            "flip" -> {
                PcToolsState.frontCamera = !PcToolsState.frontCamera
                if (PcToolsState.frontCamera) PcToolsState.torchOn = false
                needsCameraRestart = true
            }
            "res" -> {
                PcToolsState.hd720p = !PcToolsState.hd720p
                needsCameraRestart = true
            }
            "torch" -> {
                if (!PcToolsState.frontCamera) {
                    PcToolsState.torchOn = !PcToolsState.torchOn
                    needsCameraRestart = true
                }
            }
        }
        if (needsCameraRestart && PcToolsState.webcamRunning) {
            cameraHandler?.post {
                closeCameraOnly()
                openCamera()
            }
        }
        return buildHubStatusJson()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TvRemote:PcTools").apply {
                acquire(4 * 60 * 60 * 1000L) // 4h safety cap
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun promoteForeground() {
        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var t = 0
            if (PcToolsState.webcamRunning && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            if (PcToolsState.speakerRunning) {
                t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            if (PcToolsState.inputReceiverRunning) {
                t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            t
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        } catch (e: Exception) {
            PcToolsState.statusMessage = "Foreground service error: ${e.message}"
        }
    }

    private fun ensureHttpHubRunning(): Boolean {
        if (mjpegServer?.isRunning == true) return true
        val server = MjpegHttpServer(
            port = MjpegHttpServer.DEFAULT_PORT,
            onViewersChanged = { PcToolsState.viewerCount = it },
            onError = { PcToolsState.statusMessage = it },
            onStatusJson = { buildHubStatusJson() },
            onCommand = { handleHubCommand(it) }
        )
        if (!server.start()) return false
        mjpegServer = server
        return true
    }

    private fun stopHttpHubIfUnused() {
        if (!PcToolsState.webcamRunning && !PcToolsState.speakerRunning) {
            mjpegServer?.stop()
            mjpegServer = null
            PcToolsState.viewerCount = 0
        }
    }

    private fun startWebcam() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            PcToolsState.statusMessage = "Allow Camera permission first."
            return
        }
        if (PcToolsState.webcamRunning) return
        acquireWakeLock()
        if (!ensureHttpHubRunning()) return
        PcToolsState.webcamRunning = true
        PcToolsState.statusMessage = "Webcam streaming on ${PcToolsState.videoStreamUrl()}"
        promoteForeground()
        openCamera()
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        try {
            val mgr = getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
            val desiredFacing = if (PcToolsState.frontCamera) {
                CameraCharacteristics.LENS_FACING_FRONT
            } else {
                CameraCharacteristics.LENS_FACING_BACK
            }
            val cameraId = mgr.cameraIdList.firstOrNull { id ->
                mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == desiredFacing
            } ?: mgr.cameraIdList.firstOrNull() ?: run {
                PcToolsState.statusMessage = "No camera found on this phone."
                stopWebcam()
                return
            }

            val thread = HandlerThread("pc-webcam-camera").apply { start() }
            val handler = Handler(thread.looper)
            cameraThread = thread
            cameraHandler = handler

            val width = if (PcToolsState.hd720p) 1280 else 640
            val height = if (PcToolsState.hd720p) 720 else 480
            val reader = ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 2)
            reader.setOnImageAvailableListener({ ir ->
                val image = try {
                    ir.acquireLatestImage()
                } catch (_: Exception) {
                    null
                } ?: return@setOnImageAvailableListener
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastFrameMs >= 65L) { // ~15 fps cap keeps CPU/battery cool while locked
                        lastFrameMs = now
                        val nv21 = yuv420ToNv21(image)
                        val out = ByteArrayOutputStream()
                        YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
                            .compressToJpeg(Rect(0, 0, image.width, image.height), 72, out)
                        mjpegServer?.publishFrame(out.toByteArray())
                    }
                } catch (_: Exception) {
                } finally {
                    image.close()
                }
            }, handler)
            imageReader = reader

            mgr.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    createCaptureSession(camera, reader, handler)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    PcToolsState.statusMessage = "Camera error ($error)."
                }
            }, handler)
        } catch (e: Exception) {
            PcToolsState.statusMessage = "Could not open camera: ${e.message}"
            stopWebcam()
        }
    }

    @Suppress("DEPRECATION")
    private fun createCaptureSession(camera: CameraDevice, reader: ImageReader, handler: Handler) {
        try {
            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                if (PcToolsState.torchOn && !PcToolsState.frontCamera) {
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                }
            }
            camera.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        session.setRepeatingRequest(req.build(), null, handler)
                    } catch (e: Exception) {
                        PcToolsState.statusMessage = "Camera stream failed: ${e.message}"
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    PcToolsState.statusMessage = "Could not configure camera stream."
                }
            }, handler)
        } catch (e: Exception) {
            PcToolsState.statusMessage = "Camera session error: ${e.message}"
        }
    }

    private fun closeCameraOnly() {
        try { captureSession?.close() } catch (_: Exception) {}
        captureSession = null
        try { cameraDevice?.close() } catch (_: Exception) {}
        cameraDevice = null
        try { imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { cameraThread?.quitSafely() } catch (_: Exception) {}
        cameraThread = null
        cameraHandler = null
    }

    private fun stopWebcam() {
        closeCameraOnly()
        PcToolsState.webcamRunning = false
        stopHttpHubIfUnused()
    }

    private fun startSpeaker() {
        if (PcToolsState.speakerRunning) return
        acquireWakeLock()
        ensureHttpHubRunning()
        val rx = WifiAudioReceiver(
            port = WifiAudioConfig.DEFAULT_PORT,
            onStats = { packets, active ->
                PcToolsState.audioPackets = packets
                PcToolsState.speakerRunning = active
            },
            onError = { PcToolsState.statusMessage = it }
        )
        if (rx.start()) {
            audioReceiver = rx
            PcToolsState.speakerRunning = true
            PcToolsState.statusMessage = "Wi-Fi Speaker listening on UDP ${WifiAudioConfig.DEFAULT_PORT}"
            promoteForeground()
        }
    }

    private fun stopSpeaker() {
        audioReceiver?.stop()
        audioReceiver = null
        PcToolsState.speakerRunning = false
        stopHttpHubIfUnused()
    }

    private fun startInputReceiverInternal() {
        if (PcToolsState.inputReceiverRunning) {
            promoteForeground()
            return
        }
        acquireWakeLock()
        val rx = AndroidInputReceiver(
            port = WifiInputConfig.DEFAULT_PORT,
            deviceNameProvider = { Build.MODEL ?: "Android Phone" },
            pinProvider = { PcToolsState.inputReceiverPin },
            sinkProvider = { RemoteInputAccessibilityService.instance },
            onNotice = { PcToolsState.statusMessage = it },
            onError = { PcToolsState.statusMessage = it }
        )
        if (rx.start()) {
            inputReceiver = rx
            PcToolsState.inputReceiverPort = rx.actualPort
            PcToolsState.inputReceiverRunning = true
            PcToolsState.statusMessage = if (RemoteInputAccessibilityService.instance != null) {
                "Android Input Receiver listening on TCP ${rx.actualPort}"
            } else {
                "Input Receiver listening on TCP ${rx.actualPort}. Enable 'TV Remote input receiver' in Accessibility settings."
            }
            promoteForeground()
        }
    }

    private fun stopInputReceiverInternal() {
        inputReceiver?.stop()
        inputReceiver = null
        PcToolsState.inputReceiverRunning = false
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PC Webcam & Wi-Fi Speaker",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PcWebcamService::class.java).setAction(ACTION_STOP_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val parts = mutableListOf<String>()
        if (PcToolsState.webcamRunning) parts.add("Webcam ${PcToolsState.webcamUrl()}")
        if (PcToolsState.speakerRunning) parts.add("Speaker UDP:${WifiAudioConfig.DEFAULT_PORT}")
        if (PcToolsState.inputReceiverRunning) parts.add("Input TCP:${PcToolsState.inputReceiverPort}")
        val summary = parts.joinToString(" · ").ifEmpty { "Active" }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("TV Remote PC Tools active")
            .setContentText(summary)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop all", stopIntent)
            .build()
    }
}
