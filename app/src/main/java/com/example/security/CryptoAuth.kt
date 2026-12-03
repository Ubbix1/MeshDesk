package com.example.security

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.util.Base64
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

interface DeviceIdentitySigner {
    val publicKeyEncoded: ByteArray
    val fingerprintHex: String
    fun sign(data: ByteArray): ByteArray
}

class InMemoryDeviceIdentitySigner(
    private val keyPair: KeyPair = CryptoAuth.generateSigningEcKeyPair(),
) : DeviceIdentitySigner {
    override val publicKeyEncoded: ByteArray = keyPair.public.encoded
    override val fingerprintHex: String = CryptoAuth.computePublicKeyFingerprint(publicKeyEncoded)

    override fun sign(data: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(keyPair.private)
        sig.update(data)
        return sig.sign()
    }
}

class KeystoreDeviceIdentitySigner private constructor(
    private val privateKey: PrivateKey,
    override val publicKeyEncoded: ByteArray,
) : DeviceIdentitySigner {

    override val fingerprintHex: String = CryptoAuth.computePublicKeyFingerprint(publicKeyEncoded)

    override fun sign(data: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(privateKey)
        sig.update(data)
        return sig.sign()
    }

    companion object {
        private const val IDENTITY_KEY_ALIAS = "meshdesk_host_identity_ecdsa_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"

        fun getOrCreateOrFallback(): DeviceIdentitySigner {
            return runCatching {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val existingEntry = ks.getEntry(IDENTITY_KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
                if (existingEntry != null) {
                    return@runCatching KeystoreDeviceIdentitySigner(
                        privateKey = existingEntry.privateKey,
                        publicKeyEncoded = existingEntry.certificate.publicKey.encoded,
                    )
                }

                val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    IDENTITY_KEY_ALIAS,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
                )
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
                kpg.initialize(spec)
                val pair = kpg.generateKeyPair()
                KeystoreDeviceIdentitySigner(
                    privateKey = pair.private,
                    publicKeyEncoded = pair.public.encoded,
                )
            }.getOrElse {
                // Only used if AndroidKeyStore is absent (e.g. unit/Robolectric JVM environment)
                InMemoryDeviceIdentitySigner()
            }
        }
    }
}

object CryptoAuth {

    const val MIN_UNATTENDED_PASSWORD_LENGTH = 10
    const val PBKDF2_ITERATIONS = 120_000
    private const val PBKDF2_PREFIX = "pbkdf2v2:"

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
     * Derives a PBKDF2-HMAC-SHA256 verifier (120,000 iterations, 256-bit) from salt + password
     * so the host can validate challenge proofs and key derivation without storing plaintext passwords.
     */
    fun deriveUnattendedVerifier(password: String, saltHex: String): String {
        val saltBytes = decodeHexOrUtf8(saltHex)
        val spec = PBEKeySpec(password.toCharArray(), saltBytes, PBKDF2_ITERATIONS, 256)
        return try {
            val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val derived = skf.generateSecret(spec).encoded
            PBKDF2_PREFIX + derived.joinToString("") { "%02x".format(it) }
        } finally {
            spec.clearPassword()
        }
    }

    fun isValidUnattendedPassword(password: String): Boolean =
        password.length >= MIN_UNATTENDED_PASSWORD_LENGTH

    fun computeChallengeProof(secretKeyMaterial: String, nonceHex: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(secretKeyMaterial.toByteArray(Charsets.UTF_8), "HmacSHA256")
        mac.init(keySpec)
        val raw = mac.doFinal(nonceHex.toByteArray(Charsets.UTF_8))
        return raw.joinToString("") { "%02x".format(it) }
    }

    /**
     * Cryptographically binds the auth proof to the session nonce, host/client desk IDs,
     * and both ephemeral ECDH public keys to prevent MITM key substitution.
     */
    fun computeBoundChallengeProof(
        secretKeyMaterial: String,
        nonceHex: String,
        hostDeskId: String,
        clientDeskId: String,
        hostEcdhPublicKey: ByteArray,
        clientEcdhPublicKey: ByteArray,
    ): String {
        val hostKeyHash = sha256Hex(hostEcdhPublicKey)
        val clientKeyHash = sha256Hex(clientEcdhPublicKey)
        val transcript = "MeshDesk-AuthProof-v2|$nonceHex|$hostDeskId|$clientDeskId|$hostKeyHash|$clientKeyHash"
        return computeChallengeProof(secretKeyMaterial, transcript)
    }

    fun buildChallengeSignatureTranscript(
        hostDeskId: String,
        nonceHex: String,
        unattendedSaltHex: String,
        hostEcdhPublicKey: ByteArray,
    ): ByteArray {
        val ecdhB64 = Base64.getEncoder().encodeToString(hostEcdhPublicKey)
        return "MeshDesk-HostChallenge-v2|$hostDeskId|$nonceHex|$unattendedSaltHex|$ecdhB64"
            .toByteArray(Charsets.UTF_8)
    }

    fun verifyChallengeSignature(
        hostIdentityPublicKeyEncoded: ByteArray,
        signatureBytes: ByteArray,
        hostDeskId: String,
        nonceHex: String,
        unattendedSaltHex: String,
        hostEcdhPublicKey: ByteArray,
    ): Boolean {
        if (hostIdentityPublicKeyEncoded.isEmpty() || signatureBytes.isEmpty() || hostEcdhPublicKey.isEmpty()) {
            return false
        }
        return runCatching {
            val pubKey: PublicKey = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(hostIdentityPublicKeyEncoded))
            val sig = Signature.getInstance("SHA256withECDSA")
            sig.initVerify(pubKey)
            sig.update(
                buildChallengeSignatureTranscript(
                    hostDeskId = hostDeskId,
                    nonceHex = nonceHex,
                    unattendedSaltHex = unattendedSaltHex,
                    hostEcdhPublicKey = hostEcdhPublicKey,
                )
            )
            sig.verify(signatureBytes)
        }.getOrDefault(false)
    }

    fun computePublicKeyFingerprint(publicKeyEncoded: ByteArray): String {
        if (publicKeyEncoded.isEmpty()) return ""
        return sha256Hex(publicKeyEncoded)
    }

    fun formatShortFingerprint(fullFingerprintHex: String): String {
        val clean = fullFingerprintHex.trim().lowercase()
        if (clean.length < 16) return clean
        return clean.take(16).chunked(4).joinToString(":")
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    fun generateEphemeralEcKeyPair(): KeyPair = generateEcKeyPair()

    fun generateSigningEcKeyPair(): KeyPair = generateEcKeyPair()

    private fun generateEcKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        return kpg.generateKeyPair()
    }

    /**
     * Derives the AES-256-GCM SessionCryptoBox by mixing:
     * 1) Ephemeral ECDH P-256 shared secret
     * 2) Verified authentication key material (PIN, PBKDF2 unattended verifier, or reconnect token)
     * 3) Both ephemeral ECDH public keys + session nonce
     * Ensuring both forward secrecy and mutual key confirmation against active MITM.
     */
    fun deriveSessionCryptoBox(
        ownPrivateKey: PrivateKey,
        peerPublicKeyEncoded: ByteArray,
        nonceHex: String,
        authKeyMaterial: String,
        hostEcdhPublicKey: ByteArray,
        clientEcdhPublicKey: ByteArray,
        isHost: Boolean,
    ): SessionCryptoBox {
        require(peerPublicKeyEncoded.isNotEmpty()) { "Missing peer ECDH public key" }
        require(authKeyMaterial.isNotEmpty()) { "Missing auth key material for session binding" }

        val keyFactory = KeyFactory.getInstance("EC")
        val peerPub = keyFactory.generatePublic(X509EncodedKeySpec(peerPublicKeyEncoded))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(ownPrivateKey)
        ka.doPhase(peerPub, true)
        val sharedSecret = ka.generateSecret()

        val mac = Mac.getInstance("HmacSHA256")
        val prkSpec = SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest(
                authKeyMaterial.toByteArray(Charsets.UTF_8) + nonceHex.toByteArray(Charsets.UTF_8)
            ),
            "HmacSHA256",
        )
        mac.init(prkSpec)
        mac.update(sharedSecret)
        mac.update(hostEcdhPublicKey)
        mac.update(clientEcdhPublicKey)
        mac.update("meshdesk-e2e-v2".toByteArray(Charsets.UTF_8))
        val sessionKeyBytes = mac.doFinal()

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

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun decodeHexOrUtf8(input: String): ByteArray {
        val clean = input.trim()
        if (clean.isEmpty()) return byteArrayOf(0x00)
        if (clean.length % 2 == 0 && clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return ByteArray(clean.length / 2) { idx ->
                clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
        }
        return clean.toByteArray(Charsets.UTF_8)
    }
}

class SessionCryptoBox(
    aesKeyBytes: ByteArray,
    private val sendIvPrefix: ByteArray,
    private val recvIvPrefix: ByteArray,
) {
    private val secretKey = SecretKeySpec(aesKeyBytes, "AES")
    private val sendCounter = AtomicLong(1L)
    private var lastRecvCounter = 0L

    @Synchronized
    fun encrypt(plainPayload: ByteArray): ByteArray {
        val seq = sendCounter.getAndIncrement()
        val iv = ByteArray(12)
        System.arraycopy(sendIvPrefix, 0, iv, 0, 4)
        ByteBuffer.wrap(iv, 4, 8).putLong(seq)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plainPayload)

        val out = ByteArray(8 + ciphertext.size)
        ByteBuffer.wrap(out, 0, 8).putLong(seq)
        System.arraycopy(ciphertext, 0, out, 8, ciphertext.size)
        return out
    }

    @Synchronized
    fun decrypt(encryptedPayload: ByteArray): ByteArray {
        require(encryptedPayload.size >= 8 + 16) { "Encrypted frame too short" }
        val seq = ByteBuffer.wrap(encryptedPayload, 0, 8).long
        require(seq > lastRecvCounter) { "Replayed or out-of-order encrypted packet ($seq <= $lastRecvCounter)" }

        val iv = ByteArray(12)
        System.arraycopy(recvIvPrefix, 0, iv, 0, 4)
        ByteBuffer.wrap(iv, 4, 8).putLong(seq)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val plain = cipher.doFinal(encryptedPayload, 8, encryptedPayload.size - 8)
        lastRecvCounter = seq
        return plain
    }
}
