# Open Headunit

<a href='https://play.google.com/store/apps/details?id=com.andrerinas.headunitrevived'><img alt='Get it on Google Play' src='https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png' width="200"/></a>
<a href='http://www.amazon.com/gp/mas/dl/android?p=com.andrerinas.headunitrevived'><img alt='Available at Amazon Appstore' src='https://images-na.ssl-images-amazon.com/images/G/01/mobile-apps/devportal2/res/images/amazon-appstore-badge-english-black.png' width="200"/></a>

<p align="center">
    <img src="https://github.com/user-attachments/assets/579b7b03-23e0-4eda-a05d-c51d28a72113"
    alt="Headunit Logo"
    height="200">
</p>

<p align="center">
    <a href="https://github.com/andreknieriem/open-headunit/releases"><img alt="GitHub Downloads" src="https://img.shields.io/github/downloads/andreknieriem/open-headunit/total?style=for-the-badge&logo=github&label=GitHub%20Downloads"></a>
    <a href="https://github.com/andreknieriem/open-headunit/releases/latest"><img alt="Latest Release" src="https://img.shields.io/github/v/release/andreknieriem/open-headunit?style=for-the-badge&label=Latest%20Release"></a>
</p>

Open Headunit is an Android app that allows you to turn your Android tablet or phone into an Android Auto and Apple CarPlay (experimental) receiver. This project is a revived version of the original headunit project by the great Michael Reid. The original project can be found here:
https://github.com/mikereidis/headunit

It runs on Android 4.1 and newer (Android 5.0 and newer for the Play Store build). Besides the stores above, you can download APKs from the [Releases page](https://github.com/andreknieriem/open-headunit/releases).

**Contents:** [How to use](#how-to-use) · [Apple CarPlay (Experimental)](#apple-carplay-experimental) · [Known Issues](#known-issues) · [Planned](#planned) · [Changelog](#changelog) · [Contributing](#contributing)

## NOTE!
**Android Auto 17.4 and newer can prevent legacy wireless triggers from launching projection, including Self-Mode and automated startup via Wireless Helper. Rooted devices have a workaround: re-enable Android Auto's wireless startup receiver.**
Use a **USB wireless dongle**, **Native Mode** or the **Headunit Server** instead. **Wireless Helper** works up to Android Auto **17.3**, or on **17.4+** with the root workaround. See [Wireless Connection Options](#wireless-connection-options).

## Screenshots
<img width="1280" height="800" alt="image" src="https://github.com/user-attachments/assets/6ed31626-480e-404f-ba7a-753b14230a02" />
<img width="1280" height="800" alt="image" src="https://github.com/user-attachments/assets/ce67584e-fcf6-4308-b11a-116780df47f7" />
<img width="1280" height="800" alt="image" src="https://github.com/user-attachments/assets/fc2870be-a173-4113-8187-4835bd564842" />


## How to use
**Check out the [Wiki](https://github.com/andreknieriem/open-headunit/wiki) for detailed documentation, setup guides and troubleshooting!**

### Wired USB Connection
- Connect your Android device (phone) to the tablet running Open Headunit via USB cable.
- Make sure that Android Auto is installed on your phone.
- Set your phone to Host-Mode if necessary and select Android Auto
- Click the USB Button in Open Headunit, find your phone and click the right button to allow connection
- Click on your phone in the list and wait for Android Auto to start

Once a phone is set up, plugging it in connects by itself. You can change this in the Auto-start settings with **Connect when plugged in**.

### Wireless Connection Options
Choose from the five options below depending on your Android Auto version and setup:

#### 1. USB Wireless Android Auto Dongle (Most Reliable)
- A standard hardware USB Wireless Android Auto Dongle (plugged into the headunit) handles the entire wireless negotiation independently.
- Provides seamless plug-and-play connection regardless of phone Android Auto version.

#### 2. Native Mode (Wi-Fi Direct / Headunit Hotspot)
- Directly communicates with Android Auto's native wireless protocol without helper apps.
- Supports **Wi-Fi Direct (P2P)** or the **Headunit Hotspot** transport.
- Configure under Open Headunit Settings -> **Wireless Connection** -> **Wireless Mode** -> **Native**.
- Native Mode starts over Bluetooth, then moves to WiFi. **Detect automatically** fits most units. Units that keep Bluetooth on a separate module, or that use a relay, take one of these routes:
  - **[ZLink module](https://github.com/andreknieriem/open-headunit/wiki/Wireless#zlink-bluetooth-module-experimental) (experimental):** units with a ZJ/ZLink Bluetooth service on port 3152.
  - **[ZJ socket](https://github.com/andreknieriem/open-headunit/wiki/Wireless#zj-bluetooth-socket):** Unisoc units whose module uses `/dev/socket/zj_bt_socket`.
  - **[FYT BLINK module](https://github.com/andreknieriem/open-headunit/wiki/Wireless#fyt-external-bluetooth-module-transport-experimental) (experimental):** FYT units with a separate module, such as DUDUAUTO on DUDUOS.
  - **[HCT service](https://github.com/andreknieriem/open-headunit/wiki/Wireless#hct-bluetooth-service):** units with a verified HCT Bluetooth service, without root. The app detects it by itself.
  - **[ESP32 relay](https://github.com/andreknieriem/open-headunit/wiki/Wireless#bluetooth-relay-esp32-classic-bt-relay):** an original ESP32 relays the handshake. Firmware: [aa-native-bt-broker-for-openheadunit](https://github.com/kendrickkim/aa-native-bt-broker-for-openheadunit).

#### 3. Headunit Server (No-Root Option for Self-Mode on AA 17.4+)
- Starts the native Android Auto developer server directly on your phone or on the same device (Self-Mode).
- **Setup:**
  1. Open Android Auto settings on your phone (or tablet in Self-Mode).
  2. Scroll down and tap **Version** 10 times to unlock Developer settings.
  3. Tap the three-dot menu in the top right corner and choose **Start headunit server**.
  4. In Open Headunit, tap the **WiFi** button to connect (or use Self-Mode).

#### 4. Wireless Helper
- Our companion app triggers the wireless connection automatically in the background.
- **Compatibility:** Android Auto **v17.3 and below**, or **v17.4+** with the root workaround in option 5.
- **Download:** [Wireless Helper on Google Play Store](https://play.google.com/store/apps/details?id=com.andrerinas.wirelesshelper)
- **Setup:** Set Open Headunit **Wireless Mode** to **Wireless Helper**, ensure both devices are in the same network or Wi-Fi Direct group, and start the service in the Wireless Helper app.

#### 5. Root Workaround for Android Auto 17.4+
On a rooted device running Android Auto, one shell command restores the previous wireless startup flow, so Wireless Helper keeps working. See the [command and its limits](https://github.com/andreknieriem/open-headunit/wiki/Wireless#5-root-workaround-for-android-auto-174).

### Optional automatic Wi-Fi scan pause
This is a setting, not a way to connect. On Android 8 and newer, Open Headunit can pause Android's automatic Wi-Fi searches during a Native wireless connection, through Shizuku. It is off by default. See the [setup and limits per Android version](https://github.com/andreknieriem/open-headunit/wiki/Wireless#optional-automatic-wi-fi-scan-pause).

### Connect Wirelessly via Intent (Power Users)
You can trigger a wireless connection attempt using an Android Intent. This is useful for automation tools like **Tasker**, **MacroDroid**, or via **ADB**.

**URI Scheme:** `headunit://connect?ip=<PHONE_IP>`

**Example ADB Command:**
```bash
adb shell am start -a android.intent.action.VIEW -d "headunit://connect?ip=192.168.1.25"
```

The [Automation guide](https://github.com/andreknieriem/open-headunit/wiki/Automation) lists every command.

### Apple CarPlay (Experimental)

> **Status: Experimental — Verified on Real Hardware (Wired USB & Wireless)**
>
> Native Wired USB CarPlay and Native Wireless CarPlay (Bluetooth + 5 GHz Wi-Fi Direct) are working on real hardware. See the **[Apple CarPlay Wiki Guide](https://github.com/andreknieriem/open-headunit/wiki/CarPlay)** or **[Website Docs](https://headunit.andrerinas.com/guides/carplay/)** for full setup instructions and troubleshooting.

Open Headunit supports three ways to run CarPlay:

#### 1. USB CarPlay Dongle (No Certificate Required)
- Supports standard USB CarPlay boxes (such as Carlinkit CPC200-CCPA / AutoKit-compatible dongles).
- **No MFi certificate is needed**, because the dongle itself contains the Apple MFi authentication chip in hardware.
- Enable under **Settings → CarPlay → USB CarPlay Box**.

#### 2. Native Wired USB CarPlay (Android 5.0+, No VPN Required)
- Connects directly to an iPhone over USB (usbmux + iAP2 + AirPlay) using a built-in userspace IPv6/TCP/UDP stack over USB CDC-NCM — **no Android VPN service or VPN consent dialog is required**, and it is available in both the GitHub and Play Store builds.

#### 3. Native Wireless CarPlay (Bluetooth + 5 GHz Wi-Fi Direct)
- Connects over Bluetooth RFCOMM (iAP2), creates a 5 GHz Wi-Fi Direct AP automatically, exchanges Wi-Fi credentials, and streams AirPlay video/audio/touch over Wi-Fi.

#### Requirements & Common Pitfalls (Native CarPlay)
- **MFi Identity (PEM/DER):** Apple requires MFi authentication for native CarPlay. **Open Headunit does NOT bundle or distribute any Apple MFi certificates or private keys.** Import your own PKCS#7 certificate and matching PKCS#8 private key under **Settings → CarPlay → Import MFi Identity**, then enable **Native CarPlay**.
- **Siri must be enabled on the iPhone:** Without Siri enabled (**iPhone Settings → Siri & Search**), CarPlay pairs but stays on a black screen.
- **Bluetooth MAC on Android 9+ / Fire OS (Wireless):** If Android hides the hardware Bluetooth MAC from apps, enter your headunit's real Bluetooth MAC under **Settings → Wireless Connection → Bluetooth Address** and restart Open Headunit.
- **Switching from Wired USB to Wireless:** If "Open Headunit" was previously paired over USB, forget it under **iPhone Settings → General → CarPlay**, remove the old Bluetooth bond on both devices, and pair Bluetooth fresh.
- **5 GHz Wi-Fi & Quality OTG Cable:** Wireless CarPlay requires 5 GHz Wi-Fi; Wired USB on passive tablet OTG ports works best with a short data cable or powered hub and an unlocked iPhone on first connect.

## Known Issues
- **Google Maps in Portrait Mode:** Touch interactions (searching, scrolling) within Google Maps may not work as expected when using Portrait Mode on some devices. **Fix:** Try reducing the **Pixel density (DPI)** setting to **below 200** (e.g., 190) in the app settings. This often restores full functionality.
- **Wireless Connection Drops:** If the connection drops frequently, disable **"WiFi Assistant"** or **"Switch between networks"** in your phone's WiFi settings to prevent it from killing the connection due to "no internet." Check battery saving options.
- **Self-mode on Android 10 (Q) and below:** Google has disabled the automatic wireless projection startup for Android 10 and below in Android Auto versions 16.4 and higher. While Self-mode still works on newer Android versions, it is normally impossible to trigger projection on Android 10 and below directly with recent Google app updates. **Workaround:** You can still use Self-mode on these devices by starting the built-in Android Auto Headunit Server and connecting via Wi-Fi mode (loopback). See the [Troubleshooting Guide](https://github.com/andreknieriem/open-headunit/wiki/Troubleshooting#self-mode-on-android-10-q-and-below) for step-by-step instructions.
- **Reconnect does nothing until Bluetooth is restarted (Native Mode, Android 12 and older):** After a session ends, the hands-free link to the phone can go dead — the phone stops answering wake pokes, and only toggling Bluetooth on the phone or the unit (or restarting the app) recovers it. Open Headunit now notices the repeated failures and cycles **this unit's own** Bluetooth radio once per attempt, because Android Auto only starts wireless when it sees a Bluetooth connection change. That lever does not exist from Android 13 on, where `BluetoothAdapter.disable()` is a no-op — there the phone has to raise the connection itself. **Fix:** make sure the phone's Bluetooth is on, then open **Settings → Wireless Connection → Re-measure the Bluetooth wake** to clear a stored result that may be holding the cycle back.
- **WiFi Direct takes a long time to connect:** One user traced this to Google Assistant in Android Auto. With Gemini on newer Android Auto versions it runs smoothly again. We do not know why.
- **Stuck on "Android Auto is starting":** Check your video codec in the settings, and set it to H.264 if your device does not support H.265. Some devices have a broken H.265 decoder, which leaves the app stuck on this message.

## Planned
- more customization options for the UI and the app itself
- CarPlay testing, stabilization & Wireless CarPlay UI integration

## Changelog

See [CHANGELOG.md](CHANGELOG.md) for the full release history, or visit the [Releases page](https://github.com/andreknieriem/open-headunit/releases) to download the latest APK.

## Contributing

**Build and test** (the `github` flavor is the one CI builds):
```bash
./gradlew :app:assembleGithubDebug
./gradlew :app:testGithubDebugUnitTest
```

Translations are welcome: see the [translation guide](https://github.com/andreknieriem/open-headunit/wiki/Translations).

**Release APK:** this needs a keystore file. Create one in the root folder:
```bash
keytool -genkey -v -keystore headunit-release-key.jks -alias headunit-revived -keyalg RSA -keysize 2048 -validity 10000
```

Then set the passwords as environment variables, for example in `~/.zshrc` or `~/.bashrc`:
```bash
export HEADUNIT_KEYSTORE_PASSWORD="YOUR_KEYSTORE_PASSWORD"
export HEADUNIT_KEY_PASSWORD="YOUR_KEY_PASSWORD"
```

## Credits

CarPlay support is based on LIVI by Lasse Heitgres (https://github.com/f-io/LIVI).

## Original Headunit
Headunit for Android Auto (tm)

A new car or a $600+ headunit is NOT required to enjoy the integration and distraction reduced environment of Android Auto.

This headunit app can turn a Android 4.1+ tablet supporting USB Host mode into a basic Android Auto compatible headunit.

Android, Google Play, Google Maps, Google Play Music and Android Auto are trademarks of Google LLC.

Apple, iPhone, Siri, AirPlay and CarPlay are trademarks of Apple Inc., registered in the U.S. and other countries. Open Headunit is an independent project and is not affiliated with or endorsed by Google LLC or Apple Inc.
