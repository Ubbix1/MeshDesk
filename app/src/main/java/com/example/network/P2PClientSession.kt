package com.example.network

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import com.example.security.CryptoAuth
import com.example.security.SessionCryptoBox
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ClientConnectionState {
    data object Idle : ClientConnectionState
    data class Connecting(val targetHost: String, val port: Int) : ClientConnectionState
    data class AwaitingAuth(
        val targetHost: String,
        val port: Int,
        val challenge: AuthChallengePacket,
        val hostFingerprint: String = "",
    ) : ClientConnectionState
    data class WaitingHostApproval(val hostName: String) : ClientConnectionState
    data class Connected(
        val hostName: String,
        val hostDeskId: String,
        val targetHost: String,
        val allowTouch: Boolean,
        val allowClipboard: Boolean,
        val e2eEncrypted: Boolean = false,
        val hostFingerprint: String = "",
    ) : ClientConnectionState
    data class Reconnecting(
        val hostName: String,
        val hostDeskId: String,
        val targetHost: String,
        val allowTouch: Boolean,
        val allowClipboard: Boolean,
        val e2eEncrypted: Boolean,
        val attempt: Int,
        val maxAttempts: Int,
    ) : ClientConnectionState
    data class Error(val message: String) : ClientConnectionState
}

data class RemoteScreenFrame(
    val bitmap: Bitmap,
    val width: Int,
    val height: Int,
    val timestampMs: Long,
    val frameSequence: Long = 0L,
)

data class SessionTelemetry(
    val rttMs: Long = 0L,
    val fps: Int = 0,
    val kbps: Int = 0,
    val framesReceived: Long = 0L,
    val qualityPreset: StreamQualityPreset = StreamQualityPreset.BALANCED,
    val autoAdaptiveQuality: Boolean = true,
    val codecLabel: String = "JPEG",
)

data class ClientSessionLogEvent(
    val hostName: String,
    val targetHost: String,
    val authMethod: String,
    val startedAtMs: Long,
    val durationSeconds: Long,
    val avgRttMs: Long,
    val outcome: String,
)

private data class ResumeContext(
    val host: String,
    val port: Int,
    val hostName: String,
    val hostDeskId: String,
    val hostFingerprint: String,
    val clientName: String,
    val clientDeskId: String,
    val initialMode: AuthMode,
    val initialSecret: String,
    val reconnectTokenHex: String,
    val allowTouch: Boolean,
    val allowClipboard: Boolean,
    val e2eEncrypted: Boolean,
)

class P2PClientSession {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val decodeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MeshDeskH264Decoder").apply { isDaemon = true }
    }
    private val decodeDispatcher = decodeExecutor.asCoroutineDispatcher()

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null
    private var sessionCryptoBox: SessionCryptoBox? = null
    private var readerJob: Job? = null
    private var writerJob: Job? = null
    private var heartbeatJob: Job? = null
    private var decodeJob: Job? = null
    private var reconnectJob: Job? = null
    private var outboundChannel: Channel<Pair<PacketType, ByteArray>>? = null
    private var inboundH264Channel: Channel<H264NalPacket>? = null
    private var activeChallenge: AuthChallengePacket? = null
    private var activeHostFingerprint: String = ""
    private var expectedHostFingerprint: String? = null
    private var currentHost: String = ""
    private var currentPort: Int = WireProtocol.DEFAULT_PORT
    private var activeSessionStartMs: Long = 0L
    private var activeAuthMethodLabel: String = "PIN"
    private var rttAccumulatorMs: Long = 0L
    private var rttSampleCount: Long = 0L
    @Volatile
    private var resumeContext: ResumeContext? = null
    private val isUserDisconnecting = AtomicBoolean(false)
    private val frameSequenceCounter = AtomicLong(0L)
    private var highRttStreak = 0
    private var lowRttStreak = 0

    private val h264Decoder = H264SurfaceDecoder(
        onRequestIdrSync = {
            outboundChannel?.trySend(PacketType.IDR_SYNC_REQUEST to ByteArray(0))
        }
    )

    private val _connectionState = MutableStateFlow<ClientConnectionState>(ClientConnectionState.Idle)
    val connectionState: StateFlow<ClientConnectionState> = _connectionState.asStateFlow()

    private val _remoteFrame = MutableStateFlow<RemoteScreenFrame?>(null)
    val remoteFrame: StateFlow<RemoteScreenFrame?> = _remoteFrame.asStateFlow()

    private val _h264Dimensions = MutableStateFlow<Pair<Int, Int>?>(null)
    val h264Dimensions: StateFlow<Pair<Int, Int>?> = _h264Dimensions.asStateFlow()

    private val _telemetry = MutableStateFlow(SessionTelemetry())
    val telemetry: StateFlow<SessionTelemetry> = _telemetry.asStateFlow()

    private val _incomingClipboard = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val incomingClipboard: SharedFlow<String> = _incomingClipboard.asSharedFlow()

    private val _sessionClosedEvent = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val sessionClosedEvent: SharedFlow<String> = _sessionClosedEvent.asSharedFlow()

    private val _sessionFinishedLog = MutableSharedFlow<ClientSessionLogEvent>(extraBufferCapacity = 8)
    val sessionFinishedLog: SharedFlow<ClientSessionLogEvent> = _sessionFinishedLog.asSharedFlow()

    fun attachH264Surface(surface: Surface?) {
        h264Decoder.attachSurface(surface)
    }

    fun detachH264Surface(surface: Surface) {
        h264Decoder.detachSurface(surface)
    }

    suspend fun connect(
        host: String,
        port: Int = WireProtocol.DEFAULT_PORT,
        expectedFingerprint: String? = null,
    ) {
        disconnect(silent = true)
        isUserDisconnecting.set(false)
        currentHost = host.trim()
        currentPort = port
        expectedHostFingerprint = expectedFingerprint?.takeIf { it.isNotBlank() }
        activeSessionStartMs = System.currentTimeMillis()
        rttAccumulatorMs = 0L
        rttSampleCount = 0L
        _connectionState.value = ClientConnectionState.Connecting(currentHost, currentPort)

        withContext(Dispatchers.IO) {
            runCatching {
                val sock = Socket()
                sock.tcpNoDelay = true
                sock.soTimeout = 8_000
                sock.connect(InetSocketAddress(currentHost, currentPort), 6_000)
                val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val dos = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))

                val firstPacket = WireProtocol.readPacket(dis)
                if (firstPacket.type != PacketType.AUTH_CHALLENGE) {
                    throw IllegalStateException("Unexpected handshake packet from host.")
                }
                val challenge = WireProtocol.decodeAuthChallenge(firstPacket.payload)
                val sigValid = CryptoAuth.verifyChallengeSignature(
                    hostIdentityPublicKeyEncoded = challenge.hostIdentityPublicKey,
                    signatureBytes = challenge.hostSignature,
                    hostDeskId = challenge.hostDeskId,
                    nonceHex = challenge.nonceHex,
                    unattendedSaltHex = challenge.unattendedSaltHex,
                    hostEcdhPublicKey = challenge.hostEcdhPublicKey,
                )
                if (!sigValid || challenge.hostEcdhPublicKey.isEmpty()) {
                    throw SecurityException("Host identity signature verification failed.")
                }

                val fingerprint = CryptoAuth.computePublicKeyFingerprint(challenge.hostIdentityPublicKey)
                val expectedFp = expectedHostFingerprint
                if (!expectedFp.isNullOrBlank() && !CryptoAuth.constantTimeEquals(expectedFp, fingerprint)) {
                    throw SecurityException(
                        "Host identity key changed! Expected ${CryptoAuth.formatShortFingerprint(expectedFp)}, got ${CryptoAuth.formatShortFingerprint(fingerprint)}."
                    )
                }

                socket = sock
                input = dis
                output = dos
                activeChallenge = challenge
                activeHostFingerprint = fingerprint
                _connectionState.value = ClientConnectionState.AwaitingAuth(
                    targetHost = currentHost,
                    port = currentPort,
                    challenge = challenge,
                    hostFingerprint = fingerprint,
                )
            }.onFailure { err ->
                closeSockets()
                _connectionState.value = ClientConnectionState.Error(
                    err.localizedMessage ?: "Unable to reach $currentHost:$currentPort"
                )
            }
        }
    }

    suspend fun authenticate(
        mode: AuthMode,
        secret: String,
        clientName: String,
        clientDeskId: String,
    ) {
        val challenge = activeChallenge ?: return
        val sock = socket ?: return
        val dos = output ?: return
        val dis = input ?: return

        activeAuthMethodLabel = mode.wireValue
        activeSessionStartMs = System.currentTimeMillis()
        _connectionState.value = ClientConnectionState.WaitingHostApproval(challenge.hostName)

        withContext(Dispatchers.IO) {
            runCatching {
                val clientEcdhPair = CryptoAuth.generateEphemeralEcKeyPair()
                val clientEcdhPub = clientEcdhPair.public.encoded

                val keyMaterial = when (mode) {
                    AuthMode.PIN -> secret.trim()
                    AuthMode.UNATTENDED -> CryptoAuth.deriveUnattendedVerifier(
                        password = secret,
                        saltHex = challenge.unattendedSaltHex,
                    )
                    AuthMode.RECONNECT_TOKEN -> secret.trim()
                }
                val proof = CryptoAuth.computeBoundChallengeProof(
                    secretKeyMaterial = keyMaterial,
                    nonceHex = challenge.nonceHex,
                    hostDeskId = challenge.hostDeskId,
                    clientDeskId = clientDeskId,
                    hostEcdhPublicKey = challenge.hostEcdhPublicKey,
                    clientEcdhPublicKey = clientEcdhPub,
                )
                val resp = AuthResponsePacket(
                    authMode = mode,
                    proofHex = proof,
                    clientName = clientName,
                    clientDeskId = clientDeskId,
                    clientEcdhPublicKey = clientEcdhPub,
                )
                WireProtocol.writePacket(dos, PacketType.AUTH_RESPONSE, WireProtocol.encodeAuthResponse(resp))

                val expectedCrypto = CryptoAuth.deriveSessionCryptoBox(
                    ownPrivateKey = clientEcdhPair.private,
                    peerPublicKeyEncoded = challenge.hostEcdhPublicKey,
                    nonceHex = challenge.nonceHex,
                    authKeyMaterial = keyMaterial,
                    hostEcdhPublicKey = challenge.hostEcdhPublicKey,
                    clientEcdhPublicKey = clientEcdhPub,
                    isHost = false,
                )

                sock.soTimeout = 50_000
                val rawResultPacket = WireProtocol.readRawPacket(dis)
                val result: AuthResultPacket = when (rawResultPacket.type) {
                    PacketType.ENCRYPTED_AUTH_RESULT -> {
                        val plain = expectedCrypto.decrypt(rawResultPacket.payload)
                        WireProtocol.decodeAuthResult(plain)
                    }
                    PacketType.AUTH_RESULT -> {
                        val unencrypted = WireProtocol.decodeAuthResult(rawResultPacket.payload)
                        require(!unencrypted.accepted) {
                            "Security violation: host sent unencrypted AUTH_RESULT acceptance"
                        }
                        unencrypted
                    }
                    else -> throw IllegalStateException("Invalid auth response from host.")
                }

                if (!result.accepted) {
                    val outcome = if (rawResultPacket.type == PacketType.ENCRYPTED_AUTH_RESULT) {
                        "REJECTED"
                    } else {
                        "AUTH_FAILED"
                    }
                    _sessionFinishedLog.tryEmit(
                        ClientSessionLogEvent(
                            hostName = challenge.hostName,
                            targetHost = currentHost,
                            authMethod = activeAuthMethodLabel,
                            startedAtMs = activeSessionStartMs,
                            durationSeconds = 0L,
                            avgRttMs = 0L,
                            outcome = outcome,
                        )
                    )
                    resumeContext = null
                    closeSockets()
                    _connectionState.value = ClientConnectionState.Error(
                        result.reason.ifBlank { "Authentication rejected by remote host." }
                    )
                    return@runCatching
                }

                sessionCryptoBox = expectedCrypto
                sock.soTimeout = 15_000
                isUserDisconnecting.set(false)
                activeSessionStartMs = System.currentTimeMillis()
                resumeContext = ResumeContext(
                    host = currentHost,
                    port = currentPort,
                    hostName = challenge.hostName,
                    hostDeskId = challenge.hostDeskId,
                    hostFingerprint = activeHostFingerprint,
                    clientName = clientName,
                    clientDeskId = clientDeskId,
                    initialMode = mode,
                    initialSecret = if (mode == AuthMode.UNATTENDED) secret else "",
                    reconnectTokenHex = result.reconnectTokenHex,
                    allowTouch = result.allowTouch,
                    allowClipboard = result.allowClipboard,
                    e2eEncrypted = true,
                )

                _connectionState.value = ClientConnectionState.Connected(
                    hostName = challenge.hostName,
                    hostDeskId = challenge.hostDeskId,
                    targetHost = currentHost,
                    allowTouch = result.allowTouch,
                    allowClipboard = result.allowClipboard,
                    e2eEncrypted = true,
                    hostFingerprint = activeHostFingerprint,
                )
                startStreamLoops(dis, dos, expectedCrypto)
            }.onFailure { err ->
                resumeContext = null
                closeSockets()
                _connectionState.value = ClientConnectionState.Error(
                    err.localizedMessage ?: "Authentication handshake failed."
                )
            }
        }
    }

    private fun startStreamLoops(
        dis: DataInputStream,
        dos: DataOutputStream,
        crypto: SessionCryptoBox,
    ) {
        readerJob?.cancel()
        writerJob?.cancel()
        heartbeatJob?.cancel()
        decodeJob?.cancel()
        outboundChannel?.close()
        inboundH264Channel?.close()
        highRttStreak = 0
        lowRttStreak = 0

        val outChan = Channel<Pair<PacketType, ByteArray>>(capacity = 64)
        outboundChannel = outChan

        val h264Chan = Channel<H264NalPacket>(capacity = 24)
        inboundH264Channel = h264Chan

        // Dedicated single-thread H.264 decode worker so MediaCodec never blocks TCP reader or heartbeats
        decodeJob = scope.launch(decodeDispatcher) {
            for (nal in h264Chan) {
                if (!isActive) break
                h264Decoder.decodeNal(nal)
            }
        }

        writerJob = scope.launch {
            runCatching {
                for ((type, payload) in outChan) {
                    WireProtocol.writePacket(dos, type, payload, crypto)
                }
            }.onFailure {
                closeSockets()
            }
        }

        readerJob = scope.launch {
            var windowStartMs = System.currentTimeMillis()
            var windowFrames = 0
            var windowBytes = 0L
            var totalFrames = 0L
            var closedByHostCleanly = false

            runCatching {
                while (isActive) {
                    val packet = WireProtocol.readPacket(dis, crypto)
                    when (packet.type) {
                        PacketType.VIDEO_H264_NAL -> {
                            val nal = WireProtocol.decodeH264Nal(packet.payload)
                            val nextDims = nal.width to nal.height
                            if (_h264Dimensions.value != nextDims) {
                                _h264Dimensions.value = nextDims
                            }
                            if (_remoteFrame.value != null) {
                                _remoteFrame.value = null
                            }
                            if (!h264Chan.trySend(nal).isSuccess) {
                                val isEssential = (nal.flags and (MediaCodec.BUFFER_FLAG_CODEC_CONFIG or MediaCodec.BUFFER_FLAG_KEY_FRAME)) != 0
                                if (isEssential) {
                                    // Drain stale queued NALs before queuing essential config/IDR
                                    while (h264Chan.tryReceive().isSuccess) { }
                                    h264Chan.trySend(nal)
                                } else {
                                    outChan.trySend(PacketType.IDR_SYNC_REQUEST to ByteArray(0))
                                }
                            }

                            val isFramePicture = (nal.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                            if (isFramePicture) {
                                totalFrames++
                                windowFrames++
                            }
                            windowBytes += nal.nalBytes.size
                            val now = System.currentTimeMillis()
                            val elapsed = now - windowStartMs
                            if (elapsed >= 1000L) {
                                val fps = ((windowFrames * 1000L) / elapsed).toInt()
                                val kbps = ((windowBytes * 8L) / elapsed).toInt()
                                _telemetry.value = _telemetry.value.copy(
                                    fps = fps,
                                    kbps = kbps,
                                    framesReceived = totalFrames,
                                    codecLabel = "H.264",
                                )
                                windowStartMs = now
                                windowFrames = 0
                                windowBytes = 0L
                            } else {
                                _telemetry.value = _telemetry.value.copy(
                                    framesReceived = totalFrames,
                                    codecLabel = "H.264",
                                )
                            }
                        }

                        PacketType.VIDEO_FRAME -> {
                            val frame = WireProtocol.decodeVideoFrame(packet.payload)
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(frame.jpegBytes, 0, frame.jpegBytes.size, bounds)
                            if (bounds.outWidth !in WireProtocol.MIN_VIDEO_DIM..WireProtocol.MAX_VIDEO_DIM ||
                                bounds.outHeight !in WireProtocol.MIN_VIDEO_DIM..WireProtocol.MAX_VIDEO_DIM
                            ) {
                                continue
                            }
                            val bmp = BitmapFactory.decodeByteArray(
                                frame.jpegBytes,
                                0,
                                frame.jpegBytes.size,
                            )
                            if (bmp != null) {
                                if (_h264Dimensions.value != null) {
                                    _h264Dimensions.value = null
                                }
                                val seq = frameSequenceCounter.incrementAndGet()
                                _remoteFrame.value = RemoteScreenFrame(
                                    bitmap = bmp,
                                    width = frame.width,
                                    height = frame.height,
                                    timestampMs = frame.timestampMs,
                                    frameSequence = seq,
                                )
                                totalFrames++
                                windowFrames++
                                windowBytes += frame.jpegBytes.size
                                val now = System.currentTimeMillis()
                                val elapsed = now - windowStartMs
                                if (elapsed >= 1000L) {
                                    val fps = ((windowFrames * 1000L) / elapsed).toInt()
                                    val kbps = ((windowBytes * 8L) / elapsed).toInt()
                                    _telemetry.value = _telemetry.value.copy(
                                        fps = fps,
                                        kbps = kbps,
                                        framesReceived = totalFrames,
                                        codecLabel = "JPEG",
                                    )
                                    windowStartMs = now
                                    windowFrames = 0
                                    windowBytes = 0L
                                } else {
                                    _telemetry.value = _telemetry.value.copy(
                                        framesReceived = totalFrames,
                                        codecLabel = "JPEG",
                                    )
                                }
                            }
                        }

                        PacketType.HEARTBEAT_PONG -> {
                            val sentAt = WireProtocol.decodeTimestamp(packet.payload)
                            val rtt = (System.currentTimeMillis() - sentAt).coerceAtLeast(1L)
                            rttAccumulatorMs += rtt
                            rttSampleCount++
                            _telemetry.value = _telemetry.value.copy(rttMs = rtt)
                            maybeAdaptQuality(rtt)
                        }

                        PacketType.CLIPBOARD_SYNC -> {
                            if (packet.payload.size <= WireProtocol.MAX_CLIPBOARD_BYTES) {
                                _incomingClipboard.tryEmit(String(packet.payload, Charsets.UTF_8))
                            }
                        }

                        PacketType.PERMISSION_UPDATE -> {
                            val update = WireProtocol.decodePermissionUpdate(packet.payload)
                            resumeContext = resumeContext?.copy(
                                allowTouch = update.allowTouch,
                                allowClipboard = update.allowClipboard,
                            )
                            val cur = _connectionState.value
                            if (cur is ClientConnectionState.Connected) {
                                _connectionState.value = cur.copy(
                                    allowTouch = update.allowTouch,
                                    allowClipboard = update.allowClipboard,
                                )
                            }
                        }

                        PacketType.SESSION_CLOSE -> {
                            closedByHostCleanly = true
                            val endedResume = resumeContext
                            resumeContext = null
                            val reason = String(packet.payload, Charsets.UTF_8)
                                .ifBlank { "Remote host ended the session." }
                            if (endedResume != null) {
                                emitControllerLog(endedResume, outcome = "HOST_DISCONNECTED")
                            }
                            _sessionClosedEvent.tryEmit(reason)
                            break
                        }

                        else -> Unit
                    }
                }
            }

            writerJob?.cancel()
            heartbeatJob?.cancel()
            decodeJob?.cancel()
            outChan.close()
            h264Chan.close()
            outboundChannel = null
            inboundH264Channel = null
            if (!isUserDisconnecting.get()) {
                closeSockets()
            }

            val resume = resumeContext
            if (!closedByHostCleanly && !isUserDisconnecting.get() && resume != null) {
                launchAutoReconnect(resume)
            } else {
                h264Decoder.resetSession()
                _h264Dimensions.value = null
                _remoteFrame.value = null
                _connectionState.value = ClientConnectionState.Idle
            }
        }

        heartbeatJob = scope.launch {
            while (isActive) {
                outChan.trySend(
                    PacketType.HEARTBEAT_PING to WireProtocol.encodeHeartbeatPing(
                        timestampMs = System.currentTimeMillis(),
                        lastRttMs = _telemetry.value.rttMs,
                    )
                )
                delay(2_000L)
            }
        }
    }

    private fun launchAutoReconnect(initialResume: ResumeContext) {
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            val delaysMs = longArrayOf(1_000L, 2_000L, 4_000L, 6_000L, 8_000L)
            var currentResume = initialResume
            h264Decoder.resetForReconnect()

            for (attemptIdx in delaysMs.indices) {
                if (!isActive || isUserDisconnecting.get()) return@launch
                _connectionState.value = ClientConnectionState.Reconnecting(
                    hostName = currentResume.hostName,
                    hostDeskId = currentResume.hostDeskId,
                    targetHost = currentResume.host,
                    allowTouch = currentResume.allowTouch,
                    allowClipboard = currentResume.allowClipboard,
                    e2eEncrypted = currentResume.e2eEncrypted,
                    attempt = attemptIdx + 1,
                    maxAttempts = delaysMs.size,
                )
                delay(delaysMs[attemptIdx])
                if (!isActive || isUserDisconnecting.get()) return@launch

                val reconnected = runCatching {
                    val sock = Socket()
                    sock.tcpNoDelay = true
                    sock.soTimeout = 8_000
                    sock.connect(InetSocketAddress(currentResume.host, currentResume.port), 5_000)
                    val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
                    val dos = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))

                    val challengePkt = WireProtocol.readPacket(dis)
                    if (challengePkt.type != PacketType.AUTH_CHALLENGE) {
                        sock.close()
                        return@runCatching ReconnectOutcome.RETRY
                    }
                    val challenge = WireProtocol.decodeAuthChallenge(challengePkt.payload)
                    val sigValid = CryptoAuth.verifyChallengeSignature(
                        hostIdentityPublicKeyEncoded = challenge.hostIdentityPublicKey,
                        signatureBytes = challenge.hostSignature,
                        hostDeskId = challenge.hostDeskId,
                        nonceHex = challenge.nonceHex,
                        unattendedSaltHex = challenge.unattendedSaltHex,
                        hostEcdhPublicKey = challenge.hostEcdhPublicKey,
                    )
                    val newFp = CryptoAuth.computePublicKeyFingerprint(challenge.hostIdentityPublicKey)
                    if (!sigValid || challenge.hostEcdhPublicKey.isEmpty() ||
                        (currentResume.hostFingerprint.isNotBlank() &&
                            !CryptoAuth.constantTimeEquals(currentResume.hostFingerprint, newFp))
                    ) {
                        sock.close()
                        return@runCatching ReconnectOutcome.FATAL("Host identity verification failed on reconnect.")
                    }

                    val modeToUse: AuthMode
                    val keyMaterial: String
                    if (currentResume.reconnectTokenHex.isNotBlank()) {
                        modeToUse = AuthMode.RECONNECT_TOKEN
                        keyMaterial = currentResume.reconnectTokenHex
                    } else if (currentResume.initialMode == AuthMode.UNATTENDED &&
                        currentResume.initialSecret.isNotBlank() &&
                        challenge.unattendedAvailable
                    ) {
                        modeToUse = AuthMode.UNATTENDED
                        keyMaterial = CryptoAuth.deriveUnattendedVerifier(
                            password = currentResume.initialSecret,
                            saltHex = challenge.unattendedSaltHex,
                        )
                    } else {
                        sock.close()
                        return@runCatching ReconnectOutcome.FATAL("Reconnect token expired.")
                    }

                    val clientEcdhPair = CryptoAuth.generateEphemeralEcKeyPair()
                    val clientEcdhPub = clientEcdhPair.public.encoded
                    val proof = CryptoAuth.computeBoundChallengeProof(
                        secretKeyMaterial = keyMaterial,
                        nonceHex = challenge.nonceHex,
                        hostDeskId = challenge.hostDeskId,
                        clientDeskId = currentResume.clientDeskId,
                        hostEcdhPublicKey = challenge.hostEcdhPublicKey,
                        clientEcdhPublicKey = clientEcdhPub,
                    )
                    WireProtocol.writePacket(
                        dos,
                        PacketType.AUTH_RESPONSE,
                        WireProtocol.encodeAuthResponse(
                            AuthResponsePacket(
                                authMode = modeToUse,
                                proofHex = proof,
                                clientName = currentResume.clientName,
                                clientDeskId = currentResume.clientDeskId,
                                clientEcdhPublicKey = clientEcdhPub,
                            )
                        )
                    )

                    val expectedCrypto = CryptoAuth.deriveSessionCryptoBox(
                        ownPrivateKey = clientEcdhPair.private,
                        peerPublicKeyEncoded = challenge.hostEcdhPublicKey,
                        nonceHex = challenge.nonceHex,
                        authKeyMaterial = keyMaterial,
                        hostEcdhPublicKey = challenge.hostEcdhPublicKey,
                        clientEcdhPublicKey = clientEcdhPub,
                        isHost = false,
                    )

                    val rawResultPkt = WireProtocol.readRawPacket(dis)
                    val result: AuthResultPacket = when (rawResultPkt.type) {
                        PacketType.ENCRYPTED_AUTH_RESULT -> {
                            WireProtocol.decodeAuthResult(expectedCrypto.decrypt(rawResultPkt.payload))
                        }
                        PacketType.AUTH_RESULT -> {
                            val res = WireProtocol.decodeAuthResult(rawResultPkt.payload)
                            require(!res.accepted) { "Refusing unencrypted AUTH_RESULT on reconnect" }
                            res
                        }
                        else -> {
                            sock.close()
                            return@runCatching ReconnectOutcome.RETRY
                        }
                    }

                    if (!result.accepted) {
                        sock.close()
                        if (modeToUse == AuthMode.RECONNECT_TOKEN &&
                            currentResume.initialMode == AuthMode.UNATTENDED &&
                            currentResume.initialSecret.isNotBlank()
                        ) {
                            currentResume = currentResume.copy(reconnectTokenHex = "")
                            return@runCatching ReconnectOutcome.RETRY
                        }
                        return@runCatching ReconnectOutcome.FATAL(
                            result.reason.ifBlank { "Reconnect rejected by host." }
                        )
                    }

                    sock.soTimeout = 15_000
                    socket = sock
                    input = dis
                    output = dos
                    sessionCryptoBox = expectedCrypto

                    val refreshed = currentResume.copy(
                        reconnectTokenHex = result.reconnectTokenHex.ifBlank { currentResume.reconnectTokenHex },
                        allowTouch = result.allowTouch,
                        allowClipboard = result.allowClipboard,
                        e2eEncrypted = true,
                    )
                    resumeContext = refreshed
                    _connectionState.value = ClientConnectionState.Connected(
                        hostName = challenge.hostName,
                        hostDeskId = challenge.hostDeskId,
                        targetHost = refreshed.host,
                        allowTouch = result.allowTouch,
                        allowClipboard = result.allowClipboard,
                        e2eEncrypted = true,
                        hostFingerprint = currentResume.hostFingerprint,
                    )
                    startStreamLoops(dis, dos, expectedCrypto)
                    ReconnectOutcome.SUCCESS
                }.getOrElse {
                    ReconnectOutcome.RETRY
                }

                when (reconnected) {
                    ReconnectOutcome.SUCCESS -> return@launch
                    is ReconnectOutcome.FATAL -> {
                        if (!isUserDisconnecting.get()) {
                            emitControllerLog(currentResume, outcome = "RECONNECT_FAILED")
                            _sessionClosedEvent.tryEmit(reconnected.reason)
                        }
                        break
                    }
                    ReconnectOutcome.RETRY -> continue
                }
            }

            if (!isUserDisconnecting.get()) {
                resumeContext = null
                emitControllerLog(currentResume, outcome = "RECONNECT_FAILED")
                h264Decoder.resetSession()
                _h264Dimensions.value = null
                _remoteFrame.value = null
                _connectionState.value = ClientConnectionState.Idle
                _sessionClosedEvent.tryEmit("Unable to reconnect over Tailscale after ${delaysMs.size} attempts.")
            }
        }
    }

    private fun emitControllerLog(resume: ResumeContext, outcome: String) {
        val duration = if (activeSessionStartMs > 0L) {
            ((System.currentTimeMillis() - activeSessionStartMs) / 1000L).coerceAtLeast(1L)
        } else 0L
        val avgRtt = if (rttSampleCount > 0L) rttAccumulatorMs / rttSampleCount else _telemetry.value.rttMs
        _sessionFinishedLog.tryEmit(
            ClientSessionLogEvent(
                hostName = resume.hostName,
                targetHost = resume.host,
                authMethod = activeAuthMethodLabel,
                startedAtMs = activeSessionStartMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                durationSeconds = duration,
                avgRttMs = avgRtt,
                outcome = outcome,
            )
        )
    }

    private sealed interface ReconnectOutcome {
        data object SUCCESS : ReconnectOutcome
        data object RETRY : ReconnectOutcome
        data class FATAL(val reason: String) : ReconnectOutcome
    }

    private fun maybeAdaptQuality(rttMs: Long) {
        val current = _telemetry.value
        if (!current.autoAdaptiveQuality) return

        if (rttMs > 220L) {
            highRttStreak++
            lowRttStreak = 0
            if (highRttStreak >= 3) {
                highRttStreak = 0
                val steppedDown = when (current.qualityPreset) {
                    StreamQualityPreset.CRISP -> StreamQualityPreset.BALANCED
                    StreamQualityPreset.BALANCED -> StreamQualityPreset.LOW_LATENCY
                    StreamQualityPreset.LOW_LATENCY -> null
                }
                if (steppedDown != null) {
                    applyQualityPresetInternal(steppedDown, keepAuto = true)
                }
            }
        } else if (rttMs < 65L) {
            lowRttStreak++
            highRttStreak = 0
            if (lowRttStreak >= 5) {
                lowRttStreak = 0
                val steppedUp = when (current.qualityPreset) {
                    StreamQualityPreset.LOW_LATENCY -> StreamQualityPreset.BALANCED
                    StreamQualityPreset.BALANCED -> StreamQualityPreset.CRISP
                    StreamQualityPreset.CRISP -> null
                }
                if (steppedUp != null) {
                    applyQualityPresetInternal(steppedUp, keepAuto = true)
                }
            }
        } else {
            highRttStreak = 0
            lowRttStreak = 0
        }
    }

    fun sendInputEvent(event: RemoteInputEvent) {
        outboundChannel?.trySend(PacketType.INPUT_EVENT to WireProtocol.encodeInputEvent(event))
    }

    fun sendClipboard(text: String) {
        if (text.isEmpty()) return
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= WireProtocol.MAX_CLIPBOARD_BYTES) {
            outboundChannel?.trySend(PacketType.CLIPBOARD_SYNC to bytes)
        }
    }

    fun setQualityPreset(preset: StreamQualityPreset) {
        applyQualityPresetInternal(preset, keepAuto = false)
    }

    fun setAutoAdaptiveQuality(enabled: Boolean) {
        _telemetry.value = _telemetry.value.copy(autoAdaptiveQuality = enabled)
    }

    private fun applyQualityPresetInternal(preset: StreamQualityPreset, keepAuto: Boolean) {
        _telemetry.value = _telemetry.value.copy(
            qualityPreset = preset,
            autoAdaptiveQuality = keepAuto,
        )
        outboundChannel?.trySend(PacketType.QUALITY_CONFIG to preset.name.toByteArray(Charsets.UTF_8))
    }

    fun disconnect(silent: Boolean = false) {
        isUserDisconnecting.set(true)
        val activeResume = resumeContext
        if (!silent && activeResume != null) {
            emitControllerLog(activeResume, outcome = "COMPLETED")
        }
        resumeContext = null
        reconnectJob?.cancel()
        reconnectJob = null
        val sock = socket
        val inp = input
        val dos = output
        val crypto = sessionCryptoBox
        socket = null
        input = null
        output = null
        sessionCryptoBox = null
        readerJob?.cancel()
        writerJob?.cancel()
        heartbeatJob?.cancel()
        decodeJob?.cancel()
        outboundChannel?.close()
        outboundChannel = null
        inboundH264Channel?.close()
        inboundH264Channel = null
        if (dos != null) {
            scope.launch {
                runCatching {
                    WireProtocol.writePacket(
                        dos,
                        PacketType.SESSION_CLOSE,
                        "Controller disconnected".toByteArray(Charsets.UTF_8),
                        crypto,
                    )
                }
                runCatching { inp?.close() }
                runCatching { dos.close() }
                runCatching { sock?.close() }
            }
        } else {
            runCatching { inp?.close() }
            runCatching { sock?.close() }
        }
        h264Decoder.resetSession()
        _h264Dimensions.value = null
        _remoteFrame.value = null
        _telemetry.value = SessionTelemetry()
        activeChallenge = null
        activeHostFingerprint = ""
        if (!silent) {
            _connectionState.value = ClientConnectionState.Idle
        }
    }

    private fun closeSockets() {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        input = null
        output = null
        socket = null
        sessionCryptoBox = null
    }

    internal class H264SurfaceDecoder(
        private val onRequestIdrSync: () -> Unit = {},
    ) {
        private val lock = Any()
        private var surface: Surface? = null
        private var codec: MediaCodec? = null
        private var configuredW = 0
        private var configuredH = 0
        private var latestCodecConfig: ByteArray? = null
        private var hasReceivedSyncOrConfig = false
        private val bufferInfo = MediaCodec.BufferInfo()

        fun attachSurface(newSurface: Surface?) {
            synchronized(lock) {
                if (surface === newSurface) return
                releaseCodecLocked()
                surface = newSurface
                hasReceivedSyncOrConfig = false
                if (newSurface != null && newSurface.isValid && configuredW > 0 && configuredH > 0) {
                    configureCodecLocked(configuredW, configuredH, newSurface)
                }
            }
        }

        fun detachSurface(targetSurface: Surface) {
            synchronized(lock) {
                if (surface === targetSurface) {
                    releaseCodecLocked()
                    surface = null
                    hasReceivedSyncOrConfig = false
                }
            }
        }

        fun resetForReconnect() {
            synchronized(lock) {
                releaseCodecLocked()
                latestCodecConfig = null
                hasReceivedSyncOrConfig = false
            }
        }

        fun resetSession() {
            synchronized(lock) {
                releaseCodecLocked()
                configuredW = 0
                configuredH = 0
                latestCodecConfig = null
                hasReceivedSyncOrConfig = false
            }
        }

        /**
         * Pure helper for unit testing buffer capacity enforcement cleanly.
         */
        internal fun safeWriteToInputBuffer(inBuf: ByteBuffer, nalBytes: ByteArray): Boolean {
            inBuf.clear()
            if (nalBytes.size > inBuf.remaining()) {
                return false
            }
            inBuf.put(nalBytes)
            return true
        }

        fun decodeNal(packet: H264NalPacket) {
            if (packet.nalBytes.isEmpty()) return
            if (packet.width !in WireProtocol.MIN_VIDEO_DIM..WireProtocol.MAX_VIDEO_DIM ||
                packet.height !in WireProtocol.MIN_VIDEO_DIM..WireProtocol.MAX_VIDEO_DIM
            ) {
                return
            }

            val isConfig = (packet.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
            val isKey = (packet.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0

            synchronized(lock) {
                if (isConfig) {
                    latestCodecConfig = packet.nalBytes
                }
                val targetW = packet.width
                val targetH = packet.height

                val activeSurface = surface
                if (activeSurface == null || !activeSurface.isValid) {
                    configuredW = targetW
                    configuredH = targetH
                    return
                }

                if (codec == null || configuredW != targetW || configuredH != targetH) {
                    releaseCodecLocked()
                    configureCodecLocked(targetW, targetH, activeSurface)
                }

                val mc = codec ?: return
                if (!hasReceivedSyncOrConfig && !isConfig && !isKey) {
                    return
                }
                if (isConfig || isKey) {
                    hasReceivedSyncOrConfig = true
                }

                try {
                    val inIdx = mc.dequeueInputBuffer(12_000L)
                    if (inIdx >= 0) {
                        val inBuf = mc.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            if (!safeWriteToInputBuffer(inBuf, packet.nalBytes)) {
                                // Oversized NAL would overflow input buffer: drop & request IDR cleanly
                                mc.queueInputBuffer(inIdx, 0, 0, packet.presentationTimeUs, 0)
                                hasReceivedSyncOrConfig = false
                                onRequestIdrSync()
                                return
                            }
                            mc.queueInputBuffer(
                                inIdx,
                                0,
                                packet.nalBytes.size,
                                packet.presentationTimeUs,
                                packet.flags,
                            )
                        }
                    }

                    while (true) {
                        val outIdx = mc.dequeueOutputBuffer(bufferInfo, 0L)
                        when {
                            outIdx >= 0 -> {
                                val render = bufferInfo.size > 0 && activeSurface.isValid
                                mc.releaseOutputBuffer(outIdx, render)
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                            else -> break
                        }
                    }
                } catch (_: Throwable) {
                    releaseCodecLocked()
                    hasReceivedSyncOrConfig = false
                    onRequestIdrSync()
                }
            }
        }

        private fun configureCodecLocked(width: Int, height: Int, targetSurface: Surface) {
            runCatching {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                    latestCodecConfig?.let { cfg ->
                        setByteBuffer("csd-0", ByteBuffer.wrap(cfg))
                    }
                }
                val mc = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                mc.configure(format, targetSurface, null, 0)
                mc.start()
                codec = mc
                configuredW = width
                configuredH = height
                hasReceivedSyncOrConfig = latestCodecConfig != null
            }.onFailure {
                releaseCodecLocked()
            }
        }

        private fun releaseCodecLocked() {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            codec = null
        }
    }
}
