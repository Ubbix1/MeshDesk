package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.network.StreamQualityPreset
import com.example.network.WireProtocol
import com.example.security.CryptoAuth
import com.example.security.KeystoreSecretCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.meshDeskDataStore: DataStore<Preferences> by preferencesDataStore(name = "meshdesk_prefs")

data class MeshDeskSettings(
    val listenPort: Int = WireProtocol.DEFAULT_PORT,
    val tailscaleOnlyMode: Boolean = true,
    val keepAwakeWhileHosting: Boolean = false,
    val unattendedEnabled: Boolean = false,
    val unattendedSaltHex: String = "",
    val unattendedVerifierHex: String = "",
    val allowTouchDefault: Boolean = true,
    val allowClipboardDefault: Boolean = true,
    val defaultQuality: StreamQualityPreset = StreamQualityPreset.BALANCED,
    val tailscaleApiToken: String = "",
    val tailscaleTailnet: String = "-",
    val githubPatToken: String = "",
    val githubGistId: String = "",
)

class SettingsPreferencesStore(private val context: Context) {

    private object Keys {
        val LISTEN_PORT = intPreferencesKey("listen_port")
        val KEEP_AWAKE_WHILE_HOSTING = booleanPreferencesKey("keep_awake_while_hosting")
        val UNATTENDED_ENABLED = booleanPreferencesKey("unattended_enabled")
        val UNATTENDED_SALT = stringPreferencesKey("unattended_salt")
        val UNATTENDED_VERIFIER = stringPreferencesKey("unattended_verifier")
        val ALLOW_TOUCH_DEFAULT = booleanPreferencesKey("allow_touch_default")
        val ALLOW_CLIPBOARD_DEFAULT = booleanPreferencesKey("allow_clipboard_default")
        val DEFAULT_QUALITY = stringPreferencesKey("default_quality")
        val TAILSCALE_TOKEN_ENC = stringPreferencesKey("tailscale_token_enc")
        val TAILSCALE_TAILNET = stringPreferencesKey("tailscale_tailnet")
        val GITHUB_PAT_ENC = stringPreferencesKey("github_pat_enc")
        val GITHUB_GIST_ID = stringPreferencesKey("github_gist_id")
    }

    val settingsFlow: Flow<MeshDeskSettings> = context.meshDeskDataStore.data.map { prefs ->
        val decryptedTailscale = KeystoreSecretCipher.decryptOrFail(
            prefs[Keys.TAILSCALE_TOKEN_ENC].orEmpty()
        ).getOrDefault("")
        val decryptedGithub = KeystoreSecretCipher.decryptOrFail(
            prefs[Keys.GITHUB_PAT_ENC].orEmpty()
        ).getOrDefault("")

        MeshDeskSettings(
            listenPort = (prefs[Keys.LISTEN_PORT] ?: WireProtocol.DEFAULT_PORT).coerceIn(1024, 65535),
            // Confirmed architecture baseline: strict Tailscale-only (100.64.0.0/10), no LAN fallback
            tailscaleOnlyMode = true,
            keepAwakeWhileHosting = prefs[Keys.KEEP_AWAKE_WHILE_HOSTING] ?: false,
            unattendedEnabled = prefs[Keys.UNATTENDED_ENABLED] ?: false,
            unattendedSaltHex = prefs[Keys.UNATTENDED_SALT].orEmpty(),
            unattendedVerifierHex = prefs[Keys.UNATTENDED_VERIFIER].orEmpty(),
            allowTouchDefault = prefs[Keys.ALLOW_TOUCH_DEFAULT] ?: true,
            allowClipboardDefault = prefs[Keys.ALLOW_CLIPBOARD_DEFAULT] ?: true,
            defaultQuality = StreamQualityPreset.fromName(
                prefs[Keys.DEFAULT_QUALITY] ?: StreamQualityPreset.BALANCED.name
            ),
            tailscaleApiToken = decryptedTailscale,
            tailscaleTailnet = prefs[Keys.TAILSCALE_TAILNET]?.ifBlank { "-" } ?: "-",
            githubPatToken = decryptedGithub,
            githubGistId = prefs[Keys.GITHUB_GIST_ID].orEmpty(),
        )
    }

    suspend fun updateListenPort(port: Int) {
        context.meshDeskDataStore.edit { prefs ->
            prefs[Keys.LISTEN_PORT] = port.coerceIn(1024, 65535)
        }
    }

    suspend fun updateKeepAwakeWhileHosting(enabled: Boolean) {
        context.meshDeskDataStore.edit { prefs ->
            prefs[Keys.KEEP_AWAKE_WHILE_HOSTING] = enabled
        }
    }

    suspend fun setUnattendedAccess(enabled: Boolean, newPassword: String?) {
        if (!newPassword.isNullOrBlank()) {
            require(CryptoAuth.isValidUnattendedPassword(newPassword)) {
                "Unattended password must be at least ${CryptoAuth.MIN_UNATTENDED_PASSWORD_LENGTH} characters."
            }
        }
        context.meshDeskDataStore.edit { prefs ->
            prefs[Keys.UNATTENDED_ENABLED] = enabled
            if (!newPassword.isNullOrBlank()) {
                val salt = CryptoAuth.generateSaltHex()
                val verifier = CryptoAuth.deriveUnattendedVerifier(newPassword, salt)
                prefs[Keys.UNATTENDED_SALT] = salt
                prefs[Keys.UNATTENDED_VERIFIER] = verifier
            }
        }
    }

    suspend fun updateDefaultPermissions(allowTouch: Boolean, allowClipboard: Boolean) {
        context.meshDeskDataStore.edit { prefs ->
            prefs[Keys.ALLOW_TOUCH_DEFAULT] = allowTouch
            prefs[Keys.ALLOW_CLIPBOARD_DEFAULT] = allowClipboard
        }
    }

    suspend fun updateDefaultQuality(preset: StreamQualityPreset) {
        context.meshDeskDataStore.edit { prefs ->
            prefs[Keys.DEFAULT_QUALITY] = preset.name
        }
    }

    suspend fun updateTailscaleCredentials(apiToken: String, tailnet: String): Result<Unit> {
        val cleanToken = apiToken.trim()
        val encrypted = KeystoreSecretCipher.encryptOrFail(cleanToken)
            .getOrElse { return Result.failure(it) }
        context.meshDeskDataStore.edit { prefs ->
            prefs[Keys.TAILSCALE_TOKEN_ENC] = encrypted
            prefs[Keys.TAILSCALE_TAILNET] = tailnet.trim().ifBlank { "-" }
        }
        return Result.success(Unit)
    }

    suspend fun updateGitHubSyncCredentials(patToken: String, gistId: String): Result<Unit> {
        val cleanPat = patToken.trim()
        val encrypted = KeystoreSecretCipher.encryptOrFail(cleanPat)
            .getOrElse { return Result.failure(it) }
        context.meshDeskDataStore.edit { prefs ->
            prefs[Keys.GITHUB_PAT_ENC] = encrypted
            prefs[Keys.GITHUB_GIST_ID] = gistId.trim()
        }
        return Result.success(Unit)
    }

    suspend fun updateSavedGistId(gistId: String) {
        context.meshDeskDataStore.edit { prefs ->
            prefs[Keys.GITHUB_GIST_ID] = gistId.trim()
        }
    }
}
