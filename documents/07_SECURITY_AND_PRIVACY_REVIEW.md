# 07 — Security and Privacy Review

**Last Audited:** 2026-12-03  
**Security Posture Verdict:** **Not production-ready without P0 security fixes (`SEC-001`, `SEC-002`, `SEC-003`, `GUI-001`).**  
MeshDesk already implements several strong security instincts—encrypted AES-256-GCM framing (`SessionCryptoBox`), Tailscale CGNAT (`100.64.0.0/10`) IP enforcement, explicit interactive PIN approval dialogs, `android:allowBackup="false"`, and zero hardcoded API keys. However, critical cryptographic binding flaws in the handshake (`SEC-001`), silent plaintext credential fallback (`SEC-002`), weak password stretching/PIN rotation (`SEC-003`), and invisible background consent prompts (`GUI-001`) expose sessions and stored tokens if left unaddressed—especially if a user disables Tailscale-Only Firewall mode.

---

## 1. Trust Boundaries & Attack Surface

```mermaid
flowchart TB
    subgraph UntrustedNet["Network Transport (Tailscale WireGuard 100.64.0.0/10 OR Untrusted LAN if Firewall Off)"]
        Socket["TCP Socket Port 7070<br/>WireProtocol Binary Frames"]
    end

    subgraph ExternalAPIs["Optional Outbound HTTPS APIs"]
        TSApi["api.tailscale.com<br/>(Bearer API Token)"]
        GHApi["api.github.com<br/>(Bearer GitHub PAT)"]
    end

    subgraph ControllerDevice["Controller Device"]
        CtrlUI["Controller UI +<br/>RemoteViewportScreen"]
        CtrlNet["P2PClientSession<br/>(ECDH + SessionCryptoBox)"]
        CtrlStore["Encrypted DataStore<br/>(KeystoreSecretCipher)"]
        CtrlDB["Room DB<br/>(SavedPeers, SessionLogs)"]
    end

    subgraph HostDevice["Host Device (High-Privilege Surface)"]
        HostNet["P2PServerHost<br/>(IP Filter + Rate Limiter)"]
        HostSvc["RemoteHostService<br/>(MediaProjection Capture)"]
        AccSvc["RemoteInputAccessibilityService<br/>(Global Touch & Key Injection)"]
        HostStore["Encrypted DataStore<br/>(Unattended Salt+Hash, API Keys)"]
        HostConsent["Interactive PIN Dialog<br/>(Foreground MainActivity Only)"]
    end

    CtrlUI --> CtrlNet
    CtrlNet <-->|"Unauthenticated ECDH<br/>then AES-256-GCM"| Socket
    Socket <--> HostNet
    HostNet -->|"PIN Auth"| HostConsent
    HostNet -->|"Valid Auth + allowTouch"| AccSvc
    HostSvc -->|"H.264 / JPEG Frames"| HostNet
    CtrlUI --> CtrlStore
    CtrlUI --> CtrlDB
    CtrlUI -.->|"Optional"| TSApi
    CtrlUI -.->|"Optional"| GHApi
    HostNet --> HostStore
```

### Trust Boundary Inventory
1. **Network Boundary (`P2PServerHost` TCP Listener):** Accepts raw TCP connections on port `7070` (configurable). When `tailscaleOnlyMode = true` (default), non-CGNAT IPs (`!isTailscaleCgnatIp`) are rejected before socket reads (`P2PServerHost.kt:238-246`). When `tailscaleOnlyMode = false`, any LAN/routable IP can initiate the handshake.
2. **Cryptographic Session Boundary (`CryptoAuth` / `SessionCryptoBox`):** Negotiates an ephemeral ECDH P-256 keypair and switches to AES-256-GCM (`0xE0` `ENCRYPTED_ENVELOPE`) after `AUTH_RESULT` (`P2PServerHost.kt:368-393`).
3. **Host OS Privilege Boundary (`RemoteHostService` + `RemoteInputAccessibilityService`):** Grants remote screen pixels (`MediaProjection`), foreground control gestures/typing (`AccessibilityService`), and clipboard access.
4. **Device Storage Boundary (`KeystoreSecretCipher` + `DataStore` + `Room`):** Stores Tailscale API tokens, GitHub PATs, unattended password salt+verifier, saved peer IPs, and session logs.
5. **External API Boundary (`TailscaleApiClient`, `GitHubGistClient`):** Sends user-supplied Bearer tokens over HTTPS to `api.tailscale.com` and `api.github.com` (opt-in features only).

---

## 2. Cryptographic & Authentication Audit

| Component | Current Implementation | Evidence | Assessment |
|---|---|---|---|
| **Host Desk ID** | 9 digits derived from SHA-256 of `Settings.Secure.ANDROID_ID` | `CryptoAuth.kt:16-32` | **Medium (`SEC-004`):** Deterministic and stable across restarts, but `ANDROID_ID` is not a cryptographic key and can be spoofed by any peer sending an arbitrary `hostDeskId` string in `AUTH_CHALLENGE`. |
| **Invite Code Codec** | Encodes `100.x.y.z` (Tailscale CGNAT 22-bit host ID + `Luhn`-like weighted check digit) into 9 digits | `InviteCodeCodec.kt:12-60` | **Implemented & verified:** Convenient addressing scheme, but **not a secret**—anyone who guesses or knows the Tailscale IP can compute the Invite Code deterministically. Authentication must rely on PIN / Unattended password + Tailscale ACLs, never the Invite Code alone. |
| **Transport Cipher** | Ephemeral ECDH P-256 (`secp256r1`) -> SHA-256(`sharedSecret || "MeshDesk-AES256-GCM-v1"`) -> AES-256-GCM with 12-byte directional nonces (`prefix + seq`) and replay rejection | `CryptoAuth.kt:84-169` | **Critically Flawed Binding (`SEC-001`):** Cipher itself uses sound primitives (AES-GCM, monotonic sequence, separate C->H / H->C directional prefixes), **but ECDH public keys are unauthenticated** and session key derivation does not mix in the PIN/unattended secret or a host signing key. |
| **Post-Handshake Transition** | `AUTH_RESULT` (containing `reconnectTokenHex`, `allowTouch`, `allowClipboard`) is sent **plaintext**; encryption starts immediately afterward | `P2PServerHost.kt:368-393`, `P2PClientSession.kt:189-218` | **Critical (`SEC-001`):** A passive/active network observer or MITM sees `reconnectTokenHex` and session flags in cleartext before encrypted envelopes begin. |
| **Session PIN** | 6-digit numeric string (`100000..999999`), generated once at process startup in `MeshDeskContainer`, held in memory | `CryptoAuth.kt:34-36`, `MeshDeskContainer.kt:58` | **Weak Lifecycle (`SEC-003`):** Never auto-rotates after a completed session or failed brute-force burst unless the user taps refresh. |
| **Unattended Password Verifier** | 16-byte random salt + 4,096 rounds of `SHA-256(salt + passwordBytes)` stored in DataStore; min length 4 chars in UI | `CryptoAuth.kt:45-64`, `ActivityAndSecurityScreens.kt:275` | **High (`SEC-003`):** 4-character password is trivial to offline-crack; 4,096 raw SHA-256 iterations are far weaker than `PBKDF2WithHmacSHA256` (>=100,000 iterations) or Argon2id. |
| **Challenge-Response Proof** | Client sends `HMAC-SHA256(key = keyMaterial, msg = "${hostNonceHex}:${clientDeskId}:${hostDeskId}:${clientEcdhPublicKeyB64}")` | `CryptoAuth.kt:71-82`, `P2PClientSession.kt:184-187` | **Partially Sound, Incomplete Binding:** Binds `clientEcdhPublicKeyB64` to `keyMaterial`, but does **not** bind `hostEcdhPublicKeyB64`, and does not prevent MITM when attacker relays or replaces `AUTH_RESULT` before AES-GCM enables. |
| **Reconnect Token** | 16-byte random hex token valid for `RECONNECT_GRACE_MS = 120_000L` (2 min), matched by `clientDeskId` | `P2PServerHost.kt:103, 355-363` | **Adequate window, exposed by `SEC-001`:** Token entropy (128-bit) is strong and cleared after use or 120s, but leaked in plaintext `AUTH_RESULT` (`SEC-001`) and usable by anyone claiming the `clientDeskId` if intercepted. |
| **Rate Limiting & Lockout** | Per-IP counter in `ConcurrentHashMap`: 5 failures within failure tracking -> 60s block, then counter resets to `0` | `P2PServerHost.kt:450-463` | **High (`SEC-003`):** Fixed 60s lockout that resets to 0 allows 5 guesses/minute (~7,200 guesses/day against a 6-digit PIN or weak 4-char password) and does not protect against distributed multi-IP attempts when Firewall is disabled. |

---

## 3. Detailed Security Findings Register

### [SEC-001] Unauthenticated ECDH Handshake & Plaintext `AUTH_RESULT` (**Critical**)
- **Locations:** `CryptoAuth.kt:84-116`, `P2PServerHost.kt:289-393`, `P2PClientSession.kt:175-218`, `WireProtocol.kt:76-101`
- **Mechanism of Attack:**
  1. An attacker on-path (especially if `tailscaleOnlyMode = false` on public/shared Wi-Fi) intercepts TCP port `7070` between Controller and Host.
  2. Because `hostEcdhPublicKey` in `AUTH_CHALLENGE` is unsigned and `deriveSessionCryptoBox(ecdhSecret)` depends solely on the raw ECDH shared secret, the attacker substitutes their own ECDH keypair toward the Host/Controller or reads the plaintext `AUTH_RESULT` packet (`P2PServerHost.kt:382`) containing `reconnectTokenHex`.
  3. Even with Tailscale VPN enabled (which encrypts the outer WireGuard tunnel), an unauthenticated ECDH handshake fails defense-in-depth inside MeshDesk itself and leaves non-Tailscale LAN mode completely exposed to active MITM.
- **Required Fix:**
  - Include `hostEcdhPublicKey` inside the HMAC transcript, mix `keyMaterial` (or a HKDF output derived from `ecdhSecret || keyMaterial || hostNonce || clientNonce`) into `deriveSessionCryptoBox` (PSKs bind the session key to the shared PIN/unattended secret), **or** sign `AUTH_CHALLENGE` with a persistent Keystore ECDSA P-256 host key (`SEC-004`).
  - Activate `SessionCryptoBox` **before** transmitting `AUTH_RESULT` (or encrypt `reconnectTokenHex` inside an encrypted confirmation frame).

### [SEC-002] Silent Plaintext Credential Storage Fallback (**High**)
- **Locations:** `KeystoreSecretCipher.kt:36-64`, `SettingsPreferencesStore.kt:108-120`
- **Mechanism of Issue:**
  ```kotlin
  // KeystoreSecretCipher.kt:38, 47, 52
  if (plainText.isBlank()) return ""
  val key = getOrCreateSecretKey() ?: return plainText // fallback!
  ...
  catch (_: Exception) { plainText } // silent plaintext storage!
  ```
  If AndroidKeyStore throws (e.g., locked credential storage, StrongBox/TEE glitch, corrupted alias after OS restore), `encrypt()` silently returns the raw Tailscale API key or GitHub PAT, and `SettingsPreferencesStore` writes it unencrypted to `/data/data/com.aistudio.meshdesk.xqtrpk/files/datastore/meshdesk_prefs.preferences_pb`.
- **Required Fix:** Fail closed—return `Result<String>`, refuse to write unencrypted secrets, log non-sensitive error telemetry, and show a clear error state in `TailnetScreen` / `SecurityScreen`.

### [SEC-003] Weak Unattended Password Policy, KDF & Static PIN (**High**)
- **Locations:** `ActivityAndSecurityScreens.kt:275`, `CryptoAuth.kt:51-59`, `MeshDeskContainer.kt:58`, `P2PServerHost.kt:450-463`
- **Weaknesses:**
  1. Unattended password permits 4-character strings (`newPassword.length >= 4`).
  2. `hashPassword` uses 4,096 iterations of SHA-256 instead of `PBKDF2WithHmacSHA256` (100,000+ iterations) or Argon2id.
  3. `sessionPin` stays constant across multiple failed attempts and completed sessions.
  4. Lockout resets failure count to `0` after 60 seconds (`P2PServerHost.kt:456-459`).
- **Required Fix:** Enforce >= 8 (recommended >= 10) char password policy; migrate verifier to versioned `PBKDF2WithHmacSHA256` (`pbkdf2$120000$<salt>$<hash>`); escalate lockout exponentially (`60s -> 300s -> 900s`); auto-rotate `sessionPin` after 5 consecutive PIN failures or after session end (configurable).

### [SEC-004] No Cryptographic Device Identity / TOFU Pinning (**Medium**)
- **Locations:** `CryptoAuth.kt:16-32`, `MeshDeskDatabase.kt:16-31`
- **Weakness:** `hostDeskId` is a 9-digit hash of `ANDROID_ID` with no asymmetric proof of ownership. A rogue host on the same IP or LAN can claim any `hostDeskId`.
- **Required Fix:** Generate a persistent ECDSA P-256 identity keypair per app install in AndroidKeyStore, store its SHA-256 fingerprint in `SavedPeerEntity`, and warn the controller user prominently if a saved peer's public key fingerprint changes.

---

## 4. Consent, Authorization & OS Privilege Review

Remote control on Android grants high-impact device privileges. MeshDesk's consent model is audited below:

| Security Control | Current State | Risk / Gap | Evidence |
|---|---|---|---|
| **Explicit Screen Capture Consent** | OS `MediaProjectionManager.createScreenCaptureIntent()` dialog required on every host share start; token is single-use (`projectionData = null` on stop) | **Strong** — Android OS enforces visible system dialog and status bar cast indicator. | `MainActivity.kt:175-182`, `RemoteHostService.kt:171, 211` |
| **Interactive PIN Approval** | Host displays `IncomingApprovalDialog` with peer name, Tailscale IP, Desk ID, and individual switches for `Touch Control` and `Clipboard Sync`; auto-rejects after `45s` (`APPROVAL_TIMEOUT_MS`) | **Critical UX Gap (`GUI-001`):** Dialog only appears inside `MainActivity` when the app is in the foreground. If host user switched apps, incoming requests wait silently for 45s and fail. | `DeskHomeScreen.kt:857-915`, `P2PServerHost.kt:315-329` |
| **Unattended Access Guard** | Disabled by default (`unattendedEnabled = false`, `unattendedHash = ""`); shows clear warning banner in `SecurityScreen`; when enabled, forces `allowTouch = true, allowClipboard = true` | **Medium:** If unattended is enabled with a weak 4-char password (`SEC-003`), any peer with Tailscale reachability gets full touch + clipboard access silently (though `MediaProjection` must already be running on host). | `SettingsPreferencesStore.kt:23-24`, `P2PServerHost.kt:340-346` |
| **Mid-Session Permission Governance** | `allowTouch` and `allowClipboard` are frozen at `AUTH_RESULT` time | **Medium (`FEAT-001`):** Host cannot revoke Touch or Clipboard mid-session without kicking the entire viewer. | `P2PServerHost.kt:94-95, 368-375` |
| **Host Disconnect / Kill Switch** | Foreground notification has `"Stop Sharing"` action + `DeskHomeScreen` live banner has `"Disconnect Peer"` & `"Stop Sharing"` | **Good** — user always has one-tap local termination. | `RemoteHostService.kt:132, 483-489`, `DeskHomeScreen.kt:507-527` |
| **Host Accessibility Service (`RemoteInputAccessibilityService`)** | Enforces `!activeSessionAllowTouch` check before executing gestures (`P2PServerHost.kt:422-436`), and explicitly stops ignoring host-local input | **Caution:** While active, Android classifies the service as capable of performing gestures across all apps. Requires clear user explanation and should never run hidden or auto-trigger without explicit `allowTouch`. | `RemoteInputAccessibilityService.kt`, `accessibility_service_config.xml` |
| **Unexpected Disconnect / Sleep / Lock Screen** | On TCP disconnect/error, `activeSessionAllowTouch = false`, `activeSessionAllowClipboard = false`, session enters `120s` reconnect grace window then expires (`P2PServerHost.kt:438-446`). Note: lock screen / secure apps (`FLAG_SECURE` e.g. banking/password managers) render black under `MediaProjection` by Android OS policy. | **Low-Medium:** Verify `MediaProjection.Callback.onStop()` cleanup and ensure host UI clearly indicates when a reconnect grace window is still open (`reconnectTokenHex` live for 120s). | `P2PServerHost.kt:438-446`, `RemoteHostService.kt:299-307` |

---

## 5. Input Validation, Deserialization & DoS Vectors

1. **`WireProtocol` Framing (`WireProtocol.kt:226-354`):**
   - `MAX_FRAME_BYTES = 8 * 1024 * 1024` (8 MB) protects against unbounded `ByteArray(length)` OOM attacks. **Good.**
   - **Gap (`BUG-008`):** `decodeVideoFrame` (`line 301`) and `decodeH264Nal` (`line 314`) do not validate `width`/`height` ranges (`<= 0` or absurd values like `Int.MAX_VALUE`), and `encodeInputEvent` (`line 338`) calls `DataOutputStream.writeUTF(event.text)` which crashes above 65,535 bytes.
2. **`H264SurfaceDecoder` Overflow (`BUG-004`):**
   - `inBuf.put(packet.nalBytes)` (`P2PClientSession.kt:712`) has no `inBuf.remaining() >= packet.nalBytes.size` check. A crafted or oversized NAL triggers `BufferOverflowException` on `readerJob`.
3. **Single-Session Socket Exhaustion / Slowloris Risk (`P2PServerHost.kt:252-277`):**
   - `P2PServerHost` enforces `activeClientHandler != null -> AUTH_RESULT(REJECTED)` (`line 306`), preventing concurrent multi-viewer hijack.
   - However, a peer could connect and drip handshake bytes slowly up to `READ_TIMEOUT_MS = 30_000L` (30s) on the accept loop or handshake coroutine before `acceptLoop` moves on! Wait: `acceptLoop` launches `serviceScope.launch` per accepted socket (`line 252`), so `acceptLoop` itself isn't blocked, which is good—**but** capping concurrent unauthenticated handshakes (e.g., max 3 pending handshakes + 5s handshake read timeout) would prevent socket exhaustion DoS.
4. **Tailscale & GitHub API Error Sanitization (`TailscaleApiClient.kt:85,123`, `GitHubGistClient.kt:76,105`):**
   - HTTP error bodies are truncated to 180 chars and Authorization tokens are never logged.

---

## 6. Privacy, Data Protection & Logging Audit

| Area | Finding | Evidence | Status |
|---|---|---|---|
| **Android Backup Extraction** | `android:allowBackup="false"` and `data_extraction_rules.xml` disabled | `AndroidManifest.xml:25` | **Good** — prevents ADB/cloud backup extraction of DataStore/Room. |
| **Clear-text Network Traffic** | `android:usesCleartextTraffic` is unset (defaults `false` on API 28+); HTTPS used for Tailscale/GitHub REST APIs; P2P TCP traffic wrapped in Tailscale WireGuard + MeshDesk `SessionCryptoBox` | `AndroidManifest.xml`, `TailscaleApiClient.kt`, `GitHubGistClient.kt` | **Good** (except `SEC-001` pre-box `AUTH_RESULT`). |
| **Secret Leakage in Source / Logs** | `grep` confirmed zero hardcoded tokens, zero `Log.*` token prints, zero `HttpLoggingInterceptor` instances attached to OkHttp | `app/src/main/java/...`, `.env.example` | **Clean** (`logging-interceptor` is an unused dependency `FOUND-003`). |
| **Sensitive Data in Room (`MeshDeskDatabase`)** | Stores peer aliases, Tailscale `100.x` IPs, Desk IDs, timestamps, session status, byte totals. Does **not** store PINs, unattended passwords, or API tokens. | `MeshDeskDatabase.kt:16-57` | **Low Risk** (keep peer history clearable via `clearAllLogs()`). |
| **Clipboard Privacy** | Controller-to-Host clipboard pushes only occur if `allowClipboard == true` during the handshake. Reverse direction (`FEAT-002`) is not implemented. | `P2PClientSession.kt:151-159`, `P2PServerHost.kt:412-420` | **Safe default**, needs runtime toggle (`FEAT-001`). |

---

## 7. Security Remediation Priority Order

1. **Immediate (P0 before untrusted/non-Tailscale use):**
   - `SEC-001`: Authenticate ECDH handshake (`keyMaterial` / host signing key bound into `deriveSessionCryptoBox`) and encrypt `AUTH_RESULT`.
   - `SEC-002`: Remove plaintext fallback in `KeystoreSecretCipher.kt`.
   - `SEC-003`: Enforce >= 8–10 char unattended passwords, migrate to `PBKDF2WithHmacSHA256`, escalate brute-force lockout, auto-rotate PIN after failures/sessions.
   - `GUI-001`: Add high-priority incoming consent notification so host owners never miss or unknowingly stall on background connection requests.
2. **Pre-Beta (P1):**
   - `SEC-004`: Persistent Keystore host signing identity + TOFU key pinning in `SavedPeerEntity`.
   - `BUG-004` & `BUG-008`: Bounds-check `H264SurfaceDecoder` input buffers and `WireProtocol` dimensions/strings.
   - `FEAT-001`: Mid-session Touch & Clipboard revocation switches on host.
   - Tighten handshake socket timeout (e.g., 5s for `HELLO`/`AUTH_RESPONSE` vs 30s idle stream) and cap concurrent pending handshakes.
