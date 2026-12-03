package com.example.network

import com.example.security.CryptoAuth
import com.example.security.DeviceIdentitySigner
import com.example.security.InMemoryDeviceIdentitySigner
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
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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
    val avgRttMs: Long = 0L,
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
    private val onSessionLogged: (
        peerName: String,
        peerIp: String,
        authMethod: String,
        outcome: String,
        durationSec: Long,
        avgRttMs: Long,
    ) -> Unit,
    private val identitySigner: DeviceIdentitySigner = InMemoryDeviceIdentitySigner(),
    private val onPinRotationRequested: ((reason: String) -> Unit)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLock = Any()

    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var acceptJob: Job? = null
    @Volatile
    private var activeClientSocket: Socket? = null
    @Volatile
    private var activeClientOut: DataOutputStream? = null
    @Volatile
    private var activeCryptoBox: SessionCryptoBox? = null
    @Volatile
    private var activeClientDisconnectReason: String? = null
    @Volatile
    private var reconnectGrant: ReconnectGrant? = null
    @Volatile
    var onPeerAuthorizedListener: (() -> Unit)? = null
    @Volatile
    var onIdrSyncRequested: (() -> Unit)? = null

    private var pendingApprovalDeferred: CompletableDeferred<IncomingApprovalDecision>? = null
    private val isSendingQueue = AtomicBoolean(false)
    private val latestPendingJpegFrame = AtomicReference<ByteArray?>(null)
    private val pendingH264Queue = ArrayDeque<Pair<ByteArray, Boolean>>() // (packetBytes, isEssential)
    private val failureTracker = ConcurrentHashMap<String, AuthFailureState>()
    private val globalFailureCount = AtomicInteger(0)
    private val pendingHandshakePermits = Semaphore(MAX_CONCURRENT_PENDING_HANDSHAKES)
    private val lastIdrRequestAtMs = AtomicLong(0L)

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
        synchronized(lifecycleLock) {
            if (acceptJob?.isActive == true) return
            val resolvedBindIp = if (!bindIp.isNullOrBlank()) bindIp else "0.0.0.0"
            val bindAddress = if (!bindIp.isNullOrBlank()) {
                InetAddress.getByName(bindIp)
            } else {
                InetAddress.getByName("0.0.0.0")
            }
            val srv = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(bindAddress, port))
                }
            } catch (err: Throwable) {
                _hostNotice.tryEmit("Host listener failed to bind $resolvedBindIp:$port (${err.localizedMessage ?: "socket error"})")
                _hostStatus.value = HostConnectionStatus(
                    isListening = false,
                    port = port,
                    boundIp = resolvedBindIp,
                    tailscaleOnly = tailscaleOnly,
                )
                return
            }
            serverSocket = srv
            _hostStatus.value = HostConnectionStatus(
                isListening = true,
                port = srv.localPort,
                boundIp = resolvedBindIp,
                tailscaleOnly = tailscaleOnly,
            )

            acceptJob = scope.launch {
                runCatching {
                    while (isActive && !srv.isClosed) {
                        val client = runCatching { srv.accept() }.getOrNull() ?: break
                        scope.launch {
                            handleIncomingClient(client, tailscaleOnly)
                        }
                    }
                }.onFailure { err ->
                    if (!srv.isClosed) {
                        _hostNotice.tryEmit("Host listener stopped: ${err.localizedMessage ?: "socket error"}")
                    }
                }
                if (serverSocket === srv) {
                    _hostStatus.value = _hostStatus.value.copy(isListening = false)
                }
            }
        }
    }

    fun restartListener(
        port: Int,
        bindIp: String?,
        tailscaleOnly: Boolean = true,
    ) {
        synchronized(lifecycleLock) {
            stopInternal(clearActiveClient = true, reason = "Host endpoint reconfigured")
            start(port = port, bindIp = bindIp, tailscaleOnly = tailscaleOnly)
        }
    }

    fun boundPort(): Int = serverSocket?.localPort ?: _hostStatus.value.port

    private suspend fun handleIncomingClient(client: Socket, tailscaleOnly: Boolean) {
        client.tcpNoDelay = true
        val remoteIp = client.inetAddress?.hostAddress ?: "unknown"
        if (tailscaleOnly && !TailscaleInterfaceScanner.isTailscaleCgnatIp(remoteIp)) {
            _hostNotice.tryEmit("Blocked non-Tailscale connection from $remoteIp")
            onSessionLogged("Blocked Peer", remoteIp, "TAILSCALE_GUARD", "BLOCKED_NON_TAILSCALE", 0L, 0L)
            runCatching { client.close() }
            return
        }

        if (!pendingHandshakePermits.tryAcquire()) {
            runCatching {
                val dos = DataOutputStream(BufferedOutputStream(client.getOutputStream()))
                WireProtocol.writePacket(
                    dos,
                    PacketType.AUTH_RESULT,
                    WireProtocol.encodeAuthResult(
                        AuthResultPacket(
                            accepted = false,
                            reason = "Host busy handling other connection attempts.",
                            allowTouch = false,
                            allowClipboard = false,
                            screenWidth = 0,
                            screenHeight = 0,
                        )
                    ),
                )
            }
            runCatching { client.close() }
            return
        }

        var permitHeld = true
        try {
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
                onSessionLogged("Rate-Limited Peer", remoteIp, "RATE_LIMIT", "AUTH_LOCKED_OUT", 0L, 0L)
                runCatching { client.close() }
                return
            }

            val dis = DataInputStream(BufferedInputStream(client.getInputStream()))
            val dos = DataOutputStream(BufferedOutputStream(client.getOutputStream()))

            val snapshot = authSnapshotProvider()
            val nonce = CryptoAuth.generateNonceHex()
            val unattendedReady = snapshot.unattendedEnabled && snapshot.unattendedVerifierHex.isNotBlank()
            val hostEcdhPair = CryptoAuth.generateEphemeralEcKeyPair()
            val hostEcdhPub = hostEcdhPair.public.encoded
            val unattendedSalt = if (unattendedReady) snapshot.unattendedSaltHex else ""
            val hostSig = identitySigner.sign(
                CryptoAuth.buildChallengeSignatureTranscript(
                    hostDeskId = snapshot.hostDeskId,
                    nonceHex = nonce,
                    unattendedSaltHex = unattendedSalt,
                    hostEcdhPublicKey = hostEcdhPub,
                )
            )

            var peerName = "Remote Peer"
            var authModeLabel = "PIN"
            var resolvedAuthMode = AuthMode.PIN
            val startMs = System.currentTimeMillis()
            var closedByRemoteCleanly = false
            var rttSumMs = 0L
            var rttSamples = 0L

            runCatching {
                val challenge = AuthChallengePacket(
                    hostName = snapshot.hostName,
                    hostDeskId = snapshot.hostDeskId,
                    nonceHex = nonce,
                    unattendedAvailable = unattendedReady,
                    unattendedSaltHex = unattendedSalt,
                    hostEcdhPublicKey = hostEcdhPub,
                    hostIdentityPublicKey = identitySigner.publicKeyEncoded,
                    hostSignature = hostSig,
                )
                WireProtocol.writePacket(dos, PacketType.AUTH_CHALLENGE, WireProtocol.encodeAuthChallenge(challenge))

                client.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
                val respPacket = WireProtocol.readPacket(dis)
                if (respPacket.type != PacketType.AUTH_RESPONSE) {
                    throw IllegalStateException("Expected AUTH_RESPONSE")
                }
                val resp = WireProtocol.decodeAuthResponse(respPacket.payload)
                peerName = resp.clientName.ifBlank { "Remote Peer" }
                resolvedAuthMode = resp.authMode
                authModeLabel = resp.authMode.wireValue

                if (resp.clientEcdhPublicKey.isEmpty()) {
                    throw IllegalStateException("Missing client ECDH public key")
                }

                val activeGrant = reconnectGrant
                val verifiedKeyMaterial: String? = when (resp.authMode) {
                    AuthMode.PIN -> {
                        val expected = CryptoAuth.computeBoundChallengeProof(
                            secretKeyMaterial = snapshot.currentPin,
                            nonceHex = nonce,
                            hostDeskId = snapshot.hostDeskId,
                            clientDeskId = resp.clientDeskId,
                            hostEcdhPublicKey = hostEcdhPub,
                            clientEcdhPublicKey = resp.clientEcdhPublicKey,
                        )
                        if (CryptoAuth.constantTimeEquals(expected, resp.proofHex)) snapshot.currentPin else null
                    }
                    AuthMode.UNATTENDED -> {
                        if (!unattendedReady) {
                            null
                        } else {
                            val expected = CryptoAuth.computeBoundChallengeProof(
                                secretKeyMaterial = snapshot.unattendedVerifierHex,
                                nonceHex = nonce,
                                hostDeskId = snapshot.hostDeskId,
                                clientDeskId = resp.clientDeskId,
                                hostEcdhPublicKey = hostEcdhPub,
                                clientEcdhPublicKey = resp.clientEcdhPublicKey,
                            )
                            if (CryptoAuth.constantTimeEquals(expected, resp.proofHex)) snapshot.unattendedVerifierHex else null
                        }
                    }
                    AuthMode.RECONNECT_TOKEN -> {
                        if (activeGrant == null ||
                            System.currentTimeMillis() > activeGrant.expiresAtMs ||
                            activeGrant.peerDeskId != resp.clientDeskId
                        ) {
                            null
                        } else {
                            val expected = CryptoAuth.computeBoundChallengeProof(
                                secretKeyMaterial = activeGrant.tokenHex,
                                nonceHex = nonce,
                                hostDeskId = snapshot.hostDeskId,
                                clientDeskId = resp.clientDeskId,
                                hostEcdhPublicKey = hostEcdhPub,
                                clientEcdhPublicKey = resp.clientEcdhPublicKey,
                            )
                            if (CryptoAuth.constantTimeEquals(expected, resp.proofHex)) activeGrant.tokenHex else null
                        }
                    }
                }

                if (verifiedKeyMaterial == null) {
                    recordAuthFailure(remoteIp, resp.authMode)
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
                    onSessionLogged(peerName, remoteIp, authModeLabel, "AUTH_FAILED", 0L, 0L)
                    client.close()
                    return
                }

                failureTracker.remove(remoteIp)
                globalFailureCount.set(0)

                // Derive authenticated AES-256-GCM session crypto BEFORE transmitting AUTH_RESULT / reconnectToken
                val sessionCrypto = CryptoAuth.deriveSessionCryptoBox(
                    ownPrivateKey = hostEcdhPair.private,
                    peerPublicKeyEncoded = resp.clientEcdhPublicKey,
                    nonceHex = nonce,
                    authKeyMaterial = verifiedKeyMaterial,
                    hostEcdhPublicKey = hostEcdhPub,
                    clientEcdhPublicKey = resp.clientEcdhPublicKey,
                    isHost = true,
                )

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
                            clientName = peerName,
                            clientDeskId = resp.clientDeskId,
                            clientIp = remoteIp,
                        )
                        val result = withTimeoutOrNull(APPROVAL_TIMEOUT_MS) { deferred.await() }
                            ?: IncomingApprovalDecision(accepted = false, allowTouch = false, allowClipboard = false)
                        _pendingIncoming.value = null
                        pendingApprovalDeferred = null
                        result
                    }
                }

                pendingHandshakePermits.release()
                permitHeld = false

                if (!decision.accepted) {
                    WireProtocol.writePacket(
                        out = dos,
                        type = PacketType.ENCRYPTED_AUTH_RESULT,
                        payload = WireProtocol.encodeAuthResult(
                            AuthResultPacket(
                                accepted = false,
                                reason = "Connection declined by host user.",
                                allowTouch = false,
                                allowClipboard = false,
                                screenWidth = 0,
                                screenHeight = 0,
                            )
                        ),
                        cryptoBox = sessionCrypto,
                    )
                    onSessionLogged(peerName, remoteIp, authModeLabel, "REJECTED", 0L, 0L)
                    if (resp.authMode == AuthMode.PIN) {
                        onPinRotationRequested?.invoke("Session declined")
                    }
                    client.close()
                    return
                }

                val newReconnectToken = CryptoAuth.generateNonceHex()
                reconnectGrant = ReconnectGrant(
                    tokenHex = newReconnectToken,
                    peerDeskId = resp.clientDeskId,
                    allowTouch = decision.allowTouch,
                    allowClipboard = decision.allowClipboard,
                    expiresAtMs = System.currentTimeMillis() + RECONNECT_WINDOW_MS,
                )

                disconnectActiveClient("Superseded by new session", clearReconnectGrant = false)
                activeClientDisconnectReason = null
                activeClientSocket = client
                activeClientOut = dos
                activeCryptoBox = sessionCrypto

                val (w, h) = screenSizeProvider()
                WireProtocol.writePacket(
                    out = dos,
                    type = PacketType.ENCRYPTED_AUTH_RESULT,
                    payload = WireProtocol.encodeAuthResult(
                        AuthResultPacket(
                            accepted = true,
                            reason = "Session authorized",
                            allowTouch = decision.allowTouch,
                            allowClipboard = decision.allowClipboard,
                            screenWidth = w,
                            screenHeight = h,
                            reconnectTokenHex = newReconnectToken,
                        )
                    ),
                    cryptoBox = sessionCrypto,
                )
                _hostStatus.value = _hostStatus.value.copy(
                    e2eEncrypted = true,
                    activePeerName = peerName,
                    activePeerIp = remoteIp,
                    allowTouch = decision.allowTouch,
                    allowClipboard = decision.allowClipboard,
                    avgRttMs = 0L,
                )
                onPeerAuthorizedListener?.invoke()

                client.soTimeout = SESSION_READ_TIMEOUT_MS

                while (scope.isActive && !client.isClosed) {
                    val pkt = WireProtocol.readPacket(dis, sessionCrypto)
                    when (pkt.type) {
                        PacketType.INPUT_EVENT -> {
                            if (_hostStatus.value.allowTouch) {
                                onRemoteInput(WireProtocol.decodeInputEvent(pkt.payload))
                            }
                        }
                        PacketType.CLIPBOARD_SYNC -> {
                            if (_hostStatus.value.allowClipboard && pkt.payload.size <= WireProtocol.MAX_CLIPBOARD_BYTES) {
                                onRemoteClipboard(String(pkt.payload, Charsets.UTF_8))
                            }
                        }
                        PacketType.QUALITY_CONFIG -> {
                            val preset = StreamQualityPreset.fromName(String(pkt.payload, Charsets.UTF_8))
                            onQualityRequested(preset)
                        }
                        PacketType.IDR_SYNC_REQUEST -> {
                            requestIdrSyncDebounced()
                        }
                        PacketType.HEARTBEAT_PING -> {
                            val ping = WireProtocol.decodeHeartbeat(pkt.payload)
                            if (ping.lastRttMs > 0L) {
                                rttSumMs += ping.lastRttMs
                                rttSamples++
                                val avg = rttSumMs / rttSamples
                                _hostStatus.value = _hostStatus.value.copy(avgRttMs = avg)
                            }
                            WireProtocol.writePacket(dos, PacketType.HEARTBEAT_PONG, pkt.payload, sessionCrypto)
                        }
                        PacketType.SESSION_CLOSE -> {
                            closedByRemoteCleanly = true
                            reconnectGrant = null
                            break
                        }
                        else -> Unit
                    }
                }

                val durationSec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(1L)
                val avgRtt = if (rttSamples > 0L) rttSumMs / rttSamples else 0L
                val outcome = when {
                    closedByRemoteCleanly -> "COMPLETED"
                    activeClientDisconnectReason != null -> "HOST_DISCONNECTED"
                    else -> "DROPPED"
                }
                onSessionLogged(peerName, remoteIp, authModeLabel, outcome, durationSec, avgRtt)
            }.onFailure {
                runCatching { client.close() }
                if (activeClientSocket === client) {
                    val durationSec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(1L)
                    val avgRtt = if (rttSamples > 0L) rttSumMs / rttSamples else 0L
                    val outcome = if (activeClientDisconnectReason != null) "HOST_DISCONNECTED" else "DROPPED"
                    onSessionLogged(peerName, remoteIp, authModeLabel, outcome, durationSec, avgRtt)
                }
            }

            if (!closedByRemoteCleanly && activeClientDisconnectReason == null) {
                reconnectGrant = reconnectGrant?.copy(expiresAtMs = System.currentTimeMillis() + RECONNECT_WINDOW_MS)
            }

            if (activeClientSocket === client) {
                activeClientSocket = null
                activeClientOut = null
                activeCryptoBox = null
                activeClientDisconnectReason = null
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
                    avgRttMs = 0L,
                )
                if (resolvedAuthMode == AuthMode.PIN && (closedByRemoteCleanly || activeClientDisconnectReason != null)) {
                    onPinRotationRequested?.invoke("PIN rotated after completed session")
                }
            }
        } finally {
            if (permitHeld) {
                pendingHandshakePermits.release()
            }
        }
    }

    private fun recordAuthFailure(remoteIp: String, authMode: AuthMode) {
        val current = failureTracker[remoteIp]
        val nextFailures = (current?.consecutiveFailures ?: 0) + 1
        val totalGlobal = globalFailureCount.incrementAndGet()
        val effectiveFailures = maxOf(nextFailures, totalGlobal)
        val lockoutMs = lockoutDurationMsFor(effectiveFailures)
        val lockedUntil = if (lockoutMs > 0L) {
            _hostNotice.tryEmit(
                "Locked out $remoteIp for ${lockoutMs / 1000L}s after $nextFailures failed attempts"
            )
            System.currentTimeMillis() + lockoutMs
        } else {
            0L
        }
        // Preserve consecutiveFailures across lockouts so backoff escalates exponentially until auth succeeds
        failureTracker[remoteIp] = AuthFailureState(
            consecutiveFailures = nextFailures,
            lockedUntilMs = lockedUntil,
        )
        if (authMode == AuthMode.PIN && nextFailures >= PIN_ROTATE_FAILURE_THRESHOLD) {
            onPinRotationRequested?.invoke("PIN auto-rotated after $nextFailures failed attempts")
        }
    }

    fun updateActivePermissions(allowTouch: Boolean, allowClipboard: Boolean) {
        val dos = activeClientOut
        val crypto = activeCryptoBox
        if (dos == null || crypto == null || _hostStatus.value.activePeerName == null) return

        _hostStatus.value = _hostStatus.value.copy(
            allowTouch = allowTouch,
            allowClipboard = allowClipboard,
        )
        reconnectGrant = reconnectGrant?.copy(
            allowTouch = allowTouch,
            allowClipboard = allowClipboard,
        )
        val payload = WireProtocol.encodePermissionUpdate(
            PermissionUpdatePacket(allowTouch = allowTouch, allowClipboard = allowClipboard)
        )
        scope.launch {
            runCatching {
                WireProtocol.writePacket(dos, PacketType.PERMISSION_UPDATE, payload, crypto)
            }
        }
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
        var droppedCongestedInterFrame = false
        synchronized(pendingH264Queue) {
            if (pendingH264Queue.size >= MAX_H264_QUEUE_DEPTH && !isEssential) {
                // Flush all queued inter-frames so no broken P-frame dependency chain reaches the decoder
                pendingH264Queue.removeAll { !it.second }
                droppedCongestedInterFrame = true
            } else {
                pendingH264Queue.addLast(encoded to isEssential)
            }
        }
        if (droppedCongestedInterFrame) {
            requestIdrSyncDebounced()
            return
        }
        triggerQueueDrain()
    }

    private fun requestIdrSyncDebounced() {
        val now = System.currentTimeMillis()
        val prev = lastIdrRequestAtMs.get()
        if (now - prev >= IDR_DEBOUNCE_MS && lastIdrRequestAtMs.compareAndSet(prev, now)) {
            onIdrSyncRequested?.invoke()
        }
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
        activeClientDisconnectReason = reason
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
            allowTouch = false,
            allowClipboard = false,
            fpsSent = 0,
            kbpsSent = 0,
            avgRttMs = 0L,
        )
    }

    fun notifyNotice(message: String) {
        _hostNotice.tryEmit(message)
    }

    fun stop() {
        synchronized(lifecycleLock) {
            stopInternal(clearActiveClient = true, reason = "Host sharing stopped")
        }
    }

    private fun stopInternal(clearActiveClient: Boolean, reason: String) {
        pendingApprovalDeferred?.complete(
            IncomingApprovalDecision(accepted = false, allowTouch = false, allowClipboard = false)
        )
        _pendingIncoming.value = null
        if (clearActiveClient) {
            disconnectActiveClient(reason, clearReconnectGrant = true)
        }
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _hostStatus.value = HostConnectionStatus(
            isListening = false,
            port = _hostStatus.value.port,
            boundIp = _hostStatus.value.boundIp,
            tailscaleOnly = _hostStatus.value.tailscaleOnly,
        )
    }

    companion object {
        private const val HANDSHAKE_READ_TIMEOUT_MS = 8_000
        private const val APPROVAL_TIMEOUT_MS = 45_000L
        private const val SESSION_READ_TIMEOUT_MS = 15_000
        private const val RECONNECT_WINDOW_MS = 120_000L
        private const val MAX_H264_QUEUE_DEPTH = 8
        private const val MAX_CONCURRENT_PENDING_HANDSHAKES = 4
        private const val PIN_ROTATE_FAILURE_THRESHOLD = 3
        private const val IDR_DEBOUNCE_MS = 500L

        internal fun lockoutDurationMsFor(failures: Int): Long = when {
            failures < 3 -> 0L
            failures == 3 -> 30_000L
            failures == 4 -> 60_000L
            failures == 5 -> 180_000L
            failures == 6 -> 600_000L
            else -> 1_800_000L
        }
    }
}
