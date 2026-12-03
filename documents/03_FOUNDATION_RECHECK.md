# 03 — Foundation Recheck (Phase 2 Audit)

**Last Audited:** 2026-12-03

This document audits each foundational layer of MeshDesk as it actually exists in the repository, separating verified behavior from unverified or broken code paths.

---

## A. Application Foundation

| Check | Status | Evidence | Issues / Risks | Recommended Action |
|---|---|---|---|---|
| **App launches reliably** | **Implemented but not verified** | `MainActivity.kt:118-136` uses `MeshDeskViewModel.provideFactory(application)`. Compiles cleanly; not launched on an emulator/device here. | `MeshDeskContainer.get(context)` triggers lazy Room/DataStore creation; `cachedSettingsRef` starts with default `MeshDeskSettings()` until DataStore emits asynchronously (`MeshDeskContainer.kt:67-78`). | Preload/await initial settings before starting `RemoteHostService` (`FOUND-001`). |
| **Startup & shutdown handling** | **Partially implemented** | `RemoteHostService` guards teardown with `AtomicBoolean` `isStopping` (`RemoteHostService.kt:55, 506-533`) and unregisters `DisplayListener`, `MediaProjection`, `WakeLock`, and `HandlerThread`. | `P2PClientSession` allocates its own `CoroutineScope(SupervisorJob() + Dispatchers.IO)` (`P2PClientSession.kt:100`) and `H264SurfaceDecoder` without an explicit `release()` hook tied to application termination; `MeshDeskContainer` has no lifecycle teardown. | Add `close()`/`shutdown()` lifecycle cleanup and unit test startup/teardown sequencing. |
| **Module organization & separation** | **Implemented and compiled** | Clean package split: `data/`, `host/`, `network/`, `security/`, `ui/` (`components/`, `screens/`, `theme/`). | `DeskHomeScreen.kt` (1,207 lines) and `RemoteViewportScreen.kt` (964 lines) exceed maintainable file size targets (~500 lines). Unused `navigation-compose` dependency sits in `app/build.gradle.kts:105`. | Split `DeskHomeScreen.kt` and `RemoteViewportScreen.kt` into focused sub-composables; remove unused dependencies/plugins (`FOUND-003`). |
| **Configuration centralization & validation** | **Partially implemented** | Ports coerced `1024..65535` in `SettingsPreferencesStore.kt:73` and `MeshDeskViewModel.kt:178,364`. `WireProtocol.DEFAULT_PORT = 7070`. | Changing the host port in UI updates DataStore, **but does not restart an active `P2PServerHost` listener** (`MeshDeskViewModel.kt:360-366`). `minSdk = 24` conflicts with `java.time.Instant` (API 26) in `TailscaleApiClient.kt:105-106`. | Raise `minSdk` to 26+ (or 33 for Android 13–17) or replace `java.time.Instant`; restart active host server on port/firewall changes (`BUG-001`, `BUG-002`). |
| **Error handling without crashes/leaks** | **Partially implemented** | Network & codec calls wrapped in `runCatching`; socket errors map to user messages (`ClientConnectionState.Error`, `_uiMessages`). | Many `catch (_: Throwable)` blocks swallow diagnostics silently (`RemoteHostService.kt:337, 439`, `P2PClientSession.kt:699`) making on-device debugging hard; conversely `err.localizedMessage` is surfaced directly in UI without sanitization. | Add structured redacted logging (`Timber` or sanitized ring buffer) without leaking tokens/IPs (`QA-003`). |
| **Background threads & GUI responsiveness** | **Partially implemented** | `TailscaleInterfaceScanner.observeNetworkChanges` runs on `Dispatchers.IO`; `RemoteHostService` uses `HandlerThread("MeshDeskCapture")`. | **Bug:** `RemoteHostService.startProjectionAndServer` calls `TailscaleInterfaceScanner.scan(applicationContext)` synchronously on the **Main thread** inside `onStartCommand` (`RemoteHostService.kt:174`). Also `H264SurfaceDecoder.decodeNal()` executes synchronously inside `readerJob` socket loop (`P2PClientSession.kt:329`). | Move initial NIC scan in `RemoteHostService` onto `Dispatchers.IO` (`BUG-003`), and consider decoupling `MediaCodec` decode onto a dedicated thread/handler (`NET-002`). |

---

## B. GUI and User Experience

- **Screens Audited:**
  - `MainActivity.kt` (Modal drawer + `NavigationBar` <600dp / `NavigationRail` >=600dp across 4 tabs: `Desk`, `Tailnet`, `Activity`, `Security`).
  - `DeskHomeScreen.kt` (`AnyDeskYourAddressCard`, `AnyDeskRemoteAddressBar`, 2/3-col `LazyVerticalGrid` with `Recent` / `Favorites` / `Discovered` tabs, `AddPeerDialog`, Port modal).
  - `TailnetScreen.kt` (Tailnet org + API token fields, `TailscaleFilter` chips, device list with bookmark/connect actions).
  - `ActivityAndSecurityScreens.kt` (`ActivityLogsScreen`, `SecuritySettingsScreen` with Unattended, Firewall, Port, Quality presets, GitHub Gist Sync).
  - `RemoteViewportScreen.kt` (Video surface/canvas, Top telemetry pill, Trackpad scroll strip, Reconnecting overlay, Draggable red Pie FAB, Text injector dialog, Disconnect confirm dialog).
- **Verified GUI Findings:**
  1. **No dead-end buttons found**, EXCEPT `GLOBAL_QUICK_SETTINGS` (`WireProtocol.kt:71`, `RemoteInputAccessibilityService.kt:72`) has no UI trigger, and `laserPointerNorm` (`MeshDeskViewModel.kt:66`) has no visible overlay on host UI (`BUG-006`, `BUG-007`).
  2. **Navigation & Back Handling:** `RemoteViewportScreen` implements `BackHandler` with disconnect confirmation (`RemoteViewportScreen.kt:153-160`). Main tabs rely on `rememberSaveable` enum state without explicit backstack history between tabs.
  3. **Status & Permission Visibility:** Good overall — top bar shows `HOST LIVE` / `MESH READY` / `LOCAL`; incoming PIN prompt forces explicit switches for `Remote Touch Control` (locked off if Accessibility disabled) and `Clipboard Sync` (`DeskComponents.kt:215-244`); viewport pill shows `Control`/`View-Only`/`Reconnecting`, `E2E`, codec (`H.264`/`JPEG`), RTT, FPS, kbps (`RemoteViewportScreen.kt:555-589`).
  4. **Confusing Flows / UX Risks:**
     - **Background Incoming Request Blind Spot:** `IncomingApprovalDialog` only renders inside `MainActivity` Compose hierarchy (`MainActivity.kt:240-251`). If the host user minimizes MeshDesk while sharing and another device connects via PIN, **no heads-up high-priority notification or full-screen action prompt appears**, causing the 45-second handshake to silently time out (`GUI-001`).
     - **Custom Alias Overwrite:** `PeerRepository.saveOrUpdatePeer` (`MeshDeskDatabase.kt:99`) overwrites a user's saved nickname with `state.hostName` upon every successful connection (`MeshDeskViewModel.kt:138`).
     - **Trackpad Mode Accessible in View-Only:** Controller can toggle into `TRACKPAD` mode even when `allowTouch == false`, though only `LASER_POINTER` taps work.
     - **Landscape Layout Collision:** Right-edge Trackpad `SCROLL` strip (`RemoteViewportScreen.kt:677`) and draggable Pie FAB (`RemoteViewportScreen.kt:728`) can visually overlap on compact landscape screens.
     - **First-Run Onboarding:** Missing guided setup checklist for Tailscale VPN + Notification + Accessibility + Screen Capture (`GUI-003`).
     - **Accessibility & Touch Targets:** Primary FAB/buttons meet >=48dp (`minimumInteractiveComponentSize()` used broadly); `Icons.Rounded.ScreenShare` at `DeskHomeScreen.kt:461` is deprecated (use `Icons.AutoMirrored.Rounded.ScreenShare`).

---

## C. Networking and Connection Foundation

| Aspect | Status | Evidence & Audit Notes |
|---|---|---|
| **Connection Model & Protocol** | **Implemented (wire codec unit-tested; sockets not live-tested)** | Custom TCP binary protocol (`WireProtocol.kt`): `4-byte length + 1-byte PacketType + payload`. Direct P2P TCP sockets over Tailscale WireGuard tunnel (`100.64.0.0/10`) or LAN/loopback when Tailscale-Only is disabled. |
| **Relayed vs. Direct** | **Relies on Tailscale OS App** | MeshDesk has **no custom relay server**. When both peers run Tailscale (`com.tailscale.ipn`), Tailscale handles NAT traversal (direct WireGuard UDP or DERP relay transparently underneath `tun0`). Outside Tailscale, direct TCP only works on same LAN/port-forwarded IP. |
| **Handshake, Timeouts & Framing** | **Implemented but not verified** | Socket connect timeout `6s` (initial) / `5s` (reconnect); challenge read `15s` (client), response read `30s` (host), user approval timeout `45s` (`client.soTimeout = 50s`), active stream read timeout `15s`, heartbeat every `2s`. Max packet capped at `8 MiB` (`WireProtocol.kt:137`). |
| **Rate Limits & Malformed Input** | **Partially implemented** | IP-keyed 5-failure -> 60s lockout (`P2PServerHost.kt:450-463`). **Gaps:** Counter resets to 0 after lockout; no global rate cap across rotating IPs; `readUTF` on strings and `BitmapFactory.decodeByteArray` / `MediaCodec` dimensions lack strict upper-bound sanity validation (`WireProtocol.kt:291-354`). |
| **Reconnect & Network Changes** | **Partially implemented** | Controller auto-reconnects up to 5 times (`1s, 2s, 4s, 6s, 8s`) using HMAC `RECONNECT_TOKEN` (`P2PClientSession.kt:431-583`), **but** Host `ServerSocket` does NOT detect/rebind if Tailscale `tun0` drops/recovers mid-host (`RemoteHostService.kt:237-238`, `NET-001`). |
| **Concurrent Sessions** | **Not implemented (single-client by design)** | `P2PServerHost.kt:362` explicitly calls `disconnectActiveClient("Superseded by new session")`; single `activeClientSocket` supported. |

---

## D. Remote Desktop Pipeline (Stage-by-Stage Audit)

| Stage | Current Implementation | Verification Status | Identified Bottlenecks / Missing Pieces | Suggested Test Method |
|---|---|---|---|---|
| **1. Host Screen Capture** | `MediaProjection` + `VirtualDisplay` (`RemoteHostService.kt:259-456`), Android 14+ `createConfigForDefaultDisplay()` (`MainActivity.kt:195`), `DisplayListener` + `MediaProjection.Callback.onCapturedContentResize`. | **Implemented but not verified** | No multi-display picker; `onDisplayChanged` / resize calls `rebuildVirtualDisplay()` which tears down and recreates codec cleanly, though transient black frame possible until next IDR. | Instrumented / manual rotation & multi-display test on Android 14–16 devices. |
| **2. Frame / Delta Detection** | H.264 encoder handles temporal inter-frame deltas automatically on Surface input. JPEG fallback uses fixed FPS interval throttle (`1000L / targetFps`), encoding full frames without dirty-rect diffing. | **Implemented but not verified** | JPEG fallback re-encodes static screens repeatedly at full frame rate (`RemoteHostService.kt:401-438`). | Measure static-screen vs motion bandwidth in both H.264 and JPEG modes. |
| **3. Encoding** | Primary: Hardware `MediaCodec` (`video/avc`, `COLOR_FormatSurface`, 16-aligned dims, `KEY_PREPEND_HEADER_TO_SYNC_FRAMES=1`, `KEY_LOW_LATENCY=1` on API 30+, 2s I-frame interval). Fallback: `RGBA_8888` `ImageReader` -> `Bitmap.compress(JPEG)`. | **Implemented but not verified** | Preset changes rebuild entire codec & `VirtualDisplay` instead of dynamic `PARAMETER_KEY_VIDEO_BITRATE` adjustment. Some chipsets ignore `KEY_PREPEND_HEADER_TO_SYNC_FRAMES`; fallback triggers only on `createEncoderByType`/`onError`. | Cross-vendor SoC smoke test (Tensor, Snapdragon, MediaTek, Exynos, Emulator). |
| **4. Network Transport** | `P2PServerHost.sendH264NalAsync` queues NALs (`MAX_H264_QUEUE_DEPTH = 8`) and wraps in `AES-256-GCM` `WireProtocol` over TCP (`tcpNoDelay = true`). JPEG keeps 1-frame conflating `AtomicReference`. | **Implemented but not verified** | **Bug (`P2PServerHost.kt:507-513`):** Drops oldest non-essential P-frame under backpressure *without* flushing dependent tail frames or requesting a new IDR (`PARAMETER_KEY_REQUEST_SYNC_FRAME`), causing up to 2s video corruption under packet loss/stalls. | Simulate throttled TCP link (`tc netem`) and inspect visual recovery after queue pressure. |
| **5. Client Decoding** | Primary: `MediaCodec.createDecoderByType("video/avc")` rendering directly to `Surface` (`P2PClientSession.kt:610-733`). Fallback: `BitmapFactory.decodeByteArray`. | **Implemented but not verified** | **Bugs:** No `inBuf.remaining() >= nalBytes.size` guard (`line 682`); runs synchronously inside TCP `readerJob` blocking heartbeats if codec stalls; `BUFFER_FLAG_CODEC_CONFIG` can be submitted both via `csd-0` and as an input buffer. | Feed oversized IDR frame + stalled Surface resize under unit/device tests. |
| **6. Rendering & Display Scaling** | `TextureView` inside `AndroidView` scaled preserving aspect ratio via `BoxWithConstraints` (`RemoteViewportScreen.kt:252-331`). JPEG drawn on Compose `Canvas`. | **Implemented but not verified** | Aspect-ratio fit only (`min(w, h)`); no local pinch-to-magnify viewport zoom (pinch sends gesture to host instead) and no full-screen immersive `WindowInsetsController` hiding system bars completely (status/nav padding remains). | Test portrait-to-landscape aspect switches & edge tap accuracy on tablet vs phone. |
| **7. Viewer -> Host Input** | `TAP`, `LONG_PRESS`, `DOUBLE_TAP`, `SWIPE`, 2-finger `PINCH`/`SCROLL`, Trackpad strip, `GLOBAL_BACK`/`HOME`/`RECENTS`/`NOTIFICATIONS`/`LOCK_SCREEN`, `KEY_TEXT`/`BACKSPACE`/`ENTER`. | **Implemented but not verified** | `GLOBAL_QUICK_SETTINGS` missing UI trigger; `LASER_POINTER` not rendered on host; `KEY_TEXT` uses `ACTION_SET_TEXT` append (broken in terminals/WebViews/custom inputs); 65KB `writeUTF` crash risk on huge paste. | Device matrix test across Gboard, Chrome, Termux, Android Settings, lock screen. |
| **8. Clipboard & File Transfer** | **Clipboard:** Partially implemented (Controller -> Host works; Host -> Controller listener exists in client, never sent by host). **File Transfer:** **Not implemented.** | **Partial / Not implemented** | No bidirectional clipboard watcher on host; zero file picker/transfer chunking protocol or safe destination validation. | Two-device clipboard test; file-transfer QA suite once implemented. |

---

## E. Security Foundation Summary

*(Full threat model in [`07_SECURITY_AND_PRIVACY_REVIEW.md`](./07_SECURITY_AND_PRIVACY_REVIEW.md).)*

- **Strong points:** Tailscale-Only default firewall (`100.64.0.0/10`), explicit host consent dialog with per-permission toggles (`PIN` mode), persistent host notification, `allowBackup="false"`, zero hardcoded keys, encrypted DataStore token storage (normal path), replay counter + AES-256-GCM framing once session starts.
- **Critical Gaps:**
  1. **Unauthenticated ECDH handshake** (`CryptoAuth.kt:97-101`): Ephemeral ECDH keys are not bound to the PIN/Unattended secret or a verified host identity key; `AUTH_RESULT` (including `reconnectTokenHex`) is sent **before** stream encryption enables (`P2PServerHost.kt:368-382`).
  2. **Silent plaintext fallback in `KeystoreSecretCipher`** (`KeystoreSecretCipher.kt:38,47`): Failures write Tailscale API tokens & GitHub PATs unencrypted to DataStore.
  3. **Weak Unattended KDF & 4-char minimum** (`CryptoAuth.kt:51-59`, `SecuritySettingsScreen.kt:275`): 4,096 rounds of raw SHA-256 instead of Argon2id/PBKDF2; 4-char passwords accepted.
  4. **Static Session PIN:** Never auto-rotates after connection failures or completed sessions (`MeshDeskContainer.kt:58`).
  5. **Lack of Mid-Session Permission Revocation:** Host cannot revoke Touch or Clipboard mid-session without dropping connection.

---

## F. Quality and Maintainability

| Area | Status | Evidence |
|---|---|---|
| **Build Reproducibility** | **Mostly Reproducible** | `libs.versions.toml` pins versions; Debug APK compiles cleanly. Unused `google-services` plugin warns on missing `google-services.json`. |
| **Static Analysis & Lint** | **Failing** | `lint_applet` fails with 4 `NewApi` errors (`TailscaleApiClient.kt:105-106`) + 54 warnings. No `ktlint` or `detekt` configured. |
| **Automated Test Coverage** | **Low** | 6 unit test methods in `MeshDeskProtocolAndAuthTest.kt` + 1 trivial test (`ExampleUnitTest.kt`). `ExampleRobolectricTest.kt` fails offline. **Zero tests** for `P2PServerHost`, `P2PClientSession`, `MeshDeskDatabase`, `SettingsPreferencesStore`, `KeystoreSecretCipher`, `MeshDeskViewModel`, or Compose UI. |
| **CI/CD & Release Setup** | **Not implemented** | No GitHub Actions / CI workflow, no `proguard-rules.pro` rules for Moshi/Retrofit/Room release shrinking (`isMinifyEnabled = false` in `app/build.gradle.kts:46`), no release signing or updater pipeline. |
| **Logging & Diagnostics** | **Minimal / Ad-hoc** | No structured logging facade; errors silently caught in multiple background paths; no user-exportable redacted diagnostics bundle. |
