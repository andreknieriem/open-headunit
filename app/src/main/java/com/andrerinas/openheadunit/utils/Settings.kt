package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.connection.usb.UsbAutoStartPolicy
import com.andrerinas.openheadunit.connection.usb.UsbPlugInPolicy
import com.andrerinas.openheadunit.connection.usb.UsbSelectionPolicy
import android.annotation.SuppressLint
import com.andrerinas.openheadunit.app.ExternalPowerDisconnectPolicy
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.location.Location
import android.media.AudioManager
import android.os.Build
import android.os.Looper
import com.andrerinas.openheadunit.aap.DimPolicy
import com.andrerinas.openheadunit.input.InputAction
import com.andrerinas.openheadunit.input.InputActionCodec
import com.andrerinas.openheadunit.input.KeyBindingPolicy
import com.andrerinas.openheadunit.input.KeyCode
import com.andrerinas.openheadunit.input.toInputAction
import com.andrerinas.openheadunit.main.FavoriteAppsPolicy
import com.andrerinas.openheadunit.main.FavoriteTarget
import com.andrerinas.openheadunit.main.HomePagesPolicy
import com.andrerinas.openheadunit.main.HomeSurfaceOpacityPolicy
import com.andrerinas.openheadunit.main.HomeWidgetsPolicy
import com.andrerinas.openheadunit.input.MediaKeyRoutingPolicy
import com.andrerinas.openheadunit.location.SpeedVolumePolicy
import com.andrerinas.openheadunit.view.PerformanceOverlayField
import com.andrerinas.openheadunit.view.PerformanceOverlayPolicy
import com.andrerinas.openheadunit.decoder.video.VideoFaultInjector
import com.andrerinas.openheadunit.decoder.video.AuxDisplayProfilePolicy
import com.andrerinas.openheadunit.secondscreen.SecondScreenOutputPolicy
import com.andrerinas.openheadunit.secondscreen.network.NetworkStreamPolicy
import com.andrerinas.openheadunit.secondscreen.rtp.RtpDestinationPolicy
import com.andrerinas.openheadunit.secondscreen.rtp.RtpRefreshPolicy
import com.andrerinas.openheadunit.secondscreen.ms912x.Ms912xMode
import com.andrerinas.openheadunit.secondscreen.ms912x.Ms912xModes
import com.andrerinas.openheadunit.secondscreen.ms912x.Ms912xWireFormat
import com.andrerinas.openheadunit.decoder.video.DeviceMemoryProfile
import com.andrerinas.openheadunit.decoder.audio.AudioRoutingPolicy
import com.andrerinas.openheadunit.decoder.audio.PlaybackFocusPolicy
import com.andrerinas.openheadunit.aap.VehicleTypePolicy
import com.andrerinas.openheadunit.aap.protocol.proto.Control
import com.andrerinas.openheadunit.app.UsbAttachedActivity
import com.andrerinas.openheadunit.connection.usb.UsbBlacklistPolicy
import com.andrerinas.openheadunit.connection.usb.UsbDeviceCompat
import com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStability
import com.andrerinas.openheadunit.connection.wifi.direct.ObservedP2pCredentials
import com.andrerinas.openheadunit.connection.wifi.direct.ObservedP2pGroup
import com.andrerinas.openheadunit.connection.wifi.direct.StationStandDownReassertPolicy
import com.andrerinas.openheadunit.connection.wifi.direct.StoredP2pIdentity
import com.andrerinas.openheadunit.connection.wifi.modes.helper.HelperStrategy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.LocalHotspotPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLink
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.SoftApAddressRecord
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.SoftApAdvertisedEndpoint
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.WakePlanPolicy
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.HeadunitServerNetwork

class Settings(private val context: Context) {

    private val _prefs: SharedPreferences? by lazy {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        } catch (e: Exception) {
            null
        }
    }

    private val prefs: SharedPreferences
        get() = _prefs ?: throw IllegalStateException("SharedPreferences in credential encrypted storage are not available until after user is unlocked")

    fun isConnectingDevice(deviceCompat: UsbDeviceCompat): Boolean {
        val allowDevices = prefs.getStringSet("allow-devices", null) ?: return false
        return allowDevices.contains(deviceCompat.uniqueName)
    }

    var isAdvancedSettingsActive: Boolean
        get() = prefs.getBoolean("advanced-settings-active", false)
        set(value) { prefs.edit().putBoolean("advanced-settings-active", value).apply() }

    /** The settings rail folded to its icons. A view choice, so it saves at once. */
    var settingsRailCollapsed: Boolean
        get() = prefs.getBoolean("settings-rail-collapsed", false)
        set(value) { prefs.edit().putBoolean("settings-rail-collapsed", value).apply() }

    var allowedDevices: Set<String>
        @Synchronized get() = prefs.getStringSet("allow-devices", null)?.toSet() ?: emptySet()
        @Synchronized set(devices) {
            prefs.edit().putStringSet("allow-devices", devices).apply()
        }

    var networkAddresses: Set<String>
        get() = prefs.getStringSet("network-addresses", null)?.toSet() ?: emptySet()
        set(addrs) {
            prefs.edit().putStringSet("network-addresses", addrs).apply()
        }

    var bluetoothAddress: String
        get() = prefs.getString("bt-address", "")!!
            .let { if (BluetoothAddressSeedPolicy.isLegacyDefault(it)) "" else it }
        set(value) = prefs.edit().putString("bt-address", value).apply()

    var bluetoothAnnounceMode: String?
        get() = prefs.getString("bt-announce", null)
        set(value) = prefs.edit().putString("bt-announce", value).apply()

    var lastKnownLocation: Location
        get() {
            val latitudeBits = prefs.getLong("last-loc-latitude", (32.0864169).toRawBits())
            val longitudeBits = prefs.getLong("last-loc-longitude", (34.7557871).toRawBits())

            val location = Location("")
            location.latitude = java.lang.Double.longBitsToDouble(latitudeBits)
            location.longitude = java.lang.Double.longBitsToDouble(longitudeBits)
            return location
        }
        set(location) {
            prefs.edit()
                .putLong("last-loc-latitude", location.latitude.toRawBits())
                .putLong("last-loc-longitude", location.longitude.toRawBits())
                .apply()
        }

    var resolutionId: Int
        get() = prefs.getInt("resolutionId", 0)
        set(value) = prefs.edit().putInt("resolutionId", value).apply()

    // How the video is fitted into the panel, in CSS object-fit terms: FILL stretches,
    // CONTAIN letterboxes, COVER crops. Migrated from the old "stretch_to_fill" boolean,
    // which the legacy forcedScale/SurfaceView path read inverted (true = bars), so the
    // migration has to branch on forced_scale rather than map the boolean straight across.
    var videoFitMode: VideoFitMode
        get() = VideoFitPolicy.resolve(
            storedFitMode = if (prefs.contains("video-fit-mode")) prefs.getInt("video-fit-mode", VideoFitMode.FILL.value) else null,
            legacyStretch = if (prefs.contains("stretch_to_fill")) prefs.getBoolean("stretch_to_fill", true) else null,
            legacyForcedScale = prefs.getBoolean("forced_scale", false),
            legacyViewMode = prefs.getInt("view-mode", 1)
        )
        set(value) { prefs.edit().putInt("video-fit-mode", value.value).apply() }

    enum class VideoFitMode(val value: Int) {
        FILL(0),
        CONTAIN(1),
        COVER(2);

        companion object {
            private val map = values().associateBy(VideoFitMode::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    // Car Launcher / Home App mode
    var enableCarLauncher: Boolean
        get() = prefs.getBoolean(KEY_ENABLE_CAR_LAUNCHER, false)
        set(value) { prefs.edit().putBoolean(KEY_ENABLE_CAR_LAUNCHER, value).apply() }

    val isCarLauncherActive: Boolean
        get() = enableCarLauncher || CarLauncherManager.isDefaultLauncher(context)

    // Floating Launcher Overlay Button Settings
    // Off by default: on it, MainActivity.checkOverlayPermission() sends a fresh install to the
    // system overlay screen on first resume, for a feature the user has not asked for yet.
    var enableFloatingButton: Boolean
        get() = prefs.getBoolean("enable-floating-button", false)
        set(value) { prefs.edit().putBoolean("enable-floating-button", value).apply() }

    var floatingButtonConnectionStatusMode: Boolean
        get() = prefs.getBoolean("floating-button-connection-status-mode", false)
        set(value) { prefs.edit().putBoolean("floating-button-connection-status-mode", value).apply() }

    var floatingButtonDisconnectedOpacityPercent: Int
        get() = prefs.getInt("floating-button-disconnected-opacity-percent", 10)
        set(value) { prefs.edit().putInt("floating-button-disconnected-opacity-percent", value.coerceIn(0, 100)).apply() }

    var floatingButtonXPercent: Int
        get() = prefs.getInt("floating-button-x-percent", 0)
        set(value) { prefs.edit().putInt("floating-button-x-percent", value.coerceIn(0, 100)).apply() }

    var floatingButtonYPercent: Int
        get() = prefs.getInt("floating-button-y-percent", 54)
        set(value) { prefs.edit().putInt("floating-button-y-percent", value.coerceIn(0, 100)).apply() }

    var floatingButtonOpacityPercent: Int
        get() = prefs.getInt("floating-button-opacity-percent", 80)
        set(value) { prefs.edit().putInt("floating-button-opacity-percent", value.coerceIn(10, 100)).apply() }

    var floatingButtonSizeDp: Int
        get() = prefs.getInt("floating-button-size-dp", 60)
        set(value) { prefs.edit().putInt("floating-button-size-dp", value.coerceIn(32, 120)).apply() }

    // Action when tapping "Exit" inside Android Auto
    var aaExitAction: ExitAction
        get() {
            if (isCarLauncherActive) {
                val action = rawAaExitAction
                return if (action == ExitAction.OEM_LAUNCHER) ExitAction.APP_HOME else action
            }
            return rawAaExitAction
        }
        set(action) { rawAaExitAction = action }

    var rawAaExitAction: ExitAction
        get() {
            val value = prefs.getInt("aa-exit-action", ExitAction.DISCONNECT.value)
            return ExitAction.fromInt(value)
        }
        set(action) {
            prefs.edit().putInt("aa-exit-action", action.value).apply()
        }

    /** Exit and the projection Stop end the service instead of only the session. Off by default. */
    var exitStopsEverything: Boolean
        get() = prefs.getBoolean("exit-stops-everything", false)
        set(value) { prefs.edit().putBoolean("exit-stops-everything", value).apply() }

    enum class ExitAction(val value: Int) {
        OEM_LAUNCHER(0),
        APP_HOME(1),
        DISCONNECT(2),
        EXIT_DIALOG(3);

        companion object {
            private val map = values().associateBy(ExitAction::value)
            fun fromInt(value: Int) = map[value] ?: DISCONNECT
        }
    }

    // Forced scale for older devices (SurfaceView fix)
    // `forced_scale` was removed as a live setting (the normal SurfaceView layout path handles
    // Android < 7 cleanly without it). The old preference key is still read once above when
    // migrating legacy `stretch_to_fill` users into `video-fit-mode`.

    // HUD Mode (Horizontal flip for windshield reflection)
    var hudMirroring: Boolean
        get() = prefs.getBoolean("hud_mirroring", false)
        set(value) { prefs.edit().putBoolean("hud_mirroring", value).apply() }

    // UI Scale percentage for Home
    var uiScaleHomePercent: Int
        get() = prefs.getInt("ui-scale-home-percent", 100)
        set(value) { prefs.edit().putInt("ui-scale-home-percent", value).apply() }

    // UI Scale percentage for Settings
    var uiScaleSettingsPercent: Int
        get() = prefs.getInt("ui-scale-settings-percent", 100)
        set(value) { prefs.edit().putInt("ui-scale-settings-percent", value).apply() }

    var uiScaleExitDialogPercent: Int
        get() = prefs.getInt("ui-scale-exit-dialog-percent", 100).coerceIn(100, 150)
        set(value) { prefs.edit().putInt("ui-scale-exit-dialog-percent", value.coerceIn(100, 150)).apply() }

    /**
     * The rate the microphone hardware is opened at when 16 kHz cannot be opened. Not what the phone
     * receives: that is always 16 kHz mono, because Android Auto validates the announced config and
     * rejects anything outside {16000, 48000} Hz.
     *
     * The list used to run 8000 to 48000 and the announcement was hardcoded at 16000, so every other
     * choice sent the phone PCM at a rate it had never been told about. A stored value from then is
     * migrated here rather than in a one-shot, since only the two remaining rates convert cleanly.
     */
    var micSampleRate: Int
        get() {
            val stored = prefs.getInt("mic-sample-rate", MicSampleRates.first())
            return if (stored in MicSampleRates) stored else MicSampleRates.first()
        }
        set(sampleRate) {
            prefs.edit().putInt("mic-sample-rate", sampleRate).apply()
        }

    var useGpsForNavigation: Boolean
        get() = prefs.getBoolean("gps-navigation", true)
        set(value) {
            prefs.edit().putBoolean("gps-navigation", value).apply()
        }

    /**
     * Test mode: report a stopped, parked car for the next connection only, then switch off.
     *
     * Not in SettingsPendingCopy or SettingsBackupManager on purpose: the row writes it at once
     * because it arms the next connection, and restoring a backup must never arm it.
     */
    var reportStoppedNextConnection: Boolean
        get() = prefs.getBoolean(KEY_REPORT_STOPPED_NEXT_CONNECTION, false)
        set(value) {
            prefs.edit().putBoolean(KEY_REPORT_STOPPED_NEXT_CONNECTION, value).apply()
        }

    var showNavigationNotifications: Boolean
        get() = prefs.getBoolean("show-navigation-notifications", false)
        set(value) {
            prefs.edit().putBoolean("show-navigation-notifications", value).apply()
        }

    /**
     * Apps the user named to get their own copy of the navigation update broadcast, addressed with
     * `setPackage()`. Empty by default, which keeps the broadcast to the signature permission only.
     * See [com.andrerinas.openheadunit.aap.NavigationUpdateSharePolicy] for who actually gets it.
     *
     * Inert on the Play Store flavor: [NavigationShareControl.isAvailable] is false there, so the
     * row is never rendered and nothing is sent to these packages.
     *
     * Not in backups and not writable through external configuration (see
     * [SettingsBackupManager]): naming an app is a data-sharing grant, so only the user makes it,
     * on this unit. A settings reset still clears it.
     */
    var navigationUpdateSharePackages: Set<String>
        get() = prefs.getStringSet(KEY_NAVIGATION_UPDATE_SHARE_PACKAGES, null)?.toSet() ?: emptySet()
        set(value) { prefs.edit().putStringSet(KEY_NAVIGATION_UPDATE_SHARE_PACKAGES, value).apply() }

    /** Mirror phone now-playing (title, artist, duration, art) in the system media session. */
    var syncMediaSessionWithAaMetadata: Boolean
        get() = prefs.getBoolean(KEY_SYNC_MEDIA_SESSION_AA_METADATA, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SYNC_MEDIA_SESSION_AA_METADATA, value).apply()
        }

    /** Auto-resume media playback on quick reconnect if music was playing before disconnect. */
    var autoResumePlaybackOnReconnect: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RESUME_PLAYBACK_ON_RECONNECT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_RESUME_PLAYBACK_ON_RECONNECT, value).apply()
        }

    /**
     * Keep a call screen off the projection: Android Auto's own call UI is already on it.
     *
     * In Self Mode the projection comes back over the phone's call screen. On an FYT unit, in
     * every mode, the unit is asked not to draw its own call bar or page.
     */
    var raiseProjectionDuringCall: Boolean
        get() = prefs.getBoolean("raise-projection-during-call", true)
        set(value) {
            prefs.edit().putBoolean("raise-projection-during-call", value).apply()
        }

    /**
     * Keep this unit's own hands-free client off the phone during a session, so calls stay on the
     * phone. Call sound then comes from the phone, not the car speakers.
     */
    var keepCallsOnPhone: Boolean
        get() = prefs.getBoolean("keep-calls-on-phone", false)
        set(value) {
            prefs.edit().putBoolean("keep-calls-on-phone", value).apply()
        }

    /**
     * Show the projection over the lock screen. While the unit is locked nothing reaches the phone:
     * touches, keys and scroll are held back (see [com.andrerinas.openheadunit.input.LockedInputPolicy]),
     * so the map and directions can be read but nothing can be opened. Off by default.
     */
    var showOverLockScreen: Boolean
        get() = prefs.getBoolean("show-over-lock-screen", false)
        set(value) {
            prefs.edit().putBoolean("show-over-lock-screen", value).apply()
        }

    /**
     * With [showOverLockScreen] on, a locked unit shows the night overlay (clock, next turn and
     * playing track as text) in place of the projection; see
     * [com.andrerinas.openheadunit.input.LockedViewPolicy]. Off by default.
     */
    var nightOverlayWhileLocked: Boolean
        get() = prefs.getBoolean("night-overlay-while-locked", false)
        set(value) {
            prefs.edit().putBoolean("night-overlay-while-locked", value).apply()
        }

    /**
     * The view a locked unit chose last by a two-finger swipe: true for the night overlay (swipe
     * down), false for the map (swipe up). Kept for the next lock; runtime state, not backed up.
     */
    var lockedOverlayChosen: Boolean
        get() = prefs.getBoolean("locked-overlay-chosen", true)
        set(value) {
            prefs.edit().putBoolean("locked-overlay-chosen", value).apply()
        }

    /**
     * Two-finger gestures on a locked unit shown over the lock screen: swipe for the next or
     * previous track, tap for play or pause. They are sent as media keys, never as touches; see
     * [com.andrerinas.openheadunit.input.LockedGestureTracker]. Off by default.
     */
    var lockedGestures: Boolean
        get() = prefs.getBoolean("locked-gestures", false)
        set(value) {
            prefs.edit().putBoolean("locked-gestures", value).apply()
        }

    /**
     * Seconds without touch after which an unlocked projection locks the unit again; 0 is off.
     * Needs "Show over lock screen" and the screen-off device admin grant; see
     * [com.andrerinas.openheadunit.input.IdleRelockPolicy].
     */
    var relockIdleSeconds: Int
        get() = prefs.getInt("relock-idle-seconds", 0)
        set(value) {
            prefs.edit().putInt("relock-idle-seconds", value).apply()
        }

    var nightMode: NightMode
        get() {
            val value = prefs.getInt("night-mode", 0)
            return NightMode.fromInt(value) ?: NightMode.AUTO
        }
        set(nightMode) {
            prefs.edit().putInt("night-mode", nightMode.value).apply()
        }

    var nightModeThresholdLux: Int
        get() = prefs.getInt("night-mode-threshold-lux", 100)
        set(value) {
            prefs.edit().putInt("night-mode-threshold-lux", value).apply()
        }

    var lightSensorHysteresisPercent: Int
        get() = prefs.getInt(
            "light-sensor-hysteresis-percent",
            LightSensorNightPolicy.DEFAULT_HYSTERESIS_PERCENT
        ).coerceIn(
            LightSensorNightPolicy.MIN_HYSTERESIS_PERCENT,
            LightSensorNightPolicy.MAX_HYSTERESIS_PERCENT
        )
        set(value) {
            prefs.edit().putInt(
                "light-sensor-hysteresis-percent",
                value.coerceIn(
                    LightSensorNightPolicy.MIN_HYSTERESIS_PERCENT,
                    LightSensorNightPolicy.MAX_HYSTERESIS_PERCENT
                )
            ).apply()
        }

    var lightSensorSwitchDelaySec: Int
        get() = prefs.getInt(
            "light-sensor-switch-delay-sec",
            LightSensorNightPolicy.DEFAULT_DELAY_SEC
        ).coerceIn(
            LightSensorNightPolicy.MIN_DELAY_SEC,
            LightSensorNightPolicy.MAX_DELAY_SEC
        )
        set(value) {
            prefs.edit().putInt(
                "light-sensor-switch-delay-sec",
                value.coerceIn(
                    LightSensorNightPolicy.MIN_DELAY_SEC,
                    LightSensorNightPolicy.MAX_DELAY_SEC
                )
            ).apply()
        }

    var nightModeThresholdBrightness: Int
        get() = prefs.getInt("night-mode-threshold-brightness", 100)
        set(value) {
            prefs.edit().putInt("night-mode-threshold-brightness", value).apply()
        }

    /**
     * Inverts interpretation of Settings.System.car_mode for ILL+ mode.
     * Default mapping: 0 = day, non-zero = night.
     */
    var carSignalInvert: Boolean
        get() = prefs.getBoolean("car-signal-invert", false)
        set(value) {
            prefs.edit().putBoolean("car-signal-invert", value).apply()
        }

    /** Which [ThemeSignalProfile] the "System theme signal" app theme reads: a preset id or custom. */
    var themeSignalProfileId: String
        get() = prefs.getString("theme-signal-profile", ThemeSignalProfile.BAIC_BJ30_ID) ?: ThemeSignalProfile.BAIC_BJ30_ID
        set(value) { prefs.edit().putString("theme-signal-profile", value).apply() }

    var themeSignalCustomKey: String
        get() = prefs.getString("theme-signal-custom-key", "") ?: ""
        set(value) { prefs.edit().putString("theme-signal-custom-key", value.trim()).apply() }

    var themeSignalCustomNamespace: ThemeSignalProfile.Namespace
        get() = ThemeSignalProfile.Namespace.fromInt(prefs.getInt("theme-signal-custom-namespace", 0))
        set(value) { prefs.edit().putInt("theme-signal-custom-namespace", value.value).apply() }

    var themeSignalCustomDark: Int
        get() = prefs.getInt("theme-signal-custom-dark", 1)
        set(value) { prefs.edit().putInt("theme-signal-custom-dark", value).apply() }

    var themeSignalCustomLight: Int
        get() = prefs.getInt("theme-signal-custom-light", 0)
        set(value) { prefs.edit().putInt("theme-signal-custom-light", value).apply() }

    /** The profile in use: the chosen preset, or the custom one (null while its key is empty). */
    val themeSignalProfile: ThemeSignalProfile?
        get() {
            ThemeSignalProfile.preset(themeSignalProfileId)?.let { return it }
            val key = themeSignalCustomKey
            if (key.isEmpty()) return null
            return ThemeSignalProfile(
                id = ThemeSignalProfile.CUSTOM_ID,
                key = key,
                namespace = themeSignalCustomNamespace,
                darkValues = setOf(themeSignalCustomDark),
                lightValues = setOf(themeSignalCustomLight)
            )
        }

    fun resolveCarSignalNight(carMode: Int): Boolean {
        val defaultNight = carMode != 0
        return if (carSignalInvert) !defaultNight else defaultNight
    }

    var keyCodes: MutableMap<Int, Int>
        get() {
            val set = prefs.getStringSet("key-codes", mutableSetOf())!!
            val map = mutableMapOf<Int, Int>()
            set.forEach {
                val codes = it.split("-")
                map[codes[0].toInt()] = codes[1].toInt()
            }
            val migrated = KeyCode.migrateLegacyNightKey(map)
            if (migrated != map) keyCodes = migrated.toMutableMap()
            return migrated.toMutableMap()
        }
        set(codesMap) {
            val list: List<String> = codesMap.map { "${it.key}-${it.value}" }
            prefs.edit().putStringSet("key-codes", list.toSet()).apply()
        }

    /**
     * What each physical key does (physical key code → action), stored as `"<physical>=<action>"`
     * with [InputActionCodec]. Until it is first written, it is read from the older [keyCodes] map,
     * so mappings learned before bindings existed keep working.
     */
    var keyBindings: Map<Int, InputAction>
        get() {
            val stored = prefs.getStringSet(KEY_BINDINGS, null)
            if (stored == null) {
                if (!prefs.contains("key-codes")) return emptyMap()
                val migrated = KeyBindingPolicy.fromLegacy(keyCodes)
                keyBindings = migrated
                return migrated
            }
            val map = mutableMapOf<Int, InputAction>()
            for (entry in stored) {
                val separator = entry.indexOf('=')
                if (separator <= 0) continue
                val physical = entry.substring(0, separator).toIntOrNull() ?: continue
                val action = InputActionCodec.decode(entry.substring(separator + 1))
                if (action != InputAction.None) map[physical] = action
            }
            return map
        }
        set(bindings) {
            val set = bindings.filterValues { it != InputAction.None }
                .map { (physical, action) -> "$physical=${InputActionCodec.encode(action)}" }.toSet()
            prefs.edit().putStringSet(KEY_BINDINGS, set).apply()
        }

    var exporterLogLevel: LogExporter.LogLevel
        get() = LogExporter.LogLevel.entries.getOrElse(prefs.getInt(KEY_LOG_LEVEL, LogExporter.LogLevel.INFO.ordinal)) { LogExporter.LogLevel.INFO }
        set(value) { prefs.edit().putInt(KEY_LOG_LEVEL, value.ordinal).apply() }

    enum class LogSource {
        LOGCAT,
        APPLOG_FILE
    }

    enum class LogLocation {
        DEFAULT,
        DOWNLOADS
    }

    /**
     * Where captured logs come from. Read on every [com.andrerinas.openheadunit.utils.AppLog.init],
     * including the one in `App.onCreate`, so this getter must not do any work.
     *
     * It used to resolve its default by spawning `logcat` to see whether the ROM allows it. That ran
     * on the main thread at every process start, even when the preference below already answered the
     * question, and on Android 13+ each spawn raises the system log-access consent dialog. A
     * restricted ROM is now detected from the capture that actually runs, in [LogExporter]'s
     * zero-byte branch.
     */
    var logSource: LogSource
        get() = LogSource.entries.getOrElse(prefs.getInt(KEY_LOG_SOURCE, LogSource.LOGCAT.ordinal)) { LogSource.LOGCAT }
        set(value) { prefs.edit().putInt(KEY_LOG_SOURCE, value.ordinal).apply() }

    var logLocation: LogLocation
        get() = LogLocation.entries.getOrElse(prefs.getInt(KEY_LOG_LOCATION, LogLocation.DEFAULT.ordinal)) { LogLocation.DEFAULT }
        set(value) { prefs.edit().putInt(KEY_LOG_LOCATION, value.ordinal).apply() }

    /** Whether log capture should be active across restarts. Default: false (disabled). */
    var exporterCaptureEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOG_CAPTURE_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_LOG_CAPTURE_ENABLED, value).apply() }
    val logLevel: Int get() = exporterLogLevel.logLevel

    // Lets another app on the device rewrite this unit's settings and drive the log capture through
    // AutomationReceiver. Off by default: the control verbs are harmless to fire by accident, these
    // are not.
    var allowExternalConfiguration: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_EXTERNAL_CONFIGURATION, false)
        set(value) = prefs.edit().putBoolean(KEY_ALLOW_EXTERNAL_CONFIGURATION, value).apply()

    var viewMode: ViewMode
        get() {
            val value = prefs.getInt("view-mode", 1)
            return ViewMode.fromInt(value)!!
        }
        set(viewMode) {
            prefs.edit().putInt("view-mode", viewMode.value).apply()
        }

    var screenOrientation: ScreenOrientation
        get() {
            val value = prefs.getInt(KEY_SCREEN_ORIENTATION, 0)
            return ScreenOrientation.fromInt(value) ?: ScreenOrientation.SYSTEM
        }
        set(orientation) {
            prefs.edit().putInt(KEY_SCREEN_ORIENTATION, orientation.value).apply()
        }

    var dpiPixelDensity: Int
        get() = prefs.getInt("dpi-pixel-density", 0) // Default 0 for Auto
        set(value) {
            prefs.edit().putInt("dpi-pixel-density", value).apply()
        }

    /** Separate DPI setting for Apple CarPlay (Native CarPlay and USB CarPlay Box). 0 = Auto. */
    var carPlayDpi: Int
        get() = prefs.getInt("carplay-dpi", 0)
        set(value) {
            prefs.edit().putInt("carplay-dpi", value).apply()
        }

    /** The layout Auto works inside, a [DisplayLayoutPolicy.Pane] name; empty is the plain Automatic. */
    var dpiAutoLayout: String
        get() = prefs.getString("dpi-auto-layout", "") ?: ""
        set(value) { prefs.edit().putString("dpi-auto-layout", value).apply() }

    val dpiAutoLayoutPane: DisplayLayoutPolicy.Pane? get() = DisplayLayoutPolicy.Pane.fromStored(dpiAutoLayout)

    /** The DPI screen's landscape "Use anyway": send a stored DPI above the HUIG canvas floor as is. */
    var dpiFloorOverride: Boolean
        get() = prefs.getBoolean("dpi-floor-override", false)
        set(value) { prefs.edit().putBoolean("dpi-floor-override", value).apply() }

    /** The DPI screen's "Use anyway" in portrait: send a stored DPI above the touch cap. */
    var dpiPortraitOverride: Boolean
        get() = prefs.getBoolean("dpi-portrait-override", false)
        set(value) { prefs.edit().putBoolean("dpi-portrait-override", value).apply() }

    /** The "Use anyway" flag of one orientation; neither orientation reads the other's. */
    fun dpiOverride(portrait: Boolean): Boolean = if (portrait) dpiPortraitOverride else dpiFloorOverride

    fun setDpiOverride(portrait: Boolean, value: Boolean) {
        if (portrait) dpiPortraitOverride = value else dpiFloorOverride = value
    }

    /** The wizard's screen size, a [SystemOptimizer.DisplaySizePreset] name; null until picked. */
    var displaySizePreset: String?
        get() = prefs.getString("display-size-preset", null)
        set(value) { prefs.edit().putString("display-size-preset", value).apply() }

    var pixelAspectRatioE4: Int
        get() = prefs.getInt("pixel-aspect-ratio-e4", 10000) // Default 10000 = 1.0 (square pixels)
        set(value) {
            prefs.edit().putInt("pixel-aspect-ratio-e4", value).apply()
        }

    var staticBSSID: String?
        get() = try { prefs.getString("static-bssid", "0") } catch (e: Exception) { "0" } // Default 0 for Auto
        set(value) {
            prefs.edit().putString("static-bssid", value).apply()
        }

    /**
     * The WiFi Direct group's address, typed by hand, and deliberately not [staticBSSID].
     *
     * An access point and a P2P group are different interfaces, so one address cannot be right for
     * both: the AP's own, announced for a group, is a network no phone can find.
     */
    var staticP2pBSSID: String?
        get() = try { prefs.getString("static-p2p-bssid", "0") } catch (e: Exception) { "0" } // Default 0 for Auto
        set(value) {
            prefs.edit().putString("static-p2p-bssid", value).apply()
        }

    /**
     * Restart WiFi by itself when the WiFi Direct stack wedges, through root or local ADB. Off by
     * default: it switches WiFi off for every app on the unit, so it is the user's call. See
     * [com.andrerinas.openheadunit.connection.wifi.direct.P2pStackWedgePolicy].
     */
    var autoRestartWifiWhenP2pStuck: Boolean
        get() = prefs.getBoolean("auto-restart-wifi-p2p-stuck", false)
        set(value) = prefs.edit().putBoolean("auto-restart-wifi-p2p-stuck", value).apply()

    /**
     * Whether root was granted when the user switched [autoRestartWifiWhenP2pStuck] on. A fresh
     * process cannot know this until it opens a shell, and opening one raises the superuser prompt
     * when there is no saved grant, so a restart only asks for root when this says the user already
     * answered yes. Otherwise no prompt ever appears unprompted, at launch or on the road.
     */
    var wifiRestartRootGranted: Boolean
        get() = prefs.getBoolean("wifi-restart-root-granted", false)
        set(value) = prefs.edit().putBoolean("wifi-restart-root-granted", value).apply()

    /** Whether a real local ADB command ran when the switch was turned on. Automatic restarts need it. */
    var wifiRestartAdbVerified: Boolean
        get() = prefs.getBoolean("wifi-restart-adb-verified", false)
        set(value) = prefs.edit().putBoolean("wifi-restart-adb-verified", value).apply()

    /** Wi-Fi off while our hotspot is up, so no station scan takes the radio off the phone's link. */
    var hotspotWifiOff: Boolean
        get() = prefs.getBoolean("hotspot-wifi-off", false)
        set(value) = prefs.edit().putBoolean("hotspot-wifi-off", value).apply()

    /** The app switched Wi-Fi off and owes it back. commit(), so a killed process still restores. */
    var hotspotWifiOffByApp: Boolean
        get() = prefs.getBoolean("hotspot-wifi-off-by-app", false)
        set(value) { prefs.edit().putBoolean("hotspot-wifi-off-by-app", value).commit() }

    /** A user exit began while Wi-Fi was off by the app. The next start restores it, not holds it. */
    var hotspotWifiRestoreOwed: Boolean
        get() = prefs.getBoolean("hotspot-wifi-restore-owed", false)
        set(value) {
            val edit = prefs.edit().putBoolean("hotspot-wifi-restore-owed", value)
            // No disk write on the main thread. The value is in memory at once, and [flush] follows.
            if (Looper.myLooper() == Looper.getMainLooper()) edit.apply() else edit.commit()
        }

    /** Writes what [android.content.SharedPreferences.Editor.apply] still holds. Not for the main thread. */
    fun flush() { prefs.edit().commit() }

    /** Our last Wi-Fi restore as "boot elapsedRealtime joined", so a new process knows its own join. */
    var hotspotWifiRestoreStamp: String?
        get() = prefs.getString("hotspot-wifi-restore-stamp", null)
        set(value) {
            val edit = prefs.edit().putString("hotspot-wifi-restore-stamp", value)
            if (Looper.myLooper() == Looper.getMainLooper()) edit.apply() else edit.commit()
        }

    var gestureHintShown: Boolean
        get() = prefs.getBoolean("gesture_hint_shown", false)
        set(value) {
            prefs.edit().putBoolean("gesture_hint_shown", value).apply()
        }

    // One-time notice telling users the app is being rebranded. Shown once on the home screen.
    // The key is versioned on purpose: an earlier build could spend the original flag behind the
    // onboarding wizard without the notice ever being seen, so a new key lets the corrected
    // notice reach everyone once, including users who still carry the old flag.
    var renameNoticeShown: Boolean
        get() = prefs.getBoolean("rename_notice_shown_v2", false)
        set(value) {
            prefs.edit().putBoolean("rename_notice_shown_v2", value).apply()
        }

    var aa174NoticeShown: Boolean
        get() = prefs.getBoolean("aa174_notice_shown", false)
        set(value) {
            prefs.edit().putBoolean("aa174_notice_shown", value).apply()
        }

    // Custom Insets (Screen Margins)
    var insetLeft: Int
        get() = prefs.getInt("inset-left", 0)
        set(value) { prefs.edit().putInt("inset-left", value).apply() }

    var insetTop: Int
        get() = prefs.getInt("inset-top", 0)
        set(value) { prefs.edit().putInt("inset-top", value).apply() }

    var insetRight: Int
        get() = prefs.getInt("inset-right", 0)
        set(value) { prefs.edit().putInt("inset-right", value).apply() }

    var insetBottom: Int
        get() = prefs.getInt("inset-bottom", 0)
        set(value) { prefs.edit().putInt("inset-bottom", value).apply() }

    // Cached Surface Dimensions (used to avoid mismatch flicker on next start)
    var cachedSurfaceWidth: Int
        get() = prefs.getInt("cached-surface-width", 0)
        set(value) { prefs.edit().putInt("cached-surface-width", value).apply() }

    var cachedSurfaceHeight: Int
        get() = prefs.getInt("cached-surface-height", 0)
        set(value) { prefs.edit().putInt("cached-surface-height", value).apply() }

    var cachedSurfaceSettingsHash: Int
        get() = prefs.getInt("cached-surface-settings-hash", 0)
        set(value) { prefs.edit().putInt("cached-surface-settings-hash", value).apply() }

    // Legacy Margins (can be removed later if unused)
    var marginLeft: Int
        get() = prefs.getInt("margin-left", 0)
        set(value) { prefs.edit().putInt("margin-left", value).apply() }

    var marginTop: Int
        get() = prefs.getInt("margin-top", 0)
        set(value) { prefs.edit().putInt("margin-top", value).apply() }

    var marginRight: Int
        get() = prefs.getInt("margin-right", 0)
        set(value) { prefs.edit().putInt("margin-right", value).apply() }

    var marginBottom: Int
        get() = prefs.getInt("margin-bottom", 0)
        set(value) { prefs.edit().putInt("margin-bottom", value).apply() }

    var fullscreenMode: FullscreenMode
        get() {
            // Migration logic
            if (!prefs.contains("fullscreen-mode") && prefs.contains("start-in-fullscreen-mode")) {
                val old = prefs.getBoolean("start-in-fullscreen-mode", true)
                val migrated = if (old) FullscreenMode.IMMERSIVE else FullscreenMode.NONE
                prefs.edit().putInt("fullscreen-mode", migrated.value).apply()
                return migrated
            }
            val value = prefs.getInt("fullscreen-mode", FullscreenMode.IMMERSIVE.value)
            return FullscreenMode.fromInt(value) ?: FullscreenMode.IMMERSIVE
        }
        set(value) { prefs.edit().putInt("fullscreen-mode", value.value).apply() }

    var leftTwoFingerGesture: GestureAction
        get() = GestureAction.fromInt(prefs.getInt("left-two-finger-gesture", GestureAction.EXIT_DIALOG.value))
            ?: GestureAction.EXIT_DIALOG
        set(value) { prefs.edit().putInt("left-two-finger-gesture", value.value).apply() }

    var rightTwoFingerGesture: GestureAction
        get() = GestureAction.fromInt(prefs.getInt("right-two-finger-gesture", GestureAction.TOGGLE_FULLSCREEN.value))
            ?: GestureAction.TOGGLE_FULLSCREEN
        set(value) { prefs.edit().putInt("right-two-finger-gesture", value.value).apply() }

    var longPressTwoFingerGesture: GestureAction
        get() = GestureAction.fromInt(prefs.getInt("long-press-two-finger-gesture", GestureAction.DISABLED.value))
            ?: GestureAction.DISABLED
        set(value) { prefs.edit().putInt("long-press-two-finger-gesture", value.value).apply() }

    var leftTapTwoFingerGesture: GestureAction
        get() = GestureAction.fromInt(prefs.getInt("left-tap-two-finger-gesture", GestureAction.DIM_SCREEN.value))
            ?: GestureAction.DIM_SCREEN
        set(value) { prefs.edit().putInt("left-tap-two-finger-gesture", value.value).apply() }

    var rightTapTwoFingerGesture: GestureAction
        get() = GestureAction.fromInt(prefs.getInt("right-tap-two-finger-gesture", GestureAction.NIGHT_OVERLAY.value))
            ?: GestureAction.NIGHT_OVERLAY
        set(value) { prefs.edit().putInt("right-tap-two-finger-gesture", value.value).apply() }

    var downTwoFingerGesture: GestureAction
        get() = GestureAction.fromInt(prefs.getInt("down-two-finger-gesture", GestureAction.DISABLED.value))
            ?: GestureAction.DISABLED
        set(value) { prefs.edit().putInt("down-two-finger-gesture", value.value).apply() }

    var gestureEdgeZone: GestureEdgeZone
        get() = GestureEdgeZone.fromInt(prefs.getInt("gesture-edge-zone", GestureEdgeZone.NORMAL.value))
            ?: GestureEdgeZone.NORMAL
        set(value) { prefs.edit().putInt("gesture-edge-zone", value.value).apply() }

    /**
     * What a gesture does. Read from its `gesture-action-*` string once one was saved, and from the
     * older Int value (or its default) until then.
     */
    fun gestureAction(slot: GestureSlot): InputAction {
        prefs.getString(slot.key, null)?.let { return InputActionCodec.decode(it) }
        val legacy = GestureAction.fromInt(prefs.getInt(slot.legacyKey, slot.legacyDefault.value))
            ?: slot.legacyDefault
        return legacy.toInputAction()
    }

    fun setGestureAction(slot: GestureSlot, action: InputAction) {
        prefs.edit().putString(slot.key, InputActionCodec.encode(action)).apply()
    }

    /** Removes the stored values so the defaults stay live. */
    fun resetGestureSettings() {
        prefs.edit().apply {
            for (key in GESTURE_KEYS) remove(key)
        }.apply()
    }

    var dimOpacityPercent: Int
        get() = prefs.getInt("dim-opacity-percent", DimPolicy.DEFAULT_PERCENT)
            .takeIf { it in DimPolicy.MIN_PERCENT..DimPolicy.MAX_PERCENT } ?: DimPolicy.DEFAULT_PERCENT
        set(value) { prefs.edit().putInt("dim-opacity-percent", value).apply() }

    var nightOverlayTextSize: NightOverlayTextSize
        get() = NightOverlayTextSize.fromInt(prefs.getInt("night-overlay-text-size", NightOverlayTextSize.NORMAL.value))
            ?: NightOverlayTextSize.NORMAL
        set(value) { prefs.edit().putInt("night-overlay-text-size", value.value).apply() }

    var nightOverlayShowClock: Boolean
        get() = prefs.getBoolean("night-overlay-show-clock", true)
        set(value) { prefs.edit().putBoolean("night-overlay-show-clock", value).apply() }

    var nightOverlayShowNavigation: Boolean
        get() = prefs.getBoolean("night-overlay-show-navigation", true)
        set(value) { prefs.edit().putBoolean("night-overlay-show-navigation", value).apply() }

    var nightOverlayShowTrack: Boolean
        get() = prefs.getBoolean("night-overlay-show-track", true)
        set(value) { prefs.edit().putBoolean("night-overlay-show-track", value).apply() }

    var nightOverlayBackground: NightOverlayBackground
        get() = NightOverlayBackground.fromInt(prefs.getInt("night-overlay-background", NightOverlayBackground.BLACK.value))
            ?: NightOverlayBackground.BLACK
        set(value) { prefs.edit().putInt("night-overlay-background", value.value).apply() }

    @Deprecated("Use fullscreenMode instead")
    var startInFullscreenMode: Boolean
        get() = fullscreenMode != FullscreenMode.NONE
        set(value) { fullscreenMode = if (value) FullscreenMode.IMMERSIVE else FullscreenMode.NONE }

    var forceSoftwareDecoding: Boolean
        get() = prefs.getBoolean("force-software-decoding", false)
        set(value) { prefs.edit().putBoolean("force-software-decoding", value).apply() }

    var softwareVideoDecoder: SoftwareVideoDecoder
        get() {
            val value = prefs.getInt("software-video-decoder", SoftwareVideoDecoder.BUNDLED_FFMPEG.value)
            return SoftwareVideoDecoder.fromInt(value) ?: SoftwareVideoDecoder.BUNDLED_FFMPEG
        }
        set(value) { prefs.edit().putInt("software-video-decoder", value.value).apply() }

    /**
     * Deliberately corrupts the projected video stream, for testing the reassembler's failure paths.
     *
     * Off, and meant to stay off. The artifact reports this exists for come from units we do not
     * have, and a healthy rig never produces the conditions that cause them - so without this there
     * is no way to show a fix works except to wait for a reporter's next drive. Every injected fault
     * is logged, so a log captured with this left on cannot be mistaken for a log of a real fault.
     */
    var debugVideoFaultInjection: VideoFaultInjector.Mode
        get() {
            val value = prefs.getInt("debug-video-fault-injection", VideoFaultInjector.Mode.OFF.value)
            return VideoFaultInjector.Mode.fromInt(value) ?: VideoFaultInjector.Mode.OFF
        }
        set(value) { prefs.edit().putInt("debug-video-fault-injection", value.value).apply() }

    /**
     * Overrides how much memory the video pipeline believes this device has.
     *
     * Null means measure it. Set, it lets a well-provisioned rig run the constrained path, which is
     * otherwise only reachable on hardware we do not have. Stored by name rather than by ordinal so
     * reordering the enum cannot silently change what a stored value means.
     */
    var debugForceMemoryProfile: DeviceMemoryProfile?
        get() = DeviceMemoryProfile.fromName(prefs.getString("debug-force-memory-profile", null))
        set(value) { prefs.edit().putString("debug-force-memory-profile", value?.name).apply() }

    /**
     * Which band to ask for when this app creates the Native AA WiFi Direct group.
     * 0 = automatic, 1 = 5 GHz only, 2 = 2.4 GHz only.
     *
     * The same question the hotspot route answers with [hotspotBand], and it is here because having
     * it on one transport and not the other was the accident rather than the design. `0` is exactly
     * what shipped before this setting existed: ask for 5 GHz, remake a group that lands on 2.4 GHz,
     * and drop to the platform's own choice if 5 GHz will not form at all.
     *
     * `1` stops that last step. A session on 2.4 GHz can connect, look entirely healthy and show
     * nothing, which is harder to diagnose than a group that never forms, so this is for a unit
     * whose fallback lands somewhere that shows no picture. `2` is for a radio that will not host a
     * 5 GHz group owner, and it disarms the band-mismatch retry with it - see
     * [com.andrerinas.openheadunit.connection.wifi.direct.NativeGroupBandPolicy], which is where that coupling lives.
     *
     * **Below API 29 none of this is a band request.** There is no `WifiP2pConfig.Builder` there, so
     * the app asks for an *operating channel* through hidden reflection instead, walking 5 GHz then
     * 2.4 GHz then no restriction at all - one rung per bring-up that forms no group. That ladder is
     * why 5 GHz is now tried by default on those units: the request is a disallowed-frequency list,
     * so a unit that cannot host a group owner on the band it names used to be left unable to form
     * a group rather than left on the other band, and a wrong answer cost it the connection. With
     * somewhere to fall back to it costs a round trip. See
     * [com.andrerinas.openheadunit.aap.P2pOperatingChannelPolicy]. Pre-Q also cannot read a group's
     * frequency back, so what the log records there is the request, never the result.
     *
     * Replaces the `debug-force-p2p-band-24` and `p2p-legacy-5ghz` flags, whose values migrate in
     * the getter below. Applies to the next group, so it needs a reconnect rather than only a write.
     */
    var wifiDirectBand: Int
        get() {
            if (prefs.contains("wifi-direct-band")) return prefs.getInt("wifi-direct-band", 0)
            // One-time migration off the two booleans this replaces. 2.4 GHz wins because it was the
            // deliberate override; the 5 GHz opt-in only ever meant "ask for it on pre-Q", which is
            // now what position 1 says.
            val migrated = when {
                prefs.getBoolean("debug-force-p2p-band-24", false) -> 2
                prefs.getBoolean("p2p-legacy-5ghz", false) -> 1
                else -> 0
            }
            prefs.edit().putInt("wifi-direct-band", migrated).apply()
            return migrated
        }
        set(value) {
            // A new choice is a new question: the remembered refusal below answered the old one.
            prefs.edit()
                .putInt("wifi-direct-band", value)
                .remove(KEY_WIFI_DIRECT_BANDED_REFUSED_ON)
                .apply()
        }

    /**
     * The build fingerprint on which this unit refused every banded Native AA group request and
     * then hosted the no-band group, or null. While it matches the running build, AUTO skips the
     * banded ladder. See
     * [com.andrerinas.openheadunit.connection.wifi.direct.NativeGroupBandPolicy.skipsBandedRequest].
     */
    var wifiDirectBandedRefusedOn: String?
        get() = prefs.getString(KEY_WIFI_DIRECT_BANDED_REFUSED_ON, null)
        set(value) {
            val editor = prefs.edit()
            if (value.isNullOrEmpty()) editor.remove(KEY_WIFI_DIRECT_BANDED_REFUSED_ON)
            else editor.putString(KEY_WIFI_DIRECT_BANDED_REFUSED_ON, value)
            // commit(), not apply(): written once per firmware, and a force-stop must not lose it.
            editor.commit()
        }

    /**
     * Which 5 GHz channel to ask for, on whichever transport is hosting the network.
     * 0 = automatic, otherwise the channel number: 36, 40, 44 or 48 (UNII-1), or 149 (UNII-3).
     *
     * A phone's regulatory domain decides which 5 GHz channels it will join, and a network on a
     * channel that domain forbids is one the phone never lists at all - not a weak connection, an
     * invisible one. Several domains refuse UNII-3, and asking Android for "the 5 GHz band" is
     * answered by picking a random one of eight candidates, four of which are UNII-3. That is what
     * this setting takes out of the hands of chance.
     *
     * One setting for both transports because the answer belongs to the user's phone and country
     * rather than to WiFi Direct or the access point. What each transport can do with it is not
     * equal: WiFi Direct asks for it through supported API and gets it, while the access point's
     * configuration call is refused outright on most head units, so there it is a request the unit
     * is free to ignore. See
     * [com.andrerinas.openheadunit.connection.wifi.FiveGhzChannelPolicy].
     *
     * Ignored when the matching band setting is 2.4 GHz only. Replaces `p2p-legacy-5ghz-upper`,
     * whose value migrates in the getter below. Applies to the next bring-up, so it needs a
     * reconnect rather than only a write.
     */
    var fiveGhzChannel: Int
        get() {
            if (prefs.contains("wifi-5ghz-channel")) return prefs.getInt("wifi-5ghz-channel", 0)
            // The boolean this replaces said only "UNII-3 rather than UNII-1", which is exactly
            // channel 149, and it only ever applied below API 29. Nothing is lost by widening it.
            val migrated = if (prefs.getBoolean("p2p-legacy-5ghz-upper", false)) 149 else 0
            prefs.edit().putInt("wifi-5ghz-channel", migrated).apply()
            return migrated
        }
        set(value) = prefs.edit().putInt("wifi-5ghz-channel", value).apply()

    /**
     * Keeps this app's dummy VPN up for the life of a Native AA session, not only offline Self Mode.
     *
     * Two reporters on different hardware describe the same periodic media outage going quiet while
     * the dummy VPN happened to be active. **The mechanism is unproven.** The setting's own
     * description tells the user it is so the chip stops looking for other networks, which is the
     * working theory and the right thing to tell somebody deciding whether to try it, but nothing
     * in this app has measured that and this comment must not be read as saying otherwise.
     *
     * Off by default. While it is up, every *other* app on the head unit loses IPv4: the tun routes
     * 0.0.0.0/0 into a descriptor nobody reads. This app is excluded from it, so the projection
     * link is unaffected.
     *
     * Inert on the Play Store flavor, which ships no VPN at all: [VpnControl.isVpnAvailable] is
     * false there, so the toggle is never rendered and nothing acts on this value.
     *
     * Only acted on for a Native AA wireless session; see
     * [com.andrerinas.openheadunit.utils.DummyVpnPolicy.shouldStartForSession], which explains why
     * the mode has to be re-tested at the point of use rather than trusted from this flag.
     */
    var keepDummyVpnDuringSession: Boolean
        get() = prefs.getBoolean("keep-dummy-vpn-during-session", false)
        set(value) { prefs.edit().putBoolean("keep-dummy-vpn-during-session", value).apply() }

    /** Opens a plugged-in CarPlay box instead of ignoring it. Off until a real box and iPhone pass. */
    var carPlayBoxEnabled: Boolean
        get() = prefs.getBoolean("carplay-box-enabled", false)
        set(value) { prefs.edit().putBoolean("carplay-box-enabled", value).apply() }

    /** Opens an iPhone itself, with no box. Off until an iPhone round passes. */
    var carPlayNativeEnabled: Boolean
        get() = prefs.getBoolean("carplay-native-enabled", false)
        set(value) { prefs.edit().putBoolean("carplay-native-enabled", value).apply() }

    /** Which network wireless CarPlay puts the iPhone on. WiFi Direct unless the user picks a named network. */
    var carPlayWirelessLink: CarPlayWirelessLink
        get() = CarPlayWirelessLink.byIdOrDefault(prefs.getInt("carplay-wireless-link", -1))
        set(value) { prefs.edit().putInt("carplay-wireless-link", value.id).apply() }

    /** The named network's SSID; empty takes the network the unit has joined. */
    var carPlayNetworkSsid: String
        get() = prefs.getString("carplay-network-ssid", "") ?: ""
        set(value) { prefs.edit().putString("carplay-network-ssid", value).apply() }

    /** The named network's WPA2 password, sent to the iPhone over Bluetooth. Never exported. */
    var carPlayNetworkPassword: String
        get() = prefs.getString(KEY_CARPLAY_NETWORK_PASSWORD, "") ?: ""
        set(value) { prefs.edit().putString(KEY_CARPLAY_NETWORK_PASSWORD, value).apply() }

    /**
     * Whether this unit leaves its own WiFi network for the WiFi Direct bring-up, as a
     * [com.andrerinas.openheadunit.connection.wifi.direct.StationStandDownMode] value. A user who
     * had turned the 3.3.1 switch on keeps it as ALWAYS.
     */
    var stationStandDownMode: Int
        get() = when {
            prefs.contains("stand-down-station-mode") -> prefs.getInt("stand-down-station-mode", 0)
            prefs.getBoolean("stand-down-station-for-wifi-direct", false) -> 1
            else -> 0
        }
        set(value) {
            val clears = StationStandDownReassertPolicy.modeChangeClearsVerdict(stationStandDownMode, value)
            prefs.edit().apply {
                putInt("stand-down-station-mode", value)
                if (clears) remove("station-stand-down-contested-fingerprint")
            }.apply()
        }

    /**
     * Build.FINGERPRINT of a ROM that undid every re-assertion of the stand-down, or null.
     * In force only on that ROM; changing the stand-down mode clears it.
     */
    var stationStandDownContestedFingerprint: String?
        get() = prefs.getString("station-stand-down-contested-fingerprint", null)
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("station-stand-down-contested-fingerprint")
                else putString("station-stand-down-contested-fingerprint", value)
            }.apply()
        }

    /**
     * The network id disabled by the WiFi Direct station stand-down, or -1 for none standing.
     *
     * Written before the network is disabled rather than after, so a crash in between still leaves a
     * record to restore from. Not a user setting; it exists so a force-stop cannot leave the unit
     * unable to rejoin its own home network.
     */
    var stationStandDownNetworkId: Int
        get() = prefs.getInt("station-stand-down-network-id", -1)
        set(value) { prefs.edit().putInt("station-stand-down-network-id", value).apply() }

    /**
     * Keeps the Native AA WiFi Direct group's name and passphrase between bring-ups.
     *
     * On, the group is asked for as a persistent one with a pair drawn once and kept, so the phone
     * rejoins a network it already saved instead of being provisioned a new one every session. Off,
     * every create names a new temporary network, which is what every 3.2.x and 3.3.x build did.
     * See [com.andrerinas.openheadunit.connection.wifi.direct.P2pGroupIdentityPolicy].
     */
    var wifiDirectStableIdentity: Boolean
        get() = prefs.getBoolean("wifi-direct-stable-identity", true)
        set(value) { prefs.edit().putBoolean("wifi-direct-stable-identity", value).apply() }

    /**
     * Below API 29 the platform names the group, so a "new identity" is a request to forget its
     * stored profile at the next create. Persisted so a tap outlives the service and a reboot.
     */
    var wifiDirectRotationPending: Boolean
        get() = prefs.getBoolean("wifi-direct-rotation-pending", false)
        set(value) { prefs.edit().putBoolean("wifi-direct-rotation-pending", value).apply() }

    /**
     * The kept pair, or null before the first bring-up draws one.
     *
     * Written by WifiDirectManager when the policy draws it, and by the settings screen's "new
     * identity" action. Always both halves together: a name reused with a different passphrase is
     * the one combination a phone's saved profile cannot recover from on its own.
     */
    var wifiDirectGroupIdentity: StoredP2pIdentity?
        get() {
            val name = prefs.getString("wifi-direct-group-name", null) ?: return null
            val passphrase = prefs.getString("wifi-direct-group-passphrase", null) ?: return null
            return StoredP2pIdentity(name, passphrase)
        }
        set(value) {
            prefs.edit()
                .putString("wifi-direct-group-name", value?.networkName)
                .putString("wifi-direct-group-passphrase", value?.passphrase)
                .apply()
        }

    /**
     * The WiFi Direct pair a WPP endpoint was last advertised under, which the phone stored and will
     * join and nothing else. Kept until a rejection or a Bluetooth landing on it retires it
     * ([com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.EndpointRetirementPolicy]).
     */
    var wifiDirectAdvertisedIdentity: StoredP2pIdentity?
        get() {
            val name = prefs.getString("wifi-direct-advertised-name", null) ?: return null
            val passphrase = prefs.getString("wifi-direct-advertised-passphrase", null) ?: return null
            return StoredP2pIdentity(name, passphrase)
        }
        set(value) {
            prefs.edit()
                .putString("wifi-direct-advertised-name", value?.networkName)
                .putString("wifi-direct-advertised-passphrase", value?.passphrase)
                .apply()
        }

    /**
     * Whether the kept pair was typed by the user rather than drawn by the app. Provenance only:
     * it decides what the identity rows say, and warns before "New identity" throws the typing away.
     */
    var wifiDirectIdentityUserSet: Boolean
        get() = prefs.getBoolean("wifi-direct-identity-user-set", false)
        set(value) { prefs.edit().putBoolean("wifi-direct-identity-user-set", value).apply() }

    /**
     * The last group actually read off the air, so the settings screen can show the name, password
     * and address a phone was offered. Persisted because that screen stops the wireless stack before
     * it draws, and because below API 29 the platform's own pair is legible nowhere else.
     */
    var wifiDirectLastReadBack: ObservedP2pCredentials?
        get() {
            val name = prefs.getString("wifi-direct-readback-name", null) ?: return null
            val passphrase = prefs.getString("wifi-direct-readback-passphrase", null) ?: return null
            val bssid = prefs.getString("wifi-direct-readback-bssid", null) ?: return null
            return ObservedP2pCredentials(name, passphrase, bssid)
        }
        set(value) {
            prefs.edit()
                .putString("wifi-direct-readback-name", value?.networkName)
                .putString("wifi-direct-readback-passphrase", value?.passphrase)
                .putString("wifi-direct-readback-bssid", value?.bssid)
                .apply()
        }

    /**
     * The last Native AA group this unit hosted, as the phone saw it, so the next one can be
     * compared to it. Whether the BSSID repeats is a per-unit fact the platform does not expose,
     * so it is measured across bring-ups (GroupIdentityStabilityPolicy). Not a user setting.
     */
    /**
     * The access point as it was last seen, and what that reading graded it. Its own pair, because
     * an AP and a P2P group are different interfaces and neither answers the other's question.
     */
    var softApLastGroup: ObservedP2pGroup?
        get() {
            val ssid = prefs.getString("soft-ap-last-group-ssid", null) ?: return null
            val bssid = prefs.getString("soft-ap-last-group-bssid", null) ?: return null
            return ObservedP2pGroup(ssid, bssid)
        }
        set(value) {
            prefs.edit()
                .putString("soft-ap-last-group-ssid", value?.ssid)
                .putString("soft-ap-last-group-bssid", value?.bssid)
                .apply()
        }

    var softApLastIdentityVerdict: GroupIdentityStability
        get() = try {
            GroupIdentityStability.valueOf(
                prefs.getString("soft-ap-last-identity-verdict", null)
                    ?: GroupIdentityStability.UNPROVEN.name
            )
        } catch (e: Exception) {
            GroupIdentityStability.UNPROVEN
        }
        set(value) = prefs.edit().putString("soft-ap-last-identity-verdict", value.name).apply()

    /** The access point's address as last read, graded by SoftApEndpointStabilityPolicy. */
    var softApAddressRecord: SoftApAddressRecord?
        get() {
            val ip = prefs.getString("soft-ap-last-ip", null) ?: return null
            val digest = prefs.getString("soft-ap-last-psk-digest", null) ?: return null
            val boot = prefs.getInt("soft-ap-ip-boot", -1).takeIf { it >= 0 }
            return SoftApAddressRecord(
                ip, digest, boot, prefs.getBoolean("soft-ap-ip-spanned-boot", false),
                bssid = prefs.getString("soft-ap-ip-bssid", null),
            )
        }
        set(value) {
            prefs.edit()
                .putString("soft-ap-ip-bssid", value?.bssid)
                .putString("soft-ap-last-ip", value?.ip)
                .putString("soft-ap-last-psk-digest", value?.passphraseDigest)
                .putInt("soft-ap-ip-boot", value?.bootCount ?: -1)
                .putBoolean("soft-ap-ip-spanned-boot", value?.spannedBoot ?: false)
                .apply()
        }

    /** The WiFi Direct group's IP as last read on a create, graded by SoftApEndpointStabilityPolicy. */
    var wifiDirectAddressRecord: SoftApAddressRecord?
        get() {
            val ip = prefs.getString("wifi-direct-last-ip", null) ?: return null
            val digest = prefs.getString("wifi-direct-last-ip-psk-digest", null) ?: return null
            return SoftApAddressRecord(ip, digest, null, prefs.getBoolean("wifi-direct-ip-repeated", false))
        }
        set(value) {
            prefs.edit()
                .putString("wifi-direct-last-ip", value?.ip)
                .putString("wifi-direct-last-ip-psk-digest", value?.passphraseDigest)
                .putBoolean("wifi-direct-ip-repeated", value?.spannedBoot ?: false)
                .apply()
        }

    /** The access point a WPP endpoint last went out on, so a bring-up that moved it can say so. */
    var softApAdvertisedEndpoint: SoftApAdvertisedEndpoint?
        get() {
            val ssid = prefs.getString("soft-ap-advertised-ssid", null) ?: return null
            val digest = prefs.getString("soft-ap-advertised-psk-digest", null) ?: return null
            val bssid = prefs.getString("soft-ap-advertised-bssid", null) ?: return null
            val ip = prefs.getString("soft-ap-advertised-ip", null) ?: return null
            return SoftApAdvertisedEndpoint(ssid, digest, bssid, ip)
        }
        set(value) {
            prefs.edit()
                .putString("soft-ap-advertised-ssid", value?.ssid)
                .putString("soft-ap-advertised-psk-digest", value?.passphraseDigest)
                .putString("soft-ap-advertised-bssid", value?.bssid)
                .putString("soft-ap-advertised-ip", value?.ip)
                .apply()
        }

    /** The WiFi Direct group an endpoint last went out on, kept apart from the identity retirement clears. */
    var wifiDirectAdvertisedEndpoint: SoftApAdvertisedEndpoint?
        get() {
            val ssid = prefs.getString("wifi-direct-advertised-endpoint-ssid", null) ?: return null
            val digest = prefs.getString("wifi-direct-advertised-endpoint-psk-digest", null) ?: return null
            val bssid = prefs.getString("wifi-direct-advertised-endpoint-bssid", null) ?: return null
            val ip = prefs.getString("wifi-direct-advertised-endpoint-ip", null) ?: return null
            return SoftApAdvertisedEndpoint(ssid, digest, bssid, ip)
        }
        set(value) {
            prefs.edit()
                .putString("wifi-direct-advertised-endpoint-ssid", value?.ssid)
                .putString("wifi-direct-advertised-endpoint-psk-digest", value?.passphraseDigest)
                .putString("wifi-direct-advertised-endpoint-bssid", value?.bssid)
                .putString("wifi-direct-advertised-endpoint-ip", value?.ip)
                .apply()
        }

    /**
     * The verdict the last *create* earned, so a group found already up and read as-is hands it
     * back instead of grading itself against its own stored record and always answering STABLE.
     */
    var wifiDirectLastIdentityVerdict: GroupIdentityStability
        get() = try {
            GroupIdentityStability.valueOf(
                prefs.getString("wifi-direct-last-identity-verdict", null)
                    ?: GroupIdentityStability.UNPROVEN.name
            )
        } catch (e: Exception) {
            GroupIdentityStability.UNPROVEN
        }
        set(value) = prefs.edit().putString("wifi-direct-last-identity-verdict", value.name).apply()

    var wifiDirectLastGroup: ObservedP2pGroup?
        get() {
            val ssid = prefs.getString("wifi-direct-last-group-ssid", null) ?: return null
            val bssid = prefs.getString("wifi-direct-last-group-bssid", null) ?: return null
            return ObservedP2pGroup(ssid, bssid)
        }
        set(value) {
            prefs.edit()
                .putString("wifi-direct-last-group-ssid", value?.ssid)
                .putString("wifi-direct-last-group-bssid", value?.bssid)
                .apply()
        }

    /**
     * Consecutive group creates whose name did not match the last one's.
     *
     * Kept per unit because a create is once per bring-up: in memory it would take a whole session
     * to learn what one line of history already knows.
     * [com.andrerinas.openheadunit.connection.wifi.direct.GroupIdentityStabilityPolicy] owns the
     * rule; this only stores the count it hands back.
     */
    var wifiDirectGroupNameChanges: Int
        get() = prefs.getInt("wifi-direct-group-name-changes", 0)
        set(value) { prefs.edit().putInt("wifi-direct-group-name-changes", value).apply() }

    /**
     * Set once three wireless sessions in a row on one link set up every channel and rendered nothing.
     *
     * The conclusion rather than the counter, the way `playback-focus-self-defeating` is: the
     * streak itself is [com.andrerinas.openheadunit.connection.VideoStarvationPolicy]'s and lives
     * in memory. Cleared only by the user changing the resolution or the frame rate, because the
     * cap is what makes the session render and clearing it on a rendering session would earn it
     * again every time. Read it through CommManager.linkProvedTooSlow, which applies it to the
     * session's link.
     */
    var videoProfileStarvationCapStored: Boolean
        get() = prefs.getBoolean("video-profile-starvation-cap", false)
        set(value) { prefs.edit().putBoolean("video-profile-starvation-cap", value).apply() }

    /** The links [videoProfileStarvationCapStored] covers, encoded by VideoStarvationPolicy. Empty means every link, which is how a cap stored before links were kept reads. */
    var videoProfileStarvationCapLinks: Set<String>
        get() = prefs.getStringSet("video-profile-starvation-cap-links", null)?.toSet() ?: emptySet()
        set(value) { prefs.edit().putStringSet("video-profile-starvation-cap-links", HashSet(value)).apply() }

    /**
     * Asks the decoder for low-latency mode, through whichever key its vendor understands.
     *
     * Off by default, and it stays off until a log from a real device shows the key changing the
     * decode latency on the throughput line - not merely being accepted, which a component can do
     * while ignoring it. The configure ladder is what makes turning it on cheap to try: a rejected
     * key costs one retry instead of the session. See
     * [com.andrerinas.openheadunit.decoder.video.DecoderConfigLadder].
     */
    var debugVideoLowLatency: Boolean
        get() = prefs.getBoolean("debug-video-low-latency", false)
        set(value) { prefs.edit().putBoolean("debug-video-low-latency", value).apply() }

    /**
     * Holds the feed thread for this many milliseconds after every frame it hands the codec,
     * simulating a decoder slower than the stream.
     *
     * Off at 0, and meant to stay off. The backpressure path only engages when a codec cannot
     * drain the negotiated rate, which a healthy rig never produces - so without this there is
     * no way to show the pacing works except to wait for a reporter's next drive. The hold sits
     * after the feed rather than inside the codec's own wait, so the codec stays healthy and
     * rendering while the queue fills: the same shape as a real decoder at its ceiling, which
     * keeps decoding all through the event. A session with this on announces it loudly at
     * feed-thread start, so a captured log can never be mistaken for a log of a real fault.
     * Capped so a forgotten setting slows a session to a crawl rather than reading as a dead
     * decoder.
     */
    var debugVideoFeedHoldMs: Int
        get() = prefs.getInt("debug-video-feed-hold-ms", 0)
        set(value) { prefs.edit().putInt("debug-video-feed-hold-ms", value.coerceIn(0, 250)).apply() }

    /** One-shot: the next USB bulk read is discarded as failed. Set only by the automation receiver. */
    var debugUsbReadFault: Boolean
        get() = prefs.getBoolean("debug-usb-read-fault", false)
        set(value) { prefs.edit().putBoolean("debug-usb-read-fault", value).apply() }

    /** One in this many of the targeted messages is faulted. See [debugVideoFaultInjection]. */
    var debugVideoFaultRate: Int
        get() = prefs.getInt("debug-video-fault-rate", VideoFaultInjector.DEFAULT_RATE)
        set(value) {
            prefs.edit()
                .putInt("debug-video-fault-rate", value.coerceIn(VideoFaultInjector.MIN_RATE, VideoFaultInjector.MAX_RATE))
                .apply()
        }

    /**
     * Stop injecting after this many faults, or 0 to keep going for the whole session.
     *
     * What a bounded run buys is the second half of the measurement: a stream that is still being
     * corrupted stays broken no matter what the recovery code does, so only a run that stops can
     * show whether the picture comes back. See [VideoFaultInjector.budget].
     */
    var debugVideoFaultBudget: Int
        get() = prefs.getInt("debug-video-fault-budget", VideoFaultInjector.UNLIMITED_BUDGET)
        set(value) {
            prefs.edit()
                .putInt("debug-video-fault-budget", value.coerceAtLeast(VideoFaultInjector.UNLIMITED_BUDGET))
                .apply()
        }

    var rightHandDrive: Boolean
        get() = prefs.getBoolean("right-hand-drive", false)
        set(value) { prefs.edit().putBoolean("right-hand-drive", value).apply() }

    // Vehicle info settings (sent to phone during Android Auto handshake)
    var vehicleDisplayName: String
        // Cosmetic: the phone shows this in its connection history and on the Android Auto
        // welcome screen. It is not the reported manufacturer, which stays "Google" unless
        // the user picks a real car brand — see the car step in OnboardingActivity.
        get() = prefs.getString("vehicle-display-name", "Open Headunit")!!
        set(value) { prefs.edit().putString("vehicle-display-name", value).apply() }

    var vehicleMake: String
        get() = prefs.getString("vehicle-make", "Google")!!
        set(value) { prefs.edit().putString("vehicle-make", value).apply() }

    var vehicleModel: String
        get() = prefs.getString("vehicle-model", "Desktop Head Unit")!!
        set(value) { prefs.edit().putString("vehicle-model", value).apply() }

    var vehicleYear: String
        get() = prefs.getString("vehicle-year", "2025")!!
        set(value) { prefs.edit().putString("vehicle-year", value).apply() }

    var vehicleId: String
        get() = prefs.getString("vehicle-id", "headlessunit-001")!!
        set(value) { prefs.edit().putString("vehicle-id", value).apply() }

    var vehicleType: Int
        get() = VehicleTypePolicy.sanitised(prefs.getInt("vehicle-type", VehicleTypePolicy.CAR))
        set(value) { prefs.edit().putInt("vehicle-type", value).apply() }

    /**
     * The car's own Bluetooth devices - its stereo, not the phone. While one is connected the unit
     * announces a car whatever [vehicleType] says, so one unit can serve a car and a two-wheeler.
     * Empty leaves the pick alone. Read after unlock only, so no device-protected mirror.
     * See CarLinkPolicy.
     */
    var carBluetoothDeviceMacs: Set<String>
        get() = prefs.getStringSet("vehicle-car-bt-macs", null) ?: emptySet()
        set(value) { prefs.edit().putStringSet("vehicle-car-bt-macs", value).apply() }

    var headUnitMake: String
        get() = prefs.getString("head-unit-make", "Google")!!
        set(value) { prefs.edit().putString("head-unit-make", value).apply() }

    var headUnitModel: String
        get() = prefs.getString("head-unit-model", "Desktop Head Unit")!!
        set(value) { prefs.edit().putString("head-unit-model", value).apply() }

    var hideBatteryLevel: Boolean
        get() = prefs.getBoolean("hide-battery-level", false)
        set(value) { prefs.edit().putBoolean("hide-battery-level", value).apply() }

    var hidePhoneSignal: Boolean
        get() = prefs.getBoolean("hide-phone-signal", false)
        set(value) { prefs.edit().putBoolean("hide-phone-signal", value).apply() }

    var hideClock: Boolean
        get() = prefs.getBoolean("hide-clock", false)
        set(value) { prefs.edit().putBoolean("hide-clock", value).apply() }

    var hideExitButton: Boolean
        get() = prefs.getBoolean("hide-exit-button", false)
        set(value) { prefs.edit().putBoolean("hide-exit-button", value).apply() }

    // 0 = Manual, 1 = Auto (Headunit Server), 2 = Helper (Wifi Launcher), 3 = Native AA
    var wifiConnectionMode: WifiLauncherMode
        get() {
            // Migration: Check if old helper boolean exists
            if (prefs.contains("wifi-launcher-mode")) {
                val old = prefs.getBoolean("wifi-launcher-mode", false)
                val newMode = if (old) 2 else 1
                prefs.edit().putInt("wifi-connection-mode", newMode).remove("wifi-launcher-mode").apply()
                return WifiLauncherMode.byIdOrDefault(newMode)
            }
            // Migration: Check if native-aa-wireless was true
            if (prefs.getBoolean("native-aa-wireless", false)) {
                prefs.edit().putInt("wifi-connection-mode", 3).remove("native-aa-wireless").apply()
                return WifiLauncherMode.NATIVE
            }
            return WifiLauncherMode.byIdOrDefault(prefs.getInt("wifi-connection-mode", -1))
        }
        set(value) { prefs.edit().putInt("wifi-connection-mode", value.id).apply() }

    var videoCodec: String
        get() = prefs.getString("video-codec", "Auto")!!
        set(value) { prefs.edit().putString("video-codec", value).apply() }

    /** Requests only GAL 1.2, as releases before negotiation did. Applies at the next connection. */
    var galCompatibilityMode: Boolean
        get() = prefs.getBoolean("gal-compatibility-mode", false)
        set(value) { prefs.edit().putBoolean("gal-compatibility-mode", value).apply() }

    var fpsLimit: Int
        get() = prefs.getInt("fps-limit", 60)
        set(value) { prefs.edit().putInt("fps-limit", value).apply() }

    /**
     * Whether a wireless session on a radio with no 5 GHz band is asked for less than the settings
     * above say. On by default: measured on such a link, a full-rate stream carried no frame at all.
     */
    var narrowBandProfileCap: Boolean
        get() = prefs.getBoolean("narrow-band-profile-cap", true)
        set(value) { prefs.edit().putBoolean("narrow-band-profile-cap", value).apply() }

    /** Which Android display the projection uses, by [DisplayTargetPolicy.Mode] ordinal. */
    var preferredDisplayMode: Int
        get() = prefs.getInt("preferred-display-mode", DisplayTargetPolicy.Mode.DEFAULT.ordinal)
        set(value) { prefs.edit().putInt("preferred-display-mode", value).apply() }

    /** The display id the user picked, honoured only while [preferredDisplayMode] is SECONDARY. */
    var preferredDisplayId: Int
        get() = prefs.getInt("preferred-display-id", DisplayTargetPolicy.DEFAULT_DISPLAY_ID)
        set(value) { prefs.edit().putInt("preferred-display-id", value).apply() }

    /**
     * Whether to ask the phone for a second video stream for an auxiliary display. Off by default,
     * and while off the service discovery bytes do not change.
     */
    var auxDisplayEnabled: Boolean
        get() = prefs.getBoolean("aux-display-enabled", false)
        set(value) { prefs.edit().putBoolean("aux-display-enabled", value).apply() }

    /** Where the second stream goes: an Android display, the network, or a USB adapter. */
    var auxOutput: SecondScreenOutputPolicy.Output
        get() = SecondScreenOutputPolicy.Output.of(prefs.getString("aux-output", null))
        set(value) { prefs.edit().putString("aux-output", value.name).apply() }

    /** Which of [SecondScreenOutputPolicy.NETWORK_SIZES] a network receiver is sent. */
    var auxNetworkSize: Int
        get() = prefs.getInt("aux-network-size", 0)
        set(value) { prefs.edit().putInt("aux-network-size", value).apply() }

    /**
     * The part of the network stream's frame a receiver shows, for a panel that is not a standard
     * shape; 0 is the whole frame. See [SecondScreenOutputPolicy.networkPictureTarget].
     */
    var auxNetworkPictureWidth: Int
        get() = prefs.getInt("aux-network-picture-width", 0)
        set(value) { prefs.edit().putInt("aux-network-picture-width", value).apply() }

    var auxNetworkPictureHeight: Int
        get() = prefs.getInt("aux-network-picture-height", 0)
        set(value) { prefs.edit().putInt("aux-network-picture-height", value).apply() }

    /** The TCP port the network stream listens on. */
    var auxNetworkPort: Int
        get() = NetworkStreamPolicy.portOrDefault(prefs.getInt("aux-network-port", NetworkStreamPolicy.DEFAULT_PORT))
        set(value) { prefs.edit().putInt("aux-network-port", value).apply() }

    /** The IPv4 address the RTP push sends to; empty until the user types one. */
    var auxRtpDestination: String
        get() = prefs.getString("aux-rtp-destination", RtpDestinationPolicy.DEFAULT_DESTINATION) ?: RtpDestinationPolicy.DEFAULT_DESTINATION
        set(value) { prefs.edit().putString("aux-rtp-destination", value).apply() }

    /** The UDP port the RTP push sends to. */
    var auxRtpPort: Int
        get() = RtpDestinationPolicy.portOrDefault(prefs.getInt("aux-rtp-port", RtpDestinationPolicy.DEFAULT_PORT))
        set(value) { prefs.edit().putInt("aux-rtp-port", value).apply() }

    /** Seconds between the RTP push's keyframe requests while none arrives; 0 is off.
     * Stored in milliseconds; the pre-4.2 seconds value is migrated once. */
    var auxRtpRefreshMs: Long
        get() = RtpRefreshPolicy.intervalOrDefault(migratedRtpRefreshMs())
        set(value) { prefs.edit().putLong("aux-rtp-refresh-ms", value).apply() }

    private fun migratedRtpRefreshMs(): Long {
        if (prefs.contains("aux-rtp-refresh-ms")) return prefs.getLong("aux-rtp-refresh-ms", RtpRefreshPolicy.DEFAULT_INTERVAL_MS)
        val oldSeconds = prefs.getInt("aux-rtp-refresh-seconds", -1)
        if (oldSeconds >= 0) {
            val ms = RtpRefreshPolicy.intervalOrDefault(oldSeconds * 1000L)
            prefs.edit().putLong("aux-rtp-refresh-ms", ms).remove("aux-rtp-refresh-seconds").apply()
            return ms
        }
        return RtpRefreshPolicy.DEFAULT_INTERVAL_MS
    }

    /** The stream's own profile and parameter sets for the settings SDP; empty until a session ran. */
    var auxRtpStreamParameters: String
        get() = prefs.getString("aux-rtp-stream-parameters", "") ?: ""
        set(value) { prefs.edit().putString("aux-rtp-stream-parameters", value).apply() }

    /** The MacroSilicon adapter's HDMI mode; the chip does not scale, so this is the panel's size. */
    var ms912xMode: Ms912xMode
        get() = Ms912xModes.modeOf(prefs.getString("ms912x-mode", null))
        set(value) { prefs.edit().putString("ms912x-mode", value.name).apply() }

    /** The pixel format sent to the MacroSilicon adapter. */
    var ms912xFormat: Ms912xWireFormat
        get() = Ms912xModes.formatOf(prefs.getString("ms912x-format", null))
        set(value) { prefs.edit().putString("ms912x-format", value.name).apply() }

    /**
     * The size the Open Headunit USB display last reported, so it can be announced when the device
     * cannot be asked in time. Null until one has answered.
     */
    var usbDisplayLastTarget: SecondScreenOutputPolicy.Target?
        get() {
            val w = prefs.getInt("usb-display-width", 0)
            val h = prefs.getInt("usb-display-height", 0)
            return if (w > 0 && h > 0) SecondScreenOutputPolicy.Target(w, h, prefs.getInt("usb-display-dpi", 160)) else null
        }
        set(value) {
            prefs.edit()
                .putInt("usb-display-width", value?.widthPx ?: 0)
                .putInt("usb-display-height", value?.heightPx ?: 0)
                .putInt("usb-display-dpi", value?.densityDpi ?: 160)
                .apply()
        }

    /** The Android display the auxiliary stream is shown on. */
    var auxDisplayId: Int
        get() = prefs.getInt("aux-display-id", DisplayTargetPolicy.DEFAULT_DISPLAY_ID)
        set(value) { prefs.edit().putInt("aux-display-id", value).apply() }

    /** Whether the second sink is announced as an auxiliary display or as the instrument cluster. */
    var auxDisplayRole: AuxDisplayProfilePolicy.Role
        get() = AuxDisplayProfilePolicy.roleOrDefault(prefs.getString("aux-display-role", null))
        set(value) { prefs.edit().putString("aux-display-role", value.name).apply() }

    /** What the auxiliary display opens with: the navigation map, or the turn card. */
    var auxDisplayContent: Int
        get() = prefs.getInt("aux-display-content", AuxDisplayProfilePolicy.KEYCODE_NAVIGATION)
        set(value) { prefs.edit().putInt("aux-display-content", value).apply() }

    // Persisted synchronously (.commit()) so aggressive head-unit task killers cannot drop
    // onboarding completion when the user tabs out or closes the app right after finishing/skipping.
    var hasAcceptedDisclaimer: Boolean
        get() = prefs.getBoolean("has-accepted-disclaimer", false)
        @SuppressLint("ApplySharedPref")
        set(value) { prefs.edit().putBoolean("has-accepted-disclaimer", value).commit() }

    var hasCompletedSetupWizard: Boolean
        get() = prefs.getBoolean("has-completed-setup-wizard", false)
        @SuppressLint("ApplySharedPref")
        set(value) { prefs.edit().putBoolean("has-completed-setup-wizard", value).commit() }

    // Version of the onboarding flow the user has already seen. When this is lower than
    // CURRENT_ONBOARDING_VERSION the wizard is shown again (so upgraders see new steps once).
    // Migration: users who finished the old dialog wizard are treated as having seen version 1.
    var onboardingVersion: Int
        get() {
            if (!prefs.contains("onboarding-version") &&
                prefs.getBoolean("has-completed-setup-wizard", false)) {
                return 1
            }
            return prefs.getInt("onboarding-version", 0)
        }
        @SuppressLint("ApplySharedPref")
        set(value) { prefs.edit().putInt("onboarding-version", value).commit() }

    // One-shot: the wizard changed the rendering backend, so on the next projection we ask the user
    // to confirm the picture is visible (a wrong renderer can leave a black screen while audio still
    // works, and a broken SurfaceView cannot be detected automatically). See issue #767.
    var pendingRendererConfirm: Boolean
        get() = prefs.getBoolean("pending-renderer-confirm", false)
        set(value) { prefs.edit().putBoolean("pending-renderer-confirm", value).apply() }

    // How the user primarily connects. Drives which options are surfaced in the Basic tab
    // (e.g. cable users do not see the Wireless Connection group there). UNSET shows everything.
    var primaryConnection: ConnectionKind
        get() = ConnectionKind.fromInt(prefs.getInt("primary-connection", ConnectionKind.UNSET.value))
        set(value) { prefs.edit().putInt("primary-connection", value.value).apply() }

    /**
     * The connection types the user actually uses (multi-select). Drives which settings are shown.
     * Empty = nothing chosen yet, so everything is shown. Migrated once from the legacy
     * single-choice [primaryConnection].
     */
    var connectionModes: Set<ConnectionMode>
        get() {
            val stored = prefs.getStringSet("connection-modes", null)
            if (stored != null) return stored.mapNotNull { ConnectionMode.fromKey(it) }.toSet()
            val migrated = migrateLegacyConnectionModes()
            connectionModes = migrated
            return migrated
        }
        set(value) {
            prefs.edit().putStringSet("connection-modes", value.map { it.key }.toSet()).apply()
            syncUsbSelectedToDeviceStorage(context, UsbSelectionPolicy.usbSelected(value))
        }

    private fun migrateLegacyConnectionModes(): Set<ConnectionMode> = when (primaryConnection) {
        ConnectionKind.USB_CABLE, ConnectionKind.USB_WIRELESS_ADAPTER -> setOf(ConnectionMode.USB)
        ConnectionKind.WIFI, ConnectionKind.NATIVE_AA -> setOf(ConnectionMode.WIFI)
        ConnectionKind.SELF_MODE -> setOf(ConnectionMode.SELF)
        ConnectionKind.ALL -> setOf(ConnectionMode.USB, ConnectionMode.WIFI)
        ConnectionKind.UNSET -> emptySet()
    }

    /** Whether USB-related settings should be shown (empty selection shows everything). */
    fun showsUsb(): Boolean = UsbSelectionPolicy.usbSelected(connectionModes)
    /** Whether WiFi/wireless settings should be shown (empty selection shows everything). */
    fun showsWifi(): Boolean = connectionModes.isEmpty() || ConnectionMode.WIFI in connectionModes
    /** The external-GPS choice only applies when a phone is connected; false only for Self-only. */
    fun showsExternalGps(): Boolean = showsAndroidAuto() && (showsUsb() || showsWifi())

    /** Whether Self Mode settings should be shown (Android Auto only). */
    fun showsSelf(): Boolean = showsAndroidAuto() && (connectionModes.isEmpty() || ConnectionMode.SELF in connectionModes)

    /**
     * Which projection platform(s) the user uses. Drives which settings, wizard steps, and
     * background listeners are active. Migrated once: existing users with CarPlay already enabled
     * default to [ProjectionPlatform.BOTH], everyone else to [ProjectionPlatform.ANDROID_AUTO].
     */
    enum class ProjectionPlatform(val key: String) {
        ANDROID_AUTO("android_auto"),
        CARPLAY("carplay"),
        BOTH("both");

        val includesAndroidAuto: Boolean get() = this != CARPLAY
        val includesCarPlay: Boolean get() = this != ANDROID_AUTO

        companion object {
            fun fromKey(key: String?): ProjectionPlatform? = values().firstOrNull { it.key == key }
        }
    }

    var projectionPlatform: ProjectionPlatform
        get() {
            val stored = ProjectionPlatform.fromKey(prefs.getString("projection-platform", null))
            if (stored != null) return stored
            val migrated = if (carPlayNativeEnabled || carPlayBoxEnabled) {
                ProjectionPlatform.BOTH
            } else {
                ProjectionPlatform.ANDROID_AUTO
            }
            projectionPlatform = migrated
            return migrated
        }
        set(value) {
            prefs.edit().putString("projection-platform", value.key).apply()
        }

    fun showsAndroidAuto(): Boolean = projectionPlatform.includesAndroidAuto
    fun showsCarPlay(): Boolean = projectionPlatform.includesCarPlay

    var autoConnectLastSession: Boolean
        get() = prefs.getBoolean("auto-connect-last-session", false)
        set(value) { prefs.edit().putBoolean("auto-connect-last-session", value).apply() }

    var autoConnectSingleUsbDevice: Boolean
        get() = prefs.getBoolean("auto-connect-single-usb", false)
        set(value) { prefs.edit().putBoolean("auto-connect-single-usb", value).apply() }

    var lastConnectionType: String
        get() = prefs.getString("last-connection-type", "")!!
        set(value) { prefs.edit().putString("last-connection-type", value).apply() }

    var lastConnectionIp: String
        get() = prefs.getString("last-connection-ip", "")!!
        set(value) { prefs.edit().putString("last-connection-ip", value).apply() }

    var lastConnectionUsbDevice: String
        get() = prefs.getString("last-connection-usb-device", "")!!
        set(value) { prefs.edit().putString("last-connection-usb-device", value).apply() }

    fun saveLastConnection(type: String, ip: String = "", usbDevice: String = "") {
        lastConnectionType = type
        lastConnectionIp = ip
        lastConnectionUsbDevice = usbDevice
    }

    fun clearLastConnection() {
        lastConnectionType = ""
        lastConnectionIp = ""
        lastConnectionUsbDevice = ""
    }

    /**
     * Whether the head unit records at all. Off leaves the microphone to the phone.
     *
     * Off does not omit the microphone service: Android Auto's required-service check refuses a
     * head unit that does not declare one. It declares it, declines every request, and sends
     * nothing, which is what frees the physical microphone for a Bluetooth headset or intercom.
     */
    var useHeadUnitMicrophone: Boolean
        get() = prefs.getBoolean("use-head-unit-microphone", true)
        set(value) {
            prefs.edit().putBoolean("use-head-unit-microphone", value).apply()
        }

    var enableAudioSink: Boolean
        get() = prefs.getBoolean("enable-audio-sink", true)
        set(value) { prefs.edit().putBoolean("enable-audio-sink", value).apply() }

    // Make a session a map screen: keep guidance (and the system sounds Android Auto requires),
    // drop the media sink so no music is sent, and withhold the hands-free address so Android Auto
    // keeps telephony disabled and calls stay on the phone. Off leaves service discovery exactly
    // as it was before this setting existed. See AudioSinkAnnouncementPolicy and
    // BluetoothAnnouncePolicy for the two halves.
    var mapsAudioOnly: Boolean
        get() = prefs.getBoolean("maps-audio-only", false)
        set(value) { prefs.edit().putBoolean("maps-audio-only", value).apply() }

    var staticAudioFocus: Boolean
        get() = prefs.getBoolean("static-audio-focus", false)
        set(value) { prefs.edit().putBoolean("static-audio-focus", value).apply() }

    // Whether AA playback takes system audio focus, so another local player (typically the car
    // radio) pauses while it runs. AUTO takes it until the phone is seen cutting its own audio in
    // response, which is what happens when this head unit is its Bluetooth A2DP sink. See
    // PlaybackFocusPolicy for the whole story; ALWAYS and NEVER are the manual overrides.
    var playbackFocusMode: PlaybackFocusPolicy.Mode
        get() = PlaybackFocusPolicy.Mode.fromInt(
            prefs.getInt("playback-focus-mode", PlaybackFocusPolicy.Mode.AUTO.value)
        )
        set(value) { prefs.edit().putInt("playback-focus-mode", value.value).apply() }

    // What AUTO learned: taking system audio focus stops the phone's own playback on this head
    // unit, so stop asking for it. Remembered because the trial that finds it out costs the user a
    // couple of interrupted tracks, and there is no reason to pay that at every connect. Re-picking
    // the focus mode clears it, which is the way back from a false positive.
    var playbackFocusSelfDefeating: Boolean
        get() = prefs.getBoolean("playback-focus-self-defeating", false)
        set(value) { prefs.edit().putBoolean("playback-focus-self-defeating", value).apply() }

    // Whether the physical media buttons reach Android Auto, or are left to the Bluetooth side that
    // may already act on the same press — two consumers of one button skip two tracks. See
    // MediaKeyRoutingPolicy. ALWAYS is the stored zero value so an unset preference keeps the
    // behaviour every existing install has.
    var mediaKeyRouting: MediaKeyRoutingPolicy.Mode
        get() = MediaKeyRoutingPolicy.Mode.fromInt(
            prefs.getInt("media-key-routing", MediaKeyRoutingPolicy.Mode.ALWAYS.value)
        )
        set(value) { prefs.edit().putInt("media-key-routing", value.value).apply() }

    // Whether the hardware volume buttons go to the phone through Android Auto instead of changing
    // this head unit's own volume. For a phone that keeps its audio (Audio Sink off, or playing to
    // the car over Bluetooth), where the local volume controls nothing Android Auto plays. Off is
    // the stored default, so an unset preference keeps the behaviour every existing install has.
    // Speed-dependent volume sends its steps the same way.
    var volumeKeysToPhone: Boolean
        get() = prefs.getBoolean("volume-keys-to-phone", false)
        set(value) { prefs.edit().putBoolean("volume-keys-to-phone", value).apply() }

    // Speed-dependent volume from this head unit's GPS; see SpeedVolumePolicy. OFF is the stored
    // zero value, so an unset preference leaves the volume alone.
    var speedVolumeMode: SpeedVolumePolicy.Mode
        get() = SpeedVolumePolicy.Mode.fromInt(
            prefs.getInt("speed-volume-mode", SpeedVolumePolicy.Mode.OFF.value)
        )
        set(value) { prefs.edit().putInt("speed-volume-mode", value.value).apply() }

    var separateAudioStreams: Boolean
        get() = prefs.getBoolean("separate-audio-streams", false)
        set(value) { prefs.edit().putBoolean("separate-audio-streams", value).apply() }

    // Which system stream each Android Auto audio channel is played on, stored as the
    // AudioManager.STREAM_* constant. Named after the AudioStreamType the channel is declared as
    // in ServiceDiscoveryResponse - MEDIA on ID_AUD, SPEECH on ID_AU1, SYSTEM on ID_AU2 - because
    // the Android stream a channel is pointed at is exactly what these choose, and naming them
    // after the streams instead made the two impossible to talk about apart.
    //
    // The defaults reproduce the mapping that separate streams always used, so an install that
    // never opens the screen behaves exactly as before; the pickers exist because head units route
    // the streams differently (a unit whose amplifier only unmutes on STREAM_MUSIC needs the
    // guidance channel moved off STREAM_VOICE_CALL to be heard at all).
    //
    // Only the media stream applies while separateAudioStreams is off: every channel then shares
    // it, which is what "a single multimedia stream" means.
    var mediaAudioStream: Int
        get() = prefs.getInt("media-audio-stream", AudioManager.STREAM_MUSIC)
        set(value) { prefs.edit().putInt("media-audio-stream", value).apply() }

    var guidanceAudioStream: Int
        get() = prefs.getInt("guidance-audio-stream", AudioManager.STREAM_VOICE_CALL)
        set(value) { prefs.edit().putInt("guidance-audio-stream", value).apply() }

    var systemAudioStream: Int
        get() = prefs.getInt("system-audio-stream", AudioManager.STREAM_NOTIFICATION)
        set(value) { prefs.edit().putInt("system-audio-stream", value).apply() }

    // Whether audio plays on the streams above or as car audio usages; see AudioRoutingPolicy. AUTO
    // is the stored zero value and means streams on anything but an Android Automotive OS car, so an
    // unset preference keeps the behaviour every existing install has.
    var audioRouting: AudioRoutingPolicy.Mode
        get() = AudioRoutingPolicy.Mode.fromInt(
            prefs.getInt("audio-routing", AudioRoutingPolicy.Mode.AUTO.value)
        )
        set(value) { prefs.edit().putInt("audio-routing", value.value).apply() }

    /** True on an Android Automotive OS car: a device that declares FEATURE_AUTOMOTIVE. */
    val isAutomotiveDevice: Boolean
        get() = try {
            context.packageManager.hasSystemFeature(AudioRoutingPolicy.FEATURE_AUTOMOTIVE)
        } catch (e: Exception) {
            false
        }

    /** Whether the saved [audioRouting] means car audio usages on this device. */
    val usesCarAudioUsages: Boolean
        get() = AudioRoutingPolicy.usesCarUsages(audioRouting, isAutomotiveDevice, Build.VERSION.SDK_INT)

    var micInputSource: Int
        get() = prefs.getInt("mic-input-source", 0) // Default: DEFAULT
        set(value) { prefs.edit().putInt("mic-input-source", value).apply() }

    /**
     * Preferred microphone input device key (`<type>|<address>|<productName>`) on API 23+,
     * or empty string for Automatic (System Default). Falls back automatically when offline.
     */
    var micPreferredDevice: String
        get() = prefs.getString("mic-preferred-device", "") ?: ""
        set(value) { prefs.edit().putString("mic-preferred-device", value).apply() }

    // Keep the existing default when this key is absent. Explicit low-latency choices
    // still use the adaptive sink, and saved values are never migrated implicitly.
    var audioLatencyMultiplier: Int
        get() = prefs.getInt("audio-latency-multiplier", com.andrerinas.openheadunit.decoder.audio.AudioJitterBufferPolicy.DEFAULT_MULTIPLIER)
        set(value) { prefs.edit().putInt("audio-latency-multiplier", value).apply() }

    // Chunks the audio thread may hold before it starts dropping, or 0 for no limit. Bounded by
    // default: with no limit a link that stalls for a few hundred milliseconds hands over the
    // backlog in one burst and every chunk of it is played, so audio ends up running that far
    // behind the picture and never catches up. Dropping instead costs a moment of sound and keeps
    // the two together. 0 remains selectable for anyone who prefers the gap-free audio.
    //
    // The bound has to clear the window we hand the phone, or we drop sound the protocol told it
    // to send: AapControl advertises max_unacked 30 for wireless audio, so a burst that size is
    // legal and must fit. A chunk is one AAP message and its duration follows the channel's
    // config: around 20ms on 48kHz stereo media, several times that on the 16kHz mono guidance
    // channel, so this cannot be stated in milliseconds from here.
    var audioQueueCapacity: Int
        get() = prefs.getInt("audio-queue-capacity", 50)
        set(value) { prefs.edit().putInt("audio-queue-capacity", value).apply() }

    var audioMatchingMode: com.andrerinas.openheadunit.decoder.audio.AudioTimeCorrectionMode
        get() = com.andrerinas.openheadunit.decoder.audio.AudioTimeCorrectionMode.fromPreference(
            prefs.getString("audio-matching-mode", null))
        set(value) { prefs.edit().putString("audio-matching-mode", value.preferenceValue).apply() }

    var useAacAudio: Boolean
        get() = prefs.getBoolean("use-aac-audio", false)
        set(value) { prefs.edit().putBoolean("use-aac-audio", value).apply() }

    // Experimental backend: keep AudioTrack unless the user explicitly opts in.
    var useAAudioOutput: Boolean
        get() = prefs.getBoolean("use-aaudio-output", false)
        set(value) { prefs.edit().putBoolean("use-aaudio-output", value).apply() }

    var micEchoCanceler: Boolean
        get() = prefs.getBoolean("mic-echo-canceler", false)
        set(value) { prefs.edit().putBoolean("mic-echo-canceler", value).apply() }

    // Attach dummy Equalizer effect to AudioTrack/AudioMixer session to force HW DSP hardware routing
    var attachHwDspEqualizer: Boolean
        get() = prefs.getBoolean("attach_hw_dsp_equalizer", false)
        set(value) { prefs.edit().putBoolean("attach_hw_dsp_equalizer", value).apply() }

    var micNoiseSuppressor: Boolean
        get() = prefs.getBoolean("mic-noise-suppressor", false)
        set(value) { prefs.edit().putBoolean("mic-noise-suppressor", value).apply() }

    var micAutoGainControl: Boolean
        get() = prefs.getBoolean("mic-auto-gain-control", false)
        set(value) { prefs.edit().putBoolean("mic-auto-gain-control", value).apply() }

    var useNativeSsl: Boolean
        get() = prefs.getBoolean("use-native-ssl", false)
        set(value) { prefs.edit().putBoolean("use-native-ssl", value).apply() }

    var autoStartSelfMode: Boolean
        get() = prefs.getBoolean("auto-start-self-mode", false)
        set(value) { prefs.edit().putBoolean("auto-start-self-mode", value).apply() }

    var autoConnectDelaySeconds: Int
        get() = prefs.getInt("auto-connect-delay-seconds", 0)
        set(value) { prefs.edit().putInt("auto-connect-delay-seconds", value).apply() }

    var autoStartOnUsb: Boolean
        get() = prefs.getBoolean("auto-start-on-usb", false)
        set(value) { prefs.edit().putBoolean("auto-start-on-usb", value).apply() }

    var autoStartOnBoot: Boolean
        get() = prefs.getBoolean("auto-start-on-boot", false)
        set(value) { prefs.edit().putBoolean("auto-start-on-boot", value).apply() }

    /** With [autoStartOnBoot], start only the service and leave the screen to the phone connecting. */
    var autoStartOnBootInBackground: Boolean
        get() = prefs.getBoolean("auto-start-on-boot-in-background", false)
        set(value) { prefs.edit().putBoolean("auto-start-on-boot-in-background", value).apply() }

    var autoStartOnScreenOn: Boolean
        get() = prefs.getBoolean("auto-start-on-screen-on", false)
        set(value) { prefs.edit().putBoolean("auto-start-on-screen-on", value).apply() }

    var autoStartOnWifi: Boolean
        get() = prefs.getBoolean("auto-start-on-wifi", false)
        set(value) { prefs.edit().putBoolean("auto-start-on-wifi", value).apply() }

    var autoStartWifiSsid: String
        get() = prefs.getString("auto-start-wifi-ssid", "")!!
        set(value) { prefs.edit().putString("auto-start-wifi-ssid", value).apply() }

    var listenForUsbDevices: Boolean
        get() = prefs.getBoolean("listen-for-usb-devices", true)
        set(value) { prefs.edit().putBoolean("listen-for-usb-devices", value).apply() }

    /** When true, request USB permission automatically if Android's attach handler did not grant it. */
    var autoRequestUsbPermission: Boolean
        get() = prefs.getBoolean(KEY_AUTO_REQUEST_USB_PERMISSION, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_REQUEST_USB_PERMISSION, value).apply() }

    /** When true, the home screen presents USB connections as wireless (for USB wireless dongles). */
    var usbWirelessDongle: Boolean
        get() = prefs.getBoolean(KEY_USB_WIRELESS_DONGLE, false)
        set(value) { prefs.edit().putBoolean(KEY_USB_WIRELESS_DONGLE, value).apply() }

    /** "Connect when plugged in": whether a plug-in switches the phone. Off, the plug-in opens the app. */
    var usbConnectOnPlugIn: Boolean
        get() = prefs.getBoolean(KEY_USB_CONNECT_ON_PLUG_IN, UsbPlugInPolicy.DEFAULT_CONNECT_ON_PLUG_IN)
        set(value) { prefs.edit().putBoolean(KEY_USB_CONNECT_ON_PLUG_IN, value).apply() }

    /** [autoStartOnUsb] as the automatic USB paths read it; the stored value and its mirror stay raw. */
    val effectiveAutoStartOnUsb: Boolean
        get() = UsbAutoStartPolicy.effective(autoStartOnUsb, usbConnectOnPlugIn, listenForUsbDevices)

    val effectiveConnectOnPlugIn: Boolean
        get() = UsbPlugInPolicy.connectsOnPlugIn(usbConnectOnPlugIn, listenForUsbDevices)

    var usbBlacklist: Set<String>
        @Synchronized get() = prefs.getStringSet(KEY_USB_BLACKLIST, null)?.toSet() ?: emptySet()
        @Synchronized set(value) { storeUsbBlacklist(UsbBlacklistPolicy.normalise(value)) }

    fun formatUsbVidPidDisplay(vid: Int, pid: Int): String = Companion.formatUsbVidPidDisplay(vid, pid)

    @Synchronized
    fun isUsbDeviceBlacklisted(device: UsbDevice): Boolean = UsbBlacklistPolicy.isBlacklisted(
        usbBlacklist, UsbDeviceCompat.blacklistKey(device), device.vendorId, device.productId
    )

    @Synchronized
    fun addUsbDeviceToBlacklist(device: UsbDevice) {
        storeUsbBlacklist(UsbBlacklistPolicy.add(usbBlacklist, UsbDeviceCompat.blacklistKey(device)))
    }

    @Synchronized
    fun removeUsbDeviceFromBlacklist(device: UsbDevice) {
        storeUsbBlacklist(UsbBlacklistPolicy.remove(
            usbBlacklist, UsbDeviceCompat.blacklistKey(device), device.vendorId, device.productId
        ))
    }

    /**
     * Every write goes through here so the device-protected mirror can never fall behind. The
     * mirror is what [isUsbDeviceBlacklisted] reads on a locked boot, where credential storage
     * is unavailable and the check used to be skipped entirely.
     */
    private fun storeUsbBlacklist(value: Set<String>) {
        prefs.edit().putStringSet(KEY_USB_BLACKLIST, value).apply()
        syncUsbBlacklistToDeviceStorage(context, value)
    }

    var showToastMessages: Boolean
        get() = prefs.getBoolean("show-toast-messages", true)
        set(value) { prefs.edit().putBoolean("show-toast-messages", value).apply() }

    var reopenOnReconnection: Boolean
        get() {
            if (isCarLauncherActive) return false
            return rawReopenOnReconnection
        }
        set(value) { rawReopenOnReconnection = value }

    var rawReopenOnReconnection: Boolean
        get() = prefs.getBoolean("reopen-on-reconnection", true)
        set(value) { prefs.edit().putBoolean("reopen-on-reconnection", value).apply() }

    var autoConnectPriorityOrder: List<String>
        get() {
            val stored = prefs.getString("auto-connect-priority-order", null)
            val order = if (stored.isNullOrEmpty()) {
                DEFAULT_AUTO_CONNECT_ORDER.toMutableList()
            } else {
                stored.split(",").toMutableList()
            }
            // Migration safety: append any missing methods at end
            for (method in DEFAULT_AUTO_CONNECT_ORDER) {
                if (method !in order) {
                    order.add(method)
                }
            }
            // Remove unknown methods
            order.retainAll(DEFAULT_AUTO_CONNECT_ORDER)
            return order
        }
        set(value) {
            prefs.edit().putString("auto-connect-priority-order", value.joinToString(",")).apply()
        }

    var autoStartBluetoothDeviceMacs: Set<String>
        get() {
            var macs = prefs.getStringSet("auto-start-bt-macs", null)
            if (macs == null) {
                val legacyMac = prefs.getString("auto-start-bt-mac", "") ?: ""
                macs = if (legacyMac.isNotEmpty()) setOf(legacyMac) else emptySet()
                prefs.edit().putStringSet("auto-start-bt-macs", macs).apply()
            }
            return macs
        }
        set(value) {
            prefs.edit().putStringSet("auto-start-bt-macs", value).apply()
        }

    var autoStartBluetoothDeviceName: String
        get() = prefs.getString("auto-start-bt-name", "")!!
        set(value) { prefs.edit().putString("auto-start-bt-name", value).apply() }

    /**
     * Phones the auto-start offer has already been answered for, so a "no" is not asked twice.
     *
     * Keyed by address rather than a single flag: a new phone in the car is a new question, and the
     * answer given about the old one says nothing about it.
     */
    var autoStartOfferAnsweredMacs: Set<String>
        get() = prefs.getStringSet("auto-start-offer-answered-macs", null) ?: emptySet()
        set(value) { prefs.edit().putStringSet("auto-start-offer-answered-macs", value).apply() }

    var autoStartBluetoothDeviceMac: String
        get() = autoStartBluetoothDeviceMacs.firstOrNull() ?: ""
        set(value) {
            val current = autoStartBluetoothDeviceMacs.toMutableSet()
            if (value.isNotEmpty()) {
                current.add(value)
            } else {
                current.clear()
            }
            autoStartBluetoothDeviceMacs = current
        }

    /**
     * Devices whose Bluetooth link going away ends a session. Deliberately not the auto-start list,
     * which doubles as the wake-poke targets. Read after unlock only, so no device-protected mirror.
     */
    var autoDisconnectBluetoothDeviceMacs: Set<String>
        get() = prefs.getStringSet("auto-disconnect-bt-macs", null) ?: emptySet()
        set(value) { prefs.edit().putStringSet("auto-disconnect-bt-macs", value).apply() }

    /** Grace period before a watched device's absence counts. 0 ends the session at once. */
    var autoDisconnectBtDelaySeconds: Int
        get() = prefs.getInt("auto-disconnect-bt-delay-seconds", 5)
        set(value) { prefs.edit().putInt("auto-disconnect-bt-delay-seconds", value).apply() }

    /** Ends the session when external power is lost; see ExternalPowerDisconnectPolicy. */
    var externalPowerDisconnect: Boolean
        get() = prefs.getBoolean("external-power-disconnect", false)
        set(value) { prefs.edit().putBoolean("external-power-disconnect", value).apply() }

    var externalPowerDisconnectDelaySeconds: Int
        get() = prefs.getInt("external-power-disconnect-delay-seconds", ExternalPowerDisconnectPolicy.DEFAULT_DELAY_SECONDS)
        set(value) { prefs.edit().putInt("external-power-disconnect-delay-seconds", value).apply() }

    /** Also turns the screen off after the disconnect; needs the force-lock device admin grant. */
    var externalPowerScreenOff: Boolean
        get() = prefs.getBoolean("external-power-screen-off", false)
        set(value) { prefs.edit().putBoolean("external-power-screen-off", value).apply() }

    var appLanguage: String
        get() = prefs.getString("app-language", "")!!
        set(value) { prefs.edit().putString("app-language", value).apply() }

    // Per-channel playback gain, as a percentage offset applied by AudioDecoder.setGain. Named
    // after the channel each one drives - MEDIA on ID_AUD, guidance on ID_AU1, system sounds on
    // ID_AU2 - which is not what the stored keys say: "assistant" and "navigation" were the old
    // names for the last two, and ID_AU2 was never the navigation channel (spoken directions
    // arrive on ID_AU1 with the assistant). The keys keep the old spelling because they are
    // shipped data and renaming them would reset every existing user's offsets.
    var mediaVolumeOffset: Int
        get() = prefs.getInt("media-volume-offset", 0)
        set(value) { prefs.edit().putInt("media-volume-offset", value).apply() }

    var guidanceVolumeOffset: Int
        get() = prefs.getInt("assistant-volume-offset", 0)
        set(value) { prefs.edit().putInt("assistant-volume-offset", value).apply() }

    var systemVolumeOffset: Int
        get() = prefs.getInt("navigation-volume-offset", 0)
        set(value) { prefs.edit().putInt("navigation-volume-offset", value).apply() }

    // Custom loading screen
    var loadingScreenMediaPath: String
        get() = prefs.getString("loading-screen-media-path", "")!!
        set(value) { prefs.edit().putString("loading-screen-media-path", value).apply() }

    var loadingScreenMediaType: String
        get() = prefs.getString("loading-screen-media-type", "")!!
        set(value) { prefs.edit().putString("loading-screen-media-type", value).apply() }

    var loadingScreenShowText: Boolean
        get() = prefs.getBoolean("loading-screen-show-text", false)
        set(value) { prefs.edit().putBoolean("loading-screen-show-text", value).apply() }

    var loadingScreenKeepAspectRatio: Boolean
        get() = prefs.getBoolean("loading-screen-keep-aspect-ratio", true)
        set(value) { prefs.edit().putBoolean("loading-screen-keep-aspect-ratio", value).apply() }

    var loadingScreenLoopVideo: Boolean
        get() = prefs.getBoolean("loading-screen-loop-video", true)
        set(value) { prefs.edit().putBoolean("loading-screen-loop-video", value).apply() }

    var loadingScreenScalePercent: Int
        get() = prefs.getInt("loading-screen-scale-percent", 100)
        set(value) { prefs.edit().putInt("loading-screen-scale-percent", value).apply() }

    // Custom home screen background image
    var homeBackgroundImagePath: String
        get() = prefs.getString("home-background-image-path", "") ?: ""
        set(value) { prefs.edit().putString("home-background-image-path", value).apply() }

    // Custom button colors for Home screen (0 = default gradient)
    var customSelfModeButtonColor: Int
        get() = prefs.getInt("custom-self-mode-button-color", 0)
        set(value) { prefs.edit().putInt("custom-self-mode-button-color", value).apply() }

    var customUsbButtonColor: Int
        get() = prefs.getInt("custom-usb-button-color", 0)
        set(value) { prefs.edit().putInt("custom-usb-button-color", value).apply() }

    var customWifiButtonColor: Int
        get() = prefs.getInt("custom-wifi-button-color", 0)
        set(value) { prefs.edit().putInt("custom-wifi-button-color", value).apply() }

    // Custom button scaling percentage for Home screen (default = 100%, valid range 60..120)
    var homeButtonScalePercent: Int
        get() {
            val saved = prefs.getInt("home-button-scale-percent", 100)
            return if (saved in 60..120) saved else 100
        }
        set(value) {
            val valid = if (value in 60..120) value else 100
            prefs.edit().putInt("home-button-scale-percent", valid).apply()
        }

    /** What each favorite slot holds, in slot order. See [FavoriteAppsPolicy]. */
    var homeFavoriteApps: List<FavoriteTarget>
        get() = FavoriteAppsPolicy.decode(prefs.getString("home-favorite-apps", "") ?: "")
        set(value) { prefs.edit().putString("home-favorite-apps", FavoriteAppsPolicy.encode(value)).apply() }

    /** The one-time hint on the launcher home that a touch and hold on an empty spot adds pages. */
    var homePagesHintShown: Boolean
        get() = prefs.getBoolean("home-pages-hint-shown", false)
        set(value) { prefs.edit().putBoolean("home-pages-hint-shown", value).apply() }

    /** The favorite apps on the launcher home; off, they are hidden but kept. */
    var showHomeFavoriteApps: Boolean
        get() = prefs.getBoolean("show-home-favorite-apps", true)
        set(value) { prefs.edit().putBoolean("show-home-favorite-apps", value).apply() }

    /** The widgets and their pages on the launcher home; off, they are hidden but kept. Until it is
     *  first saved it follows the favorites switch, which used to control both. */
    var showHomeWidgets: Boolean
        get() = prefs.getBoolean("show-home-widgets", showHomeFavoriteApps)
        set(value) { prefs.edit().putBoolean("show-home-widgets", value).apply() }

    /** How opaque the home's panels and tiles are, so a background image can show through. */
    var homeSurfaceOpacityPercent: Int
        get() = HomeSurfaceOpacityPolicy.clamp(prefs.getInt("home-surface-opacity-percent", HomeSurfaceOpacityPolicy.DEFAULT))
        set(value) { prefs.edit().putInt("home-surface-opacity-percent", HomeSurfaceOpacityPolicy.clamp(value)).apply() }

    /** Date and time on the home screen. Off by default: the driver asks for them. */
    var showHomeClock: Boolean
        get() = prefs.getBoolean("show-home-clock", false)
        set(value) { prefs.edit().putBoolean("show-home-clock", value).apply() }

    /** The speed this unit's GPS reports, on the home screen. Off by default, and it needs the
     *  location permission. */
    var showHomeSpeed: Boolean
        get() = prefs.getBoolean("show-home-speed", false)
        set(value) { prefs.edit().putBoolean("show-home-speed", value).apply() }

    /** The widgets shown under the main button, in order. See [HomeWidgetsPolicy]. */
    var homeWidgets: List<Int>
        get() = HomeWidgetsPolicy.decode(prefs.getString("home-widgets", "") ?: "")
        set(value) { prefs.edit().putString("home-widgets", HomeWidgetsPolicy.encode(value)).apply() }

    /** The widget pages the driver added after the main one, each with its widgets in order.
     *  See [HomePagesPolicy]. */
    var homeWidgetPages: List<List<Int>>
        get() = HomePagesPolicy.decode(prefs.getString("home-widget-pages", "") ?: "")
        set(value) { prefs.edit().putString("home-widget-pages", HomePagesPolicy.encode(value)).apply() }

    /** The app widget host every bound widget names. 0 until the first widget is added. */
    var homeWidgetHostId: Int
        get() = prefs.getInt("home-widget-host-id", 0)
        set(value) { prefs.edit().putInt("home-widget-host-id", value).apply() }

    @SuppressLint("ApplySharedPref")
    fun commit() {
        prefs.edit().commit()
    }

    @SuppressLint("ApplySharedPref")
    fun reset() {
        prefs.edit().clear().commit()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            syncAutoStartOnBootToDeviceStorage(context, false)
            syncAutoStartOnScreenOnToDeviceStorage(context, false)
            syncAutoStartOnUsbToDeviceStorage(context, false)
            syncUsbConnectOnPlugInToDeviceStorage(context, UsbPlugInPolicy.DEFAULT_CONNECT_ON_PLUG_IN)
            syncUsbSelectedToDeviceStorage(context, true)
            syncAutoStartOnWifiToDeviceStorage(context, false)
            syncListenForUsbDevicesToDeviceStorage(context, true)
            syncAutoStartBtMacToDeviceStorage(context, "")
            // The legacy key alone left the set AutoStartReceiver actually reads intact, so a
            // reset kept auto-starting on the old phone.
            syncAutoStartBtMacsToDeviceStorage(context, emptySet())
            syncUsbBlacklistToDeviceStorage(context, emptySet())
        }
    }

    enum class Resolution(val id: Int, val resName: String, val width: Int, val height: Int, val codec: Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType?) {
        AUTO(0, "Auto",0, 0, null),
        _800x480(1, "480p", 800, 480, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._800x480),
        _1280x720(2, "720p", 1280, 720, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._1280x720),
        _1920x1080(3, "1080p", 1920, 1080, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._1920x1080),
        _2560x1440(4, "1440p (2K)", 2560, 1440, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._2560x1440),
        _3840x2160(5, "2160p (4K)", 3840, 2160, Control.Service.MediaSinkService.VideoConfiguration.VideoCodecResolutionType._3840x2160);

        companion object {
            private val map = values().associateBy(Resolution::id)
            fun fromId(id: Int) = map[id]
            val allRes: Array<String>
                get() = values().map { it.resName }.toTypedArray()
            val allResolutions: Array<Resolution>
                get() = values()
        }
    }

    enum class SoftwareVideoDecoder(val value: Int) {
        DEVICE_MEDIACODEC(0),
        BUNDLED_FFMPEG(1);

        companion object {
            private val map = values().associateBy(SoftwareVideoDecoder::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class ConnectionKind(val value: Int) {
        UNSET(-1),
        USB_CABLE(0),
        USB_WIRELESS_ADAPTER(1),
        WIFI(2),
        NATIVE_AA(3),
        SELF_MODE(4),
        ALL(5);

        val isWireless: Boolean
            get() = this == USB_WIRELESS_ADAPTER || this == WIFI || this == NATIVE_AA

        /** Whether USB-only settings should be hidden for this connection choice. */
        fun hidesUsb(): Boolean = this == WIFI || this == NATIVE_AA || this == SELF_MODE

        /** Whether WiFi/Bluetooth settings should be hidden for this connection choice.
         * (Bluetooth is used to bridge WiFi, so it counts as WiFi scope.) */
        fun hidesWifi(): Boolean = this == USB_CABLE || this == USB_WIRELESS_ADAPTER || this == SELF_MODE

        companion object {
            private val map = values().associateBy(ConnectionKind::value)
            fun fromInt(value: Int) = map[value] ?: UNSET
        }
    }

    /** A connection type the user can pick in the multi-select (USB, WiFi or Self Mode). */
    enum class ConnectionMode(val key: String) {
        USB("usb"), WIFI("wifi"), SELF("self");

        companion object {
            fun fromKey(k: String) = values().firstOrNull { it.key == k }
        }
    }

    enum class NightMode(val value: Int) {
        AUTO(0),
        DAY(1),
        NIGHT(2),
        MANUAL_TIME(3),
        LIGHT_SENSOR(4),
        SCREEN_BRIGHTNESS(5),
        CAR_SIGNAL(6),
        LOCATION(7),
        SYSTEM(8),
        SYSTEM_SIGNAL(9);

        companion object {
            private val map = NightMode.values().associateBy(NightMode::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    var nightModeManualStart: Int
        get() = prefs.getInt("night-mode-manual-start", 1140) // Default 19:00 (19 * 60)
        set(value) {
            prefs.edit().putInt("night-mode-manual-start", value).apply()
        }

    var nightModeManualEnd: Int
        get() = prefs.getInt("night-mode-manual-end", 420) // Default 07:00 (7 * 60)
        set(value) {
            prefs.edit().putInt("night-mode-manual-end", value).apply()
        }

    // Shared fixed point used as the sunrise/sunset reference when [useFixedSunriseLocation]
    // is on. Used by BOTH the app theme (AppTheme.AUTO_SUNRISE) and the Android Auto night
    // mode (NightMode.AUTO) so head units without GPS still compute correct day/night.
    // Defaults mirror lastKnownLocation.
    var useFixedSunriseLocation: Boolean
        get() = prefs.getBoolean("use-fixed-sun-location", false)
        set(value) { prefs.edit().putBoolean("use-fixed-sun-location", value).apply() }

    var fixedSunriseLatitude: Double
        get() = java.lang.Double.longBitsToDouble(
            prefs.getLong("fixed-sun-latitude", (32.0864169).toRawBits())
        )
        set(value) {
            prefs.edit().putLong("fixed-sun-latitude", value.toRawBits()).apply()
        }

    var fixedSunriseLongitude: Double
        get() = java.lang.Double.longBitsToDouble(
            prefs.getLong("fixed-sun-longitude", (34.7557871).toRawBits())
        )
        set(value) {
            prefs.edit().putLong("fixed-sun-longitude", value.toRawBits()).apply()
        }


    // Suppresses the "internet required" notice before opening the map picker once the
    // user has chosen "don't show again".
    var hideMapInternetNotice: Boolean
        get() = prefs.getBoolean("hide-map-internet-notice", false)
        set(value) { prefs.edit().putBoolean("hide-map-internet-notice", value).apply() }

    // User-defined places (Home, Garage, ...) for the "Location (by area)" theme mode.
    var geofenceLocations: List<com.andrerinas.openheadunit.location.GeofenceLocation>
        get() = com.andrerinas.openheadunit.location.GeofenceLocation.listFromJson(
            prefs.getString("geofence-locations", "[]")
        )
        set(value) {
            val json = com.andrerinas.openheadunit.location.GeofenceLocation.listToJson(value)
            prefs.edit().putString("geofence-locations", json).apply()
        }

    // Appearance to use in "Location (by area)" mode when outside every saved place.
    var locationOutsideNight: Boolean
        get() = prefs.getBoolean("location-outside-night", false)
        set(value) { prefs.edit().putBoolean("location-outside-night", value).apply() }

    // App Theme independent threshold/time settings (separate from Night Mode)
    var appThemeThresholdLux: Int
        get() = prefs.getInt("app-theme-threshold-lux", 100)
        set(value) { prefs.edit().putInt("app-theme-threshold-lux", value).apply() }

    var appThemeThresholdBrightness: Int
        get() = prefs.getInt("app-theme-threshold-brightness", 100)
        set(value) { prefs.edit().putInt("app-theme-threshold-brightness", value).apply() }

    var appThemeManualStart: Int
        get() = prefs.getInt("app-theme-manual-start", 1140)
        set(value) { prefs.edit().putInt("app-theme-manual-start", value).apply() }

    var appThemeManualEnd: Int
        get() = prefs.getInt("app-theme-manual-end", 420)
        set(value) { prefs.edit().putInt("app-theme-manual-end", value).apply() }
    // The stored key keeps the old spelling: renaming it would reset the setting on every unit.
    var showPerformanceOverlay: Boolean
        get() = prefs.getBoolean("show-fps-counter", false)
        set(value) {
            prefs.edit().putBoolean("show-fps-counter", value).apply()
        }

    // A top corner or a custom place for the performance overlay, for a panel whose OEM bar covers part of it.
    var overlayPosition: OverlayPosition
        get() {
            val value = prefs.getInt("overlay-position", 0)
            return OverlayPosition.fromInt(value) ?: OverlayPosition.LEFT
        }
        set(value) {
            prefs.edit().putInt("overlay-position", value.value).apply()
        }

    // Used by OverlayPosition.CUSTOM only: the share of the free room left of and above the box.
    var overlayXPercent: Int
        get() = prefs.getInt("overlay-x-percent", 0).coerceIn(0, 100)
        set(value) { prefs.edit().putInt("overlay-x-percent", value.coerceIn(0, 100)).apply() }

    var overlayYPercent: Int
        get() = prefs.getInt("overlay-y-percent", 0).coerceIn(0, 100)
        set(value) { prefs.edit().putInt("overlay-y-percent", value.coerceIn(0, 100)).apply() }

    var overlayTextSizeSp: Int
        get() = PerformanceOverlayPolicy.clampTextSizeSp(
            prefs.getInt("overlay-text-size-sp", PerformanceOverlayPolicy.DEFAULT_TEXT_SIZE_SP)
        )
        set(value) {
            prefs.edit().putInt("overlay-text-size-sp", PerformanceOverlayPolicy.clampTextSizeSp(value)).apply()
        }

    val hasOverlayXPercent: Boolean
        get() = prefs.contains("overlay-x-percent")

    // One bit per overlay line; the default keeps all four.
    var overlayFields: Set<PerformanceOverlayField>
        get() = PerformanceOverlayPolicy.fromBits(
            prefs.getInt("overlay-fields", PerformanceOverlayPolicy.DEFAULT_BITS)
        )
        set(value) {
            prefs.edit().putInt("overlay-fields", PerformanceOverlayPolicy.toBits(value)).apply()
        }

    // Field names joined by commas, written only when changed (ADR 0001).
    var overlayOrder: List<PerformanceOverlayField>
        get() = PerformanceOverlayPolicy.normalizeOrder(prefs.getString("overlay-order", null))
        set(value) {
            prefs.edit().putString("overlay-order", value.joinToString(",") { it.name }).apply()
        }

    companion object {
        const val PREFS_NAME = "settings"

        const val KEY_BINDINGS = "key-bindings"

        /** Several instances share one prefs file, so the learned phones' seed locks here. */
        private val LEARNED_SEED_LOCK = Any()

        private val GESTURE_KEYS = listOf(
            "left-two-finger-gesture", "right-two-finger-gesture", "long-press-two-finger-gesture",
            "left-tap-two-finger-gesture", "right-tap-two-finger-gesture", "down-two-finger-gesture",
        ) + GestureSlot.values().map { it.key } + listOf(
            "gesture-edge-zone",
            "dim-opacity-percent", "night-overlay-text-size",
            "night-overlay-show-clock", "night-overlay-show-navigation", "night-overlay-show-track",
            "night-overlay-background"
        )

        const val CONNECTION_TYPE_WIFI = "wifi"
        const val CONNECTION_TYPE_USB = "usb"
        const val CONNECTION_TYPE_NEARBY = "nearby"

        /** SharedPreferences key; also used by [com.andrerinas.openheadunit.aap.AapService] for change listener. */
        const val KEY_SYNC_MEDIA_SESSION_AA_METADATA = "sync-media-session-aa-metadata"
        const val KEY_AUTO_RESUME_PLAYBACK_ON_RECONNECT = "auto-resume-playback-on-reconnect"

        /** SharedPreferences key; also used by [com.andrerinas.openheadunit.aap.AapService] for change listener. */
        const val KEY_LOG_LEVEL = "log-level"
        const val KEY_ALLOW_EXTERNAL_CONFIGURATION = "allow-external-configuration"
        const val KEY_NAVIGATION_UPDATE_SHARE_PACKAGES = "navigation-update-share-packages"
        const val KEY_REPORT_STOPPED_NEXT_CONNECTION = "report-stopped-next-connection"
        const val KEY_CARPLAY_NETWORK_PASSWORD = "carplay-network-password"
        const val KEY_LOG_SOURCE = "log-source"
        const val KEY_LOG_LOCATION = "log-location"
        /** Persist whether log capture should be active across restarts. */
        const val KEY_LOG_CAPTURE_ENABLED = "log-capture-enabled"

        const val KEY_MEDIA_VOLUME_OFFSET = "media-volume-offset"
        const val KEY_ASSISTANT_VOLUME_OFFSET = "assistant-volume-offset"
        const val KEY_NAVIGATION_VOLUME_OFFSET = "navigation-volume-offset"
        const val KEY_ENABLE_CAR_LAUNCHER = "enable-car-launcher"
        const val KEY_WIFI_DIRECT_BANDED_REFUSED_ON = "wifi-direct-banded-refused-on"

        const val AUTO_CONNECT_LAST_SESSION = "last-session"
        const val AUTO_CONNECT_SELF_MODE = "self-mode"
        const val AUTO_CONNECT_SINGLE_USB = "single-usb"

        val DEFAULT_AUTO_CONNECT_ORDER = listOf(
            AUTO_CONNECT_LAST_SESSION,
            AUTO_CONNECT_SELF_MODE,
            AUTO_CONNECT_SINGLE_USB
        )

        private const val DEVICE_PREFS_NAME = "settings_device_protected"
        const val KEY_USB_BLACKLIST = "usb-blacklist"

        fun formatUsbVidPidDisplay(vid: Int, pid: Int): String =
            String.format(java.util.Locale.US, "VID: 0x%04X, PID: 0x%04X", vid, pid)

        /**
         * Reads the USB blacklist from device-protected storage, so a blacklisted device is
         * refused during a locked boot too. Falls back to regular prefs below API 24.
         */
        fun isUsbDeviceBlacklisted(context: Context, device: UsbDevice): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.createDeviceProtectedStorageContext()
                    .getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            val blacklist = prefs.getStringSet(KEY_USB_BLACKLIST, null) ?: return false
            return UsbBlacklistPolicy.isBlacklisted(
                blacklist, UsbDeviceCompat.blacklistKey(device), device.vendorId, device.productId
            )
        }

        fun syncUsbBlacklistToDeviceStorage(context: Context, blacklist: Set<String>) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.createDeviceProtectedStorageContext()
                    .getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putStringSet(KEY_USB_BLACKLIST, blacklist)
                    .apply()
            }
        }

        private const val KEY_AUTO_START_ON_BOOT = "auto-start-on-boot"

        /**
         * Reads auto-start-on-boot from device-protected storage (API 24+),
         * falling back to regular prefs on older devices.
         * Safe to call during locked boot when credential storage is unavailable.
         */
        fun isAutoStartOnBootEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_AUTO_START_ON_BOOT, false)
        }

        /**
         * Syncs the auto-start-on-boot value to device-protected storage.
         * Call this whenever the user saves settings.
         */
        fun syncAutoStartOnBootToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_START_ON_BOOT, enabled)
                    .apply()
            }
        }

        private const val KEY_BOOT_LOOP_STRIKES = "boot-loop-strikes"
        private const val KEY_WIRELESS_PAUSED_BY_BOOT_LOOP = "wireless-paused-by-boot-loop"

        /**
         * The device-protected store, which is readable at LOCKED_BOOT_COMPLETED — before the user
         * has unlocked, and so before ordinary preferences exist. The boot-loop counters have to
         * live here for the same reason the auto-start flags do: they are read and written by
         * [com.andrerinas.openheadunit.app.BootCompleteReceiver] on a device that has just booted.
         */
        private fun bootPrefs(context: Context) =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.createDeviceProtectedStorageContext()
                    .getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }

        private const val KEY_PHONE_ON_GROUP_MARK = "phone-on-wifi-direct-group"

        /** See [com.andrerinas.openheadunit.app.FrameworkRestartWatch]. */
        fun getPhoneOnGroupMark(context: Context): String? = try {
            bootPrefs(context).getString(KEY_PHONE_ON_GROUP_MARK, null)
        } catch (e: Exception) {
            AppLog.d("Settings: Could not read the WiFi Direct group mark: ${e.message}")
            null
        }

        /** Committed, not applied: the system can die half a second after the phone gets the group. */
        @android.annotation.SuppressLint("ApplySharedPref")
        fun setPhoneOnGroupMark(context: Context, mark: String?) {
            try {
                bootPrefs(context).edit().putString(KEY_PHONE_ON_GROUP_MARK, mark).commit()
            } catch (e: Exception) {
                AppLog.d("Settings: Could not store the WiFi Direct group mark: ${e.message}")
            }
        }

        /** Consecutive boot-started runs that did not last. See `aap/BootLoopPolicy`. */
        fun getBootLoopStrikes(context: Context): Int = try {
            bootPrefs(context).getInt(KEY_BOOT_LOOP_STRIKES, 0)
        } catch (e: Exception) {
            AppLog.d("Settings: Could not read the boot-loop strike count: ${e.message}")
            0
        }

        fun setBootLoopStrikes(context: Context, strikes: Int) {
            try {
                bootPrefs(context).edit().putInt(KEY_BOOT_LOOP_STRIKES, strikes).apply()
            } catch (e: Exception) {
                AppLog.d("Settings: Could not store the boot-loop strike count: ${e.message}")
            }
        }

        /**
         * Whether wireless bring-up is currently paused because it looked like it was crashing the
         * device. Sticky on purpose: cleared when the user opens the app, not by surviving a run,
         * so the cycle ends outright instead of resuming every few boots.
         */
        fun isWirelessPausedByBootLoop(context: Context): Boolean = try {
            bootPrefs(context).getBoolean(KEY_WIRELESS_PAUSED_BY_BOOT_LOOP, false)
        } catch (e: Exception) {
            AppLog.d("Settings: Could not read the boot-loop pause flag: ${e.message}")
            false
        }

        fun setWirelessPausedByBootLoop(context: Context, paused: Boolean) {
            try {
                bootPrefs(context).edit()
                    .putBoolean(KEY_WIRELESS_PAUSED_BY_BOOT_LOOP, paused)
                    .apply()
            } catch (e: Exception) {
                AppLog.d("Settings: Could not store the boot-loop pause flag: ${e.message}")
            }
        }

        /** Both counters back to their defaults, for when the user is present and can act. */
        fun clearBootLoopState(context: Context) {
            if (getBootLoopStrikes(context) == 0 && !isWirelessPausedByBootLoop(context)) return
            AppLog.i("Settings: Clearing the boot-loop guard — the app was opened by hand.")
            setBootLoopStrikes(context, 0)
            setWirelessPausedByBootLoop(context, false)
        }

        private const val KEY_AUTO_START_ON_SCREEN_ON = "auto-start-on-screen-on"

        /**
         * Reads auto-start-on-screen-on from device-protected storage (API 24+),
         * falling back to regular prefs on older devices.
         * Safe to call during locked boot when credential storage is unavailable.
         */
        fun isAutoStartOnScreenOnEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_AUTO_START_ON_SCREEN_ON, false)
        }

        fun syncAutoStartOnScreenOnToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_START_ON_SCREEN_ON, enabled)
                    .apply()
            }
        }

        private const val KEY_AUTO_START_ON_USB = "auto-start-on-usb"
        const val KEY_SCREEN_ORIENTATION = "screen-orientation"
        private const val KEY_LISTEN_FOR_USB_DEVICES = "listen-for-usb-devices"
        private const val KEY_AUTO_REQUEST_USB_PERMISSION = "auto-request-usb-permission"
        private const val KEY_USB_WIRELESS_DONGLE = "usb-wireless-dongle"
        private const val KEY_AUTO_START_BT_MAC = "auto-start-bt-mac"
        private const val KEY_AUTO_START_BT_MACS = "auto-start-bt-macs"

        /**
         * Reads auto-start-on-usb from device-protected storage (API 24+),
         * falling back to regular prefs on older devices.
         * Safe to call during locked boot when credential storage is unavailable.
         */
        fun isAutoStartOnUsbEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_AUTO_START_ON_USB, false)
        }

        fun syncAutoStartOnUsbToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_START_ON_USB, enabled)
                    .apply()
            }
        }

        private const val KEY_USB_CONNECT_ON_PLUG_IN = "usb-connect-on-plug-in"

        /** Reads usb-connect-on-plug-in like [isAutoStartOnUsbEnabled]; safe during locked boot. */
        fun isUsbConnectOnPlugInEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_USB_CONNECT_ON_PLUG_IN, UsbPlugInPolicy.DEFAULT_CONNECT_ON_PLUG_IN)
        }

        fun syncUsbConnectOnPlugInToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_USB_CONNECT_ON_PLUG_IN, enabled)
                    .apply()
            }
        }

        private const val KEY_USB_SELECTED = "usb-selected"

        /** Reads whether USB is a chosen connection type; safe during locked boot. */
        fun isUsbSelected(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_USB_SELECTED, true)
        }

        fun syncUsbSelectedToDeviceStorage(context: Context, selected: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_USB_SELECTED, selected)
                    .apply()
            }
        }

        private const val KEY_AUTO_START_ON_WIFI = "auto-start-on-wifi"
        private const val KEY_AUTO_START_WIFI_SSID = "auto-start-wifi-ssid"

        fun isAutoStartOnWifiEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_AUTO_START_ON_WIFI, false)
        }

        fun syncAutoStartOnWifiToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_AUTO_START_ON_WIFI, enabled)
                    .apply()
            }
        }

        fun getAutoStartWifiSsid(context: Context): String {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getString(KEY_AUTO_START_WIFI_SSID, "") ?: ""
        }

        fun syncAutoStartWifiSsidToDeviceStorage(context: Context, ssid: String) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_AUTO_START_WIFI_SSID, ssid)
                    .apply()
            }
        }

        fun isListenForUsbDevicesEnabled(context: Context): Boolean {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getBoolean(KEY_LISTEN_FOR_USB_DEVICES, true) // Default is TRUE
        }

        fun syncListenForUsbDevicesToDeviceStorage(context: Context, enabled: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_LISTEN_FOR_USB_DEVICES, enabled)
                    .apply()
            }
        }


        fun setUsbAttachedActivityEnabled(context: Context, enabled: Boolean) {
            val component = ComponentName(context, UsbAttachedActivity::class.java)
            val newState = if (enabled)
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (context.packageManager.getComponentEnabledSetting(component) != newState) {
                context.packageManager.setComponentEnabledSetting(
                    component, newState, PackageManager.DONT_KILL_APP
                )
            }
        }

        /**
         * Reads the Bluetooth auto-start MAC from device-protected storage (API 24+),
         * falling back to regular prefs on older devices.
         */
        fun getAutoStartBtMac(context: Context): String {
            val macs = getAutoStartBtMacs(context)
            if (macs.isNotEmpty()) {
                return macs.first()
            }
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            return prefs.getString(KEY_AUTO_START_BT_MAC, "") ?: ""
        }

        fun syncAutoStartBtMacToDeviceStorage(context: Context, mac: String) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_AUTO_START_BT_MAC, mac)
                    .apply()
            }
        }

        fun getAutoStartBtMacs(context: Context): Set<String> {
            val prefs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
            } else {
                context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            }
            var macs = prefs.getStringSet(KEY_AUTO_START_BT_MACS, null)
            if (macs == null) {
                val legacyMac = prefs.getString(KEY_AUTO_START_BT_MAC, "") ?: ""
                macs = if (legacyMac.isNotEmpty()) setOf(legacyMac) else emptySet()
            }
            return macs
        }

        fun syncAutoStartBtMacsToDeviceStorage(context: Context, macs: Set<String>) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val deviceContext = context.createDeviceProtectedStorageContext()
                deviceContext.getSharedPreferences(DEVICE_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putStringSet(KEY_AUTO_START_BT_MACS, macs)
                    .apply()
            }
        }

        /**
         * The two rates Android Auto accepts. 48000 is the fallback because it is a whole multiple
         * of 16000, so converting it needs no filter; 44100 and the rest were never usable.
         */
        val MicSampleRates = listOf(16000, 48000)

        fun getNextMicSampleRate(currentRate: Int): Int {
            val currentIndex = MicSampleRates.indexOf(currentRate)
            return if (currentIndex != -1 && currentIndex < MicSampleRates.size - 1) {
                MicSampleRates[currentIndex + 1]
            } else {
                MicSampleRates.first() // Loop back to first if at end or not found
            }
        }

        // NightMode is now an enum, so we can iterate its values directly
    }

    enum class ViewMode(val value: Int) {
        SURFACE(0),
        TEXTURE(1),
        GLES(2);

        companion object {
            private val map = values().associateBy(ViewMode::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class OverlayPosition(val value: Int) {
        LEFT(0),
        RIGHT(1),
        CUSTOM(2);

        companion object {
            private val map = values().associateBy(OverlayPosition::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class ScreenOrientation(val value: Int, val androidOrientation: Int) {
        SYSTEM(0, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER),
        AUTO(1, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR),
        LANDSCAPE(2, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE),
        LANDSCAPE_REVERSE(3, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE),
        PORTRAIT(4, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT),
        PORTRAIT_REVERSE(5, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT);

        companion object {
            private val map = values().associateBy(ScreenOrientation::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class FullscreenMode(val value: Int) {
        NONE(0),
        IMMERSIVE(1),
        STATUS_ONLY(2),
        IMMERSIVE_WITH_NOTCH(3);

        companion object {
            private val map = values().associateBy(FullscreenMode::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class GestureAction(val value: Int) {
        DISABLED(0),
        EXIT_DIALOG(1),
        TOGGLE_FULLSCREEN(2),
        NIGHT_OVERLAY(3),
        DIM_SCREEN(4);

        companion object {
            private val map = values().associateBy(GestureAction::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    /** The six two-finger gestures, with where each one's action is stored. */
    enum class GestureSlot(val id: String, val key: String, val legacyKey: String, val legacyDefault: GestureAction) {
        LEFT("left", "gesture-action-left", "left-two-finger-gesture", GestureAction.EXIT_DIALOG),
        RIGHT("right", "gesture-action-right", "right-two-finger-gesture", GestureAction.TOGGLE_FULLSCREEN),
        DOWN("down", "gesture-action-down", "down-two-finger-gesture", GestureAction.DISABLED),
        LEFT_TAP("leftTap", "gesture-action-left-tap", "left-tap-two-finger-gesture", GestureAction.DIM_SCREEN),
        RIGHT_TAP("rightTap", "gesture-action-right-tap", "right-tap-two-finger-gesture", GestureAction.NIGHT_OVERLAY),
        LONG_PRESS("longPress", "gesture-action-long-press", "long-press-two-finger-gesture", GestureAction.DISABLED);

        companion object {
            fun fromId(id: String): GestureSlot? = values().firstOrNull { it.id == id }
        }
    }

    /** Width of the zone at each side where a two-finger gesture may start. */
    enum class GestureEdgeZone(val value: Int, val dp: Float) {
        NARROW(0, 48f),
        NORMAL(1, 64f),
        WIDE(2, 96f);

        companion object {
            private val map = values().associateBy(GestureEdgeZone::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class NightOverlayTextSize(val value: Int) {
        SMALL(0),
        NORMAL(1),
        LARGE(2);

        companion object {
            private val map = values().associateBy(NightOverlayTextSize::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class NightOverlayBackground(val value: Int) {
        BLACK(0),
        DARK_GRAY(1);

        companion object {
            private val map = values().associateBy(NightOverlayBackground::value)
            fun fromInt(value: Int) = map[value]
        }
    }

    enum class AppTheme(val value: Int) {
        AUTOMATIC(0),
        CLEAR(1),
        DARK(2),
        EXTREME_DARK(3),
        AUTO_SUNRISE(4),
        MANUAL_TIME(5),
        LIGHT_SENSOR(6),
        SCREEN_BRIGHTNESS(7),
        CAR_SIGNAL(8),
        LOCATION(9),
        SYSTEM_SIGNAL(10);

        companion object {
            private val map = values().associateBy(AppTheme::value)
            fun fromInt(value: Int) = map[value] ?: AUTOMATIC
        }
    }

    enum class BackgroundNightMode(val value: Int) {
        DIM(0),
        PURE_BLACK(1),
        NONE(2);

        companion object {
            private val map = values().associateBy(BackgroundNightMode::value)
            fun fromInt(value: Int) = map[value] ?: DIM
        }
    }

    var homeBackgroundNightMode: BackgroundNightMode
        get() {
            val value = prefs.getInt("home-background-night-mode", BackgroundNightMode.DIM.value)
            return BackgroundNightMode.fromInt(value)
        }
        set(mode) {
            prefs.edit().putInt("home-background-night-mode", mode.value).apply()
        }

    var autoMonochromeButtonsAtNight: Boolean
        get() = prefs.getBoolean("auto-monochrome-buttons-at-night", false)
        set(value) { prefs.edit().putBoolean("auto-monochrome-buttons-at-night", value).apply() }

    var monochromeIcons: Boolean
        get() = autoMonochromeButtonsAtNight
        set(value) { autoMonochromeButtonsAtNight = value }

    var useExtremeDarkMode: Boolean
        get() = prefs.getBoolean("use-extreme-dark-mode", false)
        set(value) { prefs.edit().putBoolean("use-extreme-dark-mode", value).apply() }

    var useGradientBackground: Boolean
        get() = prefs.getBoolean("use-gradient-background", false)
        set(value) { prefs.edit().putBoolean("use-gradient-background", value).apply() }

    /**
     * Own solid color for the system bars (status and navigation) as opaque ARGB, 0 is not set:
     * the one color of the single mode, and the light theme's color of the per-theme mode.
     */
    var systemBarColor: Int
        get() = prefs.getInt("system-bar-color", 0)
        set(value) { prefs.edit().putInt("system-bar-color", value).apply() }

    private val systemBarColorNightOrNull: Int?
        get() = if (prefs.contains("system-bar-color-night")) prefs.getInt("system-bar-color-night", 0) else null

    /** The dark theme's color of the per-theme mode. Follows [systemBarColor] until it has been set once. */
    var systemBarColorNight: Int
        get() = systemBarColorNightOrNull ?: systemBarColor
        set(value) { prefs.edit().putInt("system-bar-color-night", value).apply() }

    /** How the system bar color is chosen; see [SystemBarColorPolicy]. */
    var systemBarColorMode: SystemBarColorPolicy.Mode
        get() = SystemBarColorPolicy.mode(
            if (prefs.contains("system-bar-color-mode")) prefs.getInt("system-bar-color-mode", 0) else null,
            systemBarColor,
            systemBarColorNightOrNull != null
        )
        set(value) { prefs.edit().putInt("system-bar-color-mode", value.value).apply() }

    /** The own system bar color to paint for the theme that is showing, 0 when there is none. */
    fun systemBarColorFor(isNight: Boolean): Int =
        SystemBarColorPolicy.resolve(systemBarColorMode, isNight, systemBarColor, systemBarColorNightOrNull)

    var aaMonochromeEnabled: Boolean
        get() = prefs.getBoolean("aa-monochrome-enabled", false)
        set(value) { prefs.edit().putBoolean("aa-monochrome-enabled", value).apply() }

    var aaDesaturationLevel: Int
        get() = prefs.getInt("aa-desaturation-level", 100)
        set(value) { prefs.edit().putInt("aa-desaturation-level", value).apply() }

    var appTheme: AppTheme
        get() {
            val value = prefs.getInt("app-theme", 0)
            return AppTheme.fromInt(value) ?: AppTheme.AUTOMATIC
        }
        set(theme) {
            prefs.edit().putInt("app-theme", theme.value).apply()
        }

    var enableRotary: Boolean
        get() = prefs.getBoolean("enable-rotary", false)
        set(value) { prefs.edit().putBoolean("enable-rotary", value).apply() }

    var killOnDisconnect: Boolean
        get() {
            if (isCarLauncherActive) return false
            return rawKillOnDisconnect
        }
        set(value) { rawKillOnDisconnect = value }

    var rawKillOnDisconnect: Boolean
        get() = prefs.getBoolean("kill-on-disconnect", false)
        set(value) { prefs.edit().putBoolean("kill-on-disconnect", value).apply() }

    var autoEnableHotspot: Boolean
        get() = prefs.getBoolean("auto-enable-hotspot", false)
        set(value) { prefs.edit().putBoolean("auto-enable-hotspot", value).apply() }

    /** Native Hotspot transport: true keeps the system hotspot where the local-only one would run. */
    var useSystemHotspot: Boolean
        get() = prefs.getBoolean("use-system-hotspot", false)
        set(value) { prefs.edit().putBoolean("use-system-hotspot", value).apply() }

    /** Headunit Server (Auto) only; see [HeadunitServerNetwork]. */
    var headunitServerNetwork: HeadunitServerNetwork
        get() = HeadunitServerNetwork.byIdOrDefault(prefs.getInt("headunit-server-network", -1), autoEnableHotspot)
        set(value) { prefs.edit().putInt("headunit-server-network", value.id).apply() }

    /** On the phone's hotspot: scan for it by itself while the home is on screen and no WiFi is joined. */
    var headunitServerAutoWifiScan: Boolean
        get() = prefs.getBoolean("headunit-server-auto-wifi-scan", false)
        set(value) { prefs.edit().putBoolean("headunit-server-auto-wifi-scan", value).apply() }

    var waitForWifiBeforeWifiDirect: Boolean
        get() = prefs.getBoolean("wait-for-wifi-before-wifi-direct", false)
        set(value) { prefs.edit().putBoolean("wait-for-wifi-before-wifi-direct", value).apply() }

    var waitForWifiTimeout: Int
        get() = prefs.getInt("wait-for-wifi-timeout", 10)
        set(value) { prefs.edit().putInt("wait-for-wifi-timeout", value).apply() }

    var helperConnectionStrategy: HelperStrategy
        get() = HelperStrategy.byIdOrDefault(prefs.getInt("helper-connection-strategy", -1))
        set(value) = prefs.edit().putInt("helper-connection-strategy", value.id).apply()

    var lastNearbyDeviceName: String
        get() = prefs.getString("last-nearby-device-name", "")!!
        set(value) = prefs.edit().putString("last-nearby-device-name", value).apply()

    var bluetoothManagerServiceName: String
        get() = prefs.getString("bluetooth-manager-service-name", "bluetooth_manager")!!
        set(value) = prefs.edit().putString("bluetooth-manager-service-name", value).apply()

    // Which network the Native AA mode (wifiConnectionMode 3) puts the phone on.
    // 0 = WiFi Direct P2P group, 1 = this head unit's own hotspot.
    //
    // Deliberately not folded into helperConnectionStrategy: that setting belongs to mode 2 and
    // means something different in every one of its five values. A wireless mode that reuses
    // another mode's selector is how the two call sites of the old usesWifiDirect() drifted apart.
    var nativeApStrategy: NativeStrategy
        get() = if (prefs.contains("native-ap-transport")) {
            NativeStrategy.byIdOrDefault(prefs.getInt("native-ap-transport", -1))
        } else {
            LocalHotspotPolicy.defaultTransport(Build.BOARD, Build.VERSION.SDK_INT)
        }
        set(value) = prefs.edit().putInt("native-ap-transport", value.id).apply()

    var nativeDriverSelectionMode: NativeDriverSelectionPolicy.Mode
        get() = NativeDriverSelectionPolicy.Mode.fromId(
            prefs.getInt("native-driver-selection-mode", NativeDriverSelectionPolicy.Mode.AUTO.id)
        )
        set(value) = prefs.edit().putInt("native-driver-selection-mode", value.id).apply()

    var nativeDriverSelectionTimeoutSec: Int
        get() = prefs.getInt("native-driver-selection-timeout", NativeDriverSelectionPolicy.DEFAULT_TIMEOUT_SEC)
        set(value) = prefs.edit().putInt("native-driver-selection-timeout", NativeDriverSelectionPolicy.sanitizeTimeout(value)).apply()

    var lastConnectedNativeMac: String
        get() = prefs.getString("last-connected-native-mac", "") ?: ""
        set(value) = synchronized(LEARNED_SEED_LOCK) {
            // Fix the learned phones' seed from the old value first: this write comes at type 3, before SSL.
            learnedPhonesSeeded()
            prefs.edit().putString("last-connected-native-mac", value).apply()
        }

    /** Phones that formed a wireless session, most recent first. Widens the wake list, never narrows it. */
    var nativeLearnedPhones: List<String>
        get() = learnedPhonesSeeded()
        set(value) = synchronized(LEARNED_SEED_LOCK) {
            prefs.edit().putString("native-learned-phones", WakePlanPolicy.formatMacs(value)).apply()
        }

    /** Stores the seed at the first read, also when it is empty, so a later type-3 write cannot become it. */
    private fun learnedPhonesSeeded(): List<String> = synchronized(LEARNED_SEED_LOCK) {
        val stored = prefs.getString("native-learned-phones", null)
        val phones = WakePlanPolicy.seedLearned(stored, prefs.getString("last-connected-native-mac", "") ?: "")
        if (stored == null) {
            prefs.edit().putString("native-learned-phones", WakePlanPolicy.formatMacs(phones)).apply()
        }
        phones
    }

    /** The user's ordered list of phones to wake and pick first. Empty means every paired phone. */
    var nativePhonesList: List<String>
        get() = WakePlanPolicy.parseMacs(prefs.getString("native-phones", null))
        set(value) = prefs.edit().putString("native-phones", WakePlanPolicy.formatMacs(value)).apply()

    /** Whether the wake plan holds only the listed phones; no effect while the list is empty. */
    var nativeOnlyListedPhones: Boolean
        get() = prefs.getBoolean("native-phones-only", false)
        set(value) { prefs.edit().putBoolean("native-phones-only", value).apply() }

    /** Phones known to have worked: the learned ones, and the last connected one. */
    val nativeProvenPhones: List<String>
        get() = nativeLearnedPhones + WakePlanPolicy.parseMacs(lastConnectedNativeMac)

    /**
     * The last phone that finished a handshake through an external Bluetooth module. Kept apart
     * from [lastConnectedNativeMac]: that one feeds the Android Bluetooth pokes and driver pinning,
     * and a phone met through the module is not paired with that radio.
     */
    var lastExternalModulePhoneMac: String
        get() = prefs.getString("last-external-module-phone-mac", "") ?: ""
        set(value) = prefs.edit().putString("last-external-module-phone-mac", value).apply()

    // ---------------------------------------------------------------------------------------------
    // Standing connection failures.
    //
    // A record of observation rather than a preference, so these follow different rules from
    // everything else in this file: nothing in a manager's stop()/start(), a mode change or a user
    // exit clears them. Each is cleared only by the condition itself ceasing to be true, at the one
    // site that can know that. See utils/ConnectionIssues.
    //
    // Wall clock, not SystemClock.elapsedRealtime(): the banner renders a time and these outlive a
    // reboot, which an elapsed-realtime stamp does not survive. Every other stamp on this route is
    // elapsed realtime, so the AtEpochMs suffix is the reminder that these are not.
    //
    // 0 means "not standing" in all five.
    // ---------------------------------------------------------------------------------------------

    /** The phone connected over Bluetooth, we wrote, and nothing ever came back. */
    var connectionIssueBluetoothSilentAtEpochMs: Long
        get() = prefs.getLong("connection-issue-bt-silent", 0L)
        set(value) = prefs.edit().putLong("connection-issue-bt-silent", value).apply()

    /** No usable BSSID, which the WiFi Direct route aborts on rather than sending. */
    var connectionIssueBssidAtEpochMs: Long
        get() = prefs.getLong("connection-issue-bssid", 0L)
        set(value) = prefs.edit().putLong("connection-issue-bssid", value).apply()

    /** The device will not name its own access point, so the phone had nothing to join. */
    var connectionIssueHotspotConfigAtEpochMs: Long
        get() = prefs.getLong("connection-issue-hotspot-config", 0L)
        set(value) = prefs.edit().putLong("connection-issue-hotspot-config", value).apply()

    /** No access point was up at all, so there was no network to send the phone to. */
    var connectionIssueHotspotOffAtEpochMs: Long
        get() = prefs.getLong("connection-issue-hotspot-off", 0L)
        set(value) = prefs.edit().putLong("connection-issue-hotspot-off", value).apply()

    /** The platform refused to create a WiFi Direct group, so there was no network to hand over. */
    var connectionIssueWifiDirectRefusedAtEpochMs: Long
        get() = prefs.getLong("connection-issue-p2p-refused", 0L)
        set(value) = prefs.edit().putLong("connection-issue-p2p-refused", value).apply()

    /** Something else on this unit kept switching WiFi Direct off and on, so no group could form. */
    var connectionIssueWifiDirectCycledAtEpochMs: Long
        get() = prefs.getLong("connection-issue-p2p-cycled", 0L)
        set(value) = prefs.edit().putLong("connection-issue-p2p-cycled", value).apply()

    var connectionIssueWifiDirectStuckAtEpochMs: Long
        get() = prefs.getLong("connection-issue-p2p-stuck", 0L)
        set(value) = prefs.edit().putLong("connection-issue-p2p-stuck", value).apply()

    /** Android on this unit restarted while a phone was on our WiFi Direct group. */
    var connectionIssueWifiDirectRestartsUnitAtEpochMs: Long
        get() = prefs.getLong("connection-issue-p2p-restarts-unit", 0L)
        set(value) = prefs.edit().putLong("connection-issue-p2p-restarts-unit", value).apply()

    /** This unit's WiFi was off and this Android would not let the app switch it on. */
    var connectionIssueWifiRadioOffAtEpochMs: Long
        get() = prefs.getLong("connection-issue-wifi-radio-off", 0L)
        set(value) = prefs.edit().putLong("connection-issue-wifi-radio-off", value).apply()

    /** Sessions kept starting and ending without a single video frame, so the link cannot carry it. */
    var connectionIssueVideoLinkTooSlowAtEpochMs: Long
        get() = prefs.getLong("connection-issue-video-starved", 0L)
        set(value) = prefs.edit().putLong("connection-issue-video-starved", value).apply()

    /** Every 5 GHz channel the pinned one was walked across was refused a group owner. */
    var connectionIssueFiveGhzChannelRefusedAtEpochMs: Long
        get() = prefs.getLong("connection-issue-5ghz-channel-refused", 0L)
        set(value) = prefs.edit().putLong("connection-issue-5ghz-channel-refused", value).apply()

    var connectionIssueHeadUnitServerDeafAtEpochMs: Long
        get() = prefs.getLong("connection-issue-headunit-server-deaf", 0L)
        set(value) = prefs.edit().putLong("connection-issue-headunit-server-deaf", value).apply()

    var connectionIssueAaProjectionRoleAtEpochMs: Long
        get() = prefs.getLong("connection-issue-aa-projection-role", 0L)
        set(value) = prefs.edit().putLong("connection-issue-aa-projection-role", value).apply()

    /** Keyed to the Android Auto install and API level, so an update or upgrade forgets it. */
    var selfModeFormedAaUpdateTime: Long
        get() = prefs.getLong("self-mode-formed-aa-update-time", 0L)
        set(value) = prefs.edit().putLong("self-mode-formed-aa-update-time", value).apply()

    var selfModeFormedSdk: Int
        get() = prefs.getInt("self-mode-formed-sdk", 0)
        set(value) = prefs.edit().putInt("self-mode-formed-sdk", value).apply()

    /** Another device held this unit's hands-free link, so the woken phone could not have it. */
    var connectionIssueHandsFreeHeldAtEpochMs: Long
        get() = prefs.getLong("connection-issue-hands-free-held", 0L)
        set(value) = prefs.edit().putLong("connection-issue-hands-free-held", value).apply()

    /** This unit's Bluetooth would not publish a hands-free record to stand in with. */
    var connectionIssueHandsFreeRecordRefusedAtEpochMs: Long
        get() = prefs.getLong("connection-issue-hands-free-record-refused", 0L)
        set(value) = prefs.edit().putLong("connection-issue-hands-free-record-refused", value).apply()

    /** The phone took this unit's hands-free connection and dropped it: no audio-device place left. */
    var connectionIssuePhoneRefusedHandsFreeAtEpochMs: Long
        get() = prefs.getLong("connection-issue-phone-refused-hands-free", 0L)
        set(value) = prefs.edit().putLong("connection-issue-phone-refused-hands-free", value).apply()

    /** The phone kept dialling a TCP endpoint this unit no longer honours. */
    var connectionIssueStaleEndpointAtEpochMs: Long
        get() = prefs.getLong("connection-issue-stale-endpoint", 0L)
        set(value) = prefs.edit().putLong("connection-issue-stale-endpoint", value).apply()

    /** The platform kept rejoining this unit's WiFi beside the group and the stand-down gave up. */
    var connectionIssueHomeWifiRejoinedAtEpochMs: Long
        get() = prefs.getLong("connection-issue-home-wifi-rejoined", 0L)
        set(value) = prefs.edit().putLong("connection-issue-home-wifi-rejoined", value).apply()

    var connectionIssueLocalHotspotAtEpochMs: Long
        get() = prefs.getLong("connection-issue-local-hotspot-at", 0L)
        set(value) = prefs.edit().putLong("connection-issue-local-hotspot-at", value).apply()

    var connectionIssueScanStallAtEpochMs: Long
        get() = prefs.getLong("connection-issue-scan-stall-at", 0L)
        set(value) = prefs.edit().putLong("connection-issue-scan-stall-at", value).apply()

    var connectionIssueStaleUsbAccessoryAtEpochMs: Long
        get() = prefs.getLong("connection-issue-stale-usb-accessory", 0L)
        set(value) = prefs.edit().putLong("connection-issue-stale-usb-accessory", value).apply()

    /**
     * When the user last dismissed the failure banner.
     *
     * Compared against the raise stamps rather than clearing them, so a dismissal hides the
     * occurrence the user has seen and the next failure brings the banner back on its own.
     */
    var connectionIssueDismissedAtEpochMs: Long
        get() = prefs.getLong("connection-issue-dismissed-at", 0L)
        set(value) = prefs.edit().putLong("connection-issue-dismissed-at", value).apply()

    // Which interface hosts the head unit's access point. Empty = work it out from the interface
    // list. Worth having because every other implementation of this protocol either creates the AP
    // itself or is told the name: aa-proxy-rs has an `iface` setting, the Pi dongles pin wlan0 in
    // hostapd.conf, and ZLink carries an ap_NIC_name field. We are the only one reading an AP we
    // did not create, so we are the only one that has to guess.
    var hotspotInterface: String
        get() = prefs.getString("hotspot-interface", "")!!
        set(value) = prefs.edit().putString("hotspot-interface", value).apply()

    // Manual override for the head unit's own access point, used first by
    // SoftApCredentialsProvider when nativeApTransport == 1. Empty = read the system's hotspot
    // configuration instead. Worth having because getSoftApConfiguration() is reflection over a
    // non-public API and can simply refuse on a locked-down API 30+ device.
    var hotspotSsid: String
        get() = prefs.getString("hotspot-ssid", "")!!
        set(value) = prefs.edit().putString("hotspot-ssid", value).apply()

    var hotspotPassword: String
        get() = prefs.getString("hotspot-password", "")!!
        set(value) = prefs.edit().putString("hotspot-password", value).apply()

    // Which band to ask for when this app brings the head unit's access point up.
    // 0 = automatic (5 GHz, falling back to 2.4 GHz), 1 = 5 GHz only, 2 = 2.4 GHz only.
    //
    // 5 GHz is the default because it is the only band measured to carry a full-resolution stream:
    // on 2.4 GHz a 1080p/60 session connects, opens the video channel and dies having sent nothing,
    // while the same access point carries 800x480/30 indefinitely. So "5 GHz only" is the setting
    // for a unit whose fallback lands somewhere that shows no picture, and "2.4 GHz only" is for a
    // radio that will not host 5 GHz at all, at a lower resolution and frame rate.
    //
    // Plenty of head units refuse setSoftApConfiguration() outright, and on those this has no
    // effect whatever it is set to: the band request never reaches the framework and the access
    // point comes up on whatever the device already had. The log says which of those happened.
    //
    // Applies at the next hotspot bring-up, so it needs a reconnect rather than only a write. See
    // SoftApBandPolicy, which is where the ordering lives.
    var hotspotBand: Int
        get() = prefs.getInt("hotspot-band", 0)
        set(value) = prefs.edit().putInt("hotspot-band", value).apply()

    // Set once this device has failed to bring its own access point back up after the app took it
    // down, which is the only way to find out that it cannot — no API answers the question in
    // advance. From then on a user exit leaves the hotspot alone; see UserExitHotspotPolicy.
    // Persisted rather than kept in memory because the answer is a property of the hardware and does
    // not change between runs, and the price of re-learning it is somebody's hotspot each time.
    var hotspotTeardownProvenUnsafe: Boolean
        get() = prefs.getBoolean("hotspot-teardown-proven-unsafe", false)
        set(value) = prefs.edit().putBoolean("hotspot-teardown-proven-unsafe", value).apply()

    // Set once the radio ran above 4 GHz on any network. Some units deny a 5 GHz band they have, and
    // the hotspot's own band cannot be read. A property of the hardware, so it is never exported.
    var radioSeenAbove24Ghz: Boolean
        get() = prefs.getBoolean("radio-seen-above-24ghz", false)
        set(value) = prefs.edit().putBoolean("radio-seen-above-24ghz", value).apply()

    /** The boot in which this unit refused a 5 GHz local hotspot, so no later start pays again. */
    var hotspot5GhzRefusedBoot: Int
        get() = prefs.getInt("hotspot-5ghz-refused-boot", -1)
        set(value) = prefs.edit().putInt("hotspot-5ghz-refused-boot", value).apply()

    var useLibusb: Boolean
        get() = prefs.getBoolean("use-libusb", false)
        set(value) = prefs.edit().putBoolean("use-libusb", value).apply()

    // Publish the Android Auto RFCOMM record as insecure, so a phone can open it without the link
    // having been authenticated first. It changes nothing where the two devices are already bonded,
    // which is every setup that has ever reached wireless Android Auto; it is for the case where
    // the bond or its link key has been dropped on one side, which a phone standing in for a head
    // unit reaches more easily than a car does.
    //
    // Off by default, and a security trade rather than a free win: the handshake behind that record
    // hands the peer this network's name, passphrase and BSSID, so anything in radio range can ask
    // for them. The bond check on accept is what still refuses an unknown device.
    var insecureAaRfcommListener: Boolean
        get() = prefs.getBoolean("insecure-aa-rfcomm-listener", false)
        set(value) = prefs.edit().putBoolean("insecure-aa-rfcomm-listener", value).apply()

    // What an escalated wake did to this unit's own hands-free link, as NativeAaWakeDamagePolicy.
    // Measured rather than chosen: the poke displaces the phone's single slot by design and no API
    // puts it back, but whether the link returns is a property of this unit's stack. The first
    // escalated wake is the probe; a unit that stayed down never escalates again.
    var nativeAaWakeDamageVerdict: Int
        get() = prefs.getInt("native-aa-wake-damage-verdict", 0)
        set(value) = prefs.edit().putInt("native-aa-wake-damage-verdict", value).apply()

    // Armings that reached the wake and produced no session, so a DESTRUCTIVE verdict can be
    // measured again instead of holding for the life of the install. One reading used to refuse
    // every poke on a unit the poke was the only thing that ever connected.
    var nativeAaWakeArmingsWithoutSession: Int
        get() = prefs.getInt("native-aa-wake-armings-without-session", 0)
        set(value) = prefs.edit().putInt("native-aa-wake-armings-without-session", value).apply()

    // What cycling this unit's own Bluetooth did, as BluetoothRadioCyclePolicy. The cycle is the
    // wake that gives the hands-free link back rather than taking it, but only where the radio
    // comes back and reconnects on its own, which is a property of the unit.
    var nativeAaRadioCycleVerdict: Int
        get() = prefs.getInt("native-aa-radio-cycle-verdict", 0)
        set(value) = prefs.edit().putInt("native-aa-radio-cycle-verdict", value).apply()

    // Wall clock of the last radio cycle, for the session start line only.
    var nativeAaLastRadioCycleAtMs: Long
        get() = prefs.getLong("native-aa-last-radio-cycle-at-ms", 0L)
        set(value) = prefs.edit().putLong("native-aa-last-radio-cycle-at-ms", value).apply()

    // Run the Native AA Bluetooth route on a unit ExternalBtPolicy has flagged, instead of refusing
    // to start it. The detection marks a class of hardware rather than measuring the unit in front
    // of us, so it must not be the one refusal a user cannot argue with.
    //
    // Off by default, and unlikely to help: on the one such unit examined closely the Android radio
    // accepted every write, flushed, and put nothing on the air.
    var nativeAaIgnoreExternalBt: Boolean
        get() = prefs.getBoolean("native-aa-ignore-external-bt", false)
        set(value) = prefs.edit().putBoolean("native-aa-ignore-external-bt", value).apply()

    // Opt-in for dual-radio units whose Android data-service radio starts disabled. This only
    // enables the selected Android adapter; it does not select an external-module transport.
    var nativeAaEnableBluetooth: Boolean
        get() = prefs.getBoolean("native-aa-enable-bluetooth", false)
        set(value) = prefs.edit().putBoolean("native-aa-enable-bluetooth", value).apply()

    var autoKillOemApps: Boolean
        get() = prefs.getBoolean("auto-kill-oem-apps", false)
        set(value) = prefs.edit().putBoolean("auto-kill-oem-apps", value).apply()

    // Carry the Native AA Bluetooth handshake over this unit's own Bluetooth module, through the
    // vendor daemon, instead of android.bluetooth. Only offered where ExternalBtPolicy has fired.
    // Off by default: detection marks a class of hardware, and part of that class reaches its
    // module over Binder with nothing on the daemon's port.
    var externalBtZbtTransport: Boolean
        get() = prefs.getBoolean("external-bt-zbt-transport", false)
        set(value) = prefs.edit().putBoolean("external-bt-zbt-transport", value).apply()

    // Carry the Native AA handshake over FYT's BLINK module, through the `blink` daemon's
    // /dev/auto_serial relay (needs root). Off by default; only offered where that node exists.
    var externalBtBlinkTransport: Boolean
        get() = prefs.getBoolean("external-bt-blink-transport", false)
        set(value) = prefs.edit().putBoolean("external-bt-blink-transport", value).apply()

    // Carry the Native AA handshake over the ZJ daemon's Unix socket. Off by default: the app also
    // takes this route unasked when the socket accepts a connect.
    var externalBtZjSocketTransport: Boolean
        get() = prefs.getBoolean("external-bt-zj-socket-transport", false)
        set(value) = prefs.edit().putBoolean("external-bt-zj-socket-transport", value).apply()

    // Carry the Native AA handshake over Suding's sdsdk816 stack (/dev/rf_serial + /dev/socket/goc_rfcom).
    // Off by default: the app also takes this route automatically when /dev/socket/goc_rfcom accepts a connect.
    var externalBtSudingTransport: Boolean
        get() = prefs.getBoolean("external-bt-suding-transport", false)
        set(value) = prefs.edit().putBoolean("external-bt-suding-transport", value).apply()

}
