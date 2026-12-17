# TvRemote Extension Verification Checklist (`R1`–`R8`)

- **Repository:** `c:\My Documents\TvRemote` (`com.harold.tvremote`)
- **Verification Date:** `2026-12-17`
- **Overall Gate Verdict:** **PASS** (Gate 1 + Gate 2 Shard A, Shard B, and Challenger all passed on the final tree)

---

## 1. Build & Test Gate Summary

Evidence recorded in Gate 1 (`GATE_RESULT.md`) on the final read-only tree:

| Verification Suite | Command | Result | Details |
|---|---|---|---|
| **Android Build & Unit Tests (Offline)** | `gradle.bat assembleDebug testDebugUnitTest --offline --no-daemon` | **PASS** | `35` test suites, **`236 / 236` tests passed** (`0` failed, `0` errors, `0` skipped, `8.759s` total) + `:app:assembleDebug` APK packaged cleanly |
| **Python PC Companion Syntax** | `python -m py_compile tools/pc_qr.py tools/pc_media_helper.py tools/pc_spotlight.py tools/pc_relay_server.py tools/pc_input_receiver.py tools/test_pc_companion.py` | **PASS** | Exit code `0` (all 6 Python modules compiled with zero third-party `pip` dependencies) |
| **Python PC Companion Unit Tests** | `python -W error -m unittest discover -s tools -p "test_*.py" -v` | **PASS** | **`20 / 20` tests passed** (`0.936s`, zero warnings / zero `ResourceWarning`s under `-W error`) |
| **R8 Hard Constraints & Secret Audit** | `git diff` + recursive keystore/secret scan | **PASS** | `.github/workflows/build.yml`, `Updater.kt`, and `app/build.gradle.kts` `signingConfigs`/`buildTypes` untouched; zero keystores or logged secrets |

### New / Extended Test Suites Included in the Passing Totals
- **Android (`app/src/test/java/com/harold/tvremote/`)**:
  - `QrAndWifiIpTest.kt` (`6 / 6` passed)
  - `RadarAndBluetoothScanTest.kt` (`4 / 4` passed)
  - `FullScreenKeyboardModeTest.kt` (`4 / 4` passed)
  - `PcProtocolExtensionsTest.kt` (`9 / 9` passed)
  - `R4R7AcceptanceTest.kt` (`6 / 6` passed)
  - `Gate2RegressionTest.kt` (`4 / 4` passed)
  - Existing regression suites preserved: `PcToolsProtocolTest` (`14/14`), `UiRoutingAndStateTest` (`4/4`), `GlassThemeContrastTest` (`6/6`), `WifiInputProtocolTest` (`6/6`), `R1R2AcceptanceTest` (`6/6`), `AndroidInputReceiverTest` (`3/3`), `SavedDeviceTest` (`5/5`), `BrandRoutingTest` (`6/6`), `SamsungFakeServerTest` (`8/8`), `GoogleTvProtocolTest` (`14/14`), `GoogleTvSessionTest` (`4/4`), `GoogleTvControlLoopTest` (`2/2`), `IrDatabaseAndControllerTest` (`10/10`), `IrDongleRotationTest` (`5/5`), `IrLearningReceiverTest` (`9/9`), `IrProtocolTest` (`11/11`), `IrSetupFlowTest` (`5/5`), `WidgetConfigTest` (`3/3`), `TvRemoteAcceptanceTest` (`3/3`), `RemoteRoutingLogicTest` (`7/7`), `AdvancedControlsTest` (`5/5`), `KeyMappingTest` (`9/9`), `CustomIrRemoteTest` (`5/5`), `AudioBridgeStateTest` (`6/6`), `BluetoothAudioFramingTest` (`5/5`), `WifiDirectLogicTest` (`3/3`), `ElkSmartUsbProtocolTest` (`18/18`), `ChallengerIrUpdateTest` (`10/10`), `ChallengerRegressionTest` (`11/11`).
- **Python (`tools/test_pc_companion.py`)**:
  - `PcQrTests` (`3` tests), `MediaVolumeAndCoverArtTests` (`3` tests), `PresentationSpotlightAppsAndPowerTests` (`4` tests), `MultiplexingAndAuthTests` (`2` tests), `RelayServerTests` (`2` tests), `Gate2RegressionTests` (`6` tests).

---

## 2. Requirement-by-Requirement Verification Checklist (`R1`–`R8`)

### R1. Show QR, Automatic Wi-Fi IP Display & Quick QR Setup (<1 min, Zero Account)
- [x] **Automatic Wi-Fi IP Resolution & Live Refresh**:
  - `WifiNetworkResolver.kt`: `WifiNetworkResolver.resolveBestLocalIpv4`, `selectPreferredIp`, `collectNonVpnLinkCandidates`, `selectPreferredIpFromSnapshots`, and `observeNetworkChanges` prioritize Wi-Fi > Hotspot (`swlan*`/`ap*`) > Ethernet/P2P > Cellular, exclude `NetworkCapabilities.TRANSPORT_VPN` and `isVpn` snapshots, and dispatch `NetworkCallback` updates onto `Handler(Looper.getMainLooper())`.
  - `PcWebcamService.kt`: `PcToolsState.refreshLocalIp(context)` + `updateLocalIpSafely(ip)`.
  - `PcToolsTab.kt`: `DisposableEffect` observes `WifiNetworkResolver.observeNetworkChanges` and `Lifecycle.Event.ON_RESUME`, and **Show QR** / **Show Hub QR** calls `PcToolsState.refreshLocalIp(ctx)` before toggling.
- [x] **Reliable Show QR & Offline Fallback**:
  - `QrCode.kt`: `QrCode.encode` preserves V2/V3/null contract (`PcToolsProtocolTest.qrCodeEncodesLanUrlsWithSpecFormatAndFinders`); `QrCode.encodeMatrix` uses `com.google.zxing:core:3.4.1` (`QRCodeWriter`) for arbitrary-length URIs; `QrCodeBox` displays `"QR unavailable for this payload"` if `null`.
  - `PcToolsTab.kt`: `HubQrInlinePanel` displays `Wi-Fi IP: $phoneIp`, mode toggle (`Hub / Webcam` vs `PC Quick Setup` `/pair`), and an inline `"No active Wi-Fi or hotspot IP detected"` + **Refresh IP** card when offline.
  - `MjpegHttpServer.kt`: Serves `/pair` (`pairHtml`) and `/status.json` alias without exposing tokens.
- [x] **Quick QR Setup (`tvremote://pair?...`, Zero Account)**:
  - `PcControlModels.kt`: `PcPairingQrPayload` and `PcPairingQrCodec.encode` / `parse` / `redactedSummary`.
  - `QrScannerOverlay.kt`: Camera2 `ImageReader` (`YUV_420_888`) + ZXing `QRCodeReader`, `QrCameraSessionHolder` with `AtomicBoolean` `released` & `delivered` lifecycle guards, torch toggle, `LocalRotateUi180` support, `CAMERA_IN_USE`/permission-denied error banner, and always-usable manual URI paste/connect card. Wired into `MainActivity.kt` (`RemoteTab` & `MyDevicePanel`), `PcToolsTab.kt`, and `SettingsTab.kt`.
  - `RemoteViewModel.kt`: `applyPairingQrPayload(payload)` populates LAN host/port/token/remoteEndpoint, saves the PC device, switches to `ConnectionMode.WIFI_INPUT`, and connects immediately.
  - `tools/pc_qr.py` & `tools/Start-TvRemote-Input.bat`: Pure-Python ISO 18004 V1–10 EC Level L encoder (`encode_qr`), half-block terminal renderer (`render_terminal_qr`), optional Tkinter QR popup (`show_qr_window`), `build_pair_uri` / `parse_pair_uri`, and `~/.tvremote/receiver_config.json` per-install token storage (`load_or_create_token`).
- **Tests Verified**: `QrAndWifiIpTest` (`6/6`), `PcToolsProtocolTest` (`14/14`), `PcProtocolExtensionsTest.pairingQrCodecRoundTripsAndRejectsMalformedOrInvalidTokens`, `PcQrTests` (`3/3`), `Gate2RegressionTests.test_show_qr_window_oversized_uri_does_not_raise`.

---

### R2. Device Scanning, Radar Collapsible Lists & Automated Bluetooth Enable
- [x] **Manifest & Scan Permissions**:
  - `AndroidManifest.xml`: Declares `<uses-permission android:name="android.permission.BLUETOOTH_SCAN" android:usesPermissionFlags="neverForLocation" />` (line 19–21).
  - `BluetoothHidController.kt`: `BluetoothSupport.missingScanPermissions(ctx)` checks `BLUETOOTH_CONNECT` + `BLUETOOTH_SCAN` on API 31+ and `ACCESS_FINE_LOCATION` on API 26–30; `BluetoothSupport.missingPermissions(ctx)` preserved.
- [x] **Automated Bluetooth Enable & Discovery Flow**:
  - `PcControlModels.kt`: `BtScanStep`, `BluetoothEnableFlow.planScan`, `BluetoothDiscoveredDevice`, `BluetoothScanState`.
  - `BluetoothHidController.kt`: `BluetoothDiscoveryController` registers dynamic `BroadcastReceiver` with `ContextCompat.RECEIVER_EXPORTED` (`ACTION_FOUND`, `ACTION_DISCOVERY_FINISHED`, `ACTION_STATE_CHANGED`, `ACTION_BOND_STATE_CHANGED`), triggers `ACTION_REQUEST_ENABLE` when off, waits for `STATE_ON` before `startDiscovery()`, excludes already-bonded MACs via `BluetoothDiscoveryLogic.mergeAndFilterAvailable`, and cancels discovery before `createBond()`, connect, and `dispose()`. `BluetoothHidController.sendCombo()` guarded by `notConnected()`.
- [x] **Collapsible Paired/Available Sections & Filter Options**:
  - `RadarScannerView.kt`: Preserves `RadarScannerLogic.buildNodes` & `nodePolarOffset`; adds `RadarCategoryFilter` (`fromName`), `RadarFilterOptions`, `RadarScannerLogic.partitionDevices`, filter chips (`All`, `TVs`, `PC/Input`, `Bluetooth`, `Paired: Shown/Hidden`, `Available: Shown/Hidden`) persisted via `AppStore` (`radarShowPaired`, `radarShowAvailable`, `radarCategoryFilter`), and collapsible `Paired Devices (N)` / `Available Devices (M)` cards.
  - `BluetoothSection.kt`: Collapsible `Paired devices (N)` and `Available devices (M)` cards + **Scan for Bluetooth devices** automated enable/discovery button.
  - `MyDevicePanel.kt`: Collapsible `My devices (N)` section (`myDevicesExpanded`) + `Scan PC Pairing QR` button (`onScanPcQr`).
  - `SettingsTab.kt`: `SettingsDeviceListsSection` with **Auto-enable Bluetooth when scanning** switch, **Scan Paired & Available Devices** button, and collapsible `Paired Devices` / `Available Devices` lists.
- **Tests Verified**: `RadarAndBluetoothScanTest` (`4/4`), `UiRoutingAndStateTest` (`4/4`).

---

### R3. Full-Screen Keyboard + Touchpad Mode
- [x] **Routing, Orientation & 180° Rotation**:
  - `PcControlModels.kt`: `FullScreenMode` enum (`NONE`, `KEYBOARD`, `KEYBOARD_TOUCHPAD`, `TOUCHPAD`).
  - `MainActivity.kt`: Locks `SCREEN_ORIENTATION_SENSOR_LANDSCAPE` and hides system bars for both `KEYBOARD` and `KEYBOARD_TOUCHPAD`; applies `Modifier.graphicsLayer { rotationZ = 180f }` when `isLandscapeRotation180Active` (`forceRotate180 || rotateUi180`) is true, and restores `SCREEN_ORIENTATION_REVERSE_PORTRAIT` on exit.
- [x] **UI Layout & Touchpad Gestures**:
  - `KeyboardTab.kt`: Portrait view offers both **Full screen: Keyboard + Joystick** and **Full screen: Keyboard + Touchpad**; extracts shared `FullLandscapeKeyboardGrid` and `FullScreenModeSwitcherPill` (`[Joystick | Touchpad]`).
  - `KeyboardTabFullScreen.kt`: `FullScreenKeyboardTouchpad` splits non-overlapping upper deck (`weight(0.34f)`, `clipToBounds()`) with left rail (`← Exit`, mode switcher, `Drag Lock` pill, `Vol − / Mute / Vol +`, `Left click / Middle / Right click`) and right frosted-glass touchpad (`weight(0.46f)`) supporting 1-finger move/drag-lock (releasing held drag cleanly before 2-finger scroll without duplicate `mouseUp`), 1-finger tap (Left click / OK), 1-finger `>= 450ms` hold (Right click / Back), and 2-finger vertical scroll (`> 0` up, `< 0` down), above shared `FullLandscapeKeyboardGrid` (`weight(0.66f)`). Preserves `KeyboardTabFullScreen(vm)`.
- **Tests Verified**: `FullScreenKeyboardModeTest` (`4/4`).

---

### R4. Adaptive PC Media Remote, Now Playing (Title + Cover Art), Volume & HTPC Controls
- [x] **Adaptive Media Controls & Now Playing**:
  - `PcRemotePanels.kt`: `AdaptiveMediaControls` (`AUTO`, `YOUTUBE`, `NETFLIX`, `VLC`, `SPOTIFY`, `GENERIC`) and `MediaHtpcPanel` rendering the **Now Playing** card (title, artist, album, player/status badges, cover art `Image`), adaptive player chips + tailored actions, **PC System Volume** slider (`0..100`, 80ms drag debounce, Mute/Vol−/Vol+/Sync), and **HTPC & Media Center Remote** (`GlowingCircularDPad`, `Back`, `Home`, `Menu`, `Info`, `Fullscreen`, `Alt+Tab`, `Close App`, `Subtitles`, `Audio`, `PgUp`, `PgDn`).
  - `RemoteViewModel.kt`: `handleNowPlayingUpdate` + `ArtworkDecodeHelper` (`MAX_DECODED_BYTES = 96 KB`) decode cover art off the UI thread with a 6-entry LRU cache and clear artwork on `"stopped"`.
  - `tools/pc_media_helper.py`: Persistent PowerShell 5.1 WinRT worker (`WindowsMediaHelper`, `System.Runtime.WindowsRuntime` `AsTask` reflection), `classify_player` (foreground/visible window title + SMTC app ID), `ArtworkCache` (`<= 48 KB` / `<= 65,536` single-line base64 + 16-hex SHA-256 hash dedup), `IAudioEndpointVolume` Core Audio volume control + VK fallback, and `dispatch_media_action`.
- **Tests Verified**: `PcProtocolExtensionsTest`, `R4R7AcceptanceTest.adaptiveMediaProfilesAndActionsCoverYoutubeNetflixVlcSpotify`, `R4R7AcceptanceTest.coverArtDecodeEnforces96KbLimitAndRejectsMalformedBase64`, `MediaVolumeAndCoverArtTests` (`3/3`), `Gate2RegressionTests.test_nan_infinity_overflow_safe_across_spotlight_media_and_input`.

---

### R5. Presentation Clicker, Presenter Timer, Slide Notes & On-Screen Spotlight
- [x] **Slide Clicker, Timer & Notes**:
  - `PcRemotePanels.kt`: `PresenterPanel` provides PowerPoint/Browser mode toggle, `Prev Slide`/`Next Slide`, `Start`, `From Current`, `Exit`, `Black Screen`, `White Screen`, `Sync`, `slideInfo` badge/title, `PresenterTimerState` (`Start`/`Pause`/`Reset`, `-5m`/`+5m` target `1..120`, overtime indicator, 1s `LaunchedEffect` ticker), PC PowerPoint speaker notes + persisted phone `presenterNotes` (`AppStore`), and `A−`/`A+` font controls.
  - `tools/pc_media_helper.py`: PowerPoint COM slideshow control + `NotesPage` reading (per-slide `try/catch` safe) with keystroke fallback (`dispatch_presentation_key_fallback`) for Browser/non-COM hosts.
- [x] **On-Screen Spotlight & Laser Control**:
  - `PcRemotePanels.kt` & `RemoteViewModel.kt`: Interactive Spotlight/Laser touch pad (`[0, 1]` clamped), `Turn On`/`Turn Off`, `Spotlight`/`Laser` mode switch, Radius (`30..260`) & Dimming Opacity (`0.2..0.9`) sliders.
  - `tools/pc_spotlight.py`: `SpotlightController`, `TkSpotlightBackend` (`SetProcessDpiAwareness(1)`, `WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE` click-through overlay, `#010203` transparent cutout for spotlight & full-alpha laser dot), and `HeadlessSpotlightBackend` fallback.
- **Tests Verified**: `R4R7AcceptanceTest.presenterTimerAndSpotlightClampingBehaveAccurately`, `PcProtocolExtensionsTest`, `PresentationSpotlightAppsAndPowerTests.test_presentation_powerpoint_and_browser_fallback`, `PresentationSpotlightAppsAndPowerTests.test_spotlight_headless_clamping_and_modes`.

---

### R6. Remote App Launcher, Power Controls & Custom Shortcuts
- [x] **Allowlisted Remote App Launcher**:
  - `PcRemotePanels.kt` & `RemoteViewModel.kt`: `AppsPowerShortcutsPanel` app search filter, `Refresh` (`list_pc_apps`), `Launch` (`launch_pc_app`), and `command_result` status banner.
  - `tools/pc_input_receiver.py`: `PcAppCatalog` builds allowlist from curated built-in Windows executables, Start Menu `.lnk` shortcuts, and `~/.tvremote/apps.json`; launches only allowlisted `appId`s with `shell=False` / `os.startfile`.
- [x] **Power Controls & Confirmation Gate**:
  - `PcRemotePanels.kt`: **Lock** dispatches immediately; **Sleep**, **Restart**, and **Shutdown** require an `AlertDialog` confirmation (respecting `LocalRotateUi180`) and show a 5-second **Cancel Shutdown / Restart** (`cancel_shutdown`) abort button.
  - `tools/pc_input_receiver.py`: `execute_power_action` enforces `confirm is True` for `sleep`/`restart`/`shutdown` and handles non-Windows platforms safely without `AttributeError`.
- [x] **Ready-Made & Custom Shortcuts**:
  - `PcControlModels.kt`, `PcRemotePanels.kt`, `RemoteViewModel.kt`, `AppStore.kt`: `DefaultPcShortcuts.presets` (Productivity, Window, Browser), `CustomShortcutEditorDialog` (label, Ctrl/Shift/Alt/Win pills, `ShortcutKeyCatalog`), `CustomShortcutCodec` persistence, and `vm.sendCustomShortcut` -> `sendCombo` over both Wi-Fi Input and Bluetooth HID.
- **Tests Verified**: `R4R7AcceptanceTest.customShortcutCodecPresetsAndPowerConfirmationGateWork`, `PcProtocolExtensionsTest`, `PresentationSpotlightAppsAndPowerTests` (`app_catalog_allowlist`, `power_action_confirmation_gate`), `Gate2RegressionTests.test_power_action_rejects_string_confirm_over_wire`.

---

### R7. Cross-Network Connectivity (Zero Account) & Auto-Reconnect on Unlock
- [x] **Cross-Network Transport & Auth (No Accounts)**:
  - `WifiInputController.kt`, `PcControlModels.kt`, `SavedDevice.kt`, `SettingsTab.kt`, `RemoteViewModel.kt`: `WifiInputEndpointResolver.buildCandidateChain` attempts LAN TCP first (`1500ms` timeout) then falls back to `RemoteWs` (`OkHttp` WebSocket, `ws://`/`wss://`) or `RemoteTcp` (`tcp://`), using `HMAC-SHA256(token, nonce)` challenge-response (`auth_challenge` / `auth_response`) over untrusted/remote endpoints and cleanly closing sockets, `WebSocket`, `OkHttpClient.dispatcher.executorService`, and `connectionPool`.
  - `tools/pc_input_receiver.py` & `tools/pc_relay_server.py`: Port `50007` multiplexes raw NDJSON TCP and RFC 6455 WebSocket (`MSG_PEEK` `GET ` detection), supports `--tunnel auto|cloudflared|upnp` and `--relay ws(s)://...`, enforces non-empty pairing token whenever `--tunnel`/`--relay` is active, and `PcRelayServer` provides zero-account WebSocket room forwarding with constant-time host-token auth, `262,144`-byte frame cap, 20s ping/pong keepalives, and immediate room cleanup on host disconnect.
- [x] **Auto-Reconnect on Phone Unlock**:
  - `RemoteViewModel.kt` (`lines 166-173, 389-399, 882-912, 2225-2231`), `MainActivity.kt` (`lines 133-141`), `AppStore.kt` (`autoReconnectOnUnlock`), `SettingsTab.kt` (`lines 181-192`): Registers dynamic `Intent.ACTION_USER_PRESENT` `BroadcastReceiver` with `ContextCompat.RECEIVER_EXPORTED` (unregistered in `onCleared()`) and `Lifecycle.Event.ON_RESUME` hook, gated by `ReconnectPolicy.shouldReconnectOnUnlock` (excludes `ConnectionMode.IR`, respects manual `disconnect()`, connected/connecting states, and 2s cooldown).
- **Tests Verified**: `PcProtocolExtensionsTest` (`endpointResolver`, `savedDeviceCodec`, `wifiInputControllerWebSocketFallbackChallengeAuthPushCallbacksAndCleanClose`, `emptyPinOnAuthChallengeFailsImmediatelyWithoutThrowing`, `postCloseConnectAndRapidDoubleConnectBehaveCleanly`), `R4R7AcceptanceTest.endpointResolverAndReconnectPolicyUnlockFlowWorkForRemoteAndLan`, `MultiplexingAndAuthTests` (`2/2`), `RelayServerTests` (`2/2`), `Gate2RegressionTests`.

---

### R8. Compatibility, Styling, Credit & Hard Constraints
- [x] **Dark / Light Glassmorphism Styling Preserved**:
  - `Theme.kt`: `DarkTvPalette`, `LightTvPalette`, `LocalTvPalette`, `GlassSurface`, `GlassSurfaceElevated`, `GlassBorder`, `DpadGlow`, `NavBarGlass` intact; all new screens/cards (`QrScannerOverlay`, `PcRemotePanels`, `FullScreenKeyboardTouchpad`, `RadarScannerView` collapsible sections, `SettingsTab` sections) use theme tokens via `Card3D`, `Key3D`, `Badge3D`, and `LocalTvPalette`.
  - `GlassThemeContrastTest`: All `6 / 6` WCAG AA (`>= 4.5:1`) contrast and palette tests pass in both Dark and Light modes.
- [x] **Harold Trinidad Developer Credit Intact**:
  - `SettingsTab.kt` lines 400–412 (`GlassSettingsGroup("ABOUT")`): retains `title = "Developer"`, `value = "Harold Trinidad"` (line 410).
- [x] **Navigation & Existing Feature Regression Safety**:
  - `MainActivity.kt` lines 106–113: `appTabs` remains `listOf("Remote", "Devices", "Touchpad", "Keyboard", "Tools", "Settings")` (`UiRoutingAndStateTest` passes).
  - Existing Samsung Tizen TV, TCL / Google TV, Bluetooth HID, built-in & USB OTG IR blaster + IR learner, home screen widgets, `MyDevicePanel`, and 180° rotation (`forceRotate180` + `rotateUi180`) remain functional with all existing test suites passing (`236/236`).
- [x] **Untouched Protected Files & Zero Secrets**:
  - `.github/workflows/build.yml`: **Untouched** (empty `git diff`).
  - `app/src/main/java/com/harold/tvremote/Updater.kt`: **Untouched** (empty `git diff`).
  - `app/build.gradle.kts`: `signingConfigs` (`lines 22-32`) and `buildTypes.release.signingConfig` (`lines 34-43`) **untouched**; diff contains only `implementation("com.google.zxing:core:3.4.1")` (line 73).
  - Zero keystores, private keys, passwords, or pairing tokens committed or logged.
