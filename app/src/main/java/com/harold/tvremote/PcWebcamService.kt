package com.harold.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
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
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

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
    var audioSenderRunning by mutableStateOf(false)
        internal set
    var btSpeakerRunning by mutableStateOf(false)
        internal set
    var audioInputSource by mutableStateOf(AudioInputSource.MEDIA_SYSTEM)
        internal set
    var audioTransport by mutableStateOf(AudioTransport.WIFI)
        internal set
    var audioTargetIp by mutableStateOf("")
        internal set
    var audioTargetBtAddress by mutableStateOf("")
        internal set
    var audioSentPackets by mutableStateOf(0L)
        internal set
    var btSpeakerPackets by mutableStateOf(0L)
        internal set
    var playbackCaptureStatus by mutableStateOf(PlaybackCaptureStatus.READY)
        internal set
    var playbackSilenceWarning by mutableStateOf(false)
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
            val candidates = mutableListOf<Pair<String, String>>()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.orEmpty().lowercase()
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress.orEmpty()
                        if (ip.isNotEmpty()) candidates.add(name to ip)
                    }
                }
            }
            selectBestLanIpv4(candidates)
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Prioritizes local Wi-Fi / hotspot / Wi-Fi Direct / Ethernet interfaces over
     * cellular carrier-grade NAT (rmnet/ccmni/pdp) and VPN (tun/ppp) interfaces.
     */
    internal fun selectBestLanIpv4(candidates: List<Pair<String, String>>): String {
        if (candidates.isEmpty()) return ""
        fun score(name: String): Int = when {
            name.startsWith("wlan") || name.startsWith("swlan") ||
                name.startsWith("ap") || name.startsWith("wifi") -> 0
            name.startsWith("p2p") || name.startsWith("eth") ||
                name.startsWith("rndis") || name.startsWith("usb") -> 1
            name.startsWith("rmnet") || name.startsWith("ccmni") ||
                name.startsWith("pdp") || name.startsWith("wwan") ||
                name.startsWith("tun") || name.startsWith("tap") ||
                name.startsWith("ppp") || name.startsWith("dummy") -> 3
            else -> 2
        }
        return candidates.minByOrNull { score(it.first.lowercase()) }?.second.orEmpty()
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
        const val ACTION_START_PLAYBACK_AUDIO = "com.harold.tvremote.START_PLAYBACK_AUDIO"
        const val ACTION_START_MIC_AUDIO = "com.harold.tvremote.START_MIC_AUDIO"
        const val ACTION_STOP_AUDIO_SENDER = "com.harold.tvremote.STOP_AUDIO_SENDER"
        const val ACTION_START_BT_SPEAKER = "com.harold.tvremote.START_BT_SPEAKER"
        const val ACTION_STOP_BT_SPEAKER = "com.harold.tvremote.STOP_BT_SPEAKER"
        const val ACTION_UPDATE_AUDIO_TARGET = "com.harold.tvremote.UPDATE_AUDIO_TARGET"
        const val ACTION_STOP_ALL = "com.harold.tvremote.STOP_PC_TOOLS"
        const val ACTION_UPDATE_CAMERA = "com.harold.tvremote.UPDATE_CAMERA"
        const val EXTRA_INPUT_PIN = "extra_input_pin"
        const val EXTRA_PROJECTION_RESULT_CODE = "extra_projection_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"
        const val EXTRA_AUDIO_TARGET_IP = "extra_audio_target_ip"
        const val EXTRA_AUDIO_TARGET_PORT = "extra_audio_target_port"
        const val EXTRA_AUDIO_TRANSPORT = "extra_audio_transport"
        const val EXTRA_AUDIO_BT_ADDRESS = "extra_audio_bt_address"

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, PcWebcamService::class.java).setAction(action)
            val isStart = action == ACTION_START_WEBCAM ||
                action == ACTION_START_SPEAKER ||
                action == ACTION_START_INPUT_RECEIVER ||
                action == ACTION_START_PLAYBACK_AUDIO ||
                action == ACTION_START_MIC_AUDIO ||
                action == ACTION_START_BT_SPEAKER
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

        fun startPlaybackAudioSender(
            context: Context,
            resultCode: Int,
            data: Intent,
            targetIp: String,
            targetPort: Int = WifiAudioConfig.DEFAULT_PORT,
            transport: AudioTransport = AudioTransport.WIFI,
            targetBtAddress: String = ""
        ) {
            val intent = Intent(context, PcWebcamService::class.java)
                .setAction(ACTION_START_PLAYBACK_AUDIO)
                .putExtra(EXTRA_PROJECTION_RESULT_CODE, resultCode)
                .putExtra(EXTRA_PROJECTION_DATA, data)
                .putExtra(EXTRA_AUDIO_TARGET_IP, targetIp)
                .putExtra(EXTRA_AUDIO_TARGET_PORT, targetPort)
                .putExtra(EXTRA_AUDIO_TRANSPORT, transport.name)
                .putExtra(EXTRA_AUDIO_BT_ADDRESS, targetBtAddress)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startMicAudioSender(
            context: Context,
            targetIp: String,
            targetPort: Int = WifiAudioConfig.DEFAULT_PORT,
            transport: AudioTransport = AudioTransport.WIFI,
            targetBtAddress: String = ""
        ) {
            val intent = Intent(context, PcWebcamService::class.java)
                .setAction(ACTION_START_MIC_AUDIO)
                .putExtra(EXTRA_AUDIO_TARGET_IP, targetIp)
                .putExtra(EXTRA_AUDIO_TARGET_PORT, targetPort)
                .putExtra(EXTRA_AUDIO_TRANSPORT, transport.name)
                .putExtra(EXTRA_AUDIO_BT_ADDRESS, targetBtAddress)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun updateAudioSenderTarget(
            context: Context,
            targetIp: String,
            targetPort: Int = WifiAudioConfig.DEFAULT_PORT
        ) {
            val intent = Intent(context, PcWebcamService::class.java)
                .setAction(ACTION_UPDATE_AUDIO_TARGET)
                .putExtra(EXTRA_AUDIO_TARGET_IP, targetIp)
                .putExtra(EXTRA_AUDIO_TARGET_PORT, targetPort)
            context.startService(intent)
        }

        fun stopAudioSender(context: Context) {
            sendAction(context, ACTION_STOP_AUDIO_SENDER)
        }

        fun startBtSpeaker(context: Context) {
            sendAction(context, ACTION_START_BT_SPEAKER)
        }

        fun stopBtSpeaker(context: Context) {
            sendAction(context, ACTION_STOP_BT_SPEAKER)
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
    private var btAudioServer: BluetoothAudioServer? = null
    private var micAudioSender: WifiAudioSender? = null
    private var playbackAudioSender: MediaPlaybackAudioSender? = null
    @Volatile
    private var btAudioClient: BluetoothAudioClient? = null
    private var mediaProjection: MediaProjection? = null
    @Volatile
    private var hasActiveMediaProjection = false
    @Volatile
    private var micSenderActive = false
    @Volatile
    private var btAudioConnecting = false
    @Volatile
    private var isForeground = false
    private val audioConnectGen = AtomicInteger(0)
    private val audioSenderGen = AtomicLong(0L)
    private val btSpeakerGen = AtomicLong(0L)
    private var inputReceiver: AndroidInputReceiver? = null
    private var discoveryResponder: PcDiscoveryResponder? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())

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
        val isStartAction = when (intent?.action) {
            ACTION_START_WEBCAM,
            ACTION_START_SPEAKER,
            ACTION_START_INPUT_RECEIVER,
            ACTION_START_PLAYBACK_AUDIO,
            ACTION_START_MIC_AUDIO,
            ACTION_START_BT_SPEAKER -> true
            else -> false
        }
        // Android 8-14 requires startForeground() before any early-return stopSelf() when started via startForegroundService()
        if (isStartAction && !isForeground) {
            promoteForeground(allowFallback = true)
        }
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
            ACTION_START_PLAYBACK_AUDIO -> handleStartPlaybackAudio(intent)
            ACTION_START_MIC_AUDIO -> handleStartMicAudio(intent)
            ACTION_UPDATE_AUDIO_TARGET -> {
                val targetIp = intent.getStringExtra(EXTRA_AUDIO_TARGET_IP).orEmpty()
                val targetPort = intent.getIntExtra(EXTRA_AUDIO_TARGET_PORT, WifiAudioConfig.DEFAULT_PORT)
                if (targetIp.isNotBlank()) {
                    PcToolsState.audioTargetIp = targetIp
                    micAudioSender?.updateTarget(targetIp, targetPort)
                    activeUdpSink?.updateTarget(targetIp, targetPort)
                }
            }
            ACTION_STOP_AUDIO_SENDER -> stopAudioSenderInternal()
            ACTION_START_BT_SPEAKER -> startBtSpeakerInternal()
            ACTION_STOP_BT_SPEAKER -> stopBtSpeakerInternal()
            ACTION_STOP_ALL -> {
                stopWebcam()
                stopSpeaker()
                stopBtSpeakerInternal()
                stopAudioSenderInternal()
                stopInputReceiverInternal()
            }
        }
        if (!hasAnyActiveService()) {
            stopDiscovery()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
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
        stopBtSpeakerInternal()
        stopAudioSenderInternal()
        stopInputReceiverInternal()
        stopDiscovery()
        releaseWakeLock()
        isForeground = false
        super.onDestroy()
    }

    private fun hasAnyActiveService(): Boolean =
        PcToolsState.webcamRunning ||
            PcToolsState.speakerRunning ||
            PcToolsState.inputReceiverRunning ||
            PcToolsState.audioSenderRunning ||
            PcToolsState.btSpeakerRunning ||
            btAudioConnecting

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

    private fun promoteForeground(allowFallback: Boolean = false) {
        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var t = 0
            if (PcToolsState.webcamRunning && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            if (PcToolsState.speakerRunning || PcToolsState.btSpeakerRunning) {
                t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            if (PcToolsState.inputReceiverRunning ||
                ((PcToolsState.audioSenderRunning || btAudioConnecting) && PcToolsState.audioTransport == AudioTransport.BLUETOOTH) ||
                PcToolsState.btSpeakerRunning
            ) {
                t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            if (micSenderActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            if (hasActiveMediaProjection) {
                t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            if (t == 0 && allowFallback) {
                t = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            t
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            isForeground = true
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

    @Volatile
    private var activeUdpSink: UdpAudioSink? = null

    private fun parseTransport(raw: String?): AudioTransport =
        AudioTransport.values().firstOrNull { it.name == raw } ?: AudioTransport.WIFI

    private fun handleStartPlaybackAudio(intent: Intent) {
        val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
        val projectionData = IntentCompat.getParcelableExtra(intent, EXTRA_PROJECTION_DATA, Intent::class.java)
        intent.removeExtra(EXTRA_PROJECTION_DATA)

        val targetIp = intent.getStringExtra(EXTRA_AUDIO_TARGET_IP).orEmpty().trim()
        val targetPort = intent.getIntExtra(EXTRA_AUDIO_TARGET_PORT, WifiAudioConfig.DEFAULT_PORT)
        val transport = parseTransport(intent.getStringExtra(EXTRA_AUDIO_TRANSPORT))
        val btAddress = intent.getStringExtra(EXTRA_AUDIO_BT_ADDRESS).orEmpty().trim()

        // Cleanly release any previous audio capture / projection before acquiring a new one
        stopAudioSenderInternal()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.REQUIRES_ANDROID_10
            PcToolsState.statusMessage = PlaybackCaptureStatus.REQUIRES_ANDROID_10.message
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.PERMISSION_DENIED
            PcToolsState.statusMessage = "Allow Microphone (RECORD_AUDIO) permission first."
            return
        }
        if (resultCode != Activity.RESULT_OK || projectionData == null) {
            PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.PERMISSION_DENIED
            PcToolsState.statusMessage = "Media capture permission was denied."
            return
        }
        if (transport != AudioTransport.BLUETOOTH && targetIp.isEmpty()) {
            PcToolsState.statusMessage = "Select Phone 1 target IP first."
            return
        }
        if (transport == AudioTransport.BLUETOOTH) {
            val btErr = BluetoothAudioSupport.validateForBridge(this, btAddress)
            if (btErr != null) {
                PcToolsState.statusMessage = btErr
                return
            }
        }

        PcToolsState.audioInputSource = AudioInputSource.MEDIA_SYSTEM
        PcToolsState.audioTransport = transport
        PcToolsState.audioTargetIp = targetIp
        PcToolsState.audioTargetBtAddress = btAddress
        PcToolsState.playbackSilenceWarning = false

        acquireWakeLock()
        // Android 14 requires startForeground(..., MEDIA_PROJECTION) BEFORE getMediaProjection()
        hasActiveMediaProjection = true
        if (transport == AudioTransport.BLUETOOTH) {
            btAudioConnecting = true
        }
        promoteForeground()

        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = try {
            mgr?.getMediaProjection(resultCode, projectionData)
        } catch (e: Exception) {
            PcToolsState.statusMessage = "Could not acquire MediaProjection: ${e.message}"
            null
        }
        if (projection == null) {
            hasActiveMediaProjection = false
            btAudioConnecting = false
            PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.PROJECTION_STOPPED
            promoteForeground(allowFallback = true)
            return
        }
        mediaProjection = projection

        if (transport == AudioTransport.BLUETOOTH) {
            val gen = audioConnectGen.incrementAndGet()
            PcToolsState.statusMessage = "Connecting Bluetooth audio bridge..."
            thread(name = "bt-playback-connect") {
                val client = BluetoothAudioClient(this, btAddress) { err ->
                    mainHandler.post {
                        if (audioConnectGen.get() == gen) {
                            PcToolsState.statusMessage = err
                        }
                    }
                }
                var handoffToMain = false
                try {
                    if (client.connect() && audioConnectGen.get() == gen) {
                        val sink = client.createSink()
                        handoffToMain = true
                        mainHandler.post {
                            if (audioConnectGen.get() != gen || mediaProjection !== projection) {
                                sink.close()
                                client.stop()
                                if (audioConnectGen.get() == gen) {
                                    btAudioConnecting = false
                                    stopAudioSenderInternal()
                                    stopIfIdle()
                                }
                                return@post
                            }
                            btAudioConnecting = false
                            btAudioClient = client
                            startPlaybackSenderWithSink(projection, sink, targetIp, transport)
                        }
                    }
                } finally {
                    if (!handoffToMain) {
                        client.stop()
                        mainHandler.post {
                            if (audioConnectGen.get() == gen) {
                                btAudioConnecting = false
                                stopAudioSenderInternal()
                                stopIfIdle()
                            }
                        }
                    }
                }
            }
        } else {
            val sink = try {
                UdpAudioSink(targetIp, targetPort)
            } catch (e: Exception) {
                stopAudioSenderInternal()
                PcToolsState.statusMessage = "Invalid target IP '$targetIp': ${e.message}"
                return
            }
            activeUdpSink = sink
            startPlaybackSenderWithSink(projection, sink, targetIp, transport)
        }
    }

    private fun startPlaybackSenderWithSink(
        projection: MediaProjection,
        sink: AudioOutputSink,
        targetIp: String,
        transport: AudioTransport
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val gen = audioSenderGen.incrementAndGet()
        val sender = MediaPlaybackAudioSender(
            mediaProjection = projection,
            sink = sink,
            onStats = { count, active ->
                mainHandler.post {
                    if (audioSenderGen.get() != gen) return@post
                    PcToolsState.audioSentPackets = count
                    PcToolsState.audioSenderRunning = active
                    if (active) {
                        PcToolsState.playbackCaptureStatus = if (PcToolsState.playbackSilenceWarning) {
                            PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT
                        } else {
                            PlaybackCaptureStatus.ACTIVE
                        }
                    } else {
                        stopAudioSenderInternal()
                        stopIfIdle()
                    }
                }
            },
            onSilenceChanged = { silent ->
                mainHandler.post {
                    if (audioSenderGen.get() != gen) return@post
                    PcToolsState.playbackSilenceWarning = silent
                    if (PcToolsState.audioSenderRunning) {
                        PcToolsState.playbackCaptureStatus = if (silent) {
                            PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT
                        } else {
                            PlaybackCaptureStatus.ACTIVE
                        }
                    }
                }
            },
            onProjectionStopped = {
                mainHandler.post {
                    if (mediaProjection === projection) {
                        invalidateMediaProjectionOnStop()
                    }
                }
            },
            onError = { err ->
                mainHandler.post {
                    if (audioSenderGen.get() == gen) PcToolsState.statusMessage = err
                }
            }
        )
        if (sender.start()) {
            playbackAudioSender = sender
            PcToolsState.audioSenderRunning = true
            PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.ACTIVE
            val dest = if (transport == AudioTransport.BLUETOOTH) PcToolsState.audioTargetBtAddress else targetIp
            PcToolsState.statusMessage = "Streaming media audio (${transport.label}) -> $dest"
            promoteForeground()
        } else {
            stopAudioSenderInternal()
            stopIfIdle()
        }
    }

    private fun invalidateMediaProjectionOnStop() {
        audioConnectGen.incrementAndGet()
        audioSenderGen.incrementAndGet()
        btAudioConnecting = false
        hasActiveMediaProjection = false
        val proj = mediaProjection
        mediaProjection = null
        try { proj?.stop() } catch (_: Exception) {}
        playbackAudioSender?.stop()
        playbackAudioSender = null
        btAudioClient?.stop()
        btAudioClient = null
        activeUdpSink?.close()
        activeUdpSink = null
        PcToolsState.audioSenderRunning = false
        PcToolsState.playbackSilenceWarning = false
        PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.PROJECTION_STOPPED
        PcToolsState.statusMessage = PlaybackCaptureStatus.PROJECTION_STOPPED.message
        refreshForegroundOrStop()
    }

    private fun handleStartMicAudio(intent: Intent) {
        val targetIp = intent.getStringExtra(EXTRA_AUDIO_TARGET_IP).orEmpty().trim()
        val targetPort = intent.getIntExtra(EXTRA_AUDIO_TARGET_PORT, WifiAudioConfig.DEFAULT_PORT)
        val transport = parseTransport(intent.getStringExtra(EXTRA_AUDIO_TRANSPORT))
        val btAddress = intent.getStringExtra(EXTRA_AUDIO_BT_ADDRESS).orEmpty().trim()

        // Release any active MEDIA_SYSTEM capture cleanly before switching to MICROPHONE
        stopAudioSenderInternal()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            PcToolsState.statusMessage = "Allow Microphone (RECORD_AUDIO) permission first."
            return
        }
        if (transport != AudioTransport.BLUETOOTH && targetIp.isEmpty()) {
            PcToolsState.statusMessage = "Select Phone 1 target IP first."
            return
        }
        if (transport == AudioTransport.BLUETOOTH) {
            val btErr = BluetoothAudioSupport.validateForBridge(this, btAddress)
            if (btErr != null) {
                PcToolsState.statusMessage = btErr
                return
            }
        }

        PcToolsState.audioInputSource = AudioInputSource.MICROPHONE
        PcToolsState.audioTransport = transport
        PcToolsState.audioTargetIp = targetIp
        PcToolsState.audioTargetBtAddress = btAddress
        PcToolsState.playbackSilenceWarning = false

        acquireWakeLock()
        micSenderActive = true
        if (transport == AudioTransport.BLUETOOTH) {
            btAudioConnecting = true
        }
        promoteForeground()

        if (transport == AudioTransport.BLUETOOTH) {
            val gen = audioConnectGen.incrementAndGet()
            PcToolsState.statusMessage = "Connecting Bluetooth mic bridge..."
            thread(name = "bt-mic-connect") {
                val client = BluetoothAudioClient(this, btAddress) { err ->
                    mainHandler.post {
                        if (audioConnectGen.get() == gen) {
                            PcToolsState.statusMessage = err
                        }
                    }
                }
                var handoffToMain = false
                try {
                    if (client.connect() && audioConnectGen.get() == gen) {
                        val sink = client.createSink()
                        handoffToMain = true
                        mainHandler.post {
                            if (audioConnectGen.get() != gen || !micSenderActive) {
                                sink.close()
                                client.stop()
                                if (audioConnectGen.get() == gen) {
                                    btAudioConnecting = false
                                    stopAudioSenderInternal()
                                    stopIfIdle()
                                }
                                return@post
                            }
                            btAudioConnecting = false
                            btAudioClient = client
                            startMicSenderWithSink(targetIp, targetPort, sink, transport)
                        }
                    }
                } finally {
                    if (!handoffToMain) {
                        client.stop()
                        mainHandler.post {
                            if (audioConnectGen.get() == gen) {
                                btAudioConnecting = false
                                stopAudioSenderInternal()
                                stopIfIdle()
                            }
                        }
                    }
                }
            }
        } else {
            val sink = try {
                UdpAudioSink(targetIp, targetPort)
            } catch (e: Exception) {
                stopAudioSenderInternal()
                PcToolsState.statusMessage = "Invalid target IP '$targetIp': ${e.message}"
                return
            }
            activeUdpSink = sink
            startMicSenderWithSink(targetIp, targetPort, sink, transport)
        }
    }

    private fun startMicSenderWithSink(
        targetIp: String,
        targetPort: Int,
        sink: AudioOutputSink,
        transport: AudioTransport
    ) {
        val gen = audioSenderGen.incrementAndGet()
        val sender = WifiAudioSender(
            targetIp = targetIp,
            targetPort = targetPort,
            customSink = sink,
            onStats = { count, active ->
                mainHandler.post {
                    if (audioSenderGen.get() != gen) return@post
                    PcToolsState.audioSentPackets = count
                    PcToolsState.audioSenderRunning = active
                    if (!active) {
                        stopAudioSenderInternal()
                        stopIfIdle()
                    }
                }
            },
            onError = { err ->
                mainHandler.post {
                    if (audioSenderGen.get() == gen) PcToolsState.statusMessage = err
                }
            }
        )
        if (sender.start()) {
            micAudioSender = sender
            PcToolsState.audioSenderRunning = true
            val dest = if (transport == AudioTransport.BLUETOOTH) PcToolsState.audioTargetBtAddress else targetIp
            PcToolsState.statusMessage = "Streaming microphone (${transport.label}) -> $dest"
            promoteForeground()
        } else {
            stopAudioSenderInternal()
            stopIfIdle()
        }
    }

    private fun stopAudioSenderInternal() {
        audioConnectGen.incrementAndGet()
        audioSenderGen.incrementAndGet()
        btAudioConnecting = false
        micSenderActive = false
        hasActiveMediaProjection = false
        micAudioSender?.stop()
        micAudioSender = null
        playbackAudioSender?.stop()
        playbackAudioSender = null
        val proj = mediaProjection
        mediaProjection = null
        try { proj?.stop() } catch (_: Exception) {}
        btAudioClient?.stop()
        btAudioClient = null
        activeUdpSink?.close()
        activeUdpSink = null
        PcToolsState.audioSenderRunning = false
        PcToolsState.playbackSilenceWarning = false
    }

    private fun startBtSpeakerInternal() {
        if (PcToolsState.btSpeakerRunning) return
        val err = BluetoothAudioSupport.validateForBridge(this)
        if (err != null) {
            PcToolsState.statusMessage = err
            return
        }
        acquireWakeLock()
        val gen = btSpeakerGen.incrementAndGet()
        val srv = BluetoothAudioServer(
            context = this,
            onStats = { count, active ->
                mainHandler.post {
                    if (btSpeakerGen.get() != gen) return@post
                    PcToolsState.btSpeakerPackets = count
                    PcToolsState.btSpeakerRunning = active
                }
            },
            onStatus = { msg -> mainHandler.post { if (btSpeakerGen.get() == gen) PcToolsState.statusMessage = msg } },
            onError = { msg -> mainHandler.post { if (btSpeakerGen.get() == gen) PcToolsState.statusMessage = msg } }
        )
        if (srv.start()) {
            btAudioServer = srv
            PcToolsState.btSpeakerRunning = true
            promoteForeground()
        }
    }

    private fun stopBtSpeakerInternal() {
        btSpeakerGen.incrementAndGet()
        btAudioServer?.stop()
        btAudioServer = null
        PcToolsState.btSpeakerRunning = false
    }

    private fun stopIfIdle() = refreshForegroundOrStop()

    private fun refreshForegroundOrStop() {
        if (!hasAnyActiveService()) {
            stopDiscovery()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
            stopSelf()
        } else {
            promoteForeground()
        }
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
        if (PcToolsState.btSpeakerRunning) parts.add("BT Speaker")
        if (PcToolsState.audioSenderRunning) parts.add("Audio -> ${PcToolsState.audioTransport.label}")
        else if (btAudioConnecting) parts.add("Audio -> Connecting Bluetooth")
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
