package com.example.network

import android.content.Context
import com.example.security.CryptoAuth
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DiagnosticStep(
    val title: String,
    val passed: Boolean,
    val detail: String,
)

data class ReachabilityDiagnosticReport(
    val targetInput: String,
    val resolvedIp: String?,
    val port: Int,
    val reachable: Boolean,
    val rttMs: Long?,
    val remoteHostName: String?,
    val remoteDeskId: String?,
    val summary: String,
    val steps: List<DiagnosticStep>,
)

object NetworkDiagnostics {

    suspend fun diagnoseReachability(
        context: Context,
        rawInput: String,
        defaultPort: Int,
        tailscaleOnly: Boolean = true,
    ): ReachabilityDiagnosticReport = withContext(Dispatchers.IO) {
        val steps = mutableListOf<DiagnosticStep>()
        val localSnapshot = TailscaleInterfaceScanner.scan(context)
        val localReady = localSnapshot.isTailscaleReady
        steps += DiagnosticStep(
            title = "Local Tailscale VPN",
            passed = localReady,
            detail = if (localReady) {
                val code = InviteCodeCodec.encodeTailscaleIp(localSnapshot.tailscaleIp!!) ?: "—"
                "Active on ${localSnapshot.tailscaleIp} (Invite $code)"
            } else {
                "Tailscale interface (100.64.0.0/10) not detected. Connect Tailscale VPN first."
            },
        )

        val trimmed = rawInput.trim()
        var parsedHost = trimmed
        var parsedPort = defaultPort.coerceIn(1024, 65535)
        if (trimmed.contains(":") && !trimmed.startsWith("[")) {
            val h = trimmed.substringBeforeLast(":").trim()
            val p = trimmed.substringAfterLast(":").trim().toIntOrNull()
            if (h.isNotEmpty() && p != null && p in 1024..65535) {
                parsedHost = h
                parsedPort = p
            }
        }

        val digitsOnly = parsedHost.filter { it.isDigit() }
        val isNineDigits = parsedHost.replace(" ", "").all { it.isDigit() } && digitsOnly.length == 9
        val targetHost = if (isNineDigits) {
            InviteCodeCodec.decodeTailscaleIp(digitsOnly)
        } else {
            parsedHost.ifBlank { null }
        }

        if (targetHost == null) {
            steps += DiagnosticStep(
                title = "Address / Invite Code",
                passed = false,
                detail = "Invalid 9-digit Invite Code or empty target address.",
            )
            return@withContext ReachabilityDiagnosticReport(
                targetInput = rawInput,
                resolvedIp = null,
                port = parsedPort,
                reachable = false,
                rttMs = null,
                remoteHostName = null,
                remoteDeskId = null,
                summary = "Invalid target Invite Code or Tailscale address.",
                steps = steps,
            )
        }

        val resolvedIp = runCatching {
            if (TailscaleInterfaceScanner.isTailscaleCgnatIp(targetHost)) {
                targetHost
            } else {
                val addrs = InetAddress.getAllByName(targetHost)
                addrs.firstOrNull { addr ->
                    val hostAddr = addr.hostAddress.orEmpty()
                    !tailscaleOnly || TailscaleInterfaceScanner.isTailscaleCgnatIp(hostAddr)
                }?.hostAddress ?: addrs.firstOrNull()?.hostAddress
            }
        }.getOrNull()

        val validTailscaleTarget = resolvedIp != null &&
            (!tailscaleOnly || TailscaleInterfaceScanner.isTailscaleCgnatIp(resolvedIp))

        steps += DiagnosticStep(
            title = "Tailscale Mesh Validation",
            passed = validTailscaleTarget,
            detail = when {
                resolvedIp == null -> "Could not resolve '$targetHost'."
                !validTailscaleTarget -> "Blocked: $resolvedIp is outside Tailscale 100.64.0.0/10."
                else -> "Target resolves to Tailscale IP $resolvedIp:$parsedPort"
            },
        )

        if (!validTailscaleTarget) {
            return@withContext ReachabilityDiagnosticReport(
                targetInput = rawInput,
                resolvedIp = resolvedIp,
                port = parsedPort,
                reachable = false,
                rttMs = null,
                remoteHostName = null,
                remoteDeskId = null,
                summary = "Target must be a valid 9-digit Invite Code or 100.x.y.z Tailscale address.",
                steps = steps,
            )
        }

        val probeResult = probeMeshDeskHost(resolvedIp, parsedPort)
        steps += probeResult.step
        ReachabilityDiagnosticReport(
            targetInput = rawInput,
            resolvedIp = resolvedIp,
            port = parsedPort,
            reachable = probeResult.reachable,
            rttMs = probeResult.rttMs,
            remoteHostName = probeResult.hostName,
            remoteDeskId = probeResult.deskId,
            summary = probeResult.summary,
            steps = steps,
        )
    }

    private data class ProbeOutcome(
        val reachable: Boolean,
        val rttMs: Long?,
        val hostName: String?,
        val deskId: String?,
        val summary: String,
        val step: DiagnosticStep,
    )

    private fun probeMeshDeskHost(ip: String, port: Int): ProbeOutcome {
        val sock = Socket()
        return try {
            val startNs = System.nanoTime()
            sock.connect(InetSocketAddress(ip, port), 3_500)
            sock.soTimeout = 3_000
            val tcpRttMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

            val dis = DataInputStream(BufferedInputStream(sock.getInputStream()))
            val pkt = WireProtocol.readRawPacket(dis)
            if (pkt.type == PacketType.AUTH_CHALLENGE) {
                val challenge = WireProtocol.decodeAuthChallenge(pkt.payload)
                val sigValid = CryptoAuth.verifyChallengeSignature(
                    hostIdentityPublicKeyEncoded = challenge.hostIdentityPublicKey,
                    signatureBytes = challenge.hostSignature,
                    hostDeskId = challenge.hostDeskId,
                    nonceHex = challenge.nonceHex,
                    unattendedSaltHex = challenge.unattendedSaltHex,
                    hostEcdhPublicKey = challenge.hostEcdhPublicKey,
                )
                ProbeOutcome(
                    reachable = true,
                    rttMs = tcpRttMs,
                    hostName = challenge.hostName,
                    deskId = challenge.hostDeskId,
                    summary = "Healthy — ${challenge.hostName} ready on $ip:$port (${tcpRttMs}ms TCP RTT)",
                    step = DiagnosticStep(
                        title = "TCP & MeshDesk Handshake Probe",
                        passed = true,
                        detail = "Host '${challenge.hostName}' responded in ${tcpRttMs}ms • Identity Sig: ${if (sigValid) "Verified" else "Unverified"}",
                    ),
                )
            } else {
                ProbeOutcome(
                    reachable = false,
                    rttMs = tcpRttMs,
                    hostName = null,
                    deskId = null,
                    summary = "Port $port answered, but not with a MeshDesk AUTH_CHALLENGE.",
                    step = DiagnosticStep(
                        title = "TCP & MeshDesk Handshake Probe",
                        passed = false,
                        detail = "Unexpected response packet (${pkt.type}) from $ip:$port.",
                    ),
                )
            }
        } catch (err: Throwable) {
            val msg = err.localizedMessage.orEmpty()
            val friendly = when {
                msg.contains("ECONNREFUSED", ignoreCase = true) || msg.contains("refused", ignoreCase = true) ->
                    "Connection refused on $ip:$port — confirm host tapped 'Allow Incoming Sessions' and port matches."
                msg.contains("timed out", ignoreCase = true) ->
                    "Timed out reaching $ip:$port — check that both devices are online in Tailscale."
                else -> "Probe failed: ${msg.ifBlank { err.javaClass.simpleName }}"
            }
            ProbeOutcome(
                reachable = false,
                rttMs = null,
                hostName = null,
                deskId = null,
                summary = friendly,
                step = DiagnosticStep(
                    title = "TCP & MeshDesk Handshake Probe",
                    passed = false,
                    detail = friendly,
                ),
            )
        } finally {
            runCatching { sock.close() }
        }
    }
}
