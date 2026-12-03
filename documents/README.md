# MeshDesk — Architecture, Audit & Engineering Documentation

**Last Updated:** 2026-12-03 (Post-Milestones 0–5 Implementation)  
**Project Name:** MeshDesk (`com.aistudio.meshdesk.xqtrpk`)  
**Target Platform:** Android 13–17 (`minSdk = 33`, `compileSdk = 36`, `targetSdk = 36`)  
**Confirmed Baseline:** Strict Tailscale-Only (`100.64.0.0/10`), Private APK Sideloading, Rotating 6-digit PIN + 10+ char PBKDF2 Unattended Password, Optional Keep-Awake Mode  
**Build & Test Verification Snapshot (2026-12-03):**
- `compile_applet` (Debug APK compile): **Passed**
- `lint_applet` (`gradle :app:lintDebug` + `:app:lint`): **Passed** (`0 errors, 52 warnings`)
- `gradle :app:testDebugUnitTest`: **Passed** (**17 tests, 0 failures, 0 skipped** across `ExampleUnitTest`, `ExampleRobolectricTest`, `MeshDeskProtocolAndAuthTest`, `P2PLoopbackIntegrationTest`, and `MeshDeskDatabaseAndViewModelTest`)
- Physical Two-Device / Emulator Hardware QA (`MediaProjection`, `MediaCodec` H.264, `AccessibilityService`, live Tailscale `tun0`, Release APK signing): **Not run** (no Android emulator, ADB, or private release keystore in build container)

---

## Project Snapshot

MeshDesk is an AnyDesk-inspired Android remote desktop **host and controller** application operating strictly over a shared **Tailscale VPN** mesh (`100.64.0.0/10`) using ECDH+ECDSA authenticated and AES-256-GCM encrypted TCP sockets (`WireProtocol`, default port `7070`), deterministic 9-digit Tailscale Invite Codes (`InviteCodeCodec`), `MediaProjection` screen capture (H.264 `MediaCodec` + `ImageReader` JPEG fallback), `AccessibilityService` touch/key gesture injection, Room persistence (`v2` with TOFU host key pinning), and Keystore fail-closed DataStore preferences.

---

## Document Index

| # | Document | Purpose |
|---|---|---|
| 00 | [`README.md`](./README.md) | Documentation index, verification snapshot, verification legend |
| 01 | [`01_PROJECT_OVERVIEW.md`](./01_PROJECT_OVERVIEW.md) | Product purpose, user roles, user journeys, functional & non-functional requirements |
| 02 | [`02_REPOSITORY_AND_CODEBASE_AUDIT.md`](./02_REPOSITORY_AND_CODEBASE_AUDIT.md) | Initial audit repository tree, toolchain, dependencies, entry points |
| 03 | [`03_FOUNDATION_RECHECK.md`](./03_FOUNDATION_RECHECK.md) | Systematic Phase-2 audit of App Foundation, GUI/UX, Networking, Streaming Pipeline, Security, Quality |
| 04 | [`04_ARCHITECTURE.md`](./04_ARCHITECTURE.md) | Component responsibilities, startup/shutdown, lifecycles, data flows, Mermaid diagrams |
| 05 | [`05_FEATURE_INVENTORY.md`](./05_FEATURE_INVENTORY.md) | Verification-graded feature matrix + feature specifications |
| 06 | [`06_PENDING_WORK_AND_TASKS.md`](./06_PENDING_WORK_AND_TASKS.md) | Engineering backlog with Milestone 0–5 implementation status and remaining hardware/post-MVP tasks |
| 07 | [`07_SECURITY_AND_PRIVACY_REVIEW.md`](./07_SECURITY_AND_PRIVACY_REVIEW.md) | Threat model, trust boundaries, cryptography/auth review, consent, privacy, and remediations |
| 08 | [`08_TESTING_AND_QA_PLAN.md`](./08_TESTING_AND_QA_PLAN.md) | Test strategy, full verification matrix, performance test plan, static/CI gates |
| 09 | [`09_ROADMAP_AND_MILESTONES.md`](./09_ROADMAP_AND_MILESTONES.md) | Confirmed baseline, MVP scope, and Milestones 0–5 completion tracking |
| 10 | [`10_TECHNICAL_DECISIONS_AND_OPEN_QUESTIONS.md`](./10_TECHNICAL_DECISIONS_AND_OPEN_QUESTIONS.md) | Confirmed architectural decisions (`DEC-001..006`), trade-offs, and implementation status |
| 11 | [`11_KNOWN_ISSUES_AND_RISKS.md`](./11_KNOWN_ISSUES_AND_RISKS.md) | Defect resolution status, remaining technical debt, and operational/platform risks |
| 12 | [`12_CHANGELOG_AND_AUDIT_HISTORY.md`](./12_CHANGELOG_AND_AUDIT_HISTORY.md) | Audit history and Milestone 0–5 verification records |
| 13 | [`13_INSTALLATION_PERMISSIONS_AND_SECURITY.md`](./13_INSTALLATION_PERMISSIONS_AND_SECURITY.md) | Android 13–17 sideloading, permissions checklist, security guarantees, release signing guide |

---

## Verification Status Legend Used Across All Documents

| Status | Meaning |
|---|---|
| **Implemented and verified** | Source code inspected and behavior directly confirmed by passing automated tests in this environment. |
| **Implemented but not verified** | Source code exists and compiles cleanly, but runtime behavior (UI, hardware codecs, live Tailscale `tun0`, OS services) requires execution on physical Android devices. |
| **Partially implemented** | Core logic or UI exists for part of the workflow, while required counterparts, edge cases, or UX controls are missing or incomplete. |
| **UI-only / placeholder** | Present only as UI controls, dead-end states, unused resources, or non-functional scaffolding. |
| **Not implemented** | No working code or UI exists yet in the repository. |
| **Blocked / unknown** | Cannot be determined or executed within the current environment without physical device testing or external credentials. |
