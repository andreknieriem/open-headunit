package com.andrerinas.openheadunit.aap

import com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl
import com.andrerinas.openheadunit.connection.SettingsRestartRecovery
import com.andrerinas.openheadunit.phonecall.CallControl
import com.andrerinas.openheadunit.phonecall.HandsFreeHoldPolicy
import java.util.concurrent.atomic.AtomicReference
import com.andrerinas.openheadunit.phonecall.PeerRecord
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.SharedPreferences
import android.net.wifi.WifiManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkInfo
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.PermissionChecker
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.BuildConfig
import com.andrerinas.openheadunit.device.DeviceHackManager
import com.andrerinas.openheadunit.device.DeviceProfiles
import com.andrerinas.openheadunit.device.ReverseCameraHold
import com.andrerinas.openheadunit.device.DeviceSpecificHeadUnitSettings
import com.andrerinas.openheadunit.app.AccPowerState
import com.andrerinas.openheadunit.app.ActivityLaunchPolicy
import com.andrerinas.openheadunit.app.BootCompleteReceiver
import com.andrerinas.openheadunit.app.BootLoopPolicy
import com.andrerinas.openheadunit.app.BootScreenPolicy
import com.andrerinas.openheadunit.app.BootWakeLockPolicy
import com.andrerinas.openheadunit.app.ProjectionCoverPolicy
import com.andrerinas.openheadunit.app.ProjectionRaiseGate
import com.andrerinas.openheadunit.app.BtAutoDisconnectArm
import com.andrerinas.openheadunit.app.BtAutoDisconnectPolicy
import com.andrerinas.openheadunit.app.ExternalPowerArm
import com.andrerinas.openheadunit.app.ExternalPowerDisconnectPolicy
import com.andrerinas.openheadunit.app.ExternalPowerStep
import com.andrerinas.openheadunit.app.ScreenOnlyOutcome
import com.andrerinas.openheadunit.app.WiredRearm
import com.andrerinas.openheadunit.app.ScreenOnRaise
import com.andrerinas.openheadunit.app.ScreenOnRaisePolicy
import com.andrerinas.openheadunit.app.BtAutoStartRearmPolicy
import com.andrerinas.openheadunit.app.ForegroundServiceTypePolicy
import com.andrerinas.openheadunit.app.WifiAutoStartReceiver
import com.andrerinas.openheadunit.connection.wifi.HotspotExitAction
import com.andrerinas.openheadunit.connection.wifi.UsbSessionQuiescePolicy
import com.andrerinas.openheadunit.connection.wifi.SettingsScreenPausePolicy
import com.andrerinas.openheadunit.connection.wifi.WirelessBringUpDeferralPolicy
import com.andrerinas.openheadunit.connection.wifi.WirelessSleepHold
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOff
import com.andrerinas.openheadunit.connection.wifi.UserExitHotspotPolicy
import com.andrerinas.openheadunit.main.MainActivity
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zbt.ZbtDaemonReachability
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding.SudingProbe
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketProbe
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.AppPermissions
import com.andrerinas.openheadunit.utils.BluetoothAddressSeedPolicy
import com.andrerinas.openheadunit.utils.CarLauncherManager
import com.andrerinas.openheadunit.utils.CarLink
import com.andrerinas.openheadunit.utils.BluetoothHelper
import com.andrerinas.openheadunit.utils.DisplayTargets
import com.andrerinas.openheadunit.utils.DummyVpnPolicy
import com.andrerinas.openheadunit.utils.ToastUtils
import com.andrerinas.openheadunit.aap.protocol.messages.NightModeEvent
import com.andrerinas.openheadunit.aap.protocol.proto.MediaPlayback
import com.andrerinas.openheadunit.decoder.audio.MicRecorder
import com.andrerinas.openheadunit.contract.KeyIntent
import com.andrerinas.openheadunit.input.KeyLearnPolicy
import com.andrerinas.openheadunit.input.KeyLearnSilentTrack
import com.andrerinas.openheadunit.input.ProjectionKeyPolicy
import com.andrerinas.openheadunit.connection.AutoConnectHoldPolicy
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.carplaybox.AudioDecoderBoxSink
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxActivity
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxManager
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxPolicy
import com.andrerinas.openheadunit.connection.carplaybox.MicRecorderBoxMic
import com.andrerinas.openheadunit.connection.carplaybox.VideoDecoderBoxSink
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeActivity
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeManager
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeScreenPolicy
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeWiring
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.StartTrigger
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Step
import com.andrerinas.openheadunit.connection.ConnectionArbiter
import com.andrerinas.openheadunit.connection.ConnectionPriorityPolicy
import com.andrerinas.openheadunit.connection.ConnectionStage
import com.andrerinas.openheadunit.connection.ConnectionStageTracker
import com.andrerinas.openheadunit.connection.carkey.CarKeysManager
import com.andrerinas.openheadunit.connection.wifi.NetworkDiscovery
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.session.MediaButtonReceiver
import com.andrerinas.openheadunit.connection.usb.UsbDeviceCompat
import com.andrerinas.openheadunit.connection.usb.UsbLinkLossRecheckPolicy
import com.andrerinas.openheadunit.connection.usb.UsbReceiver
import com.andrerinas.openheadunit.location.GpsLocationService
import com.andrerinas.openheadunit.utils.LocaleHelper
import com.andrerinas.openheadunit.utils.LogExporter
import com.andrerinas.openheadunit.utils.NightModeManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbManager
import android.os.SystemClock
import com.andrerinas.openheadunit.contract.SessionStateIntent
import android.app.NotificationManager
import android.graphics.PixelFormat
import android.view.View
import android.view.WindowManager
import com.andrerinas.openheadunit.connection.self.SelfLauncherManager
import com.andrerinas.openheadunit.connection.self.SelfModeDisconnectPolicy
import com.andrerinas.openheadunit.connection.usb.UsbLauncherManager
import com.andrerinas.openheadunit.connection.usb.UsbPlugInPolicy
import com.andrerinas.openheadunit.connection.usb.UsbSelectionPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32.Esp32RelaySession
import com.andrerinas.openheadunit.connection.wifi.LinkLossTeardownPolicy
import com.andrerinas.openheadunit.connection.wifi.LinkLossTrigger
import com.andrerinas.openheadunit.connection.wifi.modes.helper.HelperStrategy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.ConnectByNameGate
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.LocalHotspotPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NamedPhonePolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.ExternalBtTransportPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.ModuleRearmPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeAaHandshakeManager
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.ProjectionQrSnapshot
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.SessionEndGroupPolicy
import com.andrerinas.openheadunit.connection.wifi.direct.NativeGroupKeepPolicy
import com.andrerinas.openheadunit.utils.HotspotManager
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherManager
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherStopSequence
import com.andrerinas.openheadunit.connection.wifi.WifiJoinKickPolicy
import com.andrerinas.openheadunit.connection.wifi.direct.P2pIdentityRotationPolicy
import com.andrerinas.openheadunit.connection.wifi.direct.StationScanMonitor
import com.andrerinas.openheadunit.connection.wifi.direct.StationStandDown
import com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherHelper
import com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherManual
import com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherNative
import com.andrerinas.openheadunit.connection.wifi.server.WirelessServer
import com.andrerinas.openheadunit.main.BackgroundNotification
import com.andrerinas.openheadunit.main.SettingsActivity
import com.andrerinas.openheadunit.main.FloatingButtonManager
import com.andrerinas.openheadunit.utils.ScreenPower
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.VpnControl
import com.andrerinas.openheadunit.utils.protoUint32ToLong

/**
 * Top-level foreground service that manages the Android Auto connection lifecycle.
 *
 * Responsibilities:
 * - Manages the [CommManager] connection state machine (USB and WiFi)
 * - Drives [AapProjectionActivity] via intents and connection state flow
 * - Runs a [WirelessServer] for the "server" WiFi mode and coordinates [NetworkDiscovery] scans
 * - Keeps a foreground notification updated to reflect the current connection state
 * - Manages car mode, night mode, media session, and GPS location service
 *
 * Connection types:
 * - **USB**: [UsbReceiver] detects attach → [checkAlreadyConnectedUsb] → [connectUsbWithRetry]
 * - **WiFi (client)**: [NetworkDiscovery] finds a Headunit Server → [CommManager.connect]
 * - **WiFi (server)**: [WirelessServer] accepts incoming sockets from AA Wireless / Self Mode
 * - **Self Mode**: starts [WirelessServer] and launches the AA Wireless Setup Activity on-device
 */
class AapService : Service() {

    // SupervisorJob prevents a child coroutine failure from cancelling the whole scope
    val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // Set in onCreate, so nothing outlives the service. sessionPhoneAddress is the Native AA peer.
    private var callControl: CallControl? = null
    private var sessionPhoneAddress: String? = null
    private val handoffPeer = AtomicReference<PeerRecord?>(null)
    private var holdSerial = HandsFreeHoldPolicy.NO_SESSION
    private var holdStartedAt = HandsFreeHoldPolicy.NO_SESSION // When the last session reached SSL; never reset.

    private var uiModeManager: UiModeManager? = null
    private var carModeState = CarModeSessionPolicy.State()
    private var carModeEnableJob: Job? = null
    private var nightModeManager: NightModeManager? = null
    private var wifiAutoStartReceiver: WifiAutoStartReceiver? = null
    private var mediaSession: MediaSessionCompat? = null
    private val hctWppOwnerDelegate = lazy {
        com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctWppOwner(this)
    }
    internal val hctWppOwner get() = hctWppOwnerDelegate.value
    internal fun closeRetainedHct() {
        if (hctWppOwnerDelegate.isInitialized()) hctWppOwner.close()
    }
    internal fun releaseParkedHct() {
        if (hctWppOwnerDelegate.isInitialized()) hctWppOwner.releaseParked()
    }
    private fun parkRetainedHct(onlyCompleted: Boolean = false) {
        if (hctWppOwnerDelegate.isInitialized()) hctWppOwner.park(onlyCompleted)
    }

    internal val wifiLauncherManager = WifiLauncherManager(this)

    /**
     * Counts this unit's own WiFi scans into the log. Nothing acts on it; it exists so a reporter's
     * capture can carry the one piece of evidence the periodic-outage theory has always lacked.
     */
    private val stationScanMonitor = StationScanMonitor()
    private val usbLauncherManager = UsbLauncherManager(this)

    fun checkAlreadyConnectedUsb() {
        usbLauncherManager.checkAlreadyConnected(force = true)
    }
    private val carPlayBoxLazy = lazy {
        val app = App.provide(this)
        CarPlayBoxManager(
            serviceScope,
            VideoDecoderBoxSink(app.videoDecoder),
            AudioDecoderBoxSink(app.audioDecoder, app.settings, com.andrerinas.openheadunit.connection.carplaybox.AndroidBoxAudioFocus(this)),
            MicRecorderBoxMic(MicRecorder(this)),
            aaSessionLive = {
                commManager.isConnected || commManager.connectionState.value is CommManager.ConnectionState.Connecting
            },
            displaySize = { com.andrerinas.openheadunit.utils.CarPlayScreenSize.display(this@AapService, app.settings) },
            densityDpi = {
                // The size the box is asked for, as the native path sends it, so the DPI follows the picture.
                val (w, h) = com.andrerinas.openheadunit.utils.CarPlayScreenSize.display(this@AapService, app.settings)
                com.andrerinas.openheadunit.utils.CarPlayDpiPolicy.effectiveDpi(
                    storedCarPlayDpi = app.settings.carPlayDpi,
                    displayWidth = w,
                    displayHeight = h,
                    systemDensityDpi = resources.displayMetrics.densityDpi,
                    preset = com.andrerinas.openheadunit.utils.CarPlayScreenSize.preset(this@AapService, app.settings),
                )
            },
        ).also {
            watchCarModeSource(it.state)
            watchCarPlayBoxRaises(it)
            commManager.boxKeys = it
        }
    }

    /** Raises the box screen when a phone needs one. A counter, so a quick gone and back pair is not lost. */
    private fun watchCarPlayBoxRaises(box: CarPlayBoxManager) {
        // Read before the launch: a phone that connects before the collector runs must still raise.
        var raisedAt = box.screenRaises.value
        serviceScope.launch(Dispatchers.Main) {
            box.screenRaises.collect { raises ->
                if (raises != raisedAt) {
                    raisedAt = raises
                    if (box.isLive) raiseCarPlayBox()
                }
            }
        }
    }

    /** Brings the box screen up the way the AA raise does: directly, over other apps, or by notification. */
    fun raiseCarPlayBox() = raiseCarPlayScreen(CarPlayBoxActivity.intent(this), "CarPlay box")

    /** Brings the native CarPlay screen up the same way. */
    fun raiseCarPlayNative() = raiseCarPlayScreen(CarPlayNativeActivity.intent(this), "CarPlay native")

    private fun raiseCarPlayScreen(base: Intent, what: String) {
        val intent = base.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        val strategy = ActivityLaunchPolicy.chooseLaunchStrategy(
            Build.VERSION.SDK_INT, AppPermissions.isOverlayGranted(this), App.hasStartedActivity
        )
        AppLog.i("AapService: raising the $what screen by $strategy")
        when (strategy) {
            ActivityLaunchPolicy.LaunchStrategy.DIRECT ->
                try { startActivity(intent) } catch (e: Exception) { AppLog.e("$what launch failed: ${e.message}") }
            ActivityLaunchPolicy.LaunchStrategy.OVERLAY ->
                if (!launchViaOverlayTrampoline(intent)) {
                    try { startActivity(intent) } catch (e: Exception) { AppLog.e("$what launch failed: ${e.message}") }
                }
            ActivityLaunchPolicy.LaunchStrategy.NOTIFICATION -> launchProjectionViaNotification(intent)
        }
    }

    /** The one CarPlay box session this service runs; stopped in [onDestroy]. */
    val carPlayBoxManager: CarPlayBoxManager get() = carPlayBoxLazy.value

    /** The box manager if one was made, without making it: for a path that only asks whether a session is live. */
    val carPlayBoxManagerIfMade: CarPlayBoxManager? get() = if (carPlayBoxLazy.isInitialized()) carPlayBoxLazy.value else null

    /** Opens a box the user tapped in the USB list. The exit latch does not stop it. */
    fun openCarPlayBoxByUser(device: android.hardware.usb.UsbDevice) {
        usbLauncherManager.handleCarPlayBox(device, userRequested = true)
    }

    private val carPlayNativeLazy = lazy {
        CarPlayNativeWiring.manager(
            this,
            aaSessionLive = { commManager.isConnected || commManager.connectionState.value is CommManager.ConnectionState.Connecting },
            ask = { usbLauncherManager.askUsbPermission(it, "CarPlayNative") },
        )?.also { watchCarPlayNative(it); watchCarModeSource(it.phase) }
    }

    /** Raises the native screen once per session. The end counter tells a new session from the old one, as phases can merge. */
    private fun watchCarPlayNative(native: CarPlayNativeManager) {
        serviceScope.launch(Dispatchers.Main) {
            var raisedAt: Int? = null
            combine(native.phase, native.ends) { phase, ends -> phase to ends }.collect { (phase, ends) ->
                if (CarPlayNativeScreenPolicy.raise(phase, native.isLive, ends, raisedAt)) {
                    raisedAt = ends
                    raiseCarPlayNative()
                }
            }
        }
    }

    /** The one native CarPlay session this service runs, or null below the CarPlay API floor. Stopped in [onDestroy]. */
    val carPlayNativeManager: CarPlayNativeManager? get() = carPlayNativeLazy.value

    /** The manager if one was made, without making it: for a path that must not start native CarPlay. */
    val carPlayNativeManagerIfMade: CarPlayNativeManager? get() = if (carPlayNativeLazy.isInitialized()) carPlayNativeLazy.value else null

    private val carPlayWirelessLazy = lazy {
        CarPlayNativeWiring.wirelessManager(
            this,
            aaSessionLive = { commManager.isConnected || commManager.connectionState.value is CommManager.ConnectionState.Connecting },
            onRaiseScreen = { serviceScope.launch(Dispatchers.Main) { raiseCarPlayNative() } },
        )?.also {
            watchCarModeSource(it.phase)
            it.onUserStop = { carPlayWirelessOwed = null }
        }
    }

    /** The wireless CarPlay manager, or null below the CarPlay API floor. Stopped in [onDestroy]. */
    val carPlayWirelessManager: com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessManager?
        get() = carPlayWirelessLazy.value

    val carPlayWirelessManagerIfMade: com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessManager?
        get() = if (carPlayWirelessLazy.isInitialized()) carPlayWirelessLazy.value else null
    private val selfLauncherManager = SelfLauncherManager(this, wifiLauncherManager)
    private val carKeysManager by lazy { App.provide(this).carKeysManager }

    /**
     * Set when a link-loss teardown closed the session because station WiFi was going away.
     *
     * The ordinary answer to a disconnect is to restart the discovery loop two seconds later, and
     * that is wrong here: the network it would scan is the one on its way down. What it finds is
     * whatever interface enumerates first — a modem bridge, typically — and it sweeps that subnet
     * every ten seconds until WiFi returns, which costs nothing but reads in a captured log
     * exactly like discovery probing the wrong network for real.
     *
     * Cleared when a network comes back, which is also what revives the loop: `onAvailable` calls
     * `startScan()` on the instance that is still there.
     */
    @Volatile
    var discoveryDormantAfterWifiLoss: Boolean = false

    private inline fun <T> safeMediaSessionCall(crossinline block: (MediaSessionCompat) -> T): T? {
        if (isDestroying) return null
        val session = mediaSession ?: return null
        return try {
            block(session)
        } catch (e: Exception) {
            // Catching binder death: DeadObjectException or DeadSystemException
            AppLog.e("MediaSession call failed (Binder dead?): ${e.message}")
            null
        }
    }

    private var aaPresentationSession: AaPresentationSession? = null
    private var lastAaMediaMetadata: MediaPlayback.MediaMetaData? = null
    private var lastAaPlaybackPositionMs: Long = 0L
    private var lastAaPlaybackIsPlaying: Boolean? = null
    private var lastAaPlaybackPaused = false
    private val reconnectPlayback = ReconnectPlaybackSnapshot()
    private var mediaSessionIsPlaying = false
    private var mediaMetadataDecodeJob: Job? = null
    private var autoResumePlaybackJob: Job? = null
    /** Decoded on a background thread in [scheduleApplyAaMediaMetadata]; reused for notification updates on position ticks. */
    private var cachedAaAlbumArtBitmap: Bitmap? = null
    private var settingsPrefs: SharedPreferences? = null
    private var deviceHackManager: DeviceHackManager? = null
    private val deviceHackPreferenceListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            serviceScope.launch { refreshDeviceHacks() }
        }

    /** Reverse ended: brings back the screen the hold withheld, if it is still wanted. */
    private fun replayAfterReverse(owed: ReverseCameraHold.Owed, cause: String) {
        AppLog.i("AapService: reverse ended ($cause), bringing back $owed")
        val sessionLive = commManager.isConnected
        when (ReverseCameraHold.replayFor(owed, sessionLive, AapProjectionActivity.isForeground)) {
            ReverseCameraHold.Owed.PROJECTION ->
                armProjectionRaiseDeadline(launchAapProjectionActivity(ProjectionCoverPolicy.Trigger.AFTER_REVERSE))
            ReverseCameraHold.Owed.HOME ->
                launchMainActivityOnBoot(ProjectionCoverPolicy.Trigger.AFTER_REVERSE, BOOT_LAUNCH_SOURCE)
            ReverseCameraHold.Owed.BLUETOOTH_HOME -> launchMainActivityOnBoot(
                ProjectionCoverPolicy.Trigger.AFTER_REVERSE, MainActivity.LAUNCH_SOURCE_BLUETOOTH
            )
            ReverseCameraHold.Owed.NONE ->
                AppLog.i("AapService: reverse ended, nothing to bring back (session=$sessionLive, " +
                    "projection in front=${AapProjectionActivity.isForeground})")
        }
    }

    private fun refreshDeviceHacks() {
        deviceHackManager?.reconcile(
            DeviceProfiles.enabledHacks(this, DeviceSpecificHeadUnitSettings(this)),
            projectionActive = !isDestroying &&
                commManager.connectionState.value is CommManager.ConnectionState.TransportStarted
        )
    }
    private val settings: Settings by lazy { App.provide(this).settings }
    private val mediaNotification by lazy { BackgroundNotification(this) }

    /** Last `NetworkCallback.onAvailable` we acted on, for the debounce in [registerNetworkMonitor]. */
    private var lastNetworkAvailableKickMs: Long = 0L

    /**
     * Set when a network-available kick found a sweep already in flight and was folded into it.
     * The sweep it joined was started for the *previous* network, so the one after it should not
     * wait out the ordinary re-arm. Consumed once, in the discovery listener's `onScanFinished`.
     */
    @Volatile
    var rescanWithoutWaiting: Boolean = false

    private val settingsPreferenceListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == Settings.KEY_SYNC_MEDIA_SESSION_AA_METADATA) {
                serviceScope.launch(Dispatchers.Main) {
                    refreshMediaSessionMetadataForPrefsChange()
                }
            }

            if (key == Settings.KEY_LOG_SOURCE || key == Settings.KEY_LOG_LEVEL || key == Settings.KEY_LOG_CAPTURE_ENABLED) {
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        syncLogBackendState()
                    } catch (e: Exception) {
                        AppLog.e("LogExporter: failed to sync state", e)
                    }
                }
            }

            if (key == Settings.KEY_MEDIA_VOLUME_OFFSET || key == Settings.KEY_ASSISTANT_VOLUME_OFFSET || key == Settings.KEY_NAVIGATION_VOLUME_OFFSET) {
                serviceScope.launch(Dispatchers.Main) {
                    commManager.updateAudioGains()
                }
            }

            if (key == Settings.KEY_ENABLE_CAR_LAUNCHER) {
                serviceScope.launch(Dispatchers.Main) {
                    updateNotification()
                }
            }
        }

    private fun syncLogBackendState() {
        AppLog.init(settings, this@AapService)

        if (settings.logSource == Settings.LogSource.APPLOG_FILE) {
            if (LogExporter.isCapturing) {
                LogExporter.stopCapture()
                AppLog.d("LogExporter: stopped because logSource=APPLOG_FILE")
            }
            return
        }

        val newLogLevel = settings.exporterLogLevel
        val exporterCaptureEnabled = settings.exporterCaptureEnabled
        val isCapturing = LogExporter.isCapturing
        val currentLogLevel = LogExporter.currentLevel

        if (!exporterCaptureEnabled || newLogLevel == LogExporter.LogLevel.SILENT) {
            if (isCapturing) {
                LogExporter.stopCapture()
                AppLog.d("LogExporter: stopped (enabled=$exporterCaptureEnabled, level=${newLogLevel.name})")
            }
        } else if (!isCapturing || currentLogLevel != newLogLevel) {
            LogExporter.startCapture(this@AapService, newLogLevel)
            AppLog.d("LogExporter: started with level ${newLogLevel.name}")
        }
    }

    /**
     * Set to `true` before calling [stopSelf] or entering [onDestroy] to suppress any
     * flow observers that would otherwise update the already-dismissed notification.
     */
    private var isDestroying = false
    internal val isStopping: Boolean get() = isDestroying
    private var hasEverConnected = false

    // Completed when the disconnect teardown has finished giving the network back. The exit path
    // creates it before it disconnects, so a teardown that has not started yet is still waited for.
    @Volatile private var exitTeardownDone: CompletableDeferred<Unit>? = null
    private var exitTeardownState: CommManager.ConnectionState.Disconnected? = null

    /**
     * Set by a `no_ui` automation command, which asks for the session without the screen.
     * Consumed by the next raise only, so an ordinary reconnect still comes to the front.
     */
    @Volatile private var suppressNextProjectionRaise = false

    /**
     * Watches for a handshake that never becomes a picture. The read loop only starts once the
     * projection activity has a surface, so a raise that goes nowhere holds a live socket with the
     * phone waiting on it. See [ProjectionRaiseDeadlinePolicy].
     */
    private var projectionRaiseJob: Job? = null
    private var projectionRaisesThisSession = 0

    /** When the live session started projecting, for [SessionStateIntent.EXTRA_UPTIME_MS]. */
    @Volatile private var projectingSinceMs = 0L
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lowLatencyWifiLock: WifiManager.WifiLock? = null

    private var wifiReadyCallback: ConnectivityManager.NetworkCallback? = null

    private var wifiReadyTimeoutJob: Job? = null
    private var wifiModeInitialized = false

    /**
     * Which feature the dummy VPN is up for, or `null` when we did not start it.
     *
     * See [DummyVpnPolicy]: the VPN used to be stopped from [stopWirelessServer], which every
     * mode change runs, so a user's VPN went down moments after it came up. Ownership is what
     * decides now, and a VPN with no owner is never touched.
     */
    var dummyVpnOwner: DummyVpnPolicy.Owner? = null

    /**
     * Partial wake lock acquired when the service starts from boot/screen-on.
     * Keeps the CPU active while the head unit runs without ACC, making the
     * service harder for MediaTek's background power saving to kill.
     */
    private var bootWakeLock: PowerManager.WakeLock? = null

    /**
     * Runtime-registered receiver for MEDIA_BUTTON intents.
     * Unlike manifest-registered receivers, runtime receivers are NOT affected by
     * Android 8+ implicit broadcast restrictions — this is a critical difference
     * that makes steering wheel controls work on China headunits.
     */
    private val mediaButtonReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (Intent.ACTION_MEDIA_BUTTON == intent.action) {
                AppLog.i("Runtime MEDIA_BUTTON receiver fired")
                if (!shouldActivateMediaSession()) {
                    AppLog.d("Runtime MEDIA_BUTTON ignored in Self-Mode to allow local media apps to handle buttons")
                    return
                }
                safeMediaSessionCall {
                    MediaButtonReceiver.handleIntent(it, intent)
                }
            }
        }
    }

    /**
     * Set when the phone sends VIDEO_FOCUS_NATIVE (user tapped "Exit" in AA).
     * Suppresses [scheduleReconnectIfNeeded] so we don't try to reconnect to a
     * stale dongle that hasn't re-enumerated yet.
     * Cleared on USB detach (dongle reset complete) or on fresh USB attach.
     */
    @Volatile
    var userExitedAA = false

    /**
     * Whether this session was ended at the head unit with the network deliberately left up, so the
     * re-arm does not wake the phone straight back into the session the user just ended.
     */
    @Volatile private var sessionEndedByHand = false
    // Sessions in a row that ended for a missing projection screen; see ProjectionRaiseDeadlinePolicy.
    private var unprojectedEndsInARow = 0
    @Volatile
    var userExitCooldownUntil = 0L

    /**
     * Pending "a watched Bluetooth device went away" timers, one per address. Touched only from
     * the main thread, where the receiver and the timer bodies both run, so it needs no locking.
     */
    private val btAutoDisconnectJobs = mutableMapOf<String, kotlinx.coroutines.Job>()

    /**
     * Set just before an auto-disconnect ends the session, to its log label: the stack must stay
     * down afterwards, which for Helper and Auto means undoing their user-exit discovery restart.
     */
    @Volatile
    private var pendingStandDown: Any? = null
    /** The log label of [pendingStandDown]'s auto-disconnect; read with it. */
    @Volatile
    private var pendingStandDownLabel: String? = null

    /** The pending external-power timer; main thread only. */
    private var externalPowerJob: kotlinx.coroutines.Job? = null
    @Volatile private var screenOffAfterStandDown = false
    @Volatile private var externalPowerTurnedScreenOff = false
    @Volatile private var externalPowerReturnOwed = false
    private var externalPowerEndedWireless = false
    // The session end runs on IO and power back on main; the lock hands the return over between them.
    private val externalPowerLock = Any()
    private var externalPowerEnding = false
    private var externalPowerBackWhileEnding = false
    private var externalPowerEndReached = false
    private var externalPowerEndGeneration = 0
    // A wired session's wireless re-arm, held by a pending stand-down and then owed to power back.
    @Volatile private var wiredRearmHeldForStandDown = false
    @Volatile private var wiredRearmOwedToPowerBack = false

    private val commManager get() = App.provide(this).commManager

    fun isSelfModeActive() = selfLauncherManager.isActive

    fun callControlVerdict(): String = callControl?.verdict ?: "no call control"

    private fun shouldActivateMediaSession(): Boolean {
        return MediaSessionActivationPolicy.shouldActivate(
            isLoopbackSession = commManager.isLoopbackSession
        )
    }

    private var keyLearnWasLearning = false
    private var keyLearnTrack: KeyLearnSilentTrack? = null

    /** Reaches the media button route while the keymap screen learns, and lets go after. */
    private fun applyKeyLearnState() {
        val learning = carKeysManager.isLearning
        val plan = KeyLearnSessionPolicy.decide(
            sdkInt = Build.VERSION.SDK_INT,
            learning = learning,
            wasLearning = keyLearnWasLearning,
            dialogOpen = carKeysManager.isAssignDialogOpen,
            selfMode = commManager.isLoopbackSession || selfLauncherManager.isActive,
            phoneConnected = commManager.isConnected,
        )
        keyLearnWasLearning = learning
        if (plan.activate) safeMediaSessionCall { it.isActive = true }
        if (plan.deactivate) {
            AppLog.i("AapService: key learning: session inactive, no phone connected")
            safeMediaSessionCall { it.isActive = false }
        }
        if (Build.VERSION.SDK_INT < 26) return
        if (plan.silentTrack && keyLearnTrack == null) {
            val track = KeyLearnSilentTrack()
            if (track.start()) {
                AppLog.d("AapService: key learning: silent track on")
                keyLearnTrack = track
            }
        } else if (!plan.silentTrack && keyLearnTrack != null) {
            AppLog.d("AapService: key learning: silent track off")
            keyLearnTrack?.stop()
            keyLearnTrack = null
        }
    }

    private fun shouldSyncAaMediaMetadata(): Boolean {
        return MediaSessionActivationPolicy.shouldSyncAaMetadata(
            isLoopbackSession = commManager.isLoopbackSession,
            userPreference = App.provide(this).settings.syncMediaSessionWithAaMetadata
        )
    }

    /**
     * Whether a Native AA poke or handshake is in flight, for callers outside the service that
     * cannot reach the launcher. Null when Native is not the armed mode.
     */
    fun nativeAttemptInFlight(): Boolean? =
        (wifiLauncherManager.active as? WifiLauncherNative)?.handshakeManager?.isAttemptInFlight()

    fun updateMediaSessionState(isPlaying: Boolean, paused: Boolean = false) {
        if (!shouldActivateMediaSession()) {
            mediaSessionIsPlaying = false
            safeMediaSessionCall {
                it.isActive = false
                it.setPlaybackState(
                    PlaybackStateCompat.Builder()
                        .setState(PlaybackStateCompat.STATE_NONE, 0L, 0.0f)
                        .setActions(0)
                        .build()
                )
            }
            return
        }

        mediaSessionIsPlaying = isPlaying
        var actions = PlaybackStateCompat.ACTION_STOP or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_PLAY_PAUSE

        val state = MediaSessionStatePolicy.sessionState(isPlaying, paused)
        actions = actions or if (isPlaying) PlaybackStateCompat.ACTION_PAUSE else PlaybackStateCompat.ACTION_PLAY

        safeMediaSessionCall {
            it.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setState(state, lastAaPlaybackPositionMs, if (isPlaying) 1.0f else 0.0f)
                    .setActions(actions)
                    .build()
            )
        }
        AppLog.d(
            "MediaSession: State updated to ${if (isPlaying) "PLAYING" else if (paused) "PAUSED" else "STOPPED"}, positionMs=$lastAaPlaybackPositionMs"
        )
    }

    private fun applyPlaceholderMediaMetadata() {
        if (!shouldActivateMediaSession()) {
            safeMediaSessionCall { it.setMetadata(null) }
            return
        }
        safeMediaSessionCall {
            it.setMetadata(
                MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, getString(R.string.video))
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, getString(R.string.media_session_aa_status_placeholder))
                    .build()
            )
        }
    }

    private fun refreshMediaSessionMetadataForPrefsChange() {
        if (isDestroying) return
        val sync = shouldSyncAaMediaMetadata()
        if (!sync) {
            applyPlaceholderMediaMetadata()
            cachedAaAlbumArtBitmap = null
            mediaNotification.cancel()
        } else {
            val last = lastAaMediaMetadata
            if (last != null) {
                scheduleApplyAaMediaMetadata(last)
            } else {
                applyPlaceholderMediaMetadata()
                cachedAaAlbumArtBitmap = null
                mediaNotification.cancel()
            }
        }
    }

    private fun clearAaPresentationMetadata() {
        mediaMetadataDecodeJob?.cancel()
        mediaMetadataDecodeJob = null
        lastAaMediaMetadata = null
        cachedAaAlbumArtBitmap = null
        mediaNotification.cancel()
        applyPlaceholderMediaMetadata()
    }

    private fun onAaPresentationClosed(session: AaPresentationSession) {
        if (!isDestroying && aaPresentationSession === session) clearAaPresentationMetadata()
        // Keep the last playback state until onDisconnected records resume intent. A new
        // session resets it on its first update even if that state-flow emission was skipped.
    }

    private fun acceptPresentationSession(session: AaPresentationSession): Boolean {
        if (isDestroying || !session.isActive) return false
        if (aaPresentationSession !== session) {
            // StateFlow may skip a short Disconnected state. The first update of a new session
            // must still start without the previous title, position or in-flight artwork.
            if (aaPresentationSession != null) clearAaPresentationMetadata()
            lastAaPlaybackPositionMs = 0L
            lastAaPlaybackIsPlaying = null
            lastAaPlaybackPaused = false
            aaPresentationSession = session
        }
        return true
    }

    private fun onAaMediaMetadataFromPhone(meta: MediaPlayback.MediaMetaData, session: AaPresentationSession) {
        if (!acceptPresentationSession(session)) return
        lastAaMediaMetadata = meta
        if (!shouldSyncAaMediaMetadata()) return
        // Avoid showing a previous track's art with new title/artist until decode finishes.
        cachedAaAlbumArtBitmap = null
        scheduleApplyAaMediaMetadata(meta)
    }

    private fun onAaPlaybackStatusFromPhone(status: MediaPlayback.MediaPlaybackStatus, session: AaPresentationSession) {
        if (!acceptPresentationSession(session)) return
        if (status.hasPlaybackSeconds()) {
            lastAaPlaybackPositionMs = status.playbackSeconds.protoUint32ToLong() * 1000L
        }
        val isPlayingFromStatus = resolveIsPlayingFromStatus(status)
        lastAaPlaybackIsPlaying = isPlayingFromStatus
        mediaSessionIsPlaying = isPlayingFromStatus
        lastAaPlaybackPaused = MediaSessionStatePolicy.phonePaused(
            if (status.hasState()) status.state else null, lastAaPlaybackPaused,
        )

        if (!shouldSyncAaMediaMetadata()) return
        updateMediaSessionState(isPlayingFromStatus, lastAaPlaybackPaused)
        lastAaMediaMetadata?.let { updateMediaNotification(it) }
    }

    private fun resolveIsPlayingFromStatus(status: MediaPlayback.MediaPlaybackStatus): Boolean {
        if (!status.hasState()) return lastAaPlaybackIsPlaying ?: mediaSessionIsPlaying
        return when (status.state) {
            MediaPlayback.MediaPlaybackStatus.State.PLAYING -> true
            MediaPlayback.MediaPlaybackStatus.State.STOPPED,
            MediaPlayback.MediaPlaybackStatus.State.PAUSED -> false
        }
    }

    private fun updateMediaNotification(meta: MediaPlayback.MediaMetaData) {
        if (!shouldSyncAaMediaMetadata()) return
        mediaNotification.notify(
            metadata = meta,
            playbackSeconds = lastAaPlaybackPositionMs / 1000L,
            isPlaying = lastAaPlaybackIsPlaying ?: mediaSessionIsPlaying,
            albumArtBitmap = cachedAaAlbumArtBitmap
        )
    }

    private fun scheduleApplyAaMediaMetadata(meta: MediaPlayback.MediaMetaData) {
        val session = aaPresentationSession ?: return
        if (!session.isActive) return
        mediaMetadataDecodeJob?.cancel()
        mediaMetadataDecodeJob = serviceScope.launch(Dispatchers.Default) {
            val bytes = if (meta.hasAlbumArt() && !meta.albumArt.isEmpty) meta.albumArt.toByteArray() else null
            val bitmap = bytes?.let { decodeAlbumArt(it) }
            if (!isActive) return@launch
            withContext(Dispatchers.Main) {
                if (isDestroying || !session.isActive || aaPresentationSession !== session) return@withContext
                if (!shouldSyncAaMediaMetadata()) return@withContext
                // Drop stale decode results if newer metadata arrived while we were decoding.
                if (lastAaMediaMetadata !== meta) return@withContext
                cachedAaAlbumArtBitmap = bitmap
                applyAaMediaMetadataToSession(meta, bitmap)
                updateMediaNotification(meta)
            }
        }
    }

    private fun decodeAlbumArt(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        return try {
            val opts = BitmapFactory.Options()
            opts.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                opts.inJustDecodeBounds = false
                opts.inSampleSize = 1
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }
            var sampleSize = 1
            val maxDim = 720
            while (opts.outWidth / sampleSize > maxDim || opts.outHeight / sampleSize > maxDim) {
                sampleSize *= 2
            }
            opts.inJustDecodeBounds = false
            opts.inSampleSize = sampleSize
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun applyAaMediaMetadataToSession(meta: MediaPlayback.MediaMetaData, albumArt: Bitmap?) {
        if (!shouldSyncAaMediaMetadata()) return
        if (mediaSession == null) return
        val title = when {
            meta.hasSong() && meta.song.isNotBlank() -> meta.song
            else -> getString(R.string.video)
        }
        val artist = when {
            meta.hasArtist() && meta.artist.isNotBlank() -> meta.artist
            else -> getString(R.string.media_session_aa_status_placeholder)
        }
        val b = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
        if (meta.hasAlbum() && meta.album.isNotBlank()) {
            b.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, meta.album)
        }
        if (meta.hasDurationSeconds()) {
            val durationSec = meta.durationSeconds.protoUint32ToLong()
            if (durationSec > 0L) {
                b.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationSec * 1000L)
            }
        }
        if (albumArt != null) {
            b.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, albumArt)
        }
        safeMediaSessionCall { it.setMetadata(b.build()) }
    }

    // Receives ACTION_REQUEST_NIGHT_MODE_UPDATE broadcasts sent by the key-binding handler
    // when the user presses the night-mode toggle key.
    private val nightModeUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_REQUEST_NIGHT_MODE_UPDATE) {
                AppLog.i("Received request to resend night mode state")
                nightModeManager?.resendCurrentState()
            }
        }
    }

    private val sensorRefreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_REFRESH_SENSORS) refreshSensors()
            else if (intent.action == ACTION_RESTART_AUDIO) restartAudio()
        }
    }

    private fun refreshSensors() {
        AppLog.i("AapService: Received request to refresh all sensors")
        // Re-send current states
        nightModeManager?.resendCurrentState()
    }

    private fun restartAudio() {
        AppLog.i("AapService: Received request to restart audio")
        commManager.restartAudio()
    }

    private fun raiseProjection(trigger: ProjectionCoverPolicy.Trigger) {
        launchAapProjectionActivity(trigger, allowNotificationFallback = false)
    }

    // Receives ACTION_RAISE_PROJECTION, sent by the projection activity when a call screen has
    // covered it in Self Mode. The activity is paused at that point, so the launch has to come from
    // here, where the overlay trampoline lives.
    private val raiseProjectionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_RAISE_PROJECTION) return
            raiseProjection(ProjectionCoverPolicy.Trigger.CALL_RAISE)
        }
    }

    // -------------------------------------------------------------------------
    // Wake detection for hibernate/quick boot head units
    // -------------------------------------------------------------------------

    /**
     * Timestamp (elapsedRealtime) when the screen last turned off.
     * Used to measure how long the device was asleep and distinguish a normal
     * screen timeout from a hibernate wake (car ACC off → on).
     */
    private var screenOffTimestamp = 0L
    private var powerDisconnectedTimestamp = 0L

    /**
     * Below Lollipop there is no `NetworkCallback`, so this is the only way to hear that the unit
     * has joined a network. Registered as the exact complement of [registerNetworkMonitor]'s guard,
     * so there is always precisely one event source feeding [onWifiJoinDetected].
     */
    private val legacyWifiJoinReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != WifiManager.NETWORK_STATE_CHANGED_ACTION) return
            @Suppress("DEPRECATION")
            val networkInfo = intent.getParcelableExtra<NetworkInfo>(WifiManager.EXTRA_NETWORK_INFO)
            onWifiJoinDetected("NETWORK_STATE_CHANGED", isConnected = networkInfo?.isConnected == true)
        }
    }

    /**
     * Debounce: last time [onHibernateWake] actually ran.
     * Prevents double-triggering when both BootCompleteReceiver and this dynamic
     * receiver fire for the same wake event.
     */
    private var lastWakeHandledTimestamp = 0L
    private var lastWakeRearmTimestamp = 0L

    /**
     * Runtime-registered receiver for system wake/boot/power/screen events.
     *
     * On Chinese head units with Quick Boot (hibernate/resume), standard broadcasts
     * like BOOT_COMPLETED and USB_DEVICE_ATTACHED often don't fire after waking.
     * This receiver serves two purposes:
     *
     * 1. **Diagnostic logging:** Logs every received system event with the
     *    "WakeDetect:" prefix so users can export logs and we can see which
     *    broadcasts their specific head unit sends (or doesn't send) on wake.
     *
     * 2. **Universal wake detection:** Uses ACTION_SCREEN_ON (which fires on ALL
     *    devices after hibernate) combined with screen-off duration tracking to
     *    detect hibernate wakes and trigger auto-start — regardless of which OEM
     *    boot/ACC intents the device sends.
     *
     * ACTION_SCREEN_ON can only be received by dynamically registered receivers,
     * not manifest-declared ones — that's why the manifest-based BootCompleteReceiver
     * can't catch it and we need this service-based approach.
     */
    private val wakeDetectReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return

            if (BootWakeLockPolicy.shouldReleaseOnWakeDetect(action, ACC_OFF_ACTIONS)) {
                releaseBootWakeLock(reason = action)
            }

            when (action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOffTimestamp = SystemClock.elapsedRealtime()
                    AppLog.i("WakeDetect: SCREEN_OFF")
                    commManager.pauseForSleep()
                    maybeInferredAccPowerLoss { goAsync() }
                }
                Intent.ACTION_SCREEN_ON -> {
                    val now = SystemClock.elapsedRealtime()
                    val offDuration = if (screenOffTimestamp > 0) now - screenOffTimestamp else -1L
                    val offSec = if (offDuration >= 0) offDuration / 1000 else -1L
                    screenOffTimestamp = 0

                    AppLog.i("WakeDetect: SCREEN_ON (screen was off for ${offSec}s)")
                    AccPowerState.noteOn()
                    replaySleepHold("SCREEN_ON")
                    if (offDuration > HIBERNATE_WAKE_THRESHOLD_MS) {
                        AccPowerState.noteWake()
                        rearmNativeHotspotAfterWake("SCREEN_ON after ${offSec}s sleep")
                    }
                    FloatingButtonManager.update(this@AapService)

                    if (commManager.connectionState.value is CommManager.ConnectionState.TransportStarted) {
                        AppLog.i("WakeDetect: Requesting video focus on wake to restore keyframe")
                        commManager.retakeVideoFocusForKeyframe()
                    }

                    val settings = App.provide(this@AapService).settings

                    // "Start on screen on" — triggers on every SCREEN_ON, designed for
                    // head units that never truly power off (quick boot / always-on).
                    if (settings.autoStartOnScreenOn) {
                        AppLog.i("WakeDetect: start-on-screen-on enabled, triggering auto-start")
                        onScreenOnAutoStart()
                    } else if (offDuration > HIBERNATE_WAKE_THRESHOLD_MS) {
                        // Hibernate wake detection — only for longer sleeps
                        AppLog.i("WakeDetect: hibernate wake detected (off for ${offSec}s > ${HIBERNATE_WAKE_THRESHOLD_MS / 1000}s threshold)")
                        onHibernateWake("SCREEN_ON after ${offSec}s sleep")
                    }
                }
                Intent.ACTION_USER_PRESENT -> {
                    AppLog.i("WakeDetect: USER_PRESENT")
                    retryNativeGroupAfterUnlock()
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    AppLog.i("WakeDetect: POWER_CONNECTED")
                    powerDisconnectedTimestamp = 0L
                    // On some head units, power connected = ACC on = car started.
                    // Only check USB (don't launch UI) since this could also be a
                    // charger being plugged in on a phone/tablet.
                    onPossibleWake("POWER_CONNECTED")
                    onExternalPowerBack()
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    AppLog.i("WakeDetect: POWER_DISCONNECTED")
                    powerDisconnectedTimestamp = SystemClock.elapsedRealtime()
                    maybeInferredAccPowerLoss { goAsync() }
                    armExternalPowerDisconnect()
                }
                Intent.ACTION_SHUTDOWN -> {
                    AppLog.i("WakeDetect: SHUTDOWN (system shutting down, not hibernating)")
                    maybeTearDownBeforeLinkGoes(LinkLossTrigger.DEVICE_SHUTDOWN) { goAsync() }
                }
                in ACC_OFF_ACTIONS -> {
                    // Matched here rather than left to the else branch, which treats anything it
                    // does not know as a wake and would auto-start us as the car is switched off.
                    AppLog.i("WakeDetect: ACC off ($action)")
                    commManager.pauseForSleep()
                    AccPowerState.noteOff(action)
                    maybeTearDownBeforeLinkGoes(
                        LinkLossTrigger.ACC_POWER_LOST, accSignalIsExplicit = true
                    ) { goAsync() }
                }
                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(
                        WifiManager.EXTRA_WIFI_STATE,
                        WifiManager.WIFI_STATE_UNKNOWN
                    )
                    if (state == WifiManager.WIFI_STATE_DISABLING) {
                        maybeTearDownBeforeLinkGoes(LinkLossTrigger.WIFI_STATION_DISABLING) { goAsync() }
                    } else if (state == WifiManager.WIFI_STATE_ENABLED) {
                        HotspotWifiOff.onWifiEnabled(context)
                    }
                }
                else -> {
                    // OEM boot/ACC/wake intents — log with extras for diagnostics
                    AppLog.i("WakeDetect: $action")
                    val extras = intent.extras
                    if (extras != null && !extras.isEmpty) {
                        val extrasStr = extras.keySet().joinToString { "$it=${extras.get(it)}" }
                        AppLog.i("WakeDetect: extras: $extrasStr")
                    }
                    // Any OEM boot/ACC intent received dynamically = definite wake
                    onHibernateWake(action)
                }
            }
        }
    }

    /**
     * Called when we've confidently detected a hibernate wake (screen was off for
     * a long time, or an OEM boot/ACC intent was received by the dynamic receiver).
     */
    private fun onHibernateWake(trigger: String) {
        AccPowerState.noteWake()
        replaySleepHold(trigger)
        // Debounce: don't re-trigger within 10 seconds (covers BootCompleteReceiver + this)
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeHandledTimestamp < 10_000) {
            AppLog.i("WakeDetect: wake already handled ${(now - lastWakeHandledTimestamp) / 1000}s ago, skipping ($trigger)")
            return
        }
        lastWakeHandledTimestamp = now

        if (commManager.isConnected ||
            commManager.connectionState.value is CommManager.ConnectionState.Connecting ||
            usbLauncherManager.isSwitchingToProjection()) {
            AppLog.i("WakeDetect: already connected/connecting, skipping ($trigger)")
            return
        }
        rearmNativeHotspotAfterWake(trigger)

        val settings = App.provide(this).settings

        if (BootScreenPolicy.opensScreen(settings.autoStartOnBoot, settings.autoStartOnBootInBackground, sessionActive = false)) {
            AppLog.i("WakeDetect: launching UI (trigger=$trigger)")
            launchMainActivityOnBoot(ProjectionCoverPolicy.Trigger.WAKE, BOOT_LAUNCH_SOURCE)
        } else if (settings.autoStartOnBoot) {
            AppLog.i("WakeDetect: waiting in the background, the screen opens when a phone connects (trigger=$trigger)")
        }

        if (settings.effectiveAutoStartOnUsb) {
            AppLog.i("WakeDetect: checking USB devices (trigger=$trigger)")
            usbLauncherManager.checkAlreadyConnected(force = true, trigger = UsbPlugInPolicy.Trigger.WAKE)
        }
    }

    /**
     * A sleep can take the hotspot down under an armed Native run, which nothing else re-reads.
     * The Bluetooth listeners are left to their own radio-state recovery.
     */
    private fun rearmNativeHotspotAfterWake(trigger: String) {
        val launcher = wifiLauncherManager.active as? WifiLauncherNative ?: return
        if (launcher.strategy != NativeStrategy.HOTSPOT || !wifiLauncherManager.activeIsStarted) return
        if (commManager.isConnected || commManager.connectionState.value is CommManager.ConnectionState.Connecting) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeRearmTimestamp < 10_000) return
        lastWakeRearmTimestamp = now
        AppLog.i("WakeDetect: re-reading the Native AA hotspot after a wake ($trigger)")
        launcher.refreshAfterWake()
    }

    /** A WiFi Direct group can be refused behind the lock screen, and only the unlock changes that. */
    private fun retryNativeGroupAfterUnlock() {
        val launcher = wifiLauncherManager.active as? WifiLauncherNative ?: return
        if (launcher.strategy == NativeStrategy.HOTSPOT || !wifiLauncherManager.activeIsStarted) return
        if (commManager.isConnected || commManager.connectionState.value is CommManager.ConnectionState.Connecting) return
        launcher.onUnitUnlocked()
    }

    /**
     * Called on events that MIGHT indicate a wake (e.g. POWER_CONNECTED) but aren't
     * conclusive alone. Only checks USB — does not launch the UI.
     */
    private fun onPossibleWake(trigger: String) {
        if (commManager.isConnected ||
            commManager.connectionState.value is CommManager.ConnectionState.Connecting ||
            usbLauncherManager.isSwitchingToProjection()) return

        val settings = App.provide(this).settings
        if (settings.effectiveAutoStartOnUsb) {
            AppLog.i("WakeDetect: possible wake, checking USB (trigger=$trigger)")
            usbLauncherManager.checkAlreadyConnected(force = true, trigger = UsbPlugInPolicy.Trigger.WAKE)
        }
    }

    /**
     * Power reported lost and the screen going dark within moments of each other is a car being
     * switched off on a unit that names no ACC intent of its own. Either order arrives here.
     */
    private fun maybeInferredAccPowerLoss(pendingResult: () -> BroadcastReceiver.PendingResult) {
        val screenOff = screenOffTimestamp
        val powerOff = powerDisconnectedTimestamp
        if (screenOff <= 0L || powerOff <= 0L) return
        if (kotlin.math.abs(screenOff - powerOff) > ACC_POWER_LOSS_CORROBORATION_WINDOW_MS) return
        AppLog.i("WakeDetect: power lost beside a screen-off; treating it as the car being switched off")
        AccPowerState.noteOff("inferred: power lost beside a screen-off")
        maybeTearDownBeforeLinkGoes(LinkLossTrigger.ACC_POWER_LOST, accSignalIsExplicit = false, pendingResult)
    }

    /**
     * Closes an active session while the link it rides still works.
     *
     * Android Auto's head unit server is wedged permanently by a peer that vanishes without
     * closing, and only a restart on the phone clears it. A session that closes properly does not
     * do that. The system warns us before some link losses and not others; this takes the ones it
     * does warn about.
     *
     * [pendingResult] keeps the broadcast alive while the teardown runs, because it does socket
     * work and the caller is a receiver on the main thread. It is always finished.
     */
    private fun maybeTearDownBeforeLinkGoes(
        trigger: LinkLossTrigger,
        accSignalIsExplicit: Boolean = false,
        pendingResult: () -> BroadcastReceiver.PendingResult
    ) {
        if (!commManager.isConnected) return
        // Not `?: return`. A wired session quiesces the wireless stack and leaves no active
        // launcher, and a shutdown arriving in that window still has a session to close in an
        // orderly way - which is the whole reason DEVICE_SHUTDOWN applies to USB as well. The
        // policy takes the null and answers for it.
        val launcher = wifiLauncherManager.active

        if (!LinkLossTeardownPolicy.shouldTearDown(
                trigger,
                launcher,
                // [BUG_FIX] Ask the session, not the settings. wifiConnectionMode is stored and
                // says nothing about what is running: a USB drive with a WiFi mode selected was
                // being disconnected by the user switching WiFi off, which the session never
                // rode in the first place.
                sessionIsWireless = commManager.isWirelessSession,
                // The one route where a missed close outlives this drive, so the one where a
                // signal we only inferred is still worth acting on.
                peerIsHeadUnitServer = commManager.lastAttemptedEndpoint?.endsWith(":5277") == true,
                accSignalIsExplicit = accSignalIsExplicit
            )
        ) {
            AppLog.i("AapService: $trigger, but this session does not ride that link; leaving it alone")
            return
        }

        // Only the WiFi trigger: a shutdown takes the whole device with it, so what the discovery
        // loop does in the two seconds it has left does not matter.
        if (trigger == LinkLossTrigger.WIFI_STATION_DISABLING) discoveryDormantAfterWifiLoss = true

        val pending = pendingResult()
        val startedAt = SystemClock.elapsedRealtime()
        AppLog.i(
            "AapService: $trigger with a live session — closing it now, while the link still " +
                "works. A session that just vanishes leaves the phone's head unit server holding a " +
                "peer that never came back, and only restarting it by hand clears that."
        )
        Thread {
            try {
                commManager.disconnectForLinkLoss(LINK_LOSS_TEARDOWN_BUDGET_MS)
                AppLog.i(
                    "AapService: link-loss teardown finished in " +
                        "${SystemClock.elapsedRealtime() - startedAt}ms"
                )
            } catch (e: Exception) {
                AppLog.e("AapService: link-loss teardown failed", e)
            } finally {
                try { pending.finish() } catch (e: Exception) {}
            }
        }.apply { name = "AapService-LinkLossTeardown"; start() }
    }

    /**
     * Called on every SCREEN_ON when "Start on screen on" is enabled.
     * Designed for head units that never truly power off — screen on = car turned on.
     *
     * If the connection is still active (e.g. brief screen toggle), returns to the
     * projection activity. Otherwise launches the main UI and checks USB.
     */
    private fun onScreenOnAutoStart() {
        // Debounce: don't re-trigger within 5 seconds
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeHandledTimestamp < 5_000) {
            AppLog.i("WakeDetect: screen-on auto-start already handled recently, skipping")
            return
        }
        lastWakeHandledTimestamp = now

        // Acquire wake lock to resist power saving cleanup on Quick Boot devices
        acquireBootWakeLock()

        if (commManager.isConnected) {
            // Connection still alive — return to projection screen
            if (App.isPiPActive) {
                AppLog.i("WakeDetect: connection active, but PiP is active. Skipping return to full screen.")
                return
            }
            if (!ProjectionRaiseGate.allows(ProjectionCoverPolicy.Trigger.SCREEN_ON, opensProjection = true)) return
            AppLog.i("WakeDetect: connection active, returning to projection")
            try {
                val projectionIntent = AapProjectionActivity.intent(this).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                }
                startActivity(projectionIntent, DisplayTargets.projectionLaunchOptions(this, App.provide(this).settings))
            } catch (e: Exception) {
                AppLog.e("WakeDetect: failed to launch projection: ${e.message}")
            }
            return
        }

        if (commManager.connectionState.value is CommManager.ConnectionState.Connecting ||
            usbLauncherManager.isSwitchingToProjection()) {
            AppLog.i("WakeDetect: already connecting, skipping screen-on auto-start")
            return
        }

        // Not connected — launch UI (which triggers auto-connect via HomeFragment)
        AppLog.i("WakeDetect: launching UI on screen on")
        launchMainActivityOnBoot(ProjectionCoverPolicy.Trigger.SCREEN_ON, BOOT_LAUNCH_SOURCE)

        val settings = App.provide(this).settings
        if (settings.effectiveAutoStartOnUsb) {
            AppLog.i("WakeDetect: checking USB devices on screen on")
            usbLauncherManager.checkAlreadyConnected(force = true, trigger = UsbPlugInPolicy.Trigger.WAKE)
        }
    }

    override fun onBind(intent: Intent): IBinder? = null

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    /**
     * Put the head unit's own Bluetooth address in Settings the first time, if it can be read.
     *
     * The service discovery response omits the Bluetooth service entirely when this is blank, so
     * the phone is never told where to connect hands-free - and Android Auto keeps phone calls on
     * the phone until that link exists. The field was typed by hand, so most installs announce
     * nothing, while BluetoothHelper has been able to resolve the real address all along and used
     * it only for description strings.
     *
     * Never overwrites what the user typed: a hand-entered address is usually there because the
     * detected one was wrong.
     */
    private fun fillBluetoothAddressIfUnset() {
        val detected = try {
            BluetoothHelper.getBluetoothMacAddress(this)
        } catch (e: Exception) {
            AppLog.w("AapService: could not read this device's Bluetooth address: ${e.message}")
            null
        }
        val seeded = BluetoothAddressSeedPolicy.seed(settings.bluetoothAddress, detected)
        if (seeded.isNotEmpty() && seeded != settings.bluetoothAddress) {
            settings.bluetoothAddress = seeded
            AppLog.i("AapService: filled in this device's Bluetooth address ($seeded) so the " +
                "Bluetooth service can be announced; phone calls need it")
        }
    }

    // Guarded by this service's monitor: capture runs off the main service-command thread.
    // Only a successful capture promotion owns this claim, until release or service shutdown.
    // A setting/permission snapshot is admission for a new capture, not ownership of an open one.
    private var microphoneTypeClaimed = false

    // Serialize shutdown with in-flight promotions. Queued recorder cleanup must not recreate the
    // notification; an actual delivered start still owes Android a base-only foreground promotion.
    @Synchronized
    private fun stopForegroundForShutdown() {
        isDestroying = true
        microphoneTypeClaimed = false
        stopForeground(true)
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as? NotificationManager)?.cancelAll()
        }
    }

    // Refresh the current claim rather than starting a new capture. In particular, a task-removal
    // restart must not drop the microphone type while AudioRecord is still delivering buffers.
    // Lifecycle starts must still promote during the Stop wait, without cancelling Stop or
    // reviving microphone capture.
    @Synchronized
    private fun startForegroundWithCurrentTypes() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val types = if (isDestroying) {
                ForegroundServiceTypePolicy.baseTypeMask(Build.VERSION.SDK_INT)
            } else {
                ForegroundServiceTypePolicy.withMicrophone(
                    Build.VERSION.SDK_INT, microphoneTypeClaimed, microphoneTypeClaimed)
            }
            startForeground(1, createNotification(), types)
        } else {
            startForeground(1, createNotification())
        }
    }

    /**
     * Re-claims the foreground types with the microphone added, for as long as capture is open.
     *
     * The microphone type is while-in-use, so it cannot be claimed at service start: a background
     * start is refused even with RECORD_AUDIO granted. Here the projection is on screen and the app
     * is eligible. Returns whether the claim succeeded, so a refusal declines the phone's request
     * rather than losing the service.
     */
    @Synchronized
    private fun promoteForMicrophone(): Boolean {
        if (isDestroying) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true

        val mask = ForegroundServiceTypePolicy.withMicrophone(
            sdkInt = Build.VERSION.SDK_INT,
            recordAudioGranted = PermissionChecker.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO) == PermissionChecker.PERMISSION_GRANTED,
            headUnitMicEnabled = settings.useHeadUnitMicrophone)

        // The mask can come back without the microphone type when the permission or the setting
        // says no. Capture has already checked both by this point, so say which happened rather
        // than claiming something that did not.
        val claimed = mask and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE != 0
        if (!claimed) {
            AppLog.i("AapService: microphone permission or setting changed before capture; declining")
            return false
        }

        return try {
            startForeground(1, createNotification(), mask)
            microphoneTypeClaimed = true
            AppLog.i("AapService: claimed the microphone foreground-service type for this capture")
            true
        } catch (e: Exception) {
            AppLog.e("AapService: could not claim the microphone foreground-service type " +
                "(${e.message}); declining the phone's request rather than capturing without it", e)
            false
        }
    }

    /** Drops the microphone type again once capture is closed, so it is held only while it is true. */
    @Synchronized
    private fun demoteAfterMicrophone() {
        // Release ownership even if Android refuses this downgrade, so a later refresh cannot
        // reassert the microphone type for a capture that has already closed.
        microphoneTypeClaimed = false
        if (isDestroying || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

        try {
            startForeground(1, createNotification(),
                ForegroundServiceTypePolicy.baseTypeMask(Build.VERSION.SDK_INT))
        } catch (e: Exception) {
            // Nothing to do about it and nothing depends on it: the service stays foreground with
            // the wider mask, which is the state it was already in a moment ago.
            AppLog.w("AapService: could not drop the microphone foreground-service type: ${e.message}")
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLog.i("AapService creating...")
        instance = this
        UsbLauncherManager.boxPhoneLeftPlugged = false
        callControl = CallControl(
            this, serviceScope, App.provide(this).settings,
            isSessionLive = { commManager.isConnected },
            isSelfMode = { selfLauncherManager.isActive }
        ).also { it.repairStale() }
        // A dark screen is not evidence that the car is on.
        if (ScreenPower.isInteractive(this) != false) AccPowerState.noteOn()

        try {
            startForegroundWithCurrentTypes()
        } catch (e: Exception) {
            AppLog.e("ForegroundServiceStartNotAllowedException/Exception caught in onCreate: ${e.message}", e)
            stopSelf()
            return
        }
        fillBluetoothAddressIfUnset()
        // A force-stop or a crash runs no teardown, so a station stand-down can outlive the process
        // that made it. Putting the network back here is what keeps that from stranding the unit off
        // its own WiFi. No-op unless one is standing.
        StationStandDown.restore(this)
        // The same for a Wi-Fi this app switched off for its hotspot.
        HotspotWifiOff.onServiceCreated(this)
        setupCarMode()
        setupNightMode()
        commManager.onSessionFailure = { reason ->
            emitSessionState(SessionStateIntent.STATE_FAILED, reason)
            projectingSinceMs = 0L
        }
        commManager.onUsbHandshakeEnded = { f ->
            serviceScope.launch(Dispatchers.Main) { usbLauncherManager.onUsbHandshakeEnded(f) }
        }
        com.andrerinas.openheadunit.connection.bluetooth.xyauto.XyAutoMediaSession.open(this, this)
        observeConnectionState()
        // ESP32 relay PROJECTION_UP must keep landing; 10s without a recorded write ends the session.
        // Only when this session is on the relay transport (not USB / other modes with a saved board).
        Esp32RelaySession.onProjectionRecordFailed = {
            if (Esp32RelaySession.isRelayTransportActive() && commManager.isConnected) {
                AppLog.w("AapService: PROJECTION_UP not recorded for 10s — ending projection")
                commManager.disconnect(
                    sendByeBye = true,
                    isUserExit = false,
                    honorKillOnDisconnect = false,
                )
            }
        }
        registerReceivers()
        carKeysManager.registerIdleReceivers(this)

        MicRecorder.foregroundClaim = object : MicRecorder.ForegroundMicrophoneClaim {
            override fun claim() = promoteForMicrophone()
            override fun release() = demoteAfterMicrophone()
        }

        // Handle immediate WiFi auto-start check (e.g. if already connected on boot/wake)
        WifiAutoStartReceiver.checkAndStart(this)

        // Create the session early so it exists for the keymap and for early button presses.
        // From API 26 the platform sends media keys to the app that played last, so an early
        // setActive routes nothing there.
        if (mediaSession == null) {
            setupMediaSession()
        }
        val shouldActivate = shouldActivateMediaSession()
        safeMediaSessionCall { it.isActive = shouldActivate }
        if (shouldActivate) {
            updateMediaSessionState(false) // Set initial PlaybackState so system knows our actions
        }
        carKeysManager.onLearnStateChanged = { applyKeyLearnState() }
        selfLauncherManager.onActiveChanged = { applyKeyLearnState() }
        applyKeyLearnState()

        commManager.onAaMediaMetadata = { meta, session -> onAaMediaMetadataFromPhone(meta, session) }
        commManager.onAaPlaybackStatus = { status, session -> onAaPlaybackStatusFromPhone(status, session) }
        commManager.onAaPresentationClosed = ::onAaPresentationClosed
        settingsPrefs = getSharedPreferences("settings", MODE_PRIVATE).also { prefs ->
            prefs.registerOnSharedPreferenceChangeListener(settingsPreferenceListener)
            prefs.registerOnSharedPreferenceChangeListener(deviceHackPreferenceListener)
        }
        ReverseCameraHold.process.onRaiseOwed = { owed, cause ->
            serviceScope.launch(Dispatchers.Main) { replayAfterReverse(owed, cause) }
        }
        ReverseCameraHold.process.projectionInFront = { AapProjectionActivity.isForeground }
        deviceHackManager = DeviceHackManager(commManager.deviceVideoControl) { id, started ->
            AppLog.i("DeviceHack: $id ${if (started) "started" else "stopped"}")
        }
        refreshDeviceHacks()
        serviceScope.launch {
            commManager.connectionState.collect { refreshDeviceHacks() }
        }

        AppLog.init(settings, this)
        syncLogBackendState()


        // Decided here as well as inside initWifiMode() so a paused start skips the wait-for-WiFi
        // machinery entirely rather than setting it up and being turned away at the end of it.
        // Before wireless, not after. A device the USB rules accept starts a switch here, and
        // initWifiModeWithOptionalWait() then stands back for it; one they reject stakes nothing
        // and wireless arms as it always did.
        usbLauncherManager.checkAlreadyConnected()

        val appSettings = App.provide(this).settings
        if (applyBootLoopGuard()) {
            AppLog.w("AapService: Wireless bring-up paused by the boot-loop guard. USB and the rest of the app are unaffected.")
        } else if (appSettings.showsAndroidAuto()) {
            initWifiModeWithOptionalWait()
        } else {
            AppLog.i("AapService: Android Auto disabled by projection platform; skipping AA wireless bring-up")
        }
        scheduleBootLoopStrikeClear()
        registerNetworkMonitor()
        FloatingButtonManager.update(this)
        startCarPlayWireless(StartTrigger.LAUNCH)
    }

    /** Whether the settings ask for wireless CarPlay on a unit that can run it. */
    private fun carPlayWirelessWanted(): Boolean {
        val settings = App.provide(this).settings
        return settings.showsCarPlay() && settings.showsWifi() && CarPlayNativeWiring.enabled(this)
    }

    private val carPlayWirelessStartLock = Any()

    /** The trigger of a start that Android Auto put off. */
    @Volatile private var carPlayWirelessOwed: StartTrigger? = null

    /** Starts, restarts or closes wireless CarPlay, whichever the settings and the signer now ask for. */
    fun startCarPlayWireless(trigger: StartTrigger, linkChanged: Boolean = false) {
        if (isDestroying) return
        // Outside the lock: a start holds it for seconds, and close() is what overtakes that start.
        if (!carPlayWirelessWanted()) {
            carPlayWirelessOwed = null
            AppLog.i("AapService: wireless CarPlay ${Step.CLOSE}, not wanted (trigger=$trigger)")
            carPlayWirelessManagerIfMade?.close()
            return
        }
        // IO: start() waits for the network.
        serviceScope.launch(Dispatchers.IO) {
            synchronized(carPlayWirelessStartLock) { stepCarPlayWireless(trigger, linkChanged) }
        }
    }

    private fun stepCarPlayWireless(trigger: StartTrigger, linkChanged: Boolean, secondTry: Boolean = false) {
        if (isDestroying) return
        val manager = carPlayWirelessManager ?: return
        val asked = carPlayWirelessOwed?.let { maxOf(it, trigger) } ?: trigger
        val signerStale = manager.signerStale
        // Read here, not by the caller: the settings can change while this waits for the lock.
        val step = CarPlayWirelessLinkPolicy.step(
            asked, carPlayWirelessWanted(), manager.isListening, manager.isLive, manager.stoppedByUser,
            androidAutoBusy = isSessionUpOrForming(), linkChanged = linkChanged, signerStale = signerStale,
        )
        AppLog.i(
            "AapService: wireless CarPlay $step (trigger=$asked, listening=${manager.isListening}, " +
                "linkChanged=$linkChanged, signerChanged=$signerStale)"
        )
        carPlayWirelessOwed = asked.takeIf { step == Step.OWE }
        if (step == Step.CLOSE) manager.close()
        if (step != Step.START && step != Step.RESTART) return
        if (step == Step.RESTART) manager.close()
        val settings = App.provide(this).settings
        val asksAlways = settings.showsAndroidAuto() &&
            settings.wifiConnectionMode == WifiLauncherMode.NATIVE &&
            settings.nativeDriverSelectionMode == com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.Mode.ALWAYS
        if (CarPlayWirelessLinkPolicy.holdsForPrompt(asksAlways, asked, driverPromptChecked, driverPromptNotComing)) {
            manager.holdForStartPrompt()
            // The home's check can end between the read and the hold.
            if (driverPromptNotComing) manager.releaseStartPromptHold()
        }
        val started = manager.start()
        // A close in the first moments of start() is lost, so ask once more.
        if (isDestroying || !carPlayWirelessWanted()) {
            AppLog.i("AapService: wireless CarPlay ${Step.CLOSE}, not wanted after its start (trigger=$asked)")
            manager.close()
            return
        }
        if (CarPlayWirelessLinkPolicy.triesStartAgain(started, secondTry, manager.stoppedByUser)) {
            AppLog.i("AapService: wireless CarPlay start failed; trying once more (trigger=$asked)")
            // The whole step again, so "wanted" and Android Auto are read again.
            stepCarPlayWireless(asked, linkChanged = false, secondTry = true)
        } else if (!started && secondTry) {
            AppLog.w("AapService: wireless CarPlay start failed again; it stays off (trigger=$asked)")
        }
    }

    /** Asks again for a start that Android Auto put off. A settings restart brings it back, so the mark stays. */
    private fun askOwedCarPlayWireless(state: CommManager.ConnectionState.Disconnected) {
        val owed = carPlayWirelessOwed ?: return
        if (state.isSettingsRestart) return
        AppLog.i("AapService: the session ended; asking for wireless CarPlay again (trigger=$owed)")
        startCarPlayWireless(owed)
    }

    private fun carModeOwnerPrefs() = getSharedPreferences(CAR_MODE_OWNER_PREFS, MODE_PRIVATE)

    /** Clears a Car Mode hold that a force-stop or crash left behind. It enables nothing: a session does that. */
    private fun setupCarMode() {
        val held = carModeOwnerPrefs().getBoolean(CAR_MODE_HELD_KEY, false)
        val action = CarModeSessionPolicy.atCreate(held)
        if (action == CarModeSessionPolicy.Action.NONE) {
            AppLog.i("AapService: Car mode untouched (service start)")
        } else {
            applyCarMode(action, "service start, stale hold")
        }
    }

    private fun carPlayLiveNow(): Boolean = CarModeSessionPolicy.carPlaySecured(
        carPlayNativeManagerIfMade?.phase?.value,
        carPlayWirelessManagerIfMade?.phase?.value,
        if (carPlayBoxLazy.isInitialized()) carPlayBoxLazy.value.state.value else null,
    )

    /**
     * Car Mode follows a live Android Auto session or a secured CarPlay session.
     * See [CarModeSessionPolicy.aaSync] for why Android Auto enables after a short settle delay.
     */
    private fun syncCarMode(state: CommManager.ConnectionState) {
        val carPlayLive = carPlayLiveNow()
        when (CarModeSessionPolicy.aaSync(
            transportStarted = state is CommManager.ConnectionState.TransportStarted,
            disconnected = state is CommManager.ConnectionState.Disconnected,
            connecting = state is CommManager.ConnectionState.Connecting,
            currentlyEnabled = carModeState.enabled,
        )) {
            CarModeSessionPolicy.AaSyncAction.DEFER_ENABLE -> {
                if (carModeEnableJob?.isActive == true) return
                carModeEnableJob = serviceScope.launch {
                    delay(CarModeSessionPolicy.AA_ENABLE_SETTLE_MS)
                    if (commManager.connectionState.value is CommManager.ConnectionState.TransportStarted) {
                        stepCarMode(aaLive = true, carPlayLive = carPlayLiveNow(), ended = false)
                    }
                }
            }
            CarModeSessionPolicy.AaSyncAction.CANCEL_AND_END -> {
                carModeEnableJob?.cancel()
                carModeEnableJob = null
                stepCarMode(aaLive = false, carPlayLive = carPlayLive, ended = true)
            }
            CarModeSessionPolicy.AaSyncAction.CANCEL -> {
                carModeEnableJob?.cancel()
                carModeEnableJob = null
                stepCarMode(aaLive = false, carPlayLive = carPlayLive, ended = false)
            }
            CarModeSessionPolicy.AaSyncAction.KEEP -> {
                if (state !is CommManager.ConnectionState.TransportStarted) {
                    stepCarMode(aaLive = false, carPlayLive = carPlayLive, ended = false)
                }
            }
        }
    }

    private fun syncCarModeFromCarPlay() {
        val state = commManager.connectionState.value
        val aaActive = state is CommManager.ConnectionState.HandshakeComplete ||
            state is CommManager.ConnectionState.TransportStarted
        val aaLive = state is CommManager.ConnectionState.TransportStarted && carModeState.enabled
        val carPlayLive = carPlayLiveNow()
        val ended = CarModeSessionPolicy.carPlaySyncEnded(aaActive, carPlayLive)
        stepCarMode(aaLive, carPlayLive, ended)
    }

    private fun stepCarMode(aaLive: Boolean, carPlayLive: Boolean, ended: Boolean) {
        val step = CarModeSessionPolicy.step(
            carModeState, aaLive, carPlayLive, ended, App.provide(this).settings.isCarLauncherActive
        )
        carModeState = step.state
        applyCarMode(step.action, if (step.action == CarModeSessionPolicy.Action.ENABLE) "session" else "session end")
    }

    private fun watchCarModeSource(phase: kotlinx.coroutines.flow.Flow<*>) {
        serviceScope.launch { phase.collect { syncCarModeFromCarPlay() } }
    }

    private fun applyCarMode(action: CarModeSessionPolicy.Action, why: String) {
        try {
            when (action) {
                CarModeSessionPolicy.Action.ENABLE -> {
                    val mgr = uiModeManager ?: (getSystemService(UI_MODE_SERVICE) as? UiModeManager) ?: return
                    uiModeManager = mgr
                    carModeOwnerPrefs().edit().putBoolean(CAR_MODE_HELD_KEY, true).commit()
                    mgr.enableCarMode(0)
                    AppLog.i("AapService: Car mode on ($why)")
                }
                CarModeSessionPolicy.Action.DISABLE -> {
                    val mgr = uiModeManager ?: (getSystemService(UI_MODE_SERVICE) as? UiModeManager)
                    mgr?.disableCarMode(0)
                    carModeOwnerPrefs().edit().putBoolean(CAR_MODE_HELD_KEY, false).commit()
                    AppLog.i("AapService: Car mode off ($why)")
                }
                CarModeSessionPolicy.Action.SKIP_FOR_LAUNCHER ->
                    AppLog.i("AapService: Car launcher is active, skipping enableCarMode to prevent 'Driving app running' notification")
                CarModeSessionPolicy.Action.NONE -> {}
            }
        } catch (e: Exception) {
            AppLog.w("AapService: Car mode $action failed: ${e.message}")
        }
    }

    /** Initialises [NightModeManager] and forwards night-mode changes to Android Auto via AAP. */
    private fun setupNightMode() {
        nightModeManager = NightModeManager(this, App.provide(this).settings) { isNight ->
            AppLog.i("NightMode update: $isNight")
            commManager.send(NightModeEvent(isNight))
            // Also notify local components (for AA monochrome filter)
            val intent = Intent(ACTION_NIGHT_MODE_CHANGED).apply {
                setPackage(packageName)
                putExtra("isNight", isNight)
            }
            sendBroadcast(intent)
        }
    }

    /**
     * Tells automation tools what the session is doing. Implicit and unguarded, because automation
     * apps cannot hold an app-declared permission; it carries no credentials and never names the phone.
     */
    private fun emitSessionState(state: String, reason: String = SessionStateIntent.REASON_NONE) {
        // isLoopbackSession, not selfLauncherManager.isActive: the launcher flag is set before the
        // launchers run and outlives a launch that never connected, which is exactly the state this
        // reports on. A loopback session is a socket session too, so it has to be asked first.
        val transport = when {
            commManager.isLoopbackSession -> "self"
            commManager.isWirelessSession -> "wifi"
            commManager.isConnected -> "usb"
            else -> "unknown"
        }
        val uptime =
            if (projectingSinceMs == 0L) 0L else SystemClock.elapsedRealtime() - projectingSinceMs
        AppLog.i("AapService: session state $state${if (reason.isEmpty()) "" else " ($reason)"}")
        try {
            sendBroadcast(SessionStateIntent(state, transport, reason, uptime))
        } catch (e: Exception) {
            AppLog.w("AapService: could not broadcast session state: ${e.message}")
        }
    }

    private fun quiesceCarPlayForAaConnect() {
        com.andrerinas.openheadunit.connection.carplaynative.CarPlayStatusTracker.clearConnecting()
        carPlayWirelessManagerIfMade?.let { cp ->
            cp.setPromptHold(false)
            cp.deferBackground(
                com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.CHOSEN_EXCLUSIVE_MS
            )
        }
    }

    private fun clearConnectionStagePeerName() {
        ConnectionStageTracker.clearPeerName()
    }

    /**
     * Single observer for all [CommManager.ConnectionState] transitions.
     *
     * Skips the initial disconnected replay. The terminal snapshot also records physical
     * success so teardown runs even if this collector missed every live state.
     */
    private fun observeConnectionState() {
        // CommManager survives service recreation. Ignore only the terminal already present
        // at subscription setup, not a new end published before this coroutine starts.
        val initialTerminal = if (!hasEverConnected)
            commManager.connectionState.value as? CommManager.ConnectionState.Disconnected else null
        serviceScope.launch {
            commManager.connectionState.collect { state ->
                automaticReconnect.onStateChanged()
                usbReconnect.onStateChanged()
                if (Build.VERSION.SDK_INT >= 26) {
                    val live = state is CommManager.ConnectionState.Connected ||
                        state is CommManager.ConnectionState.StartingTransport ||
                        state is CommManager.ConnectionState.HandshakeComplete ||
                        state is CommManager.ConnectionState.TransportStarted
                    if (com.andrerinas.openheadunit.connection.wifi.scan.ScanControlPolicy.wirelessTransport(
                            live, commManager.isWirelessSession, commManager.isLoopbackSession)) {
                        val native = wifiLauncherManager.active as? com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherNative
                        val accepted = commManager.acceptedWirelessSession
                        if (native != null && accepted != null) {
                            WifiScanControl.session(this@AapService, accepted,
                                native.strategy == com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy.HOTSPOT)
                        } else WifiScanControl.end(this@AapService)
                    } else WifiScanControl.end(this@AapService)
                }
                refreshXyAutoMediaPolicy(state)
                syncCarMode(state)
                if (state === initialTerminal) return@collect
                // Activity can advance the handshake before this conflated collector sees
                // Connected. Every observed live phase must retire obsolete Save launch work.
                if (state is CommManager.ConnectionState.Connecting ||
                    state is CommManager.ConnectionState.Connected ||
                    state is CommManager.ConnectionState.StartingTransport ||
                    state is CommManager.ConnectionState.HandshakeComplete ||
                    state is CommManager.ConnectionState.TransportStarted) {
                    quiesceCarPlayForAaConnect()
                }
                if (state is CommManager.ConnectionState.Connected ||
                    state is CommManager.ConnectionState.StartingTransport ||
                    state is CommManager.ConnectionState.HandshakeComplete ||
                    state is CommManager.ConnectionState.TransportStarted) {
                    selfLauncherManager.onConnectionEstablished()
                }
                when (state) {
                    is CommManager.ConnectionState.Connecting -> {
                        // Nothing is announced until this attempt's own service discovery.
                        CarLink.onSessionEnded()
                        // A new attempt means the old session is over; Disconnected may be skipped.
                        endHandsFreeHold("the session ended")
                        emitSessionState(SessionStateIntent.STATE_CONNECTING)
                    }
                    is CommManager.ConnectionState.Connected -> {
                        // Connection resources are already active before projection has a surface.
                        // Record this boundary so an early handshake cancellation cleans them up.
                        hasEverConnected = true
                        emitSessionState(SessionStateIntent.STATE_CONNECTED)
                        onConnected()
                    }
                    is CommManager.ConnectionState.HandshakeComplete -> {
                        // At SSL, not at the transport open: until then the arbiter owns the window.
                        if (Esp32RelaySession.shouldNotifyProjection(this@AapService)) {
                            Esp32RelaySession.notifyProjection(true)
                        }
                        (wifiLauncherManager.active as? WifiLauncherNative)?.onSessionSecured()
                        quiesceWirelessForWiredSession()
                        StationStandDown.onSessionLive(this@AapService, wifiLockHeldForMs())
                        projectionRaisesThisSession = 0
                        sessionEndedByHand = false // A mark from a disconnect that found no session.
                        unprojectedEndsInARow = ProjectionRaiseDeadlinePolicy.endsInARowAfter(
                            unprojectedEndsInARow, projected = false, userRequested = commManager.attemptUserRequested)
                        raiseProjectionOrRunScreenless()
                        beginHandsFreeHold()
                    }
                    is CommManager.ConnectionState.TransportStarted -> {
                        if (commManager.isProjectionVideoFocusSuppressed) {
                            commManager.send(com.andrerinas.openheadunit.aap.protocol.messages.VideoFocusEvent(
                                gain = false, unsolicited = false
                            ))
                        }
                        // Conflated collector may skip Connected — still release ESP32 relay HFP here.
                        if (Esp32RelaySession.shouldNotifyProjection(this@AapService)) {
                            Esp32RelaySession.notifyProjection(true)
                        }
                        quiesceWirelessForWiredSession() // The flow is conflated: HandshakeComplete can be skipped.
                        (wifiLauncherManager.active as? WifiLauncherNative)?.onSessionSecured()
                        StationStandDown.onSessionLive(this@AapService, wifiLockHeldForMs())
                        // Backstop for a skipped Connected; a no-op once onConnected released it.
                        stopDummyVpn(DummyVpnPolicy.Reason.SELF_MODE_SESSION_LIVE)
                        cancelProjectionRaiseDeadline()
                        unprojectedEndsInARow = ProjectionRaiseDeadlinePolicy.endsInARowAfter(
                            unprojectedEndsInARow, projected = true, userRequested = false)
                        hasEverConnected = true
                        projectingSinceMs = SystemClock.elapsedRealtime()
                        emitSessionState(SessionStateIntent.STATE_PROJECTING)
                        sendBroadcast(Intent(ACTION_REQUEST_NIGHT_MODE_UPDATE).apply {
                            setPackage(packageName)
                        })
                        maybeAutoResumePlaybackOnReconnect()
                        beginHandsFreeHold() // The flow is conflated; begin is idempotent.
                    }
                    is CommManager.ConnectionState.Error -> {
                        // The flow is conflated and a synchronous disconnect() follows the emit, so
                        // count failures where they happen (CommManager.onUsbHandshakeEnded).
                    }
                    is CommManager.ConnectionState.Disconnected -> {
                        clearConnectionStagePeerName()
                        CarLink.onSessionEnded()
                        // Before any wireless re-arm can poke the phone.
                        endHandsFreeHold("the session ended", disconnectReachedSsl = state.reachedSsl)
                        selfLauncherManager.onConnectionEnded(state)
                        if (hasEverConnected || state.hadPhysicalConnection) {
                            hasEverConnected = true
                            emitSessionState(
                                SessionStateIntent.STATE_DISCONNECTED,
                                when {
                                    state.isSettingsRestart -> SessionStateIntent.REASON_SETTINGS_RESTART
                                    state.isUserExit -> SessionStateIntent.REASON_USER_EXIT
                                    !state.isClean -> SessionStateIntent.REASON_LINK_LOST
                                    else -> SessionStateIntent.REASON_PHONE_LEFT
                                }
                            )
                            projectingSinceMs = 0L
                            onDisconnected(state)
                        } else {
                            askOwedCarPlayWireless(state) // No teardown runs for this end.
                        }
                    }
                    else -> {}
                }
            }
        }
    }

    private fun refreshXyAutoMediaPolicy(state: CommManager.ConnectionState) {
        // Only a completed AA handshake can take ownership of the vendor projection policy.
        // Flow is conflated, so TransportStarted also covers an unobserved HandshakeComplete event.
        val accepted = if (!isDestroying &&
            commManager.isWirelessSession && !commManager.isLoopbackSession &&
            (state is CommManager.ConnectionState.HandshakeComplete ||
                state is CommManager.ConnectionState.TransportStarted))
            commManager.acceptedWirelessAudioSession else null
        com.andrerinas.openheadunit.connection.bluetooth.xyauto.XyAutoMediaSession.update(this, this, accepted)
    }

    private fun maybeAutoResumePlaybackOnReconnect() {
        val settings = App.provide(this).settings
        val now = SystemClock.elapsedRealtime()
        val playback = reconnectPlayback.consume(now)
        val elapsedSinceDisconnect = playback.elapsedMs
        val wasPlaying = playback.wasPlaying

        val shouldResume = AutoResumePlaybackPolicy.shouldResume(
            enabled = settings.autoResumePlaybackOnReconnect,
            wasPlayingBeforeDisconnect = wasPlaying,
            elapsedSinceDisconnectMs = elapsedSinceDisconnect
        )

        if (shouldResume) {
            AppLog.i("AapService: Auto-resuming playback on reconnect (${elapsedSinceDisconnect}ms since disconnect)")
            autoResumePlaybackJob?.cancel()
            autoResumePlaybackJob = serviceScope.launch {
                try {
                    // Allow Android Auto on the phone time to settle and attach its media player session
                    delay(1500L)
                    if (!isActive || isDestroying) return@launch

                    // Confirm that the connection is still alive and in TransportStarted before sending keys
                    if (commManager.connectionState.value is CommManager.ConnectionState.TransportStarted) {
                        AppLog.i("AapService: Dispatching auto-resume play key")
                        commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY, true, null, "auto-resume")
                        commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY, false, null, "auto-resume")
                    } else {
                        AppLog.w("AapService: Connection state changed before auto-resume could dispatch")
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.e("AapService: Error while auto-resuming playback: ${e.message}", e)
                }
            }
        } else {
            AppLog.d("AapService: Skipping auto-resume playback (wasPlaying=$wasPlaying, elapsed=${elapsedSinceDisconnect}ms)")
        }
    }

    /**
     * Called by [CommManager.ConnectionState.Connected] observer:
     * 1. Refreshes the foreground notification.
     * 2. Activates a [MediaSessionCompat] so media keys are routed to Android Auto.
     * 3. Starts the SSL handshake ([CommManager.startHandshake]) **in parallel** with
     *    launching [AapProjectionActivity], hiding multi-second handshake latency behind
     *    activity-inflation time.
     *
     * The inbound message loop ([CommManager.startReading]) is intentionally NOT started
     * here. It is deferred until [AapProjectionActivity] confirms its render surface is
     * ready (via [CommManager.ConnectionState.HandshakeComplete] observer), guaranteeing
     * that [VideoDecoder.setSurface] is always called before the first video frame arrives.
     */
    /**
     * What a Native AA setup QR would carry, or null while that mode is not running.
     *
     * The settings screen asks through [instance], because the network, the port and the Bluetooth
     * identity only exist once the launcher has resolved them, and a QR built from anything else
     * would write a record the phone keeps and cannot use.
     */
    fun projectionQrSnapshot(): ProjectionQrSnapshot? =
        (wifiLauncherManager.active as? WifiLauncherNative)?.handshakeManager?.projectionQrSnapshot()

    /** The handshake hands the phone over just before its session forms; the hold reads it at SSL. */
    fun noteHandoffPeer(address: String) {
        handoffPeer.set(PeerRecord(address, SystemClock.elapsedRealtime()))
    }

    // Compare-and-set loop: AtomicReference.updateAndGet needs API 24.
    private fun updateHandoffPeer(change: (PeerRecord?) -> PeerRecord?) {
        while (true) {
            val current = handoffPeer.get()
            if (handoffPeer.compareAndSet(current, change(current))) return
        }
    }

    private fun beginHandsFreeHold() {
        val serial = commManager.connectedSerial
        // The collector can miss a whole Connected, Disconnected, Connected: a new serial is a new phone.
        if (HandsFreeHoldPolicy.isNewSession(holdSerial, serial)) {
            callControl?.end("the session ended")
            val nativeWireless = commManager.isWirelessSession && wifiLauncherManager.active is WifiLauncherNative
            val now = SystemClock.elapsedRealtime()
            var taken: PeerRecord?
            while (true) {
                taken = handoffPeer.get()
                if (handoffPeer.compareAndSet(taken, HandsFreeHoldPolicy.recordAfterTake(taken, nativeWireless))) break
            }
            sessionPhoneAddress = HandsFreeHoldPolicy.peerForSession(taken, now, nativeWireless)
            if (nativeWireless && sessionPhoneAddress == null) {
                AppLog.i("AapService: no Bluetooth handshake came before this session, or it was over 90 s old, so the phone is not known from it.")
            }
            holdSerial = serial
            holdStartedAt = now
        }
        callControl?.begin(sessionPhoneAddress)
    }

    // A new attempt keeps the record: the handoff comes before it. Only a Disconnected passes disconnectReachedSsl.
    private fun endHandsFreeHold(reason: String, disconnectReachedSsl: Boolean? = null) {
        sessionPhoneAddress = null
        if (disconnectReachedSsl != null) updateHandoffPeer { HandsFreeHoldPolicy.recordAfterDisconnect(it, disconnectReachedSsl, holdStartedAt) }
        holdSerial = HandsFreeHoldPolicy.NO_SESSION
        callControl?.end(reason)
    }

    private fun onConnected() {
        usbLauncherManager.setSwitchingToProjection(false)
        updateNotification()
        // apply_hfp: projection TCP is up — ESP32 relay must release HFP and stop wake retries.
        // Only when AA came up over the board (not USB / Headunit Server with a saved board).
        if (Esp32RelaySession.shouldNotifyProjection(this)) {
            Esp32RelaySession.notifyProjection(true)
        }
        // Whatever the transport, the wake-up loop has nothing left to do. Event driven rather
        // than left to the loop's own 15 s poll. A wireless session also marks the P2P group as
        // one that works, which is what keeps it up when the phone leaves later.
        (wifiLauncherManager.active as? WifiLauncherNative)?.onSessionEstablished()
        if (UsbSessionQuiescePolicy.shouldAcquireWifiLock(commManager.isWirelessSession, Build.VERSION.SDK_INT) {
                HotspotManager.isApUp(this)
            }) {
            acquireWifiLock()
        }
        // After the quiesce, which may have just stopped the P2P group: shouldStartForSession()
        // asks for a wireless Native AA session, so a wired one gets no VPN either way.
        // The tun only lets Android Auto launch offline; held for the session it takes IPv4
        // from every network joined later.
        stopDummyVpn(DummyVpnPolicy.Reason.SELF_MODE_SESSION_LIVE)
        maybeStartSessionDummyVpn()

        // Activate session-scoped car key receivers (e.g. FYT)
        carKeysManager.onSessionStarted(this, carPlay = false)

        // Reactivate the existing MediaSession (created in onCreate, kept alive across disconnects)
        val shouldActivate = shouldActivateMediaSession()
        safeMediaSessionCall { it.isActive = shouldActivate }
        if (shouldActivate) {
            updateMediaSessionState(true)
            applyPlaceholderMediaMetadata()
        } else {
            updateMediaSessionState(false)
        }

        // Link audio focus state changes to our MediaSession state
        commManager.onAudioFocusStateChanged = { isPlaying ->
            if (shouldActivateMediaSession()) {
                // The phone releases focus after a pause, so a focus loss must not turn PAUSED into STOPPED.
                updateMediaSessionState(isPlaying, lastAaPlaybackPaused)
            }
        }

        // AapAudio owns focus for the projection session. CommManager requests static focus
        // when the transport starts reading and releases it with that transport.

        // Start GpsLocationService and NightModeManager sensor tracking
        AppLog.i("AapService: Starting GpsLocationService and NightModeManager since connection is established")
        startService(GpsLocationService.intent(this))
        nightModeManager?.start()

        serviceScope.launch { commManager.startHandshake() }
    }

    /**
     * @param allowNotificationFallback whether a full-screen-intent notification may stand in when
     *   there is no overlay permission. False on the call path, where it would compete with the
     *   call screen's own full-screen intent.
     */
    private fun launchAapProjectionActivity(
        trigger: ProjectionCoverPolicy.Trigger,
        allowNotificationFallback: Boolean = true,
    ): Boolean {
        if (App.isPiPActive) {
            AppLog.i("AapService: Skipping projection launch because PiP is active")
            return false
        }

        if (suppressNextProjectionRaise) {
            suppressNextProjectionRaise = false
            AppLog.i("AapService: Not raising the projection, a no_ui command asked for the session only")
            return false
        }

        // The user is configuring the app. SettingsActivity raises the projection itself when it
        // goes, and MainActivity.onResume does the same on the way back to the home screen.
        if (SettingsActivity.isForeground) {
            AppLog.i("AapService: Not raising the projection, the settings screen is open")
            return false
        }

        if (!ProjectionRaiseGate.allows(trigger, opensProjection = true)) return false

        screenlessSession = false

        val intent = AapProjectionActivity.intent(this).apply {
            putExtra(AapProjectionActivity.EXTRA_FOCUS, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }

        val canOverlay = AppPermissions.isOverlayGranted(this)
        // The chosen display has to reach every route, not just the direct one, or the projection
        // lands on the built-in panel whenever the overlay or the notification answers.
        val displayOptions = DisplayTargets.projectionLaunchOptions(this, App.provide(this).settings)
        val strategy = ActivityLaunchPolicy.chooseLaunchStrategy(
            Build.VERSION.SDK_INT, canOverlay, App.hasStartedActivity
        )
        // Which route was taken is the difference between a session that projects and one that
        // waits on a notification tap, and nothing used to record it.
        AppLog.i("AapService: raising the projection by $strategy (overlay=$canOverlay, " +
            "foreground=${App.hasStartedActivity})")
        when (strategy) {
            ActivityLaunchPolicy.LaunchStrategy.DIRECT -> {
                try { startActivity(intent, displayOptions) }
                catch (e: Exception) { AppLog.e("Projection launch failed: ${e.message}") }
            }
            ActivityLaunchPolicy.LaunchStrategy.OVERLAY -> {
                if (!launchViaOverlayTrampoline(intent, displayOptions)) {
                    AppLog.w("Projection overlay trampoline failed, trying direct")
                    try { startActivity(intent, displayOptions) }
                    catch (e: Exception) { AppLog.e("Projection direct fallback failed: ${e.message}") }
                }
            }
            ActivityLaunchPolicy.LaunchStrategy.NOTIFICATION ->
                if (allowNotificationFallback) {
                    AppLog.w("AapService: no permission to draw over other apps, so the projection " +
                        "is a notification the user has to tap. Turn that permission on to have it " +
                        "come up by itself.")
                    launchProjectionViaNotification(intent, displayOptions)
                } else AppLog.w("AapService: No overlay permission, not raising the projection")
        }
        return true
    }

    /**
     * At the end of the handshake: raise the projection, or run the session without it. The
     * projection screen starts the message loop once its surface is ready. A no_ui session has no
     * screen coming, so it would sit after the handshake until the phone gave up: start the loop
     * here. The main picture gets no focus until the screen is raised; audio, navigation data and
     * a second display run meanwhile.
     */
    private fun raiseProjectionOrRunScreenless() {
        val sessionOnly = suppressNextProjectionRaise
        val raised = launchAapProjectionActivity(ProjectionCoverPolicy.Trigger.SSL)
        armProjectionRaiseDeadline(raised)
        screenlessSession = ScreenlessSessionPolicy.startsWithoutScreen(sessionOnly, raised)
        if (screenlessSession) {
            AppLog.i("AapService: no_ui session, starting the message loop without the projection screen")
            serviceScope.launch { commManager.startReading() }
        }
    }

    /**
     * A handshake that never becomes a picture used to sit on a live socket indefinitely. One
     * retry, then the session ends so the phone can start a fresh one instead of waiting.
     */
    private fun armProjectionRaiseDeadline(raiseAttempted: Boolean) {
        projectionRaiseJob?.cancel()
        if (!ProjectionRaiseDeadlinePolicy.arms(raiseAttempted)) return
        projectionRaisesThisSession++
        projectionRaiseJob = serviceScope.launch {
            delay(ProjectionRaiseDeadlinePolicy.DEADLINE_MS)
            if (commManager.connectionState.value is CommManager.ConnectionState.TransportStarted) return@launch
            when (ProjectionRaiseDeadlinePolicy.actionFor(projectionRaisesThisSession, unprojectedEndsInARow)) {
                ProjectionRaiseDeadlinePolicy.Action.RETRY_RAISE -> {
                    AppLog.w("AapService: the handshake finished ${ProjectionRaiseDeadlinePolicy.DEADLINE_MS}ms " +
                        "ago and the projection screen has not come up, so nothing is reading the " +
                        "session. Raising it again.")
                    armProjectionRaiseDeadline(launchAapProjectionActivity(ProjectionCoverPolicy.Trigger.RAISE_RETRY))
                }
                ProjectionRaiseDeadlinePolicy.Action.END_AND_RECOVER -> {
                    AppLog.e("AapService: the projection screen never came up, so this session can " +
                        "carry nothing. Ending it so the phone can start a new one.")
                    unprojectedEndsInARow++
                    // Close the formed session gracefully, but keep the service and automatic
                    // recovery available for the replacement this deadline is asking for.
                    commManager.disconnect(sendByeBye = true, isUserExit = false, honorKillOnDisconnect = false)
                }
                ProjectionRaiseDeadlinePolicy.Action.END_AND_HOLD -> {
                    AppLog.e("AapService: the projection screen never came up again, so this session ends " +
                        "and automatic reconnection waits until something asks for it.")
                    unprojectedEndsInARow++
                    // A Native re-arm must not wake the phone: that would start the same loop.
                    sessionEndedByHand = true
                    commManager.disconnect(sendByeBye = true, isUserExit = false, honorKillOnDisconnect = false,
                        reason = CommManager.DisconnectReason.PROJECTION_UNRAISED)
                }
            }
        }
    }

    private fun cancelProjectionRaiseDeadline() {
        projectionRaiseJob?.cancel()
        projectionRaiseJob = null
    }

    private fun launchProjectionViaNotification(launchIntent: Intent, displayOptions: Bundle? = null) {
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val fullScreenPi = PendingIntent.getActivity(
            this, PROJECTION_LAUNCH_NOTIFICATION_ID, launchIntent, piFlags, displayOptions
        )

        val notification = NotificationCompat.Builder(this, App.bootStartChannel)
            .setSmallIcon(R.drawable.ic_stat_aa)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.android_auto_starting))
            .setFullScreenIntent(fullScreenPi, true)
            .setContentIntent(fullScreenPi)
            .setAutoCancel(true)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(PROJECTION_LAUNCH_NOTIFICATION_ID, notification)
        serviceScope.launch {
            delay(5000)
            nm.cancel(PROJECTION_LAUNCH_NOTIFICATION_ID)
        }
    }

    private fun setupMediaSession() {
        val mbr = ComponentName(this, MediaButtonReceiver::class.java)
        mediaSession = MediaSessionCompat(this, "HeadunitRevived", mbr, null).apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onMediaButtonEvent(mediaButtonEvent: Intent?): Boolean {
                    val keyEvent = mediaButtonEvent?.let { IntentCompat.getParcelableExtra(it, Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java) }

                    if (keyEvent != null) {
                        val actionStr = if (keyEvent.action == android.view.KeyEvent.ACTION_DOWN) "DOWN" else "UP"
                        AppLog.d("MediaButtonEvent: Received key ${keyEvent.keyCode} ($actionStr)")

                        // While the keymap screen learns, the key goes to it and nowhere else.
                        if (carKeysManager.isLearning) {
                            if (KeyLearnPolicy.feedsLearnScreen(keyEvent.action, keyEvent.repeatCount)) {
                                sendBroadcast(Intent(KeyIntent.action).apply {
                                    setPackage(packageName)
                                    putExtra(KeyLearnPolicy.EXTRA_ROUTE, "session")
                                    putExtra(KeyIntent.extraEvent, keyEvent)
                                })
                            }
                            return true
                        }

                        // Every edge and repeat stops here; a repeat DOWN would reach onSkipToNext otherwise.
                        if (ProjectionKeyPolicy.isIgnored(settings.keyBindings, keyEvent.keyCode, "mediasession")) {
                            if (keyEvent.action == android.view.KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                                AppLog.d("MediaButtonEvent: Dropping ignored key ${keyEvent.keyCode}")
                            }
                            return true
                        }

                        // Only handle ACTION_DOWN to prevent double triggers from standard Android behavior.
                        // Physical double triggers are handled by CommManager.sendKey deduplication.
                        if (keyEvent.action == android.view.KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                            AppLog.i("MediaButtonEvent: Processing key ${keyEvent.keyCode}")
                            // Send a complete click sequence (press + release) immediately
                            commManager.sendKey(keyEvent.keyCode, true, keyEvent.downTime, "mediasession")
                            commManager.sendKey(keyEvent.keyCode, false, keyEvent.downTime, "mediasession")
                            return true
                        }

                        // Consume ACTION_UP to prevent fallback
                        if (keyEvent.action == android.view.KeyEvent.ACTION_UP) {
                            return true
                        }
                    }

                    return super.onMediaButtonEvent(mediaButtonEvent)
                }

                override fun onPause() {
                    AppLog.i("MediaSession: Processing transport control action = KEYCODE_MEDIA_PAUSE")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, true, null, "transport-control")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, false, null, "transport-control")
                }

                override fun onPlay() {
                    AppLog.i("MediaSession: Processing transport control action = KEYCODE_MEDIA_PLAY")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY, true, null, "transport-control")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY, false, null, "transport-control")
                }

                override fun onSkipToNext() {
                    AppLog.i("MediaSession: Processing transport control action = KEYCODE_MEDIA_NEXT")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT, true, null, "transport-control")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT, false, null, "transport-control")
                }

                override fun onSkipToPrevious() {
                    AppLog.i("MediaSession: Processing transport control action = KEYCODE_MEDIA_PREVIOUS")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, true, null, "transport-control")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, false, null, "transport-control")
                }

                override fun onStop() {
                    AppLog.i("MediaSession: Processing transport control action = KEYCODE_MEDIA_STOP")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_STOP, true, null, "transport-control")
                    commManager.sendKey(android.view.KeyEvent.KEYCODE_MEDIA_STOP, false, null, "transport-control")
                }
            })
            setPlaybackToLocal(android.media.AudioManager.STREAM_MUSIC)
        }
        applyPlaceholderMediaMetadata()
    }

    // Discovery and USB re-enumeration have different owners. A failed wireless attempt
    // must not replace the USB device check still owed by the preceding recovery interval.
    private fun reconnectTimer() =
        AutomaticReconnect(serviceScope, { commManager.connectionState.value }, { isDestroying })
    private val automaticReconnect by lazy { reconnectTimer() }
    private val usbReconnect by lazy { reconnectTimer() }

    /**
     * Called by [CommManager.ConnectionState.Disconnected] observer:
     * 1. Refreshing the notification (unless we are already tearing down)
     * 2. Releasing the [MediaSessionCompat]
     * 3. Stopping audio/video decoders on the IO thread
     * 4. Scheduling a reconnect attempt if applicable (see [scheduleReconnectIfNeeded])
     */
    private fun onDisconnected(state: CommManager.ConnectionState.Disconnected) {
        // A failed USB open has no live AAP resources to retire. Its Save loop and fallback
        // still own recovery; an end after the open has run onConnected and needs the full cleanup.
        if (!state.hadPhysicalConnection && state.settingsRetryOwner?.acceptsSettingsRestart(state) == true) return
        // Down notices clear an armed watch even after the carrier already dropped the sink.
        if (Esp32RelaySession.hasSavedEsp32Relay(this)) {
            Esp32RelaySession.notifyProjection(false)
        }
        // Consume the ending session's bookkeeping even when a later explicit Start has
        // already superseded this notification. Attempt policy (cooldown, Self resources,
        // reconnect) is fenced separately from ended-session resources such as GPS and
        // the Wi-Fi lock: a new arm alone does not take ownership of those resources.
        val endedByHand = sessionEndedByHand
        sessionEndedByHand = false
        if (state.hadPhysicalConnection) {
            // Only a USB end nobody asked for opens the glitch window; any other end closes it.
            val glitch = !state.isUserExit && !endedByHand &&
                App.provide(this).settings.lastConnectionType == Settings.CONNECTION_TYPE_USB
            lastUncleanSessionEndAt = if (glitch) SystemClock.elapsedRealtime() else 0L
        }
        // Capture ownership when Bluetooth requests the stop, not when its terminal is
        // eventually observed: a skipped terminal must not lend this intent to a new arm.
        val standDownOwned = pendingStandDown?.let(wifiLauncherManager::isCleanupCurrent) == true
        pendingStandDown = null
        val standDownLabel = synchronized(externalPowerLock) {
            pendingStandDownLabel.also {
                pendingStandDownLabel = null
                if (it == EXTERNAL_POWER_STAND_DOWN) externalPowerEndReached = true
            }
        }
        val endedByPower = standDownLabel == EXTERNAL_POWER_STAND_DOWN
        val wasQuiescedForWiredSession = wirelessQuiescedForWiredSession
        wirelessQuiescedForWiredSession = false
        var cleanupTicket = wifiLauncherManager.cleanupTicketFor(state)
        val teardownCompletion = exitTeardownDone.takeIf { exitTeardownState === state }
        // IO may already have published a newer state. That alone transfers nothing: this is
        // the single Main collector, so the newer state's handlers (onConnected, the handshake
        // deadline, ...) run only after this call returns. Whatever the collector acquired so
        // far belongs to the session this terminal ends and is released below either way;
        // only the attempt policy the newer state may own is skipped.
        val superseded = commManager.connectionState.value !== state

        // Bluetooth stand-down is the ended session's intent, not attempt policy. Another
        // socket publishing a state does not withdraw it; an arm since this terminal does,
        // because the arm advanced the generation on Main and owns the launcher now.
        fun standDownIfStillOwned() {
            val ticket = cleanupTicket ?: return
            val label = standDownLabel ?: return
            // Save hands the route to its own restart, which never applied a stand-down.
            if (!standDownOwned || state.isSettingsRestart || !wifiLauncherManager.isCleanupCurrent(ticket)) return
            val wiredRearmHeld = wiredRearmHeldForStandDown.also { wiredRearmHeldForStandDown = false }
            val powerBack = endedByPower && synchronized(externalPowerLock) { externalPowerBackWhileEnding }
            // A return seen during the end may have been unplugged again; the plug decides, not the event.
            val pluggedNow = powerBack && isExternalPowerPresent()
            val holds = ExternalPowerDisconnectPolicy.standDownHolds(powerBack, pluggedNow)
            if (wiredRearmHeld) when (ExternalPowerDisconnectPolicy.wiredRearm(holds, endedByPower)) {
                WiredRearm.NOW -> launchWiredSessionRearm()
                WiredRearm.ON_POWER_BACK -> wiredRearmOwedToPowerBack = true
                WiredRearm.DROP -> AppLog.i("AapService: $label: the wired session's wireless re-arm is dropped with the stand-down.")
            }
            if (!holds) {
                AppLog.i("AapService: $label: power came back while the session was ending; not standing down.")
                return
            }
            if (powerBack) {
                synchronized(externalPowerLock) { externalPowerBackWhileEnding = false }
                AppLog.i("AapService: $label: power came back and went again while the session was ending; standing down.")
            }
            // Every mode, not only Native: Helper's user-exit branch restarts discovery
            // and Auto's loop keeps running, which would re-advertise right after the session
            // ended. Something has to ask for the stack back: the Bluetooth auto-start, the
            // Home screen, external power coming back, or a service restart.
            AppLog.i("AapService: $label: keeping the wireless bring-up down until something re-arms it.")
            wifiLauncherManager.stop(WifiLauncherStopSequence.LAST)
            userExitedAA = true
            if (screenOffAfterStandDown) {
                externalPowerTurnedScreenOff = ScreenPower.turnOff(this@AapService)
                AppLog.i("AapService: $label: screen off " +
                    if (externalPowerTurnedScreenOff) "done." else "refused by the system.")
            }
        }

        // Every path below ends here, so an external-power end can never stay open.
        fun settleStandDown() {
            // An arm since this terminal owns the launcher, so a re-arm held for it is dropped.
            wiredRearmHeldForStandDown = false
            if (standDownLabel == null) return
            screenOffAfterStandDown = false
            if (endedByPower) finishExternalPowerEnd()
        }
        // A late Exit cannot revoke a lease created by a newer explicit Start.
        if (!superseded && cleanupTicket != null && state.isUserExit) parkRetainedHct(onlyCompleted = true)
        // Read before the settle, which starts the restore.
        val wifiWasOffByApp = HotspotWifiOff.isMarked(this)
        // Before any re-arm below, so that a new bring-up takes Wi-Fi back.
        if (!superseded && cleanupTicket != null && state.isUserExit) HotspotWifiOff.settle(this, "user exit", userExit = true)

        // Armed only by this collector's HandshakeComplete, so it is always the ended session's
        // deadline; left running it would end whichever connection is up when it fires.
        cancelProjectionRaiseDeadline()
        if (!superseded && cleanupTicket != null && state.isSettingsRestart) {
            // The timed state gate holds queued wakes during Save. Do not also latch the
            // deliberate phone-exit gate, which would outlive the retry window.
            (wifiLauncherManager.active as? WifiLauncherNative)?.handshakeManager?.noteSessionEnded(true)
        }
        // A bye-bye is a deliberate disconnection, not a wireless failure: the listeners reopen
        // behind it and the stage they report would otherwise read as a reconnect nobody asked for.
        if (!superseded && cleanupTicket != null && !state.isUserExit && state.isClean) {
            ConnectionStageTracker.notePhoneLeft(SystemClock.elapsedRealtime())
        }
        cancelAllBtAutoDisconnects()
        usbLauncherManager.setSwitchingToProjection(false)
        releaseWifiLock()
        // The Self tun is released when projection becomes live (#1073). Its state at
        // teardown cannot tell whether a relaunch needs one. Save now relaunches without
        // restoring a tun; offline legacy Self remains subject to its launch deadline.
        // A fresh Legacy Self launch may already own the VPN; an ordinary wireless arm
        // does not. In the latter case the old session VPN still needs to be released.
        // A superseding attempt may be the one that owns it now; its own end releases it.
        if (!superseded && (cleanupTicket != null || !selfLauncherManager.isActive)) {
            stopDummyVpn(DummyVpnPolicy.Reason.SESSION_ENDED)
        }

        // Here rather than in the teardown coroutine below, which runs ~300ms later: the pill is
        // re-rendered inside that window and would show the ended session's last step. Only stop()
        // used to take it down, so every session end that keeps the launcher left it frozen at
        // STARTING_PROJECTION, which outranks and so silently drops every later report.
        if (!superseded && cleanupTicket != null && !commManager.isConnected) ConnectionStageTracker.endAttempt()

        // Stop GpsLocationService and NightModeManager sensor tracking
        AppLog.i("AapService: Stopping GpsLocationService and NightModeManager since connection is disconnected")
        stopService(GpsLocationService.intent(this))
        nightModeManager?.stop()

        carKeysManager.onSessionEnded()

        if (!isDestroying) updateNotification()
        autoResumePlaybackJob?.cancel()
        autoResumePlaybackJob = null
        carModeEnableJob?.cancel()
        carModeEnableJob = null
        mediaMetadataDecodeJob?.cancel()
        mediaMetadataDecodeJob = null
        lastAaMediaMetadata = null
        lastAaPlaybackPositionMs = 0L
        reconnectPlayback.onDisconnected(
            lastAaPlaybackIsPlaying,
            SystemClock.elapsedRealtime(),
            deliberate = state.isClean || state.isUserExit,
        )
        lastAaPlaybackIsPlaying = null
        lastAaPlaybackPaused = false
        cachedAaAlbumArtBitmap = null
        mediaNotification.cancel()
        applyPlaceholderMediaMetadata()
        // Keep MediaSession alive across disconnect/reconnect cycles.
        // Only deactivate it — do NOT release it. A released session can no longer
        // receive media button events, which means the keymap stops working until
        // the next connection. OpenHU keeps its session alive the entire service lifetime.
        safeMediaSessionCall { it.isActive = false }
        updateMediaSessionState(false)
        applyKeyLearnState()
        if (superseded) {
            serviceScope.launch {
                try {
                    // Even a superseded observer must not let Stop destroy the network before
                    // CommManager has finished writing ByeBye and closing its transport.
                    commManager.awaitDisconnectComplete()
                    standDownIfStillOwned()
                } finally {
                    settleStandDown()
                    teardownCompletion?.complete(Unit)
                    askOwedCarPlayWireless(state)
                }
            }
            return
        }
        serviceScope.launch {
            try {
                // Waiting is necessary for ByeBye and socket shutdown, but it gives a new Start
                // time to re-arm the same launcher. Check on Main, where launcher mutations run.
                commManager.awaitDisconnectComplete()
                if (cleanupTicket == null || !wifiLauncherManager.isCleanupCurrent(cleanupTicket!!)) return@launch
                if (commManager.connectionState.value !== state) {
                    // Another socket took the state during teardown; it does not own the
                    // stand-down this session ended with (see standDownIfStillOwned).
                    standDownIfStillOwned()
                    return@launch
                }
                if (state.isSettingsRestart) {
                    // Reuse the current route only after its workers have released shared resources.
                    restartForAudioSettings(state)
                    return@launch
                }
                val rearmedAfterWiredSession = !isDestroying && !wifiLauncherManager.cancelledByUser &&
                    rearmWirelessAfterWiredSession(wasQuiescedForWiredSession, standDownPending = standDownLabel != null && standDownOwned)
                ConnectionArbiter.sessionEnded(wirelessAlreadyRearmed = rearmedAfterWiredSession, userExit = state.isUserExit || state.holdsRecovery)

                // Read before anything stops the launcher, and remembered. WifiLauncherManager.stop()
                // nulls `active`, so both decisions further down used to be taken from a launcher that
                // was already gone and could only ever answer no.
                val ranWifiDirect = wifiLauncherManager.active?.hasWifiDirect() ?: false
                var wirelessTornDown = false

                val sessionEnd = SessionEndGroupPolicy.decide(
                    activeModeIsNative = wifiLauncherManager.activeMode == WifiLauncherMode.NATIVE,
                    isUserExit = state.isUserExit,
                    rearmedAfterWiredSession = rearmedAfterWiredSession,
                )
                when (sessionEnd) {
                    SessionEndGroupPolicy.Action.STOP -> {
                        // Awaited before the stop, not after it. stop() takes the P2P group down along
                        // with the rest of the launcher, and removing the interface while the
                        // ByeByeRequest and the socket close are still in flight is the race the
                        // ordering below was written to prevent. Read off `active` afterwards, that
                        // ordering could never apply to this mode at all.
                        AppLog.i("AapService: Native AA user exit. Stopping active launcher.")
                        // The stop below nulls `active`, so the exit is noted while it is still set.
                        if (state.isUserExit) (wifiLauncherManager.active as? WifiLauncherNative)?.noteUserExit()
                        wifiLauncherManager.stop()
                        wirelessTornDown = true
                    }
                    SessionEndGroupPolicy.Action.KEEP_AND_REARM -> {
                        // Nothing here removes the network, so the profile the phone saved still names
                        // one that exists and its scan and association is all a reconnect costs. A
                        // recreate gives the group a new address on units that re-address, and the
                        // phone then spends seconds on the one it stored. Awaited all the same: the
                        // listeners are about to reopen, and a connection accepted while CommManager
                        // is still tearing down is one that gets refused.
                        val launcher = wifiLauncherManager.active as? WifiLauncherNative
                        AppLog.i("AapService: Native AA session ended; keeping the ${launcher?.strategy ?: "wireless"} network up for the phone's return.")
                        if (!wifiLauncherManager.cancelledByUser) launcher?.rearmAfterSessionEnd(
                            wakePhone = SessionEndGroupPolicy.wakesPhoneAfterSessionEnd(
                                state.isClean, endedByHand
                            ),
                        )
                        cleanupTicket = wifiLauncherManager.cleanupTicket()
                    }
                    SessionEndGroupPolicy.Action.NONE -> {}
                }

                // [FIX] User-initiated disconnect while a WiFi-Direct-hosting mode was active: tear
                // down the P2P group so the phone's OS-level connection actually drops (previously
                // only the AA session ended — the WiFi Direct network stayed up, with nothing to
                // tell Wireless Helper the session had ended). Skipped on unexpected disconnects,
                // where the network is kept up on purpose so the phone's saved profile still matches;
                // see SessionEndGroupPolicy. Must await CommManager's async teardown first so we never
                // remove the P2P interface while the ByeByeRequest/socket-close is still in flight.
                if (rearmedAfterWiredSession) {
                    // Nothing further to tear down; the re-arm owns the wireless stack from here.
                } else if (state.isUserExit && ranWifiDirect && !wirelessTornDown) {
                    AppLog.i("AapService: CommManager teardown complete. Stopping WiFi Direct group.")
                    wifiLauncherManager.sharedServices.wifiDirectManager?.stop()
                    wifiLauncherManager.restartDiscovery()
                } else if (state.isUserExit) {
                    // The same question for the routes that run on a soft AP instead of a P2P group.
                    // Closing the socket does not make the phone leave the network: it stays
                    // associated and Android Auto retries its wireless setup until it throttles
                    // itself, so the access point has to go, and for the same reason as above only
                    // once CommManager has finished. Unlike a P2P group the access point is usually
                    // the user's own, and switching one back on is best effort, so it only comes down
                    // when they have already handed the app that job.
                    //
                    // Restarted rather than left down. It has to disappear for the phone to be put off
                    // it, but leaving it off charges the whole bring-up, measured at ~20s on a unit
                    // that refuses setSoftApConfiguration(), to the next connection with the phone
                    // waiting through it. Paying it here spends the same seconds while the user is
                    // already walking away.
                    //
                    // Asked of the settings, not of the launcher: on the native route the launcher is
                    // stopped a few lines above, and this decision is the exact complement of the
                    // WiFi Direct one, so a route that answers no there has to be able to answer yes
                    // here.
                    val action = UserExitHotspotPolicy.onUserExit(
                        settings.wifiConnectionMode,
                        settings.helperConnectionStrategy,
                        settings.nativeApStrategy,
                        settings.autoEnableHotspot,
                        settings.hotspotTeardownProvenUnsafe,
                        LocalHotspotPolicy.source(Build.VERSION.SDK_INT, settings.useSystemHotspot) ==
                            LocalHotspotPolicy.Source.LOCAL_ONLY
                    )
                    if (action != HotspotExitAction.NONE) {
                        // Stop watching an access point nobody is connecting over, either way: this
                        // holds a system broadcast receiver and can still re-enable the hotspot on its
                        // own long after the user has finished with it. The native launcher does it at
                        // this sequence position for exactly this reason.
                        wifiLauncherManager.stop(WifiLauncherStopSequence.BEFORE_HOTSPOT_DISABLE)
                    }
                    when (action) {
                        HotspotExitAction.DISABLE -> {
                            AppLog.i("AapService: CommManager teardown complete. Restarting the hotspot so the phone leaves the network.")
                            val restarted = withContext(Dispatchers.IO) {
                                HotspotManager.restart(this@AapService)
                            }
                            if (UserExitHotspotPolicy.restartFailureProvesUnsafe(restarted, wifiWasOffByApp)) {
                                // The one way to learn that this radio will not host an access point
                                // again once it has been taken down. Remembered so it costs the user
                                // one hotspot rather than one per session: from here on this device's
                                // access point is left alone and the phone is told, in the branch
                                // below, what that means.
                                settings.hotspotTeardownProvenUnsafe = true
                                AppLog.w(
                                    "AapService: This device did not bring its access point back after " +
                                        "the app took it down, so it will not be taken down again. " +
                                        "Ending a session will leave the phone on the network from now " +
                                        "on - end it from the phone's own Android Auto notification if " +
                                        "that becomes a problem."
                                )
                            }
                        }
                        HotspotExitAction.WARN_LEFT_UP -> AppLog.w(
                            "AapService: Stopping the connection does not switch this device's hotspot " +
                                "off - either the app was not given charge of it, or this device has " +
                                "already shown it cannot switch one back on. So the phone stays " +
                                "associated and Android Auto will keep retrying its wireless setup; " +
                                "switch the hotspot off by hand, or end the session from the phone."
                        )
                        // The launcher stop above closed the reservation.
                        HotspotExitAction.RELEASE_LOCAL -> {}
                        HotspotExitAction.NONE -> {}
                    }
                }

                // A hotspot restart can block for seconds; its completion cannot retire a
                // launcher the user started meanwhile. Never run blocking radio work on Main.
                if (cleanupTicket == null || !wifiLauncherManager.isCleanupCurrent(cleanupTicket!!)) return@launch
                standDownIfStillOwned()
                if (commManager.connectionState.value !== state) return@launch

                // Audio closes with its transport session. The shared video decoder may already
                // belong to a reconnected projection when this service callback is delivered.
                if (commManager.isConnected) {
                    AppLog.i("AapService: a session is already connected, so its video decoder is left running")
                } else {
                    App.provide(this@AapService).videoDecoder.stop("AapService::onDisconnect")
                }
                // The network is back with whoever owns it now, so an exit waiting on this can stop
                // the service. Last, because everything above it is what it is waiting for.
            } finally {
                settleStandDown()
                // Complete this Exit's waiter, not a newer stop-service request's waiter.
                teardownCompletion?.complete(Unit)
                // Last: a start before the teardown ends can reuse a group that it removes.
                askOwedCarPlayWireless(state)
            }
        }

        // [FIX] Set cooldown flag for ALL user exits (not just USB).
        // The WirelessServer checks this flag to reject instant reconnections.
        if (cleanupTicket != null && state.isUserExit) {
            userExitedAA = true
            userExitCooldownUntil = android.os.SystemClock.elapsedRealtime() + USER_EXIT_COOLDOWN_MS
            AppLog.i("AapService: User exit cooldown active for ${USER_EXIT_COOLDOWN_MS}ms")
        }

        if (cleanupTicket != null && !state.isSettingsRestart) scheduleReconnectIfNeeded(state)
    }

    /** Resume the saved route once, then leave further attempts to the ordinary policies. */
    private suspend fun restartForAudioSettings(
        state: CommManager.ConnectionState.Disconnected,
    ) =
        withContext(Dispatchers.Main) {
            val settings = App.provide(this@AapService).settings
            // A launcher can still be active after another peer wins the connection.
            // The ended session's peer, rather than that launch flag, selects the retry route.
            val wasSelfMode = state.wasLoopbackSession
            var selfLaunch = selfLauncherManager.currentLaunch()
            val isCurrent = {
                state.acceptsSettingsRestart(commManager.connectionState.value) && !isDestroying &&
                    selfLauncherManager.currentLaunch() === selfLaunch
            }
            SettingsRestartRecovery.run(
                route = when {
                    wasSelfMode -> "Self"
                    state.restartEndpoint != null -> "Server"
                    settings.lastConnectionType == Settings.CONNECTION_TYPE_USB -> "USB"
                    settings.lastConnectionType == Settings.CONNECTION_TYPE_NEARBY -> "Nearby"
                    else -> wifiLauncherManager.activeMode.toString()
                },
                remainingMs = state.settingsRestartUntilMs - SystemClock.elapsedRealtime(),
                isCurrent = isCurrent,
                retry = {
                    when {
                        state.restartEndpoint != null -> {
                            state.startServerRedialWait(SystemClock.elapsedRealtime())
                            delay(SettingsRestartRecovery.SERVER_REDIAL_WAIT_MS)
                            // An exit, a newer connect or a USB plug-in in the wait wins.
                            if (isCurrent() && !ConnectionArbiter.refusesBackground(userRequested = false)) {
                                AppLog.i("SettingsRestart: route=${if (wasSelfMode) "Self" else "Server"} dial=run " +
                                    "waited=${SettingsRestartRecovery.SERVER_REDIAL_WAIT_MS}ms")
                                withContext(Dispatchers.IO) {
                                    val (ip, port) = state.restartEndpoint
                                    if (!isDestroying) commManager.connect(ip, port, expectedState = state)
                                }
                            }
                            // The wait is over, dialled or not: discovery may run again.
                            state.releaseSettingsWake()
                        }
                        // Before AA 17.4 the phone dials our 5288 listener. There is no
                        // outgoing endpoint to reuse: send the Self Mode launch intent again.
                        wasSelfMode -> {
                            selfLauncherManager.start(settingsRestart = state)
                            selfLaunch = selfLauncherManager.currentLaunch()
                        }
                        settings.lastConnectionType == Settings.CONNECTION_TYPE_USB ->
                            usbLauncherManager.restartForSettings(state)
                        settings.lastConnectionType == Settings.CONNECTION_TYPE_NEARBY ->
                            (wifiLauncherManager.active as? WifiLauncherHelper)?.nearbyManager
                                ?.restartForSettings(state.settingsRestartUntilMs)
                        wifiLauncherManager.activeMode == WifiLauncherMode.NATIVE -> {
                            // Decompiled AA 17.6.663454: the type 15 (ByeBye) handler records
                            // every reason except DEVICE_SWITCH as PROTOCOL_BYEBYE_REQUESTED_BY_CAR;
                            // a missing reason defaults to USER_SELECTION.
                            // The AA 17.9 log in PR #1047, comment 6069066821, shows automatic
                            // restart being suppressed after this ByeBye. Save explicitly asks
                            // us to reconnect, so release its wake hold after transport retirement.
                            // The deadline bounds recovery; it does not delay the first wake.
                            state.releaseSettingsWake()
                            (wifiLauncherManager.active as? WifiLauncherNative)
                                ?.rearmAfterSessionEnd(wakePhone = true)
                        }
                        wifiLauncherManager.active is WifiLauncherHelper ->
                            (wifiLauncherManager.active as WifiLauncherHelper).refreshAfterSettingsRestart()
                        else -> wifiLauncherManager.restartDiscovery()
                    }
                },
                awaitRetryCompletion = { usbLauncherManager.awaitSettingsAttempt(state) },
                isRetryInFlight = { usbLauncherManager.hasSettingsAttempt(state) },
                resumeAutomatic = {
                    // The retry has not published a connection. Retire only its Self Mode
                    // bookkeeping; a later disconnect must not stop an unrelated launcher.
                    if (wasSelfMode) selfLauncherManager.stopIfCurrent(selfLaunch)
                    // End Save's special permission, not the device's chance to connect.
                    // A late re-enumeration may now be ready without another attach event.
                    // Ordinary admission holds behind Settings/the X and uses the USB episode
                    // budget; an attached but wedged device cannot block wireless indefinitely.
                    if (!userExitedAA && settings.lastConnectionType == Settings.CONNECTION_TYPE_USB) {
                        usbLauncherManager.checkAlreadyConnected(force = true)
                    }
                    if (!userExitedAA && !wirelessPausedForSettings &&
                        !wifiLauncherManager.cancelledByUser && settings.showsWifi() &&
                        ConnectionArbiter.tryRearmWireless()) {
                        // Admission already consumed this rearm's wireless debt. A later
                        // disconnect must not give back the same wireless stack again.
                        wirelessQuiescedForWiredSession = false
                        if (!wifiLauncherManager.isActive) initWifiModeWithOptionalWait()
                        else when (val launcher = wifiLauncherManager.active) {
                            // WPP can already be negotiating while the AAP state is still Disconnected.
                            // Refresh credentials without cancelling that newer handshake.
                            is WifiLauncherNative -> launcher.refreshAfterWake()
                            is WifiLauncherHelper -> launcher.refreshAfterSettingsRestart()
                            else -> wifiLauncherManager.restartDiscovery()
                        }
                    }
                },
            )
        }

    /**
     * Schedules a reconnect attempt 2 seconds after an unexpected disconnect:
     * - **Server mode** ([wirelessServer] != null): always restarts the discovery loop.
     * - **Auto WiFi mode** (mode == 1): triggers a one-shot scan on unclean disconnect only.
     *
     * [CommManager.ConnectionState.Disconnected.isClean] is `true` only when the phone
     * explicitly sends a `ByeByeRequest`. All other causes (USB detach, read error, explicit
     * disconnect) produce `isClean = false`.
     */
    private fun scheduleReconnectIfNeeded(state: CommManager.ConnectionState.Disconnected) {
        if (selfLauncherManager.isActive) {
            // A launcher's own failed dial is not a session ending, and stopping the wireless
            // launcher there tore down a P2P group that was still coming up.
            val stopsWireless = SelfModeDisconnectPolicy.stopsWirelessLauncher(
                selfModeActive = true,
                launchInFlight = selfLauncherManager.isLaunchInFlight()
            )
            AppLog.i(
                "AapService: Self Mode disconnected. Not restarting" +
                    (if (stopsWireless) "" else "; the launch is still in flight, so the wireless launcher stays") + "."
            )
            if (state.hadPhysicalConnection) {
                // StateFlow can skip the live state entirely. Retire the pending launch job
                // as well as its flags before a later Self request can start another one.
                selfLauncherManager.stop(wasConnected = true)
            } else {
                // A launcher's failed dial can still have its own fallback/feedback to run.
                selfLauncherManager.isActive = false
                selfLauncherManager.clearLaunchInFlight()
            }
            if (stopsWireless) wifiLauncherManager.stop()
            return
        }
        if (state.holdsRecovery) {
            AppLog.i("AapService: not reconnecting by itself, the projection screen could not be raised.")
            return
        }

        val settings = App.provide(this).settings

        if (wifiLauncherManager.isActive) {
            // Skip reconnect for user-initiated exits — the user explicitly wants to stop.
            if (state.isUserExit) {
                AppLog.i("AapService: User exit with wirelessServer active. Not restarting discovery.")
                return
            }
            // Only where a discovery loop exists: Native stays armed across a session end now, and
            // the line would otherwise announce a restart that is a no-op there.
            if (wifiLauncherManager.active?.hasLocalDiscovery() == true) {
                AppLog.i("AapService: Disconnected. Restarting discovery loop in 2s...")
                automaticReconnect.schedule(state, 2000) {
                    wifiLauncherManager.restartDiscovery()
                }
            }
            return
        }

        val lastType = settings.lastConnectionType

        // USB auto-reconnect: try again after a delay to give dongles time to re-enumerate.
        // Skip if the user voluntarily exited AA — the dongle is likely still connected with
        // stale data, and reconnecting immediately just causes handshake failures. The next
        // USB attach event will re-trigger the flow cleanly.
        val autoConnectUsb = settings.autoConnectLastSession || settings.autoConnectSingleUsbDevice
        val lostWithPhoneAttached = lastType == Settings.CONNECTION_TYPE_USB && !autoConnectUsb &&
            !state.isUserExit && state.endedBy == CommManager.EndCause.LINK_FAILED && state.reachedSsl
        if (UsbLinkLossRecheckPolicy.shouldRecheck(
                lastWasUsb = lastType == Settings.CONNECTION_TYPE_USB,
                autoConnectSetting = autoConnectUsb,
                isUserExit = state.isUserExit,
                endedBy = state.endedBy,
                reachedSsl = state.reachedSsl,
                accessoryOnBus = lostWithPhoneAttached && UsbDeviceCompat.accessoryOnBus(this),
            )) {
            if (state.isUserExit && !(settings.effectiveAutoStartOnUsb && settings.reopenOnReconnection)) {
                AppLog.i("AapService: USB disconnect after user Exit. Skipping auto-reconnect (waiting for dongle re-enumeration).")
                userExitedAA = true
                return
            }
            if (state.isUserExit && settings.effectiveAutoStartOnUsb && settings.reopenOnReconnection) {
                AppLog.i("AapService: USB disconnect after user Exit with reopenOnReconnection enabled. Will reconnect on next USB attach.")
                return
            }
            if (autoConnectUsb) AppLog.i("AapService: USB disconnect. Scheduling reconnect check in ${USB_RECONNECT_DELAY_MS}ms...")
            else AppLog.i("AapService: USB link lost with the phone still attached. Reconnecting in ${USB_RECONNECT_DELAY_MS}ms.")
            // Connecting is not success: the USB launcher can defer this check through the
            // arbiter. Keep it across failed attempts/errors until a session forms or the user
            // supersedes recovery, even if wireless discovery schedules its own retry meanwhile.
            val owner = commManager.usbRecheckOwner(state) ?: return
            usbReconnect.schedule(state, USB_RECONNECT_DELAY_MS,
                ownsCheck = { commManager.ownsUsbRecheck(owner) }) {
                // Read when it fires: a Save still owed by this end must not meet the open settings screen.
                usbLauncherManager.checkAlreadyConnected(force = true, settingsRestart = usbLauncherManager.pendingSettingsRestart(),
                    trigger = UsbPlugInPolicy.Trigger.RECONNECT)
            }
        }

        if (!state.isClean) {
            val mode = settings.wifiConnectionMode
            if (mode == WifiLauncherMode.AUTO && lastType != Settings.CONNECTION_TYPE_USB) {
                AppLog.i("AapService: Unclean WiFi disconnect in Auto Mode. Retrying discovery in 2s...")
                automaticReconnect.schedule(state, 2000) {
                    wifiLauncherManager.startDiscovery(oneShot = true)
                }
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    /** What the connection arbiter asks of the service. See [ConnectionArbiter]. */
    private val arbiterActions = object : ConnectionArbiter.Actions {
        override fun preempt(loser: ConnectionArbiter.Claim) {
            if (loser.owner == ConnectionPriorityPolicy.Owner.USB) usbLauncherManager.preemptAttempt()
            // The loser's claim lives until SSL, so its transport may be open and handshaking.
            val state = commManager.connectionState.value
            if (state is CommManager.ConnectionState.Connecting || (commManager.isConnected && !sessionFormed())) {
                commManager.disconnect(sendByeBye = false, isUserExit = false, honorKillOnDisconnect = false)
            }
        }

        override fun standDownWireless(by: ConnectionArbiter.Claim): Boolean {
            if (!wifiLauncherManager.activeIsStarted) return false
            // Wireless CarPlay shares the Wi-Fi Direct group hosted by WifiLauncherNative.
            // Stopping the launcher removes p2p0 and immediately kills the AirPlay link, which
            // then triggers giveBack(wireless=true) in an infinite loop. Just stop AA pokes.
            if (by.what.startsWith("wireless ")) {
                (wifiLauncherManager.active as? WifiLauncherNative)?.handshakeManager?.cancelPoke()
                return false
            }
            // stop() clears the status pill, so on Main it runs before the claimer reports its stage.
            if (Looper.myLooper() == Looper.getMainLooper()) wifiLauncherManager.stop()
            else serviceScope.launch { wifiLauncherManager.stop() }
            return true
        }

        override fun giveBack(wireless: Boolean, usb: Boolean) {
            serviceScope.launch {
                delay(1500) // The same settle the wired-session re-arm gives the hardware.
                if (isDestroying) return@launch
                if (wireless) initWifiModeWithOptionalWait()
                if (usb) usbLauncherManager.checkAlreadyConnected(force = true)
            }
        }

        override fun schedule(delayMs: Long, block: () -> Unit) {
            serviceScope.launch {
                delay(delayMs)
                if (!isDestroying) block()
            }
        }
    }

    private fun registerReceivers() {
        ConnectionArbiter.actions = arbiterActions
        usbLauncherManager.register()
        stationScanMonitor.start(this)
        ContextCompat.registerReceiver(
            this, nightModeUpdateReceiver,
            IntentFilter(ACTION_REQUEST_NIGHT_MODE_UPDATE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(
            this, sensorRefreshReceiver,
            IntentFilter(ACTION_REFRESH_SENSORS).apply { addAction(ACTION_RESTART_AUDIO) },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(
            this, raiseProjectionReceiver,
            IntentFilter(ACTION_RAISE_PROJECTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        // Runtime-registered MEDIA_BUTTON receiver.
        // Unlike manifest-registered receivers, runtime receivers bypass the
        // Android 8+ implicit broadcast restriction. This is the primary mechanism
        // that makes steering wheel media buttons work on China headunits.
        ContextCompat.registerReceiver(
            this, mediaButtonReceiver,
            IntentFilter(Intent.ACTION_MEDIA_BUTTON),
            ContextCompat.RECEIVER_EXPORTED
        )
        AppLog.i("Registered runtime MEDIA_BUTTON receiver")

        // WiFi Auto-start: Dynamic registration for reliability on Android 8+
        wifiAutoStartReceiver = WifiAutoStartReceiver()
        ContextCompat.registerReceiver(
            this, wifiAutoStartReceiver,
            IntentFilter(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION),
            ContextCompat.RECEIVER_EXPORTED
        )
        AppLog.i("Registered dynamic WiFi Auto-start receiver")

        // Below Lollipop registerNetworkMonitor() returns without registering anything, so without
        // this a unit that rejoins the phone's hotspot waits out the discovery timer instead.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            ContextCompat.registerReceiver(
                this, legacyWifiJoinReceiver,
                IntentFilter(WifiManager.NETWORK_STATE_CHANGED_ACTION),
                ContextCompat.RECEIVER_EXPORTED
            )
            AppLog.i("Registered pre-Lollipop WiFi join receiver")
        }

        // Wake detection receiver: catches SCREEN_ON, SCREEN_OFF, POWER_CONNECTED,
        // and all known OEM boot/ACC intents. Enables hibernate wake detection on
        // Quick Boot head units where BOOT_COMPLETED never fires.
        val wakeFilter = IntentFilter().apply {
            // Screen events (only receivable by dynamic receivers on Android 8+)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            // Power events
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SHUTDOWN)
            // Not a wake event: the warning that WiFi station mode is going away, which is the
            // only chance to close a session riding it before the interface does. See
            // LinkLossTeardownPolicy.
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            // Standard boot (dynamic duplicate — BootCompleteReceiver handles manifest side)
            addAction(Intent.ACTION_BOOT_COMPLETED)
            addAction(Intent.ACTION_LOCKED_BOOT_COMPLETED)
            // Quick boot variants
            addAction("android.intent.action.QUICKBOOT_POWERON")
            addAction("com.htc.intent.action.QUICKBOOT_POWERON")
            // MediaTek IPO (Instant Power On)
            addAction("com.mediatek.intent.action.QUICKBOOT_POWERON")
            addAction("com.mediatek.intent.action.BOOT_IPO")
            // FYT / GLSX head units (ACC ignition wake)
            addAction("com.fyt.boot.ACCON")
            addAction("com.glsx.boot.ACCON")
            addAction("android.intent.action.ACTION_MT_COMMAND_SLEEP_OUT")
            // Microntek / MTCD / PX3 head units (ACC wake)
            addAction("com.cayboy.action.ACC_ON")
            addAction("com.carboy.action.ACC_ON")
            // XYAuto head units (ACC wake). Sent without the background flag, so only this
            // runtime receiver can hear it, and only in a process that survived the sleep.
            addAction("xy.android.acc.on")
            // Autochips / MediaTek QuickBoot units (ACC wake)
            addAction("autochips.intent.action.QB_POWERON")
            // The counterparts: the car being switched off. On FYT units Android then deep-sleeps,
            // which is exactly when a session would otherwise vanish without closing. See
            // LinkLossTeardownPolicy.
            ACC_OFF_ACTIONS.forEach { addAction(it) }
        }
        ContextCompat.registerReceiver(
            this, wakeDetectReceiver,
            wakeFilter,
            ContextCompat.RECEIVER_EXPORTED
        )
        AppLog.i("Registered wake detection receiver (${wakeFilter.countActions()} actions)")

        // Registered whether or not a device is chosen: the lists can change while the service
        // runs, and the handler does nothing for a device on neither of them.
        ContextCompat.registerReceiver(
            this, btAutoDisconnectReceiver,
            IntentFilter().apply {
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            },
            ContextCompat.RECEIVER_EXPORTED
        )
        AppLog.i("Registered Bluetooth auto-disconnect receiver")
    }

    /**
     * Watches the links chosen under "Auto-disconnect on Bluetooth", and the car's own Bluetooth
     * that decides the vehicle type ([CarLink]). Runtime-registered so it cannot outlive the
     * session, and on ACL because the selection is addresses, not profiles.
     */
    private val btAutoDisconnectReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val connected = when (intent.action) {
                android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED -> true
                android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
                else -> return
            }
            val unitSettings = App.provide(this@AapService).settings
            val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE, android.bluetooth.BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE)
            }
            val mac = device?.address

            // The car's stereo is what tells the car from a two-wheeler, and it is usually late:
            // it boots with the ignition and connects after the session is already up.
            if (CarLink.onAclEvent(this@AapService, unitSettings, mac, connected) && commManager.isConnected) {
                AppLog.i("AapService: the car's Bluetooth connected after this session began as another vehicle; starting it again as a car.")
                commManager.restartForVehicleType()
            }

            val watched = unitSettings.autoDisconnectBluetoothDeviceMacs
            if (watched.isEmpty()) return

            when (BtAutoDisconnectPolicy.onAclEvent(watched, mac, connected)) {
                BtAutoDisconnectArm.IGNORE -> {}
                BtAutoDisconnectArm.CANCEL -> {
                    if (btAutoDisconnectJobs.remove(mac)?.also { it.cancel() } != null) {
                        AppLog.i("AapService: Bluetooth auto-disconnect: $mac is back; the pending disconnect is cancelled.")
                    }
                }
                BtAutoDisconnectArm.ARM -> armBtAutoDisconnect(mac!!)
            }
        }
    }

    private fun isSessionUp(): Boolean =
        commManager.isConnected || commManager.connectionState.value is CommManager.ConnectionState.Connecting

    private fun armBtAutoDisconnect(mac: String) {
        if (!isSessionUp()) {
            // Deliberately not a stand-down of the wireless stack. Native AA's wake poke holds a
            // socket to the phone and closes it every cycle while it waits, which raises exactly
            // this event; standing down here would silence the poke while the phone is answering.
            AppLog.i("AapService: Bluetooth auto-disconnect: $mac went away, but nothing is projecting; leaving the connection stack alone.")
            return
        }
        val delayMs = BtAutoDisconnectPolicy.graceDelayMs(App.provide(this).settings.autoDisconnectBtDelaySeconds)
        btAutoDisconnectJobs.remove(mac)?.cancel()
        AppLog.i("AapService: Bluetooth auto-disconnect: $mac went away; ending the session in ${delayMs}ms unless it comes back.")
        btAutoDisconnectJobs[mac] = serviceScope.launch {
            delay(delayMs)
            btAutoDisconnectJobs.remove(mac)
            fireBtAutoDisconnect(mac)
        }
    }

    private fun fireBtAutoDisconnect(mac: String) {
        val sessionUp = isSessionUp()
        val ownCloseMs = (wifiLauncherManager.active as? WifiLauncherNative)?.handshakeManager?.msSinceOwnSocketClose(mac)
        // The device coming back cancels the job on this same thread, so a job that runs never
        // saw it return; the parameter exists so the rule is complete where it is tested.
        if (!BtAutoDisconnectPolicy.shouldEndSession(sessionUp, deviceCameBack = false, msSinceOwnSocketClose = ownCloseMs)) {
            AppLog.i("AapService: Bluetooth auto-disconnect: not ending the session for $mac (up=$sessionUp, ownCloseMs=$ownCloseMs).")
            return
        }
        AppLog.i("AapService: Bluetooth auto-disconnect: $mac stayed away; ending the session the way the Exit button does.")
        pendingStandDown = wifiLauncherManager.cleanupTicket()
        pendingStandDownLabel = "Bluetooth auto-disconnect"
        commManager.disconnect(sendByeBye = true, isUserExit = true)
    }

    private fun armExternalPowerDisconnect() {
        val settings = App.provide(this).settings
        val sessionUp = isSessionUp()
        when (ExternalPowerDisconnectPolicy.onPowerEvent(settings.externalPowerDisconnect, connected = false, sessionUp,
            settings.externalPowerScreenOff)) {
            ExternalPowerArm.IGNORE, ExternalPowerArm.CANCEL -> {}
            ExternalPowerArm.NOTHING_PROJECTING -> {
                // Not a stand-down, for the reason armBtAutoDisconnect gives.
                AppLog.i("AapService: external-power disconnect: power lost, but nothing is projecting; leaving the connection stack alone.")
            }
            ExternalPowerArm.ARM -> {
                val delayMs = ExternalPowerDisconnectPolicy.delayMs(settings.externalPowerDisconnectDelaySeconds)
                AppLog.i("AapService: external-power disconnect: power lost; ending the session in ${delayMs}ms unless it comes back.")
                startExternalPowerTimer(delayMs, screenOnly = false)
            }
            ExternalPowerArm.ARM_SCREEN_ONLY -> {
                val delayMs = ExternalPowerDisconnectPolicy.delayMs(settings.externalPowerDisconnectDelaySeconds)
                AppLog.i("AapService: external-power disconnect: power lost with nothing projecting; turning the screen off in ${delayMs}ms unless it comes back.")
                startExternalPowerTimer(delayMs, screenOnly = true)
            }
        }
    }

    private fun startExternalPowerTimer(delayMs: Long, screenOnly: Boolean) {
        externalPowerJob?.cancel()
        externalPowerJob = serviceScope.launch {
            // A delay counts uptime, which stops while the SoC sleeps on battery: hold the CPU
            // for the wait, and step against elapsedRealtime so a missed sleep fires on waking.
            val hold = holdCpuFor(delayMs + EXTERNAL_POWER_HOLD_MARGIN_MS)
            try {
                val deadline = SystemClock.elapsedRealtime() + delayMs
                while (App.provide(this@AapService).settings.externalPowerDisconnect) {
                    val left = deadline - SystemClock.elapsedRealtime()
                    if (left <= 0) break
                    delay(minOf(left, EXTERNAL_POWER_STEP_MS))
                }
                externalPowerJob = null
                if (screenOnly) fireExternalPowerScreenOnly() else fireExternalPowerDisconnect()
            } finally {
                if (hold?.isHeld == true) hold.release()
            }
        }
    }

    /** A session up, or a Native AA handshake in flight or settling, which a dark screen would strand. */
    private fun isSessionUpOrForming(): Boolean {
        val handshake = (wifiLauncherManager.active as? WifiLauncherNative)?.handshakeManager
        return isSessionUp() || handshake?.isHandshakeInFlight() == true || handshake?.isHandoffSettling() == true
    }

    private fun fireExternalPowerScreenOnly() {
        val settings = App.provide(this).settings
        val grantHeld = ScreenPower.hasLockGrant(this)
        val outcome = ExternalPowerDisconnectPolicy.screenOnlyOutcome(
            settings.externalPowerDisconnect, settings.externalPowerScreenOff, grantHeld,
            isSessionUpOrForming(), chargerBack = isExternalPowerPresent()
        )
        when (outcome) {
            ScreenOnlyOutcome.SKIP_POWER_BACK, ScreenOnlyOutcome.SKIP_DISABLED -> {}
            ScreenOnlyOutcome.SKIP_SESSION ->
                AppLog.i("AapService: external-power disconnect: a session is up or forming; leaving the screen on.")
            ScreenOnlyOutcome.NO_GRANT ->
                AppLog.w("AapService: external-power disconnect: screen not turned off, no device admin grant")
            ScreenOnlyOutcome.SCREEN_OFF -> {
                AppLog.i("AapService: external-power disconnect: power stayed away with nothing projecting; turning the screen off.")
                externalPowerTurnedScreenOff = ScreenPower.turnOff(this)
                AppLog.i("AapService: external-power disconnect: screen off " +
                    if (externalPowerTurnedScreenOff) "done." else "refused by the system.")
            }
        }
    }

    private fun fireExternalPowerDisconnect() {
        val settings = App.provide(this).settings
        val sessionUp = isSessionUp()
        val enabled = settings.externalPowerDisconnect
        // A missed POWER_CONNECTED would leave the timer running; the plug state is the backstop.
        val chargerBack = isExternalPowerPresent()
        if (!ExternalPowerDisconnectPolicy.shouldEndSession(enabled, sessionUp, chargerBack)) {
            AppLog.i("AapService: external-power disconnect: not ending the session (enabled=$enabled, up=$sessionUp, powerBack=$chargerBack).")
            // The session is gone inside the wait: the screen still follows the charger.
            if (enabled && !sessionUp && !chargerBack) fireExternalPowerScreenOnly()
            return
        }
        val grantHeld = ScreenPower.hasLockGrant(this)
        val plan = ExternalPowerDisconnectPolicy.planAfterEnd(settings.externalPowerScreenOff, grantHeld)
        if (settings.externalPowerScreenOff && ExternalPowerStep.SCREEN_OFF !in plan) {
            AppLog.w("AapService: external-power disconnect: screen not turned off, no device admin grant")
        }
        externalPowerEndedWireless = commManager.isWirelessSession
        screenOffAfterStandDown = ExternalPowerStep.SCREEN_OFF in plan
        pendingStandDown = wifiLauncherManager.cleanupTicket()
        pendingStandDownLabel = EXTERNAL_POWER_STAND_DOWN
        externalPowerReturnOwed = true
        val generation = synchronized(externalPowerLock) {
            externalPowerEnding = true
            externalPowerBackWhileEnding = false
            externalPowerEndReached = false
            ++externalPowerEndGeneration
        }
        AppLog.i("AapService: external-power disconnect: power stayed away; ending the session the way the Exit button does.")
        commManager.disconnect(sendByeBye = true, isUserExit = true)
        // A conflated state flow can skip this end's onDisconnected; without a bound the flags outlive it.
        serviceScope.launch {
            delay(ExternalPowerDisconnectPolicy.END_REACH_BOUND_MS)
            dropExternalPowerEndIfUnreached(generation)
        }
    }

    private fun dropExternalPowerEndIfUnreached(generation: Int) {
        val dropped = synchronized(externalPowerLock) {
            ExternalPowerDisconnectPolicy.dropsUnreachedEnd(
                externalPowerEnding, externalPowerEndReached, generation == externalPowerEndGeneration
            ).also { if (it && pendingStandDownLabel == EXTERNAL_POWER_STAND_DOWN) {
                pendingStandDownLabel = null
                pendingStandDown = null
            } }
        }
        if (!dropped) return
        AppLog.w("AapService: external-power disconnect: the session end never reached the stand-down in " +
            "${ExternalPowerDisconnectPolicy.END_REACH_BOUND_MS}ms; dropping it.")
        screenOffAfterStandDown = false
        externalPowerReturnOwed = false
        finishExternalPowerEnd()
    }

    /** A partial wake lock with a timeout, or null when the system refuses one. */
    private fun holdCpuFor(ms: Long): PowerManager.WakeLock? = try {
        (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OpenHeadunit::ExternalPowerDisconnect")
            .apply { setReferenceCounted(false); acquire(ms) }
    } catch (e: Exception) {
        AppLog.w("AapService: external-power disconnect: could not hold the CPU awake for the timer: ${e.message}")
        null
    }

    private fun onExternalPowerBack() {
        val enabled = App.provide(this).settings.externalPowerDisconnect
        if (ExternalPowerDisconnectPolicy.onPowerEvent(enabled, connected = true, sessionUp = isSessionUp(),
                screenRow = false) ==
            ExternalPowerArm.CANCEL && externalPowerJob?.also { it.cancel() } != null) {
            externalPowerJob = null
            AppLog.i("AapService: external-power disconnect: power is back; the pending disconnect is cancelled.")
        }
        val waits = synchronized(externalPowerLock) {
            ExternalPowerDisconnectPolicy.returnWaitsForEnd(externalPowerReturnOwed, externalPowerEnding)
                .also { if (it) externalPowerBackWhileEnding = true }
        }
        if (waits) {
            AppLog.i("AapService: external-power disconnect: power is back while the session is still ending; the return runs once it has ended.")
            return
        }
        val plan = ExternalPowerDisconnectPolicy.planOnReturn(externalPowerReturnOwed, externalPowerTurnedScreenOff)
        externalPowerReturnOwed = false
        externalPowerTurnedScreenOff = false
        for (step in plan) when (step) {
            ExternalPowerStep.SCREEN_ON -> turnScreenOn("external power back")
            ExternalPowerStep.REARM -> {
                userExitedAA = false
                userExitCooldownUntil = 0L
                if (externalPowerEndedWireless) {
                    AppLog.i("AapService: external-power disconnect: power is back; re-arming the wireless bring-up.")
                    startWirelessForSettings()
                } else {
                    AppLog.i("AapService: external-power disconnect: power is back; checking USB again.")
                    usbLauncherManager.checkOnRequest(userRequested = true)
                    if (wiredRearmOwedToPowerBack) launchWiredSessionRearm()
                }
                wiredRearmOwedToPowerBack = false
            }
            else -> {}
        }
    }

    /** True when the sticky battery broadcast says a charger is plugged in; false when unreadable. */
    private fun isExternalPowerPresent(): Boolean = try {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    } catch (e: Exception) {
        AppLog.w("AapService: external-power disconnect: could not read the plug state: ${e.message}")
        false
    }

    /** Ends the external-power stand-down, and runs a power return that arrived while it ran. */
    private fun finishExternalPowerEnd() {
        val back = synchronized(externalPowerLock) {
            externalPowerEnding = false
            externalPowerBackWhileEnding.also { externalPowerBackWhileEnding = false }
        }
        if (back) serviceScope.launch(Dispatchers.Main) { onExternalPowerBack() }
    }

    /** Lights the panel by a wake lock and raises a screen where the panel or a keyguard needs one. */
    internal fun turnScreenOn(source: String) {
        // Read the panel before the wake lock lights it, or every request reads lit and raises nothing.
        val keyguard = ScreenPower.isKeyguardLocked(this)
        val raise = ScreenOnRaisePolicy.decide(
            Build.VERSION.SDK_INT, ScreenPower.isInteractive(this), keyguard, commManager.isConnected
        )
        ScreenPower.wakeBriefly(this)
        val intent = when (raise) {
            ScreenOnRaise.NONE -> {
                AppLog.i("AapService: turning the screen on ($source) by wake lock")
                return
            }
            ScreenOnRaise.HOME -> Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_TURN_SCREEN_ON, true)
            }
            ScreenOnRaise.PROJECTION -> AapProjectionActivity.intent(this).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                putExtra(AapProjectionActivity.EXTRA_TURN_SCREEN_ON, true)
            }
        }
        if (!ProjectionRaiseGate.allows(
                ProjectionCoverPolicy.Trigger.TURN_SCREEN_ON, opensProjection = raise == ScreenOnRaise.PROJECTION)
        ) return
        val strategy = ActivityLaunchPolicy.chooseLaunchStrategy(
            Build.VERSION.SDK_INT, AppPermissions.isOverlayGranted(this), App.hasStartedActivity
        )
        val screen = if (raise == ScreenOnRaise.PROJECTION) "the projection" else "the home screen"
        AppLog.i("AapService: turning the screen on ($source) by wake lock and $screen by $strategy (keyguard=$keyguard)")
        when (strategy) {
            ActivityLaunchPolicy.LaunchStrategy.DIRECT ->
                try { startActivity(intent) } catch (e: Exception) { AppLog.e("AapService: screen-on launch failed: ${e.message}") }
            ActivityLaunchPolicy.LaunchStrategy.OVERLAY ->
                if (!launchViaOverlayTrampoline(intent)) {
                    try { startActivity(intent) } catch (e: Exception) { AppLog.e("AapService: screen-on launch failed: ${e.message}") }
                }
            ActivityLaunchPolicy.LaunchStrategy.NOTIFICATION -> launchProjectionViaNotification(intent)
        }
    }

    private fun cancelAllBtAutoDisconnects() {
        btAutoDisconnectJobs.values.forEach { it.cancel() }
        btAutoDisconnectJobs.clear()
    }

    /**
     * A network arrived, from whichever of the two event sources this API level has. Kicks the
     * discovery sweep rather than letting it wait out its 10s-5min timer, which is the difference
     * between a phone found as the drive starts and one found a minute into it.
     */
    /** The named CarPlay link starts once at boot; a WiFi that comes up later starts it again. WiFi Direct is untouched. */
    private fun restartCarPlayNamedLinkOnJoin(isConnected: Boolean) {
        val manager = carPlayWirelessManagerIfMade ?: return
        val settings = App.provide(this).settings
        val wanted = !isDestroying && carPlayWirelessWanted()
        if (!CarPlayWirelessLinkPolicy.restartsOnWifiJoin(
                settings.carPlayWirelessLink, isConnected, manager.isListening, manager.stoppedByUser, wanted,
            )
        ) return
        AppLog.i("AapService: WiFi joined; starting the named-network CarPlay link")
        serviceScope.launch(Dispatchers.IO) { manager.start() }
    }

    private fun onWifiJoinDetected(source: String, isConnected: Boolean) {
        // First, before the debounce below: a rejoin inside an unrelated event's window must not be dropped.
        if (isConnected) {
            StationStandDown.onStationJoined(this, wifiLockHeldForMs())
        } else {
            StationStandDown.onStationLeft(this)
        }
        // Whatever else this network is, it ends the wait a WiFi teardown started. The
        // forceStartDiscoveryScan() below is what actually revives the loop.
        if (isConnected && discoveryDormantAfterWifiLoss) {
            discoveryDormantAfterWifiLoss = false
            AppLog.i("NetworkMonitor: network is back after a link-loss teardown; discovery resumes")
        }
        restartCarPlayNamedLinkOnJoin(isConnected)
        // A new default/internet network does not replace the active projection socket.
        // Leave discovery dormant while a connection is owned, including its handshake.
        // isBusy also covers a restart that waits to dial its server; a sweep would wedge that server.
        if (isDestroying || commManager.isBusy) return
        val now = SystemClock.elapsedRealtime()
        if (!WifiJoinKickPolicy.shouldKick(isConnected, now, lastNetworkAvailableKickMs, NETWORK_AVAILABLE_DEBOUNCE_MS)) {
            AppLog.d("NetworkMonitor: $source event ignored (connected=$isConnected, inside debounce)")
            return
        }
        lastNetworkAvailableKickMs = now
        // [BUG_FIX] force start scan, now that we are connected — but do not stop the scan already
        // running to do it. stop() is cooperative, so the pair started a second sweep beside the
        // first, and two sweeps probing the head unit server's port at once is how it ends up bound
        // to a connection nobody owns. startScan() is a no-op while a healthy scan is in flight.
        serviceScope.launch {
            delay(500)
            // The projection may have connected during the debounce delay.
            if (isDestroying || commManager.isBusy) return@launch

            when (wifiLauncherManager.forceStartDiscoveryScan()) {
                false -> {
                    // Folded into a sweep that was already running — which was started for
                    // the network we have just left. Do not cancel it; just do not make the
                    // next one wait ten seconds either.
                    rescanWithoutWaiting = true
                    AppLog.i("NetworkMonitor: a scan was already in flight; the next one will not wait")
                }
                // No discovery loop on this route at all, so there is nothing to hurry.
                null -> AppLog.d("NetworkMonitor: no discovery loop to kick")
                true -> {}
            }
        }
    }

    private fun registerNetworkMonitor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                AppLog.i("NetworkMonitor: Network available: $network")
                onWifiJoinDetected("NetworkCallback", isConnected = true)
            }
            override fun onLost(network: Network) {
                AppLog.w("NetworkMonitor: Network lost: $network")
                StationStandDown.onStationLeft(this@AapService)
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                AppLog.d("NetworkMonitor: Capabilities changed: $network → $caps")
            }
        }
        networkCallback = callback
        val request = NetworkRequest.Builder().build()
        cm.registerNetworkCallback(request, callback)
        AppLog.i("NetworkMonitor: Registered network change listener")
    }

    private fun unregisterNetworkMonitor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        networkCallback?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                try { cm.unregisterNetworkCallback(it) } catch (e: Exception) { }
            }
            networkCallback = null
        }
    }

    /** When the current USB deferral started, so the budget is measured across its retries. */
    private var usbDeferralStartedMs = 0L
    private var usbDeferralJob: Job? = null
    // Whether a hold is actually running. The recheck coroutine has to null usbDeferralJob before it
    // re-enters, or the re-entrant guard below would never let go, so the job cannot answer this.
    private var usbDeferralHolding = false

    /**
     * Hold the wireless bring-up while a USB projection attempt is in flight, so a plugged-in
     * dongle does not get a WiFi Direct group, a 5288 server and a Bluetooth poke raised around it
     * and torn straight back down. Re-checks on a timer rather than refusing outright: nothing else
     * would re-arm wireless if the USB attempt comes to nothing.
     */
    private fun deferWirelessForUsbHandoff(): Boolean {
        if (isDestroying) return false
        // A plug-in that has failed for its whole budget no longer holds wireless off.
        if (ConnectionArbiter.usbEpisodeSpent()) return false

        val accessoryOnBus = UsbDeviceCompat.accessoryOnBus(this)

        if (usbDeferralStartedMs == 0L) usbDeferralStartedMs = SystemClock.elapsedRealtime()
        val waitedMs = SystemClock.elapsedRealtime() - usbDeferralStartedMs

        if (!WirelessBringUpDeferralPolicy.shouldDefer(
                accessoryDeviceOnBus = accessoryOnBus,
                switchInFlight = usbLauncherManager.isSwitchingToProjection(),
                msSinceFirstDeferral = waitedMs,
            )
        ) {
            if (waitedMs > 0 && usbDeferralHolding) {
                // The budget running out is not the USB attempt settling, and a hold that reached it
                // used to be indistinguishable from one that did not.
                if (waitedMs >= WirelessBringUpDeferralPolicy.DEFER_BUDGET_MS) {
                    AppLog.i("AapService: the USB attempt did not settle within ${waitedMs}ms — arming wireless anyway")
                } else {
                    AppLog.i("AapService: USB handoff settled after ${waitedMs}ms — arming wireless now")
                }
            }
            usbDeferralHolding = false
            usbDeferralStartedMs = 0L
            usbDeferralJob?.cancel()
            usbDeferralJob = null
            return false
        }

        if (usbDeferralJob?.isActive == true) return true

        AppLog.i("AapService: a USB projection attempt is in flight — holding the wireless bring-up " +
            "for up to ${WirelessBringUpDeferralPolicy.DEFER_BUDGET_MS}ms")
        usbDeferralHolding = true
        usbDeferralJob = serviceScope.launch {
            delay(USB_DEFERRAL_RECHECK_MS)
            usbDeferralJob = null
            // Only a formed session ends the wait: an open transport still handshaking used to
            // restart the budget on every retry, holding wireless off for as long as USB failed.
            if (sessionFormed()) usbDeferralStartedMs = 0L
            else initWifiModeWithOptionalWait()
        }
        return true
    }

    /**
     * Decides whether to call [initWifiMode] immediately or wait for WiFi connectivity.
     *
     * When "Wait for WiFi before WiFi Direct" is enabled AND WiFi connection mode is 2
     * (Wireless Helper), registers a [ConnectivityManager.NetworkCallback] filtered to
     * TRANSPORT_WIFI. [initWifiMode] fires as soon as WiFi connects, or after the
     * configured timeout — whichever comes first.
     *
     * When the setting is disabled, or the mode is not 2, [initWifiMode] runs immediately.
     */
    private fun sessionFormed(): Boolean = commManager.connectionState.value.let {
        it is CommManager.ConnectionState.HandshakeComplete || it is CommManager.ConnectionState.TransportStarted
    }

    private fun initWifiModeWithOptionalWait() {
        if (deferWirelessForUsbHandoff()) return

        val settings = App.provide(this).settings

        if (settings.wifiConnectionMode != WifiLauncherMode.HELPER || settings.helperConnectionStrategy != HelperStrategy.WIFI_DIRECT || !settings.waitForWifiBeforeWifiDirect) {
            wifiLauncherManager.setActiveFromSettings()
            return
        }

        wifiModeInitialized = false

        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val isWifiConnected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val activeNetwork = cm.activeNetwork
            val caps = if (activeNetwork != null) cm.getNetworkCapabilities(activeNetwork) else null
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        } else {
            @Suppress("DEPRECATION")
            val info = cm.activeNetworkInfo
            info != null && info.isConnected && info.type == ConnectivityManager.TYPE_WIFI
        }

        if (isWifiConnected || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            if (isWifiConnected) AppLog.i("WifiWait: WiFi already connected, initializing immediately")
            else AppLog.i("WifiWait: Legacy device (API < 21), skipping wait.")

            wifiModeInitialized = true
            wifiLauncherManager.setActiveFromSettings()
            return
        }

        val timeoutSec = settings.waitForWifiTimeout.toLong()
        AppLog.i("WifiWait: Waiting up to ${timeoutSec}s for WiFi before initializing WiFi Direct...")

        val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    AppLog.i("WifiWait: WiFi connected (network=$network)")
                    serviceScope.launch {
                        completeWifiWait("WiFi connected")
                    }
                }
            }
        } else null

        wifiReadyCallback = callback

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && callback != null) {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            cm.registerNetworkCallback(request, callback)
        }

        wifiReadyTimeoutJob = serviceScope.launch {
            delay(timeoutSec * 1000)
            completeWifiWait("timeout (${timeoutSec}s)")
        }
    }

    private fun completeWifiWait(reason: String) {
        if (wifiModeInitialized || isDestroying) return
        wifiModeInitialized = true

        AppLog.i("WifiWait: Completing (reason=$reason)")

        wifiReadyTimeoutJob?.cancel()
        wifiReadyTimeoutJob = null

        wifiReadyCallback?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {}
            }
            wifiReadyCallback = null
        }

        wifiLauncherManager.setActiveFromSettings()
    }

    /**
     * Whether this session's wireless teardown is ours to undo. Set by
     * [quiesceWirelessForWiredSession], cleared by [rearmWirelessAfterWiredSession], and read by
     * `WifiLauncherManager.setActive`, which refuses to arm the wireless stack while it is true and
     * a wired session is live.
     */
    @Volatile var wirelessQuiescedForWiredSession = false
        private set

    /**
     * Shut the wireless stack down for the duration of a USB session. See
     * [UsbSessionQuiescePolicy] for why any of it is running in the first place.
     */
    private fun quiesceWirelessForWiredSession() {
        if (wirelessQuiescedForWiredSession) return
        if (!UsbSessionQuiescePolicy.shouldQuiesce(commManager.isWirelessSession)) return

        val settings = App.provide(this).settings
        val mode = settings.wifiConnectionMode
        val strategy = settings.helperConnectionStrategy

        AppLog.i(
            "AapService: USB session established while wireless mode $mode/$strategy was armed — " +
                "stopping the wireless stack for the duration of it"
        )
        wirelessQuiescedForWiredSession = true

        wifiLauncherManager.stop()
    }

    /**
     * Put back whatever [quiesceWirelessForWiredSession] took down. Runs on any end to the wired
     * session, user exit included: unplugging has to return the unit to its configured mode.
     */
    private fun rearmWirelessAfterWiredSession(quiesced: Boolean, standDownPending: Boolean = false): Boolean {
        val mode = App.provide(this).settings.wifiConnectionMode
        if (!UsbSessionQuiescePolicy.shouldRearmWireless(quiesced, mode != WifiLauncherMode.MANUAL)) return false

        // The stand-down stops the launcher after this returns; it decides when the re-arm runs.
        if (standDownPending) {
            wiredRearmHeldForStandDown = true
            AppLog.i("AapService: wired session ended by an auto-disconnect; the stand-down decides the re-arm of wireless mode $mode")
            return true
        }
        launchWiredSessionRearm()
        return true
    }

    private fun launchWiredSessionRearm() {
        AppLog.i("AapService: wired session ended — re-arming wireless mode ${App.provide(this).settings.wifiConnectionMode}")
        serviceScope.launch {
            delay(1500) // Same settle the Native AA reconnect path allows the P2P hardware.
            // Through the USB deferral: after a failed handshake the retry is 1.5 s away too.
            initWifiModeWithOptionalWait()
        }
    }

    /**
     * Whether the settings screen has the wireless stack down. Read by `WifiLauncherManager.setActive`,
     * which refuses to arm while it is true, so the ACTION_START_WIRELESS a Save fires cannot walk
     * the stack back up under the user.
     */
    @Volatile var wirelessPausedForSettings = false
        private set

    /** Whether the status pill's X is holding the stack down, so no pill is raised over nothing. */
    fun wirelessCancelledByUser(): Boolean = wifiLauncherManager.cancelledByUser

    /** Whether the status pill's X is holding automatic USB connections off. */
    fun usbCancelledByUser(): Boolean = usbLauncherManager.cancelledByUser

    /** A USB connection asked for by hand; the re-enumeration it causes must not meet the X. */
    fun liftUsbCancel(reason: String) = usbLauncherManager.liftUserCancel(reason)

    /** True while the setup QR dialog needs the running launcher to read a network off. */
    @Volatile private var settingsQrHold = false

    /** A wireless Save or a Bluetooth auto-start arrived while the screen had the stack down; the close re-arms it. */
    @Volatile private var wirelessRearmPendingForSettings = false

    private var settingsRearmJob: Job? = null

    private var sleepReplayJob: Job? = null

    /** Re-arms a bring-up that [WirelessSleepHold] refused while the unit was asleep. */
    private fun replaySleepHold(trigger: String) {
        val held = WirelessSleepHold.take() ?: return
        val startsAtTake = WirelessSleepHold.startsAtTake // A later take moves the global baseline.
        if (sleepReplayForce(held) == null) {
            AppLog.i("WakeDetect: a session is up, so the wireless bring-up held while the unit was asleep is dropped (trigger=$trigger)")
            return
        }
        if (wirelessPausedForSettings) {
            AppLog.i("WakeDetect: the wireless bring-up held while the unit was asleep waits for the settings screen to close")
            wirelessRearmPendingForSettings = true
            return
        }
        AppLog.i("WakeDetect: re-arming the wireless bring-up held while the unit was asleep (force=$held, trigger=$trigger)")
        sleepReplayJob?.cancel()
        sleepReplayJob = serviceScope.launch {
            delay(1500) // Same settle the settings re-arm allows the P2P hardware.
            while (WirelessSleepHold.waitsForAttempt(held, commManager.isConnected, sleepReplayConnecting())) {
                AppLog.i("WakeDetect: a connection attempt is in flight, so the held forced wireless bring-up waits for it to end")
                commManager.connectionState.first { it !is CommManager.ConnectionState.Connecting }
            }
            val heldForce = sleepReplayForce(held) ?: run {
                AppLog.i("WakeDetect: a session came up during the settle, so the held wireless bring-up is dropped")
                return@launch
            }
            // A bring-up that started after the take already rebuilt, so the replay does not force a second.
            val force = WirelessSleepHold.replayKeepsForce(
                heldForce, startsAtTake, WirelessSleepHold.starts
            )
            if (heldForce && !force) {
                AppLog.i("WakeDetect: a wireless bring-up started after the hold was taken, so the held one replays unforced")
            }
            val launcher = wifiLauncherManager.active as? WifiLauncherNative
            WirelessSleepHold.replayVeto(
                force,
                networkComingUp = launcher?.networkComingUp(),
                attemptInFlight = launcher?.handshakeManager?.isAttemptInFlight(),
            )?.let { reason ->
                AppLog.i("WakeDetect: the held wireless bring-up is dropped, because $reason")
                return@launch
            }
            // Refused while the screen pauses the stack, and stopped by its return when a prompt covers it.
            if (settingsStillOweRearm()) wirelessRearmPendingForSettings = true
            wifiLauncherManager.setActiveFromSettings(force = force)
        }
    }

    private fun sleepReplayForce(held: Boolean): Boolean? = WirelessSleepHold.replayForce(
        held,
        connected = commManager.isConnected,
        connecting = sleepReplayConnecting(),
    )

    private fun sleepReplayConnecting(): Boolean =
        commManager.connectionState.value is CommManager.ConnectionState.Connecting

    /** The settings screen opened or closed, or its QR dialog took or released its hold. */
    fun onSettingsScreenChanged(inForeground: Boolean? = null, qrHold: Boolean? = null) {
        if (qrHold != null) settingsQrHold = qrHold
        // Showing the setup QR is an explicit wireless action: the close after its dismiss must
        // still re-arm, or the phone that scanned it finds nothing listening.
        if (qrHold == true) wirelessRearmPendingForSettings = true
        val foreground = inForeground ?: SettingsActivity.isForeground

        val pause = SettingsScreenPausePolicy.pauses(
            settingsForeground = foreground,
            sessionLive = settingsSessionLive(),
            qrHold = settingsQrHold,
        )
        if (pause == wirelessPausedForSettings) return

        if (pause) {
            wirelessPausedForSettings = true
            releaseParkedHct()
            // A recreate or a permission prompt can have scheduled one; it must not fire now.
            settingsRearmJob?.cancel()
            AppLog.i(
                "AapService: the settings screen is open, so the wireless stack stops until it " +
                    "closes. A wake poke that works would raise the projection over it."
            )
            wifiLauncherManager.stop()
            return
        }

        wirelessPausedForSettings = false
        val mode = App.provide(this).settings.wifiConnectionMode
        if (mode == WifiLauncherMode.MANUAL) return

        if (!SettingsScreenPausePolicy.rearmsOnRelease(settingsQrHold, wirelessRearmPendingForSettings)) {
            AppLog.i(
                "AapService: the settings screen closed with nothing wireless changed, so the " +
                    "wireless stack stays down. The WiFi button re-arms it."
            )
            return
        }

        val why = if (settingsQrHold) "the setup QR needs the running launcher"
            else "the settings screen closed with a wireless request held behind it"
        AppLog.i("AapService: $why, re-arming wireless mode $mode")
        settingsRearmJob = serviceScope.launch {
            delay(1500) // Same settle the Native AA reconnect path allows the P2P hardware.
            // Reopened inside the settle: leave the Save pending so the real close still applies it.
            if (wirelessPausedForSettings) return@launch
            wirelessRearmPendingForSettings = settingsStillOweRearm()
            wifiLauncherManager.setActiveFromSettings(force = true)
        }
    }

    /**
     * Connecting counts as live: a phone already on its way in is not torn down for the settings
     * screen, and the raise suppression is what keeps it off the screen when it lands.
     */
    private fun settingsSessionLive(): Boolean = commManager.isConnected ||
        commManager.connectionState.value is CommManager.ConnectionState.Connecting

    /** Whether a stack started now can still be stopped by the screen coming back. */
    private fun settingsStillOweRearm(): Boolean = SettingsScreenPausePolicy.keepsRequest(
        settingsQrHold, SettingsActivity.isVisible, settingsSessionLive())

    /** A USB auto-connect arrived while the settings screen was on show; its close asks again. */
    @Volatile private var usbCheckPendingForSettings = false

    /** What the held check was. A held plug-in replays as one, so Connect when plugged in still applies. */
    @Volatile private var usbCheckTriggerForSettings = UsbPlugInPolicy.Trigger.APP_START

    /** When the last session ended without the user ending it; 0 before any. */
    @Volatile private var lastUncleanSessionEndAt = 0L

    /** How long ago that was, or null before any, for [UsbPlugInPolicy.GLITCH_WINDOW_MS]. */
    fun uncleanSessionEndAgoMs(): Long? =
        lastUncleanSessionEndAt.takeIf { it > 0L }?.let { SystemClock.elapsedRealtime() - it }

    /** A Bluetooth arrival did not raise the home screen over settings; its close raises it. */
    @Volatile private var bluetoothLaunchPendingForSettings = false

    private var settingsReplayJob: Job? = null

    fun holdUsbCheckForSettings(trigger: UsbPlugInPolicy.Trigger) {
        // Two held checks merge; the result stays a plug-in only if both were.
        if (!usbCheckPendingForSettings || usbCheckTriggerForSettings == UsbPlugInPolicy.Trigger.PLUG_IN) {
            usbCheckTriggerForSettings = trigger
        }
        usbCheckPendingForSettings = true
    }

    /**
     * The settings screen came on show or left it. Unlike [onSettingsScreenChanged] this survives
     * a translucent activity over it, which is how every USB attach arrives.
     */
    fun onSettingsScreenVisibility(visible: Boolean) {
        if (visible) {
            settingsReplayJob?.cancel()
            return
        }
        if (!AutoConnectHoldPolicy.replaysOnRelease(
                usbHeld = usbCheckPendingForSettings,
                bluetoothLaunchHeld = bluetoothLaunchPendingForSettings,
            )) return

        settingsReplayJob?.cancel()
        settingsReplayJob = serviceScope.launch {
            delay(1500) // The same settle the wireless re-arm gives the screen.
            // Reopened inside the settle: keep both held for the real close.
            if (SettingsActivity.isVisible) return@launch
            if (bluetoothLaunchPendingForSettings) {
                bluetoothLaunchPendingForSettings = false
                AppLog.i("AapService: the settings screen closed with a Bluetooth arrival held " +
                    "behind it, raising the home screen now.")
                launchMainActivityForBluetooth()
            }
            if (usbCheckPendingForSettings) {
                usbCheckPendingForSettings = false
                val trigger = usbCheckTriggerForSettings
                AppLog.i("AapService: the settings screen closed with a USB auto-connect held " +
                    "behind it, checking USB now (trigger=$trigger).")
                usbLauncherManager.checkAlreadyConnected(force = true, trigger = trigger)
            }
        }
    }

    private fun launchMainActivityForBluetooth() {
        if (!ProjectionRaiseGate.allows(ProjectionCoverPolicy.Trigger.BLUETOOTH, opensProjection = false)) return
        try {
            startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(MainActivity.EXTRA_LAUNCH_SOURCE, MainActivity.LAUNCH_SOURCE_BLUETOOTH)
            })
        } catch (e: Exception) {
            AppLog.w("AapService: could not raise the home screen for a held Bluetooth arrival: ${e.message}")
        }
    }

    private var wifiLockAcquiredAtMs = 0L

    private fun wifiLockHeldForMs(): Long? =
        wifiLockAcquiredAtMs.takeIf { it != 0L }?.let { SystemClock.elapsedRealtime() - it }

    private fun acquireWifiLock() {
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (wifiLock == null) {
            wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "HeadunitRevived:Connection")
        }
        if (wifiLock?.isHeld == false) {
            wifiLock?.acquire()
            wifiLockAcquiredAtMs = SystemClock.elapsedRealtime()
            AppLog.i("WifiLock acquired (HIGH_PERF)")
        }
        // LOW_LATENCY disables radio power-save batching while projection is visible. Retain
        // HIGH_PERF as well: Android uses it when the screen is off or the app is backgrounded.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                if (lowLatencyWifiLock == null) {
                    lowLatencyWifiLock = wifiManager.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "OpenHeadunit:LowLatency"
                    ).apply { setReferenceCounted(false) }
                }
                if (lowLatencyWifiLock?.isHeld == false) {
                    lowLatencyWifiLock?.acquire()
                    AppLog.i("WifiLock acquired (LOW_LATENCY, active when foreground and screen on)")
                }
            } catch (e: RuntimeException) {
                AppLog.w("Low-latency WiFi lock unavailable; keeping HIGH_PERF: ${e.message}")
            }
        }
    }

    private fun releaseWifiLock() {
        if (lowLatencyWifiLock?.isHeld == true) {
            lowLatencyWifiLock?.release()
            AppLog.i("Low-latency WifiLock released")
        }
        if (wifiLock?.isHeld == true) {
            wifiLock?.release()
            wifiLockAcquiredAtMs = 0L
            AppLog.i("WifiLock released")
        }
    }

    /**
     * Brings the dummy VPN up and records who it is for.
     *
     * [VpnControl.isPrepared] is a *query*, not a prompt: it is true once this app is the prepared
     * VPN app, which is the state the settings toggle left behind after its one consent dialog.
     * False means consent was never given, was revoked, or another VPN app has taken the slot, and
     * a Service can resolve none of those. On the Play Store flavor it is always false.
     */
    private fun startDummyVpn(owner: DummyVpnPolicy.Owner) {
        if (!VpnControl.isPrepared(this)) {
            AppLog.w(
                "AapService: the dummy VPN was wanted (owner=$owner) but this app is not the " +
                    "prepared VPN app - consent was never given, was withdrawn, or another VPN " +
                    "app holds the slot. Re-arm it in Settings > Advanced under Android Auto mode."
            )
            return
        }
        VpnControl.startVpn(this, excludeSelf = owner == DummyVpnPolicy.Owner.SESSION)
        dummyVpnOwner = owner
        AppLog.i(
            "AapService: dummy VPN requested (owner=$owner). While it is up, other apps on this " +
                "unit have no IPv4."
        )
    }

    /**
     * Takes the dummy VPN down, but only for a teardown that owns it - see [DummyVpnPolicy].
     */
    fun stopDummyVpn(reason: DummyVpnPolicy.Reason) {
        val owner = dummyVpnOwner
        if (!DummyVpnPolicy.shouldStop(owner, reason)) return
        AppLog.i("AapService: releasing the dummy VPN (owner=$owner, reason=$reason)")
        VpnControl.stopVpn(this)
        dummyVpnOwner = null
        selfLauncherManager.stopDummyVpnWatchdog()
    }

    /**
     * Brings the dummy VPN up for an ordinary Native AA session when the user asked for it.
     *
     * The mode test is not redundant with the setting: the toggle only renders inside the Native
     * AA block, so a user who turns it on and then switches connection mode keeps a preference
     * they can no longer see. Without this, that preference would put a blackholing tun on a USB
     * session.
     */
    private fun maybeStartSessionDummyVpn() {
        selfLauncherManager.stopDummyVpnWatchdog()

        val available = VpnControl.isVpnAvailable() &&
            DummyVpnPolicy.supportsSessionVpn(Build.VERSION.SDK_INT)
        val wanted = DummyVpnPolicy.shouldStartForSession(
            keepDuringSession = App.provide(this).settings.keepDummyVpnDuringSession,
            // The same value the settings list gates the toggle on, so what a user can see and
            // what runs cannot drift. activeWifiMode is deliberately not used: stopWirelessServer()
            // resets it to -1, and a session that outlives one of those would go unprotected.
            nativeWirelessSession = commManager.isWirelessSession &&
                App.provide(this).settings.wifiConnectionMode == WifiLauncherMode.NATIVE,
            currentOwner = dummyVpnOwner,
            selfMode = selfLauncherManager.isActive,
            vpnAvailable = available,
            // Short-circuited on purpose: the Play Store flavor must not reach a prepare() call
            // at all, and the stub would answer false anyway.
            alreadyPrepared = available && VpnControl.isPrepared(this),
        )
        if (wanted) startDummyVpn(DummyVpnPolicy.Owner.SESSION)
    }

    /**
     * Acquires a partial wake lock to resist MediaTek/Reglink background power
     * saving that force-stops third-party apps when ACC is off.
     * The wake lock has a 10-minute timeout as a safety net.
     */
    private fun acquireBootWakeLock() {
        if (bootWakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        bootWakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "HeadunitRevived::BootAutoStart"
        ).apply {
            acquire(10 * 60 * 1000L) // 10 minute timeout
        }
        AppLog.i("Boot WakeLock acquired (10min timeout)")

        // Log battery optimization status for diagnostics
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val exempt = pm.isIgnoringBatteryOptimizations(packageName)
            AppLog.i("Battery optimization exempt: $exempt")
        }
    }

    private fun releaseBootWakeLock(reason: String? = null) {
        if (bootWakeLock?.isHeld == true) {
            bootWakeLock?.release()
            val suffix = if (reason != null) " ($reason)" else ""
            AppLog.i("Boot WakeLock released$suffix")
        }
        bootWakeLock = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!com.andrerinas.openheadunit.main.ExitActionPolicy.shouldRestartOnTaskRemoved(isDestroying, destroyIsUserStop)) {
            AppLog.i("AapService: onTaskRemoved ignored (service is shutting down)")
            super.onTaskRemoved(rootIntent)
            return
        }
        AppLog.i("AapService: onTaskRemoved — attempting restart")
        try {
            val restartIntent = Intent(this, AapService::class.java)
            ContextCompat.startForegroundService(this, restartIntent)
        } catch (e: Exception) {
            AppLog.e("AapService: failed to restart after task removal: ${e.message}")
        }
        super.onTaskRemoved(rootIntent)
    }

    @SuppressLint("WrongConstant")
    override fun onDestroy() {
        carKeysManager.onLearnStateChanged = null
        selfLauncherManager.onActiveChanged = null
        if (Build.VERSION.SDK_INT >= 26) keyLearnTrack?.stop()
        keyLearnTrack = null
        closeRetainedHct()
        endHandsFreeHold("the app stopped")
        callControl?.shutdown()
        callControl = null
        AppLog.i("AapService destroying... (wakeLock held=${bootWakeLock?.isHeld == true})")
        FloatingButtonManager.removeOverlay(this)
        stopForegroundForShutdown()
        ReverseCameraHold.process.onRaiseOwed = null
        ReverseCameraHold.process.projectionInFront = null
        deviceHackManager?.stop()
        deviceHackManager = null
        com.andrerinas.openheadunit.connection.bluetooth.xyauto.XyAutoMediaSession.close(this)
        if (Build.VERSION.SDK_INT >= 26) WifiScanControl.end(this)
        // Read before the stop, which ends the phase; destroyIsUserStop is reset further down.
        UsbLauncherManager.boxPhoneLeftPlugged =
            CarPlayBoxPolicy.phoneLeftPlugged(destroyIsUserStop, carPlayBoxManagerIfMade?.state?.value)
        if (carPlayBoxLazy.isInitialized()) {
            carPlayBoxLazy.value.stop("service ending")
            if (commManager.boxKeys === carPlayBoxLazy.value) commManager.boxKeys = null
        }
        if (carPlayNativeLazy.isInitialized()) carPlayNativeLazy.value?.stop("service ending")
        if (carPlayWirelessLazy.isInitialized()) carPlayWirelessLazy.value?.stopAll()
        ConnectionArbiter.actions = null
        // The hold outlives this instance; the next one arms from its own onCreate.
        WirelessSleepHold.clear()
        sleepReplayJob?.cancel()
        // Nothing else clears it here, and the manager outlives the service instance.
        selfLauncherManager.isActive = false
        autoResumePlaybackJob?.cancel()
        autoResumePlaybackJob = null
        carModeEnableJob?.cancel()
        carModeEnableJob = null
        mediaMetadataDecodeJob?.cancel()
        cachedAaAlbumArtBitmap = null
        mediaNotification.cancel()
        commManager.onAaMediaMetadata = null
        commManager.onAaPlaybackStatus = null
        commManager.onAaPresentationClosed = null
        Esp32RelaySession.onProjectionRecordFailed = null
        settingsPrefs?.unregisterOnSharedPreferenceChangeListener(settingsPreferenceListener)
        settingsPrefs?.unregisterOnSharedPreferenceChangeListener(deviceHackPreferenceListener)
        settingsPrefs = null
        releaseBootWakeLock()

        // Read before the first stop below: a destroy nobody asked for leaves the group up for the
        // next service to read, while the user's own stop takes it down.
        val keepNativeGroup = NativeGroupKeepPolicy.keepsOnDestroy(
            userStop = destroyIsUserStop,
            nativeWifiDirect = wifiLauncherManager.activeMode == WifiLauncherMode.NATIVE &&
                wifiLauncherManager.active?.hasWifiDirect() == true,
            stableIdentity = settings.wifiDirectStableIdentity,
            rotationPending = settings.wifiDirectRotationPending,
        )
        wifiLauncherManager.stop(WifiLauncherStopSequence.BEFORE_HOTSPOT_DISABLE)
        // The access point is left up here. Taking it down serves one purpose, putting the phone
        // off the network, and onDisconnected already decides that through UserExitHotspotPolicy:
        // it restarts the access point rather than leaving it down, and remembers a device that
        // cannot bring one back. Switching it off again here undid that restart and stranded an
        // access point most unrooted units cannot switch on again, measured on a UNISOC unit where
        // every start path then failed.

        wifiReadyTimeoutJob?.cancel()
        wifiReadyTimeoutJob = null
        wifiReadyCallback?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                try { cm.unregisterNetworkCallback(it) } catch (_: Exception) {}
            }
            wifiReadyCallback = null
        }

        releaseWifiLock()
        unregisterNetworkMonitor()
        wifiLauncherManager.stop(WifiLauncherStopSequence.LAST, keepNativeGroup)
        destroyIsUserStop = false
        stopDummyVpn(DummyVpnPolicy.Reason.SERVICE_DESTROYED)
        try {
            mediaSession?.let {
                it.isActive = false
                it.release()
            }
        } catch (e: Exception) {
            AppLog.e("Error releasing MediaSession: ${e.message}")
        }
        mediaSession = null
        // No owner means queued capture must decline; retained claims already reject after shutdown.
        MicRecorder.foregroundClaim = null
        commManager.destroy()
        nightModeManager?.stop()
        stopService(GpsLocationService.intent(this))
        try {
            unregisterReceiver(nightModeUpdateReceiver)
            unregisterReceiver(sensorRefreshReceiver)
            unregisterReceiver(raiseProjectionReceiver)
        } catch (_: Exception) {}
        usbLauncherManager.unregister()
        try { unregisterReceiver(mediaButtonReceiver) } catch (_: Exception) {}
        try { unregisterReceiver(wakeDetectReceiver) } catch (_: Exception) {}
        sleepReplayJob?.cancel()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            try { unregisterReceiver(legacyWifiJoinReceiver) } catch (_: Exception) {}
        }
        try { unregisterReceiver(btAutoDisconnectReceiver) } catch (_: Exception) {}
        cancelAllBtAutoDisconnects()
        pendingStandDown = null
        pendingStandDownLabel = null
        externalPowerJob?.cancel()
        externalPowerJob = null
        screenOffAfterStandDown = false
        externalPowerTurnedScreenOff = false
        externalPowerReturnOwed = false
        externalPowerEndedWireless = false
        wiredRearmHeldForStandDown = false
        wiredRearmOwedToPowerBack = false
        synchronized(externalPowerLock) {
            externalPowerEnding = false
            externalPowerBackWhileEnding = false
            externalPowerEndReached = false
        }
        stationScanMonitor.stop(this)
        try { carKeysManager.unregisterAll() } catch (e: Exception) { AppLog.w("AapService: Error unregistering carKeysManager: ${e.message}") }
        try { wifiAutoStartReceiver?.let { unregisterReceiver(it) } } catch (_: Exception) {}
        applyCarMode(CarModeSessionPolicy.atDestroy(), "service destroy")
        try { selfLauncherManager.stop(wasConnected = commManager.isConnected) } catch (_: Exception) {}
        try { serviceScope.cancel() } catch (_: Exception) {}
        try { LogExporter.stopCapture() } catch (_: Exception) {}
        runCatching {
            (getSystemService(NOTIFICATION_SERVICE) as? NotificationManager)?.cancelAll()
        }
        super.onDestroy()
        instance = null
        if (killProcessOnDestroy) {
            com.andrerinas.openheadunit.connection.bluetooth.xyauto.XyAutoMediaSession.beforeProcessExit()
            AppLog.i("AapService: killProcessOnDestroy is true. Triggering System.exit(0).")
            System.exit(0)
        }
    }

    private fun startWirelessForSettings() {
        releaseParkedHct()
        // Asked for from the UI, so the user is present: release the boot-loop pause
        // rather than silently ignoring them.
        Settings.clearBootLoopState(this)
        wifiLauncherManager.liftUserCancel("a wireless setting was saved")
        // Save does not close the screen, so arming now would put the stack up under it.
        if (wirelessPausedForSettings) {
            wirelessRearmPendingForSettings = true
            AppLog.i("AapService: a wireless setting was saved while the settings screen " +
                "is open; re-arming when it closes.")
        } else {
            // A prompt over the screen lifted the pause; the screen's return stops this start.
            wirelessRearmPendingForSettings = settingsStillOweRearm()
            wifiLauncherManager.setActiveFromSettings()
        }
    }

    internal fun stopWirelessForCommand(fromSettings: Boolean) {
        releaseParkedHct()
        // Configuration refresh and explicit cancellation have different owners: only the
        // latter revokes an audio settings retry that may still be waiting for retirement.
        if (!fromSettings) {
            commManager.cancelPendingSettingsRestart()
        }
        wirelessRearmPendingForSettings = false
        wifiLauncherManager.stop()
        // A settings refresh is settled by applyWirelessSettings. Any other stop is the user's.
        if (!fromSettings) HotspotWifiOff.settle(this, "wireless stopped", userExit = true)
    }

    /**
     * Resolves the phone an automation command names to the MAC to wake, or null after a refusal.
     * A refusal drops the no_ui latch only when this command set it, so another command's stays.
     */
    private fun commandPokeTarget(intent: Intent?): String? {
        val name = intent?.getStringExtra(EXTRA_DEVICE_NAME)?.takeIf { it.isNotBlank() }
        val given = intent?.getStringExtra(EXTRA_MAC)?.takeIf { it.isNotBlank() }
        val label = if (given != null) "MAC $given" else "name \"$name\""
        val settings = App.provide(this).settings
        val readable = Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
        val handoffPeer = (wifiLauncherManager.active as? WifiLauncherNative)?.handshakeManager?.handoffPeerAddress()
        val live = ConnectByNameGate.live(
            connected = commManager.isConnected,
            busy = commManager.isBusy,
            wirelessSession = commManager.isWirelessSession,
            lastNativeMac = settings.lastConnectedNativeMac,
            handoffPeer = handoffPeer,
            serverWait = commManager.serverRedialRemainingMs > 0L
        )
        val decision = ConnectByNameGate.decide(
            nativeMode = settings.wifiConnectionMode == WifiLauncherMode.NATIVE,
            bluetoothReadable = readable,
            resolve = {
                val paired = BluetoothHelper.pairedForNaming(
                    BluetoothHelper.driverCandidates(this, settings.nativePhonesList, settings.nativeProvenPhones)
                )
                if (given != null) NamedPhonePolicy.resolveMac(given, paired)
                else NamedPhonePolicy.resolve(name ?: "", paired)
            },
            sessionLive = live.live,
            projectingMac = live.mac
        )
        when (decision) {
            is ConnectByNameGate.Decision.Wake -> {
                AppLog.i("AapService: connect by ${if (given != null) "MAC" else "name"} " +
                    "${if (given != null) given else "\"$name\""} resolved to ${decision.mac}")
                return decision.mac
            }
            ConnectByNameGate.Decision.AlreadyConnected ->
                AppLog.i("AapService: connect by $label: that phone is already connected or connecting.")
            ConnectByNameGate.Decision.RefuseLiveSession -> {
                AppLog.w("AapService: connect by $label refused: another session is live.")
                ToastUtils.showToast(this, getString(R.string.automation_connect_live_session))
            }
            is ConnectByNameGate.Decision.Refuse -> {
                AppLog.w("AapService: connect by $label refused: ${decision.reason.logText}.")
                ToastUtils.showToast(this, refusalToast(decision.reason))
            }
        }
        if (intent?.getBooleanExtra(EXTRA_NO_UI, false) == true) suppressNextProjectionRaise = false
        return null
    }

    private fun refusalToast(reason: ConnectByNameGate.Refusal): String = when (reason) {
        ConnectByNameGate.Refusal.NOT_NATIVE -> "Native AA mode not active."
        ConnectByNameGate.Refusal.NO_PERMISSION -> getString(R.string.automation_connect_no_permission)
        ConnectByNameGate.Refusal.NOT_FOUND -> getString(R.string.automation_connect_not_found)
        ConnectByNameGate.Refusal.AMBIGUOUS -> getString(R.string.automation_connect_ambiguous)
        ConnectByNameGate.Refusal.NOT_A_PHONE -> getString(R.string.automation_connect_not_a_phone)
        ConnectByNameGate.Refusal.NOT_PAIRED -> getString(R.string.automation_connect_not_paired)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForegroundWithCurrentTypes()
        } catch (e: Exception) {
            AppLog.e("ForegroundServiceStartNotAllowedException/Exception caught in onStartCommand: ${e.message}", e)
            stopSelf()
            return START_NOT_STICKY
        }

        // An automation command may ask for the session without the screen; latch it before any
        // branch below can reach a raise.
        if (intent?.getBooleanExtra(EXTRA_NO_UI, false) == true) {
            suppressNextProjectionRaise = true
        }

        // Handle stop before re-posting the notification to avoid a flash
        if (intent?.action == ACTION_STOP_SERVICE) {
            AppLog.i("Stop action received. Broadcasting finish request to activities.")
            destroyIsUserStop = true
            HotspotWifiOff.settle(this, "service stop", userExit = true)
            sendBroadcast(Intent("com.andrerinas.openheadunit.ACTION_FINISH_ACTIVITIES").apply {
                setPackage(packageName)
            })
            stopForegroundForShutdown()
            // Asked before the disconnect, and the latch made before it too. The teardown that
            // gives the network back runs on serviceScope and suspends on the disconnect, and
            // onDestroy cancels that scope: a stopSelf() taken here killed it at the await and left
            // the group up for the next bring-up to meet as a busy create.
            val teardownDone = if (
                ServiceStopWaitPolicy.waitsForWirelessTeardown(
                    sessionConnected = commManager.isConnected,
                    wirelessLauncherActive = wifiLauncherManager.isActive,
                )
            ) CompletableDeferred<Unit>() else null
            exitTeardownDone = teardownDone
            if (commManager.isConnected) commManager.disconnect(sendByeBye = true)
            // Collection uses queued Main dispatch. Bind the waiter to the state just
            // published so an older queued terminal notification cannot finish this Stop.
            exitTeardownState = commManager.connectionState.value as? CommManager.ConnectionState.Disconnected
            selfLauncherManager.stop(wasConnected = false)
            if (teardownDone == null) {
                stopSelf()
            } else {
                serviceScope.launch {
                    val gaveItBack = withTimeoutOrNull(ServiceStopWaitPolicy.TEARDOWN_TIMEOUT_MS) {
                        teardownDone.await()
                    } != null
                    if (!gaveItBack) {
                        AppLog.w(
                            "AapService: the wireless teardown did not finish in " +
                                "${ServiceStopWaitPolicy.TEARDOWN_TIMEOUT_MS}ms, so the service stops " +
                                "anyway. A network left up here is what the next bring-up meets as a " +
                                "busy create."
                        )
                    }
                    if (exitTeardownDone === teardownDone) {
                        exitTeardownDone = null
                        exitTeardownState = null
                    }
                    stopSelf()
                }
            }
            return START_NOT_STICKY
        }

        // Route MEDIA_BUTTON intents to the active MediaSession.
        if (shouldActivateMediaSession()) {
            safeMediaSessionCall { MediaButtonReceiver.handleIntent(it, intent) }
        }
        // Launch the UI after boot.
        // Direct startActivity() is silently blocked on MIUI/HyperOS even from
        // a foreground service. We use an overlay window trampoline: creating a
        // zero-size overlay gives the app a "visible" context that bypasses OEM
        // background activity start restrictions. Falls back to full-screen
        // intent notification if overlay permission is not granted.
        // Acquire a partial wake lock on any boot/screen-on start to resist
        // aggressive power saving on MediaTek/Reglink head units that force-stop
        // third-party apps when ACC is off after a Quick Boot reboot.
        if (intent?.getBooleanExtra(BootCompleteReceiver.EXTRA_BOOT_START, false) == true ||
            intent?.action == ACTION_CHECK_USB) {
            acquireBootWakeLock()
        }

        if (intent?.getBooleanExtra(BootCompleteReceiver.EXTRA_BOOT_START, false) == true) {
            // Mark wake as handled so the dynamic wakeDetectReceiver doesn't double-trigger
            lastWakeHandledTimestamp = SystemClock.elapsedRealtime()
            val settings = App.provide(this).settings
            val sessionLive = commManager.isConnected
            if (BootScreenPolicy.opensScreen(settings.autoStartOnBoot, settings.autoStartOnBootInBackground, sessionLive)) {
                launchMainActivityOnBoot(ProjectionCoverPolicy.Trigger.BOOT, BOOT_LAUNCH_SOURCE)
            } else if (sessionLive && settings.autoStartOnBoot && !settings.autoStartOnBootInBackground) {
                AppLog.i("Boot auto-start: a session is live, leaving the screen as it is")
            } else {
                AppLog.i("Boot auto-start: waiting in the background, the screen opens when a phone connects")
            }
        }

        when (intent?.action) {
            ACTION_START_SELF_MODE       -> {
                selfLauncherManager.start(needsDummyVpn = intent.getBooleanExtra(EXTRA_SELF_MODE_VPN, false))
                safeMediaSessionCall {
                    it.isActive = false
                    it.setMetadata(null)
                }
                updateMediaSessionState(false)
                applyKeyLearnState()
            }
            ACTION_STOP_SELF_MODE        -> {
                selfLauncherManager.stop(wasConnected = commManager.isConnected)
                val shouldActivate = shouldActivateMediaSession()
                safeMediaSessionCall { it.isActive = shouldActivate }
                if (shouldActivate) {
                    updateMediaSessionState(false)
                }
            }
            ACTION_START_WIRELESS        -> {
                startWirelessForSettings()
            }
            ACTION_START_WIRELESS_SCAN   -> {
                val settings = App.provide(this).settings
                val mode = settings.wifiConnectionMode

                AppLog.i("AapService: Force-starting WIFI-Scan from UI")

                // [FIX] Reset exit flags on manual scan start
                userExitedAA = false
                userExitCooldownUntil = 0L
                Settings.clearBootLoopState(this)
                com.andrerinas.openheadunit.connection.carplaynative.CarPlayStatusTracker.clearConnecting()
                carPlayWirelessManagerIfMade?.let { cp ->
                    cp.setPromptHold(false)
                    cp.deferBackground(
                        com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.CHOSEN_EXCLUSIVE_MS
                    )
                }
                wifiLauncherManager.setActiveFromSettings(
                    force = true, noInfoToasts = false, userRequested = true
                )

                if (mode == WifiLauncherMode.AUTO)
                    wifiLauncherManager.startDiscovery(oneShot = true)
            }
            ACTION_STOP_WIRELESS         -> {
                stopWirelessForCommand(intent?.getBooleanExtra(EXTRA_SETTINGS_REARM, false) == true)
            }
            ACTION_CANCEL_WIRELESS       -> {
                commManager.cancelPendingSettingsRestart()
                usbCheckPendingForSettings = false
                bluetoothLaunchPendingForSettings = false
                val stage = ConnectionStageTracker.stage.value
                if (intent?.getBooleanExtra(EXTRA_USB_ATTEMPT, false) == true ||
                    usbLauncherManager.isSwitchingToProjection() || commManager.isUsbSession ||
                    stage == ConnectionStage.USB_ATTACHED || stage == ConnectionStage.USB_SWITCHING) {
                    AppLog.i("AapService: the status pill's X stopped the USB attempt. USB stays " +
                        "down until the USB button asks for it.")
                    usbLauncherManager.stopForUser()
                    // Cancelling an attempt is not an exit: keep the app open on kill-on-disconnect.
                    commManager.disconnect(honorKillOnDisconnect = false)
                    ConnectionStageTracker.clear()
                    return START_STICKY
                }
                AppLog.i("AapService: the status pill's X stopped the wireless bring-up. It stays " +
                    "down until the WiFi button or a wireless setting asks for it.")
                wirelessRearmPendingForSettings = false
                if (commManager.connectionState.value is CommManager.ConnectionState.Connecting) {
                    // The pill's CONNECTING step: the socket goes before the interface, as on a
                    // user exit, or the teardown races a session still coming up.
                    val cleanupTicket = wifiLauncherManager.cleanupTicket()
                    commManager.disconnect()
                    serviceScope.launch {
                        commManager.awaitDisconnectComplete()
                        // Only a new arm supersedes the user's X. An automatic socket
                        // arriving during teardown must not cancel this deferred stop.
                        if (!isDestroying && wifiLauncherManager.isCleanupCurrent(cleanupTicket)) {
                            wifiLauncherManager.stopForUser()
                        }
                    }
                } else {
                    wifiLauncherManager.stopForUser()
                }
            }
            ACTION_ROTATE_WIFI_DIRECT_IDENTITY -> rotateWifiDirectIdentity()
            ACTION_NATIVE_AA_POKE        -> {
                val byCommand = intent?.getBooleanExtra(EXTRA_BY_COMMAND, false) == true
                val mac = if (byCommand) commandPokeTarget(intent) else intent?.getStringExtra(EXTRA_MAC)
                if (byCommand && mac == null) return START_STICKY
                if (mac != null) {
                    AppLog.i("AapService: Received manual Native-AA poke request for $mac")
                    // [FIX] Reset exit flags so the subsequent connection is accepted
                    userExitedAA = false
                    userExitCooldownUntil = 0L
                    com.andrerinas.openheadunit.connection.carplaynative.CarPlayStatusTracker.clearConnecting()
                    carPlayWirelessManagerIfMade?.let { cp ->
                        cp.setPromptHold(false)
                        cp.deferBackground(
                            com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.CHOSEN_EXCLUSIVE_MS
                        )
                    }

                    val settings = App.provide(this).settings
                    val activeLauncher = wifiLauncherManager.active

                    if (settings.wifiConnectionMode != WifiLauncherMode.NATIVE) {
                        // Asked before the re-init, not after it: setActiveFromSettings reads the
                        // stored mode, so on a Helper or Auto unit this button used to tear that
                        // mode down and build it again before finding there was nothing to poke.
                        AppLog.i("AapService: manual Native-AA poke ignored: the wireless mode is not Native AA.")
                        ToastUtils.showToast(this, "Native AA mode not active.")
                    } else {
                        // The phone the user picked wins over the saved server redial.
                        if (intent?.getBooleanExtra(EXTRA_EXPLICIT_PICK, false) == true) commManager.cancelPendingSettingsRestart()
                        wifiLauncherManager.liftUserCancel("the user selected a Native AA phone")
                        if (wifiLauncherManager.activeMode != WifiLauncherMode.NATIVE) {
                            AppLog.i("AapService: Initializing Native AA mode before poke...")
                            wifiLauncherManager.setActiveFromSettings(force = true, userRequested = true)
                        } else if (activeLauncher is WifiLauncherNative && activeLauncher.handshakeManager?.isStarted() != true) {
                            // Never started, or stopped. reopenListeners() cannot help here:
                            // it returns on the same flag, so the button used to promise a repair
                            // it never made and the phone had nothing to connect back to.
                            val why = activeLauncher.handshakeManager?.notStartedReason()
                            AppLog.w(
                                "AapService: the Native AA handshake servers are not running" +
                                    (why?.let { " ($it)" } ?: "") + ", so nothing could answer the phone. Starting them before the poke."
                            )
                            activeLauncher.handshakeManager?.start()
                            // start() logs why it gave up; the person who pressed the button gets told too.
                            if (activeLauncher.handshakeManager?.isMeasuringDaemon() != true &&
                                activeLauncher.handshakeManager?.notStartedReason() != null) {
                                ToastUtils.showToast(this, getString(R.string.native_aa_poke_not_running))
                            }
                        } else if (activeLauncher is WifiLauncherNative && activeLauncher.handshakeManager?.isActive() != true) {
                            // A completed handoff closes the AA listeners while leaving the manager
                            // running, and start() returns immediately on isRunning, so calling it here
                            // reopened nothing: the poke woke the phone, the phone opened RFCOMM, and
                            // nothing was listening. The listeners are reopened directly rather than by
                            // rebuilding the mode and its network under the phone.
                            AppLog.i("AapService: Native AA listeners are closed, reopening them before the poke.")
                            activeLauncher.reopenListeners()
                        } else {
                            AppLog.d("AapService: Already in Native AA mode, skipping re-init.")
                        }

                        // Kept on the re-init branch as well as the armed one: it is the only thing
                        // that clears the handshake backoff, and the button has to mean one thing.
                        // Its pre-flight refresh now waits on the create claimed above rather than
                        // starting a second one.
                        val launcher = wifiLauncherManager.active

                        if (launcher is WifiLauncherNative) {
                            carPlayWirelessManagerIfMade?.setPromptHold(false)
                            carPlayWirelessManagerIfMade?.deferBackground(
                                com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.CHOSEN_EXCLUSIVE_MS
                            )
                            launcher.handshakeManager?.selectDriver(
                                mac,
                                intent?.getBooleanExtra(EXTRA_EXPLICIT_PICK, false) ?: false,
                                intent?.getBooleanExtra(EXTRA_PICK_FROM_PLAN, false) ?: false
                            )
                        } else {
                            ToastUtils.showToast(this, "Native AA mode not active.")
                        }
                    }
                } else if (App.provide(this).settings.wifiConnectionMode == WifiLauncherMode.NATIVE &&
                    NativeAaHandshakeManager.wifiButtonRoute(this) == ExternalBtTransportPolicy.WifiButton.MODULE
                ) {
                    // The module route names no Android device, so the button arrives without one.
                    wifiLauncherManager.liftUserCancel("the user asked the Bluetooth module to connect")
                    userExitedAA = false
                    userExitCooldownUntil = 0L
                    val native = wifiLauncherManager.active as? WifiLauncherNative
                    if (NativeAaHandshakeManager.wifiButtonRemeasures(this)) {
                        val age = ZbtDaemonReachability.answerAgeMs()?.let { it / 1000 }
                        AppLog.i("AapService: WiFi button: the vendor daemon refused ${age}s ago; asking it again.")
                        ZbtDaemonReachability.forget()
                        ZjSocketProbe.forgetNegative()
                        SudingProbe.forgetNegative()
                    }
                    val action = ModuleRearmPolicy.action(
                        nativeLauncherStarted = native != null && wifiLauncherManager.activeIsStarted,
                        launcherRefusedModule = native?.refusedModuleAtStart == true,
                        handshakeStarted = native?.handshakeManager?.isStarted() == true,
                        measuringDaemon = native?.handshakeManager?.isMeasuringDaemon() == true,
                    )
                    AppLog.i("AapService: WiFi button on the Bluetooth module route: $action")
                    when (action) {
                        ModuleRearmPolicy.Action.REBUILD_LAUNCHER ->
                            wifiLauncherManager.setActiveFromSettings(force = true, userRequested = true)
                        ModuleRearmPolicy.Action.START_HANDSHAKE -> {
                            native?.handshakeManager?.start()
                            // This press also requests a wake: queue it during discovery, or send
                            // it to a carrier started immediately, without another credential event.
                            native?.handshakeManager?.wakeOverModule()
                            // A press that started the measurement is working, not failing.
                            if (native?.handshakeManager?.isMeasuringDaemon() != true) {
                                native?.handshakeManager?.notStartedReason()?.let {
                                    ToastUtils.showToast(this, getString(R.string.native_aa_poke_not_running))
                                }
                            }
                        }
                        ModuleRearmPolicy.Action.WAKE_PHONE ->
                            if (native?.handshakeManager?.wakeOverModule() != true) {
                                AppLog.i("AapService: no module channel is open yet, so the bring-up in flight wakes the phone.")
                            }
                    }
                } else {
                    AppLog.i("AapService: Native-AA poke without a device ignored: this unit's WiFi button does not use the Bluetooth module route.")
                }
            }
            ACTION_END_SESSION_STAY_ARMED -> {
                AppLog.i("AapService: ACTION_END_SESSION_STAY_ARMED received")
                serviceScope.launch {
                    if (commManager.isConnected) {
                        // Not a user exit, which would STOP the launcher and take the network with
                        // it. The phone keeps a profile naming a network that still exists, so its
                        // way back is a scan and an association rather than a whole handshake.
                        sessionEndedByHand = true
                        commManager.disconnect(
                            sendByeBye = true,
                            isUserExit = false,
                            honorKillOnDisconnect = false
                        )
                    }
                }
            }
            ACTION_NATIVE_AA_SWITCH_DEVICE -> {
                if (ExternalBtTransportPolicy.usesExternalModule(NativeAaHandshakeManager.transportRoute(this))) {
                    AppLog.w("AapService: ignoring Android Bluetooth driver switch on the external-module route")
                    return START_STICKY
                }
                val targetMac = intent?.getStringExtra(EXTRA_MAC)
                AppLog.i("AapService: ACTION_NATIVE_AA_SWITCH_DEVICE received (targetMac=$targetMac)")
                // The phone projecting now is the one the driver is moving away from, and ending
                // the session reopens the Android Auto listeners it comes straight back through.
                (wifiLauncherManager.active as? WifiLauncherNative)
                    ?.handshakeManager?.beginDriverSwitch(settings.lastConnectedNativeMac)
                carPlayWirelessManagerIfMade?.let { cp ->
                    cp.setPromptHold(true)
                    if (cp.isLive) cp.stopSession("device switch")
                }
                serviceScope.launch {
                    if (commManager.isConnected) {
                        // Not a user exit: that answer makes SessionEndGroupPolicy STOP the
                        // launcher, and the network the next driver's phone is about to be sent to
                        // goes with it. And the switch outlives "close app on disconnect", or there
                        // is nothing left to show a selector on.
                        commManager.disconnect(
                            sendByeBye = true,
                            isUserExit = false,
                            byeByeReason = com.andrerinas.openheadunit.aap.protocol.proto.Control.ByeByeReason.DEVICE_SWITCH,
                            honorKillOnDisconnect = false
                        )
                        commManager.awaitDisconnectComplete()
                    }
                    if (!targetMac.isNullOrEmpty()) {
                        val pokeIntent = Intent(this@AapService, AapService::class.java).apply {
                            action = ACTION_NATIVE_AA_POKE
                            putExtra(EXTRA_MAC, targetMac)
                            putExtra(EXTRA_EXPLICIT_PICK, true)
                        }
                        startService(pokeIntent)
                    } else {
                        val mainIntent = Intent(this@AapService, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            putExtra(MainActivity.EXTRA_SHOW_DRIVER_SELECTOR, true)
                        }
                        startActivity(mainIntent)
                    }
                }
            }
            ACTION_TURN_SCREEN_ON        -> turnScreenOn("automation")
            ACTION_RESTART_AUDIO         -> restartAudio()
            ACTION_REFRESH_SENSORS       -> refreshSensors()
            ACTION_RAISE_PROJECTION      -> {
                if (commManager.isConnected) raiseProjection(ProjectionCoverPolicy.Trigger.AUTOMATION)
                else AppLog.i("AapService: raise projection ignored, no session")
            }
            ACTION_NATIVE_AA_CANCEL_POKE -> {
                AppLog.i("AapService: ACTION_NATIVE_AA_CANCEL_POKE received — user explicitly canceled driver selection")
                userExitedAA = true
                val launcher = wifiLauncherManager.active
                if (launcher is WifiLauncherNative) {
                    launcher.handshakeManager?.cancelPoke()
                }
                if (intent?.getBooleanExtra(EXTRA_DEFER_CARPLAY, true) != false) {
                    carPlayWirelessManagerIfMade?.let { cp ->
                        cp.setPromptHold(false)
                        cp.deferBackground(
                            com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.CANCEL_REFUSAL_MS
                        )
                    }
                }
            }
            ACTION_NATIVE_AA_PROMPT_SHOWN -> {
                AppLog.i("AapService: ACTION_NATIVE_AA_PROMPT_SHOWN received")
                val launcher = wifiLauncherManager.active
                if (launcher is WifiLauncherNative) {
                    launcher.handshakeManager?.onSelectionPromptShown()
                }
                carPlayWirelessManagerIfMade?.setPromptHold(true)
            }
            ACTION_NATIVE_AA_PROMPT_DISMISSED -> {
                // The mirror of the line above, and the only signal that covers a dialog dismissed
                // by leaving the app: that path reaches onDismiss, never onCancel.
                AppLog.i("AapService: ACTION_NATIVE_AA_PROMPT_DISMISSED received")
                val launcher = wifiLauncherManager.active
                if (launcher is WifiLauncherNative) {
                    launcher.handshakeManager?.onSelectionPromptDismissed()
                }
                carPlayWirelessManagerIfMade?.setPromptHold(false)
            }
            ACTION_BT_AUTO_START          -> {
                // A Native mode stopped by a user exit stays dead unless something re-arms it, but
                // a re-arm recreates the network and costs the phone its saved profile. So Native is
                // forced only when it cannot accept at all. The rule is on BtAutoStartRearmPolicy;
                // Self Mode's half runs in MainActivity, which the receiver brings forward too.
                val sessionUp = commManager.isConnected ||
                    commManager.connectionState.value is CommManager.ConnectionState.Connecting
                val launcher = wifiLauncherManager.active as? WifiLauncherNative
                // Before the policy, and unconditionally: a cancelled prompt otherwise refuses the
                // very phone whose arrival raised this.
                launcher?.handshakeManager?.clearSelectionCancel()
                val attemptInFlight = launcher?.handshakeManager?.isAttemptInFlight()

                val networkComingUp = launcher?.networkComingUp()

                val actions = BtAutoStartRearmPolicy.actionsFor(
                    mode = settings.wifiConnectionMode,
                    wirelessSelected = settings.showsWifi(),
                    sessionUp = sessionUp,
                    wirelessArmed = wifiLauncherManager.isActive,
                    handshakeActive = launcher?.handshakeManager?.isActive(),
                    attemptInFlight = attemptInFlight,
                    groupUp = launcher?.hasLiveNetwork(),
                    networkComingUp = networkComingUp
                )
                if (actions.doesNothing) {
                    val veto = BtAutoStartRearmPolicy.vetoReason(
                        sessionUp = sessionUp,
                        handshakeActive = launcher?.handshakeManager?.isActive(),
                        attemptInFlight = attemptInFlight,
                        groupUp = launcher?.hasLiveNetwork(),
                        networkComingUp = networkComingUp
                    )
                    AppLog.i("AapService: Bluetooth auto-start: nothing to do, ${veto ?: "this mode needs no rebuild"}.")
                } else {
                    AppLog.i("AapService: Bluetooth auto-start: $actions")
                }
                if (actions.clearUserExit) {
                    userExitedAA = false
                    userExitCooldownUntil = 0L
                }
                if (intent?.getBooleanExtra(EXTRA_UI_HELD, false) == true) {
                    bluetoothLaunchPendingForSettings = true
                    AppLog.i("AapService: Bluetooth auto-start while the settings screen is on show; " +
                        "raising the home screen when it closes.")
                }
                if (wirelessPausedForSettings && (actions.forceRearmWireless || actions.armWirelessIfIdle)) {
                    // Held like a Save: nothing else asks again once the screen closes.
                    wirelessRearmPendingForSettings = true
                    AppLog.i("AapService: Bluetooth auto-start while the settings screen is open; " +
                        "re-arming when it closes.")
                } else if (actions.forceRearmWireless) {
                    if (settingsStillOweRearm()) wirelessRearmPendingForSettings = true
                    wifiLauncherManager.setActiveFromSettings(force = true)
                } else if (networkComingUp == true) {
                    // Nothing to do and nothing safe to do: the network this arrival would rebuild
                    // is the one already being asked for, and tearing it down starts a second
                    // create underneath the first.
                    AppLog.i("AapService: Bluetooth auto-start: the Native AA group is still being created, so it is left to answer.")
                } else if (actions.armWirelessIfIdle) {
                    if (settingsStillOweRearm()) wirelessRearmPendingForSettings = true
                    wifiLauncherManager.setActiveFromSettings()
                } else if (settings.wifiConnectionMode == WifiLauncherMode.NATIVE && !sessionUp && attemptInFlight != true) {
                    // Armed with a live group, so the phone dials RFCOMM itself. Re-read the
                    // credentials rather than remake the group; that also catches a group that died.
                    // Skipped while an attempt is in flight, because that ACL is our own poke's.
                    AppLog.i("AapService: Bluetooth auto-start: Native AA is armed with a live group, leaving it alone.")
                    launcher?.triggerWifiDirectRefresh()
                }
            }
            ACTION_NEARBY_CONNECT         -> {
                val endpointId = intent?.getStringExtra(EXTRA_ENDPOINT_ID)
                if (endpointId != null) {
                    AppLog.i("AapService: Connecting to Nearby endpoint $endpointId")

                    // The endpoint id came from the advertiser that is running. Replacing the
                    // launcher first stopped it - and stopDiscovery() with it - then handed the id
                    // to a client that had discovered nothing, so requestConnection() was asking
                    // about an endpoint it had never seen. It also switched a user in Auto or
                    // Native mode over to Helper/Nearby without being asked.
                    //
                    // Only when nothing is running is a launcher built, and then the endpoint is
                    // stale by the same argument, so the fresh scan is all that can be offered.
                    val active = wifiLauncherManager.active as? WifiLauncherHelper
                    if (active != null && active.strategy == HelperStrategy.NEARBY_DEVICES) {
                        if (active.nearbyManager != null) wifiLauncherManager.liftUserCancel("the user selected a Nearby endpoint")
                        active.nearbyManager?.connectToEndpoint(endpointId)
                    } else {
                        AppLog.i("AapService: Nearby is not the running transport — arming it before connecting.")
                        val launcher = WifiLauncherHelper(wifiLauncherManager, HelperStrategy.NEARBY_DEVICES)
                        wifiLauncherManager.setActive(launcher, force = true, userRequested = true)
                        launcher.nearbyManager?.connectToEndpoint(endpointId)
                    }
                }
            }
            ACTION_DISCONNECT            -> {
                parkRetainedHct()
                AppLog.i("Disconnect action received.")
                userExitedAA = true
                (wifiLauncherManager.active as? WifiLauncherNative)?.handshakeManager?.noteSessionEnded(false)
                // disconnect() has its own early-return when already Disconnected,
                // and unlike the previous isConnected guard it also covers the
                // Connecting state, so the UI cancel paths work before handshake
                // completes.
                commManager.disconnect()
            }
            ACTION_CONNECT_SOCKET        -> {
                // Caller already invoked commManager.connect(socket); the connectionState
                // observer in observeConnectionState() handles the rest — nothing to do here.
            }
            ACTION_CHECK_USB             -> {
                val userReq = intent?.getBooleanExtra(EXTRA_USER_REQUESTED, false) == true
                if (userReq) {
                    com.andrerinas.openheadunit.connection.carplaynative.CarPlayStatusTracker.clearConnecting()
                    carPlayWirelessManagerIfMade?.let { cp ->
                        cp.setPromptHold(false)
                        cp.deferBackground(
                            com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.CHOSEN_EXCLUSIVE_MS
                        )
                    }
                }
                usbLauncherManager.checkOnRequest(
                    userRequested = userReq,
                    trigger = if (intent?.getStringExtra(EXTRA_USB_TRIGGER) == USB_TRIGGER_PLUG_IN)
                        UsbPlugInPolicy.Trigger.PLUG_IN else UsbPlugInPolicy.Trigger.APP_START,
                    usbNamed = intent?.getBooleanExtra(EXTRA_USB_NAMED, false) == true,
                )
            }
            else                         -> {
                if (intent?.action == null || intent.action == Intent.ACTION_MAIN) {
                    usbLauncherManager.checkAlreadyConnected()
                }
            }
        }
        return START_STICKY
    }

    /**
     * Puts the newly drawn WiFi Direct identity on the air now rather than at the next connection.
     * Refused while the group is in use, and the stored pair is then what the next create asks for.
     */
    private fun rotateWifiDirectIdentity() {
        val native = wifiLauncherManager.active as? WifiLauncherNative
        val handshake = native?.handshakeManager
        val wifiDirect = wifiLauncherManager.sharedServices.wifiDirectManager
        val reason = P2pIdentityRotationPolicy.deferralReason(
            sessionLive = commManager.isConnected,
            handshakeInFlight = handshake?.isHandshakeInFlight() == true ||
                handshake?.isHandoffSettling() == true,
            nativeWifiDirectActive = native?.strategy == NativeStrategy.WIFI_DIRECT,
            createOutstanding = wifiDirect?.isCreatingGroup == true ||
                wifiDirect?.isAcceptedCreatePending == true,
        )
        if (reason != null || wifiDirect == null) {
            AppLog.i(
                "AapService: the new WiFi Direct identity waits for the next create: " +
                    (reason ?: "this mode has no WiFi Direct manager running")
            )
            return
        }
        wifiDirect.rotateNativeIdentityNow()
    }

    // -------------------------------------------------------------------------
    // Notification
    // -------------------------------------------------------------------------

    private fun createNotification(): Notification {
        val stopPendingIntent = PendingIntent.getService(
            this, 0,
            Intent(this, AapService::class.java).apply { action = ACTION_STOP_SERVICE },
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE
            else PendingIntent.FLAG_UPDATE_CURRENT
        )

        // Tap the notification to go back to the projection screen (if connected) or home
        val (notificationIntent, requestCode) = if (commManager.isConnected) {
            AapProjectionActivity.intent(this).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            } to 100
        } else {
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            } to 101
        }

        val contentText = if (commManager.isConnected)
            getString(R.string.notification_projection_active)
        else
            getString(R.string.notification_service_running)

        val showExit = CarLauncherManager.shouldShowExitButton(
            isCarLauncherEnabled = settings.enableCarLauncher,
            isDefaultLauncher = CarLauncherManager.isDefaultLauncher(this)
        )

        val builder = NotificationCompat.Builder(this, App.defaultChannel)
            .setSmallIcon(R.drawable.ic_stat_aa)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setContentTitle("Open Headunit")
            .setContentText(contentText)
            .setContentIntent(PendingIntent.getActivity(
                this, requestCode, notificationIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
            ))

        if (showExit) {
            builder.addAction(R.drawable.ic_exit_to_app_white_24dp, getString(R.string.exit), stopPendingIntent)
        }

        return builder.build()
    }

    private fun updateNotification() {
        if (isDestroying || destroyIsUserStop) return
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(1, createNotification())
    }

    /**
     * Launch MainActivity after boot using a cascading fallback chain designed
     * to work across stock AOSP head units, Xiaomi MIUI/HyperOS, Samsung One UI,
     * Huawei EMUI, OPPO ColorOS, and other OEM ROMs.
     *
     * Strategy order:
     * 1. Direct startActivity (Android < 10, or any device without background
     *    activity restrictions — works on most head units running AOSP)
     * 2. Overlay window trampoline (Android 10+): creates a zero-size invisible
     *    overlay giving the app a "visible" context. Bypasses MIUI, EMUI, ColorOS
     *    background start restrictions. Requires SYSTEM_ALERT_WINDOW.
     * 3. Full-screen intent notification (Android 10+): high-priority notification
     *    with fullScreenIntent. Works on stock Android 10-13 and Samsung. On
     *    Android 14+ needs USE_FULL_SCREEN_INTENT permission.
     * 4. Tap-to-open notification (last resort): user taps notification to open.
     */
    /**
     * Launches MainActivity when reopenOnReconnection is enabled and no activity is currently
     * visible. Uses the same overlay trampoline technique as boot auto-start to bypass OEM
     * background activity start restrictions.
     */
    fun launchMainActivityIfNeeded(source: String, defersToAndroid: Boolean = false, selectionRefuses: Boolean = false) {
        val settings = App.provide(this).settings
        if (!settings.effectiveAutoStartOnUsb || !settings.reopenOnReconnection) return
        // A refused check switches nothing, so the home screen is not raised for it.
        if (selectionRefuses) {
            AppLog.i("Reopen on reconnection: not raised, ${UsbSelectionPolicy.SELECTION_REFUSAL} ($source)")
            return
        }
        if (!AutoConnectHoldPolicy.raisesUi(SettingsActivity.isVisible, usbLauncherManager.cancelledByUser)) {
            AppLog.i("Reopen on reconnection: not raised over settings or after the status pill's X ($source)")
            return
        }
        // The attach activity raises the app once the user answers Android's chooser.
        if (defersToAndroid) {
            AppLog.i("Reopen on reconnection: not raised, Android owns the USB ask (its chooser or another app's default) ($source)")
            return
        }

        AppLog.i("Reopen on reconnection: launching MainActivity ($source)")
        launchMainActivityOnBoot(ProjectionCoverPolicy.Trigger.USB_REOPEN, BOOT_LAUNCH_SOURCE)
    }

    private fun launchMainActivityOnBoot(trigger: ProjectionCoverPolicy.Trigger, launchSource: String) {
        if (!ProjectionRaiseGate.allows(trigger, opensProjection = false)) return
        // Android < 10: no background activity start restrictions
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            AppLog.i("Boot auto-start: launching directly (API ${Build.VERSION.SDK_INT} < 29)")
            launchDirectly(launchSource)
            return
        }

        // Android 10+: try overlay trampoline (bypasses all known OEM restrictions)
        if (AppPermissions.isOverlayGranted(this)) {
            AppLog.i("Boot auto-start: launching via overlay window trampoline")
            if (launchViaOverlayTrampoline(launchSource)) return
        }

        // Fallback: full-screen intent notification
        AppLog.i("Boot auto-start: falling back to full-screen intent notification")
        launchViaFullScreenIntent(launchSource)
    }

    private fun launchDirectly(launchSource: String) {
        try {
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_LAUNCH_SOURCE, launchSource)
            }
            startActivity(launchIntent)
            AppLog.i("Boot auto-start: direct startActivity succeeded")
        } catch (e: Exception) {
            AppLog.e("Boot auto-start: direct startActivity failed: ${e.message}")
            launchViaFullScreenIntent(launchSource)
        }
    }

    private fun launchViaOverlayTrampoline(launchSource: String): Boolean {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_LAUNCH_SOURCE, launchSource)
        }
        return launchViaOverlayTrampoline(launchIntent)
    }

    private fun launchViaOverlayTrampoline(launchIntent: Intent, displayOptions: Bundle? = null): Boolean {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_ALERT

        val params = WindowManager.LayoutParams(
            0, 0, overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        val view = View(this)
        return try {
            wm.addView(view, params)
            startActivity(launchIntent, displayOptions)
            AppLog.i("Overlay trampoline: startActivity succeeded")
            true
        } catch (e: Exception) {
            AppLog.e("Overlay trampoline failed: ${e.message}")
            false
        } finally {
            try { wm.removeView(view) } catch (_: Exception) {}
        }
    }

    private fun launchViaFullScreenIntent(launchSource: String) {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_LAUNCH_SOURCE, launchSource)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val fullScreenPi = PendingIntent.getActivity(this, 200, launchIntent, piFlags)

        val notification = NotificationCompat.Builder(this, App.bootStartChannel)
            .setSmallIcon(R.drawable.ic_stat_aa)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_service_running))
            .setFullScreenIntent(fullScreenPi, true)
            .setContentIntent(fullScreenPi)
            .setAutoCancel(true)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(BOOT_START_NOTIFICATION_ID, notification)

        // Dismiss the boot notification after a short delay
        serviceScope.launch {
            delay(5000)
            nm.cancel(BOOT_START_NOTIFICATION_ID)
        }
    }

    // -------------------------------------------------------------------------
    // Boot-loop guard
    // -------------------------------------------------------------------------

    /**
     * Whether to skip wireless bring-up because starting it appears to be crashing the device, and
     * posts the notice explaining that if so.
     *
     * See [BootLoopPolicy]. The decision is taken from the strike count the receiver has already
     * written, so it needs nothing from the start intent and can run here in onCreate.
     */
    private fun applyBootLoopGuard(): Boolean {
        if (Settings.isWirelessPausedByBootLoop(this)) {
            AppLog.w("AapService: Wireless is still paused from an earlier boot loop. Open the app to re-enable it.")
            notifyBootLoopPause()
            return true
        }
        val strikes = Settings.getBootLoopStrikes(this)
        if (!BootLoopPolicy.shouldPauseWireless(strikes)) return false

        AppLog.w(
            "AapService: $strikes boot-started runs in a row ended before " +
                "${BootLoopPolicy.HEALTHY_RUN_MS / 1000}s. Pausing wireless bring-up — on some head units " +
                "the WiFi stack takes the whole system down when a phone joins, and auto-start then " +
                "repeats it forever."
        )
        Settings.setWirelessPausedByBootLoop(this, true)
        notifyBootLoopPause()
        return true
    }

    /**
     * Clears the strikes once this run has lasted long enough to count as healthy.
     *
     * Deliberately time-based rather than hung off a successful connection: on the head unit this
     * guard was written for, one cycle reached a complete projection session with audio playing and
     * the system died anyway, so a connection-based signal would reset the count every pass.
     */
    private fun scheduleBootLoopStrikeClear() {
        if (Settings.getBootLoopStrikes(this) == 0) return
        serviceScope.launch {
            delay(BootLoopPolicy.HEALTHY_RUN_MS)
            AppLog.i("AapService: This run has lasted ${BootLoopPolicy.HEALTHY_RUN_MS / 1000}s. Clearing the boot-loop strikes.")
            Settings.setBootLoopStrikes(this@AapService, 0)
        }
    }

    /**
     * Tells the user wireless was left off and what to do about it. Names the WiFi Direct join when
     * that is the configuration, because on the units this happens to, switching the Native AA
     * transport to the head unit's own hotspot avoids the P2P path altogether.
     */
    private fun notifyBootLoopPause() {
        val settings = App.provide(this).settings
        val onNativeWifiDirect = settings.wifiConnectionMode == WifiLauncherMode.NATIVE &&
            settings.nativeApStrategy == NativeStrategy.WIFI_DIRECT
        val text = getString(
            if (onNativeWifiDirect) R.string.boot_loop_paused_native_wifi_direct
            else R.string.boot_loop_paused_generic
        )

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_LAUNCH_SOURCE, "Boot-loop guard")
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val pi = PendingIntent.getActivity(this, 201, launchIntent, piFlags)

        val notification = NotificationCompat.Builder(this, App.bootStartChannel)
            .setSmallIcon(R.drawable.ic_stat_aa)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentTitle(getString(R.string.boot_loop_paused_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        try {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(BOOT_LOOP_NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            AppLog.w("AapService: Could not post the boot-loop notice: ${e.message}")
        }
    }

    // -------------------------------------------------------------------------
    // Companion
    // -------------------------------------------------------------------------

    companion object {
        private const val CAR_MODE_OWNER_PREFS = "car_mode_owner"
        private const val CAR_MODE_HELD_KEY = "car-mode-held"

        @Volatile
        var instance: AapService? = null
            private set

        /** Apply the wireless part of Save before its caller starts audio retirement/reconnect. */
        @androidx.annotation.MainThread
        internal fun applyWirelessSettings(context: Context, startWireless: Boolean, turnWifiOffNow: Boolean = false) {
            // Every change of mode or transport comes through here, so Wi-Fi is settled here.
            HotspotWifiOff.settle(context, "wireless settings", turnOffNow = turnWifiOffNow)
            val service = instance
            if (service != null) {
                // A queued service Intent can arrive after legacy Self has reopened its listener.
                // Both settings UI and service lifecycle run on Main, so finish this stop/rearm
                // inline before applyAudioSettings is allowed to launch the replacement session.
                if (startWireless) service.startWirelessForSettings()
                else service.stopWirelessForCommand(fromSettings = true)
            } else {
                context.startService(Intent(context, AapService::class.java).apply {
                    action = if (startWireless) ACTION_START_WIRELESS else ACTION_STOP_WIRELESS
                    putExtra(EXTRA_SETTINGS_REARM, true)
                })
            }
        }

        /**
         * If set to `true`, the service will call [System.exit] at the very end of [onDestroy].
         * This is used by `killOnDisconnect` to ensure all cleanup (like Car Mode) completes
         * before the process dies.
         */
        var killProcessOnDestroy: Boolean = false

        /**
         * Set by the user's stop, so onDestroy removes the Native group instead of keeping it. A
         * kill-on-disconnect stops the service without onStartCommand, so CommManager sets it too.
         */
        @Volatile
        var destroyIsUserStop: Boolean = false

        val wifiDirectName = MutableStateFlow<String?>(null)

        /**
         * Emits `true` while a WiFi NSD scan is in progress.
         * Observed by `HomeFragment` via a lifecycle-aware flow collector.
         */
        val scanningState = MutableStateFlow(false)

        private const val BOOT_START_NOTIFICATION_ID = 42
        private const val BOOT_LAUNCH_SOURCE = "Boot auto-start"
        private const val BOOT_LOOP_NOTIFICATION_ID = 43
        private const val PROJECTION_LAUNCH_NOTIFICATION_ID = 43

        // Service action strings used with startService() and sendBroadcast()
        const val EXTRA_SELF_MODE_VPN = "self_mode_needs_dummy_vpn"
        const val ACTION_START_SELF_MODE           = "com.andrerinas.openheadunit.ACTION_START_SELF_MODE"
        const val ACTION_STOP_SELF_MODE            = "com.andrerinas.openheadunit.ACTION_STOP_SELF_MODE"
        const val ACTION_START_WIRELESS            = "com.andrerinas.openheadunit.ACTION_START_WIRELESS"
        const val ACTION_BT_AUTO_START              = "com.andrerinas.openheadunit.ACTION_BT_AUTO_START"
        const val ACTION_START_WIRELESS_SCAN       = "com.andrerinas.openheadunit.ACTION_START_WIRELESS_SCAN"
        const val ACTION_STOP_WIRELESS             = "com.andrerinas.openheadunit.ACTION_STOP_WIRELESS"
        const val ACTION_CANCEL_WIRELESS           = "com.andrerinas.openheadunit.ACTION_CANCEL_WIRELESS"
        const val ACTION_ROTATE_WIFI_DIRECT_IDENTITY = "com.andrerinas.openheadunit.ACTION_ROTATE_WIFI_DIRECT_IDENTITY"
        const val ACTION_NATIVE_AA_POKE            = "com.andrerinas.openheadunit.ACTION_NATIVE_AA_POKE"
        const val ACTION_NATIVE_AA_SWITCH_DEVICE   = "com.andrerinas.openheadunit.ACTION_NATIVE_AA_SWITCH_DEVICE"
        const val ACTION_END_SESSION_STAY_ARMED    = "com.andrerinas.openheadunit.ACTION_END_SESSION_STAY_ARMED"
        const val ACTION_NATIVE_AA_CANCEL_POKE      = "com.andrerinas.openheadunit.ACTION_NATIVE_AA_CANCEL_POKE"
        const val EXTRA_DEFER_CARPLAY               = "defer_carplay"
        /** Set once the home has checked whether to ask for the driver, so no prompt is still to come. */
        @Volatile var driverPromptChecked = false
        /** The home's check ran and put nothing on screen, so no start waits for a prompt. */
        @Volatile var driverPromptNotComing = false

        fun noDriverPrompt() {
            driverPromptNotComing = true
            instance?.carPlayWirelessManagerIfMade?.releaseStartPromptHold()
        }

        const val ACTION_NATIVE_AA_PROMPT_SHOWN     = "com.andrerinas.openheadunit.ACTION_NATIVE_AA_PROMPT_SHOWN"
        const val ACTION_NATIVE_AA_PROMPT_DISMISSED = "com.andrerinas.openheadunit.ACTION_NATIVE_AA_PROMPT_DISMISSED"
        const val ACTION_NEARBY_CONNECT             = "com.andrerinas.openheadunit.ACTION_NEARBY_CONNECT"
        const val ACTION_CHECK_USB                 = "com.andrerinas.openheadunit.ACTION_CHECK_USB"
        const val ACTION_STOP_SERVICE              = "com.andrerinas.openheadunit.aap.action.STOP_SERVICE"
        const val ACTION_DISCONNECT                = "com.andrerinas.openheadunit.ACTION_DISCONNECT"
        const val ACTION_REQUEST_NIGHT_MODE_UPDATE = "com.andrerinas.openheadunit.aap.action.REQUEST_NIGHT_MODE_UPDATE"
        const val ACTION_NIGHT_MODE_CHANGED      = "com.andrerinas.openheadunit.ACTION_NIGHT_MODE_CHANGED"
        const val ACTION_ORIENTATION_CHANGED     = "com.andrerinas.openheadunit.ACTION_ORIENTATION_CHANGED"
        const val ACTION_REFRESH_SENSORS         = "com.andrerinas.openheadunit.aap.action.REFRESH_SENSORS"
        const val ACTION_RESTART_AUDIO           = "com.andrerinas.openheadunit.aap.action.RESTART_AUDIO"
        const val ACTION_RAISE_PROJECTION        = "com.andrerinas.openheadunit.aap.action.RAISE_PROJECTION"
        const val ACTION_TURN_SCREEN_ON          = "com.andrerinas.openheadunit.aap.action.TURN_SCREEN_ON"
        private const val EXTERNAL_POWER_STAND_DOWN = "external-power disconnect"
        private const val EXTERNAL_POWER_HOLD_MARGIN_MS = 30_000L
        private const val EXTERNAL_POWER_STEP_MS = 5_000L

        /** Every action [onStartCommand] has a branch for; an automation relay outside it is dropped silently. */
        val HANDLED_START_ACTIONS: Set<String> = setOf(
            ACTION_STOP_SERVICE, ACTION_DISCONNECT, ACTION_STOP_WIRELESS, ACTION_CANCEL_WIRELESS,
            ACTION_START_WIRELESS_SCAN, ACTION_END_SESSION_STAY_ARMED, ACTION_NATIVE_AA_CANCEL_POKE,
            ACTION_RESTART_AUDIO, ACTION_REFRESH_SENSORS, ACTION_RAISE_PROJECTION,
            ACTION_TURN_SCREEN_ON,
        )
        /**
         * Sent after the caller has already invoked [CommManager.connect(socket)].
         * The [observeConnectionState] flow observer handles the result — [onStartCommand]
         * does nothing for this action.
         */
        const val ACTION_CONNECT_SOCKET            = "com.andrerinas.openheadunit.ACTION_CONNECT_SOCKET"

        /** Delay before retrying USB connection after an unexpected disconnect. */
        private const val USB_RECONNECT_DELAY_MS = 3000L

        /** How often the USB deferral re-asks; well inside its own budget. */
        private const val USB_DEFERRAL_RECHECK_MS = 1_000L

        /**
         * `NetworkCallback.onAvailable` fires per network and again on re-validation, so a
         * single join can produce several. One discovery kick per join is what is wanted.
         */
        private const val NETWORK_AVAILABLE_DEBOUNCE_MS = 1000L

        /** How close a power loss and a screen-off must be to read as one car being switched off. */
        internal const val ACC_POWER_LOSS_CORROBORATION_WINDOW_MS = 5_000L

        /** The ACC-off counterparts of the ACC-on intents this service already listens for. */
        private val ACC_OFF_ACTIONS = setOf(
            "com.fyt.boot.ACCOFF",
            "com.glsx.boot.ACCOFF",
            "com.cayboy.action.ACC_OFF",
            "com.carboy.action.ACC_OFF",
            "xy.android.acc.off",
            "android.intent.action.ACTION_MT_COMMAND_SLEEP_IN",
            "autochips.intent.action.QB_POWEROFF",
            "com.syu.canbus.action.ACC_OFF",
            "com.ts.car.acc_off",
            "com.microntek.acc_off",
            "com.microntek.boot.ACCOFF",
            "android.intent.action.QUICKBOOT_POWEROFF",
            "com.htc.intent.action.QUICKBOOT_POWEROFF"
        )


        /**
         * How long a link-loss teardown may take. The interface is already on its way down and the
         * broadcast is holding the system up, so this is a budget rather than a target: the
         * ByeBye and the socket close together take well under 200 ms when the link still works,
         * and when it does not there is nothing to wait for.
         */
        private const val LINK_LOSS_TEARDOWN_BUDGET_MS = 1500L

        /** Cooldown period after user-initiated exit. During this window, the WirelessServer
         *  rejects incoming connections to prevent the phone from instantly reconnecting. */
        private const val USER_EXIT_COOLDOWN_MS = 5000L

        /** Screen-off duration (ms) above which SCREEN_ON is treated as a hibernate wake.
         *  60 seconds filters out normal screen timeouts while catching any hibernate/quick boot. */
        private const val HIBERNATE_WAKE_THRESHOLD_MS = 60_000L

        /**
         * True while the live session was asked for with no_ui and nothing has raised the projection
         * since. The phone's own video setup asks for the screen through [ProjectionActivityRequest];
         * while this is set that request is not followed, or the session would raise itself after all.
         */
        @Volatile var screenlessSession = false
            private set

        /** Ask for the session without raising the projection. See [suppressNextProjectionRaise]. */
        const val EXTRA_NO_UI = "no_ui"
        /** Wireless configuration refresh from Save, rather than an explicit stop request. */
        const val EXTRA_SETTINGS_REARM = "settings_rearm"
        /** On [ACTION_CHECK_USB]: the user asked by hand, which lifts the status pill's X. */
        const val EXTRA_USER_REQUESTED = "user_requested"
        /** On [ACTION_CHECK_USB]: the USB automation verb sets it; a generic connect does not. */
        const val EXTRA_USB_NAMED = "usb_named"
        /** On [ACTION_CHECK_USB]: [USB_TRIGGER_PLUG_IN] when the attach screen handed a plug-in on. */
        const val EXTRA_USB_TRIGGER = "usb_trigger"
        const val USB_TRIGGER_PLUG_IN = "plug_in"
        /** On [ACTION_CANCEL_WIRELESS]: the X was pressed on a USB attempt, read before it disconnected. */
        const val EXTRA_USB_ATTEMPT = "usb_attempt"
        /** On [ACTION_BT_AUTO_START]: the receiver did not raise the home screen over settings. */
        const val EXTRA_UI_HELD = "ui_held"
        const val EXTRA_MAC = "extra_mac"
        const val EXTRA_EXPLICIT_PICK = "extra_explicit_pick"
        /** A pick the selector did not name (the WiFi button, a task): wake it as a pick, but do not learn it before SSL. */
        const val EXTRA_PICK_FROM_PLAN = "extra_pick_from_plan"
        const val EXTRA_DEVICE_NAME = "extra_device_name"
        const val EXTRA_BY_COMMAND = "extra_by_command"
        const val EXTRA_ENDPOINT_ID = "extra_endpoint_id"
    }
}
