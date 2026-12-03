# 09 — Roadmap and Milestones

**Last Updated:** 2026-12-03 (Milestones 0–5 Code & Automated Test Complete)  
**Confirmed Architecture Baseline:** Android 13+ (`minSdk = 33`), Private APK Sideloading, Strict Tailscale-Only (`100.64.0.0/10`), Rotating 6-digit PIN + 10+ char PBKDF2 Unattended Password, Optional Keep-Awake Screen Mode.

---

## 1. Execution Status of Confirmed Milestones (Milestones 0–5)

| Milestone | Scope | Code & Automated Verification | Remaining Hardware / Manual Gate |
|---|---|---|---|
| **Milestone 0 — Foundation & Compatibility** | Raise `minSdk = 33`, fix 4 `NewApi` Lint errors, prune unused Gradle plugins/deps (`google-services`, `secrets`, `navigation-compose`, `logging-interceptor`), fix cold-start DataStore race, move Tailscale scan off Main thread, fix deprecated UI icons | **Complete (`compile_applet` + `lintDebug` 0 errors)** | None |
| **Milestone 1 — Security Hardening** | Bind verified PIN/unattended/token secrets + ECDH keys into `deriveSessionCryptoBox`, ECDSA P-256 challenge signatures + TOFU pinning, encrypted `ENCRYPTED_AUTH_RESULT`, fail-closed `KeystoreSecretCipher`, `10+` char unattended password with `PBKDF2WithHmacSHA256` (`120k`), exponential lockouts, automatic PIN rotation | **Complete (`MeshDeskProtocolAndAuthTest` + `P2PLoopbackIntegrationTest` passing)** | On-device AndroidKeyStore ECDSA / AES key generation smoke check |
| **Milestone 2 — Network Reliability** | Strict `100.64.0.0/10` validation on UI/ViewModel/Server, automatic listener restart on Tailscale IP or port change (`observeNetworkChanges`), deterministic `SESSION_CLOSE` + `RECONNECT_TOKEN` recovery, `NetworkDiagnostics` reachability probe | **Complete (`P2PLoopbackIntegrationTest` + `MeshDeskDatabaseAndViewModelTest` passing)** | Live Tailscale `tun0` flap test across Wi-Fi <-> 5G |
| **Milestone 3 — Streaming & Remote Input** | H.264 `ByteBuffer` bounds guard, dedicated single-thread decode dispatcher, validated video dimensions (`16..8192`) & bounded UTF-8 text (`16KB`), H.264 inter-frame queue flush + debounced IDR sync request, JPEG `inJustDecodeBounds`, `GLOBAL_QUICK_SETTINGS` Pie action, landscape scroll-strip overlap fix | **Complete (`MeshDeskProtocolAndAuthTest` + loopback input/clipboard passing)** | Physical two-device H.264 `MediaCodec` + `AccessibilityService` touch/pinch/IME verification (**Not run**) |
| **Milestone 4 — Consent, Audit & Governance** | `IMPORTANCE_HIGH` incoming notification (`4202`) with Accept/Decline actions, mid-session live `PERMISSION_UPDATE` Touch & Clipboard toggles, Room v1->v2 deduplication migration preserving custom aliases + peer rename + TOFU reset, unified Host/Controller audit logging with RTT, optional Keep-Awake hosting switch | **Complete (Loopback + Robolectric Room/ViewModel tests passing)** | Background Android 13–17 notification Accept/Decline & Keep-Awake physical verification (**Not run**) |
| **Milestone 5 — Offline Tests, ProGuard & Docs** | Offline Robolectric SDK 36 config, `P2PLoopbackIntegrationTest`, `MeshDeskDatabaseAndViewModelTest`, ProGuard/R8 rules (`app/proguard-rules.pro`), `documents/` updates + `13_INSTALLATION_PERMISSIONS_AND_SECURITY.md` | **Complete (`17/17` unit/Robolectric/loopback tests passing)** | Owner release keystore `assembleRelease` & two-device hardware QA sign-off (**Not run**) |

---

## 2. Post-MVP Backlog (Explicitly Deferred)

- **`FEAT-002`**: Bidirectional Clipboard Sync (Host -> Controller explicit notification/foreground push with echo suppression)
- **`FEAT-004`**: Opt-in Encrypted Chunked File Transfer (`SAF` + `MediaStore` Downloads + SHA-256 verification)
- **`FEAT-005`**: Remote `AudioPlaybackCapture` (API 29+) & Multi-Display Picker
- **`FOUND-002`**: Modularize `DeskHomeScreen.kt` and `RemoteViewportScreen.kt` into smaller focused composables (`<= 450` lines)
- **`QA-002`**: GitHub Actions CI workflow + two-device Android 13–17 FPS/RTT/CPU/RAM benchmark
- **`GUI-003` / `GUI-004`**: First-run interactive checklist card, host background sharing pill, local zoom/pan mode toggle
