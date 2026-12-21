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
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.display.DisplayManager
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
import android.view.Display
import android.view.Surface
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.roundToInt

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
    var webHubRunning by mutableStateOf(false)
        internal set
    var fileReceiverRunning by mutableStateOf(false)
        internal set
    var fileReceiverPort by mutableStateOf(FileTransferProtocol.DEFAULT_PORT)
        internal set
    var lastReceivedFileName by mutableStateOf("")
        internal set
    var lastTransferProgress by mutableStateOf<TransferProgress?>(null)
        internal set
    var frontCamera by mutableStateOf(false)
    var hd720p by mutableStateOf(true)
    var torchOn by mutableStateOf(false)
    var webcamRotationMode by mutableStateOf(WebcamRotationMode.AUTO)
    var webcamCameraId by mutableStateOf("")
    var availableCameras by mutableStateOf<List<WebcamCameraInfo>>(emptyList())
    var webcamWidth by mutableStateOf(1280)
    var webcamHeight by mutableStateOf(720)
    var availableResolutions by mutableStateOf(WebcamCatalog.DEFAULT_FALLBACK_RESOLUTIONS)
    var webcamFps by mutableStateOf(0)
        internal set
    var webcamAudioEnabled by mutableStateOf(false)
    var hubAccessMode by mutableStateOf(HubAccessMode.PUBLIC)
        internal set
    var hubAccessPin by mutableStateOf("")
        internal set
    var connectedHubClients by mutableStateOf<List<ConnectedHubClient>>(emptyList())
        internal set
    val hubAccess: HubAccessController = HubAccessController(
        initialMode = HubAccessMode.PUBLIC,
        onClientsChanged = { connectedHubClients = it }
    ).also {
        hubAccessPin = it.pin
    }

    fun setAccessMode(mode: HubAccessMode) {
        hubAccess.setMode(mode)
        hubAccessMode = mode
    }

    fun regenerateAccessPin(): String {
        val next = hubAccess.regeneratePin()
        hubAccessPin = next
        return next
    }

    fun setClientPermission(ip: String, permission: ClientPermission) {
        hubAccess.setPermission(ip, permission)
    }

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

    fun clipboardUrl(port: Int = MjpegHttpServer.DEFAULT_PORT): String =
        "${webcamUrl(port)}/clipboard"

    fun filesUrl(port: Int = MjpegHttpServer.DEFAULT_PORT): String =
        "${webcamUrl(port)}/files"

    fun selectedCameraInfo(): WebcamCameraInfo? =
        availableCameras.firstOrNull { it.cameraId == webcamCameraId }
            ?: availableCameras.firstOrNull { it.isFront == frontCamera }
            ?: availableCameras.firstOrNull()

    fun currentCameraLabel(): String =
        selectedCameraInfo()?.label ?: if (frontCamera) "Front" else "Back"

    fun currentLensRole(): WebcamLensRole =
        selectedCameraInfo()?.role ?: if (frontCamera) WebcamLensRole.FRONT else WebcamLensRole.MAIN

    fun currentResolutionLabel(): String =
        availableResolutions.firstOrNull { it.width == webcamWidth && it.height == webcamHeight }?.label
            ?: WebcamCatalog.labelForSize(webcamWidth, webcamHeight)

    fun selectCamera(camera: WebcamCameraInfo) {
        webcamCameraId = camera.cameraId
        frontCamera = camera.isFront
        if (camera.isFront) torchOn = false
        val supported = camera.supportedResolutions.ifEmpty { WebcamCatalog.DEFAULT_FALLBACK_RESOLUTIONS }
        availableResolutions = supported
        val negotiated = WebcamCatalog.renegotiateResolution(webcamWidth, webcamHeight, supported)
        webcamWidth = negotiated.width
        webcamHeight = negotiated.height
        hd720p = negotiated.height >= 720
    }

    fun selectResolution(resolution: WebcamResolution) {
        webcamWidth = resolution.width
        webcamHeight = resolution.height
        hd720p = resolution.height >= 720
    }

    @JvmOverloads
    fun refreshLocalIp(context: Context? = null): String {
        val ip = if (context != null) {
            WifiNetworkResolver.resolveBestLocalIpv4(context) {
                WifiNetworkResolver.enumerateIpv4Interfaces()
            }
        } else {
            detectLocalIpv4()
        }
        updateLocalIpSafely(ip)
        return ip
    }

    internal fun updateLocalIpSafely(ip: String) {
        try {
            val mainLooper = Looper.getMainLooper()
            if (mainLooper != null && Looper.myLooper() != mainLooper) {
                Handler(mainLooper).post { localIp = ip }
            } else {
                localIp = ip
            }
        } catch (_: RuntimeException) {
            localIp = ip
        }
    }

    fun detectLocalIpv4(): String =
        WifiNetworkResolver.selectPreferredIp(
            wifiLinkIps = emptyList(),
            otherInterfaceCandidates = WifiNetworkResolver.enumerateIpv4Interfaces()
        )

    /**
     * Prioritizes local Wi-Fi / hotspot / Wi-Fi Direct / Ethernet interfaces over
     * cellular carrier-grade NAT (rmnet/ccmni/pdp) and VPN (tun/ppp) interfaces.
     */
    internal fun selectBestLanIpv4(candidates: List<Pair<String, String>>): String =
        WifiNetworkResolver.selectPreferredIp(emptyList(), candidates)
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
        const val ACTION_START_WEB_HUB = "com.harold.tvremote.START_WEB_HUB"
        const val ACTION_STOP_WEB_HUB = "com.harold.tvremote.STOP_WEB_HUB"
        const val ACTION_START_FILE_RECEIVER = "com.harold.tvremote.START_FILE_RECEIVER"
        const val ACTION_STOP_FILE_RECEIVER = "com.harold.tvremote.STOP_FILE_RECEIVER"
        const val ACTION_START_PLAYBACK_AUDIO = "com.harold.tvremote.START_PLAYBACK_AUDIO"
        const val ACTION_START_MIC_AUDIO = "com.harold.tvremote.START_MIC_AUDIO"
        const val ACTION_STOP_AUDIO_SENDER = "com.harold.tvremote.STOP_AUDIO_SENDER"
        const val ACTION_START_BT_SPEAKER = "com.harold.tvremote.START_BT_SPEAKER"
        const val ACTION_STOP_BT_SPEAKER = "com.harold.tvremote.STOP_BT_SPEAKER"
        const val ACTION_UPDATE_AUDIO_TARGET = "com.harold.tvremote.UPDATE_AUDIO_TARGET"
        const val ACTION_STOP_ALL = "com.harold.tvremote.STOP_PC_TOOLS"
        const val ACTION_UPDATE_CAMERA = "com.harold.tvremote.UPDATE_CAMERA"
        const val ACTION_UPDATE_WEBCAM_AUDIO = "com.harold.tvremote.UPDATE_WEBCAM_AUDIO"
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
                action == ACTION_START_WEB_HUB ||
                action == ACTION_START_FILE_RECEIVER ||
                action == ACTION_START_PLAYBACK_AUDIO ||
                action == ACTION_START_MIC_AUDIO ||
                action == ACTION_START_BT_SPEAKER
            if (isStart && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startWebHub(context: Context) {
            sendAction(context, ACTION_START_WEB_HUB)
        }

        fun stopWebHub(context: Context) {
            sendAction(context, ACTION_STOP_WEB_HUB)
        }

        fun startFileReceiver(context: Context) {
            sendAction(context, ACTION_START_FILE_RECEIVER)
        }

        fun stopFileReceiver(context: Context) {
            sendAction(context, ACTION_STOP_FILE_RECEIVER)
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
            val nv21 = ByteArray(image.width * image.height * 3 / 2)
            yuv420ToNv21Into(image, nv21)
            return nv21
        }

        /** Zero-allocation YUV_420_888 -> NV21 conversion into caller-owned [dst] buffer. */
        internal fun yuv420ToNv21Into(image: Image, dst: ByteArray): Int {
            val width = image.width
            val height = image.height
            require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0) {
                "Image dimensions must be positive and even: ${width}x${height}"
            }
            val expected = width * height * 3 / 2
            require(dst.size >= expected) {
                "Destination buffer too small: need $expected, got ${dst.size}"
            }

            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]

            val yBuf = yPlane.buffer
            val yRowStride = yPlane.rowStride
            val ySize = width * height
            if (yRowStride == width && yBuf.limit() >= ySize) {
                yBuf.position(0)
                yBuf.get(dst, 0, ySize)
            } else {
                var pos = 0
                for (row in 0 until height) {
                    yBuf.position(row * yRowStride)
                    yBuf.get(dst, pos, width)
                    pos += width
                }
            }

            val vBuf = vPlane.buffer
            val uBuf = uPlane.buffer
            val vRowStride = vPlane.rowStride
            val uRowStride = uPlane.rowStride
            val vPixelStride = vPlane.pixelStride
            val uPixelStride = uPlane.pixelStride
            val chromaSize = ySize / 2

            val maxCheckIdx = minOf(vBuf.limit() - 1, uBuf.limit())
            val hasValidNv21Probes = maxCheckIdx > 0 &&
                intArrayOf(0, 2, chromaSize / 4, chromaSize / 2, chromaSize - 3)
                    .all { idx -> idx !in 0 until maxCheckIdx || vBuf.get(idx + 1) == uBuf.get(idx) }

            val isSemiPlanarNv21 = vPixelStride == 2 &&
                uPixelStride == 2 &&
                vRowStride == width &&
                uRowStride == width &&
                vBuf.limit() >= 2 &&
                uBuf.limit() >= 1 &&
                vBuf.limit() >= chromaSize - 1 &&
                uBuf.limit() >= chromaSize - 1 &&
                hasValidNv21Probes

            if (isSemiPlanarNv21) {
                vBuf.position(0)
                val directCopy = minOf(chromaSize, vBuf.limit())
                vBuf.get(dst, ySize, directCopy)
                if (directCopy < chromaSize) {
                    dst[ySize + chromaSize - 1] = uBuf.get(chromaSize - 2)
                }
                return expected
            }

            var pos = ySize
            val chromaHeight = height / 2
            val chromaWidth = width / 2
            for (row in 0 until chromaHeight) {
                val vRowStart = row * vRowStride
                val uRowStart = row * uRowStride
                for (col in 0 until chromaWidth) {
                    dst[pos++] = vBuf.get(vRowStart + col * vPixelStride)
                    dst[pos++] = uBuf.get(uRowStart + col * uPixelStride)
                }
            }
            return expected
        }

        fun refreshCameraCatalog(context: Context): List<WebcamCameraInfo> {
            val mgr = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return emptyList()
            val list = enumerateCameras(mgr)
            if (list.isNotEmpty()) {
                PcToolsState.availableCameras = list
                val current = PcToolsState.selectedCameraInfo()
                if (current != null) {
                    PcToolsState.webcamCameraId = current.cameraId
                    PcToolsState.frontCamera = current.isFront
                    val supported = current.supportedResolutions.ifEmpty { WebcamCatalog.DEFAULT_FALLBACK_RESOLUTIONS }
                    PcToolsState.availableResolutions = supported
                    val negotiated = WebcamCatalog.renegotiateResolution(
                        PcToolsState.webcamWidth,
                        PcToolsState.webcamHeight,
                        supported
                    )
                    PcToolsState.webcamWidth = negotiated.width
                    PcToolsState.webcamHeight = negotiated.height
                    PcToolsState.hd720p = negotiated.height >= 720
                }
            }
            return list
        }

        private fun readSupportedYuvSizes(chars: CameraCharacteristics): List<Pair<Int, Int>> {
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
            val sizes = map.getOutputSizes(ImageFormat.YUV_420_888) ?: return emptyList()
            return sizes.map { it.width to it.height }
        }

        private fun buildRawDescriptor(
            id: String,
            chars: CameraCharacteristics,
            physicalCameraId: String?,
            logicalCameraId: String?
        ): RawCameraDescriptor {
            val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: WebcamCatalog.LENS_FACING_BACK
            val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS) ?: floatArrayOf()
            val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val sensorW = sensorSize?.width ?: 0f
            val sensorH = sensorSize?.height ?: 0f
            val sensorOri = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val sizes = readSupportedYuvSizes(chars)
            return RawCameraDescriptor(
                cameraId = id,
                lensFacing = facing,
                focalLengthsMm = focals,
                sensorWidthMm = sensorW,
                sensorHeightMm = sensorH,
                sensorOrientationDeg = sensorOri,
                hasFlash = hasFlash,
                supportedSizes = sizes,
                physicalCameraId = physicalCameraId,
                logicalCameraId = logicalCameraId
            )
        }

        internal fun enumerateCameras(mgr: CameraManager): List<WebcamCameraInfo> {
            val cameraIds = try {
                mgr.cameraIdList
            } catch (_: Exception) {
                return emptyList()
            }
            val topChars = linkedMapOf<String, CameraCharacteristics>()
            val physicalToLogical = linkedMapOf<String, String>()
            val hiddenPhysicalPairs = mutableListOf<Pair<String, String>>()
            val topSet = cameraIds.toSet()

            for (id in cameraIds) {
                val chars = try {
                    mgr.getCameraCharacteristics(id)
                } catch (_: Exception) {
                    continue
                }
                topChars[id] = chars
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isLogicalMultiCameraP(chars)) {
                    for (physId in getPhysicalCameraIdsP(chars)) {
                        if (physId == id) continue
                        physicalToLogical.putIfAbsent(physId, id)
                        if (physId !in topSet) {
                            hiddenPhysicalPairs += physId to id
                        }
                    }
                }
            }

            val descriptors = mutableListOf<RawCameraDescriptor>()
            for ((id, chars) in topChars) {
                val logicalParent = physicalToLogical[id]
                descriptors += buildRawDescriptor(
                    id = id,
                    chars = chars,
                    physicalCameraId = if (logicalParent != null) id else null,
                    logicalCameraId = logicalParent
                )
            }
            for ((physId, logicalId) in hiddenPhysicalPairs) {
                val physChars = try {
                    mgr.getCameraCharacteristics(physId)
                } catch (_: Exception) {
                    continue
                }
                descriptors += buildRawDescriptor(
                    id = physId,
                    chars = physChars,
                    physicalCameraId = physId,
                    logicalCameraId = logicalId
                )
            }

            return WebcamCatalog.classifyLenses(descriptors)
        }

        @RequiresApi(Build.VERSION_CODES.P)
        private fun isLogicalMultiCameraP(chars: CameraCharacteristics): Boolean {
            val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return false
            return CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in caps
        }

        @RequiresApi(Build.VERSION_CODES.P)
        private fun getPhysicalCameraIdsP(chars: CameraCharacteristics): Set<String> =
            try {
                chars.physicalCameraIds
            } catch (_: Exception) {
                emptySet()
            }

        @RequiresApi(Build.VERSION_CODES.R)
        private fun applyClampedZoomRatioR(
            req: CaptureRequest.Builder,
            chars: CameraCharacteristics,
            desiredZoomRatio: Float
        ) {
            val range = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: return
            val clamped = desiredZoomRatio.coerceIn(range.lower, range.upper)
            req.set(CaptureRequest.CONTROL_ZOOM_RATIO, clamped)
        }
    }

    private data class PendingNv21Frame(
        val buf: ByteArray,
        val width: Int,
        val height: Int,
        val rotationDeg: Int,
        val quality: Int,
        val generation: Long
    )

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var encodeExecutor: ExecutorService? = null
    private val slotLock = Any()
    private var producerBuf = ByteArray(0)
    private var spareBuf = ByteArray(0)
    private var pendingSlot: PendingNv21Frame? = null
    private var encodingBuf = ByteArray(0)
    private var rotatedBuf = ByteArray(0)
    private var encoderBusy = false
    private val jpegOut = ByteArrayOutputStream(128 * 1024)
    private val cameraGeneration = AtomicLong(0L)
    private val fpsTracker = MeasuredFpsTracker(1000L)
    @Volatile
    private var activeSensorOrientationDeg = 90
    @Volatile
    private var activeCameraIsFront = false

    private var mjpegServer: MjpegHttpServer? = null
    private var webcamAudioStreamer: WebcamAudioStreamer? = null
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
    private var fileTransferServer: FileTransferServer? = null
    private var discoveryResponder: PcDiscoveryResponder? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingNdjsonFiles = ConcurrentHashMap<String, PendingNdjsonFile>()

    private data class PendingNdjsonFile(
        val fileName: String,
        val mimeType: String,
        val expectedSha256: String,
        val tempFile: File,
        val stream: FileOutputStream
    )

    @Volatile
    private var lastFrameMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        PcToolsState.refreshLocalIp(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        PcToolsState.refreshLocalIp(this)
        val isStartAction = when (intent?.action) {
            ACTION_START_WEBCAM,
            ACTION_START_SPEAKER,
            ACTION_START_INPUT_RECEIVER,
            ACTION_START_WEB_HUB,
            ACTION_START_FILE_RECEIVER,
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
            ACTION_UPDATE_WEBCAM_AUDIO -> syncWebcamAudioState()
            ACTION_START_SPEAKER -> startSpeaker()
            ACTION_STOP_SPEAKER -> stopSpeaker()
            ACTION_START_INPUT_RECEIVER -> {
                val pin = intent.getStringExtra(EXTRA_INPUT_PIN) ?: AppStore(this).androidInputReceiverPin
                PcToolsState.inputReceiverPin = pin
                startInputReceiverInternal()
            }
            ACTION_STOP_INPUT_RECEIVER -> stopInputReceiverInternal()
            ACTION_START_WEB_HUB -> startWebHubInternal()
            ACTION_STOP_WEB_HUB -> stopWebHubInternal()
            ACTION_START_FILE_RECEIVER -> startFileReceiverInternal()
            ACTION_STOP_FILE_RECEIVER -> stopFileReceiverInternal()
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
                stopFileReceiverInternal()
                stopWebHubInternal()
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
        stopFileReceiverInternal()
        stopWebHubInternal()
        stopDiscovery()
        releaseWakeLock()
        isForeground = false
        super.onDestroy()
    }

    private fun hasAnyActiveService(): Boolean =
        PcToolsState.webcamRunning ||
            PcToolsState.speakerRunning ||
            PcToolsState.inputReceiverRunning ||
            PcToolsState.webHubRunning ||
            PcToolsState.fileReceiverRunning ||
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

    private fun currentDisplayRotationDeg(): Int {
        val rot = try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        } catch (_: Exception) {
            Surface.ROTATION_0
        }
        return when (rot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    private fun findMatchingResolution(raw: String, resolutions: List<WebcamResolution>): WebcamResolution? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        resolutions.firstOrNull { it.label.equals(clean, ignoreCase = true) }?.let { return it }
        val parts = clean.lowercase().split('x')
        if (parts.size == 2) {
            val w = parts[0].trim().toIntOrNull()
            val h = parts[1].trim().toIntOrNull()
            if (w != null && h != null) {
                return resolutions.firstOrNull { it.width == w && it.height == h }
                    ?: WebcamCatalog.renegotiateResolution(w, h, resolutions)
            }
        }
        return null
    }

    private fun renegotiateTargetLensResolutions(target: WebcamCameraInfo) {
        val mgr = getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        val hardwareSizes = if (mgr != null) {
            try {
                val chars = mgr.getCameraCharacteristics(target.cameraId)
                readSupportedYuvSizes(chars)
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }
        val supported = if (hardwareSizes.isNotEmpty()) {
            WebcamCatalog.selectSupportedResolutions(hardwareSizes)
        } else {
            target.supportedResolutions.ifEmpty { WebcamCatalog.DEFAULT_FALLBACK_RESOLUTIONS }
        }
        PcToolsState.availableResolutions = supported
        val negotiated = WebcamCatalog.renegotiateResolution(
            PcToolsState.webcamWidth,
            PcToolsState.webcamHeight,
            supported
        )
        PcToolsState.selectResolution(negotiated)
    }

    private fun buildHubStatusJson(): String {
        val camerasArr = JSONArray()
        for (cam in PcToolsState.availableCameras) {
            camerasArr.put(
                JSONObject()
                    .put("id", cam.cameraId)
                    .put("label", cam.label)
                    .put("role", cam.role.name)
                    .put("isFront", cam.isFront)
                    .put("hasFlash", cam.hasFlash)
            )
        }
        val resArr = JSONArray()
        for (res in PcToolsState.availableResolutions) {
            resArr.put(
                JSONObject()
                    .put("width", res.width)
                    .put("height", res.height)
                    .put("label", res.label)
            )
        }
        val currentCam = PcToolsState.selectedCameraInfo()
        val sensorDeg = currentCam?.sensorOrientationDeg ?: activeSensorOrientationDeg
        val isFront = currentCam?.isFront ?: PcToolsState.frontCamera
        val rotDeg = WebcamRotationResolver.resolveOutputRotationDeg(
            mode = PcToolsState.webcamRotationMode,
            sensorOrientationDeg = sensorDeg,
            isFront = isFront,
            deviceDisplayRotationDeg = currentDisplayRotationDeg()
        )
        return JSONObject()
            .put("viewers", PcToolsState.viewerCount)
            .put("front", PcToolsState.frontCamera)
            .put("hd720p", PcToolsState.hd720p)
            .put("torch", PcToolsState.torchOn)
            .put("speakerRunning", PcToolsState.speakerRunning)
            .put("cameraId", PcToolsState.webcamCameraId)
            .put("cameraLabel", PcToolsState.currentCameraLabel())
            .put("lensRole", PcToolsState.currentLensRole().name)
            .put("cameras", camerasArr)
            .put("width", PcToolsState.webcamWidth)
            .put("height", PcToolsState.webcamHeight)
            .put("resLabel", PcToolsState.currentResolutionLabel())
            .put("resolutions", resArr)
            .put("rotation", PcToolsState.webcamRotationMode.wireValue)
            .put("rotationDeg", rotDeg)
            .put("fps", PcToolsState.webcamFps)
            .toString()
    }

    private fun handleHubCommand(action: String, params: Map<String, String> = emptyMap()): String {
        var needsCameraRestart = false
        when (action) {
            "flip" -> {
                if (PcToolsState.availableCameras.isEmpty()) refreshCameraCatalog(this)
                val wantFront = !PcToolsState.frontCamera
                val target = if (wantFront) {
                    PcToolsState.availableCameras.firstOrNull { it.isFront }
                } else {
                    PcToolsState.availableCameras.firstOrNull { !it.isFront && it.role == WebcamLensRole.MAIN }
                        ?: PcToolsState.availableCameras.firstOrNull { !it.isFront }
                }
                if (target != null) {
                    PcToolsState.selectCamera(target)
                    renegotiateTargetLensResolutions(target)
                } else {
                    PcToolsState.frontCamera = wantFront
                    if (wantFront) PcToolsState.torchOn = false
                }
                needsCameraRestart = true
            }
            "lens" -> {
                if (PcToolsState.availableCameras.isEmpty()) refreshCameraCatalog(this)
                val cameras = PcToolsState.availableCameras
                if (cameras.isNotEmpty()) {
                    val requestedId = params["id"]?.trim().orEmpty()
                    val target = if (requestedId.isNotEmpty()) {
                        cameras.firstOrNull { it.cameraId == requestedId }
                    } else {
                        val idx = cameras.indexOfFirst { it.cameraId == PcToolsState.webcamCameraId }
                        cameras[(idx + 1).mod(cameras.size)]
                    }
                    if (target != null && target.cameraId != PcToolsState.webcamCameraId) {
                        PcToolsState.selectCamera(target)
                        renegotiateTargetLensResolutions(target)
                        needsCameraRestart = true
                    }
                }
            }
            "res" -> {
                val resolutions = PcToolsState.availableResolutions.ifEmpty { WebcamCatalog.DEFAULT_FALLBACK_RESOLUTIONS }
                val requested = params["value"]?.trim().orEmpty()
                val target = if (requested.isNotEmpty()) {
                    findMatchingResolution(requested, resolutions)
                } else {
                    val idx = resolutions.indexOfFirst {
                        it.width == PcToolsState.webcamWidth && it.height == PcToolsState.webcamHeight
                    }
                    resolutions[(idx + 1).mod(resolutions.size)]
                }
                if (target != null) {
                    PcToolsState.selectResolution(target)
                    needsCameraRestart = true
                }
            }
            "rotate" -> {
                val raw = params["value"]?.trim().orEmpty()
                val nextMode = when {
                    raw.equals("plus90", ignoreCase = true) || raw == "+90" || raw == "90+" ->
                        PcToolsState.webcamRotationMode.rotateStep90()
                    raw.isNotEmpty() -> WebcamRotationMode.fromWire(raw) ?: PcToolsState.webcamRotationMode
                    else -> PcToolsState.webcamRotationMode.nextCycle()
                }
                PcToolsState.webcamRotationMode = nextMode
            }
            "torch" -> {
                if (!PcToolsState.frontCamera) {
                    PcToolsState.torchOn = !PcToolsState.torchOn
                    needsCameraRestart = true
                }
            }
        }
        if (needsCameraRestart && PcToolsState.webcamRunning) {
            mainHandler.post {
                if (PcToolsState.webcamRunning) {
                    closeCameraOnly()
                    openCamera()
                }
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
                PcToolsState.webHubRunning ||
                PcToolsState.fileReceiverRunning ||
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
            // Never leave a startForegroundService() call unanswered: Android kills the whole app for that.
            // Retry with the one type that needs no runtime permission.
            try {
                val safe = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, safe)
                isForeground = true
            } catch (_: Exception) {
            }
        }
    }

    private fun syncWebcamAudioState() {
        val wantAudio = PcToolsState.webcamRunning && PcToolsState.webcamAudioEnabled &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (wantAudio) {
            val streamer = webcamAudioStreamer ?: WebcamAudioStreamer { PcToolsState.statusMessage = it }.also {
                webcamAudioStreamer = it
            }
            if (!streamer.isRunning) streamer.start()
        } else {
            webcamAudioStreamer?.stop()
        }
    }

    private fun ensureHttpHubRunning(): Boolean {
        if (mjpegServer?.isRunning == true) return true
        val streamer = webcamAudioStreamer ?: WebcamAudioStreamer { PcToolsState.statusMessage = it }.also {
            webcamAudioStreamer = it
        }
        val server = MjpegHttpServer(
            port = MjpegHttpServer.DEFAULT_PORT,
            onViewersChanged = { PcToolsState.viewerCount = it },
            onError = { PcToolsState.statusMessage = it },
            onStatusJson = { buildHubStatusJson() },
            onCommand = { handleHubCommand(it) },
            onCompanionZipBytes = { PcCompanionBundle.getOrBuildZipFromContext(this) },
            onCommandParams = { action, params -> handleHubCommand(action, params) },
            accessController = PcToolsState.hubAccess,
            audioStreamer = streamer,
            clipboardStore = WebHubClipboardStore,
            fileRegistry = WebHubFileRegistry,
            uploadDirProvider = { File(cacheDir, "shared/uploads").apply { mkdirs() } },
            apkFileProvider = { File(applicationInfo.sourceDir).takeIf { it.isFile && it.canRead() } }
        )
        if (!server.start()) return false
        mjpegServer = server
        return true
    }

    private fun stopHttpHubIfUnused() {
        if (!PcToolsState.webcamRunning && !PcToolsState.speakerRunning && !PcToolsState.webHubRunning) {
            mjpegServer?.stop()
            mjpegServer = null
            PcToolsState.viewerCount = 0
        }
    }

    private fun startWebHubInternal() {
        if (PcToolsState.webHubRunning && mjpegServer?.isRunning == true) {
            promoteForeground()
            return
        }
        acquireWakeLock()
        if (ensureHttpHubRunning()) {
            PcToolsState.webHubRunning = true
            PcToolsState.statusMessage = "Web Hub active on ${PcToolsState.webcamUrl()}"
            promoteForeground()
        }
    }

    private fun stopWebHubInternal() {
        PcToolsState.webHubRunning = false
        stopHttpHubIfUnused()
    }

    private fun startFileReceiverInternal() {
        if (PcToolsState.fileReceiverRunning && fileTransferServer?.isRunning == true) {
            promoteForeground()
            return
        }
        acquireWakeLock()
        val destDir = File(cacheDir, "shared/received").apply { mkdirs() }
        val srv = FileTransferServer(
            port = FileTransferProtocol.DEFAULT_PORT,
            destDir = destDir,
            context = this,
            onFileReceived = { result ->
                mainHandler.post {
                    if (result.ok && result.savedFile != null) {
                        WebHubFileRegistry.stageFile(
                            file = result.savedFile,
                            baseDir = destDir,
                            fileName = result.fileName,
                            sha256 = result.sha256,
                            isReceived = true
                        )
                        PcToolsState.lastReceivedFileName = result.fileName
                        PcToolsState.statusMessage = "Received ${result.fileName} (${result.bytesTransferred / 1024} KB)"
                    } else if (!result.ok && result.error.isNotBlank()) {
                        PcToolsState.statusMessage = "File receive failed: ${result.error}"
                    }
                }
            },
            onProgress = { name, done, total ->
                val frac = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 1f
                PcToolsState.lastTransferProgress = TransferProgress(
                    transferId = "rx",
                    fileName = name,
                    transportLabel = "Incoming",
                    bytesTransferred = done,
                    totalBytes = total,
                    speedBytesPerSec = 0L,
                    fraction = frac,
                    completed = done >= total
                )
            },
            onError = { err -> mainHandler.post { PcToolsState.statusMessage = err } }
        )
        if (srv.start()) {
            fileTransferServer = srv
            PcToolsState.fileReceiverPort = srv.actualPort
            PcToolsState.fileReceiverRunning = true
            PcToolsState.statusMessage = "Fast File Receiver listening on TCP ${srv.actualPort} + BT"
            promoteForeground()
        }
    }

    private fun stopFileReceiverInternal() {
        fileTransferServer?.stop()
        fileTransferServer = null
        PcToolsState.fileReceiverRunning = false
    }

    private fun ensureEncodeExecutor(): ExecutorService {
        val existing = encodeExecutor
        if (existing != null && !existing.isShutdown) return existing
        val created = Executors.newSingleThreadExecutor { r ->
            Thread(r, "pc-webcam-encode").apply { isDaemon = true }
        }
        encodeExecutor = created
        return created
    }

    private fun startWebcam() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            PcToolsState.statusMessage = "Allow Camera permission first."
            return
        }
        if (PcToolsState.webcamRunning) return
        acquireWakeLock()
        if (!ensureHttpHubRunning()) return
        lastFrameMs = 0L
        fpsTracker.reset()
        PcToolsState.webcamFps = 0
        ensureEncodeExecutor()
        PcToolsState.webcamRunning = true
        PcToolsState.statusMessage = "Webcam streaming on ${PcToolsState.videoStreamUrl()}"
        syncWebcamAudioState()
        promoteForeground()
        openCamera()
    }

    private fun computeFallbackZoomRatio(
        mgr: CameraManager,
        target: WebcamCameraInfo,
        logicalId: String
    ): Float? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val mainChars = mgr.getCameraCharacteristics(logicalId)
            val mainDesc = buildRawDescriptor(logicalId, mainChars, null, null)
            val mainEquiv = WebcamCatalog.equivalentFocalLength35mm(mainDesc)
            if (mainEquiv <= 0f) return null
            val targetChars = mgr.getCameraCharacteristics(target.cameraId)
            val targetDesc = buildRawDescriptor(target.cameraId, targetChars, target.physicalCameraId, logicalId)
            val targetEquiv = WebcamCatalog.equivalentFocalLength35mm(targetDesc)
            if (targetEquiv <= 0f) return null
            (targetEquiv / mainEquiv).coerceAtLeast(0.1f)
        } catch (_: Exception) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        try {
            val mgr = getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
            val catalog = enumerateCameras(mgr)
            if (catalog.isEmpty()) {
                PcToolsState.statusMessage = "No camera found on this phone."
                stopWebcam()
                return
            }
            PcToolsState.availableCameras = catalog

            val target = catalog.firstOrNull { it.cameraId == PcToolsState.webcamCameraId }
                ?: catalog.firstOrNull { it.isFront == PcToolsState.frontCamera && it.role == WebcamLensRole.MAIN }
                ?: catalog.firstOrNull { it.isFront == PcToolsState.frontCamera }
                ?: catalog.first()
            PcToolsState.webcamCameraId = target.cameraId
            PcToolsState.frontCamera = target.isFront
            if (target.isFront) PcToolsState.torchOn = false

            renegotiateTargetLensResolutions(target)
            // Schedule 0-FPS safety fallback if a high-res or secondary physical lens stalls
            val genAtOpen = cameraGeneration.get()
            val frameBefore = lastFrameMs
            val isNonDefault = target.role != WebcamLensRole.MAIN || PcToolsState.webcamWidth > 1280
            if (isNonDefault) {
                cameraHandler?.postDelayed({
                    if (PcToolsState.webcamRunning && cameraGeneration.get() == genAtOpen && lastFrameMs == frameBefore) {
                        val mainLens = PcToolsState.availableCameras.firstOrNull {
                            it.isFront == PcToolsState.frontCamera && it.role == WebcamLensRole.MAIN
                        } ?: PcToolsState.availableCameras.firstOrNull()
                        if (mainLens != null) {
                            PcToolsState.webcamCameraId = mainLens.cameraId
                        }
                        PcToolsState.webcamWidth = 1280
                        PcToolsState.webcamHeight = 720
                        PcToolsState.hd720p = true
                        PcToolsState.statusMessage = "Switched to Main 720p for smooth streaming."
                        cameraGeneration.incrementAndGet()
                        closeCameraOnly()
                        openCamera()
                    }
                }, 3500L)
            }
            val width = PcToolsState.webcamWidth
            val height = PcToolsState.webcamHeight
            if (width <= 0 || height <= 0 || width % 2 != 0 || height % 2 != 0) {
                PcToolsState.statusMessage = "Invalid webcam dimensions ${width}x${height}."
                stopWebcam()
                return
            }

            activeSensorOrientationDeg = target.sensorOrientationDeg
            activeCameraIsFront = target.isFront
            lastFrameMs = 0L
            fpsTracker.reset()
            PcToolsState.webcamFps = 0
            val openGen = cameraGeneration.incrementAndGet()
            synchronized(slotLock) {
                pendingSlot = null
            }
            val executor = ensureEncodeExecutor()

            val topIds = try {
                mgr.cameraIdList.toSet()
            } catch (_: Exception) {
                emptySet()
            }
            val openDirectly = target.cameraId in topIds
            val deviceIdToOpen = if (openDirectly) target.cameraId else (target.logicalCameraId ?: target.cameraId)
            val physicalSessionId = if (!openDirectly && target.physicalCameraId != null) {
                target.physicalCameraId
            } else {
                null
            }
            val fallbackZoomRatio = if (physicalSessionId != null) {
                computeFallbackZoomRatio(mgr, target, deviceIdToOpen)
            } else {
                null
            }
            val deviceCharacteristics = try {
                mgr.getCameraCharacteristics(deviceIdToOpen)
            } catch (_: Exception) {
                null
            }

            val thread = HandlerThread("pc-webcam-camera").apply { start() }
            val handler = Handler(thread.looper)
            cameraThread = thread
            cameraHandler = handler

            val reader = ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 3)
            reader.setOnImageAvailableListener({ ir ->
                val image = try {
                    ir.acquireLatestImage()
                } catch (_: Exception) {
                    null
                } ?: return@setOnImageAvailableListener
                try {
                    if (!PcToolsState.webcamRunning || openGen != cameraGeneration.get()) {
                        return@setOnImageAvailableListener
                    }
                    val imgW = image.width
                    val imgH = image.height
                    if (imgW <= 0 || imgH <= 0 || imgW % 2 != 0 || imgH % 2 != 0) {
                        return@setOnImageAvailableListener
                    }
                    val viewers = mjpegServer?.viewerCount ?: 0
                    val minIntervalMs = if (viewers > 0) 33L else 1000L
                    val now = System.currentTimeMillis()
                    if (lastFrameMs != 0L && now - lastFrameMs < minIntervalMs) {
                        return@setOnImageAvailableListener
                    }
                    lastFrameMs = now

                    val required = imgW * imgH * 3 / 2
                    if (producerBuf.size < required) {
                        producerBuf = ByteArray(required)
                    }
                    yuv420ToNv21Into(image, producerBuf)

                    val rotDeg = WebcamRotationResolver.resolveOutputRotationDeg(
                        mode = PcToolsState.webcamRotationMode,
                        sensorOrientationDeg = activeSensorOrientationDeg,
                        isFront = activeCameraIsFront,
                        deviceDisplayRotationDeg = currentDisplayRotationDeg()
                    )
                    val quality = WebcamQualityPolicy.jpegQualityFor(imgW, imgH)

                    var shouldSubmit = false
                    synchronized(slotLock) {
                        val existing = pendingSlot
                        if (existing != null) {
                            pendingSlot = PendingNv21Frame(producerBuf, imgW, imgH, rotDeg, quality, openGen)
                            producerBuf = existing.buf
                        } else {
                            pendingSlot = PendingNv21Frame(producerBuf, imgW, imgH, rotDeg, quality, openGen)
                            producerBuf = if (spareBuf.size >= required) spareBuf else ByteArray(required)
                            spareBuf = ByteArray(0)
                        }
                        if (!encoderBusy) {
                            encoderBusy = true
                            shouldSubmit = true
                        }
                    }

                    if (shouldSubmit) {
                        try {
                            executor.execute { drainEncodeLoop() }
                        } catch (_: Exception) {
                            synchronized(slotLock) { encoderBusy = false }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    image.close()
                }
            }, handler)
            imageReader = reader

            mgr.openCamera(deviceIdToOpen, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (openGen != cameraGeneration.get() || !PcToolsState.webcamRunning) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    createCaptureSession(
                        camera = camera,
                        reader = reader,
                        handler = handler,
                        characteristics = deviceCharacteristics,
                        physicalCameraId = physicalSessionId,
                        fallbackZoomRatio = fallbackZoomRatio,
                        openGen = openGen
                    )
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (cameraDevice === camera) cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (cameraDevice === camera) cameraDevice = null
                    PcToolsState.statusMessage = "Camera error ($error)."
                }
            }, handler)
        } catch (e: Exception) {
            PcToolsState.statusMessage = "Could not open camera: ${e.message}"
            stopWebcam()
        }
    }

    private fun drainEncodeLoop() {
        while (true) {
            val frame: PendingNv21Frame?
            synchronized(slotLock) {
                val pending = pendingSlot
                if (pending == null) {
                    encoderBusy = false
                    return
                }
                pendingSlot = null
                spareBuf = encodingBuf
                encodingBuf = pending.buf
                frame = pending
            }
            if (frame == null) continue
            if (!PcToolsState.webcamRunning || frame.generation != cameraGeneration.get()) continue

            try {
                val required = frame.width * frame.height * 3 / 2
                val outW: Int
                val outH: Int
                val encodeSrc: ByteArray
                if (frame.rotationDeg == 0) {
                    encodeSrc = frame.buf
                    outW = frame.width
                    outH = frame.height
                } else {
                    if (rotatedBuf.size < required) {
                        rotatedBuf = ByteArray(required)
                    }
                    val dims = Nv21Transform.rotateNv21(
                        src = frame.buf,
                        dst = rotatedBuf,
                        width = frame.width,
                        height = frame.height,
                        rotationDeg = frame.rotationDeg
                    )
                    outW = dims.first
                    outH = dims.second
                    encodeSrc = rotatedBuf
                }

                jpegOut.reset()
                YuvImage(encodeSrc, ImageFormat.NV21, outW, outH, null)
                    .compressToJpeg(Rect(0, 0, outW, outH), frame.quality, jpegOut)
                val jpeg = jpegOut.toByteArray()

                if (PcToolsState.webcamRunning && frame.generation == cameraGeneration.get()) {
                    mjpegServer?.publishFrame(jpeg)
                    PcToolsState.webcamFps = fpsTracker.onFrame().roundToInt()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun buildPreviewRequest(
        camera: CameraDevice,
        reader: ImageReader,
        characteristics: CameraCharacteristics?,
        zoomRatio: Float?
    ): CaptureRequest.Builder =
        camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(reader.surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            if (PcToolsState.torchOn && !PcToolsState.frontCamera) {
                set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
            }
            if (zoomRatio != null && characteristics != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                applyClampedZoomRatioR(this, characteristics, zoomRatio)
            }
        }

    private fun createCaptureSession(
        camera: CameraDevice,
        reader: ImageReader,
        handler: Handler,
        characteristics: CameraCharacteristics?,
        physicalCameraId: String?,
        fallbackZoomRatio: Float?,
        openGen: Long
    ) {
        if (physicalCameraId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            createPhysicalCaptureSessionP(
                camera = camera,
                reader = reader,
                handler = handler,
                characteristics = characteristics,
                physicalCameraId = physicalCameraId,
                fallbackZoomRatio = fallbackZoomRatio,
                openGen = openGen
            )
            return
        }
        createStandardCaptureSession(camera, reader, handler, characteristics, zoomRatio = null, openGen = openGen)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun createPhysicalCaptureSessionP(
        camera: CameraDevice,
        reader: ImageReader,
        handler: Handler,
        characteristics: CameraCharacteristics?,
        physicalCameraId: String,
        fallbackZoomRatio: Float?,
        openGen: Long
    ) {
        try {
            val req = buildPreviewRequest(camera, reader, characteristics, zoomRatio = null)
            val outputConfig = OutputConfiguration(reader.surface).apply {
                setPhysicalCameraId(physicalCameraId)
            }
            val sessionConfig = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                listOf(outputConfig),
                { command -> handler.post(command) },
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (openGen != cameraGeneration.get() || !PcToolsState.webcamRunning) {
                            session.close()
                            return
                        }
                        captureSession = session
                        try {
                            session.setRepeatingRequest(req.build(), null, handler)
                        } catch (e: Exception) {
                            PcToolsState.statusMessage = "Camera stream failed: ${e.message}"
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        if (openGen != cameraGeneration.get() || !PcToolsState.webcamRunning) return
                        createStandardCaptureSession(
                            camera = camera,
                            reader = reader,
                            handler = handler,
                            characteristics = characteristics,
                            zoomRatio = fallbackZoomRatio,
                            openGen = openGen
                        )
                    }
                }
            )
            camera.createCaptureSession(sessionConfig)
        } catch (_: Exception) {
            if (openGen == cameraGeneration.get() && PcToolsState.webcamRunning) {
                createStandardCaptureSession(
                    camera = camera,
                    reader = reader,
                    handler = handler,
                    characteristics = characteristics,
                    zoomRatio = fallbackZoomRatio,
                    openGen = openGen
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun createStandardCaptureSession(
        camera: CameraDevice,
        reader: ImageReader,
        handler: Handler,
        characteristics: CameraCharacteristics?,
        zoomRatio: Float?,
        openGen: Long
    ) {
        try {
            val req = buildPreviewRequest(camera, reader, characteristics, zoomRatio)
            camera.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (openGen != cameraGeneration.get() || !PcToolsState.webcamRunning) {
                        session.close()
                        return
                    }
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
        cameraGeneration.incrementAndGet()
        synchronized(slotLock) {
            pendingSlot = null
        }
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
        cameraGeneration.incrementAndGet()
        synchronized(slotLock) {
            pendingSlot = null
            encoderBusy = false
        }
        closeCameraOnly()
        try {
            encodeExecutor?.shutdownNow()
            encodeExecutor?.awaitTermination(150, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
        }
        encodeExecutor = null
        fpsTracker.reset()
        PcToolsState.webcamFps = 0
        PcToolsState.webcamRunning = false
        webcamAudioStreamer?.stop()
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
        val rxDir = File(cacheDir, "shared/received").apply { mkdirs() }
        val rx = AndroidInputReceiver(
            port = WifiInputConfig.DEFAULT_PORT,
            deviceNameProvider = { Build.MODEL ?: "Android Phone" },
            pinProvider = { PcToolsState.inputReceiverPin },
            sinkProvider = { RemoteInputAccessibilityService.instance },
            onNotice = { PcToolsState.statusMessage = it },
            onError = { PcToolsState.statusMessage = it },
            onClipboardSet = { msg ->
                if (msg.mime.startsWith("image/") && msg.imageBase64.isNotEmpty()) {
                    val bytes = ClipboardImageCodec.decodeBase64(msg.imageBase64)
                    if (bytes != null && bytes.isNotEmpty()) {
                        WebHubClipboardStore.setImage(bytes, msg.mime, "Peer")
                        AndroidClipboardBridge.writeImageBytes(this, bytes, msg.mime)
                        PcToolsState.statusMessage = "Received screenshot from peer"
                        WifiInputMessage.CommandResultMsg(true, "clipboard_set", "Image synced")
                    } else {
                        WifiInputMessage.CommandResultMsg(false, "clipboard_set", "Invalid image payload")
                    }
                } else {
                    WebHubClipboardStore.setText(msg.text, "Peer")
                    AndroidClipboardBridge.writeText(this, "Deckora", msg.text)
                    PcToolsState.statusMessage = "Received clipboard text from peer"
                    WifiInputMessage.CommandResultMsg(true, "clipboard_set", "Text synced")
                }
            },
            onClipboardGet = { req ->
                val kind = req.kind.lowercase()
                if (kind == "image") {
                    val imgBytes = AndroidClipboardBridge.readImageBytes(this)
                        ?: WebHubClipboardStore.snapshot().takeIf { it.hasImage }?.imageBytes
                    if (imgBytes != null && ClipboardSyncPlanner.isWithinNdjsonImageLimit(imgBytes.size)) {
                        WifiInputMessage.ClipboardData(
                            ok = true,
                            mime = "image/jpeg",
                            imageBase64 = Base64.getEncoder().encodeToString(imgBytes),
                            source = Build.MODEL ?: "Android Phone",
                            timestampMs = System.currentTimeMillis()
                        )
                    } else {
                        WifiInputMessage.ClipboardData(
                            ok = false,
                            error = AndroidClipboardBridge.BACKGROUND_CLIPBOARD_ERROR
                        )
                    }
                } else {
                    val textRes = AndroidClipboardBridge.readText(this)
                    val text = textRes.getOrNull() ?: WebHubClipboardStore.snapshot().takeIf { it.hasText }?.text
                    if (!text.isNullOrEmpty()) {
                        WifiInputMessage.ClipboardData(
                            ok = true,
                            mime = "text/plain",
                            text = text,
                            source = Build.MODEL ?: "Android Phone",
                            timestampMs = System.currentTimeMillis()
                        )
                    } else {
                        WifiInputMessage.ClipboardData(
                            ok = false,
                            error = textRes.exceptionOrNull()?.message ?: AndroidClipboardBridge.BACKGROUND_CLIPBOARD_ERROR
                        )
                    }
                }
            },
            onScreenshotGet = {
                val snap = WebHubClipboardStore.snapshot()
                val imgBytes = if (snap.hasImage) snap.imageBytes else AndroidClipboardBridge.readImageBytes(this)
                if (imgBytes != null && ClipboardSyncPlanner.isWithinNdjsonImageLimit(imgBytes.size)) {
                    WifiInputMessage.ClipboardData(
                        ok = true,
                        mime = snap.mime.takeIf { it.startsWith("image/") } ?: "image/jpeg",
                        imageBase64 = Base64.getEncoder().encodeToString(imgBytes),
                        source = Build.MODEL ?: "Android Phone",
                        timestampMs = System.currentTimeMillis()
                    )
                } else {
                    WifiInputMessage.ClipboardData(
                        ok = false,
                        error = "No screenshot staged on target phone yet."
                    )
                }
            },
            onFileOffer = { offer ->
                val cleanName = FileTransferProtocol.sanitizeFileName(offer.fileName)
                val tmp = File(rxDir, ".ndjson_${offer.transferId}_$cleanName")
                if (!FileTransferProtocol.isPathInsideDir(rxDir, tmp)) {
                    WifiInputMessage.FileAccept(offer.transferId, accepted = false, streamPort = 0, reason = "Invalid filename")
                } else {
                    try {
                        pendingNdjsonFiles.remove(offer.transferId)?.let { stale ->
                            try { stale.stream.close() } catch (_: Exception) {}
                            stale.tempFile.delete()
                        }
                        pendingNdjsonFiles[offer.transferId] = PendingNdjsonFile(
                            fileName = cleanName,
                            mimeType = offer.mimeType,
                            expectedSha256 = offer.sha256,
                            tempFile = tmp,
                            stream = FileOutputStream(tmp)
                        )
                        WifiInputMessage.FileAccept(
                            transferId = offer.transferId,
                            accepted = true,
                            streamPort = if (PcToolsState.fileReceiverRunning) PcToolsState.fileReceiverPort else FileTransferProtocol.DEFAULT_PORT
                        )
                    } catch (e: Exception) {
                        WifiInputMessage.FileAccept(offer.transferId, accepted = false, streamPort = 0, reason = e.message ?: "IO error")
                    }
                }
            },
            onFileChunk = { chunk ->
                val pending = pendingNdjsonFiles[chunk.transferId] ?: return@AndroidInputReceiver
                try {
                    val bytes = Base64.getDecoder().decode(chunk.dataBase64)
                    pending.stream.write(bytes)
                } catch (_: Exception) {
                }
            },
            onFileComplete = { complete ->
                val pending = pendingNdjsonFiles.remove(complete.transferId)
                if (pending == null) {
                    WifiInputMessage.FileComplete(complete.transferId, ok = false, error = "Unknown transferId")
                } else {
                    try {
                        pending.stream.flush()
                        pending.stream.close()
                        val sha = FileTransferProtocol.sha256Hex(pending.tempFile)
                        if (pending.expectedSha256.isNotBlank() && !sha.equals(pending.expectedSha256, ignoreCase = true)) {
                            pending.tempFile.delete()
                            WifiInputMessage.FileComplete(complete.transferId, ok = false, sha256 = sha, error = "SHA-256 mismatch")
                        } else {
                            val dest = FileTransferProtocol.uniqueDestinationFile(rxDir, pending.fileName)
                            if (!pending.tempFile.renameTo(dest)) {
                                pending.tempFile.copyTo(dest, overwrite = true)
                                pending.tempFile.delete()
                            }
                            WebHubFileRegistry.stageFile(dest, rxDir, dest.name, pending.mimeType, sha, isReceived = true)
                            PcToolsState.lastReceivedFileName = dest.name
                            PcToolsState.statusMessage = "Received ${dest.name}"
                            WifiInputMessage.FileComplete(complete.transferId, ok = true, sha256 = sha)
                        }
                    } catch (e: Exception) {
                        pending.tempFile.delete()
                        WifiInputMessage.FileComplete(complete.transferId, ok = false, error = e.message ?: "Finalize failed")
                    }
                }
            },
            onTransferAborted = { transferId ->
                pendingNdjsonFiles.remove(transferId)?.let { pending ->
                    try { pending.stream.close() } catch (_: Exception) {}
                    pending.tempFile.delete()
                }
            }
        )
        if (rx.start()) {
            inputReceiver = rx
            PcToolsState.inputReceiverPort = rx.actualPort
            PcToolsState.inputReceiverRunning = true
            PcToolsState.statusMessage = if (RemoteInputAccessibilityService.instance != null) {
                "Android Input Receiver listening on TCP ${rx.actualPort}"
            } else {
                "Input Receiver listening on TCP ${rx.actualPort}. Enable 'Deckora input receiver' in Accessibility settings."
            }
            promoteForeground()
        }
    }

    private fun stopInputReceiverInternal() {
        inputReceiver?.stop()
        inputReceiver = null
        pendingNdjsonFiles.values.forEach { pending ->
            try { pending.stream.close() } catch (_: Exception) {}
            pending.tempFile.delete()
        }
        pendingNdjsonFiles.clear()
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
        if (PcToolsState.webHubRunning && !PcToolsState.webcamRunning) parts.add("Web Hub :${MjpegHttpServer.DEFAULT_PORT}")
        if (PcToolsState.fileReceiverRunning) parts.add("File Rx :${PcToolsState.fileReceiverPort}")
        if (PcToolsState.speakerRunning) parts.add("Speaker UDP:${WifiAudioConfig.DEFAULT_PORT}")
        if (PcToolsState.btSpeakerRunning) parts.add("BT Speaker")
        if (PcToolsState.audioSenderRunning) parts.add("Audio -> ${PcToolsState.audioTransport.label}")
        else if (btAudioConnecting) parts.add("Audio -> Connecting Bluetooth")
        if (PcToolsState.inputReceiverRunning) parts.add("Input TCP:${PcToolsState.inputReceiverPort}")
        val summary = parts.joinToString(" · ").ifEmpty { "Active" }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Deckora PC Tools active")
            .setContentText(summary)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Stop all", stopIntent)
            .build()
    }
}
