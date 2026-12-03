package com.example

import com.example.network.AuthChallengePacket
import com.example.network.AuthMode
import com.example.network.AuthResponsePacket
import com.example.network.AuthResultPacket
import com.example.network.InviteCodeCodec
import com.example.network.P2PClientSession
import com.example.network.RemoteInputAction
import com.example.network.RemoteInputEvent
import com.example.network.TailscaleInterfaceScanner
import com.example.network.WireProtocol
import com.example.security.CryptoAuth
import com.example.security.InMemoryDeviceIdentitySigner
import com.example.security.KeystoreSecretCipher
import com.example.security.SecretCipherBackend
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshDeskProtocolAndAuthTest {

    @Test
    fun tailscaleCgnatRangeDetectionIsAccurate() {
        assertTrue(TailscaleInterfaceScanner.isTailscaleCgnatIp("100.64.0.1"))
        assertTrue(TailscaleInterfaceScanner.isTailscaleCgnatIp("100.101.42.19"))
        assertTrue(TailscaleInterfaceScanner.isTailscaleCgnatIp("100.127.255.254"))

        assertFalse(TailscaleInterfaceScanner.isTailscaleCgnatIp("100.63.255.254"))
        assertFalse(TailscaleInterfaceScanner.isTailscaleCgnatIp("100.128.0.1"))
        assertFalse(TailscaleInterfaceScanner.isTailscaleCgnatIp("192.168.1.45"))
        assertFalse(TailscaleInterfaceScanner.isTailscaleCgnatIp("not.an.ip"))
    }

    @Test
    fun inviteCodeCodecRoundTripAndChecksumValidation() {
        val boundaryIps = listOf("100.64.0.0", "100.101.42.19", "100.127.255.255")
        for (ip in boundaryIps) {
            val code = InviteCodeCodec.encodeTailscaleIp(ip)
            assertNotNull("Expected valid invite code for $ip", code)
            val compactDigits = code!!.filter { it.isDigit() }
            assertEquals(9, compactDigits.length)
            assertEquals(ip, InviteCodeCodec.decodeTailscaleIp(code))
            assertEquals(ip, InviteCodeCodec.decodeTailscaleIp(compactDigits))

            // Tamper last checksum digit and confirm rejection
            val lastDigit = compactDigits.last()
            val flipped = if (lastDigit == '0') '1' else '0'
            val tampered = compactDigits.dropLast(1) + flipped
            assertNull("Expected tampered invite code $tampered to fail checksum", InviteCodeCodec.decodeTailscaleIp(tampered))
        }

        assertNull(InviteCodeCodec.encodeTailscaleIp("192.168.1.10"))
        assertNull(InviteCodeCodec.encodeTailscaleIp("100.128.0.1"))
        assertNull(InviteCodeCodec.decodeTailscaleIp("12345678"))
    }

    @Test
    fun hmacChallengeProofMatchesPinAndSaltedUnattendedVerifier() {
        val nonce = CryptoAuth.generateNonceHex()
        val pin = CryptoAuth.generateSessionPin()
        assertEquals(6, pin.length)
        assertTrue(pin.all { it.isDigit() })

        val pinProofHost = CryptoAuth.computeChallengeProof(pin, nonce)
        val pinProofClient = CryptoAuth.computeChallengeProof(pin, nonce)
        assertTrue(CryptoAuth.constantTimeEquals(pinProofHost, pinProofClient))
        assertFalse(CryptoAuth.constantTimeEquals(pinProofHost, CryptoAuth.computeChallengeProof("000000", nonce)))

        val salt = CryptoAuth.generateSaltHex()
        val hostVerifier = CryptoAuth.deriveUnattendedVerifier("S3cureMesh!", salt)
        val clientVerifier = CryptoAuth.deriveUnattendedVerifier("S3cureMesh!", salt)
        assertEquals(hostVerifier, clientVerifier)

        val hostProof = CryptoAuth.computeChallengeProof(hostVerifier, nonce)
        val clientProof = CryptoAuth.computeChallengeProof(clientVerifier, nonce)
        assertTrue(CryptoAuth.constantTimeEquals(hostProof, clientProof))
    }

    @Test
    fun wireProtocolRoundTripPreservesVideoAndInputPayloads() {
        val sampleJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte())
        val encodedFrame = WireProtocol.encodeVideoFrame(1080, 1920, 0, 123456789L, sampleJpeg)
        val decodedFrame = WireProtocol.decodeVideoFrame(encodedFrame)
        assertEquals(1080, decodedFrame.width)
        assertEquals(1920, decodedFrame.height)
        assertEquals(123456789L, decodedFrame.timestampMs)
        assertArrayEquals(sampleJpeg, decodedFrame.jpegBytes)

        val input = RemoteInputEvent(
            action = RemoteInputAction.SWIPE,
            normX = 0.25f,
            normY = 0.80f,
            endNormX = 0.25f,
            endNormY = 0.20f,
            durationMs = 240L,
        )
        val decodedInput = WireProtocol.decodeInputEvent(WireProtocol.encodeInputEvent(input))
        assertEquals(RemoteInputAction.SWIPE, decodedInput.action)
        assertEquals(0.25f, decodedInput.normX, 0.001f)
        assertEquals(0.20f, decodedInput.endNormY, 0.001f)
        assertEquals(240L, decodedInput.durationMs)

        val challenge = AuthChallengePacket(
            hostName = "Pixel 9",
            hostDeskId = "482 910 357",
            nonceHex = "abc123",
            unattendedAvailable = true,
            unattendedSaltHex = "salt456",
            hostEcdhPublicKey = byteArrayOf(1, 2, 3, 4),
        )
        val decodedChallenge = WireProtocol.decodeAuthChallenge(WireProtocol.encodeAuthChallenge(challenge))
        assertEquals("Pixel 9", decodedChallenge.hostName)
        assertTrue(decodedChallenge.unattendedAvailable)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), decodedChallenge.hostEcdhPublicKey)

        val pinch = RemoteInputEvent(
            action = RemoteInputAction.PINCH,
            normX = 0.5f,
            normY = 0.5f,
            endNormX = 0.8f,
            durationMs = 280L,
        )
        val decodedPinch = WireProtocol.decodeInputEvent(WireProtocol.encodeInputEvent(pinch))
        assertEquals(RemoteInputAction.PINCH, decodedPinch.action)
        assertEquals(0.8f, decodedPinch.endNormX, 0.001f)

        val result = AuthResultPacket(
            accepted = true,
            reason = "OK",
            allowTouch = true,
            allowClipboard = false,
            screenWidth = 1080,
            screenHeight = 2400,
            reconnectTokenHex = "deadbeef0123456789",
        )
        val decodedResult = WireProtocol.decodeAuthResult(WireProtocol.encodeAuthResult(result))
        assertTrue(decodedResult.accepted)
        assertTrue(decodedResult.allowTouch)
        assertFalse(decodedResult.allowClipboard)
        assertEquals("deadbeef0123456789", decodedResult.reconnectTokenHex)

        val h264Sample = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E)
        val encodedNal = WireProtocol.encodeH264Nal(720, 1600, flags = 3, presentationTimeUs = 987654321L, nalBytes = h264Sample)
        val decodedNal = WireProtocol.decodeH264Nal(encodedNal)
        assertEquals(720, decodedNal.width)
        assertEquals(1600, decodedNal.height)
        assertEquals(3, decodedNal.flags)
        assertEquals(987654321L, decodedNal.presentationTimeUs)
        assertArrayEquals(h264Sample, decodedNal.nalBytes)

        val reconnectResp = AuthResponsePacket(
            authMode = AuthMode.RECONNECT_TOKEN,
            proofHex = "cafebabe",
            clientName = "Pixel Tablet",
            clientDeskId = "482 100 901",
            clientEcdhPublicKey = byteArrayOf(9, 8, 7),
        )
        val decodedReconnectResp = WireProtocol.decodeAuthResponse(WireProtocol.encodeAuthResponse(reconnectResp))
        assertEquals(AuthMode.RECONNECT_TOKEN, decodedReconnectResp.authMode)
        assertEquals("cafebabe", decodedReconnectResp.proofHex)
        assertArrayEquals(byteArrayOf(9, 8, 7), decodedReconnectResp.clientEcdhPublicKey)
    }

    @Test
    fun ecdhSessionCryptoBoxEncryptsAndRejectsTamperingOrReplay() {
        val hostPair = CryptoAuth.generateEphemeralEcKeyPair()
        val clientPair = CryptoAuth.generateEphemeralEcKeyPair()
        val nonce = CryptoAuth.generateNonceHex()
        val authKeyMaterial = "654321"

        val hostBox = CryptoAuth.deriveSessionCryptoBox(
            ownPrivateKey = hostPair.private,
            peerPublicKeyEncoded = clientPair.public.encoded,
            nonceHex = nonce,
            authKeyMaterial = authKeyMaterial,
            hostEcdhPublicKey = hostPair.public.encoded,
            clientEcdhPublicKey = clientPair.public.encoded,
            isHost = true,
        )
        val clientBox = CryptoAuth.deriveSessionCryptoBox(
            ownPrivateKey = clientPair.private,
            peerPublicKeyEncoded = hostPair.public.encoded,
            nonceHex = nonce,
            authKeyMaterial = authKeyMaterial,
            hostEcdhPublicKey = hostPair.public.encoded,
            clientEcdhPublicKey = clientPair.public.encoded,
            isHost = false,
        )

        val baos = java.io.ByteArrayOutputStream()
        val dos = java.io.DataOutputStream(baos)
        val secretFrame = "encrypted-frame-bytes".toByteArray()
        WireProtocol.writePacket(dos, com.example.network.PacketType.VIDEO_FRAME, secretFrame, hostBox)

        val dis = java.io.DataInputStream(java.io.ByteArrayInputStream(baos.toByteArray()))
        val pkt = WireProtocol.readPacket(dis, clientBox)
        assertEquals(com.example.network.PacketType.VIDEO_FRAME, pkt.type)
        assertArrayEquals(secretFrame, pkt.payload)

        // Replay must fail monotonic sequence validation
        val replayDis = java.io.DataInputStream(java.io.ByteArrayInputStream(baos.toByteArray()))
        var replayFailed = false
        try {
            WireProtocol.readPacket(replayDis, clientBox)
        } catch (_: IllegalArgumentException) {
            replayFailed = true
        }
        assertTrue("Replayed encrypted packet must be rejected", replayFailed)

        // Tampered ciphertext must fail GCM authentication tag
        val clientCipher = clientBox.encrypt("tap-event".toByteArray())
        clientCipher[clientCipher.size - 1] = (clientCipher[clientCipher.size - 1].toInt() xor 0xFF).toByte()
        var tamperFailed = false
        try {
            hostBox.decrypt(clientCipher)
        } catch (_: Throwable) {
            tamperFailed = true
        }
        assertTrue("Tampered ciphertext must fail GCM authentication", tamperFailed)

        // Mismatched authKeyMaterial (MITM key-substitution attempt) must fail decryption
        val wrongKeyBox = CryptoAuth.deriveSessionCryptoBox(
            ownPrivateKey = clientPair.private,
            peerPublicKeyEncoded = hostPair.public.encoded,
            nonceHex = nonce,
            authKeyMaterial = "999999",
            hostEcdhPublicKey = hostPair.public.encoded,
            clientEcdhPublicKey = clientPair.public.encoded,
            isHost = false,
        )
        val hostCipher = hostBox.encrypt("secret-auth-result".toByteArray())
        var mitmFailed = false
        try {
            wrongKeyBox.decrypt(hostCipher)
        } catch (_: Throwable) {
            mitmFailed = true
        }
        assertTrue("Mismatched credential binding must reject ECDH decryption", mitmFailed)
    }

    @Test
    fun pbkdf2AndPasswordLengthAndEcdsaChallengeVerificationWorkCorrectly() {
        assertFalse(CryptoAuth.isValidUnattendedPassword("123456789"))
        assertTrue(CryptoAuth.isValidUnattendedPassword("1234567890"))

        val salt = CryptoAuth.generateSaltHex()
        val verifier = CryptoAuth.deriveUnattendedVerifier("StrongPass!2026", salt)
        assertTrue(verifier.startsWith("pbkdf2v2:"))
        assertEquals(verifier, CryptoAuth.deriveUnattendedVerifier("StrongPass!2026", salt))

        val signer = InMemoryDeviceIdentitySigner()
        val hostEcdh = CryptoAuth.generateEphemeralEcKeyPair().public.encoded
        val nonce = CryptoAuth.generateNonceHex()
        val transcript = CryptoAuth.buildChallengeSignatureTranscript(
            hostDeskId = "100 200 300",
            nonceHex = nonce,
            unattendedSaltHex = salt,
            hostEcdhPublicKey = hostEcdh,
        )
        val sig = signer.sign(transcript)

        assertTrue(
            CryptoAuth.verifyChallengeSignature(
                hostIdentityPublicKeyEncoded = signer.publicKeyEncoded,
                signatureBytes = sig,
                hostDeskId = "100 200 300",
                nonceHex = nonce,
                unattendedSaltHex = salt,
                hostEcdhPublicKey = hostEcdh,
            )
        )
        // Tamper ECDH public key -> signature must reject
        val tamperedEcdh = hostEcdh.copyOf().apply { this[0] = (this[0].toInt() xor 0x01).toByte() }
        assertFalse(
            CryptoAuth.verifyChallengeSignature(
                hostIdentityPublicKeyEncoded = signer.publicKeyEncoded,
                signatureBytes = sig,
                hostDeskId = "100 200 300",
                nonceHex = nonce,
                unattendedSaltHex = salt,
                hostEcdhPublicKey = tamperedEcdh,
            )
        )
    }

    @Test
    fun keystoreCipherFailsClosedWhenKeystoreUnavailable() {
        val prevBackend = KeystoreSecretCipher.backend
        try {
            KeystoreSecretCipher.backend = object : SecretCipherBackend {
                override fun getOrCreateKey(): javax.crypto.SecretKey = error("Keystore locked")
            }
            val encRes = KeystoreSecretCipher.encryptOrFail("tskey-api-secret")
            assertTrue("Keystore encryption failure must fail closed", encRes.isFailure)

            val decRes = KeystoreSecretCipher.decryptOrFail("enc:bad:payload")
            assertTrue("Keystore decryption failure must fail closed", decRes.isFailure)

            val plaintextDecRes = KeystoreSecretCipher.decryptOrFail("legacy-plaintext-token")
            assertTrue("Unencrypted prefix must fail closed", plaintextDecRes.isFailure)

            // Blank string still passes without invoking Keystore
            assertEquals("", KeystoreSecretCipher.encryptOrFail("").getOrThrow())
            assertEquals("", KeystoreSecretCipher.decryptOrFail("").getOrThrow())
        } finally {
            KeystoreSecretCipher.backend = prevBackend
        }
    }

    @Test
    fun wireProtocolRejectsInvalidDimensionsOversizedInputAndBufferOverflow() {
        var dimRejected = false
        try {
            WireProtocol.encodeH264Nal(0, 1080, 0, 100L, byteArrayOf(1, 2, 3))
        } catch (_: IllegalArgumentException) {
            dimRejected = true
        }
        assertTrue("Zero video width must be rejected", dimRejected)

        // encodeInputEvent safely truncates oversized text to <= MAX_INPUT_TEXT_BYTES
        val hugeText = "a".repeat(WireProtocol.MAX_INPUT_TEXT_BYTES + 10)
        val encodedTruncated = WireProtocol.encodeInputEvent(RemoteInputEvent(RemoteInputAction.KEY_TEXT, text = hugeText))
        val decodedTruncated = WireProtocol.decodeInputEvent(encodedTruncated)
        assertEquals(WireProtocol.MAX_INPUT_TEXT_BYTES, decodedTruncated.text.toByteArray(Charsets.UTF_8).size)

        // decodeInputEvent must reject forged wire payloads declaring textLen > MAX_INPUT_TEXT_BYTES
        val forgedBaos = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(forgedBaos).use { out ->
            out.writeUTF(RemoteInputAction.KEY_TEXT.name)
            out.writeFloat(0f)
            out.writeFloat(0f)
            out.writeFloat(0f)
            out.writeFloat(0f)
            out.writeLong(0L)
            out.writeInt(WireProtocol.MAX_INPUT_TEXT_BYTES + 1)
        }
        var forgedTextRejected = false
        try {
            WireProtocol.decodeInputEvent(forgedBaos.toByteArray())
        } catch (_: IllegalArgumentException) {
            forgedTextRejected = true
        }
        assertTrue("Forged oversized KEY_TEXT packet must be rejected", forgedTextRejected)

        // H.264 ByteBuffer bounds guard must return false without throwing BufferOverflowException
        val smallBuf = ByteBuffer.allocate(8)
        assertFalse(P2PClientSession.H264SurfaceDecoder().safeWriteToInputBuffer(smallBuf, ByteArray(16)))
        assertTrue(P2PClientSession.H264SurfaceDecoder().safeWriteToInputBuffer(smallBuf, ByteArray(8)))
    }

    @Test
    fun networkClientsInstantiateAndParseTailscaleJsonCleanly() {
        val tailscale = com.example.network.TailscaleApiClient()
        val gist = com.example.network.GitHubGistClient()
        assertFalse(tailscale.toString().isBlank())
        assertFalse(gist.toString().isBlank())

        val moshi = com.squareup.moshi.Moshi.Builder().build()
        val adapter = moshi.adapter(com.example.network.TailscaleDevicesResponseDto::class.java)
        val parsed = adapter.fromJson(
            """{"devices":[{"id":"1","hostname":"desk","os":"linux","addresses":["100.64.0.9"]}]}"""
        )
        assertEquals(1, parsed?.devices?.size)
        assertEquals("100.64.0.9", parsed?.devices?.first()?.addresses?.first())

        val retrofit = retrofit2.Retrofit.Builder()
            .baseUrl("https://api.tailscale.com/")
            .addConverterFactory(retrofit2.converter.moshi.MoshiConverterFactory.create(moshi))
            .build()
        val service = retrofit.create(com.example.network.TailscaleRetrofitService::class.java)
        assertFalse(service.toString().isBlank())
    }
}
