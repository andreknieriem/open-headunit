# Changelog
### 4.3.0-beta2
- Apple CarPlay (Box & USB): record the car microphone only between Carlinkit box commands 1 and 2 (instead of streaming continuously after command 7), keep CarPlay closed after tapping the exit car icon even when the box resets itself, send the missing box setup messages (time, driver side, night/charge mode, Wi-Fi type, media delay), retry USB permission on tap after a denial, and accept Android phones/dongles in USB MIDI mode (`18D1:4EE8`) for automatic AOA switch (#1534, fixes #1525), thanks to @o-jcardenass
- Native AA (Wi-Fi Direct): stop treating a head unit's Wi-Fi Direct group as stable across restarts when its BSSID changes on every boot (preventing dead Wi-Fi addresses after a restart) (#1568), thanks to @o-jcardenass
- Home & Auto-Connect: save Self Mode loopback sessions as Self Mode (instead of Wi-Fi), hold automatic Bluetooth wake after a USB or Self Mode session so the main button stays on the last-used mode, and clear stale "waking it..." status pills when USB connects or Stop is pressed (#1434), thanks to @o-jcardenass
- Keymap / Gestures: add a direct **Exit app** (`LocalAction.EXIT_APP`) action to the shared keymap & gesture action picker across all 26 locales so a hardware/steering-wheel key or gesture can stop and exit projection immediately without opening the exit dialog (closes #1559), thanks to @OryOryZ
- Performance Overlay: add an adjustable **Text size** slider (8–28 sp, default 12 sp, backed up via `overlay-text-size-sp`, across all 26 locales) with proportional padding and live preview in the Position screen for high-resolution displays (refs #1564), thanks to @Alex85870
- Sensors (GitHub build — Test Mode): add a one-connection "Report vehicle stopped" toggle in Settings (all 26 locales, GitHub flavor only, excluded from backups) that announces and reports speed 0, Park gear, and parking brake engaged to Android Auto for the next connection and resets automatically (#1561, refs #1214), thanks to @homeo26
- Audio (Microphone): add two new Android 12+ Bluetooth headset input options — **Bluetooth headset (phone call link)** (`MODE_CALL_SCREENING`) and **Bluetooth headset (voice assistant link)** (`startVoiceRecognition`) — across all 26 locales so Gemini and voice assistants can capture from the car's hands-free mic in Self Mode, plus richer Bluetooth audio-mode logging and CarPlay box mic cleanup (#1556, fixes #1492), thanks to @o-jcardenass
- Connection / Lifecycle: keep the app open when "Close app on disconnect" is enabled if a USB connection attempt failed before reaching SSL or was cancelled from the status pill, and stop `FloatingButtonService` cleanly via `stopService` so `System.exit` cannot trigger a process restart (#1500, refs #1150), thanks to @o-jcardenass

### 4.3.0-beta1
- Apple CarPlay (Native — Hardware MFi Chip): detect and sign Native CarPlay challenges directly with an Apple MFi coprocessor built into the head unit over I2C (`/dev/i2c-*`, no bundled certificates/keys and no root requests in-app; imported identity files continue to work as fallback), add chip search in Settings and the Setup Wizard across all 26 locales, and reload the wireless CarPlay listener live without restarting the app (#1535, refs #1513), thanks to @o-jcardenass
- Native AA (Android 4.2 Hotspot): skip taking the Wi-Fi lock while the device hosts its own hotspot on Android 4.2 so the hotspot is not torn down ~0.1 s after a phone connects (#1558), thanks to @o-jcardenass
- Auto-Start (Quick Boot Sleep): release the `HeadunitRevived::BootAutoStart` partial WakeLock immediately on ACC-off, `ACTION_SCREEN_OFF`, and `ACTION_SHUTDOWN` so quick-boot head units where Open Headunit stays alive at ignition off can enter sleep cleanly instead of timing out into a cold boot on short trips (fixes #1549), thanks to @Hasi123
- Performance Overlay: show CPU load via `cpuidle` fallback when `/proc/stat` is blocked, filter non-temperature thermal zones with battery-temperature (`batt`) fallback when sensors are restricted, add free positioning (Left / Right / Custom with sliders and draggable preview across all 26 locales), and preserve unsaved settings changes across rotation and day/night switches (#1547, fixes #1533), thanks to @o-jcardenass
- Exit Action: add a "Show Exit Dialog" option (`EXIT_DIALOG`) to Android Auto / CarPlay Exit Action settings so tapping the Exit button inside projection can open the exit dialog (Quick Settings, PiP, Stop Service) across all 26 locales (fixes #1544, API 16 lifecycle check fix in #1550), thanks to @LuisTM98 and @o-jcardenass
- Native AA (Android 13+): show a one-shot actionable toast and warning log when the "Waking your phone" loop hits Android 13+'s `SDK_TOO_NEW` Bluetooth radio-cycle restriction (#1542, refs #1404), thanks to @benzntech
- Projection (Android < 5): fix crash when opening the projection or CarPlay box screen on Android 4.x by switching `edge_back_button.xml` from `android:src` to `app:srcCompat` for its vector icon, and add `LayoutVectorAttributeTest` to guard all layouts (#1536), thanks to @o-jcardenass
- Apple CarPlay (Native): pace decoded video frames by the iPhone's AirPlay NTP capture timestamps (`SourceCadence`) to smooth out Wi-Fi/decode jitter when panning maps (#1537), thanks to @ndoo
- Projection & Cold Boot: defer enabling Android Car Mode (`uiMode=car`) by 2.5 s after `TransportStarted` to avoid cold-boot window freezes, and skip redundant foreground `SINK_SETUP` re-launches while directly retaking video focus for a keyframe (#1510), thanks to @savaha
- Apple CarPlay: add `CarPlayStatusTracker` & `StatusPillPolicy` coexistence (hiding the AA status pill while CarPlay is active/connecting), fix portrait orientation sizing, protocol-specific back handling, and add a floating edge exit button (#1521), thanks to @benzntech
- Wi-Fi Direct: register `WifiDirectManager` with `RECEIVER_EXPORTED` for protected Android Wi-Fi/P2P system broadcasts so pre-Android 13 units (e.g. Android 9) do not drop them with `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (#1532), thanks to @AleBenUni
- Wi-Fi Direct: retry P2P group creation after the device is unlocked (`ACTION_USER_PRESENT`) on Android 10+ units where `createGroup` fails behind a lock screen with "only while in use" location permission (#1528), thanks to @mark-alexander-hub
- Audio: hold playback focus across transient interruptions (`AUDIOFOCUS_LOSS_TRANSIENT`, e.g. phone calls) with a 4 s post-gain grace window to prevent FM radio bleed on hangup, discard buffered/mid-call PCM cleanly, and recover when a device omits `AUDIOFOCUS_GAIN` (#1512), thanks to @savaha
- Native AA (Suding): probe `/dev/rf_serial` and socket write permissions instead of dialing `/dev/socket/goc_rfcom` at startup, eliminating the permanent 100% CPU core spin in stock `sdsdk816` (#1511), thanks to @savaha
- Auto-Start (Boot Loop Guard): deduplicate boot-loop strikes within the same live process across `LOCKED_BOOT_COMPLETED` and `BOOT_COMPLETED` so a single normal boot only counts once (#1509), thanks to @savaha
- Wi-Fi Direct: skip the unnecessary `removeGroup()` + 500 ms wait on cold start when no P2P group exists (halving group bring-up time) and cancel stale 1 s null-group retries once a valid group arrives (#1508), thanks to @savaha
- Native AA: keep WPP over TCP open across channel checks so Wi-Fi Direct stays up reliably (#1496, refs #1476), thanks to @o-jcardenass

### 4.2.3
- Display (Portrait DPI): allow overriding DPI above the portrait touch cap via a dedicated "Use anyway" (`dpi-portrait-override`) setting with a clear note and "Use recommended" reset, and match the DPI screen preview to the device's held orientation when System/Auto orientation is active (#1504, refs #1451), thanks to @o-jcardenass
- Display (Portrait / Split-Screen): stop the continuous disconnect/reconnect loop when projection runs in portrait or split-screen mode by fixing orientation redraw detection and inset handling (#1485, closes #1480), thanks to @o-jcardenass
- Audio (Microphone): add a dynamic **Microphone Device** selector in Settings → Audio → Microphone Settings (API 23+, across all 26 locales) with automatic fallback to the system default microphone when the preferred device is disconnected, plus cleaner Android 12+ (`setCommunicationDevice`) Bluetooth routing without forcing global `MODE_IN_COMMUNICATION` (#1501, refs #1492), thanks to @OryOryZ
- Apple CarPlay (Wireless): prevent `carplay-audio` crash (`IllegalArgumentException: Incomplete PCM frame`) when Siri or notification alerts stream AAC-ELD audio by recognizing AAC-ELD format bits in `AirPlayAudioRouting` and guarding LPCM frame alignment in `AirPlayStreams` (fixes #1522), thanks to @WHMarcos
- Dark Mode (Light Sensor): add EMA smoothing, configurable proportional hysteresis (`0–100%`, default `20%` with `10 Lux` floor), and configurable switching delay (`0–30 s`, default `5 s`) for both Projection Night Mode and App Theme to eliminate flickering in overcast/changing weather, across all 26 locales (#1519, closes #1517), thanks to @AmosZamba
- Apple CarPlay (Box & Native): honor the Full Screen setting in both CarPlay screens via a shared `CarPlayScreenActivity` base (including full immersive display sizing and padded-area picture/touch mapping), compute physical screen size in mm from the CarPlay DPI setting for boxes, handle phone replug / Exit / USB button cleanly for CarPlay boxes, and enable FYT/Topway/QF/Dongfeng steering-wheel keys (plus FYT voice key -> Siri) in CarPlay box sessions (#1484, closes #1481), thanks to @o-jcardenass
- Setup Wizard: persist `has-accepted-disclaimer`, `has-completed-setup-wizard`, and `onboarding-version` synchronously via `.commit()` so head units with aggressive background task killers cannot drop onboarding completion when tabbing out or closing the app (refs #1514)
- Apple CarPlay (Wireless): fix AirPlay UDP socket bind on Android 4.4 (`DatagramSocket(InetSocketAddress(...))`), advertise the real Wi-Fi Direct channel on API 29+ (instead of hardcoded channel 36), and close dropped iAP2 sockets / keep the active Bluetooth link when phone and head unit dial simultaneously (`LinkChooser`) (#1483), thanks to @o-jcardenass
- USB: when Connection mode is set to Wi-Fi only, no longer connect a phone plugged in solely to charge (#1503), thanks to @o-jcardenass
- Native AA: in "Always" driver selection mode, strictly connect only the picked phone (gating ports 5299 and 5288 as well as Bluetooth, and fixing "Switch phone" for WPP sessions without a Bluetooth key) (#1467, fixes #1403), thanks to @o-jcardenass
- Calls: support the newer `hzbhd` vendor Bluetooth call interface, keep radio cycling off `hzbhd` units, prevent an intentional app exit from being undone during a call, and bring Open Headunit back to the foreground on incoming ringing calls in Self Mode (#1429, fixes #1491), thanks to @o-jcardenass
- Native AA: restore the fast WPP-over-TCP endpoint in hotspot mode and on pre-Android 10 Wi-Fi Direct units without a station link by falling back to 2412 MHz (2.4 GHz channel 1) when no group/station frequency is readable (#1486, refs #1476), thanks to @benzntech
- Video: release video focus (`VIDEO_FOCUS_NATIVE`) cleanly when minimizing or exiting projection to the OEM launcher / app Home (`userMovedToHome`), instead of mistaking the Exit tap on `SurfaceView` for a phone-keyboard pop-up (#1490), thanks to @savaha
- Wireless & Diagnostics: surface Google Location Accuracy (`NETWORK_PROVIDER`) background Wi-Fi scan diagnostics and guidance in Wi-Fi scan settings & logs (#1489), thanks to @savaha
- Audio: clear held focus state and notify the phone on permanent external Android audio focus loss (`AUDIOFOCUS_LOSS`, e.g. switching to OEM FM radio), and re-request system audio focus cleanly when playback resumes (#1488), thanks to @savaha
- Wi-Fi Direct: detect Android framework restarts caused by a head unit's broken Wi-Fi Direct stack (e.g. MT8163), explain it on a Home banner, and offer switching to Hotspot mode (#1463, fixes #1457), thanks to @o-jcardenass
- Apple CarPlay: coordinate shared Wi-Fi Direct group startup/teardown with Native AA when Platform is set to Both (avoiding `BUSY` + `removeGroup()` contention), and never fall back to the open/passwordless station Wi-Fi during the Bluetooth iAP2 handshake (#1478)

### 4.2.2
- USB auto-start: show the loading screen immediately when plugging in a phone while Open Headunit is already open or in the background (handling `LAUNCH_SOURCE_USB` in `MainActivity.onNewIntent()`, replacing an automatic Bluetooth start pill if active) (#1477, fixes #808), thanks to @mark-alexander-hub
- Exit: prevent `AapService.onTaskRemoved()` from restarting the foreground service during user-initiated shutdown (`finishAndRemoveTask()` with "Exit stops everything"), so no lingering notification stays in the shade (#1475, fixes #1458), thanks to @FasteryXD
- Native Hotspot: keep the **Hotspot band** row visible on Android 8+ so selecting **5 GHz only** switches to the unit's system hotspot (since Android's local-only hotspot cannot choose a band), and accept `.pk8` / `.p8` key files in the CarPlay local identity picker, across all 26 locales (#1473), thanks to @mohammed-just
- Apple CarPlay: add a built-in multi-select local file picker fallback (plus optional `ACTION_GET_CONTENT`) for importing certificate and key files on head units without `DocumentsUI` (e.g. Topway TS18), across all 26 locales (#1472, fixes #1471)
- Audio: add an **Audio Routing** setting (Settings → Audio Streams, API 23+, across all 26 locales) with Android Automotive OS (`FEATURE_AUTOMOTIVE`) car audio usages (`USAGE_MEDIA`, `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, `USAGE_ASSISTANT`, `USAGE_ASSISTANCE_SONIFICATION`) for Android Auto and CarPlay; Automatic keeps legacy Android streams on standard head units (#1460), thanks to @gschuurman
- Apple CarPlay Box: accept bare `1314:1521` Carlinkit CPC200-CCPA dongles (`Magic Communication Tec.` / `Auto Box`) reporting interface subclass `F0` as well as `FF` (#1469), thanks to @iangabrielsanchez
- Native AA (ZBT): keep watching the ZXW / Zlink Bluetooth module (`127.0.0.1:3152`) after a session ends so reconnecting the phone in the head unit's Bluetooth app automatically restarts Android Auto (#1465), thanks to @Pyro1992
- Apple CarPlay: add a dedicated CarPlay DPI setting (`carplay-dpi`, independent from Android Auto DPI) for Native CarPlay and USB CarPlay boxes, with quick Small / Medium / Large / Auto presets and collapsible slider/input in both Settings → Graphic → DPI and the Setup Wizard across all 26 locales (#1464), thanks to @o-jcardenass for testing and edge-case fixes
- Apple CarPlay: support Native CarPlay down to Android 4.2 (API 17, via libusb) and add Wireless CarPlay over the head unit's own hotspot as a second wireless transport alongside Wi-Fi Direct (#1446), thanks to @o-jcardenass
- Dark mode: support the "System theme signal" (e.g. BAIC BJ30 / BJ30E `key_c52x_skin` or custom key) for Android Auto and Native CarPlay night mode as well (#1462), thanks to @V-Ad
- Settings: preserve the current scroll position and active category in the Settings list after saving a theme change (#1461), thanks to @V-Ad

### 4.2.1
- Exit: clear all remaining Open Headunit notifications (`NotificationManager.cancelAll()`) on service shutdown so no stale notification stays in the shade when exiting (fixes #1458), thanks to @FasteryXD
- TS / Tengshi / Topway units: keep Android Auto off the reverse camera across repeated gear shifts (`TengshiReverseCameraHack`, #1425, fixes #1393), restore Android Auto sound via `com.ts.MainUI` work mode without bouncing back to the launcher (#1453, #1456, fixes #1431, #1455), thanks to @o-jcardenass
- GPS: store the last known location only after a real move rather than on every GPS fix to reduce preference/flash writes (#1454), thanks to @andreanicoletto
- Audio: add opt-in "Maps Audio Only" profile (off by default, across all 26 locales) that keeps system and navigation speech audio while omitting the media sink and hands-free Bluetooth service so music and calls stay on the phone (#1352), thanks to @benzntech
- Apple CarPlay Box & Settings: detect bare `1314:1521` Carlinkit CPC200-CCPA dongles (`Magic Communication Tec.` / `Auto Box`) as CarPlay boxes without affecting unnamed `1314:1521` Android Auto devices, and guard `SettingsFragment.checkCarPlayNative()` against detached fragments (#1443, fixes #1442)
- Native AA: add external Bluetooth transport support for Suding / Carlinkit Tbox units running `sdsdk816` (`/dev/rf_serial` + `/dev/socket/goc_rfcom`) (#1441), thanks to @savaha
- Apple CarPlay Box & Keys: forward steering-wheel & keymap buttons to USB CarPlay boxes (`CarPlayBoxKeyPolicy`) and native CarPlay, show a waiting screen before the phone connects, and display a wireless box's Bluetooth name (message type 13) on the waiting screen (#1436, #1447, fixes #1435), thanks to @o-jcardenass
- Self Mode: detect when Android Auto lacks the car projection role on Android 13+ and display a clear Home screen banner (across all 26 locales) instead of a generic head unit server timeout (#1437), thanks to @o-jcardenass
- Hotspot: detect when a restarted system hotspot comes back without a private IPv4 address (e.g. Allwinner T3 / API 25 ROMs) and latch teardown as unsafe so later session ends leave the hotspot running (#1433), thanks to @o-jcardenass

### 4.2.0
- Apple CarPlay (experimental, verified on real hardware): supports USB CarPlay dongles, Native Wired USB CarPlay (userspace IPv6/TCP/UDP over USB CDC-NCM, no VPN required), and Native Wireless CarPlay (Bluetooth iAP2 + 5 GHz Wi-Fi Direct + mDNS + AirPlay; native modes require a user-supplied MFi identity) with Wireless AAC audio routing, Android Audio Focus & per-channel volume offsets, platform selector (Android Auto / Apple CarPlay / Both) with setup wizard & settings filtering, OEM "Return to Car" icon, HID steering-wheel/hardware keys, driver switching, and clean screen teardown on disconnect (#1374, #1386, #1389, #1391, #1396, #1414, #1427), thanks to @o-jcardenass for the initial implementation and TCP/unplug hardening
- Calls: raise the projection screen during calls on any connected session (not just Self Mode / FYT), add a "Keep calls on the phone" switch (off by default, via silent HFP hold), and integrate the hzbhd / Boda AC8257 vendor Bluetooth service (`SET_AA_DEVICE`, `DISABLE_HFP`) with automatic fallback (#1417), thanks to @o-jcardenass
- Car Launcher & Exit: pass straight back to the active projection when returning from an OEM screen / foreign app (e.g. NTG, radio, reverse camera) via `HOME` (#1430), hold Android Car Mode only while a projection session is live, add an "Exit stops everything" setting under Automation across all 26 locales (#1394), thanks to @o-jcardenass, and remove Open Headunit from Recent Apps (`finishAndRemoveTask()` on API 21+) when it is enabled (#1411, fixes #1409), thanks to @FasteryXD
- Performance & Video: cut CPU work during projection sessions and at start-up on slow head units, narrow the 2.4 GHz video cap to the wireless links that need it (#1332), thanks to @o-jcardenass; answer `VideoFocusRequest(PROJECTED)` on the main display (#1415), thanks to @andreanicoletto; use cover scale for COVER margins on ultrawide displays (#1382, fixes #1378), use the TI Ducati decoder's visible crop rectangle on OMAP/CQ1301 units (#1384), thanks to @Liandr, and remove the legacy Forced Scale toggle in favor of Video Fit Mode with one-time migration (#1390)
- Performance overlay: add an optional live Link bit-rate line (`Link: X.X Mbps (V … / A …)`, off by default) and let users reorder the overlay lines (#1402), thanks to @o-jcardenass
- Second screen: keep the auxiliary video-focus keyframe cycle floored at 5 s to eliminate ~1.2 s flicker/stalls on RTP push and store the refresh interval in milliseconds with a 0.1 s option (#1412, fixes #1410), thanks to @Shalva77; allow network receivers with non-standard panel shapes to specify the visible picture size (`aux-network-picture-width` / `aux-network-picture-height`) (#1419), thanks to @andreanicoletto
- Audio & Media keys: reclaim steering-wheel media keys for Android Auto after returning from the head unit's radio or music app (#1416, refs #1171), thanks to @o-jcardenass; only ask Topway `com.ts.MainUI` to switch audio to Android when Audio Sink is enabled (preventing unwanted AUX/radio switches on OEM Bluetooth setups like BMW iDrive and Mercedes NTG5.2) and preserve media key passthrough (#1381, fixes #1379, #1380)
- Native AA & Home: gate WPP TCP endpoint advertisement on real channel availability and remembered channel refusals (`NO_SUPPORTED_WIFI_CHANNELS`) with 2.4 GHz Bluetooth capability fallback on pre-Android 10 devices (#1351), thanks to @benzntech; simplify USB wireless dongle wording on the primary Home card (#1383)
- USB: add "Automatically request USB permission" setting under General (enabled by default, across all 26 locales) so Android head units and permanently plugged-in USB dongles reconnect automatically after reboot (#1399, fixes #1388)
- Navigation: declare `com.andrerinas.headunitrevived.permission.NAVIGATION_UPDATE` in the manifest so signature-guarded navigation broadcasts are delivered (#1398, fixes #1397), thanks to @BoroBro; pass the route destination address (`destination` extra) through `NAVIGATION_UPDATE` broadcasts (#1428), thanks to @andreanicoletto
- Automation & GPS: start the AAP message loop from `AapService` for `no_ui` background sessions (#1418) and declare `ACCESS_BACKGROUND_LOCATION` in GitHub builds only (never requested automatically) so background sessions can use unit GPS when granted (#1420), thanks to @andreanicoletto
- App theme and Dark Mode (Android Auto): add "System theme signal" that follows a head unit's own light/dark setting when it never changes Android night mode, including a BAIC BJ30 / BJ30E profile (`key_c52x_skin`), custom key/value detection, and matching system bar colors (#1405), thanks to @V-Ad
- Locked unit: add "Lock again when idle" timeout (15 s to 5 min) under Settings → Automation when "Show over lock screen" is enabled, and fix the device-admin grant row (#1375), thanks to @DukeShank
- Vehicle type: allow selecting the car's own Bluetooth link under Vehicle Info so a session reports as a car while connected to it (#1387), thanks to @mark-alexander-hub
- Self Mode: leave the local media player, audio focus, and device GPS untouched in loopback sessions, and report clearly when Android Auto is not installed (#1336), thanks to @o-jcardenass
- Build: enable R8 optimization (`proguard-android-optimize.txt`) for release builds

### 4.1.0
- USB: probe an idle USB link with a GAL control ping before showing "Connection lost" during paused full-screen media (#1372), thanks to @emotionbug
- Device-specific: add Lynk & Co (09) Wi-Fi fix to bypass TBOX IPCP routing and enable internal Wi-Fi, thanks to @evgley
- USB: follow device re-enumeration during retries and abort `openDevice()` immediately if the device detached, fixing AAWireless Gen1 reconnect loops (#1299)
- Second screen: offer Android Auto a second display and send its picture to an Android display, the network, a USB adapter, or an RTP receiver, thanks to @o-jcardenass and @andreanicoletto
- Locked unit: add opt-in two-finger media gestures (next/previous/play-pause) and two-finger swipe to toggle between Night overlay and map, thanks to @DukeShank
- Settings: move GAL compatibility mode to General and clarify its help text, thanks to @o-jcardenass
- Update check: read the release version from the APK filename instead of the tag name, thanks to @o-jcardenass
- Video: show late map frames immediately instead of dropping them when wireless transfer exhausts the GAL pacing window, thanks to @o-jcardenass
- Video: show the newest decoded picture even when video falls behind audio. Under load, the bundled FFmpeg decoder stops pacing before its input queue fills and makes room for recovery frames without discarding queued codec configuration.
- Connection: ignore USB version replies that started before the opening request and reject replies completed after the negotiation deadline.
- Fix legacy Android Auto Wi-Fi Direct bring-up, thanks to @luansagan-cell
- Fix(usb): match AAWireless adapters idling as 18D1:4EE1, thanks to @PashaKagan
- Allow embedding the projection activity, thanks to @codepdbh
- Feat: Send volume buttons to the phone, and add speed-dependent volume, thanks to @Megalodon-sharky
- Feat(usb): add wireless dongle display option for home screen
- Enable selected Bluetooth adapter before Native AA startup, thanks to @KingHavok
- Add "Show over lock screen": map and directions while locked, no input to the phone, thanks to @DukeShank
- Feat(home): move All Apps button to sidebar in launcher mode
- Display: reconnect in the remembered shape, and redraw instead of stretching when the screen turns, thanks to @tamer1an
- Feat(wifi): Headunit Server asks which network the phone and the unit share. On the phone's hotspot the search waits for the unit to join it, Connect over WiFi scans for the hotspot first, and the main card shows the WiFi network, band and signal; an optional automatic scan helps a slow unit join. The main button becomes a pill led by an icon
- Feat(wifi): implement staged wireless connection recovery
- NativeAA: cycle the unit's radio when pokes at a dead link keep failing, and make the dead-link cycle reachable without falsely locking out absent links, thanks to @benzntech
- Home: fix Android 4.x crash when drawing the WiFi status line, thanks to @o-jcardenass
- Hotspot: tie access point restart proof to its BSSID and detect AP interfaces before the first station joins, thanks to @andreanicoletto
- Night overlay: give the next turn more room while navigation is active, and add optional "Night overlay while locked" mode, thanks to @DukeShank
- GAL: add support for multiple protocol versions (1.6, 5.0, 5.1, 6.0, 6.1), thanks to @emotionbug
- FYT: keep the head unit's Bluetooth call bar off the projection, thanks to @o-jcardenass
- Display: pick the Android Auto layout first, then a text size, and send a density that keeps that layout, thanks to @o-jcardenass
- Native AA: rejoin with the screen off, and recover when the phone refuses the hands-free link, thanks to @tamer1an
- UI: keep fullscreen active on Android < 11 so volume overlays no longer pull down the status bar (#1257)
- UI: only show the "Do you see the Android Auto screen?" banner after renderer changes/fallbacks and auto-dismiss it after 10 seconds (#1324)
- UI: allow setting a custom system bar color with an RGB picker and automatic icon contrast, thanks to @V-Ad
- UI: add "Hide the Exit Button" setting to hide Android Auto's return-to-car arrow (`NATIVE_UI_AFFORDANCE`) on GAL 5.0+ (#1364)
- Video: retire hardware and bundled FFmpeg decoders asynchronously after their workers finish, preventing teardown races and stale-frame replay during stop or surface changes, thanks to @emotionbug
- Native AA: start a local-only hotspot on Android 8 and later, with a setting to keep the system hotspot, thanks to @o-jcardenass
- Native AA: one ordered Phones list decides which phone wakes and connects, thanks to @o-jcardenass
- Logging: keep an in-app ring buffer of recent OPENHU log lines and append it to exported logs so noisy system logcat buffers no longer lose them
- UI: use a dark default splash screen background on older Android versions without system dark mode (#808)
- Navigation: opt-in "Share navigation with apps" setting (GitHub flavor only) to send turn-by-turn broadcasts to user-selected apps, thanks to @Oleg-rit
- Keys: unified key & volume routing, new "Do nothing" keymap action, media-session key learning, declared AA keycodes, double-send fix on car keys, and steering-wheel key support for Roadrover, Dynavin, Dongfeng, Topway, Ola S1, and QF K706 units, thanks to @o-jcardenass

### 4.0.0
- New Homescreen, favorites under the card on 16:9 units, and drawer tabs for shortcuts, thanks to @andrecuellar
- Home: a separate switch for the widgets, and a panel opacity slider
- Settings: redesign the screen in Material 3 and make the accent blue, thanks to @andrecuellar
- Settings: a help button on every setting, sections ordered by use, a rail that folds to its icons, and one Bluetooth choice for Native AA
- Settings: remove the Fake Speed switch that did nothing, thanks to @teodortomas
- Wizard: test the decoder before recommending settings, thanks to @andrecuellar
- Status pill: stop saying Android Auto is starting when nothing is, thanks to @andrecuellar
- Added: Night overlay and gesture settings, with ILL+ calibration for the car_mode signal, thanks to @Anton111111
- Gestures: keep two-finger gestures off Android Auto, add edge taps, a two-finger swipe down, a dimmer and more overlay settings, thanks to @o-jcardenass and @Anton111111
- Added: Device-specific settings for Adayo (Haval) head units, thanks to @Anton111111
- Added: Scaling for the exit dialog, thanks to @Anton111111
- Automation: end the session when the charger is removed, turn the screen off and on, and connect a phone by name or MAC
- Overlay: show the head unit's battery, free memory and WiFi signal
- Native AA: connect faster
- Added: Bluetooth relay (ESP32) for Native AA, thanks to @kendrickkim
- Native AA: carry the handshake over the ZJ Bluetooth socket on Unisoc units, thanks to @justme-justus
- Native AA: support confirmed HCT Bluetooth bridges without root, thanks to @emotionbug
- WiFi Direct: detect a wedged P2P stack and offer a WiFi restart, and remember a unit that refuses every banded group, thanks to @mark-alexander-hub
- WiFi: Pause automatic searches during wireless sessions with Shizuku, thanks to @emotionbug
- Wireless: keep owned WPP channels across a projection Exit, and fix legacy Wi-Fi Direct metadata and cleanup callbacks, thanks to @emotionbug
- Hotspot: start tethering once, so auto-enable no longer tears down its own access point, thanks to @Duzttt
- Bluetooth auto-disconnect: end the session when the phone closes the held channel, thanks to @mohammed-just
- Bluetooth: open the app on units without a Bluetooth manager, and check ZBT reachability without activating the module, thanks to @emotionbug
- Bluetooth: apply XYAuto media policy automatically during wireless projection, thanks to @emotionbug
- USB: stop the permission dialog that comes back on every connect, let a plug-in leave the phone alone, and recover a lost link
- Fix(usb): Resolve dongle AOA switching
- AAP: send one version request over TCP, so a slow head unit server is not left deaf
- AAP: Keep media and navigation display updates off the receive path, and preserve frame boundaries during handshake, thanks to @emotionbug
- Video: Add H.264 support to bundled FFmpeg, reduce decoder polling and preserve recovery ownership, thanks to @emotionbug
- Projection: keep the decoder through a short cover, thanks to @andrecuellar
- Projection: fill the screen with a SurfaceView below Android 7
- Display: size Automatic DPI to the panel, and keep the widescreen layout it already had
- UI: respect system insets and refresh forced-scale projection geometry, thanks to @emotionbug
- Audio: Reduce renderer work, add independent music correction, and keep microphone foreground ownership across service starts, thanks to @emotionbug
- Audio: tap a channel's percentage to type an exact value, and raise the amplification ceiling to 250%, thanks to @teodortomas
- Android 4.x: keep GPS location resends and Self-ADB working on older versions, thanks to @emotionbug
- Fix: crash on ROMs that lack Activity.isDestroyed, and in the WiFi restart switch and the OEM app dialog on Android 4.2
- Updates: offer only a release whose APK is uploaded
- Translations: rewrite every locale against Android's own translations, and add the Wi-Fi scan screen, the Bluetooth relay screen and 17 other strings that were English only
- Logs: name captures OHU_Log_ instead of HUR_Log_, thanks to @teodortomas

### v.3.5.0
- Native AA: reconnect to a network that is still there, wake the phone over Bluetooth or the external module, bring a lost group or hotspot back after sleep, boot or ACC wake, stop advertising an address that moves, and pick, wake or hold back only for a phone that is on
- Wireless: BSSID recovery via IPv6 EUI-64, keep the station stood down mid-session, hold every automatic bring-up while the unit is asleep, and log a refused start at boot instead of crashing
- Added: Option to use Open Headunit as a launcher
- Added: Simplified Chinese 🇨🇳, Indonesian 🇮🇩, Hindi 🇮🇳, Thai 🇹🇭, European Portuguese 🇵🇹
- Connection: one attempt at a time, hold auto-connect behind settings and the pill's X, and fix the dongle's TLS handshake
- Add on-demand "Check for Updates" button
- Add FYT BLINK/DUDUAUTO module transport for Native AA thanks to @dohun0310
- Added: Apps drawer, thanks to @amp3r1
- Navigation: stop the road name from sticking after the road changes
- Self Mode: release the dummy VPN once the session is up, and start none for Android Auto 17.4 and later
- Video: no codec on a dying surface, a picture after a screen-off return in Texture mode, and a 720p fallback the phone can pick on a 2.4 GHz link
- Automation: restore the three dropped automation commands, and stop Headunit Server connects preempting each other
- Fix: crash when the USB service is missing, thanks to @muayyad-alsadi
- Added: Performance overlay with its own settings screen, choose which lines it shows
- Added: Root workaround for Android Auto 17.4+ wireless startup in the README, thanks to @mixalbl4-127
- Wireless: request low-latency Wi-Fi during projection, and keep active WPP control connections with isolated listener generations, thanks to @emotionbug
- Audio and mic: stabilize playback and AAC recovery with opt-in AAudio, honor the device's buffer minimum, smooth PCM transitions, isolate capture sessions and bound uplink flow control, thanks to @emotionbug
- Protocol and TLS: unify AAP framing and message reassembly, keep payloads across application-phase control records, and send the final ByeBye first, thanks to @emotionbug
- Connection: serialize session replacement, reconnect audio settings, cancel obsolete reconnect timers, and keep Nearby tunnels within their attempt, thanks to @emotionbug
- Video: isolate decoder workers and retire activity-owned surfaces, thanks to @emotionbug
- Floating button fixes and a connection status option, thanks to @Sesam17
- USB: recover a stale phone without a replug, keep the phone's Media audio on if you choose, and stop reconnecting when no screen comes up
- Settings: Exit in Android Auto ends the session again, Save writes only what changed, and the setup wizard sets the DPI again and asks for the vehicle type
- Updates: open the release APK itself on units below Android 5.0
- Audio: no more stutter or crackle with the Mgear Mstick4 dongle (firmware 1.9.4), thanks to @emotionbug
- Self Mode: leave the media buttons and the media widget to the phone's own player, thanks to @Duzttt
- Keymap: send letter keys to Android Auto, and give the night mode key its own entry, thanks to @Duzttt
- Home: grey out the connection buttons you did not choose, thanks to @amp3r1
- Night mode: new "Automatic (System)" option follows the system dark mode, thanks to @MohmmadQunibi
- Settings: Enter saves a text dialog when the keyboard covers its buttons, thanks to @mohammed-just
- DPI: fix the reduced Android Auto layout on small screens

### v.3.4.0
- USB: connect non-Pixel phones without fighting a fast-reverting dongle
- Feat/automation command surface
- Video-Fit and ultrawide touch enhancements with dynamic scaling and rework all the options, thanks to @o-jardenass and @Sesam17
- Several enhancements for native mode, thanks to @o-jardenass
- Added darkmode for splashscreen
- Added ADB-Server to disable/close OEM apps like Zlink, Autokit etc. to reduce conflicts with OpenHU
- Added Support for BYD Steering wheel keys, thanks to @nicoruy
- Added floating Exit Button, thanks to @Sesan17
- Added Log to clipboard, thanks to @peter9811
- Native for External BT's + Connection Status pill + AAC improvements to @o-jardenass
- Moved Ui-Scale to theming
- Native AA: say when the unit's WiFi radio is off instead of retrying in silence
- Fix: Endless Loop in Permission Requests.
- Give Video its own transport thread
- Stop old Android promising what it cannot do
- Measure and size the audio sink

### v.3.3.1
- Added: Option to auto-resume media playback on quick reconnect if music was playing before disconnect
- Fixed: Errors shown in playconsole
- Big Improvements to native mode. Huge Thanks to @o-jcardenass for this!

### v.3.3.0
- Begin for theming of the App.
- Refactor WiFi-Code from AapService into their own classes for better maintenance, thanks to @MrEAlderson
- Refactor Self-Mode and USB-Mode from AapService into their own classes for better maintenance, thanks to @MrEAlderson
- Refactor Audio and Video Code from AapService into their own classes for better maintenance, thanks to @o-jcardenass
- USB-Blacklist Filter to prevent the app from asking for non Android phones
- Added: Option to disable the clock, thanks to @MrEAlderson
- Added: French translation 🇫🇷 thanks to @phiDu-fr
- Fix/session lifecycle and video concealment
- Video: pace the transport thread instead of shedding reference frames
- UI: a destroyed activity stops listening, and a recycled row keeps its subtitle
- Fix Android 4 Problems
- Fix Orientation issues
- Several Native Mode fixes and enhancements
- Mic: fix the uplink, and let the phone keep the microphone
- Fix: Close keyboard that stays open on older Android versions to prevent layout issues
- Per-channel audio stream selection, thanks to @nicoruy
- Added Android Auto 17.4 Notice for users, who don't know why their wireless setup broke
- Clean Up Dark Mode and Theming Option confusions
- Fix: Projection dies when a Bluetooth keyboard connects or disconnects

### v.3.2.6
- Fix settings UI crash and dpi input on older Android devices
- Fix video artifacts
- Fixing wireless stack where failures stay broken until restart
- Bringing back old style USB List
- Fix broken theme after import: Reapply Theme selection after Settings import
- Make HUD Mode for apply for the whole app

### v.3.2.5
- Fix black screen after backgrounding, and the washed-out picture a dropped frame leaves
- Fix headunit server socket leak
- Car GPS: deliver the head unit's fix when the phone asks, and keep it flowing

### v.3.2.4
- Fix: Video and audio never catch up after a wireless link stall, thanks to @o-jcardenass
- Fix: Native AA wake poke takes down the head unit's own hands-free link, thanks to @o-jcardenass
- Stop the setup wizard from overwriting the reported manufacturer, thanks to @o-jcardenass
- Added: Let the Bluetooth side keep the media buttons,  thanks to @o-jcardenass

### v.3.2.3
- Adding custom log location (App folder or Download folder)
- additional fixing for the fps/freeze problems. Thanks to @o-jcardenass and @andrecuellar for helping
- Fix/hotspot unreadable config
- NativeAA: show when a P2P group that lands on channel 12 or 13

### v.3.2.2
- Fixing location jumping, especially on lower speeds
- Fixing screen flicker again in video decoder
- Fix/video throughput telemetry and keyframe lockout, thanks to @o-jcardenass
- Fix Steering Wheel Buttons not working anymore
- added new native mode without WiFi-Direct creation, thanks to @o-jcardenass

### v.3.2.1
- Fixing new welcome screen, thanks to @andrecuellar
- Fixing HW decoding on kitkat thanks to @o-jcardenass
- Fixing 2 Fatal errors shown in play console
- fix: move mic timestamp inside encrypted payload (byte 4), thanks to @bruno303
- making native mode work better and on more devices, thanks to @o-jcardenass

### v.3.2.0
- Don't grab audio focus on connect in dynamic mode, thanks to @bnayahu
- Acquire transient audio focus while AA audio plays, thanks to @bnayahu
- Add GitHub Actions CI (build + unit tests), thanks to @bnayahu
- Fix picture stuck if used within DUDU's PiP, thanks to @MrEAlderson
- Fix(wifi): use public API for frequency, thanks to @DerTeufel
- Added pixel aspect ratio setting, thanks to @axel92b
- Added more audio features to gain audio focus and work with dsp headunits as setting
- Added display over other apps permission for better compatibility with some headunits, espacially with self mode
- Fix transport get stucked on multiple reconnects, thanks to @notathf
- Add car keys support for FYT headunits, thanks to @MrEAlderson
- Added Option to flip projection horizontal for Headup-Displays
- Recover automatically from post-first-frame video display stalls, thanks to @andrecuellar
- Settings and Onboarding Wizard redesign for better usability, thanks to @andrecuellar
- Fixing mulitiple WiFi-Direct and Native AA connection issues, thanks to @o-jcardenass, @andrecuellar and @notathf
- Various fixes PR, thanks to @MrEAlderson
- Selfmode on AA 17.4 now connects to the headunit dev server or opens the AA settings to start it
- Rename the app to Open Headunit because of confusion with Headunit Reloaded (HUR)

### v.3.1.1
- Reduce pressure on sensor events like night and gps and start/stop these events in onConnected, onDisconnect and onDestroy
- Merged ffmpeg PR #625 by @mmwtl. This added ffmpeg software decoder for h265, which old devives could benefit a lot. Thank you!
- Wi-Fi Direct changes. Prevent duplicate start, graceful resets, cleaned up stale groups
- Remove Automatic Play Integrity Checks, so Playstore won't check the license and link to the playstore in headunits
- Added manual bssid for native Mode. This should help for users where the bssid is hidden for the app, thanks to @rakshan-kumr
- Added immediately network scan with wifi connection, thanks to @MrEAlderson for the PR

### v.3.1.0
- Added libusb as alternative to the native usb stack for better compatibility with some devices
- Fixed Layout in Portrait Mode in nearly square devices
- Added Scale Slider for loading screen media

### v.3.0.1
- Fixed: App Exit on Disconnect
- Enhanced: USB Workflow. This will hopefully eliminate some random usb disconnects
- Fixed keyboard input on Android < 6 Devices
- Enhanced Wi-Fi Direct-Mode
- Added: Bundled FFmpeg HEVC decoder with decoder source setting and FPS/performance overlay
- Enhanced: HEVC GLES/YUV rendering latency, audio buffering, and Wi-Fi Direct fallback reliability
- Enhanced File Selector for some devices
- Fixed some fatal errors, showing in play console

### v.3.0.0
- Added: Custom loading screen (image/GIF/video), thanks to @andrecuellar
- Added: Settings-Reset Button, if you mess up something in the settings, you can now reset them to default
- Removed: Old deprecated ssl library written in C-Code for better maintenance, stability and smaller file sizes
- Added: Direct Logging to file without logcat, thanks to @Anton111111
- try to fix connection lost on carrier lost again
- keep usb disconnection for 8s alive, for maybe restarts of usb dongles
- Implement car headlight signal mode (ILL+) for night theme management, thanks to @minhtuanact
- Added settings export and import functionality with backup options, thanks to @JanRi3D
- Added whitelist to usb connection for not interrupting with iPhones and other usb devices
- Added QR Code for easy connection with wireless helper
- Fixed: BT auto-connect dragging phone into wireless flow during USB session, thanks to @andrecuellar
- Persist Auto-Optimize wizard settings synchronously, thanks to @andrecuellar
- Added ability to swipe with two fingers from the right side to switch fullscreen mode and Normal (all bars) mode, thanks to @Anton111111
- Improved: usb button auto connect, thanks to @bezprobeloff
- Catched an fatal error listed in the play console
- Fixed: Audio Stutter on some devices since 2.1.1
- Fixed: USB device list duplicates and Android Auto projection launch on Android 10+, thanks to @jeancarloscc
- Enhanced: Google Nearby. It was buggy with 2 FPS video
- Fixed: Navigation Button mapping now working

### v.2.3.1
- Fixed a connection lost on for example borders
- Binding socket to Wi-Fi network if available to prevent connection drops on carrier lost
- Added Static Audio Focus Toggle to prevent audio focus loss on some devices
- Fixing samsung routines and modes
- Fixing wrong orientation on start if holding the phone wrong. Now uses the orientation from settings
- Fixing usb errors with AAwireless Dongles
- Added Audio Mixer to mix different audio tracks, thanks to @jeffdapaz for the idea
- Added Autostart on BT for multiple devices
- Fixed Microphone input source was wrong mapped
- Added Vietnamese translation 🇻🇳 thanks to @minhtuanact
- Merged PR #549 - implement back key routing and add keymap for back key, thanks to @JanRi3D

### v.2.3.0
- Added some new buttons for keymap
- Fixed 3 Fatal errors
- Fixed video decoder settings for allwinner devices
- Added new navigation intents
- Included PR #456
- Added new "Autostart on WiFi" Setting #324
- Fixed empty bssid on native AA. Should now work on more devices
- Fixed a new fatal with media sessions
- Readded fullscreen overlays system icons #351
- Remap Enter (66) to Dpad Center (23) for Rotary Knob #459
- Debounce multiple key events if key event is the same in 100ms #465
- Moved Mic settings to own fragment and added 3 new options for the new mic enhancement from version 2.2.2, which defaults to off for better compatibility
- Merged PR #481 - Apply MediaTek 60fps and audio optimizations, thanks to @mrkontrast-coder
- Some rewrite of the AudioTrackWrapper, to enhance stability and minimize stutters
- Merged PR #490 - Add UI scale settings, thanks to @Anton111111
- Merged PR #502 - Navigation Broadcast Updates. Thanks to @Bastel2020

### v.2.2.2
- Fixed: Exit on disconnect now stops the carmode too
- Fixed: Exit intent not closing the app
- Fixed: Orientation not working great on app switch, if you have "auto or sensor" enabled
- Again: Steering Wheel and Keymapping got some changes, maybe this will work on more devices
- Extend mic debugging and add NoiseSuppressor, AutomaticGainControl and AcousticEchoCanceler for better voice quality
- Fixed an issue where the Android USB system prompt wouldn't appear for phones. The prompt is now enabled by default and can be separately disabled for USB thumb drives. It calls "Listen for USB Devices" setting and it decouples the system USB prompt from the Auto-Start behavior. This will bring back the old functionality for all and can be disabled for those who are annoyed of the popup for non Android Auto devices
- Fixed: Rescale and UpdateUI if the useable area differs from the one negiotated. This happens on devices which lie about their navbars.
- Add separate audio streams setting and update related functionality thanks to @Anton111111
- Fixed: Auto-Night mode over 3 hours of in the UK and other countries, thanks to @BinarySimple17
- Enhanced: When audio sink is off, the app no longer tries to get media focus at all

### v.2.2.1
- **Fixed a fatal error in UBS conncetions since 2.2.0. This is important so releasing this version while not fixing all planned issues**
- Google Nearby Connection is now auto connecting if auto connect is enabled
- UI: Added Error Message for Android 10 and below for selfmode
- New Approach for scaling and touch to prevent offset
- Fixing App appears multiple times in App-Drawer
- Fixing Routines and intents not working

### v.2.2.0
- Added: Native AA. 🎉  Warning! This will only work on a limited amount of headunits! Most Android devices do not support connecting 2 Android devices via Bluetooth which is essential for this to work.
- Added: Google Nearby Support as connection method. Needs Wireless Helper 1.6.0 or later
- Added: Pip-Support
- Added: 4K in select
- Try to fix connection problems on WiFi
- Added: Intent and routine for starting the app directly to self mode
- Added: Force Scale Option for older devices on surface view
- Added: New Immersive Fullscreen with avoided notch area. This should fix problems for eg. Pixel Phones
- Enhanced: Video Decoder Error Handling
- Added: 2 new WiFi-Options for a WiFi-Direct. Thanks to @andrecuellar
- Added Japanese language 🇯🇵 thanks to @mattyann87
- Enhanced: Media Session Announcement. Thanks to @irwanrhmn
- New App-Icon without text for better visibility
- Fixed: USB modal appearing for non-Android Auto devices thanks to @andrecuellar
- Added: Create configurable audio queue and audio buffer in settings thanks to @irwanrhmn

### v.2.1.1
- Fixed: Layout crash on Android 4.2
- Added: Enable Hotspot option. Note: This will not work on every device. Especially after Android 13!
- Added: Fake VPN Handler for new Android Auto in offline mode. It is no longer possible to send a network to AA, so we need this hack, if your device is offline
- Enhanced: Audio-Focus is now more aggressive to hopefully fix the audio is not coming from my tablet/headunit errors
- Added: Auto-Boot Functionality. Thanks to @andrecuellar

### v.2.1.0
- Fixed: Exit Intent not working. Thanks to benyjr
- Added: Rotary Support
- Fixed: Crash in Android < 5
- Fixed: Double Button fire and enter/knob click as dpad center mapping
- Enhanced: Android Auto start for selfmode now tries all methods always and catches errors
- Fixed: Auto start, connection lost overlay, toasts and API17 Bluetooth crash. thanks to @andrecuellar
- Added: Exit App on disconnect feature/setting thanks to @Tilak-03 and @andrecuellar
- Enhanced: Wi-Fi Setting redirect is gone. Now only a toast message
- Fixed: styling errors

### v.2.0.2
- Fixed: 60FPS never applied
- Fixed: SSL Handshake fix for truncated messages
- Added: dark mode and xtreme dark mode setting for the app itself thanks to @andrecuellar!
- Removed: App category="maps" so nav buttons recognize the app again
- Fixed: Multiple Button Events and double/tripple skips
- Fixed: USB Permission Request thanks to @Bastel2020
- Added: Setting for Disable stretch to fit. This will fix  wrong rendering on some devices @thanks to tsabaia
- Fixed: Touch screen accuracy when not in full screen mode for older devices
- Fixed: Big Icon-Button on main screen when the dpi is small and the screen is wide

### v.2.0.1
- Fixed: Multiple volume sliders appearing on modern devices (Pixel 9 fix)
- Added: Support for Media Button emulation (SWC improvement for MacroDroid etc.)
- Added: App shortcut and deep link for full app exit (headunit://exit)
- Added: Improved Wi-Fi Direct reliability with recursive discovery and ping handoff
- Added: Romanian translation 🇷🇴, thanks to @LeeWiu
- Merged PR #189: Adding navigation message handling, thanks to @Bastel2020
- Merged PR #215: Fix USB reconnect race and stale dongle data after AA exit, thanks to @andrecuellar
- Merged PR #205: Fix wireless dongle disconnect on network changes, thanks to @andrecuellar
- Merged PR #216: Add Bluetooth SCO microphone support, thanks to tgigli

### v.2.0.0
- Added Wi-Fi Direct (P2P): Support. Connect your phone to the headunit without a shared network or hotspot. The headunit now automatically becomes visible as a P2P peer.
- Refactored Connection Core: Complete rewrite of the internal connection handling using the new **CommManager**. Improved stability, faster handshakes, and better coroutine integration.
- Enhanced Fullscreen Logic: Choose between "Immersive" (hide all), "Status Only" (keep navigation bars), or "None". Improved compatibility for devices where buttons were previously obscured.
- Added Auto-Optimization Wizard: Automatically recommends the best Resolution, DPI, and Codec for your specific hardware.
- Added Early MediaSession Initialization: Fixes audio routing issues where the phone would sometimes play sound through its own speakers instead of the headunit.
- Added New Logging System: Integrated log level control and file capture for easier debugging.
- **IMPORTANT** Fixing Android Auto 16.4 intents for selfmode. In Wireless Helper too. Please update to 1.2.0

### v.1.15.1
- New Feature: Added Auto-Optimization Wizard to automatically find the best Resolution, DPI, and Codec settings for your hardware.
- Bugfix: Fixed Self Mode failing to start in offline/hotspot scenarios (Network ID 0 fix).
- Bugfix: Improved Audio Routing. The phone is now more likely to route audio to the headunit immediately upon connection by using an early-initialized MediaSession with remote playback metadata.
- Bugfix: Fixed GPS Speed calculation. Speeds were previously doubled due to an incorrect unit conversion (knots instead of mm/s).
- UI: Improved Settings readability on small screens by allowing multi-line descriptions.

### v.1.15.0
- Added arabic language thanks to A5H0
- Added new intent for setting day/night mode for maps
- Added new window flags for older devices to finally fix fullscreen issues
- Added new intents to make the headunit recognize the app as navigation app
- Added LegacyOptimizer which will handle things directly and faster for single core cpus. Should improve the performance on Android 4.1 - 4.4 Devices
- Fixed BT Permission Bug
- Changed the Twilight-Calculator for better switch to day/night on auto mode to prevent to bright display
- Added more mediasession logic to gain audio focus and audio routing
- Merged Retry Button on connect screen, thanks to @andrecuellar
- Merged auto connect usb feature, thanks to @andrecuellar

### v.1.14.3
- New Feature: Added **App Shortcuts** for quick Connect/Disconnect. Now compatible with Samsung Modes & Routines.
- New Feature: Registered OpenHU as an official system navigation provider (Category: Maps).
- Improvement: Added `headunit://disconnect` intent for remote session termination.
- Fixed: Resolved potential app freezes during long-running sessions by optimizing memory hygiene and FIFO handling.
- Compatibility: Improved support for Amazon Fire Tablets and devices without GPS hardware by marking hardware features as optional.

### v.1.14.2
- Bugfix: Resolved `SuperNotCalledException` crash in MainActivity.
- Bugfix: Notification and Exit Button do not close the app
- Improvement: Removed old legacy Invisible Bluetooth Setting to prevent Bluetooth from start on the whole time
- Localization: Corrected "Version" translations in multiple languages.

### v.1.14.1
- Improvement: Integrated USB Auto-Connect into "Auto-Connect Last Session". App now behaves like a native headunit and connects automatically on startup or USB plug-in.
- New Feature: Added USB Soft-Reset logic. Automatic recovery from USB "stalls" without needing to replug the cable.
- Major Improvement: Audio focus and routing overhaul. Added `MediaSession` support and immediate focus response to phone. Fixes issues where background apps on the tablet would block Android Auto audio.
- Improvement: Robust Task Switching. Leaving the app via Home button or clicking the Launcher icon no longer breaks the connection. Music continues in background, and clicking the icon/notification correctly returns to the projection.
- New Feature: Enhanced Key Debugger ("Key-Sniffer"). Prominent display of all key events, including special characters (ö, ü, ß) and proprietary steering wheel intents (MTC, FYT).
- New Feature: Official Navigation App Registration. OpenHU is now recognized as a navigation provider (`geo:`, `google.navigation:`, `android.intent.action.NAVIGATE`). Compatible with hardware "NAV" buttons.
- Bugfix: Removed redundant "Already connected" and "Reconnection required" alerts for a smoother user experience.
- Localization: All new strings translated into 10 languages.

### v.1.14.0
- Added Separate volume setting #91
- Added Auto-Start on Bluetooth Option
- Merged PR #134 - Fixing Connection on Mediathek Headunits
- Merged PR #131 - Fixes SystemUI on < Android 6 Devices
- Merged PR #127 - Fixing Audio Truncation

### v.1.13.3
- Fixed Screen Issues on Android 4 with header and navigations #114
- Fixed Night-Mode Bug #116
- Merged several PR for better Language Handling with a new language selector. Thanks to @andrecuellar

### v.1.13.2
- Fixed margins now working for devices prior Android 5 Lollipop
- Fixing warnings
- Fixing broken colors on mixed daynight values
- Fixed a bug where a message is bigger than thought after about 20 minutes and connections closes

### v.1.13.1
- Fixed Custom Insets Dialog with a Scrollview
- Fixed 4 app crashes listed in play console
- Fixed 2 warnings in play console for edge-to-edge display
- Fixed a race condition in ssl read/write
- Preventing disconnect if just one package was broken/corrupt in ssl transfer

### v.1.13.0
- Improvement: USB stability overhaul (implemented 16KB internal buffer)
- New Feature: Custom Insets (Margins) setting with live preview
- Fixed: Video decoder blackscreen on some AI-Boxes (H.264 NAL padding)
- Fixed: UI focus issues in Settings causing system bars to reappear
- Fixed: Native SIGABRT crashes during reconnection
- Cleaned up Debug settings

### v.1.12.0
- Major Improvement: Wireless Connectivity overhaul (Socket Reuse, better Handshake)
- New Feature: Wireless Mode Switch (Manual, Auto-Scan, Wireless Helper Support)
- Added: Support for Wireless Helper companion app
- Fixed: Android 15 (16KB page size) compatibility for native libraries

### v.1.11.1
- Improvement: 1440p and h265 are now checked both. Some old devices have more than 1080p but no h265 support and android auto crashes with Error 11
- Fixed bug in Kitkat Devices on search for wireless devices
- Merged PR #94 - Fixed blurry icon. Thanks to @nicoruy
- Merged PR #95 - Make Settings own View to apply directly. Thanks to @nicoruy

### v.1.11.0
- New Feature: Advanced Night Mode (Light Sensor, Screen Brightness, separate thresholds, manual time)
- Improvement: Audio Stuttering fixed (Optimized ACK handling)
- Improvement: USB Reconnection stability (Added "Reconnection Required" dialog for stuck sessions)
- Improvement: WiFi Discovery (Added Multi-Interface Scan and NSD/mDNS support)
- New Feature: Enhanced Service Notification (Reduced noise, added Exit button)
- Added: Spanish translation 🇪🇸 thanks to @andrecuellar
- Added: Ukraine translation 🇺🇦 thanks to welshi32
- Bugfix: Non-Fullscreen View was stretched, touch could be off
- Bugfix: Wifi with Headunit Server now works with hotspot

### v.1.10.4
- Added: Dutch translation 🇳🇱 thanks to safariking
- Several black screen and connection error enhancements
- Bugfix: Crash in Background if not started as foreground service

### v.1.10.3
- Bugfix: Force Software Decoder wasn't getting always the sw decoder
- Added: Russian translation 🇷🇺 thanks to @prostozema
- Enhancement: Fixing small issues in the video-decoder which should help lower spec devices to render properly (but act a little bit slower perhaps)

### v.1.10.2
- Bugfix - Button Mapping ignored #71
- New Feature: Screen-Orientation Feature to lock to a certain orientation (Landscape/Portrait) #69 thanks to @JanRi3D
- Enhancement: SSL will now attempt multiple times and not break instantly thanks to @MicaelJarniac
- Added: Chinese(Traditional) translation 🇹🇼 thanks to @GazCore
- Added: Polish translation 🇵🇱 thanks to @Kacper1263
- Added: Czech translation 🇨🇿 thanks to @teodortomas
- Fixed brazilian portuguese folder name

### v.1.10.1
- Bugfix: Added missing 3 Byte startcode which stops some devices to start the projection
- Added PR #68 - Fix Wifi Direct detection thanks to @rakshan-kumr
- Added PR #67 - Brazilian Portuguese translation 🇧🇷 thanks to @MicaelJarniac
- Added PR #66 - Add conscrypt to fix error 7 on lower Android versions 🚀, thanks to @JanRi3D
- The old jni files and c code can maybe be removed when PR #66 is performing great. So we can get rid of that again :)

### v.1.10.0
- New Feature: Portrait Mode Support (Dashboard & Projection) with smart resolution scaling Known Bug is, that map is unresponsive to touch. That is in all HU apps
- New Feature: Redesigned Keymap Screen (easier configuration)
- New Feature: Right Hand side driving setting (#63)
- New Feature: Auto-Connect last session (Thanks to @JanRi3D) (#21)
- New Feature: Auto-Selfmode if enabled in settings
- New Feature: Allow sideloaded apps (#57)
- Localization: Added German Translation 🇩🇪 Other translations are highly appreciated
- Improvement: TextureView is now the default renderer (better compatibility for most devices)
- Improvement: Fixed Dashboard layout rotation
- Rewrite: Completly Rewrite the Video-Decoder as it was undebuggable. Removed the async mode and more

### v.1.9.0
- New Feature: GLES20 Video Renderer (Fixes black screen/artifacts/scaling on older Head Units)
- New Feature: In-App Log Export (Save to file/Share) for easier debugging
- Improvement: Audio Sink Logic fixed (System Audio always advertised) -> Fixes black screen when Audio Sink is disabled
- Improvement: Video Decoder optimized for legacy devices (Buffer size adjustments, Overflow handling)
- Hopefully Fix: Audio Stuttering resolved (Buffer/Queue logic reverted to stable state)
- Fix: Video Fragmentation on some devices (Support for split frames/Offset 2 headers)
- Fix: Crash on Android 5.1 (NoSuchMethodError)
- Fix: Audio-Sink disable not working
- UI: Consistent Dialog Theme (Teal/Rounded) and improved list buttons
- Compatibility: Verified support for Android 4.1+ (minSdk 16)
- Compatibility: Bring back native SSL Support (JNI) for better performance on older devices (Toggle in Debug Settings)

### v.1.7.0
- Added WiFi Network Discovery (Port Scan) with Auto-Connect
- Added Intent Support (`headunit://connect?ip=...`) for automation
- Added Wifi-Launcher Support with new setting
- Updated README

### v.1.6.3
- Added mandatory Safety Disclaimer on first start
- Improved audio stability and fixed stuttering issues
- Enhanced full-screen stability with transparent system bars
- Fixed WiFi disconnection synchronization issues (ByeBye request)
- General UI and stability improvements

### v.1.6.2
- Fixed critical screen flickering during startup and fullscreen transitions
- Resolved video decoder freezing issues on tablets and older devices
- Improved system bar handling for a more stable projection experience

### v.1.6.1
- Added "About" page with version info, changelog, and license
- Added "Force Legacy Decoder" (synchronous mode) setting to fix issues on some devices (e.g., Mediatek)
- Improved surface handling to prevent crashes on decoder reconfiguration
- Fixed "Unsaved changes" dialog in settings
- Updated UI with consistent back arrows and theming
- Fixed black screen issues on some devices by optimizing decoder initialization

### v.1.6.0
- Fixed the selfmode not working outside the wifi bug
- Redesign of App, Look and feel with modern Material 3
- Better Settings
- Huge Android Auto Protocol Updates
- Clicking Exit in Android Auto now closes the projection

### v.1.5.0
- Complete Rewrite of the Video decoder for better Video-Performance
- Updated Android-Auto Protocol with the latest available codecs (h265 for example)
- Added 1440p Video-Option(Note this only works with h265!)
- Added FPS-Setting
- Added Codec-Setting
- Added Force to Use Software decoder Setting
- Merged the Android Native SSL Library and get rid of the old jni files

### v.1.4.1
- Fixing Touch-Events for devices with higher resolutions
- Removing file-log and logging is only enabled if debug is on

### v.1.4.0
- Added Selfmode
- Better Close App

### v.1.3.0
- Changed the Settings Layout Look and feel
- Added DPI Option
- Added full screen option
- Fixing Keymap Changes and button recognition

### v.1.2.1 - Resolution enhancement
- Just a minor enhancement for the resolution. Not yet perfect in my opinion but better than before
- The is the last release for this year. Happy Holidays to all and a happy new year

### v.1.2.0 - Bugfix Release
- Added Exit button to app
- Added resolution settings back for better compatibility with different screen sizes
- Added Option for which texture to use. Some devices perform better on SurfaceView, some on TextureView
- Fixed keymapping
- Fixed a lot of color issues
- Fixed a bug where the app crashed on startup on some devices
- Fixed Layout on wider screens
- Some rewrite, and small bugfixes

### v1.1.0 - New Design
- Changed the basic design to a modern look and bigger buttons
- Hopefully fixed audio-stutters with audio thread and some logs
- Removed some deprecations

### v1.0.0 - Initial Revived Release
- Updated dependencies to latest versions.
- Improved compatibility with newer Android versions.
- Added Multitouch-Support
- Some sort of wireless support with Headunit-Server on Phone
