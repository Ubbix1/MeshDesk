package com.example.network

import com.example.security.SessionCryptoBox
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

enum class PacketType(val code: Byte) {
    AUTH_CHALLENGE(0x01),
    AUTH_RESPONSE(0x02),
    AUTH_RESULT(0x03),
    VIDEO_FRAME(0x04),
    INPUT_EVENT(0x05),
    CLIPBOARD_SYNC(0x06),
    QUALITY_CONFIG(0x07),
    HEARTBEAT_PING(0x08),
    HEARTBEAT_PONG(0x09),
    SESSION_CLOSE(0x0A),
    VIDEO_H264_NAL(0x0B);

    companion object {
        fun fromCode(code: Byte): PacketType? = entries.firstOrNull { it.code == code }
    }
}

enum class AuthMode(val wireValue: String) {
    PIN("PIN"),
    UNATTENDED("UNATTENDED"),
    RECONNECT_TOKEN("RECONNECT_TOKEN");

    companion object {
        fun fromWire(value: String): AuthMode =
            entries.firstOrNull { it.wireValue == value } ?: PIN
    }
}

enum class StreamQualityPreset(
    val label: String,
    val jpegQuality: Int,
    val scaleFactor: Float,
    val targetFps: Int,
    val h264Fps: Int,
    val h264BitrateBps: Int,
) {
    LOW_LATENCY("Low Latency", jpegQuality = 48, scaleFactor = 0.55f, targetFps = 24, h264Fps = 60, h264BitrateBps = 1_600_000),
    BALANCED("Balanced", jpegQuality = 68, scaleFactor = 0.72f, targetFps = 20, h264Fps = 30, h264BitrateBps = 3_200_000),
    CRISP("Crisp HD", jpegQuality = 84, scaleFactor = 0.90f, targetFps = 15, h264Fps = 30, h264BitrateBps = 6_000_000);

    companion object {
        fun fromName(name: String): StreamQualityPreset =
            entries.firstOrNull { it.name == name } ?: BALANCED
    }
}

enum class RemoteInputAction {
    TAP,
    LONG_PRESS,
    DOUBLE_TAP,
    SWIPE,
    SCROLL,
    PINCH,
    KEY_TEXT,
    KEY_BACKSPACE,
    KEY_ENTER,
    GLOBAL_BACK,
    GLOBAL_HOME,
    GLOBAL_RECENTS,
    GLOBAL_NOTIFICATIONS,
    GLOBAL_QUICK_SETTINGS,
    GLOBAL_LOCK_SCREEN,
    LASER_POINTER
}

data class AuthChallengePacket(
    val hostName: String,
    val hostDeskId: String,
    val nonceHex: String,
    val unattendedAvailable: Boolean,
    val unattendedSaltHex: String,
    val hostEcdhPublicKey: ByteArray = ByteArray(0),
)

data class AuthResponsePacket(
    val authMode: AuthMode,
    val proofHex: String,
    val clientName: String,
    val clientDeskId: String,
    val clientEcdhPublicKey: ByteArray = ByteArray(0),
)

data class AuthResultPacket(
    val accepted: Boolean,
    val reason: String,
    val allowTouch: Boolean,
    val allowClipboard: Boolean,
    val screenWidth: Int,
    val screenHeight: Int,
    val reconnectTokenHex: String = "",
)

data class VideoFramePacket(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val timestampMs: Long,
    val jpegBytes: ByteArray,
)

data class H264NalPacket(
    val width: Int,
    val height: Int,
    val flags: Int,
    val presentationTimeUs: Long,
    val nalBytes: ByteArray,
)

data class RemoteInputEvent(
    val action: RemoteInputAction,
    val normX: Float = 0.5f,
    val normY: Float = 0.5f,
    val endNormX: Float = 0.5f,
    val endNormY: Float = 0.5f,
    val durationMs: Long = 60L,
    val text: String = "",
)

data class FramePacket(
    val type: PacketType,
    val payload: ByteArray,
)

object WireProtocol {

    const val DEFAULT_PORT = 7070
    private const val MAX_PACKET_BYTES = 8 * 1024 * 1024

    fun writePacket(
        out: DataOutputStream,
        type: PacketType,
        payload: ByteArray,
        cryptoBox: SessionCryptoBox? = null,
    ) {
        val wirePayload = if (cryptoBox != null) cryptoBox.encrypt(payload) else payload
        synchronized(out) {
            out.writeInt(wirePayload.size + 1)
            out.writeByte(type.code.toInt())
            if (wirePayload.isNotEmpty()) {
                out.write(wirePayload)
            }
            out.flush()
        }
    }

    fun readPacket(
        input: DataInputStream,
        cryptoBox: SessionCryptoBox? = null,
    ): FramePacket {
        val totalLen = input.readInt()
        require(totalLen in 1..MAX_PACKET_BYTES) { "Invalid packet length: $totalLen" }
        val typeByte = input.readByte()
        val type = PacketType.fromCode(typeByte)
            ?: throw IllegalStateException("Unknown packet type: $typeByte")
        val payloadLen = totalLen - 1
        val rawPayload = ByteArray(payloadLen)
        if (payloadLen > 0) {
            input.readFully(rawPayload)
        }
        val clearPayload = if (cryptoBox != null) cryptoBox.decrypt(rawPayload) else rawPayload
        return FramePacket(type, clearPayload)
    }

    fun encodeAuthChallenge(packet: AuthChallengePacket): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeUTF(packet.hostName)
            out.writeUTF(packet.hostDeskId)
            out.writeUTF(packet.nonceHex)
            out.writeBoolean(packet.unattendedAvailable)
            out.writeUTF(packet.unattendedSaltHex)
            out.writeInt(packet.hostEcdhPublicKey.size)
            if (packet.hostEcdhPublicKey.isNotEmpty()) {
                out.write(packet.hostEcdhPublicKey)
            }
        }
        return baos.toByteArray()
    }

    fun decodeAuthChallenge(bytes: ByteArray): AuthChallengePacket =
        DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
            val hostName = inp.readUTF()
            val hostDeskId = inp.readUTF()
            val nonceHex = inp.readUTF()
            val unattendedAvailable = inp.readBoolean()
            val unattendedSaltHex = inp.readUTF()
            val keyLen = if (inp.available() >= 4) inp.readInt() else 0
            val hostKey = if (keyLen in 1..4096) ByteArray(keyLen).also { inp.readFully(it) } else ByteArray(0)
            AuthChallengePacket(
                hostName = hostName,
                hostDeskId = hostDeskId,
                nonceHex = nonceHex,
                unattendedAvailable = unattendedAvailable,
                unattendedSaltHex = unattendedSaltHex,
                hostEcdhPublicKey = hostKey,
            )
        }

    fun encodeAuthResponse(packet: AuthResponsePacket): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeUTF(packet.authMode.wireValue)
            out.writeUTF(packet.proofHex)
            out.writeUTF(packet.clientName)
            out.writeUTF(packet.clientDeskId)
            out.writeInt(packet.clientEcdhPublicKey.size)
            if (packet.clientEcdhPublicKey.isNotEmpty()) {
                out.write(packet.clientEcdhPublicKey)
            }
        }
        return baos.toByteArray()
    }

    fun decodeAuthResponse(bytes: ByteArray): AuthResponsePacket =
        DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
            val authMode = AuthMode.fromWire(inp.readUTF())
            val proofHex = inp.readUTF()
            val clientName = inp.readUTF()
            val clientDeskId = inp.readUTF()
            val keyLen = if (inp.available() >= 4) inp.readInt() else 0
            val clientKey = if (keyLen in 1..4096) ByteArray(keyLen).also { inp.readFully(it) } else ByteArray(0)
            AuthResponsePacket(
                authMode = authMode,
                proofHex = proofHex,
                clientName = clientName,
                clientDeskId = clientDeskId,
                clientEcdhPublicKey = clientKey,
            )
        }

    fun encodeAuthResult(packet: AuthResultPacket): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeBoolean(packet.accepted)
            out.writeUTF(packet.reason)
            out.writeBoolean(packet.allowTouch)
            out.writeBoolean(packet.allowClipboard)
            out.writeInt(packet.screenWidth)
            out.writeInt(packet.screenHeight)
            out.writeUTF(packet.reconnectTokenHex)
        }
        return baos.toByteArray()
    }

    fun decodeAuthResult(bytes: ByteArray): AuthResultPacket =
        DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
            val accepted = inp.readBoolean()
            val reason = inp.readUTF()
            val allowTouch = inp.readBoolean()
            val allowClipboard = inp.readBoolean()
            val screenWidth = inp.readInt()
            val screenHeight = inp.readInt()
            val reconnectToken = if (inp.available() > 0) inp.readUTF() else ""
            AuthResultPacket(
                accepted = accepted,
                reason = reason,
                allowTouch = allowTouch,
                allowClipboard = allowClipboard,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                reconnectTokenHex = reconnectToken,
            )
        }

    fun encodeVideoFrame(
        width: Int,
        height: Int,
        rotationDegrees: Int,
        timestampMs: Long,
        jpegBytes: ByteArray,
    ): ByteArray {
        val buffer = ByteBuffer.allocate(20 + jpegBytes.size)
        buffer.putInt(width)
        buffer.putInt(height)
        buffer.putInt(rotationDegrees)
        buffer.putLong(timestampMs)
        buffer.put(jpegBytes)
        return buffer.array()
    }

    fun decodeVideoFrame(bytes: ByteArray): VideoFramePacket {
        val buffer = ByteBuffer.wrap(bytes)
        val width = buffer.int
        val height = buffer.int
        val rotation = buffer.int
        val timestamp = buffer.long
        val jpeg = ByteArray(buffer.remaining())
        buffer.get(jpeg)
        return VideoFramePacket(width, height, rotation, timestamp, jpeg)
    }

    fun encodeH264Nal(
        width: Int,
        height: Int,
        flags: Int,
        presentationTimeUs: Long,
        nalBytes: ByteArray,
    ): ByteArray {
        val buffer = ByteBuffer.allocate(20 + nalBytes.size)
        buffer.putInt(width)
        buffer.putInt(height)
        buffer.putInt(flags)
        buffer.putLong(presentationTimeUs)
        buffer.put(nalBytes)
        return buffer.array()
    }

    fun decodeH264Nal(bytes: ByteArray): H264NalPacket {
        val buffer = ByteBuffer.wrap(bytes)
        val width = buffer.int
        val height = buffer.int
        val flags = buffer.int
        val ptsUs = buffer.long
        val nal = ByteArray(buffer.remaining())
        buffer.get(nal)
        return H264NalPacket(width, height, flags, ptsUs, nal)
    }

    fun encodeInputEvent(event: RemoteInputEvent): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeUTF(event.action.name)
            out.writeFloat(event.normX)
            out.writeFloat(event.normY)
            out.writeFloat(event.endNormX)
            out.writeFloat(event.endNormY)
            out.writeLong(event.durationMs)
            out.writeUTF(event.text)
        }
        return baos.toByteArray()
    }

    fun decodeInputEvent(bytes: ByteArray): RemoteInputEvent =
        DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
            RemoteInputEvent(
                action = RemoteInputAction.valueOf(inp.readUTF()),
                normX = inp.readFloat(),
                normY = inp.readFloat(),
                endNormX = inp.readFloat(),
                endNormY = inp.readFloat(),
                durationMs = inp.readLong(),
                text = inp.readUTF(),
            )
        }

    fun encodeTimestamp(ts: Long): ByteArray =
        ByteBuffer.allocate(8).putLong(ts).array()

    fun decodeTimestamp(bytes: ByteArray): Long =
        ByteBuffer.wrap(bytes).long
}
