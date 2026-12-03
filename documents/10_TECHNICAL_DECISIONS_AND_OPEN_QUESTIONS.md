# 10 — Technical Decisions and Open Questions

**Last Updated:** 2026-12-03 (Reflects Confirmed Architectural Baseline)  
This document separates **confirmed facts and resolved decisions in the repository**, **architectural trade-offs**, and remaining post-MVP/hardware considerations.

---

## 1. Resolved Product & Architecture Decisions

| Decision ID | Final Decision | Implementation Evidence |
|---|---|---|
| **`DEC-001` Minimum Android SDK** | **Android 13+ (`minSdk = 33`, `targetSdk = 36`)** | `app/build.gradle.kts:13-14`. Directly eliminated all 4 `NewApi` Lint errors (`TailscaleApiClient.kt`). |
| **`DEC-002` Distribution Channel** | **Private APK Sideloading** | Documented in [`13_INSTALLATION_PERMISSIONS_AND_SECURITY.md`](./13_INSTALLATION_PERMISSIONS_AND_SECURITY.md); `app/proguard-rules.pro` prepared for Moshi, Retrofit, Room, and `WireProtocol`. |
| **`DEC-003` Network Policy** | **Strict Tailscale-Only (`100.64.0.0/10`, no LAN fallback)** | Enforced in `SettingsPreferencesStore.kt:64`, `MeshDeskViewModel.kt:196-220`, `P2PServerHost.kt:221`, and UI copy. |
| **`DEC-004` PIN & Unattended Auth Policy** | **Auto-rotating 6-digit PIN + >= 10-char unattended password (`PBKDF2WithHmacSHA256`, 120k iterations)** | Implemented in `CryptoAuth.kt`, `SettingsPreferencesStore.kt`, `P2PServerHost.kt`, and `ActivityAndSecurityScreens.kt`. |
| **`DEC-005` Unused Plugins & Dependencies** | **Remove confirmed-unused Gradle plugins/deps & template resources** | Removed `google-services` & `secrets` plugins from `/build.gradle.kts` & `/app/build.gradle.kts`; commented out `navigation-compose` & `logging-interceptor`; cleaned unused `strings.xml`/`colors.xml`; preserved `signingConfigs`/`signingConfig` intact. |
| **`DEC-006` Host Screen Behavior** | **Optional Keep-Awake Mode (`FLAG_KEEP_SCREEN_ON`)** | Toggle in `ActivityAndSecurityScreens.kt`, persisted in `SettingsPreferencesStore.kt`, applied in `MainActivity.kt` while hosting. |

---

## 2. Confirmed Technical Architecture in Repository

1. **Application ID vs Namespace:** `applicationId = "com.aistudio.meshdesk.xqtrpk"`, `namespace = "com.example"` (`app/build.gradle.kts`).
2. **External Tailscale Client:** Assumes official Tailscale Android app is active on both devices (`100.64.0.0/10`); MeshDesk binds/connects directly over TCP (`7070` default) and automatically rebinds when `tun` IP or listening port changes.
3. **Host Identity & E2E Security:** Persistent AndroidKeyStore ECDSA P-256 identity key signs `AUTH_CHALLENGE`; controller enforces TOFU fingerprint pinning (`SavedPeerEntity.hostIdentityFingerprint`); ephemeral ECDH P-256 mixes with verified credentials into `SessionCryptoBox` (AES-256-GCM with monotonic sequence anti-replay inside `synchronized(out)`).
4. **Single Active Viewer Model:** Host serves 1 active controller at a time (`disconnectActiveClient` on new authorized session) with mid-session live `Touch` and `Clipboard` permission controls (`PERMISSION_UPDATE`).

---

## 3. Architectural Trade-Offs (Current Design)

| Topic | Implemented Approach | Alternative | Rationale |
|---|---|---|---|
| **Navigation Architecture** | `DeskTab` enum + `BackHandler` (`MainActivity.kt`) | Jetpack Navigation Compose | Kept `DeskTab` for the 4 top-level tabs and pruned unused `navigation-compose` (`FOUND-003`) to reduce APK size and complexity. |
| **TCP vs UDP/QUIC for H.264** | Encrypted TCP over Tailscale WireGuard | Dual UDP/QUIC video channel | Mitigates stall latency via dedicated single-thread `decodeDispatcher`, bounded `Channel(24)`, and debounced `IDR_SYNC_REQUEST` + inter-frame queue flush while avoiding mobile NAT UDP complexity. |
| **Clipboard Sync** | Controller -> Host (`allowClipboard` gated) | Background silent host clipboard polling | Avoids Android 10+ background clipboard restrictions and intrusive Accessibility snooping; explicit Host -> Controller action remains deferred (`FEAT-002`). |
| **Release Signing** | Owner-supplied `my-upload-key.jks` via env vars (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) | Committed debug/shared keystore | Keeps private release keys out of repo; note `isMinifyEnabled = false` by default unless toggled with `app/proguard-rules.pro`. |
