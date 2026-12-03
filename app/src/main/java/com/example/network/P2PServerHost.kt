package com.example.network

import com.example.security.CryptoAuth
import com.example.security.SessionCryptoBox
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class PendingIncomingRequest(
    val requestId: String,
    val clientName: String,
    val clientDeskId: String,
    val clientIp: String,
)

data class IncomingApprovalDecision(
    val accepted: Boolean,
    val allowTouch: Boolean,
    val allowClipboard: Boolean,
)

data class HostConnectionStatus(
    val isListening: Boolean = false,
    val port: Int = WireProtocol.DEFAULT_PORT,
    val boundIp: String = "0.0.0.0",
    val tailscaleOnly: Boolean = true,
    val e2eEncrypted: Boolean = false,
    val activePeerName: String? = null,
    val activePeerIp: String? = null,
    val allowTouch: Boolean = false,
    val allowClipboard: Boolean = false,
    val fpsSent: Int = 0,
    val kbpsSent: Int = 0,
)

data class HostAuthSnapshot(
    val hostName: String,
    val hostDeskId: String,
    val currentPin: String,
    val unattendedEnabled: Boolean,
    val unattendedSaltHex: String,
    val unattendedVerifierHex: String,
    val allowTouchDefault: Boolean,
    val allowClipboardDefault: Boolean,
)

private data class AuthFailureState(
    val consecutiveFailures: Int,
    val lockedUntilMs: Long,
)

private data class ReconnectGrant(
    val tokenHex: String,
    val peerDeskId: String,
    val allowTouch: Boolean,
    val allowClipboard: Boolean,
    val expiresAtMs: Long,
)

class P2PServerHost(
    private val authSnapshotProvider: () -> HostAuthSnapshot,
    private val screenSizeProvider: () -> Pair<Int, Int>,
    private val onRemoteInput: (RemoteInputEvent) -> Unit,
    private val onRemoteClipboard: (String) -> Unit,
    private val onQualityRequested: (StreamQualityPreset) -> Unit,
    private val onSessionLogged: (peerName: String, peerIp: String, authMethod: String, outcome: String, durationSec: Long) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    @Volatile
    private var activeClientSocket: Socket? = null
    @Volatile
    private var activeClientOut: DataOutputStream? = null
    @Volatile
    private var activeCryptoBox: SessionCryptoBox? = null
    @Volatile
    private var reconnectGrant: ReconnectGrant? = null
    @Volatile
    var onPeerAuthorizedListener: (() -> Unit)? = null

    private var pendingApprovalDeferred: CompletableDeferred<IncomingApprovalDecision>? = null
    private val isSendingQueue = AtomicBoolean(false)
    private val latestPendingJpegFrame = AtomicReference<ByteArray?>(null)
    private val pendingH264Queue = ArrayDeque<Pair<ByteArray, Boolean>>() // (packetBytes, isEssential)
    private val failureTracker = ConcurrentHashMap<String, AuthFailureState>()

    private val _hostStatus = MutableStateFlow(HostConnectionStatus())
    val hostStatus: StateFlow<HostConnectionStatus> = _hostStatus.asStateFlow()

    private val _pendingIncoming = MutableStateFlow<PendingIncomingRequest?>(null)
    val pendingIncoming: StateFlow<PendingIncomingRequest?> = _pendingIncoming.asStateFlow()

    private val _hostNotice = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val hostNotice: SharedFlow<String> = _hostNotice.asSharedFlow()

    private var fpsWindowStart = System.currentTimeMillis()
    private var fpsFrames = 0
    private var fpsBytes = 0L

    fun start(
        port: Int = WireProtocol.DEFAULT_PORT,
        bindIp: String? = null,
        tailscaleOnly: Boolean = true,
    ) {
        if (acceptJob?.isActive == true) return
        acceptJob = scope.launch {
            val resolvedBindIp = if (!bindIp.isNullOrBlank()) bindIp else "0.0.0.0"
            runCatching {
                val bindAddress = if (!bindIp.isNullOrBlank()) {
                    InetAddress.getByName(bindIp)
                } else {
                    InetAddress.getByName("0.0.0.0")
                }
                val srv = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(bindAddress, port))
                }
                serverSocket = srv
                _hostStatus.value = HostConnectionStatus(
                    isListening = true,
                    port = port,
                    boundIp = resolvedBindIp,
                    tailscaleOnly = tailscaleOnly,
                )

                while (isActive && !srv.isClosed) {
                    val client = runCatching { srv.accept() }.getOrNull() ?: break
                    scope.launch {
                        handleIncomingClient(client, tailscaleOnly)
                    }
                }
            }.onFailure { err ->
                _hostNotice.tryEmit("Host listener stopped: ${err.localizedMessage ?: "socket error"}")
            }
            _hostStatus.value = HostConnectionStatus(
                isListening = false,
                port = port,
                boundIp = resolvedBindIp,
                tailscaleOnly = tailscaleOnly,
            )
        }
    }

    private suspend fun handleIncomingClient(client: Socket, tailscaleOnly: Boolean) {
        client.tcpNoDelay = true
        val remoteIp = client.inetAddress?.hostAddress ?: "unknown"
        if (tailscaleOnly && !TailscaleInterfaceScanner.isTailscaleCgnatIp(remoteIp)) {
            _hostNotice.tryEmit("Blocked non-Tailscale connection from $remoteIp")
            onSessionLogged("Blocked Peer", remoteIp, "TAILSCALE_GUARD", "BLOCKED_NON_TAILSCALE", 0L)
            runCatching { client.close() }
            return
        }

        val nowMs = System.currentTimeMillis()
        val tracker = failureTracker[remoteIp]
        if (tracker != null && tracker.lockedUntilMs > nowMs) {
            val remainingSec = ((tracker.lockedUntilMs - nowMs) / 1000L).coerceAtLeast(1L)
            runCatching {
                val dos = DataOutputStream(BufferedOutputStream(client.getOutputStream()))
                WireProtocol.writePacket(
                    dos,
                    PacketType.AUTH_RESULT,
                    WireProtocol.encodeAuthResult(
                        AuthResultPacket(
                            accepted = false,
                            reason = "Too many failed attempts. Try again in ${remainingSec}s.",
                            allowTouch = false,
                            allowClipboard = false,
                            screenWidth = 0,
                            screenHeight = 0,
                        )
                    )
                )
            }
            onSessionLogged("Rate-Limited Peer", remoteIp, "RATE_LIMIT", "AUTH_LOCKED_OUT", 0L)
            runCatching { client.close() }
            return
        }

        val dis = DataInputStream(BufferedInputStream(client.getInputStream()))
        val dos = DataOutputStream(BufferedOutputStream(client.getOutputStream()))

        val snapshot = authSnapshotProvider()
        val nonce = CryptoAuth.generateNonceHex()
        val unattendedReady = snapshot.unattendedEnabled && snapshot.unattendedVerifierHex.isNotBlank()
        val hostEcdhPair = runCatching { CryptoAuth.generateEphemeralEcKeyPair() }.getOrNull()

        var peerName = "Remote Peer"
        var authModeLabel = "PIN"
        val startMs = System.currentTimeMillis()
        var intentionalClose = false

        runCatching {
            val challenge = AuthChallengePacket(
                hostName = snapshot.hostName,
                hostDeskId = snapshot.hostDeskId,
                nonceHex = nonce,
                unattendedAvailable = unattendedReady,
                unattendedSaltHex = if (unattendedReady) snapshot.unattendedSaltHex else "",
                hostEcdhPublicKey = hostEcdhPair?.public?.encoded ?: ByteArray(0),
            )
            WireProtocol.writePacket(dos, PacketType.AUTH_CHALLENGE, WireProtocol.encodeAuthChallenge(challenge))

            client.soTimeout = 30_000
            val respPacket = WireProtocol.readPacket(dis)
            if (respPacket.type != PacketType.AUTH_RESPONSE) {
                throw IllegalStateException("Expected AUTH_RESPONSE")
            }
            val resp = WireProtocol.decodeAuthResponse(respPacket.payload)
            peerName = resp.clientName
            authModeLabel = resp.authMode.wireValue

            val activeGrant = reconnectGrant
            val verified = when (resp.authMode) {
                AuthMode.PIN -> {
                    val expected = CryptoAuth.computeChallengeProof(snapshot.currentPin, nonce)
                    CryptoAuth.constantTimeEquals(expected, resp.proofHex)
                }
                AuthMode.UNATTENDED -> {
                    if (!unattendedReady) false
                    else {
                        val expected = CryptoAuth.computeChallengeProof(snapshot.unattendedVerifierHex, nonce)
                        CryptoAuth.constantTimeEquals(expected, resp.proofHex)
                    }
                }
                AuthMode.RECONNECT_TOKEN -> {
                    if (activeGrant == null ||
                        System.currentTimeMillis() > activeGrant.expiresAtMs ||
                        activeGrant.peerDeskId != resp.clientDeskId
                    ) {
                        false
                    } else {
                        val expected = CryptoAuth.computeChallengeProof(activeGrant.tokenHex, nonce)
                        CryptoAuth.constantTimeEquals(expected, resp.proofHex)
                    }
                }
            }

            if (!verified) {
                recordAuthFailure(remoteIp)
                WireProtocol.writePacket(
                    dos,
                    PacketType.AUTH_RESULT,
                    WireProtocol.encodeAuthResult(
                        AuthResultPacket(
                            accepted = false,
                            reason = if (resp.authMode == AuthMode.RECONNECT_TOKEN) {
                                "Reconnect session expired. Please authenticate again."
                            } else {
                                "Invalid PIN or Unattended Password."
                            },
                            allowTouch = false,
                            allowClipboard = false,
                            screenWidth = 0,
                            screenHeight = 0,
                        )
                    )
                )
                onSessionLogged(peerName, remoteIp, authModeLabel, "AUTH_FAILED", 0L)
                client.close()
                return
            }
            failureTracker.remove(remoteIp)

            val sessionCrypto = if (hostEcdhPair != null && resp.clientEcdhPublicKey.isNotEmpty()) {
                runCatching {
                    CryptoAuth.deriveSessionCryptoBox(
                        ownPrivateKey = hostEcdhPair.private,
                        peerPublicKeyEncoded = resp.clientEcdhPublicKey,
                        nonceHex = nonce,
                        isHost = true,
                    )
                }.getOrNull()
            } else null

            val decision = when (resp.authMode) {
                AuthMode.RECONNECT_TOKEN -> {
                    val grant = activeGrant!!
                    IncomingApprovalDecision(
                        accepted = true,
                        allowTouch = grant.allowTouch,
                        allowClipboard = grant.allowClipboard,
                    )
                }
                AuthMode.UNATTENDED -> IncomingApprovalDecision(
                    accepted = true,
                    allowTouch = snapshot.allowTouchDefault,
                    allowClipboard = snapshot.allowClipboardDefault,
                )
                AuthMode.PIN -> {
                    val deferred = CompletableDeferred<IncomingApprovalDecision>()
                    pendingApprovalDeferred = deferred
                    _pendingIncoming.value = PendingIncomingRequest(
                        requestId = nonce,
                        clientName = resp.clientName,
                        clientDeskId = resp.clientDeskId,
                        clientIp = remoteIp,
                    )
                    val result = withTimeoutOrNull(45_000L) { deferred.await() }
                        ?: IncomingApprovalDecision(accepted = false, allowTouch = false, allowClipboard = false)
                    _pendingIncoming.value = null
                    pendingApprovalDeferred = null
                    result
                }
            }

            if (!decision.accepted) {
                WireProtocol.writePacket(
                    dos,
                    PacketType.AUTH_RESULT,
                    WireProtocol.encodeAuthResult(
                        AuthResultPacket(
                            accepted = false,
                            reason = "Connection declined by host user.",
                            allowTouch = false,
                            allowClipboard = false,
                            screenWidth = 0,
                            screenHeight = 0,
                        )
                    )
                )
                onSessionLogged(peerName, remoteIp, authModeLabel, "REJECTED", 0L)
                client.close()
                return
            }

            // Issue or refresh session reconnect token valid for roaming handoffs
            val newReconnectToken = CryptoAuth.generateNonceHex()
            reconnectGrant = ReconnectGrant(
                tokenHex = newReconnectToken,
                peerDeskId = resp.clientDeskId,
                allowTouch = decision.allowTouch,
                allowClipboard = decision.allowClipboard,
                expiresAtMs = System.currentTimeMillis() + RECONNECT_WINDOW_MS,
            )

            // Close any previous client cleanly before activating new session
            disconnectActiveClient("Superseded by new session", clearReconnectGrant = false)
            activeClientSocket = client
            activeClientOut = dos
            activeCryptoBox = sessionCrypto

            val (w, h) = screenSizeProvider()
            WireProtocol.writePacket(
                dos,
                PacketType.AUTH_RESULT,
                WireProtocol.encodeAuthResult(
                    AuthResultPacket(
                        accepted = true,
                        reason = "Session authorized",
                        allowTouch = decision.allowTouch,
                        allowClipboard = decision.allowClipboard,
                        screenWidth = w,
                        screenHeight = h,
                        reconnectTokenHex = newReconnectToken,
                    )
                )
            )
            _hostStatus.value = _hostStatus.value.copy(
                e2eEncrypted = sessionCrypto != null,
                activePeerName = peerName,
                activePeerIp = remoteIp,
                allowTouch = decision.allowTouch,
                allowClipboard = decision.allowClipboard,
            )
            onPeerAuthorizedListener?.invoke()

            client.soTimeout = 15_000

            while (scope.isActive && !client.isClosed) {
                val pkt = WireProtocol.readPacket(dis, sessionCrypto)
                when (pkt.type) {
                    PacketType.INPUT_EVENT -> {
                        if (_hostStatus.value.allowTouch) {
                            onRemoteInput(WireProtocol.decodeInputEvent(pkt.payload))
                        }
                    }
                    PacketType.CLIPBOARD_SYNC -> {
                        if (_hostStatus.value.allowClipboard) {
                            onRemoteClipboard(String(pkt.payload, Charsets.UTF_8))
                        }
                    }
                    PacketType.QUALITY_CONFIG -> {
                        val preset = StreamQualityPreset.fromName(String(pkt.payload, Charsets.UTF_8))
                        onQualityRequested(preset)
                    }
                    PacketType.HEARTBEAT_PING -> {
                        WireProtocol.writePacket(dos, PacketType.HEARTBEAT_PONG, pkt.payload, sessionCrypto)
                    }
                    PacketType.SESSION_CLOSE -> {
                        intentionalClose = true
                        reconnectGrant = null
                        break
                    }
                    else -> Unit
                }
            }
            val durationSec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(1L)
            onSessionLogged(peerName, remoteIp, authModeLabel, "COMPLETED", durationSec)
        }.onFailure {
            runCatching { client.close() }
        }

        if (!intentionalClose) {
            reconnectGrant = reconnectGrant?.copy(expiresAtMs = System.currentTimeMillis() + RECONNECT_WINDOW_MS)
        }

        if (activeClientSocket == client) {
            activeClientSocket = null
            activeClientOut = null
            activeCryptoBox = null
            synchronized(pendingH264Queue) { pendingH264Queue.clear() }
            latestPendingJpegFrame.set(null)
            _hostStatus.value = _hostStatus.value.copy(
                e2eEncrypted = false,
                activePeerName = null,
                activePeerIp = null,
                allowTouch = false,
                allowClipboard = false,
                fpsSent = 0,
                kbpsSent = 0,
            )
        }
    }

    private fun recordAuthFailure(remoteIp: String) {
        val current = failureTracker[remoteIp]
        val nextFailures = (current?.consecutiveFailures ?: 0) + 1
        val lockedUntil = if (nextFailures >= MAX_CONSECUTIVE_FAILURES) {
            _hostNotice.tryEmit("Rate-limited $remoteIp for 60s after $nextFailures failed auth attempts")
            System.currentTimeMillis() + LOCKOUT_DURATION_MS
        } else {
            0L
        }
        failureTracker[remoteIp] = AuthFailureState(
            consecutiveFailures = if (nextFailures >= MAX_CONSECUTIVE_FAILURES) 0 else nextFailures,
            lockedUntilMs = lockedUntil,
        )
    }

    fun resolveIncomingRequest(accepted: Boolean, allowTouch: Boolean, allowClipboard: Boolean) {
        pendingApprovalDeferred?.complete(
            IncomingApprovalDecision(
                accepted = accepted,
                allowTouch = allowTouch,
                allowClipboard = allowClipboard,
            )
        )
        _pendingIncoming.value = null
    }

    fun sendFrameAsync(width: Int, height: Int, rotation: Int, jpegBytes: ByteArray) {
        if (activeClientOut == null) return
        val encoded = WireProtocol.encodeVideoFrame(
            width = width,
            height = height,
            rotationDegrees = rotation,
            timestampMs = System.currentTimeMillis(),
            jpegBytes = jpegBytes,
        )
        latestPendingJpegFrame.set(encoded)
        triggerQueueDrain()
    }

    fun sendH264NalAsync(
        width: Int,
        height: Int,
        flags: Int,
        presentationTimeUs: Long,
        nalBytes: ByteArray,
        isEssential: Boolean,
    ) {
        if (activeClientOut == null) return
        val encoded = WireProtocol.encodeH264Nal(
            width = width,
            height = height,
            flags = flags,
            presentationTimeUs = presentationTimeUs,
            nalBytes = nalBytes,
        )
        synchronized(pendingH264Queue) {
            // Preserve codec config & keyframes; coalesce excess inter-frames under backpressure
            if (pendingH264Queue.size >= MAX_H264_QUEUE_DEPTH && !isEssential) {
                val firstDroppableIdx = pendingH264Queue.indexOfFirst { !it.second }
                if (firstDroppableIdx >= 0) {
                    pendingH264Queue.removeAt(firstDroppableIdx)
                }
            }
            pendingH264Queue.addLast(encoded to isEssential)
        }
        triggerQueueDrain()
    }

    private fun triggerQueueDrain() {
        if (!isSendingQueue.compareAndSet(false, true)) return
        scope.launch {
            drainOutboundMedia()
        }
    }

    private fun drainOutboundMedia() {
        try {
            do {
                try {
                    while (true) {
                        val h264Next = synchronized(pendingH264Queue) {
                            if (pendingH264Queue.isNotEmpty()) pendingH264Queue.removeFirst().first else null
                        }
                        if (h264Next != null) {
                            val dos = activeClientOut ?: return
                            WireProtocol.writePacket(dos, PacketType.VIDEO_H264_NAL, h264Next, activeCryptoBox)
                            recordSentFrameTelemetry(h264Next.size)
                            continue
                        }

                        val jpegNext = latestPendingJpegFrame.getAndSet(null) ?: break
                        val dos = activeClientOut ?: return
                        WireProtocol.writePacket(dos, PacketType.VIDEO_FRAME, jpegNext, activeCryptoBox)
                        recordSentFrameTelemetry(jpegNext.size)
                    }
                } catch (_: Throwable) {
                    disconnectActiveClient("Client stream closed", clearReconnectGrant = false)
                    return
                } finally {
                    isSendingQueue.set(false)
                }
            } while (hasPendingMedia() && activeClientOut != null && isSendingQueue.compareAndSet(false, true))
        } catch (_: Throwable) {
            isSendingQueue.set(false)
        }
    }

    private fun hasPendingMedia(): Boolean =
        latestPendingJpegFrame.get() != null || synchronized(pendingH264Queue) { pendingH264Queue.isNotEmpty() }

    private fun recordSentFrameTelemetry(byteCount: Int) {
        fpsFrames++
        fpsBytes += byteCount
        val now = System.currentTimeMillis()
        val elapsed = now - fpsWindowStart
        if (elapsed >= 1000L) {
            val fps = ((fpsFrames * 1000L) / elapsed).toInt()
            val kbps = ((fpsBytes * 8L) / elapsed).toInt()
            _hostStatus.value = _hostStatus.value.copy(
                fpsSent = fps,
                kbpsSent = kbps,
            )
            fpsWindowStart = now
            fpsFrames = 0
            fpsBytes = 0L
        }
    }

    fun disconnectActiveClient(
        reason: String = "Disconnected by host",
        clearReconnectGrant: Boolean = true,
    ) {
        if (clearReconnectGrant) {
            reconnectGrant = null
        }
        val dos = activeClientOut
        val sock = activeClientSocket
        val crypto = activeCryptoBox
        activeClientOut = null
        activeClientSocket = null
        activeCryptoBox = null
        latestPendingJpegFrame.set(null)
        synchronized(pendingH264Queue) { pendingH264Queue.clear() }
        if (dos != null) {
            runCatching {
                WireProtocol.writePacket(dos, PacketType.SESSION_CLOSE, reason.toByteArray(Charsets.UTF_8), crypto)
            }
        }
        runCatching { sock?.close() }
        _hostStatus.value = _hostStatus.value.copy(
            e2eEncrypted = false,
            activePeerName = null,
            activePeerIp = null,
            fpsSent = 0,
            kbpsSent = 0,
        )
    }

    fun notifyNotice(message: String) {
        _hostNotice.tryEmit(message)
    }

    fun stop() {
        pendingApprovalDeferred?.complete(
            IncomingApprovalDecision(accepted = false, allowTouch = false, allowClipboard = false)
        )
        _pendingIncoming.value = null
        disconnectActiveClient("Host sharing stopped", clearReconnectGrant = true)
        acceptJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        _hostStatus.value = HostConnectionStatus(isListening = false)
    }

    companion object {
        private const val MAX_CONSECUTIVE_FAILURES = 5
        private const val LOCKOUT_DURATION_MS = 60_000L
        private const val RECONNECT_WINDOW_MS = 120_000L
        private const val MAX_H264_QUEUE_DEPTH = 8
    }
}
