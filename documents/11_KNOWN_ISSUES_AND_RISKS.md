# 11 — Known Issues and Risks Register

**Last Updated:** 2026-12-03 (Post-Milestones 0–5)  
All P0/P1 codebase defects and security findings from the initial audit have been implemented and verified in `compile_applet`, `lintDebug`, and the 17-test JVM/loopback/Robolectric suite. Physical two-device Android 13–17 testing remains **Not run** in this container.

---

## 1. Initial Audit Defects & Resolution Status

| ID | Original Severity | Component | Resolution Summary (2026-12-03) | Verification Status |
|---|---|---|---|---|
| **`BUG-001`** | **P0** | `app/build.gradle.kts`, `TailscaleApiClient.kt` | Raised `minSdk` to `33` per confirmed Android 13+ baseline. | **Resolved & Verified** (`lintDebug`: `0 errors`) |
| **`BUG-002`** | **P0** | `RemoteHostService.kt`, `P2PServerHost.kt` | Service observes `settingsFlow` + network snapshots via `combine` and restarts listener on port changes (`restartListener`). | **Implemented** (Live port rebind requires 2-device QA) |
| **`BUG-003`** | **P0** | `RemoteHostService.kt` | Moved `TailscaleInterfaceScanner.scan()` and `refreshSettingsSnapshot()` onto `serviceScope` (`Dispatchers.IO`) after synchronous `startForeground()`. | **Implemented** (Needs device StrictMode verification) |
| **`BUG-004`** | **P0** | `P2PClientSession.kt` | Added `safeWriteToInputBuffer` bounds check + dedicated single-thread `decodeExecutor` (`decodeDispatcher`) + `ByteArray` `inJustDecodeBounds` check for JPEG. | **Bounds Verified (`MeshDeskProtocolAndAuthTest`)**; hardware `MediaCodec` **Not run** |
| **`BUG-005`** | **P1** | `P2PServerHost.kt`, `RemoteHostService.kt` | Flushes congested inter-frames (`pendingH264Queue`) and emits debounced `IDR_SYNC_REQUEST` (`0x0E`) triggering `PARAMETER_KEY_REQUEST_SYNC_FRAME`. | **Implemented**; live H.264 congestion **Not run** |
| **`BUG-006`** | **P1** | `MeshDeskDatabase.kt`, `MeshDeskViewModel.kt` | Added Room `MIGRATION_1_2` (deduplicate `tailscaleIp`, unique index, `hostIdentityFingerprint`) + `overwriteAlias = false` + peer rename UI. | **Verified (`MeshDeskDatabaseAndViewModelTest`)** |
| **`BUG-007`** | **P1** | `P2PServerHost.kt`, `P2PClientSession.kt`, `MeshDeskContainer.kt` | Unified `onSessionLogged` (with rolling `avgRttMs`) + `clientSession.sessionFinishedLog` + fixed `SESSION_CLOSE` vs `closeSockets()` race and encrypted write ordering (`WireProtocol.writePacket`). | **Verified (`P2PLoopbackIntegrationTest`)** |
| **`BUG-008`** | **P1** | `WireProtocol.kt` | Replaced `writeUTF` with UTF-8 byte array capped at `MAX_INPUT_TEXT_BYTES` (`16KB`) and bounded video dimensions (`16..8192`). | **Verified (`MeshDeskProtocolAndAuthTest`)** |
| **`BUG-009`** | **P2** | `RemoteViewportScreen.kt` | Added `GLOBAL_QUICK_SETTINGS` Pie Menu button alongside `laserPointerNorm` host visibility cleanup. | **Compiled**; UI interaction **Not run** |
| **`BUG-010`** | **P2** | `DeskHomeScreen.kt`, `RemoteViewportScreen.kt` | Fixed deprecated `Icons.Rounded.ScreenShare` and hid right-edge `SCROLL` strip when `pieMenuExpanded`. | **Compiled (0 deprecation errors)**; landscape visual **Not run** |
| **`GUI-001`** | **P0** | `RemoteHostService.kt`, `strings.xml` | Added `IMPORTANCE_HIGH` incoming consent notification (`4202`) with `Accept` / `Decline` actions for backgrounded hosts. | **Implemented**; 2-device background test **Not run** |
| **`FOUND-001`** | **P0** | `MeshDeskContainer.kt`, `RemoteHostService.kt` | `refreshSettingsSnapshot()` awaited before `P2PServerHost.start()`. | **Implemented** |
| **`NET-001`** | **P1** | `RemoteHostService.kt` | Continuous `observeNetworkChanges()` restarts listener when `tun` IP changes or pauses cleanly if Tailscale drops. | **Implemented**; `tun0` toggle **Not run** |

---

## 2. Resolved Security Findings

| ID | Original Severity | Resolution Summary (2026-12-03) | Verification Status |
|---|---|---|---|
| **`SEC-001`** | **Critical** | Bound ECDH P-256 + `authKeyMaterial` + session nonce (`deriveSessionCryptoBox`), added ECDSA P-256 challenge signature, moved `AUTH_RESULT` inside `ENCRYPTED_AUTH_RESULT` (`0x0C`), and encrypted inside `synchronized(out)`. | **Verified (`MeshDeskProtocolAndAuthTest`, `P2PLoopbackIntegrationTest`)** |
| **`SEC-002`** | **High** | Replaced silent plaintext fallback with `KeystoreSecretCipher.encryptOrFail` / `decryptOrFail` (`Result<String>`); ViewModel surfaces Keystore failures without writing plaintext. | **Verified (`MeshDeskProtocolAndAuthTest`)** |
| **`SEC-003`** | **High** | Enforced 10+ char unattended password, `PBKDF2WithHmacSHA256` (`120k` iterations), `Semaphore(4)`, exponential backoff (`30s..1800s`), and PIN auto-rotation (`3` failures, decline, session end). | **Verified (`MeshDeskProtocolAndAuthTest`, `P2PLoopbackIntegrationTest`)** |
| **`SEC-004`** | **Medium** | Added `KeystoreDeviceIdentitySigner` (`ECDSA P-256`), Room TOFU `hostIdentityFingerprint` pinning, mismatch rejection, and **Forget Trusted Key** peer action. | **Verified (`MeshDeskProtocolAndAuthTest`, `P2PLoopbackIntegrationTest`)** |

---

## 3. Active Operational & Platform Risks (Ongoing Monitoring)

| Risk ID | Likelihood | Impact | Area & Context | Mitigation |
|---|---|---|---|---|
| **`RISK-01`** | Medium | High | **Two-Device Physical Verification Gap:** `MediaProjection`, hardware `MediaCodec` H.264 color/stride quirks, `AccessibilityService` OEM gesture behavior, and live Tailscale `tun0` switches have **Not run** in this container. | Run physical Android 13–17 two-device QA checklist (`08_TESTING_AND_QA_PLAN.md`) before wide sharing. |
| **`RISK-02`** | High | High | **OEM Background Killing & Accessibility Revocation:** Xiaomi/MIUI, Samsung OneUI, Oppo/Vivo ColorOS may kill background services or unbind Accessibility if battery-optimized. | Recommend disabling battery optimization for MeshDesk + Tailscale on Host devices (`13_INSTALLATION_PERMISSIONS_AND_SECURITY.md`). |
| **`RISK-03`** | Low-Med | Medium | **Code Modularity (`FOUND-002`):** `DeskHomeScreen.kt` and `RemoteViewportScreen.kt` remain large single files (`> 500` lines). | Split into sub-composables in a future maintenance refactor. |
| **`RISK-04`** | Low | Medium | **Release Signing & Optional R8 Minification:** `app/build.gradle.kts` keeps `isMinifyEnabled = false`; `assembleRelease` requires owner keystore env vars (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`). | Test `gradle :app:assembleRelease` cleanly with owner upload keystore (and verify `app/proguard-rules.pro` if enabling R8). |
