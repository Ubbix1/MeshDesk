package com.example.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.MeshDeskContainer
import com.example.data.MeshDeskSettings
import com.example.data.SavedPeerEntity
import com.example.data.SessionLogEntity
import com.example.host.RemoteHostService
import com.example.host.RemoteInputAccessibilityService
import com.example.network.AuthMode
import com.example.network.ClientConnectionState
import com.example.network.HostConnectionStatus
import com.example.network.InviteCodeCodec
import com.example.network.LocalNetworkSnapshot
import com.example.network.NetworkDiagnostics
import com.example.network.PendingIncomingRequest
import com.example.network.ReachabilityDiagnosticReport
import com.example.network.RemoteInputEvent
import com.example.network.RemoteScreenFrame
import com.example.network.SessionTelemetry
import com.example.network.StreamQualityPreset
import com.example.network.TailnetPeer
import com.example.network.TailscaleInterfaceScanner
import com.example.network.WireProtocol
import com.example.security.CryptoAuth
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface TailnetDiscoveryState {
    data object Idle : TailnetDiscoveryState
    data object Loading : TailnetDiscoveryState
    data class Loaded(val peers: List<TailnetPeer>) : TailnetDiscoveryState
    data class Error(val message: String) : TailnetDiscoveryState
}

sealed interface DiagnosticUiState {
    data object Idle : DiagnosticUiState
    data class Running(val target: String) : DiagnosticUiState
    data class Ready(val report: ReachabilityDiagnosticReport) : DiagnosticUiState
}

class MeshDeskViewModel(application: Application) : AndroidViewModel(application) {

    private val container = MeshDeskContainer.get(application)

    val deskId: String = container.deskId
    val deviceName: String = container.deviceName

    val sessionPin: StateFlow<String> = container.sessionPin
    val isHosting: StateFlow<Boolean> = RemoteHostService.isHosting
    val accessibilityReady: StateFlow<Boolean> = RemoteInputAccessibilityService.isRunning
    val hostStatus: StateFlow<HostConnectionStatus> = container.serverHost.hostStatus
    val pendingIncoming: StateFlow<PendingIncomingRequest?> = container.serverHost.pendingIncoming

    val clientConnectionState: StateFlow<ClientConnectionState> = container.clientSession.connectionState
    val remoteFrame: StateFlow<RemoteScreenFrame?> = container.clientSession.remoteFrame
    val h264Dimensions: StateFlow<Pair<Int, Int>?> = container.clientSession.h264Dimensions
    val telemetry: StateFlow<SessionTelemetry> = container.clientSession.telemetry
    val laserPointerNorm: StateFlow<Pair<Float, Float>?> = container.laserPointerNorm

    val savedPeers: StateFlow<List<SavedPeerEntity>> = container.peerRepository.savedPeers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val sessionLogs: StateFlow<List<SessionLogEntity>> = container.peerRepository.sessionLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settings: StateFlow<MeshDeskSettings> = container.settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MeshDeskSettings())

    private val _networkSnapshot = MutableStateFlow(
        LocalNetworkSnapshot(
            tailscaleIp = null,
            tailscaleInterfaceName = null,
            localLanIp = null,
            vpnTransportActive = false,
        )
    )
    val networkSnapshot: StateFlow<LocalNetworkSnapshot> = _networkSnapshot.asStateFlow()

    val tailscaleInviteCode: StateFlow<String?> = _networkSnapshot
        .map { snap -> snap.tailscaleIp?.let { InviteCodeCodec.encodeTailscaleIp(it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _tailnetState = MutableStateFlow<TailnetDiscoveryState>(TailnetDiscoveryState.Idle)
    val tailnetState: StateFlow<TailnetDiscoveryState> = _tailnetState.asStateFlow()

    private val _diagnosticState = MutableStateFlow<DiagnosticUiState>(DiagnosticUiState.Idle)
    val diagnosticState: StateFlow<DiagnosticUiState> = _diagnosticState.asStateFlow()

    private val _isSyncingGist = MutableStateFlow(false)
    val isSyncingGist: StateFlow<Boolean> = _isSyncingGist.asStateFlow()

    private val _uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val uiMessages: SharedFlow<String> = _uiMessages.asSharedFlow()

    private var lastTargetPort: Int = WireProtocol.DEFAULT_PORT

    init {
        viewModelScope.launch {
            TailscaleInterfaceScanner.observeNetworkChanges(getApplication()).collect { snapshot ->
                _networkSnapshot.value = snapshot
            }
        }
        viewModelScope.launch {
            container.serverHost.hostNotice.collect { msg ->
                _uiMessages.tryEmit(msg)
            }
        }
        viewModelScope.launch {
            container.clipboardNotice.collect { msg ->
                _uiMessages.tryEmit(msg)
            }
        }
        viewModelScope.launch {
            container.clientSession.incomingClipboard.collect { clipText ->
                val cm = getApplication<Application>()
                    .getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("MeshDesk Remote Clipboard", clipText))
                _uiMessages.tryEmit("Remote clipboard copied to device")
            }
        }
        viewModelScope.launch {
            container.clientSession.sessionClosedEvent.collect { reason ->
                _uiMessages.tryEmit(reason)
            }
        }
        viewModelScope.launch {
            container.clientSession.connectionState.collect { state ->
                if (state is ClientConnectionState.Connected) {
                    container.peerRepository.saveOrUpdatePeer(
                        alias = state.hostName,
                        deskId = state.hostDeskId,
                        tailscaleIp = state.targetHost,
                        port = lastTargetPort,
                        osType = "android",
                        overwriteAlias = false,
                        hostIdentityFingerprint = state.hostFingerprint,
                    )
                }
            }
        }
    }

    fun refreshNetworkStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            _networkSnapshot.value = TailscaleInterfaceScanner.scan(getApplication())
        }
    }

    fun rotatePin() {
        container.rotatePin()
        _uiMessages.tryEmit("Rotated 6-digit Session PIN")
    }

    fun resolveIncomingRequest(accepted: Boolean, allowTouch: Boolean, allowClipboard: Boolean) {
        container.serverHost.resolveIncomingRequest(accepted, allowTouch, allowClipboard)
    }

    fun updateHostPermissions(allowTouch: Boolean, allowClipboard: Boolean) {
        container.serverHost.updateActivePermissions(allowTouch, allowClipboard)
    }

    fun disconnectActiveHostClient() {
        container.serverHost.disconnectActiveClient("Disconnected by host")
        _uiMessages.tryEmit("Disconnected remote viewer")
    }

    fun connectToPeer(addressOrDeskId: String, port: Int = settings.value.listenPort) {
        val parsed = parsePeerTargetInput(addressOrDeskId, port, savedPeers.value)
        if (parsed == null) {
            _uiMessages.tryEmit("Enter a valid 9-digit Tailscale Invite Code, 100.x.y.z IP, or .ts.net host.")
            return
        }

        val (targetHost, targetPort) = parsed
        val isExplicitTailscaleIp = TailscaleInterfaceScanner.isTailscaleCgnatIp(targetHost)
        val isMagicDnsHost = targetHost.endsWith(".ts.net", ignoreCase = true)
        if (!isExplicitTailscaleIp && !isMagicDnsHost) {
            _uiMessages.tryEmit("Strict Tailscale-Only mode: enter a 9-digit Invite Code, 100.x.y.z IP, or .ts.net host.")
            return
        }

        lastTargetPort = targetPort
        viewModelScope.launch {
            val resolvedIp = if (isExplicitTailscaleIp) {
                targetHost
            } else {
                withContext(Dispatchers.IO) {
                    runCatching {
                        InetAddress.getAllByName(targetHost)
                            .mapNotNull { it.hostAddress }
                            .firstOrNull { TailscaleInterfaceScanner.isTailscaleCgnatIp(it) }
                    }.getOrNull()
                }
            }

            if (resolvedIp == null || !TailscaleInterfaceScanner.isTailscaleCgnatIp(resolvedIp)) {
                _uiMessages.tryEmit("Blocked: '$targetHost' did not resolve to a Tailscale 100.64.0.0/10 IP.")
                return@launch
            }

            val pinnedFp = container.peerRepository.findPeerByIp(resolvedIp)
                ?.hostIdentityFingerprint
                ?.takeIf { it.isNotBlank() }

            container.clientSession.connect(
                host = resolvedIp,
                port = targetPort,
                expectedFingerprint = pinnedFp,
            )
        }
    }

    fun diagnoseConnection(addressOrDeskId: String, port: Int = settings.value.listenPort) {
        val target = addressOrDeskId.trim()
        if (target.isEmpty()) {
            _uiMessages.tryEmit("Enter an Invite Code or 100.x.y.z address to diagnose.")
            return
        }
        viewModelScope.launch {
            _diagnosticState.value = DiagnosticUiState.Running(target)
            val report = NetworkDiagnostics.diagnoseReachability(
                context = getApplication(),
                rawInput = target,
                defaultPort = port,
                tailscaleOnly = true,
            )
            _diagnosticState.value = DiagnosticUiState.Ready(report)
        }
    }

    fun dismissDiagnostic() {
        _diagnosticState.value = DiagnosticUiState.Idle
    }

    fun submitAuthSecret(mode: AuthMode, secret: String) {
        if (secret.isBlank()) {
            _uiMessages.tryEmit("Enter your ${if (mode == AuthMode.PIN) "Session PIN" else "Unattended Password"}.")
            return
        }
        viewModelScope.launch {
            container.clientSession.authenticate(
                mode = mode,
                secret = secret,
                clientName = deviceName,
                clientDeskId = deskId,
            )
        }
    }

    fun cancelConnectingOrAuth() {
        container.clientSession.disconnect()
    }

    fun attachVideoSurface(surface: Surface?) {
        container.clientSession.attachH264Surface(surface)
    }

    fun detachVideoSurface(surface: Surface) {
        container.clientSession.detachH264Surface(surface)
    }

    fun disconnectControllerSession() {
        container.clientSession.disconnect()
    }

    fun sendRemoteInput(event: RemoteInputEvent) {
        container.clientSession.sendInputEvent(event)
    }

    fun pushLocalClipboardToRemote() {
        val cm = getApplication<Application>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(getApplication())?.toString().orEmpty()
        if (text.isBlank()) {
            _uiMessages.tryEmit("Device clipboard is empty")
            return
        }
        container.clientSession.sendClipboard(text)
        _uiMessages.tryEmit("Sent clipboard to remote host")
    }

    fun setStreamQualityPreset(preset: StreamQualityPreset) {
        container.clientSession.setQualityPreset(preset)
    }

    fun saveManualPeer(alias: String, deskId: String, tailscaleIp: String, port: Int, osType: String) {
        val cleanIp = tailscaleIp.trim()
        val isTailscale = TailscaleInterfaceScanner.isTailscaleCgnatIp(cleanIp) ||
            cleanIp.endsWith(".ts.net", ignoreCase = true)
        if (!isTailscale) {
            _uiMessages.tryEmit("Strict Tailscale-Only mode: peer must be a 100.x.y.z IP or .ts.net host.")
            return
        }
        viewModelScope.launch {
            container.peerRepository.saveOrUpdatePeer(
                alias = alias,
                deskId = deskId,
                tailscaleIp = cleanIp,
                port = port.coerceIn(1024, 65535),
                osType = osType,
                overwriteAlias = true,
            )
            _uiMessages.tryEmit("Saved ${alias.ifBlank { cleanIp }} to Address Book")
        }
    }

    fun renameSavedPeer(id: Long, newAlias: String) {
        val clean = newAlias.trim()
        if (clean.isEmpty()) {
            _uiMessages.tryEmit("Device nickname cannot be empty.")
            return
        }
        viewModelScope.launch {
            container.peerRepository.renamePeer(id, clean)
            _uiMessages.tryEmit("Renamed peer to $clean")
        }
    }

    fun resetPeerTrustedFingerprint(id: Long) {
        viewModelScope.launch {
            container.peerRepository.resetPeerFingerprint(id)
            _uiMessages.tryEmit("Cleared trusted host identity pin; next connect will re-pin key.")
        }
    }

    fun toggleFavoritePeer(peer: SavedPeerEntity) {
        viewModelScope.launch {
            container.peerRepository.toggleFavorite(peer)
        }
    }

    fun deletePeer(id: Long) {
        viewModelScope.launch {
            container.peerRepository.deletePeer(id)
            _uiMessages.tryEmit("Removed peer from Address Book")
        }
    }

    fun syncTailnetDevices(tokenInput: String, tailnetInput: String) {
        viewModelScope.launch {
            val credResult = container.settingsStore.updateTailscaleCredentials(tokenInput, tailnetInput)
            if (credResult.isFailure) {
                val msg = credResult.exceptionOrNull()?.localizedMessage
                    ?: "Secure credential encryption failed in Android Keystore."
                _tailnetState.value = TailnetDiscoveryState.Error(msg)
                _uiMessages.tryEmit(msg)
                return@launch
            }
            _tailnetState.value = TailnetDiscoveryState.Loading
            val res = container.tailscaleApiClient.fetchDevices(tokenInput, tailnetInput)
            _tailnetState.value = res.fold(
                onSuccess = { peers -> TailnetDiscoveryState.Loaded(peers) },
                onFailure = { err -> TailnetDiscoveryState.Error(err.localizedMessage ?: "Tailscale sync failed") }
            )
        }
    }

    fun bookmarkTailnetPeer(peer: TailnetPeer) {
        viewModelScope.launch {
            container.peerRepository.saveOrUpdatePeer(
                alias = peer.hostname,
                deskId = "--- --- ---",
                tailscaleIp = peer.tailscaleIpv4,
                port = settings.value.listenPort,
                osType = peer.os,
                overwriteAlias = false,
            )
            _uiMessages.tryEmit("Saved ${peer.hostname} (${peer.tailscaleIpv4})")
        }
    }

    fun saveUnattendedSettings(enabled: Boolean, newPassword: String?) {
        viewModelScope.launch {
            val current = container.settingsStore.settingsFlow.first()
            if (!newPassword.isNullOrBlank() && !CryptoAuth.isValidUnattendedPassword(newPassword)) {
                _uiMessages.tryEmit(
                    "Unattended Password must be at least ${CryptoAuth.MIN_UNATTENDED_PASSWORD_LENGTH} characters."
                )
                return@launch
            }
            if (enabled && newPassword.isNullOrBlank() && current.unattendedVerifierHex.isBlank()) {
                _uiMessages.tryEmit(
                    "Set a ${CryptoAuth.MIN_UNATTENDED_PASSWORD_LENGTH}+ character Unattended Password before enabling."
                )
                return@launch
            }
            container.settingsStore.setUnattendedAccess(enabled, newPassword)
            container.refreshSettingsSnapshot()
            _uiMessages.tryEmit(
                if (enabled) "Unattended Access enabled" else "Unattended Access disabled"
            )
        }
    }

    fun saveDefaultPermissions(allowTouch: Boolean, allowClipboard: Boolean) {
        viewModelScope.launch {
            container.settingsStore.updateDefaultPermissions(allowTouch, allowClipboard)
            container.refreshSettingsSnapshot()
        }
    }

    fun saveKeepAwakeWhileHosting(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.updateKeepAwakeWhileHosting(enabled)
            container.refreshSettingsSnapshot()
            _uiMessages.tryEmit(
                if (enabled) "Keep-Awake while hosting enabled" else "Keep-Awake while hosting disabled"
            )
        }
    }

    fun saveListenPort(port: Int) {
        viewModelScope.launch {
            container.settingsStore.updateListenPort(port)
            container.refreshSettingsSnapshot()
            _uiMessages.tryEmit("Host listen port updated to ${port.coerceIn(1024, 65535)}")
        }
    }

    fun saveDefaultQuality(preset: StreamQualityPreset) {
        viewModelScope.launch {
            container.settingsStore.updateDefaultQuality(preset)
            container.refreshSettingsSnapshot()
        }
    }

    fun exportPeersToGist(patToken: String, gistId: String) {
        viewModelScope.launch {
            _isSyncingGist.value = true
            val credResult = container.settingsStore.updateGitHubSyncCredentials(patToken, gistId)
            if (credResult.isFailure) {
                _uiMessages.tryEmit(
                    credResult.exceptionOrNull()?.localizedMessage
                        ?: "Android Keystore failed to encrypt GitHub token."
                )
                _isSyncingGist.value = false
                return@launch
            }
            val json = container.peerRepository.serializePeersToJson(savedPeers.value)
            val result = container.gitHubGistClient.exportPeersToGist(patToken, gistId, json)
            result.fold(
                onSuccess = { syncRes ->
                    container.settingsStore.updateSavedGistId(syncRes.gistId)
                    _uiMessages.tryEmit("Backed up ${savedPeers.value.size} peers to private Gist ${syncRes.gistId.take(8)}…")
                },
                onFailure = { err ->
                    _uiMessages.tryEmit(err.localizedMessage ?: "GitHub Gist export failed")
                }
            )
            _isSyncingGist.value = false
        }
    }

    fun importPeersFromGist(patToken: String, gistId: String) {
        viewModelScope.launch {
            _isSyncingGist.value = true
            val credResult = container.settingsStore.updateGitHubSyncCredentials(patToken, gistId)
            if (credResult.isFailure) {
                _uiMessages.tryEmit(
                    credResult.exceptionOrNull()?.localizedMessage
                        ?: "Android Keystore failed to encrypt GitHub token."
                )
                _isSyncingGist.value = false
                return@launch
            }
            val result = container.gitHubGistClient.importPeersFromGist(patToken, gistId)
            result.fold(
                onSuccess = { json ->
                    runCatching {
                        val count = container.peerRepository.importPeersFromJson(json)
                        _uiMessages.tryEmit("Restored $count peer(s) from GitHub Gist")
                    }.onFailure {
                        _uiMessages.tryEmit("Invalid backup JSON format inside Gist.")
                    }
                },
                onFailure = { err ->
                    _uiMessages.tryEmit(err.localizedMessage ?: "GitHub Gist import failed")
                }
            )
            _isSyncingGist.value = false
        }
    }

    fun clearSessionLogs() {
        viewModelScope.launch {
            container.peerRepository.clearSessionLogs()
            _uiMessages.tryEmit("Cleared session audit history")
        }
    }

    fun copyToClipboard(label: String, value: String) {
        val cm = getApplication<Application>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
        _uiMessages.tryEmit("Copied $label to clipboard")
    }

    fun notifyMessage(message: String) {
        _uiMessages.tryEmit(message)
    }

    companion object {
        internal fun parsePeerTargetInput(
            addressOrDeskId: String,
            defaultPort: Int,
            savedPeers: List<SavedPeerEntity>,
        ): Pair<String, Int>? {
            val rawInput = addressOrDeskId.trim()
            if (rawInput.isEmpty()) return null

            var parsedHost = rawInput
            var parsedPort = defaultPort.coerceIn(1024, 65535)
            if (rawInput.contains(":") && !rawInput.startsWith("[")) {
                val hostPart = rawInput.substringBeforeLast(":").trim()
                val portPart = rawInput.substringAfterLast(":").trim().toIntOrNull()
                if (hostPart.isNotEmpty() && portPart != null && portPart in 1024..65535) {
                    parsedHost = hostPart
                    parsedPort = portPart
                }
            }

            val normalizedDigits = parsedHost.filter { it.isDigit() }
            val isNineDigitCode = parsedHost.replace(" ", "").all { it.isDigit() } && normalizedDigits.length == 9
            val decodedInviteIp = if (isNineDigitCode) InviteCodeCodec.decodeTailscaleIp(normalizedDigits) else null
            val resolvedPeer = if (isNineDigitCode && decodedInviteIp == null) {
                savedPeers.firstOrNull { it.deskId.replace(" ", "") == normalizedDigits }
            } else null

            if (isNineDigitCode && decodedInviteIp == null && resolvedPeer == null) {
                return null
            }

            val targetHost = decodedInviteIp ?: resolvedPeer?.tailscaleIp ?: parsedHost
            val targetPort = resolvedPeer?.port ?: parsedPort
            return targetHost to targetPort
        }

        fun provideFactory(application: Application): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MeshDeskViewModel(application) as T
                }
            }
    }
}
