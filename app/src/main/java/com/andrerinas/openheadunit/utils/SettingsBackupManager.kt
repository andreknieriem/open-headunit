package com.andrerinas.openheadunit.utils

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import com.andrerinas.openheadunit.BuildConfig
import com.andrerinas.openheadunit.automation.AutomationOutputPolicy
import com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.Reader
import java.math.BigDecimal
import java.math.BigInteger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SettingsBackupManager {
    const val FORMAT = "open-headunit-settings"
    // Backups exported before the rename used this format id and file name. Keep accepting
    // them so users do not lose access to existing backups after updating.
    const val LEGACY_FORMAT = "headunit-revived-settings"
    private val SUPPORTED_FORMATS = setOf(FORMAT, LEGACY_FORMAT)
    const val VERSION = 1
    const val MIME_TYPE = "application/json"
    val DOCUMENT_PICKER_MIME_TYPES = arrayOf(MIME_TYPE)
    val IMPORT_MIME_TYPES = arrayOf(MIME_TYPE, "text/json", "text/plain")

    private val backupFileNamePattern = Regex("""(?:open-headunit|headunit-revived)-settings-\d{8}-\d{6}\.json""")

    data class ImportData(
        val values: Map<String, Any>,
        val skippedKeys: Int
    )

    data class ImportResult(
        val importedKeys: Int,
        val skippedKeys: Int,
        val changedKeys: Set<String>
    )

    data class ResetResult(
        val resetKeys: Int,
        val changedKeys: Set<String>
    )

    internal enum class ValueType {
        BOOLEAN,
        INT,
        LONG,
        STRING,
        STRING_SET
    }

    internal val backupKeys = linkedMapOf(
        "advanced-settings-active" to ValueType.BOOLEAN,
        "settings-rail-collapsed" to ValueType.BOOLEAN,
        "connection-modes" to ValueType.STRING_SET,
        "primary-connection" to ValueType.INT,
        "ui-scale-exit-dialog-percent" to ValueType.INT,
        Settings.KEY_AUTO_RESUME_PLAYBACK_ON_RECONNECT to ValueType.BOOLEAN,
        "raise-projection-during-call" to ValueType.BOOLEAN,
        "car-signal-invert" to ValueType.BOOLEAN,
        "dpi-floor-override" to ValueType.BOOLEAN,
        "auto-restart-wifi-p2p-stuck" to ValueType.BOOLEAN,
        "left-two-finger-gesture" to ValueType.INT,
        "right-two-finger-gesture" to ValueType.INT,
        "long-press-two-finger-gesture" to ValueType.INT,
        "left-tap-two-finger-gesture" to ValueType.INT,
        "right-tap-two-finger-gesture" to ValueType.INT,
        "down-two-finger-gesture" to ValueType.INT,
        "gesture-action-left" to ValueType.STRING,
        "gesture-action-right" to ValueType.STRING,
        "gesture-action-down" to ValueType.STRING,
        "gesture-action-left-tap" to ValueType.STRING,
        "gesture-action-right-tap" to ValueType.STRING,
        "gesture-action-long-press" to ValueType.STRING,
        "gesture-edge-zone" to ValueType.INT,
        "dim-opacity-percent" to ValueType.INT,
        "night-overlay-text-size" to ValueType.INT,
        "night-overlay-show-clock" to ValueType.BOOLEAN,
        "night-overlay-show-navigation" to ValueType.BOOLEAN,
        "night-overlay-show-track" to ValueType.BOOLEAN,
        "night-overlay-background" to ValueType.INT,
        "keep-dummy-vpn-during-session" to ValueType.BOOLEAN,
        "keep-calls-on-phone" to ValueType.BOOLEAN,
        "stand-down-station-mode" to ValueType.INT,
        "wifi-direct-stable-identity" to ValueType.BOOLEAN,
        "hide-battery-level" to ValueType.BOOLEAN,
        "hide-phone-signal" to ValueType.BOOLEAN,
        "hide-clock" to ValueType.BOOLEAN,
        "hide-exit-button" to ValueType.BOOLEAN,
        "narrow-band-profile-cap" to ValueType.BOOLEAN,
        "use-aaudio-output" to ValueType.BOOLEAN,
        "custom-self-mode-button-color" to ValueType.INT,
        "custom-usb-button-color" to ValueType.INT,
        "custom-wifi-button-color" to ValueType.INT,
        "home-button-scale-percent" to ValueType.INT,
        "home-favorite-apps" to ValueType.STRING,
        "show-home-favorite-apps" to ValueType.BOOLEAN,
        "show-home-widgets" to ValueType.BOOLEAN,
        "home-surface-opacity-percent" to ValueType.INT,
        "show-home-clock" to ValueType.BOOLEAN,
        "show-home-speed" to ValueType.BOOLEAN,
        "use-fixed-sun-location" to ValueType.BOOLEAN,
        // Coordinates are stored as raw Double bits, not as JSON floating-point numbers.
        "fixed-sun-latitude" to ValueType.LONG,
        "fixed-sun-longitude" to ValueType.LONG,
        "hide-map-internet-notice" to ValueType.BOOLEAN,
        "geofence-locations" to ValueType.STRING,
        "location-outside-night" to ValueType.BOOLEAN,
        "native-driver-selection-mode" to ValueType.INT,
        "native-driver-selection-timeout" to ValueType.INT,
        "insecure-aa-rfcomm-listener" to ValueType.BOOLEAN,
        "auto-kill-oem-apps" to ValueType.BOOLEAN,
        "external-bt-zbt-transport" to ValueType.BOOLEAN,
        "external-bt-blink-transport" to ValueType.BOOLEAN,
        "external-bt-zj-socket-transport" to ValueType.BOOLEAN,
        "external-bt-suding-transport" to ValueType.BOOLEAN,
        "device-specific-head-unit-model" to ValueType.STRING,
        "device-specific-pause-projection-on-reverse" to ValueType.BOOLEAN,
        "device-specific-lynk-co-wifi-ipcp" to ValueType.BOOLEAN,
        "device-specific-tengshi-audio-handback" to ValueType.BOOLEAN,
        "device-specific-tengshi-pause-projection-on-reverse" to ValueType.BOOLEAN,
        "wifi-scan-enabled" to ValueType.BOOLEAN,
        "wifi-scan-fyt-auto-start" to ValueType.BOOLEAN,
        "allow-devices" to ValueType.STRING_SET,
        "network-addresses" to ValueType.STRING_SET,
        "bt-address" to ValueType.STRING,
        "bt-announce" to ValueType.STRING,
        "resolutionId" to ValueType.INT,
        "video-fit-mode" to ValueType.INT,
        // Older backups carry the boolean this replaced. parseImportJson drops keys it does
        // not know, so without this an old backup loses the setting; Settings.videoFitMode
        // migrates the restored boolean on first read.
        "stretch_to_fill" to ValueType.BOOLEAN,
        "enable-car-launcher" to ValueType.BOOLEAN,
        "enable-floating-button" to ValueType.BOOLEAN,
        "floating-button-connection-status-mode" to ValueType.BOOLEAN,
        "floating-button-x-percent" to ValueType.INT,
        "floating-button-y-percent" to ValueType.INT,
        "floating-button-opacity-percent" to ValueType.INT,
        "floating-button-disconnected-opacity-percent" to ValueType.INT,
        "floating-button-size-dp" to ValueType.INT,
        "aa-exit-action" to ValueType.INT,
        "exit-stops-everything" to ValueType.BOOLEAN,
        "hud_mirroring" to ValueType.BOOLEAN,
        "ui-scale-home-percent" to ValueType.INT,
        "ui-scale-settings-percent" to ValueType.INT,
        "mic-sample-rate" to ValueType.INT,
        "gps-navigation" to ValueType.BOOLEAN,
        "show-navigation-notifications" to ValueType.BOOLEAN,
        Settings.KEY_SYNC_MEDIA_SESSION_AA_METADATA to ValueType.BOOLEAN,
        "night-mode" to ValueType.INT,
        "night-mode-threshold-lux" to ValueType.INT,
        "night-mode-threshold-brightness" to ValueType.INT,
        "key-codes" to ValueType.STRING_SET,
        Settings.KEY_BINDINGS to ValueType.STRING_SET,
        Settings.KEY_LOG_LEVEL to ValueType.INT,
        // Where the log comes from and where it lands. A round that asks for a particular capture
        // has to be able to seed these the same way it seeds the level.
        Settings.KEY_LOG_SOURCE to ValueType.INT,
        Settings.KEY_LOG_LOCATION to ValueType.INT,
        // Lets an automation tool configure this unit at all, so it has to survive a reinstall or
        // the tool goes silent with no indication why.
        Settings.KEY_ALLOW_EXTERNAL_CONFIGURATION to ValueType.BOOLEAN,
        // The video fault injector and its dosage. Not user settings, but a test round sets them
        // per arm, and carrying them is what lets a whole arm be written in one call.
        "debug-video-fault-injection" to ValueType.INT,
        "debug-video-fault-rate" to ValueType.INT,
        "debug-video-fault-budget" to ValueType.INT,
        "debug-usb-read-fault" to ValueType.BOOLEAN,
        "debug-video-low-latency" to ValueType.BOOLEAN,
        "debug-video-feed-hold-ms" to ValueType.INT,
        "debug-force-memory-profile" to ValueType.STRING,
        "view-mode" to ValueType.INT,
        Settings.KEY_SCREEN_ORIENTATION to ValueType.INT,
        "dpi-pixel-density" to ValueType.INT,
        "dpi-auto-layout" to ValueType.STRING,
        "display-size-preset" to ValueType.STRING,
        "pixel-aspect-ratio-e4" to ValueType.INT,
        "inset-left" to ValueType.INT,
        "inset-top" to ValueType.INT,
        "inset-right" to ValueType.INT,
        "inset-bottom" to ValueType.INT,
        "margin-left" to ValueType.INT,
        "margin-top" to ValueType.INT,
        "margin-right" to ValueType.INT,
        "margin-bottom" to ValueType.INT,
        "fullscreen-mode" to ValueType.INT,
        "force-software-decoding" to ValueType.BOOLEAN,
        "software-video-decoder" to ValueType.INT,
        "right-hand-drive" to ValueType.BOOLEAN,
        "vehicle-display-name" to ValueType.STRING,
        "vehicle-make" to ValueType.STRING,
        "vehicle-model" to ValueType.STRING,
        "vehicle-year" to ValueType.STRING,
        "vehicle-id" to ValueType.STRING,
        "vehicle-type" to ValueType.INT,
        "vehicle-car-bt-macs" to ValueType.STRING_SET,
        "head-unit-make" to ValueType.STRING,
        "head-unit-model" to ValueType.STRING,
        "wifi-connection-mode" to ValueType.INT,
        "video-codec" to ValueType.STRING,
        "gal-compatibility-mode" to ValueType.BOOLEAN,
        "fps-limit" to ValueType.INT,
        "auto-connect-last-session" to ValueType.BOOLEAN,
        "auto-connect-single-usb" to ValueType.BOOLEAN,
        "enable-audio-sink" to ValueType.BOOLEAN,
        "maps-audio-only" to ValueType.BOOLEAN,
        "static-audio-focus" to ValueType.BOOLEAN,
        // Enum-backed, but INT is safe: Settings.playbackFocusMode reads it through
        // PlaybackFocusPolicy.Mode.fromInt, which falls back to AUTO for anything out of range.
        "playback-focus-mode" to ValueType.INT,
        // Same reasoning: read through MediaKeyRoutingPolicy.Mode.fromInt, which falls back to
        // ALWAYS for anything out of range.
        "media-key-routing" to ValueType.INT,
        "volume-keys-to-phone" to ValueType.BOOLEAN,
        // Enum-backed like playback-focus-mode: read through SpeedVolumePolicy.Mode.fromInt, which
        // falls back to OFF for anything out of range.
        "speed-volume-mode" to ValueType.INT,
        "separate-audio-streams" to ValueType.BOOLEAN,
        // AudioManager.STREAM_* constants; AudioStreamTester falls back to the media stream
        // for anything it does not recognise, so an out-of-range value cannot break playback.
        "media-audio-stream" to ValueType.INT,
        "guidance-audio-stream" to ValueType.INT,
        "system-audio-stream" to ValueType.INT,
        "use-head-unit-microphone" to ValueType.BOOLEAN,
        "mic-input-source" to ValueType.INT,
        "audio-latency-multiplier" to ValueType.INT,
        "audio-matching-mode" to ValueType.STRING,
        "audio-queue-capacity" to ValueType.INT,
        "use-aac-audio" to ValueType.BOOLEAN,
        "mic-echo-canceler" to ValueType.BOOLEAN,
        "mic-noise-suppressor" to ValueType.BOOLEAN,
        "mic-auto-gain-control" to ValueType.BOOLEAN,
        "attach_hw_dsp_equalizer" to ValueType.BOOLEAN,
        "use-native-ssl" to ValueType.BOOLEAN,
        "auto-start-self-mode" to ValueType.BOOLEAN,
        "auto-connect-delay-seconds" to ValueType.INT,
        // Not edited on the settings screen, so a settings file or ACTION_SET_SETTINGS is how they are set.
        "aux-network-picture-width" to ValueType.INT,
        "aux-network-picture-height" to ValueType.INT,
        "auto-start-on-usb" to ValueType.BOOLEAN,
        "usb-connect-on-plug-in" to ValueType.BOOLEAN,
        "auto-start-on-boot" to ValueType.BOOLEAN,
        "auto-start-on-boot-in-background" to ValueType.BOOLEAN,
        "auto-start-on-screen-on" to ValueType.BOOLEAN,
        "auto-start-on-wifi" to ValueType.BOOLEAN,
        "auto-start-wifi-ssid" to ValueType.STRING,
        "listen-for-usb-devices" to ValueType.BOOLEAN,
        "auto-request-usb-permission" to ValueType.BOOLEAN,
        "usb-wireless-dongle" to ValueType.BOOLEAN,
        "carplay-box-enabled" to ValueType.BOOLEAN,
        "carplay-native-enabled" to ValueType.BOOLEAN,
        "reopen-on-reconnection" to ValueType.BOOLEAN,
        "auto-connect-priority-order" to ValueType.STRING,
        "auto-start-bt-macs" to ValueType.STRING_SET,
        "auto-start-bt-name" to ValueType.STRING,
        "auto-disconnect-bt-macs" to ValueType.STRING_SET,
        "native-phones" to ValueType.STRING,
        "native-phones-only" to ValueType.BOOLEAN,
        "auto-disconnect-bt-delay-seconds" to ValueType.INT,
        "external-power-disconnect" to ValueType.BOOLEAN,
        "external-power-disconnect-delay-seconds" to ValueType.INT,
        "external-power-screen-off" to ValueType.BOOLEAN,
        "app-language" to ValueType.STRING,
        "media-volume-offset" to ValueType.INT,
        "assistant-volume-offset" to ValueType.INT,
        "navigation-volume-offset" to ValueType.INT,
        "night-mode-manual-start" to ValueType.INT,
        "night-mode-manual-end" to ValueType.INT,
        "app-theme-threshold-lux" to ValueType.INT,
        "app-theme-threshold-brightness" to ValueType.INT,
        "app-theme-manual-start" to ValueType.INT,
        "app-theme-manual-end" to ValueType.INT,
        "show-fps-counter" to ValueType.BOOLEAN,
        "overlay-position" to ValueType.INT,
        "overlay-fields" to ValueType.INT,
        "overlay-order" to ValueType.STRING,
        "monochrome-icons" to ValueType.BOOLEAN,
        "auto-monochrome-buttons-at-night" to ValueType.BOOLEAN,
        "home-background-night-mode" to ValueType.INT,
        "use-extreme-dark-mode" to ValueType.BOOLEAN,
        "use-gradient-background" to ValueType.BOOLEAN,
        "aa-monochrome-enabled" to ValueType.BOOLEAN,
        "aa-desaturation-level" to ValueType.INT,
        "app-theme" to ValueType.INT,
        "enable-rotary" to ValueType.BOOLEAN,
        "kill-on-disconnect" to ValueType.BOOLEAN,
        "show-over-lock-screen" to ValueType.BOOLEAN,
        "night-overlay-while-locked" to ValueType.BOOLEAN,
        "locked-gestures" to ValueType.BOOLEAN,
        // Seconds; IdleRelockPolicy.normalize maps any other stored value to the nearest choice below.
        "relock-idle-seconds" to ValueType.INT,
        "auto-enable-hotspot" to ValueType.BOOLEAN,
        "use-system-hotspot" to ValueType.BOOLEAN,
        "headunit-server-network" to ValueType.INT,
        "headunit-server-auto-wifi-scan" to ValueType.BOOLEAN,
        "wait-for-wifi-before-wifi-direct" to ValueType.BOOLEAN,
        "wait-for-wifi-timeout" to ValueType.INT,
        "helper-connection-strategy" to ValueType.INT,
        "bluetooth-manager-service-name" to ValueType.STRING,
        // On by default, so what is worth carrying is the opt-out: a user who turned it off should
        // not have to find it again after a reinstall.
        // The mode itself is carried, so leaving this behind would restore Native AA onto a
        // flagged unit in the one state where it refuses to start, and the row that turns it back
        // on renders only on flagged units.
        "native-aa-ignore-external-bt" to ValueType.BOOLEAN,
        "native-aa-enable-bluetooth" to ValueType.BOOLEAN,
        // Selectable from the Android Auto mode block now that the route is wired.
        "native-ap-transport" to ValueType.INT,
        "hotspot-interface" to ValueType.STRING,
        "use-libusb" to ValueType.BOOLEAN,
        // Custom loading screen display options. The picked image/video is copied into the app's
        // private storage, so the media path/type cannot be restored on another install and are not
        // backed up (only these display preferences are, and apply once the media is added again).
        "loading-screen-show-text" to ValueType.BOOLEAN,
        "loading-screen-keep-aspect-ratio" to ValueType.BOOLEAN,
        "loading-screen-loop-video" to ValueType.BOOLEAN,
        "loading-screen-scale-percent" to ValueType.INT,
        // Wireless hotspot host credentials and manual BSSID override.
        "hotspot-ssid" to ValueType.STRING,
        "hotspot-password" to ValueType.STRING,
        // The WiFi Direct pair, for the same reason: the user typed it and a reinstall is exactly
        // when they want it back. No half-pair guard is needed because Settings.wifiDirectGroupIdentity
        // reads null unless both keys are present, and a fresh pair is then minted.
        "wifi-direct-group-name" to ValueType.STRING,
        "wifi-direct-group-passphrase" to ValueType.STRING,
        "wifi-direct-identity-user-set" to ValueType.BOOLEAN,
        // Which band to ask for, on either transport: a property of this unit's radio, found by
        // trial, so it should survive the reinstall that is exactly when somebody exports their
        // settings.
        "hotspot-band" to ValueType.INT,
        "wifi-direct-band" to ValueType.INT,
        // And which channel within the 5 GHz band, which is a property of the user's phone and
        // regulatory domain rather than of this unit, so it is worth even more across a reinstall.
        "wifi-5ghz-channel" to ValueType.INT,
        "static-bssid" to ValueType.STRING,
        "static-p2p-bssid" to ValueType.STRING,
        // Touch calibration fix and toast visibility.
        "show-toast-messages" to ValueType.BOOLEAN,
        "usb-blacklist" to ValueType.STRING_SET
    )

    /**
     * Keys a reset clears but no backup carries and no import writes. Naming an app that gets the
     * navigation updates is a data-sharing grant, so only the user makes it, on this unit: neither
     * a backup file from elsewhere nor another app sending ACTION_SET_SETTINGS while external
     * configuration is on may name an app, least of all itself.
     */
    internal val resetOnlyKeys = setOf(
        Settings.KEY_NAVIGATION_UPDATE_SHARE_PACKAGES
    )

    /**
     * Exported (see the `backupKeys` entry) so a reinstall restores automation tooling, but never
     * applied on import: a backup file is picked or handed over by someone else, and silently
     * turning external configuration on from one would bootstrap the very gate the settings toggle
     * exists to hold. The user re-enables it in Settings if they still want it. Stripped at apply
     * time, not parse time, so parsing a backup stays lossless.
     */
    internal val importExcludedKeys = setOf(Settings.KEY_ALLOW_EXTERNAL_CONFIGURATION)

    /**
     * Upper bound on a settings backup read into memory. A real backup is a few dozen KB; the cap
     * exists so picking the wrong file cannot `OutOfMemoryError` a low-RAM head unit.
     */
    internal const val MAX_IMPORT_CHARS = 2_000_000

    private val wifiScanBackupKeys = mapOf(
        "wifi-scan-enabled" to "enabled",
        "wifi-scan-fyt-auto-start" to "fyt-auto-start"
    )

    private val projectionRestartKeys = setOf(
        "resolutionId",
        "video-fit-mode",
        "video-codec",
        "gal-compatibility-mode",
        "fps-limit",
        "dpi-pixel-density",
        "dpi-auto-layout",
        "pixel-aspect-ratio-e4",
        "force-software-decoding",
        "software-video-decoder",
        "enable-rotary",
        "enable-audio-sink",
        "maps-audio-only",
        "use-head-unit-microphone",
        "static-audio-focus",
        "playback-focus-mode",
        "separate-audio-streams",
        "media-audio-stream",
        "guidance-audio-stream",
        "system-audio-stream",
        "use-aac-audio",
        "attach_hw_dsp_equalizer",
        "audio-latency-multiplier",
        "audio-queue-capacity",
        "use-native-ssl",
        "inset-left",
        "inset-top",
        "inset-right",
        "inset-bottom",
        "wifi-connection-mode",
        "use-libusb",
        "dpi-floor-override",
        "hide-battery-level",
        "hide-phone-signal",
        "hide-clock",
        "hide-exit-button",
        "narrow-band-profile-cap",
        "use-aaudio-output",
        "device-specific-head-unit-model",
        "device-specific-pause-projection-on-reverse",
        "device-specific-lynk-co-wifi-ipcp",
        "device-specific-tengshi-audio-handback",
        "device-specific-tengshi-pause-projection-on-reverse",
        "wifi-scan-enabled",
        "wifi-scan-fyt-auto-start"
    )

    fun defaultFileName(): String {
        val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        return "$FORMAT-$timestamp.json"
    }

    fun exportFromContext(context: Context): String {
        return exportToJson(backupPreferences(context), BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
    }

    private fun backupPreferences(context: Context): Map<String, *> {
        val values = context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE).all.toMutableMap()
        val scanValues = context.getSharedPreferences("wifi-scan-option", Context.MODE_PRIVATE).all
        wifiScanBackupKeys.forEach { (backupKey, storageKey) ->
            scanValues[storageKey]?.let { values[backupKey] = it }
        }
        return values
    }

    fun exportToJson(
        preferences: Map<String, *>,
        appVersionName: String,
        appVersionCode: Int
    ): String {
        val settingsJson = JSONObject()
        backupKeys.forEach { (key, type) ->
            val value = preferences[key] ?: return@forEach
            putExportValue(settingsJson, key, type, value)
        }

        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put(
                "app",
                JSONObject()
                    .put("versionName", appVersionName)
                    .put("versionCode", appVersionCode)
            )
            .put("settings", settingsJson)
            .toString(2)
    }

    fun parseImportJson(json: String): ImportData {
        val root = JSONObject(json)
        if (root.optString("format") !in SUPPORTED_FORMATS) {
            throw IllegalArgumentException("Unsupported settings backup format")
        }
        if (root.optInt("version", VERSION) > VERSION) {
            throw IllegalArgumentException("Unsupported settings backup version")
        }

        val settings = root.optJSONObject("settings")
            ?: throw IllegalArgumentException("Settings backup is missing settings")
        val parsedValues = linkedMapOf<String, Any>()
        var skippedKeys = 0
        val keys = settings.keys()

        while (keys.hasNext()) {
            val key = keys.next()
            val type = backupKeys[key]
            if (type == null) {
                skippedKeys++
                continue
            }

            val value = parseImportValue(settings.get(key), type)
            if (value == null) {
                skippedKeys++
            } else {
                parsedValues[key] = value
            }
        }

        return ImportData(parsedValues, skippedKeys)
    }

    fun importFromUri(context: Context, uri: Uri, applyTheme: Boolean = true): ImportResult {
        val json = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8).use { reader ->
            reader?.let { readImportText(it) }
        } ?: throw IllegalArgumentException("Unable to open settings backup")

        return importFromJson(context, json, applyTheme)
    }

    fun importFromFile(context: Context, file: File, applyTheme: Boolean = true): ImportResult {
        return importFromJson(context, file.bufferedReader(Charsets.UTF_8).use { readImportText(it) }, applyTheme)
    }

    /** Reads a backup with a size ceiling, so a huge wrong file fails before it is allocated whole. */
    internal fun readImportText(reader: Reader): String {
        val text = StringBuilder()
        val buffer = CharArray(8192)
        while (true) {
            val read = reader.read(buffer)
            if (read < 0) break
            if (text.length + read > MAX_IMPORT_CHARS) {
                throw IllegalArgumentException("Settings backup is too large")
            }
            text.append(buffer, 0, read)
        }
        return text.toString()
    }

    fun importFromJson(context: Context, json: String, applyTheme: Boolean = true): ImportResult {
        if (json.length > MAX_IMPORT_CHARS) {
            throw IllegalArgumentException("Settings backup is too large")
        }
        val prefs = context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE)
        val scanPrefs = context.getSharedPreferences("wifi-scan-option", Context.MODE_PRIVATE)
        val importData = parseImportJson(json)
        val existing = backupPreferences(context)
        val excludedCount = importData.values.keys.count { it in importExcludedKeys }
        val values = withLayoutCleared(importData.values, existing)
            .filterKeys { it !in importExcludedKeys }
        val changedKeys = values.filter { (key, value) -> existing[key] != value }.keys

        // The apply below spans two stores (superseded-key removal and the values in prefs, then
        // the Wi-Fi scan options in theirs). Snapshot both first: a failure partway — a failed
        // commit on the second store — must not leave half an import behind.
        val prefsSnapshot = prefs.all.toMap()
        val scanSnapshot = scanPrefs.all.toMap()
        try {
            removeSupersededKeys(prefs, values.keys)
            applyValues(prefs, values.filterKeys { it !in wifiScanBackupKeys })
            val scanValues = values.filterKeys { it in wifiScanBackupKeys }
                .mapKeys { (key, _) -> wifiScanBackupKeys.getValue(key) }
            if (scanValues.isNotEmpty()) {
                applyValues(scanPrefs, scanValues)
            }
        } catch (e: Exception) {
            try {
                restoreSnapshot(prefs, prefsSnapshot)
            } catch (failure: Exception) {
                e.addSuppressed(failure)
            }
            try {
                restoreSnapshot(scanPrefs, scanSnapshot)
            } catch (failure: Exception) {
                e.addSuppressed(failure)
            }
            throw e
        }
        syncImportedSettings(context, applyTheme)

        return ImportResult(
            importedKeys = values.size,
            skippedKeys = importData.skippedKeys + excludedCount,
            changedKeys = changedKeys
        )
    }

    private fun restoreSnapshot(prefs: SharedPreferences, snapshot: Map<String, Any?>) {
        val editor = prefs.edit()
        editor.clear()
        snapshot.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is String -> editor.putString(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.mapNotNull { it as? String }.toSet())
                else -> Unit
            }
        }
        if (!editor.commit()) {
            throw IllegalStateException("Unable to restore settings after a failed import")
        }
    }

    /** A backup from before the layout key sends Automatic, so a stored layout must not outlive its density. */
    private fun withLayoutCleared(values: Map<String, Any>, existing: Map<String, *>): Map<String, Any> {
        val stale = "dpi-pixel-density" in values && "dpi-auto-layout" !in values &&
            !(existing["dpi-auto-layout"] as? String).isNullOrEmpty()
        return if (stale) values + ("dpi-auto-layout" to "") else values
    }

    fun resetFromContext(context: Context, applyTheme: Boolean = true): ResetResult {
        val prefs = context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE)
        val result = resetPreferencesToDefaults(prefs)
        val scanPrefs = context.getSharedPreferences("wifi-scan-option", Context.MODE_PRIVATE)
        val scanKeys = wifiScanBackupKeys.filterValues { scanPrefs.contains(it) }
        if (scanKeys.isNotEmpty()) {
            val editor = scanPrefs.edit()
            scanKeys.values.forEach { editor.remove(it) }
            if (!editor.commit()) throw IllegalStateException("Unable to reset Wi-Fi scan settings")
        }
        syncImportedSettings(context, applyTheme)
        return ResetResult(result.resetKeys + scanKeys.size, result.changedKeys + scanKeys.keys)
    }

    fun resetPreferencesToDefaults(prefs: SharedPreferences): ResetResult {
        val existingPreferences = prefs.all
        val changedKeys = (backupKeys.keys + resetOnlyKeys)
            .filter { key -> existingPreferences.containsKey(key) }
            .toCollection(linkedSetOf())

        if (changedKeys.isEmpty()) {
            return ResetResult(resetKeys = 0, changedKeys = emptySet())
        }

        val editor = prefs.edit()
        changedKeys.forEach { key -> editor.remove(key) }
        if (!editor.commit()) {
            throw IllegalStateException("Unable to reset settings")
        }

        return ResetResult(
            resetKeys = changedKeys.size,
            changedKeys = changedKeys
        )
    }

    fun exportToUri(context: Context, uri: Uri) {
        val json = exportFromContext(context)
        val output = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalArgumentException("Unable to open export destination")

        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(json)
        }
    }

    fun exportToLegacyFile(context: Context): File {
        val directory = context.getExternalFilesDir(null) ?: context.cacheDir
        val file = File(directory, defaultFileName())
        return writeBackupFile(file, exportFromContext(context))
    }

    @Suppress("DEPRECATION")
    fun exportToDownloadsFile(context: Context): File {
        val directory = downloadsDirectory()
        val file = File(directory, defaultFileName())
        return writeBackupFile(file, exportFromContext(context))
    }

    @Suppress("DEPRECATION")
    fun downloadsDirectory(): File {
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    }

    fun canAccessDownloadsDirectory(sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        return sdkInt < Build.VERSION_CODES.Q
    }

    fun writeBackupFile(file: File, json: String): File {
        file.parentFile?.mkdirs()
        file.writeText(json, Charsets.UTF_8)
        return file
    }

    /**
     * A copy of [source] with the credential- and identifier-bearing settings removed, for the
     * share sheet: the file on disk stays a full backup for restoring on this unit, the copy that
     * leaves it carries no Wi-Fi passphrases or paired-device identifiers along.
     */
    fun redactedCopyForSharing(context: Context, source: File): File {
        val root = JSONObject(source.bufferedReader(Charsets.UTF_8).use { readImportText(it) })
        val settings = root.optJSONObject("settings")
            ?: throw IllegalArgumentException("Settings backup is missing settings")
        for (key in AutomationOutputPolicy.WITHHELD_KEYS) {
            settings.remove(key)
        }
        val directory = File(context.cacheDir, "shared-backups").apply { mkdirs() }
        return writeBackupFile(File(directory, source.name), root.toString(2))
    }

    fun findBackupFiles(directories: List<File?>): List<File> {
        return directories
            .filterNotNull()
            .distinctBy { it.absolutePath }
            .flatMap { directory ->
                runCatching { directory.listFiles() }.getOrNull()?.filter { file ->
                    file.isFile && backupFileNamePattern.matches(file.name)
                } ?: emptyList()
            }
            .sortedWith(compareByDescending<File> { it.name }.thenByDescending { it.lastModified() })
    }

    fun backupSearchDirectories(appBackupDirectory: File?, cacheDirectory: File?, downloadsDirectory: File?): List<File?> {
        return listOf(appBackupDirectory, downloadsDirectory, cacheDirectory)
    }

    fun requiresProjectionRestart(changedKeys: Set<String>): Boolean {
        return changedKeys.any { it in projectionRestartKeys }
    }

    private fun putExportValue(settingsJson: JSONObject, key: String, type: ValueType, value: Any) {
        when (type) {
            ValueType.BOOLEAN -> if (value is Boolean) settingsJson.put(key, value)
            ValueType.INT -> if (value is Int) settingsJson.put(key, value)
            ValueType.LONG -> if (value is Long) settingsJson.put(key, value)
            ValueType.STRING -> if (value is String) settingsJson.put(key, value)
            ValueType.STRING_SET -> {
                val set = value as? Set<*> ?: return
                val strings = set.mapNotNull { it as? String }
                if (strings.size == set.size) {
                    settingsJson.put(key, JSONArray(strings.sorted()))
                }
            }
        }
    }

    private fun parseImportValue(value: Any, type: ValueType): Any? {
        return when (type) {
            ValueType.BOOLEAN -> value as? Boolean
            ValueType.INT -> parseInt(value)
            ValueType.LONG -> when (value) {
                is Int -> value.toLong()
                is Long -> value
                is BigInteger -> if (value.bitLength() <= Long.SIZE_BITS - 1) value.toLong() else null
                is BigDecimal -> runCatching { value.longValueExact() }.getOrNull()
                else -> null
            }
            ValueType.STRING -> value as? String
            ValueType.STRING_SET -> parseStringSet(value)
        }
    }

    private fun parseInt(value: Any): Int? {
        val longValue = when (value) {
            is Int -> return value
            is Long -> value
            is Short -> value.toLong()
            is Byte -> value.toLong()
            is BigInteger -> if (value.bitLength() <= Int.SIZE_BITS - 1) value.toLong() else return null
            is BigDecimal -> runCatching { value.longValueExact() }.getOrNull() ?: return null
            is Double -> {
                if (value.isNaN() || value.isInfinite() || value % 1.0 != 0.0) return null
                value.toLong()
            }
            is Float -> {
                if (value.isNaN() || value.isInfinite() || value % 1.0f != 0.0f) return null
                value.toLong()
            }
            else -> return null
        }
        return if (longValue in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) longValue.toInt() else null
    }

    private fun parseStringSet(value: Any): Set<String>? {
        val array = value as? JSONArray ?: return null
        val result = sortedSetOf<String>()
        for (index in 0 until array.length()) {
            val item = array.opt(index)
            if (item !is String) return null
            result.add(item)
        }
        return result
    }

    /**
     * A backup made before key bindings and gesture actions were strings only holds the older
     * values. The newer keys win when both exist, so this device's current ones are dropped and the
     * imported older values are read (and migrated) in their place.
     */
    internal fun supersededKeys(importedKeys: Set<String>): Set<String> {
        val stale = mutableSetOf<String>()
        if ("key-codes" in importedKeys && Settings.KEY_BINDINGS !in importedKeys) stale += Settings.KEY_BINDINGS
        for (slot in Settings.GestureSlot.values()) {
            if (slot.legacyKey in importedKeys && slot.key !in importedKeys) stale += slot.key
        }
        // Same shape for the video fit mode: an older backup carries only the boolean this key
        // replaced, and a fit mode stored by this install would win over it on read
        // (VideoFitPolicy), silently ignoring what the backup asked for.
        if ("stretch_to_fill" in importedKeys && "video-fit-mode" !in importedKeys) stale += "video-fit-mode"
        return stale
    }

    private fun removeSupersededKeys(prefs: SharedPreferences, importedKeys: Set<String>) {
        val stale = supersededKeys(importedKeys)
        if (stale.isEmpty()) return
        val editor = prefs.edit()
        stale.forEach { editor.remove(it) }
        if (!editor.commit()) {
            throw IllegalStateException("Unable to clear superseded settings")
        }
    }

    private fun applyValues(prefs: SharedPreferences, values: Map<String, Any>) {
        val editor = prefs.edit()
        values.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.mapNotNull { it as? String }.toSet())
            }
        }
        if (!editor.commit()) {
            throw IllegalStateException("Unable to save imported settings")
        }
    }

    private fun syncImportedSettings(context: Context, applyTheme: Boolean = true) {
        val settings = Settings(context)
        Settings.syncAutoStartOnBootToDeviceStorage(context, settings.autoStartOnBoot)
        Settings.syncAutoStartOnScreenOnToDeviceStorage(context, settings.autoStartOnScreenOn)
        Settings.syncAutoStartOnUsbToDeviceStorage(context, settings.autoStartOnUsb)
        Settings.syncUsbConnectOnPlugInToDeviceStorage(context, settings.usbConnectOnPlugIn)
        Settings.syncAutoStartOnWifiToDeviceStorage(context, settings.autoStartOnWifi)
        Settings.syncAutoStartWifiSsidToDeviceStorage(context, settings.autoStartWifiSsid)
        Settings.syncListenForUsbDevicesToDeviceStorage(context, settings.listenForUsbDevices)
        Settings.syncAutoStartBtMacsToDeviceStorage(context, settings.autoStartBluetoothDeviceMacs)
        Settings.syncUsbBlacklistToDeviceStorage(context, settings.usbBlacklist)
        Settings.setUsbAttachedActivityEnabled(context, settings.listenForUsbDevices)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WifiScanControl.reloadSettings()
        if (applyTheme) AppThemeManager.reapply(context, settings)
    }
}
