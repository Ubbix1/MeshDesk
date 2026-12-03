# 01 — Project Overview

**Last Audited:** 2026-12-03  
**Project Name:** MeshDesk (`settings.gradle.kts:25`, `metadata.json:2`, `app/src/main/res/values/strings.xml:3`)  
**Application ID:** `com.aistudio.meshdesk.xqtrpk` (`app/build.gradle.kts:16`)

---

## 1. Product Purpose & Scope

Based strictly on the repository (`metadata.json`, `AndroidManifest.xml`, and `app/src/main/java/com/example/`):

- **What it is today:** An Android-to-Android peer-to-peer remote desktop application where any Android device running MeshDesk can act as both:
  1. **Host:** Captures its own screen via Android `MediaProjection`, listens for TCP connections (default port `7070`, configurable `1024–65535`), authenticates peers via 6-digit Session PIN (with explicit host-side approval dialog) or opt-in Unattended Password, and injects authorized remote touch/scroll/pinch/navigation/text actions via an `AccessibilityService`.
  2. **Controller / Viewer:** Connects to a peer's 9-digit Tailscale Invite Code, `100.x.y.z` Tailscale IP, `.ts.net` hostname, or (when Tailscale-Only Firewall is disabled) LAN/loopback IP; displays live H.264 or JPEG screen frames; sends touch/trackpad/keyboard/system actions; and optionally syncs clipboard text.
- **Target Platform & OS Scope:** Android devices only (`AndroidManifest.xml`), compiled against API 36 (`app/build.gradle.kts:13`), `targetSdk = 36`, `minSdk = 24` (owner previously indicated intended deployment is Android 13–17, API 33+).
- **External Integrations Present in Code:**
  - **Tailscale Android app (`com.tailscale.ipn`):** Detected on local `NetworkInterface` (`100.64.0.0/10`) and launched via `<queries>` (`AndroidManifest.xml:11-13`, `MainActivity.kt:577-591`).
  - **Tailscale REST API v2 (`TailscaleApiClient.kt`):** Optional user-supplied API token discovery of Tailnet devices (`GET /api/v2/tailnet/{tailnet}/devices`).
  - **GitHub Gist REST API (`GitHubGistClient.kt`):** Optional user-supplied Personal Access Token (`gist` scope) backup/restore of the saved peer directory (`meshdesk_peers.json`).

### Proposed Scope Additions (Not Yet Built)
- Cross-platform hosts/viewers (Windows/macOS/Linux) — currently **not implemented**; icons/OS labels exist only as saved peer metadata (`DeskComponents.kt:126-132, 465`).
- Bidirectional clipboard push from host to controller, file transfer, remote audio playback capture, in-session chat, and multi-display selection — **proposed** in [`05_FEATURE_INVENTORY.md`](./05_FEATURE_INVENTORY.md).

---

## 2. Target Users & Roles

| Role | Current Implementation Status | Capabilities & Enforced Boundaries |
|---|---|---|
| **Host (Device Owner)** | **Implemented but not verified** | Starts/stops `MediaProjection` foreground service (`RemoteHostService`), views/rotates 6-digit Session PIN, enables/disables Accessibility Touch Control, approves or declines PIN connections (`IncomingApprovalDialog`), selects Touch & Clipboard permission switches per incoming PIN session, kicks active viewer, configures Tailscale-Only Firewall, port, and Unattended Access settings. |
| **Controller / Viewer** | **Implemented but not verified** | Initiates connection via 9-digit Invite Code, `100.x.y.z` IP, `host:port`, saved peer tile, or Tailnet-synced peer; submits Session PIN or Unattended Password; views stream (`TextureView` H.264 or `Canvas` JPEG); sends direct-touch, trackpad, 2-finger pinch/scroll, clipboard push, global actions, and quality presets; disconnects session. |
| **Administrator / Fleet Manager** | **Not implemented** | No multi-tenant MDM/policy admin role exists; device owner controls all host settings locally. *Proposal:* Not needed for MVP; consider read-only Tailscale ACL alignment only for enterprise tiers. |

---

## 3. Core User Journeys (Current State vs. Gaps)

| # | Journey | Current Status in Code | Evidence & Gaps |
|---|---|---|---|
| 1 | **First launch & initial setup** | **Partially implemented** | Opens straight to `DeskHomeScreen` (`MainActivity.kt:157`). Shows Tailscale status, 9-digit Invite Code (or hardware-derived Desk ID), Session PIN, and Touch Control card. **Gap:** No first-run onboarding walkthrough explaining Tailscale VPN + `POST_NOTIFICATIONS` + `MediaProjection` + `AccessibilityService` setup order. |
| 2 | **Host device setup & sharing** | **Implemented but not verified** | Tap `Allow Incoming Sessions` (`DeskHomeScreen.kt:754`) -> checks Tailscale-Only guard (`MainActivity.kt:209`), requests `POST_NOTIFICATIONS` on Android 13+ (`MainActivity.kt:213-222`), launches `MediaProjectionConfig.createConfigForDefaultDisplay()` (`MainActivity.kt:195`), starts `RemoteHostService` + `P2PServerHost`. **Gap:** Updating port in settings/dialog does not restart an active `RemoteHostService` listener; `TailscaleInterfaceScanner.scan()` runs on main thread at service start (`RemoteHostService.kt:174`). |
| 3 | **Viewer enters remote ID or invitation** | **Implemented (unit-tested codec; socket unverified)** | Enters 9-digit Invite Code (`InviteCodeCodec`), `100.x.y.z`, `ip:port`, or `.ts.net` (`MeshDeskViewModel.kt:169-218`), enforces `tailscaleOnlyMode` guard, opens TCP socket, receives `AUTH_CHALLENGE`. |
| 4 | **Host approves or rejects request** | **Implemented but not verified** | For `AuthMode.PIN`, `P2PServerHost.kt:314-329` awaits `IncomingApprovalDialog` (45s timeout) and lets host toggle Touch & Clipboard switches. `UNATTENDED` skips prompt using configured defaults. **Gap:** No audible alert/notification when `IncomingApprovalDialog` arrives while app is backgrounded! If the host user is in another app, incoming requests will silently time out after 45s. |
| 5 | **Remote session starts with visible status** | **Implemented but not verified** | Host shows persistent foreground notification (`RemoteHostService.kt:243-255`) + live streaming banner (`DeskHomeScreen.kt:799-834`). Controller renders `RemoteViewportScreen` with status pill (`Control`/`View-Only`, `E2E`, codec `H.264`/`JPEG`, host name, RTT, FPS, kbps). **Gap:** View-only `LASER_POINTER` taps update `laserPointerNorm` in container (`MeshDeskContainer.kt:133`) but render nothing on host screen. |
| 6 | **Manage permissions during session** | **Partially implemented** | Host can disconnect viewer entirely (`onDisconnectHostClient`), but **cannot** pause input or revoke Touch / Clipboard permissions mid-session without terminating the socket. |
| 7 | **User ends the session** | **Implemented but not verified** | Controller taps Close Session (`RemoteViewportScreen.kt:925`) or Back (`BackHandler` confirmation dialog) -> sends `SESSION_CLOSE`, clears reconnect token, logs `CONTROLLER` row. Host taps Stop Sharing or Disconnect Viewer -> sends `SESSION_CLOSE`, revokes `reconnectGrant`, stops `MediaProjection`. |
| 8 | **Review recent connections / history** | **Partially implemented** | `ActivityLogsScreen` renders Room `session_logs` (limit 100). **Gap:** `CONTROLLER` logs are only recorded on manual `disconnectControllerSession()`, not when host kicks controller, auth fails, or auto-reconnect exhausts; host `avgRttMs` is always `0L`. |
| 9 | **Handle failed connections & troubleshooting** | **Partially implemented** | Displays snackbar errors (`MainActivity.kt:167-173`) and "Tailscale VPN Required" dialog (`MainActivity.kt:278-318`), plus `Reconnecting` overlay (`RemoteViewportScreen.kt:513-543`). **Gap:** No built-in network/port reachability diagnostic tool (ping/TCP probe/NAT/Tailscale status check). |

---

## 4. Functional & Non-Functional Requirements

### Functional Requirements (Current + Proposed Baseline)
- **FR-01 (Identity & Addressing):** Support deterministic, checksum-validated 9-digit Tailscale Invite Codes (`500 000 000`–`919 430 396`) and direct `100.x.y.z` / `.ts.net` targets with configurable TCP port.
- **FR-02 (Dual-Role Execution):** Device can host (`RemoteHostService`), control (`P2PClientSession`), or self-test when Tailscale-Only Firewall is toggled off.
- **FR-03 (Explicit Consent & Auth):** Enforce challenge-response authentication (`PIN` or opt-in `UNATTENDED`) plus interactive host consent notification/dialog even when MeshDesk is backgrounded (**Proposed fix for background UX**).
- **FR-04 (Low-Latency Video & Input):** Stream hardware H.264 video (`MediaCodec`) with JPEG fallback and map single-finger, 2-finger pinch/scroll, trackpad, global actions, and keyboard input cleanly across portrait/landscape aspect ratios.
- **FR-05 (Live Permission Governance):** Allow host to grant, pause, or revoke Touch, Clipboard, and (when added) File Transfer permissions mid-session (**Proposed**).
- **FR-06 (Auditability & Address Book):** Persist saved peers (without clobbering user nicknames) and record complete host & controller session outcomes locally.

### Non-Functional Requirements
- **Security & Privacy:** Authenticated key exchange binding session secrets/host identity to ECDH keys; encrypted-only credential storage (no plaintext Keystore fallback); rate-limiting independent of IP spoofing; zero secret or screen-text logging; explicit foreground/overlay host visibility.
- **Latency & Responsiveness:** Target `<100ms` glass-to-glass input/frame latency on local tailnet DERP/direct links (unmeasured today — see [`08_TESTING_AND_QA_PLAN.md`](./08_TESTING_AND_QA_PLAN.md)); zero network/disk I/O on Main thread (`RemoteHostService.onStartCommand` currently violates this).
- **Reliability:** Clean lifecycle teardown on process death, `MediaProjection.Callback.onStop()`, screen rotation, Wi‑Fi/5G handoffs (120s reconnect window), and malformed/oversized packet resistance.
- **Usability & Accessibility:** M3 dark obsidian theme, >=48dp touch targets, TalkBack content descriptions, adaptive `Compact`/`Medium`/`Expanded` (`NavigationBar` vs `NavigationRail`, 2-col vs 3-col grid).
- **Platform Compatibility:** Cleanly target Android 13–17 (raise `minSdk` from `24` to `26` or `33` or eliminate API 26 `java.time.Instant` lint errors).
