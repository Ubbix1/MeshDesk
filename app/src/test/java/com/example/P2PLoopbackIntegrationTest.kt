package com.example

import com.example.network.AuthMode
import com.example.network.ClientConnectionState
import com.example.network.HostAuthSnapshot
import com.example.network.P2PClientSession
import com.example.network.P2PServerHost
import com.example.network.RemoteInputAction
import com.example.network.RemoteInputEvent
import com.example.network.StreamQualityPreset
import com.example.security.CryptoAuth
import com.example.security.InMemoryDeviceIdentitySigner
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P2PLoopbackIntegrationTest {

    private data class LoggedEvent(
        val peerName: String,
        val peerIp: String,
        val authMethod: String,
        val outcome: String,
        val durationSec: Long,
        val avgRttMs: Long,
    )

    private suspend fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                delay(20L)
            }
        }
    }

    @Test
    fun pinAuthHandshakeRemoteInputPermissionUpdateAndCleanDisconnectWorkOverLoopback() = runBlocking {
        val signer = InMemoryDeviceIdentitySigner()
        val receivedInputs = CopyOnWriteArrayList<RemoteInputEvent>()
        val receivedClipboards = CopyOnWriteArrayList<String>()
        val serverLogs = CopyOnWriteArrayList<LoggedEvent>()
        val pinRotations = CopyOnWriteArrayList<String>()

        val snapshot = HostAuthSnapshot(
            hostName = "HostPhone",
            hostDeskId = "100 200 300",
            currentPin = "482910",
            unattendedEnabled = false,
            unattendedSaltHex = "",
            unattendedVerifierHex = "",
            allowTouchDefault = true,
            allowClipboardDefault = true,
        )

        val host = P2PServerHost(
            authSnapshotProvider = { snapshot },
            screenSizeProvider = { 1080 to 2400 },
            onRemoteInput = { receivedInputs.add(it) },
            onRemoteClipboard = { receivedClipboards.add(it) },
            onQualityRequested = { _: StreamQualityPreset -> },
            onSessionLogged = { peerName, peerIp, authMethod, outcome, durationSec, avgRttMs ->
                serverLogs.add(LoggedEvent(peerName, peerIp, authMethod, outcome, durationSec, avgRttMs))
            },
            identitySigner = signer,
            onPinRotationRequested = { pinRotations.add(it) },
        )
        val client = P2PClientSession()
        val clientLogs = CopyOnWriteArrayList<String>()
        val logCollector = launch {
            client.sessionFinishedLog.collect { clientLogs.add(it.outcome) }
        }

        try {
            host.start(port = 0, bindIp = "127.0.0.1", tailscaleOnly = false)
            waitUntil { host.hostStatus.value.isListening }
            val port = host.boundPort()

            client.connect(host = "127.0.0.1", port = port, expectedFingerprint = signer.fingerprintHex)
            waitUntil { client.connectionState.value is ClientConnectionState.AwaitingAuth }

            val authJob = launch {
                client.authenticate(
                    mode = AuthMode.PIN,
                    secret = "482910",
                    clientName = "ControllerTablet",
                    clientDeskId = "400 500 600",
                )
            }

            waitUntil { host.pendingIncoming.value != null }
            val incoming = host.pendingIncoming.value!!
            assertEquals("ControllerTablet", incoming.clientName)
            host.resolveIncomingRequest(accepted = true, allowTouch = true, allowClipboard = false)
            authJob.join()

            waitUntil { client.connectionState.value is ClientConnectionState.Connected }
            val connected = client.connectionState.value as ClientConnectionState.Connected
            assertTrue(connected.e2eEncrypted)
            assertTrue(connected.allowTouch)
            assertFalse(connected.allowClipboard)
            assertEquals(signer.fingerprintHex, connected.hostFingerprint)
            assertTrue(host.hostStatus.value.e2eEncrypted)

            // Wait for at least one heartbeat RTT measurement
            waitUntil { client.telemetry.value.rttMs > 0L }

            // Touch input allowed; clipboard blocked initially
            client.sendInputEvent(RemoteInputEvent(RemoteInputAction.TAP, normX = 0.5f, normY = 0.5f))
            client.sendClipboard("ignored-clip")
            waitUntil { receivedInputs.size == 1 }
            delay(80L)
            assertTrue("Clipboard should be ignored while allowClipboard = false", receivedClipboards.isEmpty())

            // Live mid-session permission update enables clipboard and disables touch
            host.updateActivePermissions(allowTouch = false, allowClipboard = true)
            waitUntil {
                val st = client.connectionState.value
                st is ClientConnectionState.Connected && !st.allowTouch && st.allowClipboard
            }

            client.sendClipboard("synced-over-e2e")
            waitUntil { receivedClipboards.size == 1 }
            assertEquals("synced-over-e2e", receivedClipboards.first())

            // Clean disconnect rotates PIN and logs COMPLETED on both host and controller
            client.disconnect(silent = false)
            waitUntil { serverLogs.any { it.outcome == "COMPLETED" } }
            waitUntil { clientLogs.any { it == "COMPLETED" } }
            waitUntil { pinRotations.isNotEmpty() }
        } finally {
            logCollector.cancel()
            client.disconnect(silent = true)
            host.stop()
        }
    }

    @Test
    fun wrongPinTriggersLockoutAndPinRotationAndHostDeclineRejectsCleanly() = runBlocking {
        val signer = InMemoryDeviceIdentitySigner()
        val serverLogs = CopyOnWriteArrayList<LoggedEvent>()
        val pinRotations = CopyOnWriteArrayList<String>()
        var currentPin = "111222"

        val host = P2PServerHost(
            authSnapshotProvider = {
                HostAuthSnapshot(
                    hostName = "HostPhone",
                    hostDeskId = "100 200 300",
                    currentPin = currentPin,
                    unattendedEnabled = false,
                    unattendedSaltHex = "",
                    unattendedVerifierHex = "",
                    allowTouchDefault = true,
                    allowClipboardDefault = true,
                )
            },
            screenSizeProvider = { 1080 to 2400 },
            onRemoteInput = {},
            onRemoteClipboard = {},
            onQualityRequested = {},
            onSessionLogged = { peerName, peerIp, authMethod, outcome, durationSec, avgRttMs ->
                serverLogs.add(LoggedEvent(peerName, peerIp, authMethod, outcome, durationSec, avgRttMs))
            },
            identitySigner = signer,
            onPinRotationRequested = { reason ->
                pinRotations.add(reason)
                currentPin = "999888"
            },
        )
        val client = P2PClientSession()

        try {
            host.start(port = 0, bindIp = "127.0.0.1", tailscaleOnly = false)
            waitUntil { host.hostStatus.value.isListening }
            val port = host.boundPort()

            // 3 consecutive wrong PIN attempts -> 30s lockout + PIN auto-rotation
            repeat(3) {
                client.connect(host = "127.0.0.1", port = port)
                waitUntil { client.connectionState.value is ClientConnectionState.AwaitingAuth }
                client.authenticate(
                    mode = AuthMode.PIN,
                    secret = "000000",
                    clientName = "Attacker",
                    clientDeskId = "999 999 999",
                )
                waitUntil { client.connectionState.value is ClientConnectionState.Error }
            }
            waitUntil { pinRotations.isNotEmpty() }
            assertEquals("999888", currentPin)

            // 4th attempt should be immediately rejected by lockout before challenge/prompt
            client.connect(host = "127.0.0.1", port = port)
            waitUntil { client.connectionState.value is ClientConnectionState.Error }
            waitUntil { serverLogs.any { it.outcome == "AUTH_LOCKED_OUT" } }
        } finally {
            client.disconnect(silent = true)
            host.stop()
        }
    }

    @Test
    fun unattendedPbkdf2AuthHostDeclineTofuMismatchAndTailscaleGuardWorkAsDesigned() = runBlocking {
        val signer = InMemoryDeviceIdentitySigner()
        val salt = CryptoAuth.generateSaltHex()
        val verifier = CryptoAuth.deriveUnattendedVerifier("MyStrongUnattendedPass1!", salt)
        val serverLogs = CopyOnWriteArrayList<LoggedEvent>()
        val pinRotations = CopyOnWriteArrayList<String>()

        val host = P2PServerHost(
            authSnapshotProvider = {
                HostAuthSnapshot(
                    hostName = "UnattendedHost",
                    hostDeskId = "100 200 301",
                    currentPin = "555666",
                    unattendedEnabled = true,
                    unattendedSaltHex = salt,
                    unattendedVerifierHex = verifier,
                    allowTouchDefault = true,
                    allowClipboardDefault = false,
                )
            },
            screenSizeProvider = { 1080 to 2400 },
            onRemoteInput = {},
            onRemoteClipboard = {},
            onQualityRequested = {},
            onSessionLogged = { peerName, peerIp, authMethod, outcome, durationSec, avgRttMs ->
                serverLogs.add(LoggedEvent(peerName, peerIp, authMethod, outcome, durationSec, avgRttMs))
            },
            identitySigner = signer,
            onPinRotationRequested = { pinRotations.add(it) },
        )
        val client = P2PClientSession()

        try {
            // 1) Strict tailscaleOnly = true must block loopback 127.0.0.1
            host.start(port = 0, bindIp = "127.0.0.1", tailscaleOnly = true)
            waitUntil { host.hostStatus.value.isListening }
            client.connect(host = "127.0.0.1", port = host.boundPort())
            waitUntil { client.connectionState.value is ClientConnectionState.Error }
            waitUntil { serverLogs.any { it.outcome == "BLOCKED_NON_TAILSCALE" } }
            client.disconnect(silent = true)
            host.stop()

            // 2) Re-start with tailscaleOnly = false for loopback TOFU + unattended + decline checks
            serverLogs.clear()
            host.start(port = 0, bindIp = "127.0.0.1", tailscaleOnly = false)
            waitUntil { host.hostStatus.value.isListening }
            val port = host.boundPort()

            // TOFU mismatch rejection
            val wrongFp = "deadbeef".repeat(8)
            client.connect(host = "127.0.0.1", port = port, expectedFingerprint = wrongFp)
            waitUntil { client.connectionState.value is ClientConnectionState.Error }
            val tofuError = (client.connectionState.value as ClientConnectionState.Error).message
            assertTrue("Expected key change warning, got: $tofuError", tofuError.contains("Host identity key changed"))
            client.disconnect(silent = true)

            // Unattended PBKDF2 login succeeds without host approval prompt
            client.connect(host = "127.0.0.1", port = port, expectedFingerprint = signer.fingerprintHex)
            waitUntil { client.connectionState.value is ClientConnectionState.AwaitingAuth }
            client.authenticate(
                mode = AuthMode.UNATTENDED,
                secret = "MyStrongUnattendedPass1!",
                clientName = "AdminDevice",
                clientDeskId = "777 888 999",
            )
            waitUntil { client.connectionState.value is ClientConnectionState.Connected }
            val conn = client.connectionState.value as ClientConnectionState.Connected
            assertTrue(conn.allowTouch)
            assertFalse(conn.allowClipboard)
            client.disconnect(silent = false)
            waitUntil { serverLogs.any { it.outcome == "COMPLETED" && it.authMethod == "UNATTENDED" } }

            // Host decline sends encrypted REJECTED and rotates PIN
            client.connect(host = "127.0.0.1", port = port, expectedFingerprint = signer.fingerprintHex)
            waitUntil { client.connectionState.value is ClientConnectionState.AwaitingAuth }
            val declineJob = launch {
                client.authenticate(
                    mode = AuthMode.PIN,
                    secret = "555666",
                    clientName = "GuestViewer",
                    clientDeskId = "123 456 789",
                )
            }
            waitUntil { host.pendingIncoming.value != null }
            host.resolveIncomingRequest(accepted = false, allowTouch = false, allowClipboard = false)
            declineJob.join()
            waitUntil { client.connectionState.value is ClientConnectionState.Error }
            waitUntil { serverLogs.any { it.outcome == "REJECTED" } }
            waitUntil { pinRotations.any { it.contains("declined", ignoreCase = true) } }
        } finally {
            client.disconnect(silent = true)
            host.stop()
        }
    }
}
