# 04 — Architecture and Design Review

**Last Audited:** 2026-12-03

> **Strict Separation Rule:** Every diagram and section below distinguishes **[CURRENT]** (present in repository source code today) from **[PROPOSED]** (recommended additions or architectural fixes not yet implemented).

---

## 1. High-Level Component Architecture

```mermaid
flowchart TB
    subgraph UI["UI Layer (Jetpack Compose)"]
        MA["MainActivity.kt [CURRENT]"]
        DH["DeskHomeScreen.kt [CURRENT]"]
        TN["TailnetScreen.kt [CURRENT]"]
        AS["ActivityAndSecurityScreens.kt [CURRENT]"]
        RV["RemoteViewportScreen.kt [CURRENT]"]
        VM["MeshDeskViewModel.kt [CURRENT]"]
        BG["Background Consent Notification [PROPOSED]"]
    end

    subgraph DI["Application Container & Persistence"]
        MC["MeshDeskContainer.kt [CURRENT]"]
        DB["MeshDeskDatabase / Room [CURRENT]"]
        DS["SettingsPreferencesStore / DataStore [CURRENT]"]
        KS["KeystoreSecretCipher / AndroidKeyStore [CURRENT]"]
    end

    subgraph HOST["Host Subsystem"]
        RHS["RemoteHostService (FGS mediaProjection) [CURRENT]"]
        RIA["RemoteInputAccessibilityService [CURRENT]"]
        PSH["P2PServerHost (TCP Server) [CURRENT]"]
        BGS["Host Clipboard / Laser Overlay [PROPOSED]"]
    end

    subgraph CLIENT["Controller Subsystem"]
        PCS["P2PClientSession (TCP Client + H264Decoder) [CURRENT]"]
    end

    subgraph EXT["External Services & OS Mesh"]
        TSAPP["Tailscale Android App (com.tailscale.ipn / tun0) [CURRENT]"]
        TSAPI["Tailscale API v2 (api.tailscale.com) [CURRENT]"]
        GH["GitHub Gist API (api.github.com) [CURRENT]"]
    end

    MA --> VM
    DH --> VM
    TN --> VM
    AS --> VM
    RV --> VM
    VM --> MC
    MC --> DB
    MC --> DS
    DS --> KS
    MC --> PSH
    MC --> PCS
    MA -- startForegroundService --> RHS
    RHS -- sendH264NalAsync / sendFrameAsync --> PSH
    PSH -- onRemoteInput --> MC
    MC -- executeRemoteEvent --> RIA
    PSH -. "TCP over tun0 (100.64.0.0/10)" .-> TSAPP
    PCS -. "TCP over tun0 (100.64.0.0/10)" .-> TSAPP
    VM --> TSAPI
    VM --> GH
    RHS -. "proposed" .-> BG
    PSH -. "proposed" .-> BGS
```

---

## 2. Component Responsibilities

| Component | Current Responsibilities (`file`) | Proposed Additions / Fixes |
|---|---|---|
| `MainActivity` | Hosts Compose root, Drawer + Adaptive Bar/Rail, `MediaProjection` & `POST_NOTIFICATIONS` launchers, renders dialogs & `RemoteViewportScreen`. | Extract navigation into Compose Navigation routes or add proper tab backstack; trigger foreground bring-to-front notification for incoming PIN prompts. |
| `MeshDeskViewModel` | Exposes `StateFlow`s for UI, validates 9-digit Invite Codes & IP targets, logs controller manual disconnects, saves connected peers. | Log all controller session outcomes (including host-kicked/failed); preserve custom peer aliases; trigger host restart/notice on port change. |
| `MeshDeskContainer` | Process singleton creating Room DB, DataStore, Retrofit/OkHttp clients, `P2PServerHost`, `P2PClientSession`, `sessionPin`, and `deviceName`. | Synchronously hydrate initial DataStore settings before `RemoteHostService` reads `authSnapshotProvider`. |
| `RemoteHostService` | Acquires `PARTIAL_WAKE_LOCK`, creates `HandlerThread`, creates `VirtualDisplay` feeding `MediaCodec` H.264 encoder (or `ImageReader` JPEG fallback), starts `P2PServerHost`. | Move `TailscaleInterfaceScanner.scan()` off Main thread; add `NetworkCallback` listener rebind on Tailscale IP change; emit host laser overlay & clipboard pushes. |
| `P2PServerHost` | Accepts TCP sockets, enforces Tailscale CGNAT firewall & IP failure lockout, runs ECDH/HMAC auth, manages single active client & outbound media queue. | Authenticate ECDH keys using PAKE/key-bound MAC; encrypt `AUTH_RESULT`; flush P-frames + request IDR on congestion; support live permission updates. |
| `P2PClientSession` | Connects TCP socket, verifies `AUTH_CHALLENGE`, derives `SessionCryptoBox`, decodes H.264 to `TextureView` `Surface` or JPEG `Bitmap`, auto-reconnects (5x) on unexpected drops. | Check `MediaCodec` input buffer capacity (`inBuf.remaining()`); move `decodeNal()` off `readerJob` onto dedicated decode thread; verify pinned/authenticated host identity. |
| `RemoteInputAccessibilityService` | Executes `dispatchGesture` (`TAP`, `LONG_PRESS`, `DOUBLE_TAP`, `SWIPE`, `SCROLL`, `PINCH`), `ACTION_SET_TEXT` (`KEY_TEXT`, `KEY_BACKSPACE`, `KEY_ENTER`), and `performGlobalAction`. | Add Quick Settings UI trigger; add IME/clipboard paste fallback for custom Views/WebViews where `ACTION_SET_TEXT` fails. |

---

## 3. Application Startup & Shutdown Flow

1. **App Startup (`MainActivity.kt:118-136`):**
   - `MainActivity.onCreate()` -> `enableEdgeToEdge()` -> `MeshDeskAppRoot()` -> `MeshDeskViewModel.provideFactory()` -> `MeshDeskContainer.get(application)`.
   - `MeshDeskContainer` initializes `deskId` (from `ANDROID_ID` SHA-256), random 6-digit `sessionPin`, `P2PServerHost`, `P2PClientSession`, and launches background `settingsStore.settingsFlow.collect`.
   - `MeshDeskViewModel` begins `ConnectivityManager` callback observation (`TailscaleInterfaceScanner.observeNetworkChanges`).
2. **Host Session Startup (`MainActivity.kt:208-224` -> `RemoteHostService.kt:130-257`):**
   - Pre-flight check: if `tailscaleOnlyMode && !isTailscaleReady`, shows `Tailscale VPN Required` dialog.
   - Requests `POST_NOTIFICATIONS` (API 33+), then requests `MediaProjection` via `createScreenCaptureIntent(createConfigForDefaultDisplay())` (API 34+).
   - Starts `RemoteHostService` foreground (`FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`), acquires `PARTIAL_WAKE_LOCK`, creates `HandlerThread`, initializes H.264 encoder + `VirtualDisplay`, and binds `P2PServerHost` to `tailscaleIp:listenPort` (or `0.0.0.0:listenPort`).
3. **Host Shutdown (`RemoteHostService.kt:506-533`):**
   - Triggered by notification Stop button (`ACTION_STOP`), UI Stop Sharing button, `MediaProjection.Callback.onStop()`, or `onDestroy()`.
   - Idempotent `AtomicBoolean` `isStopping` -> stops `P2PServerHost` (clearing `reconnectGrant` and sending `SESSION_CLOSE`) -> releases `VirtualDisplay`, `MediaCodec`, `Surface`, `ImageReader`, `MediaProjection`, `WakeLock`, bitmaps, and `HandlerThread` -> removes foreground notification -> `stopSelf()`.
4. **Controller Shutdown (`P2PClientSession.kt:611-646`):**
   - Triggered by user disconnect or fatal close -> sets `isUserDisconnecting = true`, clears `resumeContext`, cancels reconnect/reader/writer/heartbeat jobs, sends `SESSION_CLOSE`, closes socket, and resets `H264SurfaceDecoder`.

---

## 4. Connection, Authentication & Auto-Reconnect Sequence

```mermaid
sequenceDiagram
    autonumber
    participant C as Controller (P2PClientSession)
    participant H as Host (P2PServerHost)
    participant UI as Host UI (IncomingApprovalDialog)

    C->>H: TCP Connect (Tailscale 100.x.y.z:port)
    Note over H: Check tailscaleOnlyMode (100.64.0.0/10) & IP failure lockout
    H-->>C: AUTH_CHALLENGE (hostName, hostDeskId, nonceHex, unattendedAvailable, salt, hostEcdhPub)
    C->>H: AUTH_RESPONSE (mode=PIN|UNATTENDED, HMAC(secret, nonceHex), clientName, clientDeskId, clientEcdhPub)
    Note over H: Verify HMAC proof (constant-time)
    alt AuthMode == PIN
        H->>UI: Emit PendingIncomingRequest (45s timeout)
        UI-->>H: Accept(allowTouch, allowClipboard) / Decline
    else AuthMode == UNATTENDED
        H->>H: Apply default unattended permissions
    end
    H-->>C: AUTH_RESULT (accepted, allowTouch, allowClipboard, WxH, reconnectTokenHex) [CURRENT: plaintext]
    Note over C,H: Derive AES-256-GCM SessionCryptoBox (ECDH + nonceHex)
    Note over H: onPeerAuthorizedListener -> send cached SPS/PPS + request IDR keyframe
    loop Encrypted Stream (AES-256-GCM + 64-bit monotonic seq)
        H-->>C: VIDEO_H264_NAL (or VIDEO_FRAME JPEG)
        C->>H: INPUT_EVENT / CLIPBOARD_SYNC / QUALITY_CONFIG / HEARTBEAT_PING
        H-->>C: HEARTBEAT_PONG
    end
    Note over C,H: Unexpected socket drop (e.g. Wi-Fi -> 5G roam)
    C->>H: Reconnect TCP (backoff 1s..8s, up to 5 attempts)
    H-->>C: AUTH_CHALLENGE (new nonceHex)
    C->>H: AUTH_RESPONSE (mode=RECONNECT_TOKEN, HMAC(reconnectTokenHex, nonceHex), new clientEcdhPub)
    H-->>C: AUTH_RESULT (accepted, refreshed reconnectTokenHex)
```

---

## 5. Screen Streaming & Input Data Flows

```mermaid
flowchart LR
    subgraph HostPipeline["Host Capture & Encode [CURRENT]"]
        MP["MediaProjection"] --> VD["VirtualDisplay"]
        VD -->|"Primary (zero-copy Surface)"| H264E["MediaCodec H.264 Encoder"]
        VD -.->|"Fallback on codec error"| IR["ImageReader RGBA_8888 -> JPEG"]
        H264E --> Q["P2PServerHost bounded NAL queue (depth 8)"]
        IR --> Q1["AtomicReference conflated JPEG"]
        Q & Q1 --> ENC["SessionCryptoBox AES-256-GCM"]
    end

    ENC -->|"TCP WireProtocol"| DEC["SessionCryptoBox Decrypt + Seq Check"]

    subgraph ClientPipeline["Controller Decode & Render [CURRENT]"]
        DEC -->|"VIDEO_H264_NAL"| H264D["MediaCodec H.264 Decoder"]
        DEC -->|"VIDEO_FRAME"| BMP["BitmapFactory.decodeByteArray"]
        H264D --> TV["AndroidView TextureView Surface"]
        BMP --> CV["Compose Canvas"]
    end
```

```mermaid
flowchart LR
    subgraph ControllerInput["Controller Input [CURRENT]"]
        G1["1-Finger Tap / Double / Long / Drag"] --> MAP["Normalized [0..1] Coordinates"]
        G2["2-Finger Pinch / Parallel Scroll"] --> MAP
        TP["Trackpad Virtual Cursor + Scroll Strip"] --> MAP
        BTN["Pie FAB Actions (Back, Home, Recents, Text, Lock)"] --> EVT["RemoteInputEvent"]
        MAP --> EVT
    end
    EVT -->|"AES-GCM PacketType.INPUT_EVENT"| HCHK["P2PServerHost checks hostStatus.allowTouch [CURRENT]"]
    HCHK -->|"allowTouch == true"| RIA["RemoteInputAccessibilityService.executeRemoteEvent"]
    RIA -->|"dispatchGesture / ACTION_SET_TEXT / performGlobalAction"| OS["Android System Input"]
```

---

## 6. Trust Boundaries, Storage & External Dependencies

- **Trust Boundary 1 — Network Edge (`P2PServerHost.kt:171-202`):** Enforces Tailscale CGNAT IP (`100.64.0.0/10`) when `tailscaleOnlyMode == true`, plus per-IP rate lockout. Untrusted LAN traffic is reachable ONLY if user toggles `tailscaleOnlyMode` off.
- **Trust Boundary 2 — Authentication & Consent (`P2PServerHost.kt:238-382`):** Separates unauthenticated TCP peer from active host session via HMAC proof + interactive `IncomingApprovalDialog` (for `PIN`). **Weakness:** Ephemeral ECDH keys are not tied to PIN/identity proof (`07_SECURITY_AND_PRIVACY_REVIEW.md`).
- **Trust Boundary 3 — Host Capability Enforcement (`P2PServerHost.kt:397-406`):** Touch (`INPUT_EVENT`) and Clipboard (`CLIPBOARD_SYNC`) authorization are enforced server-side on `P2PServerHost` before invoking `RemoteInputAccessibilityService` or `ClipboardManager`, not just hidden in client UI.
- **Storage Boundaries:**
  - `meshdesk.db` (Room): `saved_peers` and `session_logs` (plaintext SQLite inside app-private storage; `allowBackup="false"`).
  - `meshdesk_prefs` (DataStore): settings, stretched unattended verifier + salt, and Keystore-wrapped Tailscale API token / GitHub PAT (**falls back to plaintext if Keystore fails — must fix**).
- **External Dependencies:** Tailscale control plane API (`api.tailscale.com` HTTPS, optional), GitHub Gist API (`api.github.com` HTTPS, optional), and local Tailscale VPN app (`com.tailscale.ipn`).
