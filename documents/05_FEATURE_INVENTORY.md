# 05 — Feature Inventory and Roadmap Matrix

**Last Audited:** 2026-12-03

---

## 1. Current Feature Inventory (Verified Status Matrix)

| Category | Feature | Current Status | Code Evidence | Notes / Gaps |
|---|---|---|---|---|
| **Core Remote Desktop** | Deterministic 9-digit Tailscale Invite Code (`100.64.0.0/10` + checksum) | **Implemented and verified** | `InviteCodeCodec.kt:14-56`, `MeshDeskProtocolAndAuthTest.kt:34-54` | Encodes/decodes `100.64.0.0/10` deterministically; rejects tampered digits. Fallback hardware `deskId` (`CryptoAuth.kt:16-32`) shown when Tailscale offline. |
| **Core Remote Desktop** | Incoming connection request & explicit host approval | **Implemented but not verified** | `P2PServerHost.kt:314-329`, `DeskComponents.kt:135-265` | Works only if MeshDesk is foregrounded; no high-priority background notification for incoming PIN prompts. |
| **Core Remote Desktop** | Remote screen viewing (H.264 `MediaCodec` + JPEG fallback) | **Implemented but not verified** | `RemoteHostService.kt:278-456`, `P2PClientSession.kt:319-390, 610-733` | Compiles cleanly; wire codecs unit-tested (`MeshDeskProtocolAndAuthTest.kt:133-141`); hardware codecs unverified on device. |
| **Core Remote Desktop** | Remote touch, gestures, navigation & text input with permission | **Implemented but not verified** | `RemoteInputAccessibilityService.kt:43-170`, `RemoteViewportScreen.kt:340-495` | 1-finger tap/double/long/swipe, 2-finger pinch/scroll, trackpad strip, global actions. `ACTION_SET_TEXT` fails on custom non-Accessibility Views; `GLOBAL_QUICK_SETTINGS` has no UI button. |
| **Core Remote Desktop** | Full-screen immersive viewport mode | **Partially implemented** | `RemoteViewportScreen.kt:309-313` | Takes full screen with `Black` background, but system bars are not hidden (`WindowInsetsControllerCompat` immersive mode absent). |
| **Core Remote Desktop** | Resolution & display aspect scaling | **Implemented but not verified** | `RemoteHostService.kt:87-117, 266-268`, `RemoteViewportScreen.kt:252-265` | 16-aligned preset scaling on host + aspect-fit on controller. |
| **Core Remote Desktop** | Multi-monitor selection & switching | **Not implemented** | `MainActivity.kt:195` (`createConfigForDefaultDisplay()`) | Hardcoded to default display only. |
| **Core Remote Desktop** | Session quality indicator & preset selector | **Implemented but not verified** | `WireProtocol.kt:39-55`, `RemoteViewportScreen.kt:555-590, 815-839`, `P2PClientSession.kt:585-621` | Manual presets (`LOW_LATENCY`, `BALANCED`, `CRISP`) + RTT-based auto-adaptation. |
| **Core Remote Desktop** | Latency / FPS / bitrate / E2E / codec telemetry pill | **Implemented but not verified** | `RemoteViewportScreen.kt:555-590`, `P2PClientSession.kt:331-395` | Displays `E2E`, `H.264`/`JPEG`, host name, RTT ms, FPS, kbps. |
| **Core Remote Desktop** | Auto-reconnect & graceful disconnect | **Implemented but not verified** | `P2PClientSession.kt:431-583`, `P2PServerHost.kt:250-260, 352-359` | Client retries 5x with `RECONNECT_TOKEN`; host keeps grant for 120s unless stopped/kicked. Host `ServerSocket` does not rebind if host Tailscale IP changes. |
| **Connectivity** | Direct P2P TCP over Tailscale (`100.64.0.0/10`) & optional LAN | **Implemented but not verified** | `P2PServerHost.kt:124-176`, `TailscaleInterfaceScanner.kt:31-127` | CGNAT IP check verified by unit tests (`MeshDeskProtocolAndAuthTest.kt:22-31`). |
| **Connectivity** | Relay fallback / NAT traversal | **Partially implemented (delegated)** | `AndroidManifest.xml:11-13`, `MainActivity.kt:577-591` | Delegated entirely to installed `com.tailscale.ipn` app (WireGuard/DERP). No built-in relay when Tailscale is unused. |
| **Connectivity** | Firewall & network diagnostics | **Partially implemented** | `TailscaleInterfaceScanner.kt`, `DeskHomeScreen.kt:477-509` | Shows local Tailscale IP / refresh button, but no TCP port reachability probe or peer latency diagnostic tool. |
| **Session Controls** | Pause / resume remote control or mid-session permission revoke | **Not implemented** | `P2PServerHost.kt:387-406` | `allowTouch`/`allowClipboard` are immutable until disconnect. |
| **Session Controls** | Immediate session termination (host & controller) | **Implemented but not verified** | `P2PServerHost.kt:578-606`, `P2PClientSession.kt:611-646` | Host can kick viewer or stop sharing; controller confirms via Back/Close Session. |
| **Session Controls** | Visible active-session indicator on host | **Implemented but not verified** | `RemoteHostService.kt:243-256`, `DeskHomeScreen.kt:799-834` | Ongoing foreground notification + live dashboard banner showing peer IP, FPS, kbps. No screen border/overlay badge when app is backgrounded. |
| **Productivity** | Clipboard sharing with explicit permission | **Partially implemented** | `MeshDeskViewModel.kt:120-126, 267-277`, `MeshDeskContainer.kt:142-148` | Controller -> Host push works. Host -> Controller sync path exists on receiver (`P2PClientSession.kt:398`) **but host never sends local clipboard changes**. |
| **Productivity** | File transfer | **Not implemented** | — | No packet types, picker, or storage handling. |
| **Productivity** | In-session chat / messages | **Not implemented** | — | No chat packet or UI. |
| **Productivity** | Remote audio streaming | **Not implemented** | — | No `AudioPlaybackCapture` or Opus/AAC audio track. |
| **Productivity** | Session history & favorites / address book | **Partially implemented** | `MeshDeskDatabase.kt`, `ActivityAndSecurityScreens.kt:60-190` | Saved peers & logs persist in Room. Bug: `saveOrUpdatePeer` overwrites custom alias (`MeshDeskDatabase.kt:99`); controller failures/host-kicks missing from `session_logs`. |
| **Productivity** | Opt-in Unattended Access | **Implemented but not verified** | `SettingsPreferencesStore.kt:83-93`, `P2PServerHost.kt:243-249, 309-313` | Password-protected opt-in. Needs stronger KDF & >4-char minimum password policy. |
| **Security & Trust** | Authenticated E2E encryption & host identity verification | **Partially implemented (security flaw)** | `CryptoAuth.kt:78-161`, `P2PServerHost.kt:289-382` | ECDH P-256 + AES-256-GCM works for stream encryption & replay counter (unit-tested), **but ECDH keys are unauthenticated and `AUTH_RESULT` is plaintext**. |
| **Security & Trust** | Brute-force protection | **Partially implemented** | `P2PServerHost.kt:178-202, 450-463` | 5 failed auth attempts trigger 60s per-IP lockout; resets counter afterwards. |
| **Operations & Usability** | First-run onboarding & accessibility disclosure | **Partially implemented** | `DeskComponents.kt:412-453`, `MainActivity.kt:208-224` | Has Accessibility disclosure & Tailscale alert dialog; no unified first-run onboarding checklist. |
| **Operations & Usability** | Packaging, release shrinking & updater | **Not implemented** | `app/build.gradle.kts:44-51`, `proguard-rules.pro` | `isMinifyEnabled = false`; no release ProGuard keep rules; no update check mechanism. |

---

## 2. Proposed Feature Specifications & Prioritized Enhancements

### [P0] Authenticated ECDH Key Exchange & Encrypted `AUTH_RESULT`
- **User Value:** Prevents on-path impersonation/MITM attacks and stops `reconnectTokenHex` interception before encryption starts.
- **Dependencies:** `CryptoAuth.kt`, `WireProtocol.kt`, `P2PServerHost.kt`, `P2PClientSession.kt`.
- **Security/Privacy Impact:** High positive impact — binds session key derivation (`HKDF` or `SHA-256`) to shared secret proof/peer identity and encrypts `AUTH_RESULT`.
- **Complexity:** Medium | **Priority:** **P0**
- **Acceptance Criteria:** `deriveSessionCryptoBox` binds ECDH transcript + shared auth proof (or TOFU pinned host key fingerprint); `AUTH_RESULT` is encrypted under the derived `SessionCryptoBox`.
- **Suggested Tests:** Unit tests verifying MITM public-key substitution fails `AUTH_RESULT` decryption / handshake.

### [P0] Background Incoming Session Notification (Heads-Up Host Consent)
- **User Value:** Ensures host owners can see and accept/decline PIN connection requests even while using other apps instead of timing out silently after 45s.
- **Dependencies:** `RemoteHostService.kt`, `P2PServerHost.kt`, `NotificationManager`.
- **Security/Privacy Impact:** High positive — reinforces explicit consent and prevents surprise prompts.
- **Complexity:** Medium | **Priority:** **P0**
- **Acceptance Criteria:** High-priority notification with `Accept (View-Only)`, `Accept (Full Control)`, and `Decline` notification actions + tap-to-open `MainActivity` whenever `pendingIncoming != null`.
- **Suggested Tests:** Robolectric / Android instrumentation verifying notification actions invoke `resolveIncomingRequest`.

### [P0] Host Keystore Strict Encryption & Password Hardening
- **User Value:** Protects stored Tailscale API tokens, GitHub PATs, and Unattended Access credentials against offline extraction or weak passwords.
- **Dependencies:** `KeystoreSecretCipher.kt`, `CryptoAuth.kt`, `SecuritySettingsScreen.kt`.
- **Security/Privacy Impact:** High positive — eliminates plaintext token fallback and replaces 4,096x SHA-256 with PBKDF2/Argon2 + >=8-character unattended password rule.
- **Complexity:** Low–Medium | **Priority:** **P0**
- **Acceptance Criteria:** `KeystoreSecretCipher.encrypt` refuses plaintext fallback (returns explicit error/failure `Result`); `deriveUnattendedVerifier` uses >=100k PBKDF2-HMAC-SHA256 (or Argon2) with migration support; password minimum >=8 characters.
- **Suggested Tests:** Unit test asserting encryption failure does not emit plaintext string; password policy unit test.

### [P1] Live Mid-Session Permission Revocation & Pause Toggle
- **User Value:** Lets the host pause input or downgrade a session from Full Control to View-Only (or disable clipboard) instantly without dropping the screen share.
- **Dependencies:** `WireProtocol.kt` (new `PERMISSION_UPDATE` packet), `P2PServerHost.kt`, `P2PClientSession.kt`, `DeskHomeScreen.kt`.
- **Security/Privacy Impact:** High positive — enforces least-privilege control during active sessions.
- **Complexity:** Medium | **Priority:** **P1**
- **Acceptance Criteria:** Host toggles reflect immediately on `P2PServerHost` enforcement and controller telemetry pill (`Control` -> `View-Only`).
- **Suggested Tests:** Unit test verifying `INPUT_EVENT` is dropped immediately after `allowTouch` toggled false.

### [P1] Bidirectional Clipboard Sync (Host -> Controller)
- **User Value:** Lets users copy text on the host Android phone and paste it seamlessly on the controller device when Clipboard Sync is enabled.
- **Dependencies:** `RemoteHostService.kt` / `ClipboardManager.OnPrimaryClipChangedListener`, `P2PServerHost.kt`.
- **Security/Privacy Impact:** Medium — must strictly check `hostStatus.value.allowClipboard`, debounce loops (`!fromRemote`), and respect Android 10+ background clipboard access rules (works via active accessibility/foreground window or explicit "Push Host Clipboard" notification action).
- **Complexity:** Medium | **Priority:** **P1**
- **Acceptance Criteria:** User-triggered host clipboard push or foreground listener sends `CLIPBOARD_SYNC` to controller only when `allowClipboard == true`.
- **Suggested Tests:** Loop-prevention unit test verifying received remote clipboard is not echoed back to sender.

### [P1] Adaptive H.264 Congestion Recovery & Dynamic Bitrate Scaling
- **User Value:** Eliminates 2-second smeared video artifacts after network micro-stalls on cellular/Wi‑Fi tailnet links.
- **Dependencies:** `P2PServerHost.kt`, `RemoteHostService.kt`, `P2PClientSession.kt`.
- **Security/Privacy Impact:** Low (availability/DoS resilience improvement).
- **Complexity:** Medium | **Priority:** **P1**
- **Acceptance Criteria:** On `pendingH264Queue` overflow, flush pending P-frames, call `PARAMETER_KEY_REQUEST_SYNC_FRAME`, and adjust encoder bitrate via `PARAMETER_KEY_VIDEO_BITRATE` without tearing down `VirtualDisplay`.
- **Suggested Tests:** Simulated queue backpressure unit test confirming P-frame flush + IDR sync request trigger.

### [P2] Network Reachability & Port Diagnostics Tool
- **User Value:** Helps users quickly diagnose why two Tailscale devices cannot connect (Tailscale offline, wrong port, firewall enabled, or timeout).
- **Dependencies:** `TailscaleInterfaceScanner.kt`, `TailnetScreen.kt` / `DeskHomeScreen.kt`.
- **Security/Privacy Impact:** Low (restrict probes to explicit user-entered target).
- **Complexity:** Low | **Priority:** **P2**
- **Acceptance Criteria:** "Test Reachability" runs non-blocking TCP handshake probe + reports exact status (`Tailscale Ready`, `TCP Open`, `Connection Refused`, `Timeout`).
- **Suggested Tests:** Unit test against loopback `ServerSocket` & closed port.

### [P2] Safe Opt-In File Transfer (SAF DocumentUri Streaming)
- **User Value:** Enables sending APKs, photos, or documents across Tailscale sessions without third-party apps.
- **Dependencies:** `WireProtocol.kt` (chunked `FILE_OFFER` / `FILE_CHUNK` / `FILE_ACK`), Android Storage Access Framework (`PickVisualMedia` / `OpenDocument` / `CreateDocument`), explicit host accept prompt.
- **Security/Privacy Impact:** High — requires explicit host approval per transfer, size caps, SHA-256 verification, and canonicalized safe destination filename (`Downloads/MeshDesk/`) preventing path traversal.
- **Complexity:** High | **Priority:** **P2**
- **Acceptance Criteria:** Files require recipient confirmation, stream in chunked encrypted packets without OOM, and reject traversal filenames (`../`).
- **Suggested Tests:** Unit tests for path-traversal sanitization and chunk reassembly checksums.

### [P2] Local Viewport Pinch-Zoom & True Immersive Full-Screen Mode
- **User Value:** Lets users inspect tiny UI elements on a remote phone/tablet without sending unintended pinch gestures or losing screen edge space to system bars.
- **Dependencies:** `RemoteViewportScreen.kt`, `WindowInsetsControllerCompat`.
- **Security/Privacy Impact:** None.
- **Complexity:** Medium | **Priority:** **P2**
- **Acceptance Criteria:** Toggle between "Remote Pinch" and "Local Pan/Zoom"; full-screen toggle hides status/navigation bars cleanly.
- **Suggested Tests:** Compose UI test verifying toggle switches gesture dispatch vs local matrix transform.

### [P3] Remote Audio Streaming (`AudioPlaybackCapture`) & Session Chat
- **User Value:** Streams host media audio and provides side-channel troubleshooting text chat during remote support.
- **Dependencies:** `RECORD_AUDIO` runtime permission + `AudioPlaybackCaptureConfiguration` (API 29+), Opus/AAC codec, `WireProtocol` text chat packet.
- **Security/Privacy Impact:** High — requires explicit `RECORD_AUDIO` runtime consent and host-controlled mute toggle.
- **Complexity:** High | **Priority:** **P3**
- **Acceptance Criteria:** Audio muted by default unless host approves; zero microphone capture (playback-only capture).
- **Suggested Tests:** Permission denial graceful degradation test; audio packet framing test.

### [P3] Multi-Display Selection (External / Desktop Mode Monitors)
- **User Value:** Allows selecting a secondary external monitor on Android 13–17 tablets/foldables/DeX instead of only `DEFAULT_DISPLAY`.
- **Dependencies:** `DisplayManager`, `MainActivity.kt` (remove `createConfigForDefaultDisplay()` restriction when >1 display exists), `RemoteHostService.kt`.
- **Security/Privacy Impact:** Low.
- **Complexity:** Medium | **Priority:** **P3**
- **Acceptance Criteria:** Host can pick display ID before or during screen share.
- **Suggested Tests:** Unit test for display list filtering.
