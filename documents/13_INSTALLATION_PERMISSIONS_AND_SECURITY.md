# 13 — Installation, Permissions, and Security Architecture (Android 13–17)

**Last Updated:** 2026-12-03  
**Baseline:** `minSdk = 33` (Android 13+), `compileSdk = 36`, `targetSdk = 36`, Strict Tailscale-Only (`100.64.0.0/10`), Private APK Sideloading.

---

## 1. Prerequisites & Private Sideload Installation

1. **Supported Devices:** Android 13 (API 33) through Android 16/17 (API 36+). Devices below API 33 are intentionally excluded (`app/build.gradle.kts`).
2. **Tailscale Client Required:** Install the official **Tailscale** Android app on both the Host and Controller devices and sign both into the **same tailnet**.
   - MeshDesk strictly validates peers against Tailscale CGNAT (`100.64.0.0/10`) and `.ts.net` MagicDNS addresses resolving to `100.64.0.0/10`.
   - Ordinary Wi-Fi/LAN IP addresses (e.g., `192.168.x.x`, `10.x.x.x`, `127.0.0.1`) are blocked at both the UI/ViewModel validation layer (`MeshDeskViewModel.kt`) and the TCP server socket acceptor (`P2PServerHost.kt`).
3. **Install APK:** Sideload the signed Debug or Release APK onto both Android devices (`Install unknown apps` enabled for your file manager/browser).

---

## 2. Host Setup & Runtime Permissions Checklist

To share a screen from an **Android Host** device:

1. **Connect Tailscale:** Open Tailscale and toggle VPN **On**. MeshDesk's Home banner automatically detects the `tun` CGNAT IP (`100.x.y.z`) and generates your deterministic **9-digit Tailscale Invite Code** (`InviteCodeCodec`).
2. **Notifications (`POST_NOTIFICATIONS` — Android 13+ Runtime Prompt):**
   - Required to display the foreground `MediaProjection` service notification (`4201`) and **high-priority (`IMPORTANCE_HIGH`) incoming connection approval alerts (`4202`)** with **Accept** / **Decline** action buttons when MeshDesk is backgrounded.
3. **Screen Capture (`MediaProjection` System Consent):**
   - Triggered every time the user taps **Start Host Sharing**. Android 13–16 enforces per-session media projection approval; no silent background screen capture is possible.
4. **Remote Touch & Keyboard Injection (`RemoteInputAccessibilityService` — Optional):**
   - Enable **MeshDesk Remote Input** in **Android Settings -> Accessibility** if you want the Controller to send taps, swipes, scrolls, pinches, global Back/Home/Recents/Quick Settings, and text entry.
   - If left disabled, Host sessions still work safely in **View-Only** mode.
5. **Keep Screen Awake While Hosting (Optional):**
   - Configurable under **Security -> Host Screen & Security -> Keep Screen Awake While Hosting**. Applies `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON` while `MainActivity` is hosting so the OS does not auto-lock and blackout `MediaProjection`.

---

## 3. Security Architecture & Cryptographic Controls

| Layer | Implementation & File Evidence | Guarantee |
|---|---|---|
| **Network Isolation** | `TailscaleInterfaceScanner.isTailscaleCgnatIp`, `P2PServerHost.handleIncomingClient` | Non-`100.64.0.0/10` peers are closed immediately and logged as `BLOCKED_NON_TAILSCALE`. |
| **Host Identity (ECDSA + TOFU)** | `KeystoreDeviceIdentitySigner` (`CryptoAuth.kt`), `SavedPeerEntity.hostIdentityFingerprint` (`MeshDeskDatabase.kt`) | Host signs every `AUTH_CHALLENGE` (`nonceHex`, `hostDeskId`, `unattendedSaltHex`, `hostEcdhPublicKey`) with a persistent hardware-backed ECDSA P-256 key. Controller pins the SHA-256 fingerprint on first trust (TOFU) and blocks key changes unless explicitly cleared via **Forget Trusted Key**. |
| **Key Exchange & Mutual Proof** | `CryptoAuth.computeBoundChallengeProof`, `CryptoAuth.deriveSessionCryptoBox` | Ephemeral ECDH P-256 is mixed with the verified credential material (`PIN`, `PBKDF2` verifier, or `RECONNECT_TOKEN`), both ephemeral public keys, and session nonce. MITM key substitution or wrong credentials fail handshake decryption. |
| **Encrypted Session Framing** | `SessionCryptoBox` + `WireProtocol.writePacket` (`ENCRYPTED_AUTH_RESULT`) | AES-256-GCM with directional IV prefixes (`0x01`/`0x02`) and monotonic 64-bit sequence numbers inside `synchronized(out)` to prevent sequence inversion and replay. `AUTH_RESULT` (including `reconnectTokenHex`) is encrypted before transmission. |
| **Session PIN Rotation** | `MeshDeskContainer.rotatePin`, `P2PServerHost.recordAuthFailure` | 6-digit PIN auto-rotates after `3` consecutive failed PIN attempts, after host decline (`REJECTED`), and after completed/disconnected PIN sessions. |
| **Unattended Password Hardening** | `CryptoAuth.deriveUnattendedVerifier`, `SettingsPreferencesStore.kt` | Minimum **10 characters** (`MIN_UNATTENDED_PASSWORD_LENGTH = 10`); stretched via `PBKDF2WithHmacSHA256` (`120,000` iterations, 256-bit) with per-install random 16-byte salt. |
| **Brute-Force Lockouts** | `P2PServerHost.lockoutDurationMsFor` + `Semaphore(4)` | Caps concurrent handshakes (`4`) and enforces exponential per-IP/global lockouts (`30s -> 60s -> 180s -> 600s -> 1800s`). |
| **Credential Storage** | `KeystoreSecretCipher.encryptOrFail` / `decryptOrFail` | AndroidKeyStore AES-256-GCM for optional Tailscale API tokens and GitHub PATs. **Fail-closed**: never writes plaintext on Keystore error. |
| **Mid-Session Revocation** | `PERMISSION_UPDATE(0x0D)`, `DeskHomeScreen` live chips | Host can toggle `Touch` and `Clipboard` mid-session without restarting the stream. |

---

## 4. Private Release Build & Signing Instructions

For private APK distribution outside AI Studio debug builds (`app/build.gradle.kts` preserves `signingConfigs.release` via environment variables and `app/proguard-rules.pro` defines keep rules for Moshi, Retrofit, Room, and `WireProtocol`):

```bash
# 1. Generate a private upload keystore (keep outside version control)
keytool -genkey -v -keystore my-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload

# 2. Export signing credentials and build release APK
export KEYSTORE_PATH="$(pwd)/my-upload-key.jks"
export STORE_PASSWORD="<your-keystore-password>"
export KEY_PASSWORD="<your-key-password>"
gradle :app:assembleRelease
```

> **Note:** Never commit `.jks` keystores, passwords, Tailscale API keys, or GitHub PATs into the repository. Note that `app/build.gradle.kts` currently sets `isMinifyEnabled = false`; if enabling `isMinifyEnabled = true` for smaller release APKs, verify `assembleRelease` using the keep rules already added in `app/proguard-rules.pro`.
