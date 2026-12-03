package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretCipherBackend {
    fun getOrCreateKey(): SecretKey
}

object AndroidKeystoreSecretBackend : SecretCipherBackend {
    private const val KEY_ALIAS = "meshdesk_token_aes_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    override fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}

object KeystoreSecretCipher {

    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Volatile
    internal var backend: SecretCipherBackend = AndroidKeystoreSecretBackend

    /**
     * Encrypts [plainText] using AndroidKeyStore AES-256-GCM.
     * Fails closed if Keystore encryption is unavailable—never returns plaintext as a fallback.
     */
    fun encryptOrFail(plainText: String): Result<String> {
        if (plainText.isEmpty()) return Result.success("")
        return runCatching {
            val key = backend.getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv ?: error("Cipher produced null IV")
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.getEncoder().encodeToString(iv)
            val dataB64 = Base64.getEncoder().encodeToString(encrypted)
            "enc:$ivB64:$dataB64"
        }
    }

    /**
     * Decrypts a previously encrypted `"enc:<iv>:<ciphertext>"` value.
     * Fails closed on missing `"enc:"` prefix, malformed payloads, or Keystore errors.
     */
    fun decryptOrFail(storedValue: String): Result<String> {
        if (storedValue.isEmpty()) return Result.success("")
        if (!storedValue.startsWith("enc:")) {
            return Result.failure(SecurityException("Refusing unencrypted credential entry"))
        }
        return runCatching {
            val parts = storedValue.split(":", limit = 3)
            require(parts.size == 3) { "Malformed encrypted credential payload" }
            val key = backend.getOrCreateKey()
            val iv = Base64.getDecoder().decode(parts[1])
            val data = Base64.getDecoder().decode(parts[2])
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        }
    }
}
