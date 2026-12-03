# 02 — Repository and Codebase Audit

**Last Audited:** 2026-12-03

---

## 1. Concise Repository Tree

*(Excludes generated build outputs, `.gradle`, `.build-outputs`, `.aistudio`, `gradle/wrapper` binaries, and compiled intermediates.)*

```text
/
├── .env.example                                  # Template Secrets Gradle Plugin file (all lines commented)
├── .gitignore
├── build.gradle.kts                              # Root Gradle plugins (AGP, Compose, KSP, Secrets, Google Services)
├── gradle.properties                             # JVM heap, parallel, config cache, missing Google Services passthrough
├── gradle/
│   ├── libs.versions.toml                        # Version catalog (AGP 9.1.1, Kotlin 2.4.21, Compose BOM 2024.09.00, Room 2.7.0)
│   └── wrapper/gradle-wrapper.properties         # Gradle 9.3.1 distribution URL (note: guidelines require `gradle`, not `./gradlew`)
├── metadata.json                                 # AI Studio metadata (name: MeshDesk, server-side Gemini capability flag)
├── settings.gradle.kts                           # rootProject.name = "MeshDesk", includes :app
├── debug.keystore.base64                         # Base64 debug signing keystore (DO NOT MODIFY)
└── app/
    ├── build.gradle.kts                          # Module config, signingConfigs, dependencies
    ├── proguard-rules.pro                        # Default commented ProGuard template
    └── src/
        ├── androidTest/java/com/example/
        │   └── ExampleInstrumentedTest.kt        # Default context package check (not runnable in container)
        ├── test/java/com/example/
        │   ├── ExampleUnitTest.kt                # Trivial 2+2=4 test (passes)
        │   ├── ExampleRobolectricTest.kt         # SDK 36 resource test (fails offline in container)
        │   └── MeshDeskProtocolAndAuthTest.kt    # Protocol, InviteCodeCodec, CryptoAuth, DTO Moshi unit tests (passes)
        └── main/
            ├── AndroidManifest.xml               # Permissions, Tailscale <queries>, MainActivity, 2 Services
            ├── java/com/example/
            │   ├── MainActivity.kt               # Single-Activity Compose root, drawer/tabs, MediaProjection & notification launchers
            │   ├── data/
            │   │   ├── MeshDeskContainer.kt      # Process singleton DI container, Host callbacks, settings snapshot cache
            │   │   ├── MeshDeskDatabase.kt       # Room DB (SavedPeerEntity, SessionLogEntity), DAOs, JSON Gist export/import
            │   │   └── SettingsPreferencesStore.kt # DataStore Preferences + KeystoreSecretCipher for tokens
            │   ├── host/
            │   │   ├── RemoteHostService.kt      # Foreground Service (mediaProjection), H.264 MediaCodec + JPEG ImageReader
            │   │   └── RemoteInputAccessibilityService.kt # AccessibilityService gesture & text injection
            │   ├── network/
            │   │   ├── GitHubGistClient.kt       # OkHttp client for private GitHub Gist peer backup/restore
            │   │   ├── InviteCodeCodec.kt        # Bijective 9-digit checksum codec for 100.64.0.0/10 IPs
            │   │   ├── P2PClientSession.kt       # TCP client, ECDH/HMAC auth, H.264 MediaCodec decoder, auto-reconnect
            │   │   ├── P2PServerHost.kt          # TCP server, Tailscale firewall, rate limiter, ECDH/HMAC auth, media queue
            │   │   ├── TailscaleApiClient.kt     # Retrofit/Moshi client for Tailscale API v2 devices list
            │   │   ├── TailscaleInterfaceScanner.kt # NetworkInterface + ConnectivityManager VPN watcher
            │   │   └── WireProtocol.kt           # Length-prefixed binary packet framing, encrypted envelope, codecs
            │   ├── security/
            │   │   ├── CryptoAuth.kt             # Desk ID, 6-digit PIN, iterated SHA-256 verifier, HMAC-SHA256, ECDH + SessionCryptoBox
            │   │   └── KeystoreSecretCipher.kt   # AndroidKeyStore AES-256-GCM helper for DataStore API tokens
            │   └── ui/
            │       ├── MeshDeskViewModel.kt      # AndroidViewModel bridging Container flows, UI state, clipboard, peer CRUD
            │       ├── components/
            │       │   └── DeskComponents.kt     # WorkstationCard, StatusPillBadge, IncomingApprovalDialog, AuthChallengeDialog, etc.
            │       ├── screens/
            │       │   ├── ActivityAndSecurityScreens.kt # Session Audit Trail & Security/Mesh/Gist settings screens
            │       │   ├── DeskHomeScreen.kt     # AnyDesk-inspired Home UI (Invite card, Remote Address bar, Tabbed peer tiles)
            │       │   ├── RemoteViewportScreen.kt # TextureView H.264 / Canvas JPEG viewport, 2-finger gestures, Pie menu
            │       │   └── TailnetScreen.kt      # Tailscale API v2 discovery screen + hero artwork
            │       └── theme/
            │           ├── Color.kt              # Dark obsidian & crimson coral color palette
            │           ├── Theme.kt              # Material 3 darkColorScheme + MeshDeskExtendedColors
            │           └── Type.kt               # Space Grotesk, Inter, JetBrains Mono typography
            └── res/
                ├── drawable/                     # Adaptive launcher XMLs + raster hero/icon JPEGs
                ├── font/                         # Bundled TTFs (inter.ttf, jetbrains_mono.ttf, space_grotesk.ttf)
                ├── mipmap-*/                     # Adaptive & legacy launcher icons
                ├── values/                       # strings.xml, themes.xml, colors.xml (unused template colors)
                └── xml/                          # accessibility_service_config.xml, backup_rules.xml, data_extraction_rules.xml
```

---

## 2. Stack, Runtime Versions & Build Toolchain

| Item | Observed Value | Evidence |
|---|---|---|
| Language | Kotlin (`kotlin = "2.4.21"`, JVM target Java 11) | `gradle/libs.versions.toml:11`, `app/build.gradle.kts:58-61` |
| UI Framework | Jetpack Compose (`composeBom = "2024.09.00"`, Material 3) | `gradle/libs.versions.toml:12`, `app/build.gradle.kts:86,96` |
| Android Gradle Plugin / Gradle | AGP `9.1.1` / Gradle `9.3.1` | `gradle/libs.versions.toml:2`, `lint-results-debug.txt:48` |
| SDK Targets | `compileSdk = 36` (minor 1), `targetSdk = 36`, `minSdk = 24` | `app/build.gradle.kts:13,17-18` |
| Annotation Processing | KSP `2.3.14` (Room compiler, Moshi codegen) | `gradle/libs.versions.toml:13`, `app/build.gradle.kts:142-143` |
| Local Persistence | Room `2.7.0`, DataStore Preferences `1.1.7` | `gradle/libs.versions.toml:15,36` |
| Networking | Raw `java.net.ServerSocket`/`Socket` (P2P); Retrofit `2.12.0` + Moshi `1.15.2` (Tailscale API); OkHttp `4.10.0` (GitHub Gist) | `P2PServerHost.kt`, `P2PClientSession.kt`, `TailscaleApiClient.kt`, `GitHubGistClient.kt` |
| Media & System APIs | `MediaProjection`, `VirtualDisplay`, `MediaCodec` (`video/avc`), `ImageReader`, `AccessibilityService`, `ConnectivityManager`, `PowerManager.WakeLock` | `RemoteHostService.kt`, `P2PClientSession.kt`, `RemoteInputAccessibilityService.kt`, `TailscaleInterfaceScanner.kt` |
| Unused Gradle Plugins Present | `com.google.android.libraries.mapsplatform.secrets-gradle-plugin` (`2.0.1`), `com.google.gms.google-services` (`4.5.0`) | `app/build.gradle.kts:7-8, 75-81` (no Firebase libs or `google-services.json` used) |

---

## 3. Application Entry Points & Startup Flow

1. **`MainActivity` (`app/src/main/java/com/example/MainActivity.kt:118-128`)**:
   - `enableEdgeToEdge()`, sets `MeshDeskTheme { MeshDeskAppRoot() }`.
   - Instantiates `MeshDeskViewModel` via `MeshDeskViewModel.provideFactory(context.applicationContext as Application)` (`MainActivity.kt:134-136`), which initializes `MeshDeskContainer.get(application)` (`MeshDeskViewModel.kt:52`).
   - `MeshDeskContainer` (`MeshDeskContainer.kt:53-115`) synchronously computes `deskId`, reads `Build.MANUFACTURER/MODEL`, generates initial random 6-digit `sessionPin`, creates `P2PServerHost` & `P2PClientSession`, and launches background DataStore `settingsFlow` collection on `Dispatchers.IO`.
   - `MeshDeskViewModel.init` (`MeshDeskViewModel.kt:104-147`) starts `TailscaleInterfaceScanner.observeNetworkChanges`, collects `hostNotice`, `clipboardNotice`, `incomingClipboard`, `sessionClosedEvent`, and saves connected peers to Room.
2. **`RemoteHostService` (`app/src/main/java/com/example/host/RemoteHostService.kt:130-169`)**:
   - Started explicitly via `ContextCompat.startForegroundService` after `MediaProjection` permission grant (`MainActivity.kt:175-186`).
   - Calls `startForeground(NOTIFICATION_ID, notification, FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` immediately, acquires `PARTIAL_WAKE_LOCK`, creates `HandlerThread("MeshDeskCapture")`, sets up `MediaProjection` + H.264 encoder (with JPEG fallback), and starts `P2PServerHost`.
3. **`RemoteInputAccessibilityService` (`app/src/main/java/com/example/host/RemoteInputAccessibilityService.kt:18-41`)**:
   - Bound by Android OS when user enables Accessibility Service in system settings (`Settings.ACTION_ACCESSIBILITY_SETTINGS`); sets static `instance` and `_isRunning = true`.

---

## 4. Module & File Responsibility Inventory

| Package / File | Lines | Primary Responsibility | Key Observations |
|---|---:|---|---|
| `MainActivity.kt` | 604 | Navigation shell, permission dialogs, hosting launcher, viewport switcher | Uses state-tab switching (`DeskTab`) rather than Navigation Compose routes (`guideline` suggests Navigation Compose or BackHandler on sub-screens; `RemoteViewportScreen` has `BackHandler`, main tabs do not). |
| `data/MeshDeskContainer.kt` | 166 | Singleton dependency container, Host callback wiring | Startup race: `cachedSettingsRef` defaults to `MeshDeskSettings()` until async DataStore emit finishes (`line 67-78`). `avgRttMs` hardcoded `0L` (`line 109`). |
| `data/MeshDeskDatabase.kt` | 177 | Room entities/DAOs + peer backup JSON (`org.json`) | Missing `@Index(unique = true)` on `SavedPeerEntity.tailscaleIp`; `saveOrUpdatePeer` overwrites custom `alias` with `state.hostName` (`line 99`). |
| `data/SettingsPreferencesStore.kt` | 128 | DataStore persistence + encrypted token wrapping | Encrypts Tailscale & GitHub tokens via `KeystoreSecretCipher`; stores salted stretched verifier for unattended mode. |
| `host/RemoteHostService.kt` | 609 | Screen capture service (H.264 + JPEG fallback), display listener, WakeLock | Runs `TailscaleInterfaceScanner.scan()` synchronously on Main thread (`line 174`); H.264 encoder + `VirtualDisplay` lifecycle cleanly released on `stopHostingAndSelf()`. |
| `host/RemoteInputAccessibilityService.kt` | 192 | `dispatchGesture` + `ACTION_SET_TEXT` + global actions | `GLOBAL_QUICK_SETTINGS` implemented (`line 72`) with no UI button; text injection limited to `ACTION_SET_TEXT` append (`line 154`). |
| `network/WireProtocol.kt` | 362 | Binary framing (`int length + byte type + payload`), optional AES-GCM wrap | Clean length cap (`8 MiB`), but `encodeInputEvent` uses `writeUTF` (`65KB` limit) and decoders don't sanity-bound width/height before bitmap/MediaCodec use. |
| `network/P2PServerHost.kt` | 631 | Multi-attempt TCP accept loop, Tailscale IP guard, rate limit, auth, media queue | P-frame queue drops oldest non-essential NAL (`line 508-510`) without IDR request; active `ServerSocket` does not rebind if port or Tailscale IP changes mid-host. |
| `network/P2PClientSession.kt` | 735 | TCP client, ECDH/HMAC auth, `H264SurfaceDecoder`, JPEG fallback, 5x auto-reconnect | `H264SurfaceDecoder.decodeNal` omits `inBuf.remaining() >= size` check (`line 682`) and runs synchronously on `readerJob` I/O coroutine. |
| `network/InviteCodeCodec.kt` | 57 | Bijective 9-digit + mod-97 checksum <-> `100.64.0.0/10` | **Verified** via unit tests (`MeshDeskProtocolAndAuthTest`). |
| `network/TailscaleInterfaceScanner.kt` | 128 | `100.64.0.0/10` NIC enumeration & `ConnectivityManager` flow | `isTailscaleCgnatIp` unit-tested; `ConnectivityManager.NetworkCallback` properly uses `callbackFlow` on `Dispatchers.IO`. |
| `network/TailscaleApiClient.kt` | 111 | Retrofit API v2 client for Tailnet device list | **Lint Error (`NewApi`)**: uses `java.time.Instant` (API 26+) while `minSdk = 24` (`lines 105-106`). |
| `network/GitHubGistClient.kt` | 117 | OkHttp private Gist POST/PATCH/GET | Functional code structure; untested against live GitHub API. |
| `security/CryptoAuth.kt` | 162 | Desk ID, PIN, 4096x SHA-256 KDF, HMAC-SHA256, ECDH P-256 + `SessionCryptoBox` | ECDH ephemeral keys are unauthenticated; `SessionCryptoBox` replay check (`seq > lastRecvCounter`) assumes strict TCP ordering (valid for TCP). |
| `security/KeystoreSecretCipher.kt` | 65 | AndroidKeyStore AES-256-GCM wrapper | **Security defect:** falls back to returning `plainText` when Keystore fails (`lines 38, 47`). |
| `ui/MeshDeskViewModel.kt` | 455 | UI StateFlows, peer/port validation, clipboard sync, logs | Logs `CONTROLLER` sessions only on manual disconnect (`lines 246-276`), missing host-ended or failed sessions. |
| `ui/screens/DeskHomeScreen.kt` | 1207 | Main AnyDesk-style dashboard (Your Address, Connect bar, Session tabs) | Large file (1,207 lines); uses deprecated `Icons.Rounded.ScreenShare` (`line 461`). |
| `ui/screens/RemoteViewportScreen.kt` | 964 | Remote display (`TextureView`/`Canvas`), 1- & 2-finger input, Reconnect card, Pie FAB | Large file (964 lines); `SCROLL` strip can overlap expanded pie UI in small landscape viewports. |
| `ui/screens/TailnetScreen.kt` | 340 | Tailscale API v2 token form, filters, device list | Hero image in `res/drawable/` triggers `IconLocation` lint warning. |
| `ui/screens/ActivityAndSecurityScreens.kt` | 476 | Audit trail + Unattended/Firewall/Port/Gist settings | Allows 4-char unattended password (`line 275`). |
| `ui/components/DeskComponents.kt` | 556 | Reusable cards, auth dialog, approval dialog, add-peer dialog | Well-structured, includes `testTag`s and accessibility labels. |

---

## 5. Active Dependencies (`app/build.gradle.kts`)

| Dependency | Purpose in Repo | Actually Used? |
|---|---|---|
| `androidx.compose.*` (BOM `2024.09.00`), `material3`, `material-icons-*` | UI rendering, Material 3 widgets, icons | Yes |
| `androidx.activity:activity-compose`, `lifecycle-*` | `ComponentActivity`, `AndroidViewModel`, `collectAsStateWithLifecycle` | Yes |
| `androidx.navigation:navigation-compose` | Declared in `app/build.gradle.kts:105` | **No** (navigation uses `DeskTab` enum state in `MainActivity.kt`) |
| `androidx.room:*` + `ksp(room-compiler)` | Local `meshdesk.db` (`SavedPeerEntity`, `SessionLogEntity`) | Yes |
| `androidx.datastore:datastore-preferences` | Encrypted/unencrypted user settings (`meshdesk_prefs`) | Yes |
| `kotlinx-coroutines-*` | Async networking, Flows, ViewModel/Service scopes | Yes |
| `retrofit` + `converter-moshi` + `moshi-kotlin` + `ksp(moshi-kotlin-codegen)` | `TailscaleApiClient` REST calls & `@JsonClass` DTO adapters | Yes |
| `okhttp` | `GitHubGistClient` HTTP calls & Retrofit transport | Yes |
| `logging-interceptor` (`com.squareup.okhttp3:logging-interceptor`) | Declared in `app/build.gradle.kts:124` | **No** (no `HttpLoggingInterceptor` instantiated) |
| `junit`, `kotlinx-coroutines-test`, `androidx.compose.ui:ui-test-junit4`, `robolectric` | Unit & UI tests | `junit` used (`ExampleUnitTest`, `MeshDeskProtocolAndAuthTest`); `robolectric` fails offline; Compose UI tests unused |
| `google-services` + `secrets` plugins (`app/build.gradle.kts:7-8`) | Firebase JSON parsing & `.env` BuildConfig injection | **No** (no Firebase SDK or `BuildConfig.*` secret fields referenced) |

---

## 6. Build, Lint & Test Observations (`2026-12-03`)

1. **`compile_applet` (Kotlin/Android Debug Build):** Succeeded cleanly; emits 1 compiler warning (`DeskHomeScreen.kt:461` deprecated `Icons.Rounded.ScreenShare`).
2. **`gradle :app:testDebugUnitTest --tests "com.example.MeshDeskProtocolAndAuthTest" --tests "com.example.ExampleUnitTest" --rerun-tasks`:** Succeeded (`BUILD SUCCESSFUL`). Covers `InviteCodeCodec`, `TailscaleInterfaceScanner.isTailscaleCgnatIp`, `CryptoAuth` HMAC/verifier, `SessionCryptoBox` encrypt/replay/tamper, `WireProtocol` binary codecs (`VIDEO_FRAME`, `VIDEO_H264_NAL`, `INPUT_EVENT`, `AUTH_*`, `RECONNECT_TOKEN`), and `TailscaleApiClient`/`GitHubGistClient` instantiation + Moshi parsing.
3. **`gradle :app:testDebugUnitTest --tests "com.example.ExampleRobolectricTest"`:** Failed (`java.lang.AssertionError at MavenArtifactFetcher.java:129`, offline `IOException` trying to download Android SDK 36 Robolectric jars).
4. **`lint_applet` (`gradle :app:lintDebug`):** Failed with **4 errors** and **54 warnings**:
   - **4x `NewApi` Errors:** `TailscaleApiClient.kt:105-106` (`Instant.parse`, `Instant.now`, `Instant.getEpochSecond` require API 26 while `minSdk = 24`).
   - **Warnings include:** Unused colors (`res/values/colors.xml:3-9`), unused error strings (`res/values/strings.xml:18-19`), `IconLocation` for `.jpg` assets in `res/drawable/`, `IconLauncherShape`, `RedundantLabel` (`AndroidManifest.xml:30`), `UseKtx` (`MainActivity.kt:590`, `RemoteHostService.kt:478,489`), and outdated catalog versions (`GradleDependency` / `NewerVersionAvailable`).
5. **TODOs / Stubs Found:** Only one template comment (`<!-- TODO: Use <include> and <exclude>... -->` in `res/xml/data_extraction_rules.xml:8`). No fake/mock data generators exist in application code; `DeskHomeScreen.kt` contains standard `placeholder` hints on text inputs.
