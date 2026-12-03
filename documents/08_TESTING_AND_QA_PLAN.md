# 08 — Testing and QA Plan

**Last Updated:** 2026-12-03 (Post-Milestone 5 Test Suite Expansion)  
**Current QA Coverage:** **Automated JVM, Loopback Socket, and Robolectric Suites Passing (`17/17`).** Cryptographic primitives (`PBKDF2WithHmacSHA256`, ECDSA P-256 signatures, ECDH-bound session keys, AES-256-GCM anti-replay), wire codecs/fuzz bounds, Keystore fail-closed guards, full `P2PServerHost` <-> `P2PClientSession` TCP loopback flows (PIN, unattended auth, lockouts, PIN rotation, TOFU mismatch, live permissions, Tailscale guard), Room v1->v2 migration, and `MeshDeskViewModel` target parsing/policy enforcement all pass automatically. Live two-device hardware tests (`MediaProjection`, hardware `MediaCodec`, `AccessibilityService`, Tailscale `tun0`, and signed release APK) remain **Not run** in this headless container.

---

## 1. Environment & Verification Results (2026-12-03)

| Gate / Tool | Last Run Result (2026-12-03) | Scope Covered | Known Blocker / Note |
|---|---|---|---|
| `compile_applet` | **Passed** | Full Kotlin + Compose compilation into Debug APK (`minSdk = 33`, `targetSdk = 36`) | None |
| `lint_applet` (`gradle :app:lintDebug` + `:app:lint`) | **Passed** (`0 errors, 52 warnings`) | Android static lint checks across `main`, `unitTest`, `androidTest` | Remaining 52 warnings are informational `GradleDependency` / `NewerVersionAvailable` / `ObsoleteSdkInt` notices; `0` errors |
| `gradle :app:testDebugUnitTest` | **Passed** (`17 tests, 0 failures, 0 skipped` in `12.36s`) | `ExampleUnitTest` (1), `ExampleRobolectricTest` (1), `MeshDeskProtocolAndAuthTest` (9), `P2PLoopbackIntegrationTest` (3), `MeshDeskDatabaseAndViewModelTest` (3) | Robolectric SDK 36 configured offline via pre-cached `.m2` JAR in `app/build.gradle.kts` |
| `:app:connectedDebugAndroidTest` / Physical Device QA | **Not run** | Live `MediaProjection`, hardware `MediaCodec` H.264, `AccessibilityService`, real Tailscale `tun0`, background notification UI | Headless build container has no Android Emulator or ADB |
| `gradle :app:assembleRelease` | **Not run** | Signed Release APK with `my-upload-key.jks` | Private release upload keystore and passwords are held by the owner (`documents/13_INSTALLATION_PERMISSIONS_AND_SECURITY.md`) |

---

## 2. Automated Test Suite Inventory (17 Passing Tests)

1. **`ExampleUnitTest` (1 test):** Basic JVM sanity verification.
2. **`ExampleRobolectricTest` (1 test):** Offline Robolectric SDK 36 resource & application context check (`app_name == "MeshDesk"`).
3. **`MeshDeskProtocolAndAuthTest` (9 tests):**
   - `tailscaleCgnatRangeDetectionIsAccurate`
   - `inviteCodeCodecRoundTripAndChecksumValidation`
   - `hmacChallengeProofMatchesPinAndSaltedUnattendedVerifier`
   - `wireProtocolRoundTripPreservesVideoAndInputPayloads`
   - `ecdhSessionCryptoBoxEncryptsAndRejectsTamperingOrReplay` (including MITM `authKeyMaterial` mismatch)
   - `pbkdf2AndPasswordLengthAndEcdsaChallengeVerificationWorkCorrectly`
   - `keystoreCipherFailsClosedWhenKeystoreUnavailable`
   - `wireProtocolRejectsInvalidDimensionsOversizedInputAndBufferOverflow` (dimension bounds, UTF-8 truncation, forged length rejection, H.264 `ByteBuffer` bounds guard)
   - `networkClientsInstantiateAndParseTailscaleJsonCleanly`
4. **`P2PLoopbackIntegrationTest` (3 tests):**
   - `pinAuthHandshakeRemoteInputPermissionUpdateAndCleanDisconnectWorkOverLoopback` (PIN accept, encrypted `ENCRYPTED_AUTH_RESULT`, RTT measurement, live `PERMISSION_UPDATE`, `COMPLETED` logs, PIN rotation)
   - `wrongPinTriggersLockoutAndPinRotationAndHostDeclineRejectsCleanly` (3x wrong PIN -> `30s` lockout + PIN auto-rotation + `AUTH_LOCKED_OUT`)
   - `unattendedPbkdf2AuthHostDeclineTofuMismatchAndTailscaleGuardWorkAsDesigned` (`BLOCKED_NON_TAILSCALE` guard, TOFU mismatch rejection, unattended PBKDF2 login, host decline `REJECTED` + PIN rotation)
5. **`MeshDeskDatabaseAndViewModelTest` (3 tests — Robolectric SDK 36):**
   - `roomMigration1To2DeduplicatesPeersAndAddsUniqueIndexAndFingerprint` (v1->v2 SQLite deduplication, `overwriteAlias = false`, `resetPeerFingerprint`, `session_logs`)
   - `parsePeerTargetInputHandlesInviteCodesInlinePortsAndRejectsInvalid9DigitCodes`
   - `viewModelEnforcesStrictTailscaleOnlyAndMin10CharUnattendedPassword`

---

## 3. Master QA Verification Matrix

| Test ID | Feature | Scope / Expected Result | Priority | Automatable | Current Status |
|---|---|---|---|---|---|
| **QA-T01** | Build & Static Lint | Clean `compile_applet` & `lintDebug` (`0 errors`) | P0 | Yes | **Pass** (`0 errors, 52 warnings`) |
| **QA-T02** | Invite Code & CGNAT | `100.64.0.0/10` round-trip + Luhn check + rejection of LAN/invalid codes | P0 | Yes | **Pass** (`MeshDeskProtocolAndAuthTest`) |
| **QA-T03** | Crypto & Framing | Bound ECDH, ECDSA challenge signature, AES-GCM tamper/replay/MITM rejection | P0 | Yes | **Pass** (`MeshDeskProtocolAndAuthTest`) |
| **QA-T04** | Wire Codec (Normal & Fuzz) | H.264/JPEG codecs, >16KB truncation & forged length rejection, invalid dims `0..8192`, buffer overflow guard | P0 | Yes | **Pass** (`MeshDeskProtocolAndAuthTest`) |
| **QA-T05** | First Launch & Permission Flow | Fresh install; Tailscale banner, `POST_NOTIFICATIONS` prompt, Accessibility CTA on Android 13–17 | P0 | Partial | **Not run** (Requires physical device) |
| **QA-T06** | Host Consent & Accept | Two-device PIN accept (`Touch ON`, `Clipboard ON`), video starts within 2s | P0 | No (2-device) | **Not run** (Protocol/state verified in loopback; live video requires physical devices) |
| **QA-T07** | Host Reject & 45s Timeout | Host declines or times out; controller sees error, PIN rotates cleanly | P0 | Yes (Loopback) | **Pass (Loopback)** / **Not run (2-device)** |
| **QA-T08** | Background Host Consent | Heads-up `IMPORTANCE_HIGH` notification (`4202`) with Accept/Decline actions when host is backgrounded | P0 | Partial | **Implemented; Not run (2-device)** |
| **QA-T09** | Auth Failure & Brute Force | Wrong PIN x3 triggers PIN rotation + `30s..1800s` exponential lockout & `AUTH_LOCKED_OUT` log | P0 | Yes (Loopback) | **Pass (Loopback)** |
| **QA-T10** | Non-Tailscale Rejection | Strict `tailscaleOnly = true` closes non-CGNAT peers (`127.0.0.1` / LAN) and logs `BLOCKED_NON_TAILSCALE` | P0 | Yes (Loopback) | **Pass (Loopback & ViewModel)** |
| **QA-T11** | Live Port & IP Rebind | Changing listen port or Tailscale `tun0` IP cleanly restarts `P2PServerHost` listener | P0 | Partial | **Implemented; Not run (2-device `tun0` flap)** |
| **QA-T12** | Disconnect & 120s Reconnect | Clean disconnect sends encrypted `SESSION_CLOSE`, logs `COMPLETED`, rotates PIN; drops trigger `RECONNECT_TOKEN` | P0 | Yes (Loopback) | **Pass (Clean disconnect in Loopback)** / **Not run (2-device drop)** |
| **QA-T13** | Tailscale Flap Recovery | Toggle Tailscale VPN OFF -> ON while hosting pauses/resumes listener cleanly | P1 | No | **Not run** (Requires physical device) |
| **QA-T14** | High Latency / Packet Loss | H.264 queue flush + IDR sync request without `BufferOverflowException` or frozen decoder | P1 | Partial | **Bounds Pass (Unit)** / **Live video Not run (2-device)** |
| **QA-T15** | Rotation & Foldable Resize | Video aspect ratio adapts smoothly; Pie menu hides right-edge `SCROLL` strip | P1 | Partial | **Not run** (Requires physical device) |
| **QA-T16** | Live Input Permissions | Mid-session `Touch`/`Clipboard` toggles propagate via `PERMISSION_UPDATE` | P0 | Yes (Loopback) | **Pass (Loopback)** / **Accessibility injection Not run (2-device)** |
| **QA-T17** | Clipboard Sync | Controller -> Host clipboard respects `allowClipboard`; bidirectional host push remains future (`FEAT-002`) | P1 | Yes (Loopback) | **Pass (Loopback)** / **System clipboard Not run (2-device)** |
| **QA-T18** | Keystore Failure Safety | Missing/locked Keystore aborts credential save (`Result.failure`), never persisting plaintext | P0 | Yes | **Pass** (`MeshDeskProtocolAndAuthTest`) |
| **QA-T19** | Saved Peers & Audit History | Room v1->v2 migration deduplicates rows, preserves custom alias (`overwriteAlias = false`), TOFU reset & logs | P1 | Yes | **Pass** (`MeshDeskDatabaseAndViewModelTest`) |
| **QA-T20** | Resource Cleanup & Long-Run Soak | 30-minute active two-device stream + 10 connect/disconnect cycles with zero codec/socket leaks | P1 | No | **Not run** (Requires physical device) |
| **QA-T21** | Android 13–17 Compatibility | Physical matrix across Android 13 (33), 14 (34), 15 (35), 16/17 (36+) | P0 | No | **Not run** (Requires physical device) |
| **QA-T22** | Offline Robolectric Execution | `ExampleRobolectricTest` + `MeshDeskDatabaseAndViewModelTest` pass offline in Gradle | P0 | Yes | **Pass** (`app/build.gradle.kts` offline config) |

---

## 4. Performance & Telemetry Benchmark Plan (**Not Run**)

Because no emulator or physical device is connected to the build container, **runtime FPS, latency, CPU, RAM, and battery measurements have Not run.** Once two physical Android 13–17 devices are available on Tailscale, measure under (A) Same-LAN Tailscale direct (`<15ms` RTT) and (B) Cross-carrier Wi-Fi <-> 5G Tailscale (`40–100ms` RTT):

| Metric | Target Threshold (MVP Goal) | Measurement Tool / Method | Current Status |
|---|---|---|---|
| **Glass-to-Glass Video Latency** | <= 120 ms (H.264 direct), <= 250 ms (cross-carrier) | Side-by-side millisecond clock captured externally (`t_controller - t_host`) | **Not run** |
| **Input Round-Trip Responsiveness** | <= 80 ms from controller tap to host UI reaction | Video recording + Wire timestamp delta | **Not run** |
| **Streaming Frame Rate** | >= 24–30 fps steady during UI scrolling | Controller `SessionStats.fps` telemetry + Perfetto `SurfaceFlinger` | **Not run** |
| **H.264 Bitrate & Fallback** | 0.8–2.5 Mbps adaptive; graceful JPEG fallback on encoder failure | `SessionStats.kbps` + `adb logcat` (`H.264` vs `JPEG`) | **Not run** |
| **Memory & Leak Check** | < 220 MB PSS steady state; 0 VirtualDisplay/Codec leaks post-stop | `adb shell dumpsys meminfo com.aistudio.meshdesk.xqtrpk` | **Not run** |
| **Thermal / Battery Drain** | < 12% battery / 30 min host share; >= 15fps under thermal load | Battery Historian / `dumpsys battery` | **Not run** |

---

## 5. Automated CI & Release Checklist

1. `gradle :app:lintDebug` -> **Passed** (`0 errors`).
2. `gradle :app:testDebugUnitTest` -> **Passed** (`17/17` tests offline).
3. `gradle :app:assembleDebug` / `compile_applet` -> **Passed**.
4. `gradle :app:assembleRelease` -> **Manual owner step** with private upload keystore (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`).
5. **Two-Device Pre-Release Sign-Off:** Run `QA-T05`, `QA-T06`, `QA-T08`, `QA-T11`, `QA-T13`, `QA-T14`, `QA-T16`, `QA-T20`, `QA-T21` on physical Android 13–17 devices before sharing APK widely.
