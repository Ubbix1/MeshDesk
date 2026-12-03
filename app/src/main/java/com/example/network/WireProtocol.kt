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
    VIDEO_H264_NAL(0x0B),
    ENCRYPTED_AUTH_RESULT(0x0C),
    PERMISSION_UPDATE(0x0D),
    IDR_SYNC_REQUEST(0x0E);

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
    val hostIdentityPublicKey: ByteArray = ByteArray(0),
    val hostSignature: ByteArray = ByteArray(0),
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

data class PermissionUpdatePacket(
    val allowTouch: Boolean,
    val allowClipboard: Boolean,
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

data class HeartbeatPingPayload(
    val timestampMs: Long,
    val lastRttMs: Long = 0L,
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
    const val MIN_VIDEO_DIM = 16
    const val MAX_VIDEO_DIM = 8192
    const val MAX_INPUT_TEXT_BYTES = 16 * 1024
    const val MAX_CLIPBOARD_BYTES = 256 * 1024
    const val MAX_H264_NAL_BYTES = 4 * 1024 * 1024
    const val MAX_JPEG_FRAME_BYTES = 6 * 1024 * 1024
    private const val MAX_PACKET_BYTES = 8 * 1024 * 1024

    fun writePacket(
        out: DataOutputStream,
        type: PacketType,
        payload: ByteArray,
        cryptoBox: SessionCryptoBox? = null,
    ) {
        synchronized(out) {
            val wirePayload = if (cryptoBox != null) cryptoBox.encrypt(payload) else payload
            require(wirePayload.size + 1 <= MAX_PACKET_BYTES) {
                "Packet too large to transmit: ${wirePayload.size + 1}"
            }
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
        val raw = readRawPacket(input)
        val clearPayload = if (cryptoBox != null) cryptoBox.decrypt(raw.payload) else raw.payload
        return FramePacket(raw.type, clearPayload)
    }

    fun readRawPacket(input: DataInputStream): FramePacket {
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
        return FramePacket(type, rawPayload)
    }

    fun encodeAuthChallenge(packet: AuthChallengePacket): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeUTF(packet.hostName.take(128))
            out.writeUTF(packet.hostDeskId.take(32))
            out.writeUTF(packet.nonceHex.take(128))
            out.writeBoolean(packet.unattendedAvailable)
            out.writeUTF(packet.unattendedSaltHex.take(128))
            writeByteBlock(out, packet.hostEcdhPublicKey)
            writeByteBlock(out, packet.hostIdentityPublicKey)
            writeByteBlock(out, packet.hostSignature)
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
            val hostEcdhKey = readByteBlock(inp, 4096)
            val hostIdentityKey = readByteBlock(inp, 4096)
            val hostSig = readByteBlock(inp, 4096)
            AuthChallengePacket(
                hostName = hostName,
                hostDeskId = hostDeskId,
                nonceHex = nonceHex,
                unattendedAvailable = unattendedAvailable,
                unattendedSaltHex = unattendedSaltHex,
                hostEcdhPublicKey = hostEcdhKey,
                hostIdentityPublicKey = hostIdentityKey,
                hostSignature = hostSig,
            )
        }

    fun encodeAuthResponse(packet: AuthResponsePacket): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeUTF(packet.authMode.wireValue)
            out.writeUTF(packet.proofHex.take(256))
            out.writeUTF(packet.clientName.take(128))
            out.writeUTF(packet.clientDeskId.take(32))
            writeByteBlock(out, packet.clientEcdhPublicKey)
        }
        return baos.toByteArray()
    }

    fun decodeAuthResponse(bytes: ByteArray): AuthResponsePacket =
        DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
            val authMode = AuthMode.fromWire(inp.readUTF())
            val proofHex = inp.readUTF()
            val clientName = inp.readUTF()
            val clientDeskId = inp.readUTF()
            val clientKey = readByteBlock(inp, 4096)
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
            out.writeUTF(packet.reason.take(512))
            out.writeBoolean(packet.allowTouch)
            out.writeBoolean(packet.allowClipboard)
            out.writeInt(packet.screenWidth)
            out.writeInt(packet.screenHeight)
            out.writeUTF(packet.reconnectTokenHex.take(256))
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

    fun encodePermissionUpdate(packet: PermissionUpdatePacket): ByteArray =
        ByteArray(2).apply {
            this[0] = if (packet.allowTouch) 1 else 0
            this[1] = if (packet.allowClipboard) 1 else 0
        }

    fun decodePermissionUpdate(bytes: ByteArray): PermissionUpdatePacket {
        require(bytes.size >= 2) { "Invalid permission update payload" }
        return PermissionUpdatePacket(
            allowTouch = bytes[0].toInt() != 0,
            allowClipboard = bytes[1].toInt() != 0,
        )
    }

    fun encodeVideoFrame(
        width: Int,
        height: Int,
        rotationDegrees: Int,
        timestampMs: Long,
        jpegBytes: ByteArray,
    ): ByteArray {
        require(width in MIN_VIDEO_DIM..MAX_VIDEO_DIM) { "Invalid video frame width: $width" }
        require(height in MIN_VIDEO_DIM..MAX_VIDEO_DIM) { "Invalid video frame height: $height" }
        require(jpegBytes.size <= MAX_JPEG_FRAME_BYTES) { "JPEG frame exceeds max limit: ${jpegBytes.size}" }
        val buffer = ByteBuffer.allocate(20 + jpegBytes.size)
        buffer.putInt(width)
        buffer.putInt(height)
        buffer.putInt(rotationDegrees)
        buffer.putLong(timestampMs)
        buffer.put(jpegBytes)
        return buffer.array()
    }

    fun decodeVideoFrame(bytes: ByteArray): VideoFramePacket {
        require(bytes.size >= 20) { "Video frame packet too short: ${bytes.size}" }
        val buffer = ByteBuffer.wrap(bytes)
        val width = buffer.int
        val height = buffer.int
        val rotation = buffer.int
        val timestamp = buffer.long
        require(width in MIN_VIDEO_DIM..MAX_VIDEO_DIM) { "Out-of-bounds video width: $width" }
        require(height in MIN_VIDEO_DIM..MAX_VIDEO_DIM) { "Out-of-bounds video height: $height" }
        require(buffer.remaining() in 1..MAX_JPEG_FRAME_BYTES) {
            "Invalid JPEG payload size: ${buffer.remaining()}"
        }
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
        require(width in MIN_VIDEO_DIM..MAX_VIDEO_DIM) { "Invalid H.264 width: $width" }
        require(height in MIN_VIDEO_DIM..MAX_VIDEO_DIM) { "Invalid H.264 height: $height" }
        require(nalBytes.size <= MAX_H264_NAL_BYTES) { "H.264 NAL exceeds max size: ${nalBytes.size}" }
        val buffer = ByteBuffer.allocate(20 + nalBytes.size)
        buffer.putInt(width)
        buffer.putInt(height)
        buffer.putInt(flags)
        buffer.putLong(presentationTimeUs)
        buffer.put(nalBytes)
        return buffer.array()
    }

    fun decodeH264Nal(bytes: ByteArray): H264NalPacket {
        require(bytes.size >= 20) { "H.264 NAL packet too short: ${bytes.size}" }
        val buffer = ByteBuffer.wrap(bytes)
        val width = buffer.int
        val height = buffer.int
        val flags = buffer.int
        val ptsUs = buffer.long
        require(width in MIN_VIDEO_DIM..MAX_VIDEO_DIM) { "Out-of-bounds H.264 width: $width" }
        require(height in MIN_VIDEO_DIM..MAX_VIDEO_DIM) { "Out-of-bounds H.264 height: $height" }
        require(buffer.remaining() in 1..MAX_H264_NAL_BYTES) {
            "Invalid H.264 NAL size: ${buffer.remaining()}"
        }
        val nal = ByteArray(buffer.remaining())
        buffer.get(nal)
        return H264NalPacket(width, height, flags, ptsUs, nal)
    }

    fun encodeInputEvent(event: RemoteInputEvent): ByteArray {
        val rawText = event.text.toByteArray(Charsets.UTF_8)
        val boundedText = if (rawText.size <= MAX_INPUT_TEXT_BYTES) {
            rawText
        } else {
            truncateUtf8(event.text, MAX_INPUT_TEXT_BYTES)
        }
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeUTF(event.action.name)
            out.writeFloat(event.normX.coerceIn(0f, 1f))
            out.writeFloat(event.normY.coerceIn(0f, 1f))
            out.writeFloat(event.endNormX.coerceIn(0f, 1f))
            out.writeFloat(event.endNormY.coerceIn(0f, 1f))
            out.writeLong(event.durationMs.coerceIn(0L, 10_000L))
            out.writeInt(boundedText.size)
            if (boundedText.isNotEmpty()) {
                out.write(boundedText)
            }
        }
        return baos.toByteArray()
    }

    fun decodeInputEvent(bytes: ByteArray): RemoteInputEvent =
        DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
            val action = RemoteInputAction.valueOf(inp.readUTF())
            val normX = inp.readFloat().coerceIn(0f, 1f)
            val normY = inp.readFloat().coerceIn(0f, 1f)
            val endNormX = inp.readFloat().coerceIn(0f, 1f)
            val endNormY = inp.readFloat().coerceIn(0f, 1f)
            val durationMs = inp.readLong().coerceIn(0L, 10_000L)
            val textLen = inp.readInt()
            require(textLen in 0..MAX_INPUT_TEXT_BYTES) { "Invalid input text length: $textLen" }
            val textBytes = ByteArray(textLen)
            if (textLen > 0) {
                inp.readFully(textBytes)
            }
            RemoteInputEvent(
                action = action,
                normX = normX,
                normY = normY,
                endNormX = endNormX,
                endNormY = endNormY,
                durationMs = durationMs,
                text = String(textBytes, Charsets.UTF_8),
            )
        }

    fun encodeHeartbeatPing(timestampMs: Long, lastRttMs: Long = 0L): ByteArray =
        ByteBuffer.allocate(16).putLong(timestampMs).putLong(lastRttMs).array()

    fun decodeHeartbeat(bytes: ByteArray): HeartbeatPingPayload {
        require(bytes.size >= 8) { "Invalid heartbeat payload" }
        val buf = ByteBuffer.wrap(bytes)
        val ts = buf.long
        val rtt = if (buf.remaining() >= 8) buf.long.coerceAtLeast(0L) else 0L
        return HeartbeatPingPayload(timestampMs = ts, lastRttMs = rtt)
    }

    fun encodeTimestamp(ts: Long): ByteArray =
        ByteBuffer.allocate(8).putLong(ts).array()

    fun decodeTimestamp(bytes: ByteArray): Long =
        decodeHeartbeat(bytes).timestampMs

    private fun writeByteBlock(out: DataOutputStream, data: ByteArray) {
        out.writeInt(data.size)
        if (data.isNotEmpty()) {
            out.write(data)
        }
    }

    private fun readByteBlock(inp: DataInputStream, maxBytes: Int): ByteArray {
        if (inp.available() < 4) return ByteArray(0)
        val len = inp.readInt()
        require(len in 0..maxBytes) { "Byte block length out of bounds: $len" }
        if (len == 0) return ByteArray(0)
        return ByteArray(len).also { inp.readFully(it) }
    }

    private fun truncateUtf8(input: String, maxBytes: Int): ByteArray {
        var end = input.length
        while (end > 0) {
            val candidate = input.substring(0, end).toByteArray(Charsets.UTF_8)
            if (candidate.size <= maxBytes) return candidate
            end = (end * maxBytes / candidate.size).coerceAtMost(end - 1)
        }
        return ByteArray(0)
    }
}
