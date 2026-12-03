# 12 — Changelog and Audit History

---

## Implementation Entry — 2026-12-03 (Confirmed Milestones 0–5 Execution)

### Confirmed Architecture Baseline Implemented
- **Platform:** Android 13+ (`minSdk = 33`, `compileSdk = 36`, `targetSdk = 36`) for private APK sideloading.
- **Networking:** Strict Tailscale-only connectivity (`100.64.0.0/10` / `.ts.net` resolving to CGNAT, no LAN fallback), automatic listener rebind on Tailscale IP or port change, plus built-in `NetworkDiagnostics` probe (`Diagnose` dialog).
- **Security:** ECDSA P-256 host identity signing + TOFU fingerprint pinning (`SavedPeerEntity.hostIdentityFingerprint` + **Forget Trusted Key** reset), ECDH P-256 bound to verified credentials and session nonce, encrypted `ENCRYPTED_AUTH_RESULT` (`0x0C`), fail-closed `KeystoreSecretCipher`, `10+` char unattended password with `PBKDF2WithHmacSHA256` (`120,000` iterations), exponential lockouts (`30s..1800s`), and automatic 6-digit PIN rotation on failure burst / decline / completed session.
- **Consent, Streaming & Controls:** `IMPORTANCE_HIGH` incoming connection notification (`4202`) with Accept/Decline actions, mid-session live Touch & Clipboard revocation (`PERMISSION_UPDATE`), H.264 `ByteBuffer` bounds guard + dedicated single-thread decode dispatcher + debounced IDR sync request + orphan P-frame flush, Room v1->v2 deduplication migration preserving custom nicknames, `GLOBAL_QUICK_SETTINGS` Pie button, landscape scroll-strip overlap fix, and optional **Keep Screen Awake While Hosting**.
- **Build & Packaging:** Removed unused `google-services` and `secrets` Gradle plugins and `navigation-compose`/`logging-interceptor` dependencies while keeping `signingConfigs`/`signingConfig` intact; added R8/ProGuard keep rules in `app/proguard-rules.pro`.

### Verification Commands Executed & Observed Outcomes (2026-12-03)

| # | Command / Tool | Outcome | Key Details |
|---|---|---|---|
| 1 | `compile_applet` | **Passed** | Debug APK compiled cleanly (`minSdk = 33`, `targetSdk = 36`). Zero source errors. |
| 2 | `lint_applet` (`gradle :app:lintDebug` + `:app:lint`) | **Passed** | **0 errors, 52 warnings** (`app/build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt`). Previous 4 `NewApi` errors resolved cleanly. |
| 3 | `gradle :app:testDebugUnitTest` | **Passed** | **17 tests, 0 failures, 0 skipped** (`12.36s`) across `ExampleUnitTest` (1), `ExampleRobolectricTest` (1, offline SDK 36 configured in `app/build.gradle.kts`), `MeshDeskProtocolAndAuthTest` (9), `P2PLoopbackIntegrationTest` (3), and `MeshDeskDatabaseAndViewModelTest` (3). |
| 4 | Physical Two-Device QA (`MediaProjection`, hardware `MediaCodec`, `AccessibilityService`, live `tun0`) & Signed `assembleRelease` | **Not run** | No Android emulator, ADB device, or owner release keystore is present in this build container. |

### Additional Documentation Deliverable
- Created [`13_INSTALLATION_PERMISSIONS_AND_SECURITY.md`](./13_INSTALLATION_PERMISSIONS_AND_SECURITY.md) covering Android 13–17 sideloading, runtime/system permissions, security architecture, and private release keystore signing.

---

## Audit Entry — 2026-12-03 (Initial Foundation & GUI Re-Audit)

### Audit Scope & Rules Applied
- **Objective:** Inspect the initial MeshDesk repository (`com.aistudio.meshdesk.xqtrpk`), record exact build/lint/test gaps before editing code, and create `documents/01..12`.
- **Historical Snapshot Prior to Milestones 0–5:** `compile_applet` passed with deprecation warning; `MeshDeskProtocolAndAuthTest` passed; `ExampleRobolectricTest` failed offline; `lintDebug` failed with 4 `NewApi` errors (`java.time.Instant` vs `minSdk = 24`); `0` loopback/Room/ViewModel tests existed. All P0/P1 findings from that initial audit have since been implemented and verified above at the code/JVM/Robolectric level, with two-device physical QA remaining **Not run**.
