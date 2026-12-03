package com.example.security

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object CryptoAuth {

    private val secureRandom = SecureRandom()

    @SuppressLint("HardwareIds")
    fun generateDeterministicDeskId(context: Context, fallbackSeed: String? = null): String {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        val seed = when {
            androidId.isNotBlank() && androidId != "9774d56d682e549c" -> androidId
            !fallbackSeed.isNullOrBlank() -> fallbackSeed
            else -> "${android.os.Build.MODEL}-${android.os.Build.DEVICE}"
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val rawNumber = (((digest[0].toInt() and 0x7F).toLong() shl 24) or
            ((digest[1].toInt() and 0xFF).toLong() shl 16) or
            ((digest[2].toInt() and 0xFF).toLong() shl 8) or
            (digest[3].toInt() and 0xFF).toLong())
        val nineDigits = (100_000_000L + (rawNumber % 900_000_000L)).toString()
        return "${nineDigits.substring(0, 3)} ${nineDigits.substring(3, 6)} ${nineDigits.substring(6, 9)}"
    }

    fun generateSessionPin(): String {
        val pin = 100_000 + secureRandom.nextInt(900_000)
        return pin.toString()
    }

    fun generateNonceHex(byteLength: Int = 24): String {
        val bytes = ByteArray(byteLength)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun generateSaltHex(byteLength: Int = 16): String = generateNonceHex(byteLength)

    /**
     * Derives a verifier key from a salt and password using iterated SHA-256 stretching
     * so the host can validate HMAC challenge proofs without storing plaintext passwords.
     */
    fun deriveUnattendedVerifier(password: String, saltHex: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var current = "$saltHex:$password".toByteArray(Charsets.UTF_8)
        repeat(4096) {
            digest.reset()
            current = digest.digest(current)
        }
        return current.joinToString("") { "%02x".format(it) }
    }

    fun computeChallengeProof(secretKeyMaterial: String, nonceHex: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(secretKeyMaterial.toByteArray(Charsets.UTF_8), "HmacSHA256")
        mac.init(keySpec)
        val raw = mac.doFinal(nonceHex.toByteArray(Charsets.UTF_8))
        return raw.joinToString("") { "%02x".format(it) }
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    fun generateEphemeralEcKeyPair(): java.security.KeyPair {
        val kpg = java.security.KeyPairGenerator.getInstance("EC")
        kpg.initialize(java.security.spec.ECGenParameterSpec("secp256r1"), secureRandom)
        return kpg.generateKeyPair()
    }

    fun deriveSessionCryptoBox(
        ownPrivateKey: java.security.PrivateKey,
        peerPublicKeyEncoded: ByteArray,
        nonceHex: String,
        isHost: Boolean,
    ): SessionCryptoBox {
        val keyFactory = java.security.KeyFactory.getInstance("EC")
        val peerPub = keyFactory.generatePublic(java.security.spec.X509EncodedKeySpec(peerPublicKeyEncoded))
        val ka = javax.crypto.KeyAgreement.getInstance("ECDH")
        ka.init(ownPrivateKey)
        ka.doPhase(peerPub, true)
        val sharedSecret = ka.generateSecret()

        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(sharedSecret)
        digest.update(nonceHex.toByteArray(Charsets.UTF_8))
        digest.update("meshdesk-e2e-v1".toByteArray(Charsets.UTF_8))
        val sessionKeyBytes = digest.digest()

        // Derive directional 4-byte IV prefixes so host->client and client->host nonces never collide
        val hostPrefix = MessageDigest.getInstance("SHA-256")
            .digest(sessionKeyBytes + byteArrayOf(0x01))
            .copyOf(4)
        val clientPrefix = MessageDigest.getInstance("SHA-256")
            .digest(sessionKeyBytes + byteArrayOf(0x02))
            .copyOf(4)

        return SessionCryptoBox(
            aesKeyBytes = sessionKeyBytes,
            sendIvPrefix = if (isHost) hostPrefix else clientPrefix,
            recvIvPrefix = if (isHost) clientPrefix else hostPrefix,
        )
    }
}

class SessionCryptoBox(
    aesKeyBytes: ByteArray,
    private val sendIvPrefix: ByteArray,
    private val recvIvPrefix: ByteArray,
) {
    private val secretKey = SecretKeySpec(aesKeyBytes, "AES")
    private val sendCounter = java.util.concurrent.atomic.AtomicLong(1L)
    private var lastRecvCounter = 0L

    @Synchronized
    fun encrypt(plainPayload: ByteArray): ByteArray {
        val seq = sendCounter.getAndIncrement()
        val iv = ByteArray(12)
        System.arraycopy(sendIvPrefix, 0, iv, 0, 4)
        java.nio.ByteBuffer.wrap(iv, 4, 8).putLong(seq)

        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secretKey, javax.crypto.spec.GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plainPayload)

        val out = ByteArray(8 + ciphertext.size)
        java.nio.ByteBuffer.wrap(out, 0, 8).putLong(seq)
        System.arraycopy(ciphertext, 0, out, 8, ciphertext.size)
        return out
    }

    @Synchronized
    fun decrypt(encryptedPayload: ByteArray): ByteArray {
        require(encryptedPayload.size >= 8 + 16) { "Encrypted frame too short" }
        val seq = java.nio.ByteBuffer.wrap(encryptedPayload, 0, 8).long
        require(seq > lastRecvCounter) { "Replayed or out-of-order encrypted packet ($seq <= $lastRecvCounter)" }

        val iv = ByteArray(12)
        System.arraycopy(recvIvPrefix, 0, iv, 0, 4)
        java.nio.ByteBuffer.wrap(iv, 4, 8).putLong(seq)

        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secretKey, javax.crypto.spec.GCMParameterSpec(128, iv))
        val plain = cipher.doFinal(encryptedPayload, 8, encryptedPayload.size - 8)
        lastRecvCounter = seq
        return plain
    }
}
