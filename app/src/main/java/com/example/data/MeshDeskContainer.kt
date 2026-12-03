package com.example.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.room.Room
import com.example.host.RemoteInputAccessibilityService
import com.example.network.GitHubGistClient
import com.example.network.P2PClientSession
import com.example.network.P2PServerHost
import com.example.network.RemoteInputAction
import com.example.network.RemoteInputEvent
import com.example.network.StreamQualityPreset
import com.example.network.TailscaleApiClient
import com.example.network.HostAuthSnapshot
import com.example.security.CryptoAuth
import com.example.security.KeystoreDeviceIdentitySigner
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MeshDeskContainer private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    val database: MeshDeskDatabase by lazy {
        Room.databaseBuilder(
            appContext,
            MeshDeskDatabase::class.java,
            "meshdesk.db"
        )
            .addMigrations(MeshDeskDatabase.MIGRATION_1_2)
            .build()
    }

    val settingsStore: SettingsPreferencesStore by lazy { SettingsPreferencesStore(appContext) }
    val peerRepository: PeerRepository by lazy { PeerRepository(database.peerDao(), database.sessionLogDao()) }
    val tailscaleApiClient: TailscaleApiClient by lazy { TailscaleApiClient() }
    val gitHubGistClient: GitHubGistClient by lazy { GitHubGistClient() }
    val clientSession: P2PClientSession by lazy { P2PClientSession() }
    val hostIdentitySigner = KeystoreDeviceIdentitySigner.getOrCreateOrFallback()

    val deskId: String = runCatching {
        CryptoAuth.generateDeterministicDeskId(appContext)
    }.getOrDefault("100 200 300")
    val deviceName: String = "${Build.MANUFACTURER.orEmpty().ifBlank { "Android" }.replaceFirstChar { it.uppercase() }} ${Build.MODEL.orEmpty().ifBlank { "Device" }}".trim()

    private val _sessionPin = MutableStateFlow(CryptoAuth.generateSessionPin())
    val sessionPin: StateFlow<String> = _sessionPin.asStateFlow()

    private val _laserPointerNorm = MutableStateFlow<Pair<Float, Float>?>(null)
    val laserPointerNorm: StateFlow<Pair<Float, Float>?> = _laserPointerNorm.asStateFlow()

    private val _clipboardNotice = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val clipboardNotice: SharedFlow<String> = _clipboardNotice.asSharedFlow()

    private val cachedSettingsRef = AtomicReference(MeshDeskSettings())
    private var screenDimensions: Pair<Int, Int> = 1080 to 1920

    @Volatile
    var onHostQualityChangeListener: ((StreamQualityPreset) -> Unit)? = null

    val serverHost: P2PServerHost = P2PServerHost(
        authSnapshotProvider = {
            val s = cachedSettingsRef.get()
            HostAuthSnapshot(
                hostName = deviceName,
                hostDeskId = deskId,
                currentPin = _sessionPin.value,
                unattendedEnabled = s.unattendedEnabled,
                unattendedSaltHex = s.unattendedSaltHex,
                unattendedVerifierHex = s.unattendedVerifierHex,
                allowTouchDefault = s.allowTouchDefault,
                allowClipboardDefault = s.allowClipboardDefault,
            )
        },
        screenSizeProvider = { screenDimensions },
        onRemoteInput = { event -> dispatchRemoteInput(event) },
        onRemoteClipboard = { text -> applyIncomingClipboard(text) },
        onQualityRequested = { preset -> onHostQualityChangeListener?.invoke(preset) },
        onSessionLogged = { peerName, peerIp, authMethod, outcome, durationSec, avgRttMs ->
            scope.launch {
                peerRepository.logSession(
                    SessionLogEntity(
                        peerName = peerName,
                        peerIp = peerIp,
                        role = "HOST",
                        authMethod = authMethod,
                        startedAtMs = System.currentTimeMillis(),
                        durationSeconds = durationSec,
                        avgRttMs = avgRttMs,
                        outcome = outcome,
                    )
                )
            }
        },
        identitySigner = hostIdentitySigner,
        onPinRotationRequested = { reason ->
            rotatePin()
            serverHost.notifyNotice("Session PIN rotated ($reason)")
        },
    )

    init {
        scope.launch {
            settingsStore.settingsFlow.collect { latest ->
                cachedSettingsRef.set(latest)
            }
        }
        scope.launch {
            clientSession.sessionFinishedLog.collect { event ->
                peerRepository.logSession(
                    SessionLogEntity(
                        peerName = event.hostName,
                        peerIp = event.targetHost,
                        role = "CONTROLLER",
                        authMethod = event.authMethod,
                        startedAtMs = event.startedAtMs,
                        durationSeconds = event.durationSeconds,
                        avgRttMs = event.avgRttMs,
                        outcome = event.outcome,
                    )
                )
            }
        }
    }

    fun currentQualityPreset(): StreamQualityPreset = cachedSettingsRef.get().defaultQuality

    fun isTailscaleOnlyEnabled(): Boolean = true

    fun isKeepAwakeEnabled(): Boolean = cachedSettingsRef.get().keepAwakeWhileHosting

    fun defaultAllowClipboard(): Boolean = cachedSettingsRef.get().allowClipboardDefault

    fun currentListenPort(): Int = cachedSettingsRef.get().listenPort

    fun rotatePin(): String {
        val next = CryptoAuth.generateSessionPin()
        _sessionPin.value = next
        return next
    }

    fun updateHostScreenDimensions(width: Int, height: Int) {
        screenDimensions = width to height
    }

    private fun dispatchRemoteInput(event: RemoteInputEvent) {
        if (event.action == RemoteInputAction.LASER_POINTER) {
            _laserPointerNorm.value = event.normX to event.normY
            return
        }
        val service = RemoteInputAccessibilityService.instance
        if (service != null) {
            mainHandler.post { service.executeRemoteEvent(event) }
        }
    }

    private fun applyIncomingClipboard(text: String) {
        mainHandler.post {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("MeshDesk Peer Clipboard", text))
            _clipboardNotice.tryEmit("Clipboard synced from remote peer")
        }
    }

    suspend fun refreshSettingsSnapshot(): MeshDeskSettings {
        val s = settingsStore.settingsFlow.first()
        cachedSettingsRef.set(s)
        return s
    }

    companion object {
        @Volatile
        private var INSTANCE: MeshDeskContainer? = null

        fun get(context: Context): MeshDeskContainer =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: MeshDeskContainer(context).also { INSTANCE = it }
            }
    }
}
