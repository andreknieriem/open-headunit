# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

Open Headunit turns an Android tablet or head unit into an Android Auto receiver, with experimental Apple CarPlay. It is Kotlin with JNI C/C++ under `app/src/main/cpp`. Two Gradle modules: `:app`, and `:contract` (the Intent contract shared with companion apps).

## Commands

Toolchain: JDK 21 (what CI uses), Android SDK with NDK `29.0.14206865` and CMake `3.22.1` (pinned in `app/build.gradle.kts`).

```bash
./gradlew :app:assembleGithubDebug                 # the build CI runs
./gradlew :app:testGithubDebugUnitTest             # all JVM unit tests (~6,800, about 2 min)
./gradlew :app:testGithubDebugUnitTest --tests "com.andrerinas.openheadunit.connection.ConnectionPriorityPolicyTest"
./gradlew :app:testGithubDebugUnitTest --tests "*ConnectionPriorityPolicyTest.USB preempts a wireless handshake"
./gradlew :app:lintGithubDebug -PlintGate          # the lint checks that fail CI
./gradlew :app:assemblePlaystoreDebug              # not built by CI; run it when touching a flavor seam

# Host harnesses. Gradle does not run them; run the unit tests first, they reuse its Kotlin cache.
python3 app/src/test/host-connection/run.py        # connection lifecycle (runs in CI)
python3 app/src/test/host-audio/run.py             # audio owner paths (local only)
```

Regenerate protobuf Java after editing any `.proto`, with protoc **25.1** exactly, in the same commit. `app/src/main/proto/gen.sh` has a maintainer's local path hard-coded, so run protoc directly:

```bash
cd app/src/main/proto && for f in *.proto; do protoc "$f" --java_out=../java/; done
```

Release artifacts (all four, signed) come from `tools/build_release.sh`.

Run the narrowest check that covers a change, and say which checks were not run. Keep a PR to one topic and state how it was tested (`CONTRIBUTING.md`).

## What CI enforces beyond compile and tests

See `.github/workflows/README.md` for detail. The gates that surprise:

- **Lint gate** (`-PlintGate`): `NewApi`/`InlinedApi` against minSdk 16, format string mismatches across locales, and the Android 12 to 14 crash checks (receiver and `PendingIntent` flags, Bluetooth permissions, foreground service types). Existing findings are in `app/lint-baseline-gate.xml`.
- **Dex API check**: `.github/scripts/dex-api-check.py` fails on a `java.*` call newer than API 16 that `app/dex-api-baseline.txt` does not list. Lint misses these on Kotlin collection types.
- **Emulator start-up** on API 16, 19, 21 and 23. Robolectric only runs API 23 and up, so this is the only coverage of the old levels.
- **Protobuf drift**: regenerates with protoc 25.1 and fails on any diff.
- **Workflow lint**: `actionlint` and `zizmor` on `.github/workflows`.

## Architecture

All app code is under `app/src/main/java/com/andrerinas/openheadunit/`.

### Process wiring

`App` builds one `AppComponent`, a hand-written service locator reached with `App.provide(context)`. It holds the process singletons: `Settings`, `CommManager`, `VideoDecoder`, `AudioDecoder`. `AppComponent` reads credential-encrypted settings, so nothing may touch it before the user unlocks (Direct Boot). Receivers that run at locked boot (`app/BootCompleteReceiver`, `app/UsbAttachedActivity`) read copies that `Settings.sync*ToDeviceStorage` mirrors into device-protected storage; a setting they need must be mirrored there.

### Android Auto session

- `aap/AapService` is the foreground service and orchestrator: USB attach, wireless launchers, `WirelessServer`, notification, media session.
- `connection/ConnectionArbiter` allows one connection attempt in flight. USB, a user's connect and the wireless stack claim it by tier (`ConnectionPriorityPolicy`); a CarPlay session blocks Android Auto through it.
- `connection/CommManager` owns the physical link (`connection/projection/ProjectionConnection`: USB accessory, libusb, or socket) and the protocol layer (`AapTransport`). Its `connectionState` StateFlow is the source of truth: `Disconnected → Connecting → Connected → StartingTransport → HandshakeComplete → TransportStarted`. The service, the projection activity and the UI observe it; they are not called imperatively. `Disconnected` and `Error` are deliberately not data classes, so a repeat still emits.
- `aap/AapTransport` is the message pump: Send, Poll and Video threads (plus VideoAux for a second screen), TLS through `AapSslContext`, and GAL version negotiation. `AapMessageHandlerType` routes each channel to `AapControl`, `AapAudio`, `AapVideo`, `AapNavigation` and media playback.
- `aap/protocol/proto` is generated Java from `app/src/main/proto`; `aap/protocol/messages` holds the Kotlin builders for outbound messages.
- `decoder/video/VideoDecoder` decodes H.264/H.265 through MediaCodec or the bundled FFmpeg backend (`hur_soft_video`). `view/` has the SurfaceView, TextureView and GLES outputs behind `IProjectionView`. `decoder/audio` has the AudioTrack and AAudio outputs, the mixer and the microphone path.
- `aap/AapProjectionActivity` shows the picture; touches and keys go through `input/` to `CommManager.send*`.

### Connection routes (`connection/`)

- `usb/`: attach, permission and accessory-mode switching.
- `wifi/`: `WifiLauncherMode` picks one `WifiLauncher` (Manual, Auto, Helper, Native). `wifi/modes/nativeaa` is native wireless Android Auto: a Bluetooth handshake, then Wi-Fi Direct or a hotspot, with one subpackage per vendor Bluetooth module (`zbt`, `zjsocket`, `blink`, `hct`, `suding`, `esp32`). `wifi/server/WirelessServer` accepts phones dialling port 5288; the phone's own Headunit Server listens on 5277.
- `self/`: Self Mode, which starts Android Auto on the same device.
- `carplaybox/` (USB CarPlay dongle) and `carplaynative/` (usbmux, iAP2, lockdown, AirPlay, and a userspace IPv6 stack over CDC-NCM) run their own sessions and activities, separate from the Android Auto transport.
- `carkey/`, `phonecall/`, `bluetooth/xyauto`: vendor head unit integrations (FYT, BYD, Dongfeng and others).

### The `*Policy` pattern

Decisions live in pure Kotlin `*Policy` objects (over 300), each with a `*PolicyTest` under `app/src/test/`. Services and managers hold the threads, sockets and Android calls, and ask a policy what to do. Put new decision logic in a policy with a JVM test, not inline in `AapService` or a fragment.

### Flavors

`github` (minSdk 16, every feature) and `playstore` (minSdk 21, Play policy limits). A feature Play does not allow sits behind a flavor seam: an object with the same name and signatures in both `app/src/github/java` and `app/src/playstore/java` (`utils/VpnControl`, `NavigationShareControl`, `ReportStoppedControl`). Code in `main` asks `isAvailable()` first and takes string resource IDs from the seam, because the strings exist only in `app/src/github/res`. Change both copies together; CI compiles only `github`. Permissions and components Play restricts go in `app/src/github/AndroidManifest.xml`, not the main manifest.

The `applicationId` is `com.andrerinas.headunitrevived` (the original store listing) while the namespace and package are `com.andrerinas.openheadunit`. This is deliberate.

### Settings

`utils/Settings.kt` wraps SharedPreferences. The settings screen edits a `main/SettingsPendingCopy` and writes on Save; `utils/SettingsBackupManager` lists the keys that export, import and reset cover. A new preference goes in each that applies, or backup and restore drift.

### Strings

There are 25 translated locales. `StringLocaleCoverageTest` fails when a translatable string, array or plural in `values/strings.xml` is missing from any locale, in `main` and in the `github` flavor's resources. A new string needs an entry in every `values-<locale>/strings.xml`, or `translatable="false"`.

## minSdk 16 rules

- Guard any API above 16 with `Build.VERSION.SDK_INT` at the call site. Lint does not follow a helper unless it carries `@ChecksSdkIntAtLeast`.
- Core library desugaring is on, so `java.time`, `removeIf` and `Map.forEach` are safe. Other newer `java.*` members are not, and the dex API check catches them.
- AndroidX versions are pinned to the last releases that support minSdk 16 (for example fragment 1.6.2). Do not bump them.
- Vector icons in layouts use `app:srcCompat`, not `android:src` (`LayoutVectorAttributeTest`).

## Tests

- JUnit 4 with mockito-kotlin, and Robolectric where real Android classes are needed. Tests run with `app/` as the working directory, and several read production sources and resources by relative path (`src/main/...`).
- The host harnesses extract production methods by exact declaration name and compile them against doubles. Renaming or removing an extracted member of `AapService`, `CommManager` or the audio owners breaks the harness, and Gradle alone will not show it. Update the fixture in the same change.
- There are no instrumented tests.

## Changelog

User-visible changes get a bullet under the current version heading in `CHANGELOG.md`, in the form `Area: what changed (#issue)`. The file is packaged into the APK and shown on the About screen.
