# 06 — Pending Work and Prioritized Task Backlog

**Last Updated:** 2026-12-03 (Post-Milestones 0–5)

This backlog tracks both **completed Milestone 0–5 engineering work** (with automated verification status) and **remaining hardware QA / post-MVP feature work**.

---

## Section 1: Initial Audit Bugs — Implementation Status

- **`[BUG-001]` Fix API 26 `java.time.Instant` Lint Errors:** **Implemented & Verified** (`minSdk = 33` in `app/build.gradle.kts`; `lintDebug` passes with `0 errors`).
- **`[BUG-002]` Restart Active Host Listener on Port Change:** **Implemented** (`RemoteHostService` observes `settingsFlow` and calls `P2PServerHost.restartListener`); two-device live port change test **Not run**.
- **`[BUG-003]` Move Synchronous `TailscaleInterfaceScanner.scan()` Off Main Thread:** **Implemented** (`RemoteHostService` scans inside `serviceScope` on `Dispatchers.IO` after `startForeground()`).
- **`[BUG-004]` Bounds-Check `H264SurfaceDecoder` & Off-I/O Threading:** **Implemented & Bounds-Verified** (`safeWriteToInputBuffer` in `MeshDeskProtocolAndAuthTest`, single-thread `decodeExecutor`); hardware `MediaCodec` stream test **Not run**.
- **`[BUG-005]` Flush Dependent P-Frames & Request IDR on H.264 Queue Congestion:** **Implemented** (`P2PServerHost` + debounced `IDR_SYNC_REQUEST` `0x0E` -> `PARAMETER_KEY_REQUEST_SYNC_FRAME`); live congestion test **Not run**.
- **`[BUG-006]` Preserve Custom Peer Nicknames & Enforce Unique IP Index:** **Implemented & Verified** (`MeshDeskDatabase.MIGRATION_1_2` + `overwriteAlias = false` + `renameSavedPeer` verified in `MeshDeskDatabaseAndViewModelTest`).
- **`[BUG-007]` Record All Controller Session Outcomes & Fix Host `avgRttMs`:** **Implemented & Verified** (`P2PClientSession.sessionFinishedLog` + rolling RTT on `P2PServerHost` + atomic `WireProtocol.writePacket` + `SESSION_CLOSE` socket ownership fix verified in `P2PLoopbackIntegrationTest`).
- **`[BUG-008]` Fix `WireProtocol` 65KB `writeUTF` Limit & Decode Dimension Bounds:** **Implemented & Verified** (16KB UTF-8 truncation/rejection + `16..8192` dimensions verified in `MeshDeskProtocolAndAuthTest`).
- **`[BUG-009]` Add `GLOBAL_QUICK_SETTINGS` Pie Button & Clean Up Dead Affordances:** **Implemented** (`RemoteViewportScreen.kt`); physical device test **Not run**.
- **`[BUG-010]` Fix Deprecated `ScreenShare` Icon & Landscape `SCROLL` Strip Overlap:** **Implemented** (`DeskHomeScreen.kt`, `RemoteViewportScreen.kt` hides `SCROLL` strip when `pieMenuExpanded`).

---

## Section 2: Security Findings — Implementation Status

- **`[SEC-001]` Bind ECDH Session Keys to Auth Secret & Encrypt `AUTH_RESULT`:** **Implemented & Verified** (`CryptoAuth.deriveSessionCryptoBox`, `ENCRYPTED_AUTH_RESULT(0x0C)`, `MeshDeskProtocolAndAuthTest`, `P2PLoopbackIntegrationTest`).
- **`[SEC-002]` Eliminate Silent Plaintext Fallback in `KeystoreSecretCipher`:** **Implemented & Verified** (`encryptOrFail` / `decryptOrFail` fail-closed verified in `MeshDeskProtocolAndAuthTest`).
- **`[SEC-003]` Harden Unattended Password (10+ Chars), PBKDF2, Lockouts & PIN Auto-Rotation:** **Implemented & Verified** (`PBKDF2WithHmacSHA256` 120k iterations, 10+ chars, exponential lockouts, PIN rotation on 3 failures/decline/disconnect verified in `MeshDeskProtocolAndAuthTest` & `P2PLoopbackIntegrationTest`).
- **`[SEC-004]` Host ECDSA Identity Key & TOFU Pinning in `SavedPeerEntity`:** **Implemented & Verified** (`KeystoreDeviceIdentitySigner` / `InMemoryDeviceIdentitySigner`, challenge transcript verification, mismatch rejection & reset verified in `P2PLoopbackIntegrationTest` & `MeshDeskDatabaseAndViewModelTest`).

---

## Section 3: Foundation, Quality & Reliability Items — Status

- **`[GUI-001]` Background Incoming PIN Heads-Up Notification:** **Implemented** (`RemoteHostService` notification `4202` with `Accept` / `Decline` actions); two-device background QA **Not run**.
- **`[FEAT-001]` Mid-Session Permission Revocation (`Touch` / `Clipboard`):** **Implemented & Verified in Loopback** (`PERMISSION_UPDATE(0x0D)` + `DeskHomeScreen` chips).
- **`[FEAT-003]` Network Reachability & Tailscale Diagnostic Panel:** **Implemented** (`NetworkDiagnostics.diagnoseReachability` + `DiagnosticReportDialog` in `DeskHomeScreen.kt`).
- **`[NET-001]` Host `ServerSocket` Auto-Rebind on Tailscale IP Change:** **Implemented** (`RemoteHostService` combines `observeNetworkChanges()` + `settingsFlow`).
- **`[FOUND-001]` Cold-Start DataStore Race:** **Implemented** (`refreshSettingsSnapshot()` awaited before host bind).
- **`[FOUND-003]` Prune Unused Dependencies, Gradle Plugins & Template Resources:** **Implemented** (`google-services`, `secrets`, `navigation-compose`, `logging-interceptor`, unused `strings.xml`/`colors.xml` cleaned).
- **`[QA-001]` Offline Robolectric & Loopback/ViewModel/Room Test Suite:** **Implemented & Verified** (`17/17` tests passing offline via `gradle :app:testDebugUnitTest`).

---

## Section 4: Remaining Open Tasks (Hardware QA & Post-MVP)

### [QA-HW] Physical Two-Device Android 13–17 Hardware & Release Verification (**P0 — Next User Step**)
- Status: **Not run** (no emulator/ADB/upload keystore in build container)
- Scope: Execute manual checklist in `08_TESTING_AND_QA_PLAN.md` (`QA-T05`, `QA-T06`, `QA-T08`, `QA-T11`, `QA-T13`, `QA-T14`, `QA-T16`, `QA-T20`, `QA-T21`) on two Tailscale-connected Android 13–17 devices, plus owner-signed `gradle :app:assembleRelease` (`13_INSTALLATION_PERMISSIONS_AND_SECURITY.md`).

### [FOUND-002] Modularize `DeskHomeScreen.kt` & `RemoteViewportScreen.kt` (**P2**)
- Status: Not started | Split large screen composables into focused sub-files (`<= 450` lines each).

### [FEAT-002] Bidirectional Clipboard Sync (Host -> Controller) (**P1 Post-MVP**)
- Status: Not started | Add explicit Host notification / foreground trigger with echo-loop suppression.

### [FEAT-004] Opt-In Encrypted Chunked File Transfer (`SAF` + `MediaStore`) (**P2 Post-MVP**)
- Status: Not started | Filename sanitization, SHA-256 verification, bounded streaming chunks.

### [FEAT-005] Remote `AudioPlaybackCapture` & Multi-Display Picker (**P3 Post-MVP**)
- Status: Not started | Optional API 29+ playback audio stream and external display selection.

### [QA-002] GitHub Actions CI Workflow & Hardware Latency Benchmark (**P1 Post-MVP**)
- Status: Partial (`app/proguard-rules.pro` rules added; CI YAML and hardware benchmark **Not started**).

### [GUI-003] / [GUI-004] Setup Checklist Card, Host Floating Pill & Local Zoom Toggle (**P2 Post-MVP**)
- Status: Not started | UX polish enhancements.
