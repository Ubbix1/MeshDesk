package com.example.host

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.MeshDeskContainer
import com.example.network.PendingIncomingRequest
import com.example.network.StreamQualityPreset
import com.example.network.TailscaleInterfaceScanner
import com.example.network.WireProtocol
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RemoteHostService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val isStopping = AtomicBoolean(false)

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var h264Encoder: MediaCodec? = null
    private var h264InputSurface: Surface? = null
    @Volatile
    private var cachedCodecConfigNal: ByteArray? = null
    private var h264EncodedWidth = 0
    private var h264EncodedHeight = 0
    private var wakeLock: PowerManager.WakeLock? = null

    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var statusObserverJob: Job? = null
    private var incomingObserverJob: Job? = null
    private var networkRebindJob: Job? = null
    private var displayManager: DisplayManager? = null
    private var activeBoundIp: String? = null
    private var activeBoundPort: Int = WireProtocol.DEFAULT_PORT

    private var reusablePaddedBitmap: Bitmap? = null
    private var reusableCroppedBitmap: Bitmap? = null
    private val frameBufferStream = ByteArrayOutputStream(64 * 1024)

    private var lastFrameSentMs = 0L
    private var baseWidth = 1080
    private var baseHeight = 1920
    private var densityDpi = 320
    @Volatile
    private var activePreset = StreamQualityPreset.BALANCED

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY || isStopping.get()) return
            val (w, h, dpi) = queryDisplayMetrics()
            if (w != baseWidth || h != baseHeight || dpi != densityDpi) {
                baseWidth = w
                baseHeight = h
                densityDpi = dpi
                MeshDeskContainer.get(applicationContext).updateHostScreenDimensions(w, h)
                captureHandler?.post { rebuildVirtualDisplay() }
            }
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            if (!isStopping.get()) {
                MeshDeskContainer.get(applicationContext).serverHost.notifyNotice(
                    "Screen sharing stopped by system"
                )
            }
            stopHostingAndSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 0 && height > 0 && (width != baseWidth || height != baseHeight)) {
                baseWidth = width
                baseHeight = height
                MeshDeskContainer.get(applicationContext).updateHostScreenDimensions(width, height)
                captureHandler?.post { rebuildVirtualDisplay() }
            }
        }

        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopHostingAndSelf()
                return START_NOT_STICKY
            }
            ACTION_ACCEPT_INCOMING -> {
                val container = MeshDeskContainer.get(applicationContext)
                val touchAllowed = RemoteInputAccessibilityService.isRunning.value
                val clipboardAllowed = container.defaultAllowClipboard()
                container.serverHost.resolveIncomingRequest(
                    accepted = true,
                    allowTouch = touchAllowed,
                    allowClipboard = clipboardAllowed,
                )
                cancelIncomingRequestNotification()
                return START_NOT_STICKY
            }
            ACTION_DECLINE_INCOMING -> {
                val container = MeshDeskContainer.get(applicationContext)
                container.serverHost.resolveIncomingRequest(
                    accepted = false,
                    allowTouch = false,
                    allowClipboard = false,
                )
                cancelIncomingRequestNotification()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                isStopping.set(false)
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                val port = intent.getIntExtra(EXTRA_PORT, WireProtocol.DEFAULT_PORT)

                val notification = buildNotification(
                    text = getString(R.string.host_notification_waiting, port)
                )
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    stopHostingAndSelf()
                    return START_NOT_STICKY
                }

                startProjectionAndServerAsync(resultCode, resultData, port)
            }
        }
        return START_NOT_STICKY
    }

    private fun startProjectionAndServerAsync(resultCode: Int, data: Intent, requestedPort: Int) {
        serviceScope.launch {
            val container = MeshDeskContainer.get(applicationContext)
            val (settings, network) = withContext(Dispatchers.IO) {
                val refreshed = container.refreshSettingsSnapshot()
                val scan = TailscaleInterfaceScanner.scan(applicationContext)
                refreshed to scan
            }
            if (isStopping.get()) return@launch

            val effectivePort = settings.listenPort.takeIf { it in 1024..65535 } ?: requestedPort
            if (!network.isTailscaleReady || network.tailscaleIp == null) {
                container.serverHost.notifyNotice("Tailscale VPN is disconnected. Connect Tailscale before hosting.")
                stopHostingAndSelf()
                return@launch
            }

            activePreset = settings.defaultQuality
            container.onHostQualityChangeListener = { newPreset ->
                if (newPreset != activePreset) {
                    activePreset = newPreset
                    captureHandler?.post { rebuildVirtualDisplay() }
                }
            }

            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull() ?: run {
                stopHostingAndSelf()
                return@launch
            }
            mediaProjection = projection

            val thread = HandlerThread("MeshDeskCapture").apply { start() }
            captureThread = thread
            val handler = Handler(thread.looper)
            captureHandler = handler

            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MeshDesk:HostStreamLock")?.apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }

            val (w, h, dpi) = queryDisplayMetrics()
            baseWidth = w
            baseHeight = h
            densityDpi = dpi
            container.updateHostScreenDimensions(w, h)

            projection.registerCallback(projectionCallback, handler)
            displayManager?.registerDisplayListener(displayListener, handler)
            container.serverHost.onIdrSyncRequested = {
                handler.post {
                    runCatching {
                        h264Encoder?.setParameters(
                            Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }
                        )
                    }
                }
            }
            container.serverHost.onPeerAuthorizedListener = {
                handler.post {
                    val cfg = cachedCodecConfigNal
                    if (cfg != null && h264EncodedWidth > 0 && h264EncodedHeight > 0) {
                        container.serverHost.sendH264NalAsync(
                            width = h264EncodedWidth,
                            height = h264EncodedHeight,
                            flags = MediaCodec.BUFFER_FLAG_CODEC_CONFIG,
                            presentationTimeUs = System.nanoTime() / 1000L,
                            nalBytes = cfg,
                            isEssential = true,
                        )
                    }
                    runCatching {
                        h264Encoder?.setParameters(
                            Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }
                        )
                    }
                }
            }
            rebuildVirtualDisplay()

            activeBoundIp = network.tailscaleIp
            activeBoundPort = effectivePort
            container.serverHost.start(port = effectivePort, bindIp = network.tailscaleIp, tailscaleOnly = true)
            _isHosting.value = true

            startServiceObservers(container)
        }
    }

    private fun startServiceObservers(container: MeshDeskContainer) {
        statusObserverJob?.cancel()
        statusObserverJob = serviceScope.launch {
            container.serverHost.hostStatus.collectLatest { status ->
                val text = when {
                    status.activePeerName != null -> getString(
                        R.string.host_notification_streaming,
                        status.activePeerName,
                        status.activePeerIp ?: ""
                    )
                    !status.isListening -> getString(R.string.host_notification_paused_tailscale)
                    else -> getString(R.string.host_notification_waiting, status.port)
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification(text))
            }
        }

        incomingObserverJob?.cancel()
        incomingObserverJob = serviceScope.launch {
            container.serverHost.pendingIncoming.collectLatest { req ->
                if (req == null) {
                    cancelIncomingRequestNotification()
                } else {
                    postIncomingRequestNotification(req)
                }
            }
        }

        networkRebindJob?.cancel()
        networkRebindJob = serviceScope.launch {
            combine(
                TailscaleInterfaceScanner.observeNetworkChanges(applicationContext),
                container.settingsStore.settingsFlow,
            ) { snapshot, latestSettings ->
                snapshot.tailscaleIp to latestSettings.listenPort
            }.collectLatest { (tailscaleIp, listenPort) ->
                if (isStopping.get()) return@collectLatest
                if (tailscaleIp == null) {
                    if (container.serverHost.hostStatus.value.isListening) {
                        activeBoundIp = null
                        container.serverHost.stop()
                        container.serverHost.notifyNotice(
                            "Tailscale VPN disconnected — host listener paused until mesh returns"
                        )
                    }
                    return@collectLatest
                }

                val currentlyListening = container.serverHost.hostStatus.value.isListening
                if (!currentlyListening || tailscaleIp != activeBoundIp || listenPort != activeBoundPort) {
                    val wasConfigured = activeBoundIp != null
                    activeBoundIp = tailscaleIp
                    activeBoundPort = listenPort
                    withContext(Dispatchers.IO) {
                        container.serverHost.restartListener(
                            port = listenPort,
                            bindIp = tailscaleIp,
                            tailscaleOnly = true,
                        )
                    }
                    if (wasConfigured) {
                        container.serverHost.notifyNotice(
                            "Host endpoint rebound to $tailscaleIp:$listenPort"
                        )
                    }
                }
            }
        }
    }

    private fun rebuildVirtualDisplay() {
        val projection = mediaProjection ?: return
        val handler = captureHandler ?: return
        if (isStopping.get()) return

        releaseCapturePipelines()

        val scale = activePreset.scaleFactor
        val targetW = (((baseWidth * scale).roundToInt().coerceAtLeast(368) + 15) / 16) * 16
        val targetH = (((baseHeight * scale).roundToInt().coerceAtLeast(480) + 15) / 16) * 16

        if (tryStartH264VirtualDisplay(projection, handler, targetW, targetH)) {
            return
        }

        // Automatic fallback to ImageReader + JPEG if hardware H.264 surface fails
        startJpegFallbackVirtualDisplay(projection, handler, targetW, targetH)
    }

    private fun tryStartH264VirtualDisplay(
        projection: MediaProjection,
        handler: Handler,
        targetW: Int,
        targetH: Int,
    ): Boolean {
        return runCatching {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, targetW, targetH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, activePreset.h264BitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, activePreset.h264Fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val container = MeshDeskContainer.get(applicationContext)

            codec.setCallback(
                object : MediaCodec.Callback() {
                    override fun onInputBufferAvailable(mc: MediaCodec, index: Int) = Unit

                    override fun onOutputBufferAvailable(
                        mc: MediaCodec,
                        index: Int,
                        info: MediaCodec.BufferInfo,
                    ) {
                        if (isStopping.get()) {
                            runCatching { mc.releaseOutputBuffer(index, false) }
                            return
                        }
                        try {
                            val outBuf = mc.getOutputBuffer(index)
                            if (outBuf != null && info.size > 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size)
                                outBuf.get(bytes)

                                val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                                if (isConfig) {
                                    cachedCodecConfigNal = bytes
                                }
                                if (container.serverHost.hostStatus.value.activePeerName != null) {
                                    container.serverHost.sendH264NalAsync(
                                        width = targetW,
                                        height = targetH,
                                        flags = info.flags,
                                        presentationTimeUs = info.presentationTimeUs,
                                        nalBytes = bytes,
                                        isEssential = isConfig || isKey,
                                    )
                                }
                            }
                        } catch (_: Throwable) {
                            // Ignore transient codec release race
                        } finally {
                            runCatching { mc.releaseOutputBuffer(index, false) }
                        }
                    }

                    override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
                        if (!isStopping.get()) {
                            handler.post {
                                releaseCapturePipelines()
                                startJpegFallbackVirtualDisplay(projection, handler, targetW, targetH)
                            }
                        }
                    }

                    override fun onOutputFormatChanged(mc: MediaCodec, format: MediaFormat) = Unit
                },
                handler
            )
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inputSurface = codec.createInputSurface()
            codec.start()

            h264Encoder = codec
            h264InputSurface = inputSurface
            h264EncodedWidth = targetW
            h264EncodedHeight = targetH
            cachedCodecConfigNal = null

            virtualDisplay = projection.createVirtualDisplay(
                "MeshDeskScreenH264",
                targetW,
                targetH,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface,
                null,
                handler
            )
            true
        }.onFailure {
            releaseCapturePipelines()
        }.getOrDefault(false)
    }

    private fun startJpegFallbackVirtualDisplay(
        projection: MediaProjection,
        handler: Handler,
        targetW: Int,
        targetH: Int,
    ) {
        val reader = ImageReader.newInstance(targetW, targetH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val container = MeshDeskContainer.get(applicationContext)
        reader.setOnImageAvailableListener({ r ->
            if (isStopping.get()) return@setOnImageAvailableListener
            val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                if (container.serverHost.hostStatus.value.activePeerName == null) {
                    return@setOnImageAvailableListener
                }
                val now = System.currentTimeMillis()
                val minIntervalMs = (1000L / activePreset.targetFps).coerceAtLeast(25L)
                if (now - lastFrameSentMs < minIntervalMs) {
                    return@setOnImageAvailableListener
                }
                lastFrameSentMs = now

                val plane = img.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * targetW
                val paddedWidth = targetW + rowPadding / pixelStride

                val padded = ensurePaddedBitmap(paddedWidth, targetH)
                padded.copyPixelsFromBuffer(buffer)

                val frameBitmap = if (paddedWidth != targetW) {
                    val cropped = ensureCroppedBitmap(targetW, targetH)
                    android.graphics.Canvas(cropped).drawBitmap(
                        padded,
                        android.graphics.Rect(0, 0, targetW, targetH),
                        android.graphics.Rect(0, 0, targetW, targetH),
                        null
                    )
                    cropped
                } else {
                    padded
                }

                frameBufferStream.reset()
                frameBitmap.compress(Bitmap.CompressFormat.JPEG, activePreset.jpegQuality, frameBufferStream)

                container.serverHost.sendFrameAsync(
                    width = targetW,
                    height = targetH,
                    rotation = 0,
                    jpegBytes = frameBufferStream.toByteArray()
                )
            } catch (_: Throwable) {
                // Ignore transient frame errors during virtual display resize/teardown
            } finally {
                runCatching { img.close() }
            }
        }, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "MeshDeskScreen",
            targetW,
            targetH,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    private fun releaseCapturePipelines() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { h264Encoder?.stop() }
        runCatching { h264Encoder?.release() }
        h264Encoder = null
        runCatching { h264InputSurface?.release() }
        h264InputSurface = null
        cachedCodecConfigNal = null
        runCatching { imageReader?.setOnImageAvailableListener(null, null) }
        runCatching { imageReader?.close() }
        imageReader = null
    }

    private fun ensurePaddedBitmap(width: Int, height: Int): Bitmap {
        val current = reusablePaddedBitmap
        if (current != null && !current.isRecycled && current.width == width && current.height == height) {
            return current
        }
        current?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            reusablePaddedBitmap = it
        }
    }

    private fun ensureCroppedBitmap(width: Int, height: Int): Bitmap {
        val current = reusableCroppedBitmap
        if (current != null && !current.isRecycled && current.width == width && current.height == height) {
            return current
        }
        current?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            reusableCroppedBitmap = it
        }
    }

    private fun queryDisplayMetrics(): Triple<Int, Int, Int> {
        val dpi = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val bounds = wm.maximumWindowMetrics.bounds
            Triple(bounds.width().coerceAtLeast(720), bounds.height().coerceAtLeast(1280), dpi)
        } else {
            val dm = resources.displayMetrics
            Triple(dm.widthPixels.coerceAtLeast(720), dm.heightPixels.coerceAtLeast(1280), dpi)
        }
    }

    private fun stopHostingAndSelf() {
        if (!isStopping.compareAndSet(false, true)) return
        _isHosting.value = false
        statusObserverJob?.cancel()
        incomingObserverJob?.cancel()
        networkRebindJob?.cancel()
        activeBoundIp = null
        cancelIncomingRequestNotification()
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        val container = MeshDeskContainer.get(applicationContext)
        container.serverHost.onPeerAuthorizedListener = null
        container.serverHost.onIdrSyncRequested = null
        runCatching { container.serverHost.stop() }
        releaseCapturePipelines()
        runCatching {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        }
        mediaProjection = null
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching { reusablePaddedBitmap?.recycle() }
        reusablePaddedBitmap = null
        runCatching { reusableCroppedBitmap?.recycle() }
        reusableCroppedBitmap = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopHostingAndSelf()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val statusChannel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.host_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.host_notification_channel_desc)
        }
        val incomingChannel = NotificationChannel(
            INCOMING_CHANNEL_ID,
            getString(R.string.incoming_notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.incoming_notification_channel_desc)
            enableVibration(true)
        }
        nm.createNotificationChannel(statusChannel)
        nm.createNotificationChannel(incomingChannel)
    }

    private fun postIncomingRequestNotification(req: PendingIncomingRequest) {
        val openIntent = PendingIntent.getActivity(
            this,
            200,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val acceptIntent = PendingIntent.getService(
            this,
            201,
            Intent(this, RemoteHostService::class.java).apply { action = ACTION_ACCEPT_INCOMING },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val declineIntent = PendingIntent.getService(
            this,
            202,
            Intent(this, RemoteHostService::class.java).apply { action = ACTION_DECLINE_INCOMING },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, INCOMING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(getString(R.string.incoming_notification_title))
            .setContentText(
                getString(R.string.incoming_notification_body, req.clientName, req.clientIp)
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_menu_send,
                getString(R.string.action_accept_incoming),
                acceptIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.action_decline_incoming),
                declineIntent
            )
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(INCOMING_NOTIFICATION_ID, notification)
    }

    private fun cancelIncomingRequestNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(INCOMING_NOTIFICATION_ID)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, RemoteHostService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.host_notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.action_stop_sharing),
                stopIntent
            )
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.host.ACTION_START"
        const val ACTION_STOP = "com.example.host.ACTION_STOP"
        const val ACTION_ACCEPT_INCOMING = "com.example.host.ACTION_ACCEPT_INCOMING"
        const val ACTION_DECLINE_INCOMING = "com.example.host.ACTION_DECLINE_INCOMING"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_PORT = "port"

        private const val CHANNEL_ID = "meshdesk_host_channel"
        private const val INCOMING_CHANNEL_ID = "meshdesk_incoming_requests_channel"
        private const val NOTIFICATION_ID = 4201
        private const val INCOMING_NOTIFICATION_ID = 4202

        private val _isHosting = MutableStateFlow(false)
        val isHosting: StateFlow<Boolean> = _isHosting.asStateFlow()

        fun startIntent(context: Context, resultCode: Int, data: Intent, port: Int): Intent =
            Intent(context, RemoteHostService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
                putExtra(EXTRA_PORT, port)
            }

        fun stopIntent(context: Context): Intent =
            Intent(context, RemoteHostService::class.java).apply {
                action = ACTION_STOP
            }
    }
}
