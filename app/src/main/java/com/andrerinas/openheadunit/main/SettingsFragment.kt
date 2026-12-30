package com.andrerinas.openheadunit.main

import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLink
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctServiceObserver
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as SystemSettings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.content.ClipData
import android.content.ClipboardManager
import com.andrerinas.openheadunit.aap.protocol.messages.BluetoothAnnouncePolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding.SudingProbe
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zbt.ZbtDiscovery
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketProbe
import com.andrerinas.openheadunit.utils.OemAppManager
import com.andrerinas.openheadunit.utils.CarLauncherManager
import com.andrerinas.openheadunit.utils.OnboardingLauncherPolicy
import com.andrerinas.openheadunit.utils.UpdateChecker
import com.andrerinas.openheadunit.utils.UpdateLinkPolicy
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32.Esp32RelaySession
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.esp32.Esp32RelayStore
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.CredentialField
import com.andrerinas.openheadunit.connection.wifi.scan.ScanSourceProbe
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOff
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOffPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.LocalHotspotPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeAaWakeDamagePolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zbt.ZbtProbe
import com.andrerinas.openheadunit.input.IdleRelockPolicy
import com.andrerinas.openheadunit.input.MediaKeyRoutingPolicy
import com.andrerinas.openheadunit.location.SpeedVolumePolicy
import com.andrerinas.openheadunit.connection.wifi.direct.ObservedP2pCredentials
import com.andrerinas.openheadunit.connection.wifi.direct.P2pIdentityEdit
import com.andrerinas.openheadunit.connection.wifi.direct.P2pIdentityEditPolicy
import com.andrerinas.openheadunit.connection.wifi.direct.P2pIdentityRejection
import com.andrerinas.openheadunit.connection.wifi.direct.P2pIdentityRotationPolicy
import com.andrerinas.openheadunit.connection.wifi.direct.StoredP2pIdentity
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeCredentialsPreflightPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.WakePlanPolicy
import com.andrerinas.openheadunit.aap.NativeTransport
import com.andrerinas.openheadunit.connection.wifi.FiveGhzChannelPolicy
import com.andrerinas.openheadunit.connection.wifi.direct.P2pBandPreference
import com.andrerinas.openheadunit.connection.wifi.direct.StationStandDownPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotBandPreference
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.PreflightReport
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.SoftApBssidPolicy
import com.andrerinas.openheadunit.decoder.audio.PlaybackFocusPolicy
import com.andrerinas.openheadunit.decoder.video.VideoFaultInjector
import com.andrerinas.openheadunit.decoder.video.DeviceMemoryProfile
import com.andrerinas.openheadunit.main.settings.DisplaysChoices
import com.andrerinas.openheadunit.main.settings.SettingItem
import com.andrerinas.openheadunit.main.settings.showNumericInputDialog
import com.andrerinas.openheadunit.main.settings.SettingsAdapter
import com.andrerinas.openheadunit.main.settings.confirmRemoveScreenOffGrant
import com.andrerinas.openheadunit.main.settings.requestScreenOffGrant
import com.andrerinas.openheadunit.main.settings.SettingsCategory
import com.andrerinas.openheadunit.main.settings.SettingsFilterPolicy
import com.andrerinas.openheadunit.main.settings.SettingsHeaderController
import com.andrerinas.openheadunit.main.settings.SettingsLayoutPolicy
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ScreenPower
import com.andrerinas.openheadunit.utils.AppPermissions
import com.andrerinas.openheadunit.utils.AppThemeManager
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.view.PerformanceOverlayField
import com.andrerinas.openheadunit.view.PerformanceOverlayPolicy
import com.andrerinas.openheadunit.utils.LocaleHelper
import com.andrerinas.openheadunit.BuildConfig
import com.andrerinas.openheadunit.utils.LogExporter
import com.andrerinas.openheadunit.utils.SettingsBackupManager
import com.andrerinas.openheadunit.utils.SettingsRestoreHandler
import com.andrerinas.openheadunit.utils.ToastUtils
import com.andrerinas.openheadunit.utils.NavigationShareControl
import com.andrerinas.openheadunit.utils.ReportStoppedControl
import com.andrerinas.openheadunit.utils.VpnControl
import com.andrerinas.openheadunit.utils.DialogUtils
import com.andrerinas.openheadunit.utils.ProjectionSetupQrDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.activity.result.contract.ActivityResultContracts
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityFile
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityImport
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeAvailability
import com.andrerinas.openheadunit.connection.carplaynative.CarPlaySignerPolicy
import com.andrerinas.openheadunit.connection.carplaynative.CarPlaySigners
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipFile
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipSearch
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.StartTrigger
import android.content.pm.PackageManager
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeAaHandshakeManager
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.ExternalBtTransportPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeCredentialsPreflight
import com.andrerinas.openheadunit.utils.BluetoothHelper
import com.andrerinas.openheadunit.utils.ExternalBtPolicy
import androidx.lifecycle.lifecycleScope
import com.andrerinas.openheadunit.utils.WifiStackRecovery
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.andrerinas.openheadunit.connection.wifi.modes.helper.HelperStrategy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.HeadunitServerNetwork
import com.andrerinas.openheadunit.connection.wifi.WirelessRearmPolicy
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsFragment : Fragment() {
    private lateinit var settings: Settings

    /** The in-flight credentials pre-flight, so a second one replaces it rather than racing it. */
    private var preflightJob: Job? = null
    private lateinit var settingsRecyclerView: RecyclerView
    private lateinit var settingsAdapter: SettingsAdapter
    // Back, title, Basic/Advanced, search, reset, save and the category rail or chips.
    private var header: SettingsHeaderController? = null

    // Search state; the tab state is saved at once in settings.isAdvancedSettingsActive.
    private var searchQuery: String = ""
    // The complete, unfiltered list built by updateSettingsList(); rendering filters this.
    private var fullSettingsList: List<SettingItem> = emptyList()

    // Curated everyday options shown in the Basic tab. Advanced shows everything.
    // Wireless items here only appear in Basic when the user connects wirelessly (see filterSettings).
    private val basicSettingIds = setOf(
        // General
        "autoOptimize", "projectionPlatform", "connectionMode", "appLanguage", "listenForUsbDevices", "autoRequestUsbPermission", "usbWirelessDongle",
        // Apple CarPlay
        "carPlayBoxEnabled", "carPlayNativeEnabled", "carPlayNativeStatus", "carPlayIdentityImport", "carPlayBluetoothAddress",
        "carPlayWirelessLink", "carPlayNetworkSsid", "carPlayNetworkPassword",
        // Wireless (shown in Basic only when WiFi is among the selected connection modes).
        // The hotspot entries come along with the transport choice: they only render once Hotspot
        // is picked, and on a device that will not let an app read its hotspot configuration the
        // manual name is the only way to finish setting the route up.
        "wifiConnectionMode",
        // Headunit Server (Auto) only. Which network the two share is the one thing a user on the
        // phone's hotspot has to say for the unit to wait for it, and it decides nothing else.
        "headunitServerNetwork", "headunitServerAutoWifiScan",
        "nativeApTransport", "useSystemHotspot", "hotspotWifiOff", "hotspotBand",
        // The WiFi Direct band, for the same reason as the hotspot one beside it: it is the first
        // thing to try when a wireless session connects and shows no picture, and a user sent to
        // Advanced to find it is a user who never finds it.
        "wifiDirectBand",
        // And the channel within the band, which is the same kind of first thing to try: a
        // network on a channel the phone's regulatory domain forbids is one it never lists.
        "fiveGhzChannel",
        "hotspotSsidOverride", "hotspotPasswordOverride",
        // "What is my head unit's WiFi password" is an everyday question, not an Advanced one.
        "wifiDirectLastNetwork", "wifiDirectGroupIdentity",
        // Which phone Native AA wakes: the first thing to set when two phones share the car.
        "nativePhones", "nativeOnlyListedPhones",
        // Which Bluetooth the phone pairs with, and the ESP32 relay page it leads to once chosen.
        "bluetoothLink", "Esp32Relay",
        "hotspotInterfaceOverride",
        // Dark mode
        "darkModeSettings",
        // Automation
        "autoStartSettings", "autoConnectSettings", "enableCarLauncher",
        // Navigation
        "gpsNavigation",
        // Graphic
        "resolution", "dpiPixelDensity", "viewMode", "screenOrientation", "displays",
        "startInFullscreenMode",
        // Theming
        "loadingScreen", "customization",
        // Video
        "videoCodec", "fpsLimit",
        // Input
        "keymap",
        // Audio
        "enableAudioSink", "audioStreamSettings", "audioMatchingMode", "audioMatchingModeHint", "useAAudioOutput", "micSettings", "audioVolumeOffsets",
        // Info
        "version", "about", "support"
    )

    // Local state to hold changes before saving
    private val pending = SettingsPendingCopy()
    /** The ESP32 relay keeps its own store, so its master switch is held here until Save. */
    private var pendingEsp32RelayEnabled: Boolean? = null
    private var pendingUseGps by pending::useGps
    private var pendingShowNavigationNotifications by pending::showNavigationNotifications
    private var pendingNavigationUpdateSharePackages by pending::navigationUpdateSharePackages
    private var pendingSyncMediaSessionAaMetadata by pending::syncMediaSessionAaMetadata
    private var pendingAutoResumePlaybackOnReconnect by pending::autoResumePlaybackOnReconnect
    private var pendingResolution by pending::resolution
    private var pendingDpi by pending::dpi
    private var pendingPixelAspectRatioE4 by pending::pixelAspectRatioE4
    private var pendingStaticBSSID by pending::staticBSSID
    private var pendingStaticP2pBSSID by pending::staticP2pBSSID
    private var pendingFullscreenMode by pending::fullscreenMode
    private var pendingViewMode by pending::viewMode
    private var pendingForceSoftware by pending::forceSoftware
    private var pendingSoftwareVideoDecoder by pending::softwareVideoDecoder
    private var pendingVideoCodec by pending::videoCodec
    private var pendingGalCompatibilityMode by pending::galCompatibilityMode
    private var pendingFpsLimit by pending::fpsLimit
    private var pendingBluetoothAddress by pending::bluetoothAddress
    private var pendingBluetoothAnnounceSkip by pending::bluetoothAnnounceSkip
    private var pendingEnableAudioSink by pending::enableAudioSink
    private var pendingMapsAudioOnly by pending::mapsAudioOnly
    private var pendingStaticAudioFocus by pending::staticAudioFocus
    private var pendingPlaybackFocusMode by pending::playbackFocusMode
    private var pendingUseAacAudio by pending::useAacAudio
    private var pendingUseAAudioOutput by pending::useAAudioOutput
    private var pendingAttachHwDspEqualizer by pending::attachHwDspEqualizer
    private var pendingMicInputSource by pending::micInputSource
    private var pendingEnableRotary by pending::enableRotary
    private var pendingMediaKeyRouting by pending::mediaKeyRouting
    private var pendingVolumeKeysToPhone by pending::volumeKeysToPhone
    private var pendingSpeedVolumeMode by pending::speedVolumeMode
    private var pendingAudioLatencyMultiplier by pending::audioLatencyMultiplier
    private var pendingAudioTimeCorrectionMode by pending::audioMatchingMode
    private var pendingUseLibusb by pending::useLibusb
    private var pendingListenForUsbDevices by pending::listenForUsbDevices
    private var pendingAutoRequestUsbPermission by pending::autoRequestUsbPermission
    private var pendingUsbWirelessDongle by pending::usbWirelessDongle
    private var pendingAudioQueueCapacity by pending::audioQueueCapacity
    private var pendingShowToastMessages by pending::showToastMessages
    private var pendingScreenOrientation by pending::screenOrientation
    private var pendingAppLanguage by pending::appLanguage
    private var pendingAutoRestartWifi by pending::autoRestartWifi
    private var pendingNarrowBandProfileCap by pending::narrowBandProfileCap
    private var pendingDebugVideoLowLatency by pending::debugVideoLowLatency
    private var pendingAllowExternalConfiguration by pending::allowExternalConfiguration
    private var pendingKeepDummyVpnDuringSession by pending::keepDummyVpnDuringSession
    private var pendingCarPlayBoxEnabled by pending::carPlayBoxEnabled
    private var pendingCarPlayNativeEnabled by pending::carPlayNativeEnabled
    private var pendingCarPlayWirelessLink by pending::carPlayWirelessLink
    private var pendingCarPlayNetworkSsid by pending::carPlayNetworkSsid
    private var pendingCarPlayNetworkPassword by pending::carPlayNetworkPassword

    private var pendingWifiConnectionMode by pending::wifiConnectionMode
    private var pendingHelperConnectionStrategy by pending::helperConnectionStrategy
    private var pendingAutoEnableHotspot by pending::autoEnableHotspot
    private var pendingUseSystemHotspot by pending::useSystemHotspot
    private var pendingHotspotWifiOff by pending::hotspotWifiOff
    private var pendingHeadunitServerNetwork by pending::headunitServerNetwork
    private var pendingHeadunitServerAutoWifiScan by pending::headunitServerAutoWifiScan
    private var pendingWaitForWifi by pending::waitForWifi
    private var pendingWaitForWifiTimeout by pending::waitForWifiTimeout
    private var pendingBluetoothManagerServiceName by pending::bluetoothManagerServiceName
    private var pendingNativeAaIgnoreExternalBt by pending::nativeAaIgnoreExternalBt
    private var pendingNativeAaEnableBluetooth by pending::nativeAaEnableBluetooth
    private var pendingExternalBtZbtTransport by pending::externalBtZbtTransport
    private var pendingExternalBtBlinkTransport by pending::externalBtBlinkTransport
    private var pendingExternalBtZjSocketTransport by pending::externalBtZjSocketTransport
    private var pendingExternalBtSudingTransport by pending::externalBtSudingTransport

    // The probe's verdict is not a pending setting: it changes nothing and there is nothing to
    // save. It lives in the companion object with the job that produces it. This one is
    // per-view, because it is the thing that repaints the row.
    private var zbtProbeFollowJob: Job? = null
    /** Resolves which external-BT route the Native AA dialog should describe. Cancelled on exit. */
    private var externalBtRouteJob: Job? = null
    private var pendingNativeApTransport by pending::nativeApTransport
    private var pendingNativeDriverSelectionMode by pending::nativeDriverSelectionMode
    private var pendingNativeDriverSelectionTimeout by pending::nativeDriverSelectionTimeout
    private var pendingNativePhonesList by pending::nativePhonesList
    private var pendingNativeOnlyListedPhones by pending::nativeOnlyListedPhones
    private var pendingWifiDirectBand by pending::wifiDirectBand
    private var pendingWifiDirectStableIdentity by pending::wifiDirectStableIdentity
    // The pair and its provenance move together; null on the second means neither was edited,
    // which is the only way null on the first can mean "back to a pair the app draws".
    private var pendingWifiDirectGroupIdentity by pending::wifiDirectGroupIdentity
    private var pendingWifiDirectIdentityUserSet by pending::wifiDirectIdentityUserSet
    private var pendingStationStandDownMode by pending::stationStandDownMode
    private var pendingHotspotBand by pending::hotspotBand
    private var pendingFiveGhzChannel by pending::fiveGhzChannel
    private var pendingHotspotSsid by pending::hotspotSsid
    private var pendingHotspotPassword by pending::hotspotPassword
    private var pendingHotspotInterface by pending::hotspotInterface

    private var pendingEnableCarLauncher by pending::enableCarLauncher
    private var pendingEnableFloatingButton by pending::enableFloatingButton
    private var pendingFloatingButtonConnectionStatusMode by pending::floatingButtonConnectionStatusMode
    private var pendingFloatingButtonDisconnectedOpacityPercent by pending::floatingButtonDisconnectedOpacityPercent
    private var pendingFloatingButtonSizeDp by pending::floatingButtonSizeDp
    private var pendingFloatingButtonOpacityPercent by pending::floatingButtonOpacityPercent
    private var pendingFloatingButtonXPercent by pending::floatingButtonXPercent
    private var pendingFloatingButtonYPercent by pending::floatingButtonYPercent
    private var pendingAaExitAction by pending::aaExitAction
    private var pendingExitStopsEverything by pending::exitStopsEverything
    private var pendingVideoFitMode by pending::videoFitMode
    private var pendingHudMirroring by pending::hudMirroring

    private var pendingKillOnDisconnect by pending::killOnDisconnect
    private var pendingAutoKillOemApps by pending::autoKillOemApps
    private var pendingRaiseProjectionDuringCall by pending::raiseProjectionDuringCall
    private var pendingKeepCallsOnPhone by pending::keepCallsOnPhone
    private var pendingShowOverLockScreen by pending::showOverLockScreen
    private var pendingNightOverlayWhileLocked by pending::nightOverlayWhileLocked
    private var pendingLockedGestures by pending::lockedGestures
    private var pendingRelockIdleSeconds by pending::relockIdleSeconds

    // Custom Insets
    private var pendingInsetLeft by pending::insetLeft
    private var pendingInsetTop by pending::insetTop
    private var pendingInsetRight by pending::insetRight
    private var pendingInsetBottom by pending::insetBottom



    private var pendingMediaVolumeOffset by pending::mediaVolumeOffset
    private var pendingGuidanceVolumeOffset by pending::guidanceVolumeOffset
    private var pendingSystemVolumeOffset by pending::systemVolumeOffset

    private var pendingHideBatteryLevel by pending::hideBatteryLevel
    private var pendingHidePhoneSignal by pending::hidePhoneSignal
    private var pendingHideClock by pending::hideClock
    private var pendingHideExitButton by pending::hideExitButton

    private var requiresRestart = false
    private var requiresServiceRestart = false
    private var hasChanges = false
    private var pendingStorageAction: (() -> Unit)? = null

    // The Phones list reads the paired devices, so it needs BLUETOOTH_CONNECT on API 31+.
    private val wakeDevicePermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        if (isGranted) {
            updateSettingsList()
            showPhonesEditor()
        } else ToastUtils.showToast(requireContext(), R.string.bt_permission_denied, Toast.LENGTH_LONG, force = true)
    }

    private val wakeBluetoothEnableLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) showPhonesEditor()
    }

    private val bluetoothPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        if (isGranted) {
            handleNativeAaSelection()
        } else {
            ToastUtils.showToast(requireContext(), R.string.bt_permission_denied, Toast.LENGTH_LONG, force = true)
        }
    }

    // VpnControl.consentIntent() needs an Activity the first time and returns null forever
    // afterwards, so this dialog is the one moment a Fragment has to be involved. AapService can
    // start the VPN with no Activity once this has run. On the Play Store flavor the toggle that
    // launches this is never rendered, because VpnControl.isVpnAvailable() is false there.
    private var vpnConsentRequested = false
    private val vpnConsentLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val granted = result.resultCode == android.app.Activity.RESULT_OK
        if (vpnConsentRequested) {
            pendingKeepDummyVpnDuringSession = granted
            checkChanges()
        }
        vpnConsentRequested = false
        if (!granted && VpnControl.consentDeniedRes != 0) {
            ToastUtils.showToast(requireContext(), VpnControl.consentDeniedRes, Toast.LENGTH_LONG, force = true)
        }
        updateSettingsList()
    }

    private val homeRoleLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        CarLauncherManager.onRoleRequestResult(requireContext())
        updateSettingsList()
    }

    private val storagePermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        val action = pendingStorageAction
        pendingStorageAction = null
        if (isGranted) {
            action?.invoke()
        } else {
            ToastUtils.showToast(requireContext(), R.string.storage_permission_denied_backup, Toast.LENGTH_LONG, force = true)
        }
    }

    private val exportSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument(SettingsBackupManager.MIME_TYPE)
    ) { uri ->
        uri?.let { exportSettingsToUri(it) }
    }

    private val importSettingsLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { importSettingsFromUri(it) }
    }

    private val legacyImportSettingsLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { importSettingsFromUri(it) }
    }

    private val identityImportLauncher = registerForActivityResult(OpenAnyFiles()) { uris ->
        if (uris.isNotEmpty()) importCarPlayIdentity(uris)
    }

    private val identityGetContentLauncher = registerForActivityResult(OpenAnyFiles(forceGetContent = true)) { uris ->
        if (uris.isNotEmpty()) importCarPlayIdentity(uris)
    }

    private val identityStoragePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        openLocalCarPlayIdentityPicker()
    }

    private var mfiVerdict: MfiChipLocationPolicy.Verdict? = null
    private var carPlayIdentityValid = false
    private var carPlayNativeChecked = false
    private var carPlayNativeLoaded = false
    /** A search the user tapped for is running. */
    private var carPlayChipSearching = false

    private val androidBase64: (String) -> ByteArray = { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }

    // Re-running the onboarding wizard can change restart-sensitive display settings;
    // reload pending state and recreate on return, mirroring the old SetupWizard callback.
    private val onboardingLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (isAdded) {
            reloadPendingStateFromSettings()
            checkChanges()
            requireActivity().recreate()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_settings, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        settings = App.provide(requireContext()).settings

        // Picking this app as home clears this screen before its Save, so a held role counts as on.
        val held = CarLauncherManager.isDefaultLauncher(requireContext())
        if (OnboardingLauncherPolicy.launcherModeOnOpen(settings.enableCarLauncher, held) != settings.enableCarLauncher) {
            settings.enableCarLauncher = true
            AppLog.i("SettingsFragment: the app holds the home role, storing car launcher mode")
        }
        // Initialize local state with current values
        pending.loadFrom(settings)

        // Loading screen settings are handled in LoadingScreenFragment (saves directly)

        // Intercept system back button
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackPress()
            }
        })

        settingsAdapter = SettingsAdapter()
        settingsRecyclerView = view.findViewById(R.id.settingsRecyclerView)
        settingsRecyclerView.layoutManager = LinearLayoutManager(requireContext())
        settingsRecyclerView.adapter = settingsAdapter

        // Applied once the list is rendered (see renderSettings). Restoring it onto the still
        // empty list lost the position, so after a recreate (e.g. saving the theme) the screen
        // jumped back to the first group.
        restoredScroll = savedInstanceState?.getParcelable("recycler_scroll") ?: carriedScroll
        carriedScroll = null

        setupHeader(view)

        updateSettingsList()
        if (Build.VERSION.SDK_INT >= 26) viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl.state.collect {
                        updateSettingsList()
                    }
                }
                // Service/permission and Wi-Fi changes can leave the idle controller state
                // unchanged. Observe only while this screen is visible, without binding it.
                var previous = wifiScanSummary()
                while (isActive) {
                    delay(1_000)
                    val current = wifiScanSummary()
                    if (current != previous) {
                        previous = current
                        updateSettingsList()
                    }
                }
            }
        }

    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // While a sub-screen is open this view is destroyed; use the position kept then.
        val state = (if (view != null && ::settingsRecyclerView.isInitialized)
            settingsRecyclerView.layoutManager?.onSaveInstanceState() else null) ?: lastScroll
        state?.let {
            outState.putParcelable("recycler_scroll", it)
            carriedScroll = it
        }
    }

    private var lastScroll: android.os.Parcelable? = null

    override fun onDestroyView() {
        if (::settingsRecyclerView.isInitialized && settingsRecyclerView.childCount > 0) {
            lastScroll = settingsRecyclerView.layoutManager?.onSaveInstanceState()
        }
        super.onDestroyView()
    }

    private var restoredScroll: android.os.Parcelable? = null

    private fun reloadPendingStateFromSettings() {
        pending.loadFrom(settings)
        CarLauncherManager.syncWithSettings(requireContext(), settings.enableCarLauncher)
    }

    /**
     * Explain what the probe does, then run it off the main thread if the user agrees.
     *
     * Both modes open the vendor channel and send RequestInit, which may activate Android Auto
     * handling on the module. Watch-only skips the additional reconnect command; confirmation
     * keeps this diagnostic separate from automatic route selection.
     */
    private fun confirmAndRunZbtProbe() {
        // Same builder and theme as every other dialog here. A bare AlertDialog.Builder came up
        // unthemed on a 1024x600 unit with no reachable button, and two rounds were spent on a probe
        // that never ran. The message stays short for the same reason: a taller one pushes the
        // button bar off a 600-pixel screen.
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.zbt_probe_title)
            .setMessage(R.string.zbt_probe_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.zbt_probe_watch_only) { _, _ ->
                startZbtProbe(askModuleToReconnect = false)
            }
            .setPositiveButton(R.string.zbt_probe_wake_and_watch) { _, _ ->
                startZbtProbe(askModuleToReconnect = true)
            }
            .show()
    }

    /**
     * Start the probe, unless one is already running, and follow it on screen while it does.
     *
     * The work and the UI refresh are on deliberately different scopes. The probe outlives this
     * screen (see the companion object); the refresh must not, so it is a view-scoped loop that
     * reads the shared verdict and stops when the run does.
     */
    private fun startZbtProbe(askModuleToReconnect: Boolean) {
        if (zbtProbeJob?.isActive != true) {
            zbtProbeResult = getString(R.string.zbt_probe_running)
            zbtProbeJob = zbtProbeScope.launch {
                val verdict = try {
                    // The row shows every stage because the run lasts about two minutes. A probe
                    // showing one unchanging word for that long reads as hung.
                    ZbtProbe.run(
                        askModuleToReconnect = askModuleToReconnect,
                        onProgress = { text -> zbtProbeResult = text },
                        keepGoing = { isActive }
                    )
                } catch (e: Throwable) {
                    // Never let a probe take the settings screen down with it.
                    AppLog.e("SettingsFragment: external Bluetooth probe failed", e)
                    "Probe failed: ${e.javaClass.simpleName}"
                }
                zbtProbeResult = verdict
            }
        }
        followZbtProbe()
    }

    /** Repaint the probe's row until the run ends. Cheap, and only alive while the view is. */
    private fun followZbtProbe() {
        if (zbtProbeFollowJob?.isActive == true) return
        zbtProbeFollowJob = viewLifecycleOwner.lifecycleScope.launch {
            do {
                updateSettingsList()
                delay(500)
            } while (zbtProbeJob?.isActive == true)
            updateSettingsList()
        }
    }

    /** A listed phone by name when it is paired, else by address, so a phone that was unpaired can still be removed. */
    private fun phoneLabel(mac: String): String {
        val dev = BluetoothHelper.pairedDevicesOrEmpty(requireContext()).firstOrNull { it.address.equals(mac, ignoreCase = true) }
        return dev?.let { BluetoothDevicePicker.labelFor(it) } ?: mac
    }

    /** The ordered Phones list: a tap moves a phone to the front, "Edit phones" adds or removes. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun showPhonesEditor() {
        if (!BluetoothHelper.canReadPairedDevices(requireContext())) {
            wakeDevicePermissionLauncher.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        val phones = pendingNativePhonesList ?: settings.nativePhonesList
        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.native_phones_label)
            .setPositiveButton(R.string.native_phones_edit) { _, _ -> showPhonesPicker() }
            .setNegativeButton(android.R.string.ok, null)
        if (phones.isEmpty()) {
            builder.setMessage(R.string.native_phones_empty_message)
        } else {
            val labels = phones.mapIndexed { i, mac -> "${i + 1}. ${phoneLabel(mac)}" }.toTypedArray()
            builder.setItems(labels) { _, which ->
                pendingNativePhonesList = WakePlanPolicy.movedToFront(phones, phones[which])
                checkChanges()
                updateSettingsList()
                showPhonesEditor()
            }
        }
        builder.show()
    }

    /** Picks which paired phones are listed. Only a phone can answer the wake, so the list offers phones. */
    private fun showPhonesPicker() {
        val adapter = BluetoothHelper.getBluetoothAdapter(requireContext())
        if (adapter == null || !adapter.isEnabled) {
            if (adapter == null && BluetoothDevicePicker.showManufacturerDevices(requireContext())) return
            // A unit whose phone pairs to an external module may have no adapter to turn on.
            if (BluetoothHelper.externalBtEvidence != null) {
                ToastUtils.showToast(requireContext(), getString(R.string.bt_external_module_no_picker), Toast.LENGTH_LONG, force = true)
                return
            }
            wakeBluetoothEnableLauncher.launch(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        val phones = pendingNativePhonesList ?: settings.nativePhonesList
        BluetoothDevicePicker.show(requireContext(), R.string.native_phones_label, phones.toSet(), { device ->
            BluetoothHelper.isLikelyPhone(
                device, settings.nativePhonesList, settings.nativeProvenPhones, requireContext()
            )
        }) { chosen ->
            pendingNativePhonesList = WakePlanPolicy.edited(phones, chosen)
            checkChanges()
            updateSettingsList()
            showPhonesEditor()
        }
    }

    private fun handleBackPress() {
        if (header?.handleBack() == true) return
        if (hasChanges) {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.unsaved_changes)
                .setMessage(R.string.unsaved_changes_message)
                .setPositiveButton(R.string.discard) { _, _ ->
                    navigateBack()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            navigateBack()
        }
    }

    /**
     * For a row that opens a page which saves at once: the return rebuilds this list from settings,
     * so ask before unsaved edits here are lost.
     */
    private fun confirmDiscardThen(open: () -> Unit) {
        if (hasChanges) MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.unsaved_changes)
            .setMessage(R.string.unsaved_changes_message)
            .setPositiveButton(R.string.discard) { _, _ -> open() }
            .setNegativeButton(R.string.cancel, null)
            .show()
        else open()
    }

    private fun navigateBack() {
        try {
            val navController = findNavController()
            if (!navController.navigateUp()) {
                requireActivity().finish()
            }
        } catch (e: Exception) {
            requireActivity().finish()
        }
    }

    private fun updateSaveButtonState() {
        header?.setSaveState(enabled = hasChanges, needsReconnect = requiresRestart)
    }

    private fun saveSettings() {
        checkChanges()
        var audioSessionEnded = false
        val languageChanged = pendingAppLanguage != settings.appLanguage

        pendingUseGps?.let { if (it != settings.useGpsForNavigation) settings.useGpsForNavigation = it }
        pendingShowNavigationNotifications?.let { if (it != settings.showNavigationNotifications) settings.showNavigationNotifications = it }
        pendingNavigationUpdateSharePackages?.let { if (it != settings.navigationUpdateSharePackages) settings.navigationUpdateSharePackages = it }
        pendingSyncMediaSessionAaMetadata?.let { if (it != settings.syncMediaSessionWithAaMetadata) settings.syncMediaSessionWithAaMetadata = it }
        pendingAutoResumePlaybackOnReconnect?.let { if (it != settings.autoResumePlaybackOnReconnect) settings.autoResumePlaybackOnReconnect = it }
        // The way back from a link the app measured as too slow: it lowered the profile after three
        // sessions that rendered nothing, and nothing else retires that, because the cap is what
        // makes the next session render. See VideoStarvationPolicy.shouldCap.
        val videoProfileChanged =
            (pendingResolution != null && pendingResolution != settings.resolutionId) ||
                (pendingFpsLimit != null && pendingFpsLimit != settings.fpsLimit)
        if (videoProfileChanged) {
            settings.videoProfileStarvationCapStored = false
            if (settings.videoProfileStarvationCapLinks.isNotEmpty()) settings.videoProfileStarvationCapLinks = emptySet()
        }
        pendingResolution?.let { if (it != settings.resolutionId) settings.resolutionId = it }
        pendingDpi?.let { if (it != settings.dpiPixelDensity) settings.dpiPixelDensity = it }
        pendingPixelAspectRatioE4?.let { if (it != settings.pixelAspectRatioE4) settings.pixelAspectRatioE4 = it }
        pendingStaticBSSID?.let { if (it != settings.staticBSSID) settings.staticBSSID = it }
        pendingStaticP2pBSSID?.let { if (it != settings.staticP2pBSSID) settings.staticP2pBSSID = it }
        pendingFullscreenMode?.let { if (it != settings.fullscreenMode) settings.fullscreenMode = it }
        val oldViewMode = settings.viewMode
        pendingViewMode?.let { if (it != settings.viewMode) settings.viewMode = it }
        pendingForceSoftware?.let { if (it != settings.forceSoftwareDecoding) settings.forceSoftwareDecoding = it }
        pendingSoftwareVideoDecoder?.let { if (it != settings.softwareVideoDecoder) settings.softwareVideoDecoder = it }
        pendingVideoCodec?.let { if (it != settings.videoCodec) settings.videoCodec = it }
        pendingGalCompatibilityMode?.let { if (it != settings.galCompatibilityMode) settings.galCompatibilityMode = it }
        pendingFpsLimit?.let { if (it != settings.fpsLimit) settings.fpsLimit = it }
        pendingBluetoothAddress?.let { if (it != settings.bluetoothAddress) settings.bluetoothAddress = it }
        pendingBluetoothAnnounceSkip?.let {
            if (it != BluetoothAnnouncePolicy.isSkip(settings.bluetoothAnnounceMode)) {
                settings.bluetoothAnnounceMode = BluetoothAnnouncePolicy.storedValue(it)
            }
        }
        pendingEnableAudioSink?.let { if (it != settings.enableAudioSink) settings.enableAudioSink = it }
        pendingMapsAudioOnly?.let { if (it != settings.mapsAudioOnly) settings.mapsAudioOnly = it }
        pendingStaticAudioFocus?.let { if (it != settings.staticAudioFocus) settings.staticAudioFocus = it }
        // Re-picking the focus mode is the way back from a wrong verdict: AUTO learns that taking
        // system audio focus stops the phone's own playback and then stops asking for it, and two
        // tracks that happened to end quickly can teach it that wrongly.
        val focusModeChanged = pendingPlaybackFocusMode != null && pendingPlaybackFocusMode != settings.playbackFocusMode
        pendingPlaybackFocusMode?.let { if (it != settings.playbackFocusMode) settings.playbackFocusMode = it }
        if (focusModeChanged) settings.playbackFocusSelfDefeating = false
        pendingUseAacAudio?.let { if (it != settings.useAacAudio) settings.useAacAudio = it }
        pendingUseAAudioOutput?.let { if (it != settings.useAAudioOutput) settings.useAAudioOutput = it }
        pendingAttachHwDspEqualizer?.let { if (it != settings.attachHwDspEqualizer) settings.attachHwDspEqualizer = it }
        pendingMicInputSource?.let { if (it != settings.micInputSource) settings.micInputSource = it }
        pendingEnableRotary?.let { if (it != settings.enableRotary) settings.enableRotary = it }
        pendingMediaKeyRouting?.let { if (it != settings.mediaKeyRouting) settings.mediaKeyRouting = it }
        pendingVolumeKeysToPhone?.let { if (it != settings.volumeKeysToPhone) settings.volumeKeysToPhone = it }
        pendingSpeedVolumeMode?.let { if (it != settings.speedVolumeMode) settings.speedVolumeMode = it }
        pendingAudioLatencyMultiplier?.let { if (it != settings.audioLatencyMultiplier) settings.audioLatencyMultiplier = it }
        pendingAudioTimeCorrectionMode?.let { if (it != settings.audioMatchingMode) settings.audioMatchingMode = it }
        pendingAudioQueueCapacity?.let { if (it != settings.audioQueueCapacity) settings.audioQueueCapacity = it }
        pendingShowToastMessages?.let { if (it != settings.showToastMessages) settings.showToastMessages = it }
        pendingScreenOrientation?.let { if (it != settings.screenOrientation) settings.screenOrientation = it }

        pendingMediaVolumeOffset?.let { if (it != settings.mediaVolumeOffset) settings.mediaVolumeOffset = it }
        pendingGuidanceVolumeOffset?.let { if (it != settings.guidanceVolumeOffset) settings.guidanceVolumeOffset = it }
        pendingSystemVolumeOffset?.let { if (it != settings.systemVolumeOffset) settings.systemVolumeOffset = it }


        pendingAppLanguage?.let { if (it != settings.appLanguage) settings.appLanguage = it }

        val hudMirroringChanged = pendingHudMirroring != null && pendingHudMirroring != settings.hudMirroring

        pendingEnableCarLauncher?.let {
            if (it != settings.enableCarLauncher) settings.enableCarLauncher = it
            CarLauncherManager.setLauncherEnabled(requireContext(), it)
        }
        pendingEnableFloatingButton?.let { if (it != settings.enableFloatingButton) settings.enableFloatingButton = it }
        pendingFloatingButtonConnectionStatusMode?.let { if (it != settings.floatingButtonConnectionStatusMode) settings.floatingButtonConnectionStatusMode = it }
        pendingFloatingButtonDisconnectedOpacityPercent?.let { if (it != settings.floatingButtonDisconnectedOpacityPercent) settings.floatingButtonDisconnectedOpacityPercent = it }
        pendingFloatingButtonSizeDp?.let { if (it != settings.floatingButtonSizeDp) settings.floatingButtonSizeDp = it }
        pendingFloatingButtonOpacityPercent?.let { if (it != settings.floatingButtonOpacityPercent) settings.floatingButtonOpacityPercent = it }
        pendingFloatingButtonXPercent?.let { if (it != settings.floatingButtonXPercent) settings.floatingButtonXPercent = it }
        pendingFloatingButtonYPercent?.let { if (it != settings.floatingButtonYPercent) settings.floatingButtonYPercent = it }
        pendingAaExitAction?.let { if (it != settings.rawAaExitAction) settings.rawAaExitAction = it }
        pendingExitStopsEverything?.let { if (it != settings.exitStopsEverything) settings.exitStopsEverything = it }
        FloatingButtonManager.update(requireContext())
        pendingVideoFitMode?.let { if (it != settings.videoFitMode) settings.videoFitMode = it }
        pendingHudMirroring?.let { if (it != settings.hudMirroring) settings.hudMirroring = it }

        pendingKillOnDisconnect?.let { if (it != settings.rawKillOnDisconnect) settings.rawKillOnDisconnect = it }
        pendingAutoKillOemApps?.let { if (it != settings.autoKillOemApps) settings.autoKillOemApps = it }
        pendingRaiseProjectionDuringCall?.let { if (it != settings.raiseProjectionDuringCall) settings.raiseProjectionDuringCall = it }
        pendingKeepCallsOnPhone?.let { if (it != settings.keepCallsOnPhone) settings.keepCallsOnPhone = it }
        pendingShowOverLockScreen?.let { if (it != settings.showOverLockScreen) settings.showOverLockScreen = it }
        pendingNightOverlayWhileLocked?.let {
            if (it != settings.nightOverlayWhileLocked) {
                settings.nightOverlayWhileLocked = it
                // Newly turned on, the next lock starts with the overlay.
                if (it) settings.lockedOverlayChosen = true
            }
        }
        pendingLockedGestures?.let { if (it != settings.lockedGestures) settings.lockedGestures = it }
        pendingRelockIdleSeconds?.let { if (it != settings.relockIdleSeconds) settings.relockIdleSeconds = it }
        pendingAutoEnableHotspot?.let { if (it != settings.autoEnableHotspot) settings.autoEnableHotspot = it }
        // Read by every discovery sweep and by the home, so neither needs a restart. Written even
        // when unchanged: a unit that never chose reads its choice off "Auto-Enable Hotspot", and
        // turning that off must not move it to another network behind the user's back.
        pendingHeadunitServerNetwork?.let { settings.headunitServerNetwork = it }
        pendingHeadunitServerAutoWifiScan?.let { if (it != settings.headunitServerAutoWifiScan) settings.headunitServerAutoWifiScan = it }
        pendingAutoRestartWifi?.let { if (it != settings.autoRestartWifiWhenP2pStuck) settings.autoRestartWifiWhenP2pStuck = it }
        pendingUseLibusb?.let { if (it != settings.useLibusb) settings.useLibusb = it }
        pendingListenForUsbDevices?.let {
            if (it != settings.listenForUsbDevices) settings.listenForUsbDevices = it
            Settings.syncListenForUsbDevicesToDeviceStorage(requireContext(), it)
            Settings.setUsbAttachedActivityEnabled(requireContext(), it)
        }
        pendingAutoRequestUsbPermission?.let { if (it != settings.autoRequestUsbPermission) settings.autoRequestUsbPermission = it }
        pendingUsbWirelessDongle?.let { if (it != settings.usbWirelessDongle) settings.usbWirelessDongle = it }
        pendingNarrowBandProfileCap?.let { if (it != settings.narrowBandProfileCap) settings.narrowBandProfileCap = it }
        pendingDebugVideoLowLatency?.let { if (it != settings.debugVideoLowLatency) settings.debugVideoLowLatency = it }
        pendingAllowExternalConfiguration?.let { if (it != settings.allowExternalConfiguration) settings.allowExternalConfiguration = it }
        pendingKeepDummyVpnDuringSession?.let { if (it != settings.keepDummyVpnDuringSession) settings.keepDummyVpnDuringSession = it }
        pendingCarPlayBoxEnabled?.let { if (it != settings.carPlayBoxEnabled) settings.carPlayBoxEnabled = it }
        val carPlayNativeWasOn = settings.carPlayNativeEnabled
        val carPlayLinkChanged = pending.saveCarPlayNativeTo(settings)

        val wirelessConfigBefore = wirelessRearmConfig()
        pendingWifiConnectionMode?.let { if (it != settings.wifiConnectionMode) settings.wifiConnectionMode = it }
        pendingHelperConnectionStrategy?.let { if (it != settings.helperConnectionStrategy) settings.helperConnectionStrategy = it }
        pendingWaitForWifi?.let { if (it != settings.waitForWifiBeforeWifiDirect) settings.waitForWifiBeforeWifiDirect = it }
        pendingWaitForWifiTimeout?.let { if (it != settings.waitForWifiTimeout) settings.waitForWifiTimeout = it }
        pendingBluetoothManagerServiceName?.let { if (it != settings.bluetoothManagerServiceName) settings.bluetoothManagerServiceName = it }
        pendingNativeAaIgnoreExternalBt?.let { if (it != settings.nativeAaIgnoreExternalBt) settings.nativeAaIgnoreExternalBt = it }
        pendingNativeAaEnableBluetooth?.let { if (it != settings.nativeAaEnableBluetooth) settings.nativeAaEnableBluetooth = it }
        pendingExternalBtZbtTransport?.let { if (it != settings.externalBtZbtTransport) settings.externalBtZbtTransport = it }
        pendingExternalBtBlinkTransport?.let { if (it != settings.externalBtBlinkTransport) settings.externalBtBlinkTransport = it }
        pendingExternalBtZjSocketTransport?.let { if (it != settings.externalBtZjSocketTransport) settings.externalBtZjSocketTransport = it }
        pendingExternalBtSudingTransport?.let { if (it != settings.externalBtSudingTransport) settings.externalBtSudingTransport = it }
        applyPendingEsp32Relay()
        pendingNativeApTransport?.let { if (it != settings.nativeApStrategy) settings.nativeApStrategy = it }
        pendingUseSystemHotspot?.let { if (it != settings.useSystemHotspot) settings.useSystemHotspot = it }
        val wifiOffChanged = pending.saveHotspotWifiOffTo(settings)
        pendingNativeDriverSelectionMode?.let { if (it != settings.nativeDriverSelectionMode) settings.nativeDriverSelectionMode = it }
        pendingNativeDriverSelectionTimeout?.let { if (it != settings.nativeDriverSelectionTimeoutSec) settings.nativeDriverSelectionTimeoutSec = it }
        pendingNativePhonesList?.let { if (it != settings.nativePhonesList) settings.nativePhonesList = it }
        pendingNativeOnlyListedPhones?.let { if (it != settings.nativeOnlyListedPhones) settings.nativeOnlyListedPhones = it }
        pendingWifiDirectBand?.let { if (it != settings.wifiDirectBand) settings.wifiDirectBand = it }
        pendingWifiDirectStableIdentity?.let { if (it != settings.wifiDirectStableIdentity) settings.wifiDirectStableIdentity = it }
        // The pair is written whole, null included, so a Reset really does hand the choice back.
        pendingWifiDirectIdentityUserSet?.let {
            val moved = settings.wifiDirectGroupIdentity != pendingWifiDirectGroupIdentity
            if (it != settings.wifiDirectIdentityUserSet) settings.wifiDirectIdentityUserSet = it
            if (moved) settings.wifiDirectGroupIdentity = pendingWifiDirectGroupIdentity
            if (moved) rotateWifiDirectIdentityNow()
        }
        pendingStationStandDownMode?.let { if (it != settings.stationStandDownMode) settings.stationStandDownMode = it }
        pendingHotspotBand?.let { if (it != settings.hotspotBand) settings.hotspotBand = it }
        pendingFiveGhzChannel?.let { if (it != settings.fiveGhzChannel) settings.fiveGhzChannel = it }
        pendingHotspotSsid?.let { if (it != settings.hotspotSsid) settings.hotspotSsid = it }
        pendingHotspotPassword?.let { if (it != settings.hotspotPassword) settings.hotspotPassword = it }
        pendingHotspotInterface?.let { if (it != settings.hotspotInterface) settings.hotspotInterface = it }
        pendingInsetLeft?.let { if (it != settings.insetLeft) settings.insetLeft = it }
        pendingInsetTop?.let { if (it != settings.insetTop) settings.insetTop = it }
        pendingInsetRight?.let { if (it != settings.insetRight) settings.insetRight = it }
        pendingInsetBottom?.let { if (it != settings.insetBottom) settings.insetBottom = it }
        pendingHidePhoneSignal?.let { if (it != settings.hidePhoneSignal) settings.hidePhoneSignal = it }
        pendingHideBatteryLevel?.let { if (it != settings.hideBatteryLevel) settings.hideBatteryLevel = it }
        pendingHideClock?.let { if (it != settings.hideClock) settings.hideClock = it }
        pendingHideExitButton?.let { if (it != settings.hideExitButton) settings.hideExitButton = it }

        settings.commit()
        AppLog.init(settings, requireContext().applicationContext)

        // After the commit: the start reads the Wi-Fi mode and the driver selection this Save writes.
        if (carPlayLinkChanged || settings.carPlayNativeEnabled != carPlayNativeWasOn) {
            AapService.instance?.startCarPlayWireless(StartTrigger.USER, carPlayLinkChanged)
        }

        // View mode is only the local rendering backend, so apply it to a running projection
        // live instead of requiring a restart, the same path Quick Settings and the stall
        // recovery use via recreateProjectionView(). If another setting is already forcing a
        // restart below, that path covers it; with no active session the new value is simply
        // used on the next launch.
        if (oldViewMode != settings.viewMode && !requiresServiceRestart) {
            LocalBroadcastManager.getInstance(requireContext()).sendBroadcast(
                Intent(QuickSettingsFragment.ACTION_SETTINGS_CHANGED)
                    .putExtra(QuickSettingsFragment.EXTRA_NEEDS_VIEW_RECREATE, true)
            )
        }

        if (WirelessRearmPolicy.requiresRearm(wirelessConfigBefore, wirelessRearmConfig())) {
            AapService.applyWirelessSettings(requireContext(),
                startWireless = settings.wifiConnectionMode != WifiLauncherMode.MANUAL && settings.showsWifi())
        }

        // With a session up nothing re-arms, so the row takes effect here.
        if (wifiOffChanged) {
            HotspotWifiOff.settle(requireContext(), "settings save", turnOffNow = settings.hotspotWifiOff)
        }

        if (requiresServiceRestart) {
            if (App.provide(requireContext()).commManager.isConnected) {
                ToastUtils.showToast(context, getString(R.string.stopping_service), Toast.LENGTH_SHORT, force = true)
                val stopServiceIntent = Intent(requireContext(), AapService::class.java).apply {
                    action = AapService.ACTION_STOP_SERVICE
                }
                ContextCompat.startForegroundService(requireContext(), stopServiceIntent)
            }
        }

        if (requiresRestart && !requiresServiceRestart) {
            val manager = App.provide(requireContext()).commManager
            val connected = manager.isConnected
            manager.applyAudioSettings()
            audioSessionEnded = connected && !manager.isConnected
        }

        // Reset change tracking
        hasChanges = false
        requiresRestart = false
        requiresServiceRestart = false
        updateSaveButtonState()
        updateSettingsList()

        ToastUtils.showToast(context,
            getString(if (audioSessionEnded) R.string.audio_settings_reconnect else R.string.settings_saved),
            if (audioSessionEnded) Toast.LENGTH_LONG else Toast.LENGTH_SHORT, force = true)

        if (languageChanged || hudMirroringChanged) {
            requireActivity().recreate()
        }
    }

    private fun checkChanges() {
        // Check for any changes
        hasChanges = pending.differsFrom(settings) || esp32RelayChangePending()

        // Check for restart requirement
        requiresRestart = pendingResolution != settings.resolutionId ||
                          pendingVideoFitMode != settings.videoFitMode ||
                          pendingVideoCodec != settings.videoCodec ||
                          pendingGalCompatibilityMode != settings.galCompatibilityMode ||
                          pendingFpsLimit != settings.fpsLimit ||
                          pendingDpi != settings.dpiPixelDensity ||
                          pendingPixelAspectRatioE4 != settings.pixelAspectRatioE4 ||
                          pendingStaticBSSID != settings.staticBSSID ||
                          pendingStaticP2pBSSID != settings.staticP2pBSSID ||
                          pendingForceSoftware != settings.forceSoftwareDecoding ||
                          pendingSoftwareVideoDecoder != settings.softwareVideoDecoder ||
                          pendingEnableRotary != settings.enableRotary ||
                          pendingEnableAudioSink != settings.enableAudioSink ||
                          pendingMapsAudioOnly != settings.mapsAudioOnly ||
                          pendingStaticAudioFocus != settings.staticAudioFocus ||
                          pendingPlaybackFocusMode != settings.playbackFocusMode ||
                          pendingUseAacAudio != settings.useAacAudio ||
                          pendingUseAAudioOutput != settings.useAAudioOutput ||
                          pendingAttachHwDspEqualizer != settings.attachHwDspEqualizer ||
                          pendingAudioLatencyMultiplier != settings.audioLatencyMultiplier ||
                          pendingAudioTimeCorrectionMode != settings.audioMatchingMode ||
                          pendingAudioQueueCapacity != settings.audioQueueCapacity ||
                          pendingInsetLeft != settings.insetLeft ||
                          pendingInsetTop != settings.insetTop ||
                          pendingInsetRight != settings.insetRight ||
                          pendingInsetBottom != settings.insetBottom ||
                          pendingWifiConnectionMode != settings.wifiConnectionMode ||
                          pendingUseLibusb != settings.useLibusb

        // Audio settings may end just the projection session. Service-level changes retain
        // their broader restart policy and take precedence when both kinds are saved.
        requiresServiceRestart = pendingResolution != settings.resolutionId ||
                          pendingVideoFitMode != settings.videoFitMode ||
                          pendingVideoCodec != settings.videoCodec ||
                          pendingGalCompatibilityMode != settings.galCompatibilityMode ||
                          pendingFpsLimit != settings.fpsLimit ||
                          pendingDpi != settings.dpiPixelDensity ||
                          pendingPixelAspectRatioE4 != settings.pixelAspectRatioE4 ||
                          pendingStaticBSSID != settings.staticBSSID ||
                          pendingStaticP2pBSSID != settings.staticP2pBSSID ||
                          pendingForceSoftware != settings.forceSoftwareDecoding ||
                          pendingSoftwareVideoDecoder != settings.softwareVideoDecoder ||
                          pendingEnableRotary != settings.enableRotary ||
                          pendingInsetLeft != settings.insetLeft ||
                          pendingInsetTop != settings.insetTop ||
                          pendingInsetRight != settings.insetRight ||
                          pendingInsetBottom != settings.insetBottom ||
                          pendingWifiConnectionMode != settings.wifiConnectionMode ||
                          pendingUseLibusb != settings.useLibusb

        updateSaveButtonState()
    }

    /** Reads a fault budget for the settings row, so 0 says what it means rather than showing "0". */
    private fun describeFaultBudget(budget: Int): String =
        if (budget == VideoFaultInjector.UNLIMITED_BUDGET) "Whole session" else "$budget faults"

    private fun updateSettingsList() {
        val app = App.provide(requireContext())
        // An empty (not yet laid out) list has no position worth keeping; saving it would
        // overwrite a state waiting to be restored.
        val scrollState = if (settingsRecyclerView.childCount > 0)
            settingsRecyclerView.layoutManager?.onSaveInstanceState() else null
        val items = mutableListOf<SettingItem>()
        scopeNotice()?.let { items.add(it) }

        // --- General Settings ---
        items.add(SettingItem.CategoryHeader("general", R.string.category_general))

        // Auto-Optimize Wizard
        items.add(SettingItem.SettingEntry(
            stableId = "autoOptimize",
            nameResId = R.string.auto_optimize,
            helpResId = R.string.auto_optimize_help,
            value = getString(R.string.auto_optimize_desc),
            onClick = { _ ->
                onboardingLauncher.launch(Intent(requireContext(), OnboardingActivity::class.java))
            }
        ))

        // Permissions checklist (same list the setup wizard shows)
        items.add(SettingItem.SettingEntry(
            stableId = "permissions",
            nameResId = R.string.permissions,
            value = getString(R.string.permissions_desc),
            onClick = { _ ->
                try {
                    findNavController().navigate(R.id.action_settingsFragment_to_permissionsFragment)
                } catch (e: Exception) {
                    // Failover
                }
            }
        ))

        // Projection platform: Android Auto, Apple CarPlay, or both.
        items.add(SettingItem.SettingEntry(
            stableId = "projectionPlatform",
            nameResId = R.string.projection_platform,
            helpResId = R.string.projection_platform_help,
            value = projectionPlatformLabel(),
            searchKeywords = "platform android auto apple carplay iphone mode",
            onClick = { showProjectionPlatformDialog() }
        ))

        // Connection mode (Feature B): drives which options appear in the Basic tab.
        items.add(SettingItem.SettingEntry(
            stableId = "connectionMode",
            nameResId = R.string.connection_mode,
            helpResId = R.string.connection_mode_help,
            value = connectionModesLabel(),
            onClick = { showConnectionModeDialog() }
        ))

        // Language Selector
        val availableLocales = LocaleHelper.getAvailableLocales(requireContext())
        val currentLocale = LocaleHelper.stringToLocale(pendingAppLanguage ?: "")
        val currentLanguageDisplay = if (currentLocale != null) {
            LocaleHelper.getDisplayName(currentLocale)
        } else {
            getString(R.string.system_default)
        }

        items.add(SettingItem.SettingEntry(
            stableId = "appLanguage",
            nameResId = R.string.app_language,
            value = currentLanguageDisplay,
            onClick = { _ ->
                val languageNames = mutableListOf(getString(R.string.system_default))
                val localeCodes = mutableListOf("")

                availableLocales.forEach { locale ->
                    languageNames.add(LocaleHelper.getDisplayName(locale))
                    localeCodes.add(LocaleHelper.localeToString(locale))
                }

                val currentIndex = localeCodes.indexOf(pendingAppLanguage ?: "").coerceAtLeast(0)

                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.change_language)
                    .setSingleChoiceItems(languageNames.toTypedArray(), currentIndex) { dialog, which ->
                        pendingAppLanguage = localeCodes[which]
                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "vehicleInfoSettings",
            nameResId = R.string.vehicle_info_settings,
            value = getString(R.string.vehicle_info_settings_description),
            onClick = {
                try {
                    findNavController().navigate(R.id.action_settingsFragment_to_vehicleInfoFragment)
                } catch (e: Exception) { }
            }
        ))

        // In General, not Wireless: this address is announced as carAddress in every connection mode.
        // The checkbox trades hands-free calls for the phone's Media audio, on USB sessions only.
        val btAddress = pendingBluetoothAddress.orEmpty()
        val keepMediaAudio = pendingBluetoothAnnounceSkip ?: false
        val btAddressValue = btAddress.ifEmpty { getString(R.string.not_set) }
        items.add(SettingItem.SettingEntry(
            stableId = "bluetoothAddress",
            nameResId = R.string.bluetooth_address_s,
            descriptionResId = R.string.bluetooth_address_summary,
            helpResId = R.string.bluetooth_address_help,
            value = if (keepMediaAudio) "$btAddressValue · ${getString(R.string.usb_keep_phone_media_audio)}" else btAddressValue,
            searchKeywords = "bluetooth mac address car identity hands-free calls qr usb media audio a2dp",
            onClick = { _ ->
                DialogUtils.showTextInputDialogWithMessage(
                    requireContext(),
                    R.string.enter_bluetooth_mac,
                    R.string.bluetooth_address_message,
                    btAddress,
                    DialogUtils.Checkbox(
                        R.string.usb_keep_phone_media_audio,
                        R.string.usb_keep_phone_media_audio_description,
                        keepMediaAudio
                    ),
                    { newVal, keep ->
                        pendingBluetoothAnnounceSkip = keep
                        // Validated at entry, for the reason the static BSSID row records: an
                        // address that is not MAC-shaped is announced verbatim and fails much later.
                        val trimmed = newVal.trim()
                        when {
                            trimmed.isEmpty() -> pendingBluetoothAddress = ""
                            SoftApBssidPolicy.isUsable(trimmed) -> pendingBluetoothAddress = trimmed
                            else -> ToastUtils.showToast(
                                requireContext(), R.string.invalid_bluetooth_address, Toast.LENGTH_LONG, force = true
                            )
                        }
                        checkChanges()
                        updateSettingsList()
                    }
                )
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "listenForUsbDevices",
            nameResId = R.string.listen_for_usb_attach_label,
            descriptionResId = R.string.listen_for_usb_attach_summary,
            helpResId = R.string.listen_for_usb_attach_description,
            isChecked = pendingListenForUsbDevices ?: true,
            onCheckedChanged = { isChecked ->
                pendingListenForUsbDevices = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "autoRequestUsbPermission",
            nameResId = R.string.auto_request_usb_permission_label,
            descriptionResId = R.string.auto_request_usb_permission_summary,
            helpResId = R.string.auto_request_usb_permission_help,
            isChecked = pendingAutoRequestUsbPermission ?: true,
            onCheckedChanged = { isChecked ->
                pendingAutoRequestUsbPermission = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "usbWirelessDongle",
            nameResId = R.string.usb_wireless_dongle_label,
            descriptionResId = R.string.usb_wireless_dongle_summary,
            helpResId = R.string.usb_wireless_dongle_help,
            isChecked = pendingUsbWirelessDongle ?: false,
            onCheckedChanged = { isChecked ->
                pendingUsbWirelessDongle = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            items.add(SettingItem.ToggleSettingEntry(
                stableId = "useLibusb",
                nameResId = R.string.use_libusb,
                descriptionResId = R.string.use_libusb_description,
                helpResId = R.string.use_libusb_help,
                isChecked = pendingUseLibusb ?: false,
                onCheckedChanged = { isChecked ->
                    pendingUseLibusb = isChecked
                    checkChanges()
                    updateSettingsList()
                }
            ))
        }

        // The protocol version every connection mode requests, so it sits with the connection rows.
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "galCompatibilityMode",
            nameResId = R.string.gal_compatibility_mode,
            descriptionResId = R.string.gal_compatibility_mode_summary,
            helpResId = R.string.gal_compatibility_mode_help,
            isChecked = pendingGalCompatibilityMode ?: settings.galCompatibilityMode,
            searchKeywords = "GAL protocol version 1.2 1.6 6.1 compatibility Android Auto",
            onCheckedChanged = { isChecked ->
                pendingGalCompatibilityMode = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "showToastMessages",
            nameResId = R.string.show_toast_messages,
            descriptionResId = R.string.show_toast_messages_description,
            helpResId = R.string.show_toast_messages_help,
            isChecked = pendingShowToastMessages ?: true,
            onCheckedChanged = { isChecked ->
                pendingShowToastMessages = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // --- Apple CarPlay ---
        items.add(SettingItem.CategoryHeader("carPlay", R.string.category_carplay))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "carPlayBoxEnabled",
            nameResId = R.string.carplay_box_title,
            descriptionResId = R.string.carplay_box_description,
            isChecked = pendingCarPlayBoxEnabled ?: false,
            searchKeywords = "carplay apple iphone box carlinkit dongle",
            onCheckedChanged = { isChecked ->
                pendingCarPlayBoxEnabled = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.SubHeader("carPlayNative", R.string.carplay_native_header))
        val nativeUnavailable = carPlayNativeUnavailable()
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "carPlayNativeEnabled",
            nameResId = R.string.carplay_native_title,
            descriptionResId = R.string.carplay_native_description,
            descriptionOverride = nativeUnavailable?.let { getString(carPlayNativeUnavailableRes(it)) },
            // A stored true this unit cannot run shows as off and acts as off, but the row stays live so the user can clear it.
            isChecked = CarPlayNativeAvailability.effectiveEnabled(pendingCarPlayNativeEnabled ?: false, nativeUnavailable),
            isEnabled = nativeUnavailable == null || pendingCarPlayNativeEnabled == true,
            searchKeywords = "carplay apple iphone native usb wireless",
            onCheckedChanged = { isChecked ->
                if (!isChecked || nativeUnavailable != null) {
                    pendingCarPlayNativeEnabled = false
                    checkChanges()
                    updateSettingsList()
                } else {
                    enableCarPlayNative()
                }
            }
        ))
        items.add(SettingItem.SettingEntry(
            stableId = "carPlayNativeStatus",
            nameResId = R.string.carplay_native_status,
            value = carPlayNativeStatusText(),
            searchKeywords = "carplay apple iphone mfi chip signer certificate native wireless",
            onClick = { _ -> checkCarPlayNative(userAsked = true) }
        ))
        items.add(SettingItem.SettingEntry(
            stableId = "carPlayIdentityImport",
            nameResId = R.string.carplay_native_import,
            // Below API 21 no folder keeps the key out of backup, so nothing is imported there.
            value = getString(
                if (CarPlayIdentityFile.storable(requireContext())) R.string.carplay_native_import_hint else R.string.carplay_native_unavailable_api,
            ),
            isEnabled = CarPlayIdentityFile.storable(requireContext()),
            searchKeywords = "carplay apple certificate key pem import identity",
            onClick = { _ -> if (CarPlayIdentityFile.storable(requireContext())) launchCarPlayIdentityPicker() }
        ))
        items.add(SettingItem.SegmentedButtonSettingEntry(
            stableId = "carPlayWirelessLink",
            nameResId = R.string.carplay_wireless_link,
            helpResId = R.string.carplay_wireless_link_help,
            options = listOf(getString(R.string.carplay_wireless_link_wifi_direct), getString(R.string.carplay_wireless_link_named)),
            selectedIndex = (pendingCarPlayWirelessLink ?: CarPlayWirelessLink.DEFAULT).id,
            onOptionSelected = { index ->
                pendingCarPlayWirelessLink = CarPlayWirelessLink.byIdOrDefault(index)
                checkChanges()
                updateSettingsList()
            }
        ))
        if (pendingCarPlayWirelessLink == CarPlayWirelessLink.NAMED_NETWORK) {
            val networkSsid = pendingCarPlayNetworkSsid.orEmpty()
            items.add(SettingItem.SettingEntry(
                stableId = "carPlayNetworkSsid",
                nameResId = R.string.carplay_network_ssid,
                value = networkSsid.ifEmpty { getString(R.string.auto) },
                searchKeywords = "carplay wireless wifi network ssid hotspot router",
                onClick = { _ ->
                    DialogUtils.showTextInputDialogWithMessage(
                        requireContext(), R.string.carplay_network_ssid, R.string.carplay_network_ssid_message, networkSsid,
                        { newVal ->
                            pendingCarPlayNetworkSsid = newVal.trim()
                            checkChanges()
                            updateSettingsList()
                        }
                    )
                }
            ))
            val networkPassword = pendingCarPlayNetworkPassword.orEmpty()
            items.add(SettingItem.SettingEntry(
                stableId = "carPlayNetworkPassword",
                nameResId = R.string.carplay_network_password,
                value = if (networkPassword.isEmpty()) getString(R.string.not_set) else "\u2022".repeat(networkPassword.length),
                searchKeywords = "carplay wireless wifi network password hotspot router",
                onClick = { _ ->
                    DialogUtils.showTextInputDialogWithMessage(
                        requireContext(), R.string.carplay_network_password, R.string.carplay_network_password_message, networkPassword,
                        { newVal ->
                            pendingCarPlayNetworkPassword = newVal
                            checkChanges()
                            updateSettingsList()
                        }
                    )
                }
            ))
        }
        items.add(SettingItem.SettingEntry(
            stableId = "carPlayBluetoothAddress",
            nameResId = R.string.bluetooth_address_s,
            descriptionResId = R.string.bluetooth_address_summary,
            helpResId = R.string.bluetooth_address_help,
            value = btAddressValue,
            searchKeywords = "carplay wireless bluetooth mac address",
            onClick = { _ ->
                DialogUtils.showTextInputDialogWithMessage(
                    requireContext(),
                    R.string.enter_bluetooth_mac,
                    R.string.bluetooth_address_message,
                    btAddress,
                    null,
                    { newVal, _ ->
                        val trimmed = newVal.trim()
                        when {
                            trimmed.isEmpty() -> pendingBluetoothAddress = ""
                            SoftApBssidPolicy.isUsable(trimmed) -> pendingBluetoothAddress = trimmed
                            else -> ToastUtils.showToast(
                                requireContext(), R.string.invalid_bluetooth_address, Toast.LENGTH_LONG, force = true
                            )
                        }
                        checkChanges()
                        updateSettingsList()
                    }
                )
            }
        ))

        // --- Wireless Connection ---
        items.add(SettingItem.CategoryHeader("wirelessConnection", R.string.category_wireless))

        // Add 2.4GHz Warning Banner
        items.add(SettingItem.InfoBanner(
            stableId = "wireless24ghzWarning",
            textResId = R.string.wireless_24ghz_warning
        ))

        val wirelessModeOptions = listOf(
            getString(R.string.wireless_mode_helper),
            getString(R.string.wireless_mode_native),
            getString(R.string.wireless_mode_server)
        )

        val wirelessSelectedIndex = when (pendingWifiConnectionMode) {
            WifiLauncherMode.HELPER -> 0 // Helper
            WifiLauncherMode.NATIVE -> 1 // Native
            WifiLauncherMode.MANUAL, WifiLauncherMode.AUTO -> 2 // Server
            else -> 1
        }

        items.add(SettingItem.SegmentedButtonSettingEntry(
            stableId = "wifiConnectionMode",
            nameResId = R.string.wireless_mode,
            options = wirelessModeOptions,
            selectedIndex = wirelessSelectedIndex,
            helpResId = R.string.wireless_mode_description,
            onOptionSelected = { index ->
                val newMode = when (index) {
                    0 -> WifiLauncherMode.HELPER // Helper
                    1 -> WifiLauncherMode.NATIVE // Native
                    2 -> if (pendingWifiConnectionMode == WifiLauncherMode.MANUAL) WifiLauncherMode.MANUAL else WifiLauncherMode.AUTO // Keep manual/auto choice if already in server mode
                    else -> WifiLauncherMode.NATIVE
                }

                if (newMode == WifiLauncherMode.NATIVE) {
                    if (!ExternalBtTransportPolicy.usesExternalModule(pendingExternalBtRoute()) &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                        bluetoothPermissionLauncher.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
                    } else {
                        handleNativeAaSelection()
                    }
                } else {
                    pendingWifiConnectionMode = newMode
                    checkChanges()
                    updateSettingsList()
                }
            }
        ))

        if (pendingWifiConnectionMode == WifiLauncherMode.NATIVE) {
            items.add(SettingItem.SegmentedButtonSettingEntry(
                stableId = "nativeApTransport",
                nameResId = R.string.native_ap_transport,
                helpResId = R.string.native_ap_transport_help,
                options = listOf(
                    getString(R.string.native_ap_transport_wifi_direct),
                    getString(R.string.native_ap_transport_hotspot)
                ),
                selectedIndex = (pendingNativeApTransport ?: NativeStrategy.DEFAULT).id,
                onOptionSelected = { index ->
                    val newStrategy = NativeStrategy.byIdOrDefault(index)
                    val changed = pendingNativeApTransport != newStrategy
                    pendingNativeApTransport = newStrategy
                    checkChanges()
                    updateSettingsList()
                    // The two transports need different things of the device, and the hotspot one
                    // needs the two fields most units cannot supply — so this is the second moment
                    // worth checking, not just mode selection.
                    if (changed) runCredentialsPreflight()
                }
            ))

            // Right under the transport it belongs to. Hidden below API 26, where no local hotspot exists.
            if (LocalHotspotPolicy.showsUseSystemRow(
                    Build.VERSION.SDK_INT, pendingWifiConnectionMode ?: settings.wifiConnectionMode, pendingNativeTransport()
                )
            ) {
                items.add(SettingItem.ToggleSettingEntry(
                    stableId = "useSystemHotspot",
                    nameResId = R.string.use_system_hotspot,
                    descriptionResId = R.string.use_system_hotspot_summary,
                    helpResId = R.string.use_system_hotspot_help,
                    isChecked = pendingUseSystemHotspot ?: false,
                    onCheckedChanged = { isChecked ->
                        pendingUseSystemHotspot = isChecked
                        checkChanges()
                        updateSettingsList()
                        // The system hotspot needs the manual rows on most units, the local one needs none.
                        runCredentialsPreflight()
                    }
                ))
            }

            if (LocalHotspotPolicy.showsWifiOffRow(
                    Build.VERSION.SDK_INT, pendingWifiConnectionMode ?: settings.wifiConnectionMode, pendingNativeTransport()
                )
            ) {
                addHotspotWifiOffSetting(items)
            }

            if (pendingNativeTransport() == NativeTransport.HOTSPOT) {
                // Rows that do nothing on the local hotspot. Hidden, never cleared: the stored
                // values stay for the day the system hotspot is used again.
                val hiddenRows = LocalHotspotPolicy.hiddenNativeRows(pendingHotspotSource())
                // This route reads autoEnableHotspot in two places - SoftApCredentialsProvider
                // switches the access point on when none is found, and UserExitHotspotPolicy
                // decides from it whether a user exit takes the network down - so the toggle
                // belongs here. It used to render only on mode 1 and mode 2 strategy 4, which left
                // the setting governing this route unreachable from the screen that selects it.
                if ("autoEnableHotspot" !in hiddenRows) addHotspotToggle(items)
                addHotspotBandSetting(items, picksSource = Build.VERSION.SDK_INT >= LocalHotspotPolicy.MIN_SDK)
                if ("fiveGhzChannel" !in hiddenRows && pendingHotspotBandPreference() != HotspotBandPreference.FORCE_2_4GHZ) {
                    addFiveGhzChannelSetting(items)
                }

                // The automatic read goes through the same non-public API that a locked-down
                // device refuses outright, so on those units this override is the only way the
                // route can learn the network name at all.
                //
                // Both rows carry the banner's own search phrase as a keyword, and the banner
                // seeds the same string: the condition needs the pair, and a search on either
                // title alone reaches one of them.
                val manualSsid = pendingHotspotSsid.orEmpty()
                if ("hotspotSsidOverride" !in hiddenRows) items.add(SettingItem.SettingEntry(
                    stableId = "hotspotSsidOverride",
                    nameResId = R.string.hotspot_ssid_override,
                    helpResId = R.string.hotspot_ssid_override_help,
                    value = manualSsid.ifEmpty { getString(R.string.auto) },
                    searchKeywords = getString(R.string.connection_issue_remedy_hotspot_query),
                    onClick = { _ ->
                        DialogUtils.showTextInputDialogWithMessage(
                            requireContext(),
                            R.string.hotspot_ssid_override,
                            R.string.hotspot_ssid_override_message,
                            manualSsid,
                            { newVal ->
                                pendingHotspotSsid = newVal.trim()
                                checkChanges()
                                updateSettingsList()
                            }
                        )
                    }
                ))

                val manualPassword = pendingHotspotPassword.orEmpty()
                if ("hotspotPasswordOverride" !in hiddenRows) items.add(SettingItem.SettingEntry(
                    stableId = "hotspotPasswordOverride",
                    nameResId = R.string.hotspot_password_override,
                    helpResId = R.string.hotspot_password_override_help,
                    value = if (manualPassword.isEmpty()) getString(R.string.auto) else "\u2022".repeat(manualPassword.length),
                    searchKeywords = getString(R.string.connection_issue_remedy_hotspot_query),
                    onClick = { _ ->
                        DialogUtils.showTextInputDialogWithMessage(
                            requireContext(),
                            R.string.hotspot_password_override,
                            R.string.hotspot_password_override_message,
                            manualPassword,
                            { newVal ->
                                pendingHotspotPassword = newVal.trim()
                                checkChanges()
                                updateSettingsList()
                            }
                        )
                    }
                ))

                val manualInterface = pendingHotspotInterface.orEmpty()
                if ("hotspotInterfaceOverride" !in hiddenRows) items.add(SettingItem.SettingEntry(
                    stableId = "hotspotInterfaceOverride",
                    nameResId = R.string.hotspot_interface_override,
                    helpResId = R.string.hotspot_interface_override_help,
                    value = manualInterface.ifEmpty { getString(R.string.auto) },
                    onClick = { _ ->
                        DialogUtils.showTextInputDialogWithMessage(
                            requireContext(),
                            R.string.hotspot_interface_override,
                            R.string.hotspot_interface_override_message,
                            manualInterface,
                            { newVal ->
                                pendingHotspotInterface = newVal.trim()
                                checkChanges()
                                updateSettingsList()
                            }
                        )
                    }
                ))

                // The one route onto a unit whose Bluetooth cannot carry the handshake: the phone
                // reads the network and our TCP endpoint straight off the screen. Only on this
                // transport, and only from here, because the QR is worth showing exactly where the
                // network it names is configured.
                if ("projectionSetupQr" !in hiddenRows) items.add(SettingItem.SettingEntry(
                    stableId = "projectionSetupQr",
                    nameResId = R.string.native_aa_setup_qr_title,
                    helpResId = R.string.native_aa_setup_qr_help,
                    value = getString(R.string.native_aa_setup_qr_description),
                    onClick = { _ -> ProjectionSetupQrDialog.show(requireContext()) }
                ))
            }

            // The band choice lives here rather than under Debug because it is read in exactly
            // one place - WifiDirectManager.createQuietGroup(), reachable only from
            // startNativeAaQuietHost(), which runs on this mode's WiFi Direct arm and nowhere else.
            // Hence the transport gate: on the hotspot route these used to render anyway and do
            // nothing, sitting next to the hotspot's own band control.
            //
            // Not WifiModePolicy.usesWifiDirect, which is the obvious reuse and is wrong here: it
            // also claims mode 2 strategy 1, and the helper's WiFi Direct strategy does not reach
            // createQuietGroup(), so gating on it would move this bug rather than fix it.
            //
            // Switching transport hides these without clearing them, deliberately. The read site is
            // already unreachable from the hotspot route, and resetting somebody's setting behind
            // a UI change is worse than leaving it set.
            if (pendingNativeTransport() == NativeTransport.WIFI_DIRECT) {
                addWifiDirectBandSetting(items)

                // Only where a 5 GHz channel is asked for at all. Replaces a two-position toggle
                // that could say 36 or 149 and nothing between.
                if (pendingP2pBandPreference() != P2pBandPreference.FORCE_2_4GHZ) {
                    addFiveGhzChannelSetting(items)
                }
                addAutoRestartWifiSetting(items)

                addWifiDirectIdentitySettings(items)
                addStationStandDownSetting(items)
            }

            // Rendering it here is half the gate: AapService re-tests the connection mode before
            // acting on it, because a preference turned on under Native AA and then hidden by a
            // mode change would otherwise put a blackholing tun on a USB session. The other half
            // is DummyVpnPolicy.shouldStartForSession.
            if (VpnControl.isVpnAvailable() &&
                com.andrerinas.openheadunit.utils.DummyVpnPolicy.supportsSessionVpn(Build.VERSION.SDK_INT)) {
                items.add(SettingItem.ToggleSettingEntry(
                    stableId = "keepDummyVpnDuringSession",
                    // Through VpnControl, not R: this copy lives in the github flavor's
                    // resources so it is absent from the Play Store build entirely.
                    nameResId = VpnControl.toggleNameRes,
                    descriptionResId = VpnControl.toggleDescriptionRes,
                    helpResId = VpnControl.toggleHelpRes.takeIf { it != 0 },
                    isChecked = pendingKeepDummyVpnDuringSession ?: settings.keepDummyVpnDuringSession,
                    searchKeywords = "vpn offline tun stutter dropout audio video 2.4 ghz network scan",
                    onCheckedChanged = { isChecked ->
                        if (!isChecked) {
                            pendingKeepDummyVpnDuringSession = false
                            checkChanges()
                            updateSettingsList()
                        } else {
                            // Null once this app is already the prepared VPN app, which is the
                            // state AapService needs to start it with no Activity.
                            val consent = VpnControl.consentIntent(requireContext())
                            if (consent == null) {
                                pendingKeepDummyVpnDuringSession = true
                                checkChanges()
                                updateSettingsList()
                            } else {
                                vpnConsentRequested = true
                                vpnConsentLauncher.launch(consent)
                            }
                        }
                    }
                ))
            }
        }

        // Sub-setting for Headunit Server (Manual vs Auto)
        if (pendingWifiConnectionMode == WifiLauncherMode.MANUAL || pendingWifiConnectionMode == WifiLauncherMode.AUTO) {
            items.add(SettingItem.SegmentedButtonSettingEntry(
                stableId = "serverModeSelection",
                nameResId = R.string.server_mode_label,
                helpResId = R.string.server_mode_help,
                options = listOf(getString(R.string.server_mode_manual), getString(R.string.server_mode_auto)),
                selectedIndex = if (pendingWifiConnectionMode == WifiLauncherMode.MANUAL) 0 else 1,
                onOptionSelected = { index ->
                    pendingWifiConnectionMode = if (index == 0) WifiLauncherMode.MANUAL else WifiLauncherMode.AUTO
                    checkChanges()
                    updateSettingsList()
                }
            ))

            if (pendingWifiConnectionMode == WifiLauncherMode.AUTO) {
                // Which network the phone and this unit share. Only the phone's hotspot changes
                // anything: the unit has to join it before there is anyone to find.
                val networks = listOf(HeadunitServerNetwork.PHONE_HOTSPOT, HeadunitServerNetwork.UNIT_HOTSPOT, HeadunitServerNetwork.SHARED)
                val network = pendingHeadunitServerNetwork ?: settings.headunitServerNetwork
                items.add(SettingItem.SegmentedButtonSettingEntry(
                    stableId = "headunitServerNetwork",
                    nameResId = R.string.headunit_server_network_label,
                    helpResId = R.string.headunit_server_network_help,
                    options = networks.map { getString(headunitServerNetworkLabel(it)) },
                    selectedIndex = networks.indexOf(network),
                    onOptionSelected = { index ->
                        pendingHeadunitServerNetwork = networks[index]
                        checkChanges()
                        updateSettingsList()
                    }
                ))
                when (network) {
                    HeadunitServerNetwork.PHONE_HOTSPOT -> items.add(SettingItem.ToggleSettingEntry(
                        stableId = "headunitServerAutoWifiScan",
                        nameResId = R.string.headunit_server_auto_wifi_scan,
                        descriptionResId = R.string.headunit_server_auto_wifi_scan_summary,
                        helpResId = R.string.headunit_server_auto_wifi_scan_help,
                        isChecked = pendingHeadunitServerAutoWifiScan ?: false,
                        onCheckedChanged = { isChecked ->
                            pendingHeadunitServerAutoWifiScan = isChecked
                            checkChanges()
                            updateSettingsList()
                        }
                    ))
                    // Mode 1 (Auto Server) can also use the auto-hotspot feature. Left as it was,
                    // value included, under the choice it belongs to: the setting is shared with
                    // the Helper and Native routes, so hiding it here must not change it there.
                    HeadunitServerNetwork.UNIT_HOTSPOT -> addHotspotToggle(items)
                    HeadunitServerNetwork.SHARED -> {}
                }
            }
        }

        // Sub-setting for Wireless Helper Strategy
        if (pendingWifiConnectionMode == WifiLauncherMode.HELPER) {
            val helperStrategies = resources.getStringArray(R.array.helper_strategies)
            val currentStrategyId = pendingHelperConnectionStrategy?.id ?: settings.helperConnectionStrategy.id
            items.add(SettingItem.SettingEntry(
                stableId = "helperStrategy",
                nameResId = R.string.helper_strategy_label,
                value = helperStrategies.getOrElse(currentStrategyId) { "" },
                helpResId = R.string.helper_strategy_help,
                onClick = {
                    MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                        .setTitle(R.string.helper_strategy_label)
                        .setSingleChoiceItems(helperStrategies, currentStrategyId) { dialog, which ->
                            pendingHelperConnectionStrategy = HelperStrategy.byIdOrDefault(which)
                            checkChanges()
                            dialog.dismiss()
                            updateSettingsList()
                        }
                        .show()
                }
            ))

            // Mode 2 only shows Hotspot toggle for Strategy 4 (Headunit Hotspot)
            if (pendingHelperConnectionStrategy == HelperStrategy.HEADUNIT_HOTSPOT) {
                addHotspotToggle(items)
                // Strategy 4 reaches the same HotspotManager sweep as the Native AA hotspot
                // transport, so the band choice applies here too and would otherwise be invisible.
                addHotspotBandSetting(items)
                if (pendingHotspotBandPreference() != HotspotBandPreference.FORCE_2_4GHZ) {
                    addFiveGhzChannelSetting(items)
                }
            }

            if (pendingHelperConnectionStrategy == HelperStrategy.WIFI_DIRECT) { // WiFi Direct (P2P)
                items.add(SettingItem.ToggleSettingEntry(
                    stableId = "waitForWifi",
                    nameResId = R.string.wait_for_wifi,
                    descriptionResId = R.string.wait_for_wifi_summary,
                    helpResId = R.string.wait_for_wifi_description,
                    isChecked = pendingWaitForWifi ?: false,
                    onCheckedChanged = { isChecked ->
                        pendingWaitForWifi = isChecked
                        checkChanges()
                        updateSettingsList()
                    }
                ))

                if (pendingWaitForWifi == true) {
                    items.add(SettingItem.SliderSettingEntry(
                        stableId = "waitForWifiTimeout",
                        nameResId = R.string.wait_for_wifi_timeout,
                        helpResId = R.string.wait_for_wifi_timeout_help,
                        value = "${pendingWaitForWifiTimeout}s",
                        sliderValue = (pendingWaitForWifiTimeout ?: 10).toFloat(),
                        valueFrom = 5f,
                        valueTo = 30f,
                        stepSize = 1f,
                        onValueChanged = { value ->
                            pendingWaitForWifiTimeout = value.toInt()
                            checkChanges()
                            updateSettingsList()
                        }
                    ))
                }
            }
        }

        // Only where something reads it. Three sites do: WifiDirectManager resolves it into the
        // group's BSSID, SoftApCredentialsProvider hands it to the hotspot transport, and the
        // preflight probe reports on it - which between them is Native AA on either transport, and
        // Helper's WiFi Direct strategy. Headunit Server never looks at it, so a row there is a
        // question with no answer attached.
        //
        // Not WifiModePolicy.usesWifiDirect, the obvious reuse: it drops mode 3 on the hotspot
        // transport, which does read the override. Nor anything stricter, because the banner's own
        // remedy deep-links here by searching for this row's title, and search bypasses the Basic
        // and Advanced tiers but not this gate - a stricter one would land that tap on an empty
        // result. Hidden without clearing pendingStaticBSSID, as the band levers above are.
        if (pendingWifiConnectionMode == WifiLauncherMode.NATIVE ||
            (pendingWifiConnectionMode == WifiLauncherMode.HELPER && pendingHelperConnectionStrategy == HelperStrategy.WIFI_DIRECT)
        ) {
            // One row, not two. An access point and a P2P group are different interfaces and keep
            // separate addresses, but only one of them is ever in force, so the row edits the one
            // the selected transport announces and the dialog's message says which. The title is
            // fixed because the banner's remedy deep-links by searching for it.
            val forP2p = pendingWifiConnectionMode == WifiLauncherMode.HELPER ||
                pendingNativeTransport() == NativeTransport.WIFI_DIRECT
            val bssid = if (forP2p) pendingStaticP2pBSSID else pendingStaticBSSID
            items.add(SettingItem.SettingEntry(
                stableId = "staticBSSID",
                nameResId = R.string.static_bssid_title,
                helpResId = R.string.static_bssid_help,
                searchKeywords = "bssid mac address wifi direct group access point hotspot",
                value = if (bssid == "0" || bssid == null) getString(R.string.auto) else bssid,
                onClick = { _ ->
                    DialogUtils.showTextInputDialogWithMessage(
                        requireContext(),
                        R.string.static_bssid_title,
                        if (forP2p) R.string.static_p2p_bssid_desc else R.string.static_bssid_desc,
                        if (bssid == "0" || bssid == null) "" else bssid,
                        { newVal ->
                            val trimmed = newVal.trim()
                            // Validated here rather than accepted and dealt with later. A value that is
                            // not MAC-shaped still beats every automatic source, so it does not fail at
                            // entry — it fails 30 s into a connection with a message about location
                            // services, which is the wrong thing to send somebody looking for.
                            val stored = when {
                                trimmed.isEmpty() -> "0"
                                SoftApBssidPolicy.isUsable(trimmed) -> trimmed
                                else -> {
                                    ToastUtils.showToast(
                                        requireContext(), R.string.preflight_invalid_bssid, Toast.LENGTH_LONG, force = true
                                    )
                                    null
                                }
                            }
                            if (stored != null) {
                                if (forP2p) pendingStaticP2pBSSID = stored else pendingStaticBSSID = stored
                            }
                            checkChanges()
                            updateSettingsList()
                        }
                    )
                }
            ))
        }

        if (Build.VERSION.SDK_INT >= 26) {
            items.add(SettingItem.SettingEntry(
                stableId = "wifiScanControl",
                nameResId = R.string.wifi_scan_title,
                value = wifiScanSummary(),
                // The row title does not name Shizuku; let the settings search find it.
                searchKeywords = "Shizuku",
                onClick = { _ ->
                    confirmDiscardThen { findNavController().navigate(R.id.wifiScanSettingsFragment) }
                }
            ))
        }

        // Last in the section, so the sub-header's group runs to the section's end.
        if (pendingWifiConnectionMode == WifiLauncherMode.NATIVE) {
            addNativeBluetoothRows(items)
            addBluetoothRouteRows(items)
        }

        // --- Graphic Settings ---
        items.add(SettingItem.CategoryHeader("graphic", R.string.category_graphic))

        items.add(SettingItem.SettingEntry(
            stableId = "resolution",
            nameResId = R.string.resolution,
            helpResId = R.string.resolution_help,
            value = Settings.Resolution.fromId(pendingResolution ?: settings.resolutionId)?.resName ?: "",
            searchKeywords = Settings.Resolution.allRes.joinToString(" "),
            onClick = { showResolutionDialog() }
        ))

        val orientationOptions = resources.getStringArray(R.array.screen_orientation)
        val currentOrientationIdx = pendingScreenOrientation?.value ?: settings.screenOrientation.value
        items.add(SettingItem.SettingEntry(
            stableId = "screenOrientation",
            nameResId = R.string.screen_orientation,
            helpResId = R.string.screen_orientation_help,
            value = orientationOptions.getOrElse(currentOrientationIdx) { "" },
            searchKeywords = orientationOptions.joinToString(" "),
            onClick = { _ ->
                val currentIdx = pendingScreenOrientation?.value ?: settings.screenOrientation.value
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.change_screen_orientation)
                    .setSingleChoiceItems(orientationOptions, currentIdx) { dialog, whiches ->
                        val newOrientation = Settings.ScreenOrientation.fromInt(whiches) ?: Settings.ScreenOrientation.SYSTEM
                        pendingScreenOrientation = newOrientation

                        // Apply immediately
                        settings.screenOrientation = newOrientation
                        settings.commit()

                        requireActivity().requestedOrientation = newOrientation.androidOrientation
                        requireContext().sendBroadcast(Intent(AapService.ACTION_ORIENTATION_CHANGED).apply {
                            setPackage(requireContext().packageName)
                        })

                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "startInFullscreenMode",
            nameResId = R.string.start_in_fullscreen_mode,
            descriptionResId = R.string.start_in_fullscreen_mode_description,
            helpResId = R.string.start_in_fullscreen_mode_help,
            value = when (pendingFullscreenMode) {
                Settings.FullscreenMode.NONE -> getString(R.string.fullscreen_none)
                Settings.FullscreenMode.IMMERSIVE -> getString(R.string.fullscreen_immersive)
                Settings.FullscreenMode.STATUS_ONLY -> getString(R.string.fullscreen_status_only)
                Settings.FullscreenMode.IMMERSIVE_WITH_NOTCH -> getString(R.string.fullscreen_immersive_avoid_notch)
                else -> getString(R.string.auto)
            },
            onClick = {
                val modes = arrayOf(
                    getString(R.string.fullscreen_none),
                    getString(R.string.fullscreen_immersive),
                    getString(R.string.fullscreen_status_only),
                    getString(R.string.fullscreen_immersive_avoid_notch)
                )
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.start_in_fullscreen_mode)
                    .setSingleChoiceItems(modes, pendingFullscreenMode?.value ?: 0) { dialog, which ->
                        val newMode = Settings.FullscreenMode.fromInt(which) ?: Settings.FullscreenMode.NONE
                        pendingFullscreenMode = newMode

                        // PERSIST IMMEDIATELY (Rescue Mode)
                        settings.fullscreenMode = newMode
                        settings.commit()

                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()

                        // Apply immediately to current UI
                        requireActivity().recreate()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        ))

        // The projection display and the second screen live on one page. Its rows save at once.
        items.add(SettingItem.SettingEntry(
            stableId = "displays",
            nameResId = R.string.displays,
            helpResId = R.string.displays_help,
            value = DisplaysChoices.summaryText(requireContext(), settings),
            searchKeywords = DisplaysChoices.searchKeywords(requireContext(), settings),
            onClick = {
                confirmDiscardThen {
                    try {
                        findNavController().navigate(R.id.action_settingsFragment_to_displaysSettingsFragment)
                    } catch (e: Exception) {
                        // Failover
                    }
                }
            }
        ))

        // Video fit: how a mismatched-aspect video is fitted into the panel (object-fit style).
        items.add(SettingItem.SettingEntry(
            stableId = "videoFitMode",
            nameResId = R.string.video_fit_mode,
            helpResId = R.string.video_fit_mode_help,
            value = resources.getStringArray(R.array.video_fit_mode)[(pendingVideoFitMode ?: settings.videoFitMode).value],
            searchKeywords = resources.getStringArray(R.array.video_fit_mode).joinToString(" "),
            onClick = { _ ->
                val fitOptions = resources.getStringArray(R.array.video_fit_mode)
                val currentIdx = (pendingVideoFitMode ?: settings.videoFitMode).value
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.change_video_fit_mode)
                    .setSingleChoiceItems(fitOptions, currentIdx) { dialog, which ->
                        pendingVideoFitMode = Settings.VideoFitMode.fromInt(which) ?: Settings.VideoFitMode.FILL
                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "dpiPixelDensity",
            nameResId = R.string.dpi,
            helpResId = R.string.dpi_screen_help,
            value = dpiRowValue(),
            searchKeywords = if (settings.showsCarPlay()) "dpi density scale carplay apple" else "dpi density scale",
            onClick = {
                try {
                    findNavController().navigate(R.id.action_settingsFragment_to_dpiSettingsFragment)
                } catch (e: Exception) {
                    // Failover
                }
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "customInsets",
            nameResId = R.string.custom_insets,
            helpResId = R.string.custom_insets_help,
            value = "${pendingInsetLeft ?: 0}, ${pendingInsetTop ?: 0}, ${pendingInsetRight ?: 0}, ${pendingInsetBottom ?: 0}",
            onClick = {
                showCustomInsetsDialog()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "pixelAspectRatioE4",
            nameResId = R.string.pixel_aspect_ratio,
            helpResId = R.string.pixel_aspect_ratio_help,
            value = if ((pendingPixelAspectRatioE4 ?: 10000) <= 0) "10000" else pendingPixelAspectRatioE4.toString(),
            onClick = { _ ->
                showNumericInputDialog(
                    context = requireContext(),
                    title = getString(R.string.enter_pixel_aspect_ratio_value),
                    message = null,
                    initialValue = if ((pendingPixelAspectRatioE4 ?: 10000) <= 0) 10000 else (pendingPixelAspectRatioE4 ?: 10000),
                    onConfirm = { newVal ->
                        pendingPixelAspectRatioE4 = if (newVal <= 0) 10000 else newVal
                        checkChanges()
                        updateSettingsList()
                    }
                )
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "viewMode",
            nameResId = R.string.view_mode,
            helpResId = R.string.view_mode_help,
            searchKeywords = kw(R.string.surface_view, R.string.texture_view, R.string.gles_view),
            value = when (pendingViewMode) {
                Settings.ViewMode.SURFACE -> getString(R.string.surface_view)
                Settings.ViewMode.TEXTURE -> getString(R.string.texture_view)
                Settings.ViewMode.GLES -> getString(R.string.gles_view)
                else -> getString(R.string.surface_view)
            },
            onClick = { _ ->
                val viewModes = arrayOf(getString(R.string.surface_view), getString(R.string.texture_view), getString(R.string.gles_view))
                val currentIdx = pendingViewMode?.value ?: settings.viewMode.value
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.change_view_mode)
                    .setSingleChoiceItems(viewModes, currentIdx) { dialog, which ->
                        Settings.ViewMode.fromInt(which)?.let { pendingViewMode = it }
                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "hudMirroring",
            nameResId = R.string.hud_mirroring,
            descriptionResId = R.string.hud_mirroring_summary,
            helpResId = R.string.hud_mirroring_description,
            isChecked = pendingHudMirroring ?: false,
            onCheckedChanged = { isChecked ->
                pendingHudMirroring = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // --- Video Settings ---
        items.add(SettingItem.CategoryHeader("video", R.string.category_video))

        items.add(SettingItem.SettingEntry(
            stableId = "videoCodec",
            nameResId = R.string.video_codec,
            helpResId = R.string.video_codec_help,
            value = pendingVideoCodec ?: settings.videoCodec,
            searchKeywords = "Auto H.264 H.265",
            onClick = { _ ->
                val codecs = arrayOf("Auto", "H.264", "H.265")
                val currentCodecIndex = codecs.indexOf(pendingVideoCodec)
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.video_codec)
                    .setSingleChoiceItems(codecs, currentCodecIndex) { dialog, which ->
                        pendingVideoCodec = codecs[which]
                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "fpsLimit",
            nameResId = R.string.fps_limit,
            helpResId = R.string.fps_limit_help,
            value = "${pendingFpsLimit} FPS",
            onClick = { _ ->
                val fpsOptions = arrayOf("30", "60")
                val currentFpsIndex = fpsOptions.indexOf(pendingFpsLimit.toString())
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.fps_limit)
                    .setSingleChoiceItems(fpsOptions, currentFpsIndex) { dialog, which ->
                        pendingFpsLimit = fpsOptions[which].toInt()
                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        // Beside the two rows it overrides, because that is where a user looking at 1080p/60 and
        // not getting it will come looking.
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "narrowBandProfileCap",
            nameResId = R.string.narrow_band_profile_cap,
            descriptionResId = R.string.narrow_band_profile_cap_summary,
            helpResId = R.string.narrow_band_profile_cap_description,
            isChecked = pendingNarrowBandProfileCap ?: settings.narrowBandProfileCap,
            searchKeywords = "2.4 GHz band resolution fps limit hotspot wifi direct video",
            onCheckedChanged = { isChecked ->
                pendingNarrowBandProfileCap = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "forceSoftwareDecoding",
            nameResId = R.string.force_software_decoding,
            descriptionResId = R.string.force_software_decoding_description,
            helpResId = R.string.force_software_decoding_help,
            isChecked = pendingForceSoftware ?: settings.forceSoftwareDecoding,
            onCheckedChanged = { isChecked ->
                pendingForceSoftware = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        if (pendingForceSoftware == true) {
            items.add(SettingItem.SettingEntry(
                stableId = "softwareVideoDecoder",
                nameResId = R.string.software_video_decoder,
                helpResId = R.string.software_video_decoder_help,
                value = when (pendingSoftwareVideoDecoder) {
                    Settings.SoftwareVideoDecoder.DEVICE_MEDIACODEC -> getString(R.string.software_video_decoder_device)
                    Settings.SoftwareVideoDecoder.BUNDLED_FFMPEG -> getString(R.string.software_video_decoder_bundled)
                    null -> ""
                },
                onClick = { _ ->
                    val decoders = arrayOf(
                        getString(R.string.software_video_decoder_bundled),
                        getString(R.string.software_video_decoder_device)
                    )
                    val decoderValues = arrayOf(
                        Settings.SoftwareVideoDecoder.BUNDLED_FFMPEG,
                        Settings.SoftwareVideoDecoder.DEVICE_MEDIACODEC
                    )
                    val currentDecoderIndex = decoderValues.indexOf(pendingSoftwareVideoDecoder).coerceAtLeast(0)
                    MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                        .setTitle(R.string.software_video_decoder)
                        .setSingleChoiceItems(decoders, currentDecoderIndex) { dialog, which ->
                            pendingSoftwareVideoDecoder = decoderValues[which]
                            checkChanges()
                            dialog.dismiss()
                            updateSettingsList()
                        }
                        .show()
                }
            ))
        }

        // Safe to try: the configure ladder falls back on its own if the decoder rejects the key.
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "debugVideoLowLatency",
            nameResId = R.string.debug_video_low_latency,
            descriptionResId = R.string.debug_video_low_latency_summary,
            helpResId = R.string.debug_video_low_latency_description,
            isChecked = pendingDebugVideoLowLatency ?: settings.debugVideoLowLatency,
            searchKeywords = "low latency vendor key decoder mediatek amlogic qualcomm exynos",
            onCheckedChanged = { isChecked ->
                pendingDebugVideoLowLatency = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // --- Audio Settings ---
        items.add(SettingItem.CategoryHeader("audio", R.string.category_audio))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "enableAudioSink",
            nameResId = R.string.enable_audio_sink,
            descriptionResId = R.string.enable_audio_sink_summary,
            helpResId = R.string.enable_audio_sink_description,
            isChecked = pendingEnableAudioSink ?: settings.enableAudioSink,
            onCheckedChanged = { isChecked ->
                pendingEnableAudioSink = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        if (pendingEnableAudioSink == true) {
            // The owner's request: keep the map's voice, drop music and calls. Under Audio Sink
            // because it narrows what that setting announces; a maps-only session with the sink
            // off would simply be the sink-off session, so it is not offered there.
            items.add(SettingItem.ToggleSettingEntry(
                stableId = "mapsAudioOnly",
                nameResId = R.string.maps_audio_only,
                descriptionResId = R.string.maps_audio_only_summary,
                helpResId = R.string.maps_audio_only_description,
                isChecked = pendingMapsAudioOnly ?: settings.mapsAudioOnly,
                searchKeywords = "maps navigation guidance only no music no calls phone telephony media",
                onCheckedChanged = { isChecked ->
                    pendingMapsAudioOnly = isChecked
                    checkChanges()
                    updateSettingsList()
                }
            ))

            items.add(SettingItem.ToggleSettingEntry(
                stableId = "staticAudioFocus",
                nameResId = R.string.static_audio_focus,
                descriptionResId = R.string.static_audio_focus_summary,
                helpResId = R.string.static_audio_focus_description,
                isChecked = pendingStaticAudioFocus ?: false,
                onCheckedChanged = { isChecked ->
                    pendingStaticAudioFocus = isChecked
                    checkChanges()
                    updateSettingsList()
                }
            ))

            // Applies to both focus routes: the dynamic one that runs while an AA audio channel
            // plays, and static mode's permanent grab at connect.
            val focusModes = listOf(
                PlaybackFocusPolicy.Mode.AUTO,
                PlaybackFocusPolicy.Mode.ALWAYS,
                PlaybackFocusPolicy.Mode.NEVER
            )
            val currentMode = pendingPlaybackFocusMode ?: PlaybackFocusPolicy.Mode.AUTO
            items.add(SettingItem.SegmentedButtonSettingEntry(
                stableId = "playbackFocusMode",
                nameResId = R.string.playback_focus_mode,
                helpResId = R.string.playback_focus_mode_help,
                options = listOf(
                    getString(R.string.playback_focus_mode_auto),
                    getString(R.string.playback_focus_mode_always),
                    getString(R.string.playback_focus_mode_never)
                ),
                selectedIndex = focusModes.indexOf(currentMode).coerceAtLeast(0),
                onOptionSelected = { index ->
                    pendingPlaybackFocusMode = focusModes.getOrElse(index) { PlaybackFocusPolicy.Mode.AUTO }
                    checkChanges()
                    updateSettingsList()
                }
            ))

            // The help above is written for the dynamic path, which takes focus only while
            // audio plays. Static mode takes it for the whole session, so say so rather than
            // maintaining a second set of three.
            if (pendingStaticAudioFocus == true) {
                items.add(SettingItem.InfoBanner(
                    stableId = "playbackFocusModeStaticHint",
                    textResId = R.string.playback_focus_mode_static_hint
                ))
            }
        }

        // Steps rather than a gain curve, so one setting works on this head unit's stream and, as
        // Android Auto volume keys, on the phone. The help text quotes SpeedVolumePolicy's numbers.
        val speedVolumeModes = listOf(
            SpeedVolumePolicy.Mode.OFF,
            SpeedVolumePolicy.Mode.LOW,
            SpeedVolumePolicy.Mode.HIGH
        )
        val currentSpeedVolumeMode = pendingSpeedVolumeMode ?: SpeedVolumePolicy.Mode.OFF
        items.add(SettingItem.SegmentedButtonSettingEntry(
            stableId = "speedVolumeMode",
            nameResId = R.string.speed_volume,
            helpResId = R.string.speed_volume_help,
            options = listOf(
                getString(R.string.speed_volume_off),
                getString(R.string.speed_volume_low),
                getString(R.string.speed_volume_high)
            ),
            selectedIndex = speedVolumeModes.indexOf(currentSpeedVolumeMode).coerceAtLeast(0),
            onOptionSelected = { index ->
                pendingSpeedVolumeMode = speedVolumeModes.getOrElse(index) { SpeedVolumePolicy.Mode.OFF }
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "audioStreamSettings",
            nameResId = R.string.audio_stream_settings,
            value = getString(R.string.audio_stream_settings_description),
            searchKeywords = kw(
                R.string.audio_routing,
                R.string.separate_audio_streams,
                R.string.audio_channel_media,
                R.string.audio_channel_guidance,
                R.string.audio_channel_system
            ),
            onClick = { _ ->
                findNavController().navigate(R.id.action_settingsFragment_to_audioStreamSettingsFragment)
            }
        ))

        if (Build.VERSION.SDK_INT >= 26) {
            items.add(SettingItem.ToggleSettingEntry(
                stableId = "useAAudioOutput",
                nameResId = R.string.aaudio_output,
                descriptionResId = R.string.aaudio_output_description,
                helpResId = R.string.aaudio_output_help,
                isChecked = pendingUseAAudioOutput ?: settings.useAAudioOutput,
                onCheckedChanged = { isChecked ->
                    pendingUseAAudioOutput = isChecked
                    checkChanges()
                    updateSettingsList()
                }
            ))
        }

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "useAacAudio",
            nameResId = R.string.use_aac_audio,
            descriptionResId = R.string.use_aac_audio_summary,
            helpResId = R.string.use_aac_audio_description,
            isChecked = pendingUseAacAudio ?: settings.useAacAudio,
            onCheckedChanged = { isChecked ->
                pendingUseAacAudio = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "attachHwDspEqualizer",
            nameResId = R.string.attach_hw_dsp_equalizer,
            descriptionResId = R.string.attach_hw_dsp_equalizer_summary,
            helpResId = R.string.attach_hw_dsp_equalizer_description,
            isChecked = pendingAttachHwDspEqualizer ?: false,
            onCheckedChanged = { isChecked ->
                pendingAttachHwDspEqualizer = isChecked
                requiresRestart = true
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "syncMediaSessionAaMetadata",
            nameResId = R.string.sync_media_session_aa_metadata,
            descriptionResId = R.string.sync_media_session_aa_metadata_summary,
            helpResId = R.string.sync_media_session_aa_metadata_description,
            isChecked = pendingSyncMediaSessionAaMetadata ?: settings.syncMediaSessionWithAaMetadata,
            onCheckedChanged = { isChecked ->
                pendingSyncMediaSessionAaMetadata = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "autoResumePlaybackOnReconnect",
            nameResId = R.string.auto_resume_playback_on_reconnect,
            descriptionResId = R.string.auto_resume_playback_on_reconnect_summary,
            helpResId = R.string.auto_resume_playback_on_reconnect_description,
            isChecked = pendingAutoResumePlaybackOnReconnect ?: settings.autoResumePlaybackOnReconnect,
            onCheckedChanged = { isChecked ->
                pendingAutoResumePlaybackOnReconnect = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "micSettings",
            nameResId = R.string.microphone_settings,
            value = getString(R.string.microphone_settings_description),
            searchKeywords = kw(R.string.mic_sample_rate, R.string.use_head_unit_microphone),
            onClick = { _ ->
                findNavController().navigate(R.id.action_settingsFragment_to_micSettingsFragment)
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "audioVolumeOffsets",
            nameResId = R.string.audio_volume_offset,
            helpResId = R.string.audio_volume_offset_help,
            value = "${(100 + (pendingMediaVolumeOffset ?: 0))}% / ${(100 + (pendingGuidanceVolumeOffset ?: 0))}% / ${(100 + (pendingSystemVolumeOffset ?: 0))}%",
            onClick = {
                showAudioOffsetsDialog()
            }
        ))

        val matchingModes = com.andrerinas.openheadunit.decoder.audio.AudioTimeCorrectionMode.entries
        val matchingLabels = arrayOf(getString(R.string.audio_matching_ohu), getString(R.string.audio_matching_wsola),
            getString(R.string.audio_matching_phase_vocoder), getString(R.string.audio_matching_phase_vocoder_short),
            getString(R.string.audio_matching_phase_gradient))
        val matchingIndex = matchingModes.indexOf(pendingAudioTimeCorrectionMode ?: settings.audioMatchingMode)
        items.add(SettingItem.SettingEntry(
            stableId = "audioMatchingMode",
            nameResId = R.string.audio_matching_mode,
            helpResId = R.string.audio_matching_mode_help,
            value = matchingLabels[matchingIndex],
            searchKeywords = kw(R.string.audio_matching_ohu, R.string.audio_matching_wsola, R.string.audio_matching_phase_vocoder, R.string.audio_matching_phase_vocoder_short, R.string.audio_matching_phase_gradient),
            onClick = {
                val builder = AlertDialog.Builder(requireContext())
                val hints = intArrayOf(R.string.audio_matching_ohu_hint, R.string.audio_matching_wsola_hint,
                    R.string.audio_matching_phase_vocoder_hint, R.string.audio_matching_phase_vocoder_short_hint,
                    R.string.audio_matching_phase_gradient_hint)
                val options = matchingLabels.mapIndexed { index, label ->
                    getString(R.string.audio_matching_option, label, getString(hints[index]))
                }
                val adapter = ArrayAdapter(
                    builder.context, R.layout.item_audio_matching_choice, options
                )
                builder.setTitle(R.string.audio_matching_mode)
                    .setSingleChoiceItems(adapter, matchingIndex) { dialog, which ->
                        pendingAudioTimeCorrectionMode = matchingModes[which]
                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }.show()
            }
        ))
        items.add(SettingItem.InfoBanner(
            stableId = "audioMatchingModeHint",
            textResId = R.string.audio_matching_description
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "audioLatencyMultiplier",
            nameResId = R.string.audio_latency_multiplier,
            descriptionResId = R.string.audio_latency_multiplier_description,
            helpResId = R.string.audio_latency_multiplier_help,
            value = "${pendingAudioLatencyMultiplier}x",
            onClick = { _ ->
                val options = arrayOf(
                    "1x (lowest latency)", "2x (low latency)", "4x (medium)",
                    "8x (deep)", "16x (deepest, default)"
                )
                val values = intArrayOf(1, 2, 4, 8, 16)
                val currentIndex = values.indexOf(pendingAudioLatencyMultiplier ?: com.andrerinas.openheadunit.decoder.audio.AudioJitterBufferPolicy.DEFAULT_MULTIPLIER).coerceAtLeast(0)
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.audio_latency_multiplier)
                    .setSingleChoiceItems(options, currentIndex) { dialog, which ->
                        pendingAudioLatencyMultiplier = values[which]
                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "audioQueueCapacity",
            nameResId = R.string.audio_queue_capacity,
            helpResId = R.string.audio_queue_capacity_help,
            value = if (pendingAudioQueueCapacity == 0) "Unbounded (Legacy)" else "${pendingAudioQueueCapacity} chunks",
            onClick = { _ ->
                val options = arrayOf("10 chunks (Low Latency)", "20 chunks (Balanced)", "50 chunks (High Latency)", "Unbounded (Max Backlog)")
                val values = intArrayOf(10, 20, 50, 0)
                val currentIndex = values.indexOf(pendingAudioQueueCapacity ?: 0).coerceAtLeast(0)
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.audio_queue_capacity)
                    .setSingleChoiceItems(options, currentIndex) { dialog, which ->
                        pendingAudioQueueCapacity = values[which]
                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                .show()
            }
        ))

        // --- Automation ---
        items.add(SettingItem.CategoryHeader("automation", R.string.category_automation))

        items.add(SettingItem.SettingEntry(
            stableId = "autoStartSettings",
            nameResId = R.string.auto_start_settings,
            value = getString(R.string.auto_start_settings_description),
            searchKeywords = kw(
                R.string.auto_start_on_boot_label, R.string.auto_start_screen_on_label,
                R.string.auto_start_usb_connect_label, R.string.auto_start_usb_open_label,
                R.string.auto_start_bt_label, R.string.auto_start_wifi_label,
                R.string.auto_disconnect_bt_label
            ),
            onClick = {
                try {
                    findNavController().navigate(R.id.action_settingsFragment_to_autoStartFragment)
                } catch (e: Exception) { }
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "autoConnectSettings",
            nameResId = R.string.auto_connect_settings,
            value = getAutoConnectSummary(),
            searchKeywords = kw(
                R.string.auto_connect_last_session, R.string.auto_connect_single_usb,
                R.string.auto_start_self_mode
            ),
            onClick = {
                try {
                    findNavController().navigate(R.id.action_settingsFragment_to_autoConnectFragment)
                } catch (e: Exception) { }
            }
        ))

        val isCarLauncherActive = (pendingEnableCarLauncher ?: settings.enableCarLauncher) ||
            CarLauncherManager.isDefaultLauncher(requireContext())

        if (!isCarLauncherActive) {
            items.add(SettingItem.ToggleSettingEntry(
                stableId = "killOnDisconnect",
                nameResId = R.string.kill_on_disconnect,
                descriptionResId = R.string.kill_on_disconnect_description,
                helpResId = R.string.kill_on_disconnect_help,
                isChecked = pendingKillOnDisconnect ?: settings.rawKillOnDisconnect,
                onCheckedChanged = { isChecked ->
                    if (isChecked) {
                        val conflicts = getKillOnDisconnectConflicts()
                        val hasAutoStartOnBoot = settings.autoStartOnBoot
                        val hasAutoStartOnScreenOn = settings.autoStartOnScreenOn
                        if (conflicts.isNotEmpty() || hasAutoStartOnBoot || hasAutoStartOnScreenOn) {
                            pendingKillOnDisconnect = true
                            updateSettingsList()
                            showKillOnDisconnectWarning(conflicts, hasAutoStartOnBoot, hasAutoStartOnScreenOn)
                        } else {
                            pendingKillOnDisconnect = true
                            checkChanges()
                            updateSettingsList()
                        }
                    } else {
                        pendingKillOnDisconnect = false
                        checkChanges()
                        updateSettingsList()
                    }
                }
            ))
        }

        // The call raise runs on every unit, so the toggle shows on every unit.
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "raiseProjectionDuringCall",
            nameResId = R.string.raise_projection_during_call,
            descriptionResId = R.string.raise_projection_during_call_summary,
            helpResId = R.string.raise_projection_during_call_description,
            isChecked = pendingRaiseProjectionDuringCall ?: settings.raiseProjectionDuringCall,
            onCheckedChanged = { isChecked ->
                pendingRaiseProjectionDuringCall = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // Shown on every unit: a read of the radio's Hands-Free support is not reliable.
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "keepCallsOnPhone",
            nameResId = R.string.keep_calls_on_phone,
            descriptionResId = R.string.keep_calls_on_phone_summary,
            helpResId = R.string.keep_calls_on_phone_description,
            isChecked = pendingKeepCallsOnPhone ?: settings.keepCallsOnPhone,
            onCheckedChanged = { isChecked ->
                pendingKeepCallsOnPhone = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // Map and directions over a locked unit; nothing a person at the unit does reaches the phone.
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "showOverLockScreen",
            nameResId = R.string.show_over_lock_screen,
            descriptionResId = R.string.show_over_lock_screen_summary,
            helpResId = R.string.show_over_lock_screen_help,
            isChecked = pendingShowOverLockScreen ?: settings.showOverLockScreen,
            onCheckedChanged = { isChecked ->
                pendingShowOverLockScreen = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // What a locked unit may still do. Only offered while the projection shows over the lock screen.
        if (pendingShowOverLockScreen ?: settings.showOverLockScreen) {
            // The night overlay in place of the picture: no map, no saved places, no pop-ups.
            items.add(SettingItem.ToggleSettingEntry(
                stableId = "nightOverlayWhileLocked",
                nameResId = R.string.night_overlay_while_locked,
                descriptionResId = R.string.night_overlay_while_locked_summary,
                helpResId = R.string.night_overlay_while_locked_help,
                isChecked = pendingNightOverlayWhileLocked ?: settings.nightOverlayWhileLocked,
                onCheckedChanged = { isChecked ->
                    pendingNightOverlayWhileLocked = isChecked
                    checkChanges()
                    updateSettingsList()
                }
            ))

            items.add(SettingItem.ToggleSettingEntry(
                stableId = "lockedGestures",
                nameResId = R.string.locked_gestures,
                descriptionResId = R.string.locked_gestures_summary,
                helpResId = R.string.locked_gestures_help,
                isChecked = pendingLockedGestures ?: settings.lockedGestures,
                onCheckedChanged = { isChecked ->
                    pendingLockedGestures = isChecked
                    checkChanges()
                    updateSettingsList()
                }
            ))

            // An unlocked unit stays open while the projection keeps the screen on; this locks it again.
            val relockChoices = IdleRelockPolicy.CHOICES_SECONDS
            val relockSeconds = IdleRelockPolicy.normalize(pendingRelockIdleSeconds ?: settings.relockIdleSeconds)
            val relockLabels = relockChoices.map { relockIdleLabel(it) }.toTypedArray()
            items.add(SettingItem.SettingEntry(
                stableId = "relockIdle",
                nameResId = R.string.relock_idle,
                descriptionResId = R.string.relock_idle_summary,
                helpResId = R.string.relock_idle_help,
                value = relockIdleLabel(relockSeconds),
                onClick = { _ ->
                    MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                        .setTitle(R.string.relock_idle)
                        .setSingleChoiceItems(relockLabels, relockChoices.indexOf(relockSeconds)) { dialog, which ->
                            pendingRelockIdleSeconds = relockChoices[which]
                            checkChanges()
                            dialog.dismiss()
                            updateSettingsList()
                        }
                        .show()
                }
            ))

            // Locking needs the same device admin grant as "Turn the screen off too".
            if (relockSeconds > 0) {
                val granted = ScreenPower.hasLockGrant(requireContext())
                items.add(SettingItem.SettingEntry(
                    stableId = "relockScreenGrant",
                    nameResId = R.string.external_power_grant_label,
                    value = getString(if (granted) R.string.external_power_grant_allowed else R.string.external_power_grant_missing),
                    onClick = { _ ->
                        if (granted) confirmRemoveScreenOffGrant(this@SettingsFragment, "SettingsFragment") { updateSettingsList() }
                        else requestScreenOffGrant(requireContext(), "SettingsFragment")
                    }
                ))
                items.add(SettingItem.InfoBanner(
                    stableId = "relockScreenGrantHint",
                    textResId = R.string.external_power_grant_uninstall_hint
                ))
            }
        }

        if (!isCarLauncherActive) {
            val exitActions = arrayOf(
                getString(R.string.aa_exit_action_oem_launcher),
                getString(R.string.aa_exit_action_app_home),
                getString(R.string.aa_exit_action_disconnect),
                getString(R.string.aa_exit_action_dialog)
            )
            val currentExitActionIdx = (pendingAaExitAction ?: settings.rawAaExitAction).value
            items.add(SettingItem.SettingEntry(
                stableId = "aaExitAction",
                nameResId = R.string.pref_aa_exit_action_title,
                descriptionResId = R.string.pref_aa_exit_action_summary,
                helpResId = R.string.pref_aa_exit_action_help,
                value = exitActions.getOrElse(currentExitActionIdx) { exitActions[0] },
                onClick = { _ ->
                    MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                        .setTitle(R.string.pref_aa_exit_action_title)
                        .setSingleChoiceItems(exitActions, currentExitActionIdx) { dialog, which ->
                            Settings.ExitAction.fromInt(which)?.let { pendingAaExitAction = it }
                            checkChanges()
                            dialog.dismiss()
                            updateSettingsList()
                        }
                        .show()
                }
            ))
        }

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "exitStopsEverything",
            nameResId = R.string.exit_stops_everything,
            descriptionResId = R.string.exit_stops_everything_summary,
            helpResId = R.string.exit_stops_everything_help,
            isChecked = pendingExitStopsEverything ?: settings.exitStopsEverything,
            onCheckedChanged = { isChecked ->
                pendingExitStopsEverything = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // Lets automation apps such as Tasker rewrite this unit's setup and drive the log
        // capture. Connecting and disconnecting work with this off.
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "allowExternalConfiguration",
            nameResId = R.string.allow_external_configuration,
            descriptionResId = R.string.allow_external_configuration_summary,
            helpResId = R.string.allow_external_configuration_description,
            isChecked = pendingAllowExternalConfiguration ?: settings.allowExternalConfiguration,
            onCheckedChanged = { isChecked ->
                pendingAllowExternalConfiguration = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // --- Input Settings ---
        items.add(SettingItem.CategoryHeader("input", R.string.category_input))

        items.add(SettingItem.SettingEntry(
            stableId = "keymap",
            nameResId = R.string.keymap,
            value = getString(R.string.keymap_description),
            searchKeywords = kw(
                R.string.action_search_keywords, R.string.action_launch_app,
                R.string.gesture_action_exit_dialog, R.string.gesture_action_toggle_fullscreen,
                R.string.gesture_action_night_overlay, R.string.gesture_action_dim_screen
            ),
            onClick = { _ ->
                try {
                    findNavController().navigate(R.id.action_settingsFragment_to_keymapFragment)
                } catch (e: Exception) {
                    // Failover
                }
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "gestures",
            nameResId = R.string.gestures,
            value = getString(R.string.gestures_description),
            searchKeywords = kw(
                R.string.action_search_keywords, R.string.action_launch_app,
                R.string.gesture_action_exit_dialog, R.string.gesture_action_toggle_fullscreen,
                R.string.gesture_action_night_overlay, R.string.gesture_action_dim_screen
            ),
            onClick = { _ ->
                findNavController().navigate(R.id.action_settingsFragment_to_gesturesFragment)
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "enableRotary",
            nameResId = R.string.enable_rotary,
            descriptionResId = R.string.enable_rotary_summary,
            helpResId = R.string.enable_rotary_description,
            isChecked = pendingEnableRotary ?: false,
            onCheckedChanged = { isChecked ->
                pendingEnableRotary = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // Media buttons only. The rotary controller, D-pad and the rest are never affected by this,
        // which is the point: the head unit's Bluetooth side competes for the transport controls
        // and for nothing else.
        val mediaKeyModes = listOf(
            MediaKeyRoutingPolicy.Mode.ALWAYS,
            MediaKeyRoutingPolicy.Mode.AUTO,
            MediaKeyRoutingPolicy.Mode.NEVER
        )
        val currentMediaKeyMode = pendingMediaKeyRouting ?: MediaKeyRoutingPolicy.Mode.ALWAYS
        items.add(SettingItem.SegmentedButtonSettingEntry(
            stableId = "mediaKeyRouting",
            nameResId = if (settings.showsAndroidAuto()) R.string.media_key_routing else R.string.media_key_routing_carplay,
            helpResId = R.string.media_key_routing_help,
            options = listOf(
                getString(R.string.media_key_routing_always),
                getString(R.string.media_key_routing_auto),
                getString(R.string.media_key_routing_never)
            ),
            selectedIndex = mediaKeyModes.indexOf(currentMediaKeyMode).coerceAtLeast(0),
            onOptionSelected = { index ->
                pendingMediaKeyRouting = mediaKeyModes.getOrElse(index) { MediaKeyRoutingPolicy.Mode.ALWAYS }
                checkChanges()
                updateSettingsList()
            }
        ))

        // Only worth saying once the setting is actually holding something back: the reason to reach
        // for this is a doubled track skip, and the fear it raises is losing the rotary with it.
        if (currentMediaKeyMode != MediaKeyRoutingPolicy.Mode.ALWAYS) {
            items.add(SettingItem.InfoBanner(
                stableId = "mediaKeyRoutingScopeHint",
                textResId = R.string.media_key_routing_hint_common
            ))
        }

        // For a phone that plays its own audio: with Audio Sink on, this head unit plays the sound
        // and its own volume is the one that matters, so this stays a choice and is off by default.
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "volumeKeysToPhone",
            nameResId = R.string.volume_keys_to_phone,
            descriptionResId = R.string.volume_keys_to_phone_summary,
            helpResId = R.string.volume_keys_to_phone_help,
            isChecked = pendingVolumeKeysToPhone ?: settings.volumeKeysToPhone,
            onCheckedChanged = { isChecked ->
                pendingVolumeKeysToPhone = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // --- Navigation Settings ---
        items.add(SettingItem.CategoryHeader("navigation", R.string.category_navigation))

        // The GPS source choice (this device vs the connected phone) only applies when a phone is
        // connected. With Self Mode as the only connection there is no phone, so hide it.
        if (settings.showsExternalGps()) {
            items.add(SettingItem.ToggleSettingEntry(
                stableId = "gpsNavigation",
                nameResId = R.string.gps_for_navigation,
                descriptionResId = R.string.gps_for_navigation_description,
                helpResId = R.string.gps_for_navigation_help,
                searchKeywords = "gps location position maps navigation phone",
                isChecked = pendingUseGps ?: settings.useGpsForNavigation,
                onCheckedChanged = { isChecked ->
                    pendingUseGps = isChecked
                    checkChanges()
                    updateSettingsList()
                }
            ))
        }

        // Github flavor only, through ReportStoppedControl. Written at once rather than on Save, and
        // kept out of SettingsPendingCopy and backups: it arms the next connection, which clears it.
        if (ReportStoppedControl.isAvailable()) {
            items.add(SettingItem.ToggleSettingEntry(
                stableId = "reportStoppedNextConnection",
                nameResId = ReportStoppedControl.rowNameRes,
                descriptionResId = ReportStoppedControl.rowDescriptionRes,
                helpResId = ReportStoppedControl.rowHelpRes,
                searchKeywords = "test stopped parked speed gear parking brake video",
                isChecked = settings.reportStoppedNextConnection,
                onCheckedChanged = { isChecked ->
                    settings.reportStoppedNextConnection = isChecked
                    updateSettingsList()
                }
            ))
        }

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "showNavigationNotifications",
            nameResId = R.string.show_navigation_notifications,
            descriptionResId = R.string.show_navigation_notifications_description,
            helpResId = R.string.show_navigation_notifications_help,
            isChecked = pendingShowNavigationNotifications ?: settings.showNavigationNotifications,
            onCheckedChanged = { isChecked ->
                pendingShowNavigationNotifications = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // Github flavor only, through NavigationShareControl: the copy lives in that flavor's
        // resources, and the Play Store build keeps the broadcast to the signature permission.
        if (NavigationShareControl.isAvailable()) {
            val sharePackages = pendingNavigationUpdateSharePackages ?: settings.navigationUpdateSharePackages
            items.add(SettingItem.SettingEntry(
                stableId = "navigationUpdateShareApps",
                nameResId = NavigationShareControl.rowNameRes,
                descriptionResId = NavigationShareControl.rowDescriptionRes,
                helpResId = NavigationShareControl.rowHelpRes,
                value = NavigationSharePicker.summaryFor(requireContext(), sharePackages),
                searchKeywords = "navigation broadcast share app status bar dashboard road distance eta turn",
                onClick = { _ ->
                    NavigationSharePicker.show(requireContext(), sharePackages) { chosen ->
                        pendingNavigationUpdateSharePackages = chosen
                        checkChanges()
                        updateSettingsList()
                    }
                }
            ))
        }

        // --- Theming Settings ---
        items.add(SettingItem.CategoryHeader("theming", R.string.category_theming))

        items.add(SettingItem.SettingEntry(
            stableId = "loadingScreen",
            nameResId = R.string.loading_screen,
            value = if (settings.loadingScreenMediaPath.isNullOrEmpty())
                getString(R.string.loading_screen_default)
            else getString(R.string.loading_screen_custom),
            onClick = {
                findNavController().navigate(R.id.action_settingsFragment_to_loadingScreenFragment)
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "customization",
            nameResId = R.string.customization_title,
            value = getString(R.string.customization_description),
            onClick = {
                findNavController().navigate(R.id.action_settingsFragment_to_customizationFragment)
            }
        ))

        val appThemeTitles = resources.getStringArray(R.array.app_theme)
        val nightModeTitles = resources.getStringArray(R.array.night_mode)
        val darkModeValue = "${getString(R.string.app_theme_short)}: ${appThemeTitles[settings.appTheme.value]} · " +
                "${getString(R.string.night_mode_short)}: ${nightModeTitles[settings.nightMode.value]}"
        items.add(SettingItem.SettingEntry(
            stableId = "darkModeSettings",
            nameResId = R.string.dark_mode_settings,
            value = darkModeValue,
            searchKeywords = kw(
                R.string.night_mode, R.string.app_theme, R.string.threshold_light_title,
                R.string.threshold_brightness_title, R.string.monochrome_icons,
                R.string.use_gradient_background, R.string.use_extreme_dark, R.string.aa_monochrome,
                R.string.sunrise_location_title, R.string.location_section
            ),
            onClick = {
                try {
                    findNavController().navigate(R.id.action_settingsFragment_to_darkModeFragment)
                } catch (e: Exception) {
                    // Failover
                }
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "hideClock",
            nameResId = R.string.hide_clock_label,
            descriptionResId = R.string.hide_clock_summary,
            helpResId = R.string.hide_clock_help,
            isChecked = pendingHideClock ?: settings.hideClock,
            onCheckedChanged = { isChecked ->
                pendingHideClock = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "hidePhoneSignal",
            nameResId = R.string.hide_phone_signal_label,
            descriptionResId = R.string.might_broken_on_newer_aa_versions,
            helpResId = R.string.hide_phone_signal_help,
            isChecked = pendingHidePhoneSignal ?: settings.hidePhoneSignal,
            onCheckedChanged = { isChecked ->
                pendingHidePhoneSignal = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "hideBatteryLevel",
            nameResId = R.string.hide_battery_level_label,
            descriptionResId = R.string.might_broken_on_newer_aa_versions,
            helpResId = R.string.hide_battery_level_help,
            isChecked = pendingHideBatteryLevel ?: settings.hideBatteryLevel,
            onCheckedChanged = { isChecked ->
                pendingHideBatteryLevel = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "hideExitButton",
            nameResId = R.string.hide_exit_button_label,
            descriptionResId = R.string.hide_exit_button_summary,
            helpResId = R.string.hide_exit_button_help,
            isChecked = pendingHideExitButton ?: settings.hideExitButton,
            onCheckedChanged = { isChecked ->
                pendingHideExitButton = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))

        // --- More Features Settings ---
        items.add(SettingItem.CategoryHeader("moreFeatures", R.string.category_more_features))

        val isCarLauncherEnabled = pendingEnableCarLauncher ?: settings.enableCarLauncher

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "enableCarLauncher",
            nameResId = R.string.pref_enable_car_launcher_title,
            descriptionResId = R.string.pref_enable_car_launcher_summary,
            helpResId = R.string.pref_enable_car_launcher_help,
            isChecked = isCarLauncherEnabled,
            onCheckedChanged = { isChecked ->
                pendingEnableCarLauncher = isChecked
                CarLauncherManager.setLauncherEnabled(requireContext(), isChecked)
                if (isChecked && !CarLauncherManager.isDefaultLauncher(requireContext())) {
                    CarLauncherManager.promptSetDefaultLauncher(requireContext(), homeRoleLauncher)
                }
                checkChanges()
                updateSettingsList()
            }
        ))

        if (isCarLauncherEnabled) {
            val isDefault = CarLauncherManager.isDefaultLauncher(requireContext())
            items.add(SettingItem.SettingEntry(
                stableId = "setDefaultLauncher",
                nameResId = R.string.pref_set_default_launcher_title,
                helpResId = R.string.pref_set_default_launcher_help,
                value = getString(if (isDefault) R.string.pref_default_launcher_status_active else R.string.pref_default_launcher_status_inactive),
                onClick = {
                    CarLauncherManager.promptSetDefaultLauncher(requireContext(), homeRoleLauncher)
                }
            ))
        }

        val isFloatingButtonEnabled = pendingEnableFloatingButton ?: settings.enableFloatingButton

        items.add(SettingItem.ToggleSettingEntry(
            stableId = "enableFloatingButton",
            nameResId = R.string.pref_enable_floating_button_title,
            descriptionResId = R.string.pref_enable_floating_button_summary,
            helpResId = R.string.pref_enable_floating_button_help,
            isChecked = isFloatingButtonEnabled,
            onCheckedChanged = { isChecked ->
                pendingEnableFloatingButton = isChecked
                if (isChecked) {
                    FloatingButtonManager.requestOverlayPermission(requireContext())
                }
                checkChanges()
                updateSettingsList()
            }
        ))

        if (isFloatingButtonEnabled) {
            val connectionStatusMode = pendingFloatingButtonConnectionStatusMode ?: settings.floatingButtonConnectionStatusMode
            items.add(SettingItem.ToggleSettingEntry(
                stableId = "floatingButtonConnectionStatusMode",
                nameResId = R.string.pref_floating_button_connection_status_title,
                descriptionResId = R.string.pref_floating_button_connection_status_summary,
                helpResId = R.string.pref_floating_button_connection_status_help,
                isChecked = connectionStatusMode,
                onCheckedChanged = { isChecked ->
                    pendingFloatingButtonConnectionStatusMode = isChecked
                    checkChanges()
                }
            ))
            val size = pendingFloatingButtonSizeDp ?: settings.floatingButtonSizeDp
            items.add(SettingItem.SliderSettingEntry(
                stableId = "floatingButtonSizeDp",
                nameResId = R.string.pref_floating_button_size_title,
                helpResId = R.string.pref_floating_button_size_help,
                value = "${size}dp",
                sliderValue = size.toFloat(),
                valueFrom = 32f,
                valueTo = 120f,
                stepSize = 1f,
                onValueChanged = { newVal ->
                    pendingFloatingButtonSizeDp = newVal.toInt()
                    checkChanges()
                }
            ))

            val opacity = pendingFloatingButtonOpacityPercent ?: settings.floatingButtonOpacityPercent
            items.add(SettingItem.SliderSettingEntry(
                stableId = "floatingButtonOpacityPercent",
                nameResId = R.string.pref_floating_button_opacity_title,
                helpResId = R.string.pref_floating_button_opacity_help,
                value = "${opacity}%",
                sliderValue = opacity.toFloat(),
                valueFrom = 10f,
                valueTo = 100f,
                stepSize = 5f,
                onValueChanged = { newVal ->
                    pendingFloatingButtonOpacityPercent = newVal.toInt()
                    checkChanges()
                }
            ))

            if (connectionStatusMode) {
                val disconnectedOpacity = pendingFloatingButtonDisconnectedOpacityPercent ?: settings.floatingButtonDisconnectedOpacityPercent
                items.add(SettingItem.SliderSettingEntry(
                    stableId = "floatingButtonDisconnectedOpacityPercent",
                    nameResId = R.string.pref_floating_button_disconnected_opacity_title,
                    helpResId = R.string.pref_floating_button_disconnected_opacity_help,
                    value = "${disconnectedOpacity}%",
                    sliderValue = disconnectedOpacity.toFloat(),
                    valueFrom = 0f,
                    valueTo = 100f,
                    stepSize = 5f,
                    onValueChanged = { newVal ->
                        pendingFloatingButtonDisconnectedOpacityPercent = newVal.toInt()
                        checkChanges()
                    }
                ))
            }

            val xPos = pendingFloatingButtonXPercent ?: settings.floatingButtonXPercent
            items.add(SettingItem.SliderSettingEntry(
                stableId = "floatingButtonXPercent",
                nameResId = R.string.pref_floating_button_x_title,
                helpResId = R.string.pref_floating_button_position_help,
                value = "${xPos}%",
                sliderValue = xPos.toFloat(),
                valueFrom = 0f,
                valueTo = 100f,
                stepSize = 1f,
                onValueChanged = { newVal ->
                    pendingFloatingButtonXPercent = newVal.toInt()
                    checkChanges()
                }
            ))

            val yPos = pendingFloatingButtonYPercent ?: settings.floatingButtonYPercent
            items.add(SettingItem.SliderSettingEntry(
                stableId = "floatingButtonYPercent",
                nameResId = R.string.pref_floating_button_y_title,
                helpResId = R.string.pref_floating_button_position_help,
                value = "${yPos}%",
                sliderValue = yPos.toFloat(),
                valueFrom = 0f,
                valueTo = 100f,
                stepSize = 1f,
                onValueChanged = { newVal ->
                    pendingFloatingButtonYPercent = newVal.toInt()
                    checkChanges()
                }
            ))
        }

        items.add(SettingItem.SettingEntry(
            stableId = "oemAppManagement",
            nameResId = R.string.oem_app_management,
            helpResId = R.string.oem_app_management_help,
            value = if (pendingAutoKillOemApps ?: settings.autoKillOemApps) getString(R.string.oem_app_autokill_enabled) else getString(R.string.oem_app_management_desc),
            searchKeywords = "zlink autokit speedplay tlink carplay adb root oem conflict kill stop disable",
            onClick = {
                showOemAppManagementDialog()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "deviceSpecificSettings",
            nameResId = R.string.device_specific_settings,
            value = getString(R.string.device_specific_settings_description),
            searchKeywords = "head unit model Adayo Haval reverse gear MCU Lynk&Co Wi-Fi",
            onClick = {
                findNavController().navigate(R.id.action_settingsFragment_to_deviceSpecificSettingsFragment)
            }
        ))

        // --- Backup and reset ---
        items.add(SettingItem.CategoryHeader("backup", R.string.category_backup_reset))

        items.add(SettingItem.SettingEntry(
            stableId = "exportSettings",
            nameResId = R.string.export_settings,
            value = getString(R.string.export_settings_description),
            onClick = { _ -> startExportSettings() }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "importSettings",
            nameResId = R.string.import_settings,
            value = getString(R.string.import_settings_description),
            onClick = { _ -> startImportSettings() }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "resetSettings",
            nameResId = R.string.reset_settings,
            value = getString(R.string.reset_settings_description),
            onClick = {
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.reset_settings)
                    .setMessage(R.string.reset_settings_confirm)
                    .setPositiveButton(R.string.reset) { _, _ ->
                        settings.reset()

                        // Proper App Restart
                        val intent = requireActivity().packageManager.getLaunchIntentForPackage(requireActivity().packageName)
                        intent?.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        requireActivity().startActivity(intent)
                        requireActivity().finish()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        ))

        // --- Debug Settings ---
        items.add(SettingItem.CategoryHeader("debug", R.string.category_debug))

        val overlayLabels = mapOf(
            PerformanceOverlayField.FPS to getString(R.string.overlay_field_fps),
            PerformanceOverlayField.CPU to getString(R.string.overlay_field_cpu),
            PerformanceOverlayField.TEMP to getString(R.string.overlay_field_temperature),
            PerformanceOverlayField.FRAME to getString(R.string.overlay_field_frame_age),
            PerformanceOverlayField.BATTERY to getString(R.string.overlay_field_battery),
            PerformanceOverlayField.MEMORY to getString(R.string.overlay_field_memory),
            PerformanceOverlayField.WIFI to getString(R.string.overlay_field_wifi_signal),
            PerformanceOverlayField.BITRATE to getString(R.string.overlay_field_bitrate)
        )
        items.add(SettingItem.SettingEntry(
            stableId = "performanceOverlay",
            nameResId = R.string.performance_overlay_settings,
            value = PerformanceOverlayPolicy.entrySummary(
                settings.showPerformanceOverlay,
                settings.overlayFields,
                overlayLabels,
                getString(R.string.appearance_off),
                getString(R.string.performance_overlay_no_lines),
                getString(when (settings.overlayPosition) {
                    Settings.OverlayPosition.LEFT -> R.string.margin_left
                    Settings.OverlayPosition.RIGHT -> R.string.margin_right
                    Settings.OverlayPosition.CUSTOM -> R.string.overlay_position_custom
                }).lowercase(),
                settings.overlayOrder
            ),
            searchKeywords = kw(
                R.string.overlay_field_fps, R.string.overlay_field_cpu, R.string.overlay_field_temperature,
                R.string.overlay_field_frame_age, R.string.overlay_field_battery, R.string.overlay_field_memory,
                R.string.overlay_field_wifi_signal, R.string.overlay_field_bitrate, R.string.overlay_position
            ),
            onClick = {
                findNavController().navigate(R.id.action_settingsFragment_to_performanceOverlaySettingsFragment)
            }
        ))

        val logLevels = LogExporter.LogLevel.entries
        val logLevelNames = logLevels.map { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }.toTypedArray()
        items.add(SettingItem.SettingEntry(
            stableId = "logLevel",
            nameResId = R.string.log_level,
            descriptionResId = R.string.log_level_description,
            helpResId = R.string.log_level_help,
            value = settings.exporterLogLevel.name.lowercase().replaceFirstChar { it.uppercase() },
            onClick = {
                val currentIndex = logLevels.indexOf(settings.exporterLogLevel)
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.log_level)
                    .setSingleChoiceItems(logLevelNames, currentIndex) { dialog, which ->
                        val newLevel = logLevels[which]
                        settings.exporterLogLevel = newLevel
                        if (newLevel == LogExporter.LogLevel.SILENT) {
                            settings.exporterCaptureEnabled = false
                            if (settings.logSource == Settings.LogSource.APPLOG_FILE) {
                                AppLog.init(settings, requireContext().applicationContext)
                            } else if (LogExporter.isCapturing) {
                                LogExporter.stopCapture()
                            }
                        }
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        val logSources = Settings.LogSource.entries
        val logSourceNames = logSources.map {
            when (it) {
                Settings.LogSource.LOGCAT -> getString(R.string.log_source_logcat)
                Settings.LogSource.APPLOG_FILE -> getString(R.string.log_source_applog_file)
            }
        }.toTypedArray()
        items.add(SettingItem.SettingEntry(
            stableId = "logSource",
            nameResId = R.string.log_source,
            helpResId = R.string.log_source_help,
            value = when (settings.logSource) {
                Settings.LogSource.LOGCAT -> getString(R.string.log_source_logcat)
                Settings.LogSource.APPLOG_FILE -> getString(R.string.log_source_applog_file)
            },
            onClick = {
                val currentIndex = logSources.indexOf(settings.logSource)
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.log_source)
                    .setSingleChoiceItems(logSourceNames, currentIndex) { dialog, which ->
                        val newSource = logSources[which]
                        settings.logSource = newSource
                        if (newSource == Settings.LogSource.APPLOG_FILE && LogExporter.isCapturing) {
                            LogExporter.stopCapture()
                        }
                        AppLog.init(settings, requireContext().applicationContext)
                        if (newSource == Settings.LogSource.APPLOG_FILE && settings.exporterCaptureEnabled && !AppLog.isCapturing) {
                            settings.exporterCaptureEnabled = false
                        }
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        val logLocations = Settings.LogLocation.entries
        val logLocationNames = logLocations.map {
            when (it) {
                Settings.LogLocation.DEFAULT -> getString(R.string.log_location_default)
                Settings.LogLocation.DOWNLOADS -> getString(R.string.log_location_downloads)
            }
        }.toTypedArray()
        items.add(SettingItem.SettingEntry(
            stableId = "logLocation",
            nameResId = R.string.log_location,
            helpResId = R.string.log_location_help,
            value = when (settings.logLocation) {
                Settings.LogLocation.DEFAULT -> getString(R.string.log_location_default)
                Settings.LogLocation.DOWNLOADS -> getString(R.string.log_location_downloads)
            },
            onClick = {
                val currentIndex = logLocations.indexOf(settings.logLocation)
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.log_location)
                    .setSingleChoiceItems(logLocationNames, currentIndex) { dialog, which ->
                        val newLocation = logLocations[which]
                        val applyLocation: () -> Unit = {
                            settings.logLocation = newLocation
                            if (settings.logSource == Settings.LogSource.APPLOG_FILE) {
                                AppLog.init(settings, requireContext().applicationContext)
                            }
                            dialog.dismiss()
                            updateSettingsList()
                        }
                        if (newLocation == Settings.LogLocation.DOWNLOADS) {
                            runWithDownloadsStoragePermission(applyLocation)
                        } else {
                            applyLocation()
                        }
                    }
                    .show()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "captureLog",
            nameResId = if (if (settings.logSource == Settings.LogSource.APPLOG_FILE) AppLog.isCapturing else LogExporter.isCapturing) R.string.stop_log_capture else R.string.start_log_capture,
            helpResId = R.string.start_log_capture_help,
            value = when {
                settings.exporterLogLevel == LogExporter.LogLevel.SILENT -> getString(R.string.start_log_capture_description)
                LogExporter.isCapturing -> getString(R.string.stop_log_capture_description)
                else -> getString(R.string.start_log_capture_description)
            },
            onClick = {
                val context = requireContext()
                val exporterLevel = settings.exporterLogLevel
                if (exporterLevel == LogExporter.LogLevel.SILENT) {
                    ToastUtils.showToast(context, getString(R.string.start_log_capture_in_silent), Toast.LENGTH_LONG, force = true)
                    return@SettingEntry
                }

                if (settings.logSource == Settings.LogSource.APPLOG_FILE) {
                    val shouldStart = !AppLog.isCapturing
                    settings.exporterCaptureEnabled = shouldStart
                    AppLog.init(settings, context.applicationContext)
                    if (shouldStart && !AppLog.isCapturing) {
                        settings.exporterCaptureEnabled = false
                    }
                } else {
                    if (LogExporter.isCapturing) {
                        LogExporter.stopCapture()
                        settings.exporterCaptureEnabled = false
                    } else {
                        LogExporter.startCapture(context, exporterLevel)
                        settings.exporterCaptureEnabled = true
                    }
                }
                updateSettingsList()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "exportLogs",
            nameResId = R.string.export_logs,
            value = getString(R.string.export_logs_description),
            onClick = {
                val context = requireContext()
                val exporterLevel = settings.exporterLogLevel
                if (exporterLevel == LogExporter.LogLevel.SILENT) {
                    ToastUtils.showToast(context, getString(R.string.failed_export_in_silent_logs), Toast.LENGTH_LONG, force = true)
                    return@SettingEntry
                }

                if (settings.logSource == Settings.LogSource.APPLOG_FILE) {
                    if (AppLog.isCapturing) {
                        settings.exporterCaptureEnabled = false
                        AppLog.init(settings, context.applicationContext)
                    }
                } else if (LogExporter.isCapturing) {
                    LogExporter.stopCapture()
                }
                // The export reads the logcat ring buffer, which on some ROMs waits on a consent
                // dialog. Off the main thread so that wait cannot take the UI down with it.
                viewLifecycleOwner.lifecycleScope.launch {
                    val logFile = LogExporter.saveLogToPublicFile(context, exporterLevel)
                    updateSettingsList()

                    if (logFile != null) {
                        MaterialAlertDialogBuilder(context, R.style.DarkAlertDialog)
                            .setTitle(R.string.logs_exported)
                            .setMessage(getString(R.string.log_saved_to, logFile.absolutePath))
                            .setPositiveButton(R.string.share) { _, _ ->
                                LogExporter.shareLogFile(context, logFile)
                            }
                            .setNegativeButton(R.string.close) { dialog, _ ->
                                dialog.dismiss()
                            }
                            .show()
                    } else {
                        ToastUtils.showToast(context, getString(R.string.failed_export_logs), Toast.LENGTH_SHORT, force = true)
                    }
                }
            }
        ))

        // Lets a well-provisioned rig run the constrained video pipeline, which is otherwise only
        // reachable on 1GB hardware we do not have. Applies on the next connection; the configure
        // line reports the profile and marks it FORCED.
        val memoryProfileNames = listOf("Measure") +
            DeviceMemoryProfile.entries.map { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }
        val memoryProfileValues = listOf<DeviceMemoryProfile?>(null) + DeviceMemoryProfile.entries
        items.add(SettingItem.SettingEntry(
            stableId = "debugForceMemoryProfile",
            nameResId = R.string.debug_force_memory_profile,
            helpResId = R.string.debug_force_memory_profile_help,
            value = memoryProfileNames[memoryProfileValues.indexOf(settings.debugForceMemoryProfile).coerceAtLeast(0)],
            searchKeywords = "memory profile low ram constrained buffers queue",
            onClick = {
                val currentIndex = memoryProfileValues.indexOf(settings.debugForceMemoryProfile).coerceAtLeast(0)
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.debug_force_memory_profile)
                    .setSingleChoiceItems(memoryProfileNames.toTypedArray(), currentIndex) { dialog, which ->
                        settings.debugForceMemoryProfile = memoryProfileValues[which]
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        // Slows the feed thread so the enqueue backpressure path can be exercised on a working
        // unit - a codec that cannot drain the negotiated rate is otherwise only reachable on
        // hardware we do not have. Applies on the next connection, and the feed thread announces
        // the hold loudly at start. A tool, not a preference, so applied immediately.
        val feedHolds = listOf(0, 10, 25, 40, 100)
        val feedHoldNames = feedHolds
            .map { if (it == 0) "Off" else "${it}ms per frame" }
            .toTypedArray()
        items.add(SettingItem.SettingEntry(
            stableId = "debugVideoFeedHold",
            nameResId = R.string.debug_video_feed_hold,
            helpResId = R.string.debug_video_feed_hold_help,
            value = if (settings.debugVideoFeedHoldMs == 0) "Off" else "${settings.debugVideoFeedHoldMs}ms per frame",
            searchKeywords = "slow decoder feed hold backpressure pacing test",
            onClick = {
                val currentIndex = feedHolds.indexOf(settings.debugVideoFeedHoldMs).coerceAtLeast(0)
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.debug_video_feed_hold)
                    .setSingleChoiceItems(feedHoldNames, currentIndex) { dialog, which ->
                        settings.debugVideoFeedHoldMs = feedHolds[which]
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        // Deliberately corrupts the video stream so the reassembler's failure paths can be
        // exercised on a working unit. Applies on the next connection, and every injected fault is
        // logged loudly - see VideoFaultInjector. Applied immediately rather than through the
        // pending/save flow, like the log level above: this is a tool, not a preference.
        val faultModes = VideoFaultInjector.Mode.entries
        val faultModeNames = faultModes
            .map { it.name.lowercase().replace('_', ' ').replaceFirstChar { c -> c.uppercase() } }
            .toTypedArray()
        items.add(SettingItem.SettingEntry(
            stableId = "debugVideoFaultInjection",
            nameResId = R.string.debug_video_fault_injection,
            helpResId = R.string.debug_video_fault_injection_help,
            value = faultModeNames[faultModes.indexOf(settings.debugVideoFaultInjection).coerceAtLeast(0)],
            searchKeywords = "fault injection corrupt fragment reassembly test",
            onClick = {
                val currentIndex = faultModes.indexOf(settings.debugVideoFaultInjection).coerceAtLeast(0)
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.debug_video_fault_injection)
                    .setSingleChoiceItems(faultModeNames, currentIndex) { dialog, which ->
                        settings.debugVideoFaultInjection = faultModes[which]
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))

        if (settings.debugVideoFaultInjection != VideoFaultInjector.Mode.OFF) {
            val faultRates = listOf(10, 30, 100, 300, 1000, 3000)
            val faultRateNames = faultRates.map { "1 in " + it }.toTypedArray()
            items.add(SettingItem.SettingEntry(
                stableId = "debugVideoFaultRate",
                nameResId = R.string.debug_video_fault_rate,
                helpResId = R.string.debug_video_fault_rate_help,
                value = "1 in " + settings.debugVideoFaultRate,
                onClick = {
                    val currentIndex = faultRates.indexOf(settings.debugVideoFaultRate).coerceAtLeast(0)
                    MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                        .setTitle(R.string.debug_video_fault_rate)
                        .setSingleChoiceItems(faultRateNames, currentIndex) { dialog, which ->
                            settings.debugVideoFaultRate = faultRates[which]
                            dialog.dismiss()
                            updateSettingsList()
                        }
                        .show()
                }
            ))

            val faultBudgets = listOf(VideoFaultInjector.UNLIMITED_BUDGET, 5, 10, 30, 100)
            val faultBudgetNames = faultBudgets.map { describeFaultBudget(it) }.toTypedArray()
            items.add(SettingItem.SettingEntry(
                stableId = "debugVideoFaultBudget",
                nameResId = R.string.debug_video_fault_budget,
                helpResId = R.string.debug_video_fault_budget_help,
                value = describeFaultBudget(settings.debugVideoFaultBudget),
                onClick = {
                    val currentIndex = faultBudgets.indexOf(settings.debugVideoFaultBudget).coerceAtLeast(0)
                    MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                        .setTitle(R.string.debug_video_fault_budget)
                        .setSingleChoiceItems(faultBudgetNames, currentIndex) { dialog, which ->
                            settings.debugVideoFaultBudget = faultBudgets[which]
                            dialog.dismiss()
                            updateSettingsList()
                        }
                        .show()
                }
            ))
        }


        // --- Info Settings ---
        items.add(SettingItem.CategoryHeader("info", R.string.category_info))

        items.add(SettingItem.SettingEntry(
            stableId = "version",
            nameResId = R.string.version,
            value = BuildConfig.VERSION_NAME,
            onClick = { /* Read only */ }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "check_for_updates",
            nameResId = R.string.check_for_updates,
            value = getString(R.string.check_for_updates_description),
            onClick = {
                handleCheckForUpdates()
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "support",
            nameResId = R.string.support,
            value = getString(R.string.support_description),
            onClick = {
                try {
                    findNavController().navigate(R.id.action_settingsFragment_to_supportFragment)
                } catch (e: Exception) {
                    // Failover
                }
            }
        ))

        items.add(SettingItem.SettingEntry(
            stableId = "about",
            nameResId = R.string.about,
            value = getString(R.string.about_description),
            onClick = {
                try {
                    findNavController().navigate(R.id.action_settingsFragment_to_aboutFragment)
                } catch (e: Exception) {
                    // Failover
                }
            }
        ))

        // Add a dedicated Save button at the bottom if there are changes
        if (hasChanges) {
            items.add(SettingItem.ActionButton(
                stableId = "bottomSaveButton",
                textResId = if (requiresRestart) R.string.save_and_restart else R.string.save,
                onClick = { saveSettings() }
            ))
        }

        fullSettingsList = items
        renderSettings(scrollState)
    }

    private fun setupHeader(view: View) {
        header = SettingsHeaderController(
            root = view,
            advanced = settings.isAdvancedSettingsActive,
            railCollapsed = settings.settingsRailCollapsed,
            onBack = { handleBackPress() },
            onReset = { startResetSettings() },
            onSave = { saveSettings() },
            // The tier is a view choice and saves at once, so it never counts as an unsaved change.
            onTierChanged = { advanced ->
                if (advanced != settings.isAdvancedSettingsActive) settings.isAdvancedSettingsActive = advanced
                renderSettings()
            },
            onQueryChanged = { query ->
                searchQuery = query
                renderSettings()
            },
            onRailCollapsedChanged = { settings.settingsRailCollapsed = it }
        )
        updateSaveButtonState()
        applyRequestedSearchQuery()
    }

    /**
     * Seed the search box when a caller asked for one particular row.
     *
     * Setting the text goes through the watcher above, so the filter and the re-render come for
     * free. The extra is removed once used: it is an instruction for this opening of the screen,
     * and leaving it on the intent would re-apply it on every rotation and recreate, overwriting
     * whatever the user had typed since.
     */
    private fun applyRequestedSearchQuery() {
        val intent = activity?.intent ?: return
        val query = intent.getStringExtra(SettingsActivity.EXTRA_SEARCH_QUERY)
        if (query.isNullOrBlank()) return
        intent.removeExtra(SettingsActivity.EXTRA_SEARCH_QUERY)
        header?.showQuery(query)
    }

    private fun hideKeyboard(view: View) {
        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    override fun onPause() {
        super.onPause()
        view?.let { hideKeyboard(it) }
    }

    private fun renderSettings(scrollState: android.os.Parcelable? = null) {
        // While searching, the tab has no effect (search spans both tiers), so hint that.
        header?.setSearching(searchQuery.isNotBlank())
        val noResults = SettingItem.InfoBanner(
            stableId = "searchNoResults",
            textResId = R.string.settings_search_no_results,
            text = getString(R.string.settings_search_no_results, searchQuery.trim())
        )
        val visible = SettingsFilterPolicy.withNoResultsNote(filterSettings(fullSettingsList), searchQuery, noResults)
        settingsAdapter.submitList(visible) {
            val state = restoredScroll ?: scrollState
            restoredScroll = null
            state?.let { settingsRecyclerView.layoutManager?.onRestoreInstanceState(it) }
            header?.submitCategories(categoriesOf(visible))
        }
    }

    /** The sections of the rendered list, for the category rail or chips. */
    private fun categoriesOf(items: List<SettingItem>): List<SettingsCategory> =
        items.mapIndexedNotNull { position, item ->
            (item as? SettingItem.CategoryHeader)?.let { SettingsCategory(it.stableId, it.titleResId, position) }
        }

    /** The note naming the settings the chosen connection types hide, or null when none are. */
    private fun scopeNotice(): SettingItem.ScopeNotice? {
        val notice = SettingsLayoutPolicy.scopeNotice(settings.showsUsb(), settings.showsWifi())
        val (textResId, icon, filledIcon) = when (notice) {
            SettingsLayoutPolicy.ScopeNotice.NONE -> return null
            SettingsLayoutPolicy.ScopeNotice.WIFI_HIDDEN ->
                Triple(R.string.settings_scope_wifi_hidden, R.drawable.ic_sym_usb, R.drawable.ic_sym_usb_fill)
            SettingsLayoutPolicy.ScopeNotice.USB_HIDDEN ->
                Triple(R.string.settings_scope_usb_hidden, R.drawable.ic_sym_wifi, R.drawable.ic_sym_wifi_fill)
            SettingsLayoutPolicy.ScopeNotice.USB_AND_WIFI_HIDDEN ->
                Triple(R.string.settings_scope_usb_wifi_hidden, R.drawable.ic_sym_devices, R.drawable.ic_sym_devices_fill)
        }
        return SettingItem.ScopeNotice(
            stableId = "scopeNotice",
            text = getString(textResId),
            iconResId = icon,
            filledIconResId = filledIcon,
            actionResId = R.string.settings_scope_change,
            onAction = { showConnectionModeDialog() }
        )
    }

    // The rules live in SettingsFilterPolicy so they can be tested without the views.
    private fun filterSettings(full: List<SettingItem>): List<SettingItem> =
        SettingsFilterPolicy.filter(
            items = full,
            query = searchQuery,
            advanced = settings.isAdvancedSettingsActive,
            showsUsb = settings.showsUsb(),
            showsWifi = settings.showsWifi(),
            basicIds = basicSettingIds,
            text = { getString(it) },
            showsAndroidAuto = settings.showsAndroidAuto(),
            showsCarPlay = settings.showsCarPlay(),
        )

    private fun projectionPlatformLabel(): String = when (settings.projectionPlatform) {
        Settings.ProjectionPlatform.ANDROID_AUTO -> getString(R.string.projection_platform_android_auto)
        Settings.ProjectionPlatform.CARPLAY -> getString(R.string.projection_platform_carplay)
        Settings.ProjectionPlatform.BOTH -> getString(R.string.projection_platform_both)
    }

    private fun showProjectionPlatformDialog() {
        val platforms = listOf(
            Settings.ProjectionPlatform.ANDROID_AUTO,
            Settings.ProjectionPlatform.CARPLAY,
            Settings.ProjectionPlatform.BOTH,
        )
        val labels = arrayOf(
            getString(R.string.projection_platform_android_auto),
            getString(R.string.projection_platform_carplay),
            getString(R.string.projection_platform_both),
        )
        val currentIdx = platforms.indexOf(settings.projectionPlatform).coerceAtLeast(0)
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.projection_platform)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val picked = platforms[which]
                if (picked != settings.projectionPlatform) {
                    settings.projectionPlatform = picked
                    if (!picked.includesAndroidAuto) {
                        val cleaned = settings.connectionModes - Settings.ConnectionMode.SELF
                        if (cleaned != settings.connectionModes) settings.connectionModes = cleaned
                        AapService.applyWirelessSettings(requireContext(), startWireless = false)
                    } else if (settings.showsWifi() && settings.wifiConnectionMode != WifiLauncherMode.MANUAL) {
                        AapService.applyWirelessSettings(requireContext(), startWireless = true)
                    }
                    AapService.instance?.startCarPlayWireless(StartTrigger.USER)
                }
                dialog.dismiss()
                updateSettingsList()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // Resolutions this wide or more (1440p, 4K) are flagged as high-bandwidth.
    private val HIGH_BANDWIDTH_WIDTH = 2560

    // Text used for search matching (title + description/value where applicable).
    // Joins localized labels into a keyword blob for the settings search.
    private fun kw(vararg ids: Int): String = ids.joinToString(" ") { getString(it) }

    /** The chosen connection types as a readable label ("USB, WiFi"); empty shows all. */
    private fun connectionModesLabel(): String {
        val modes = settings.connectionModes
        if (modes.isEmpty()) return getString(R.string.connection_kind_all)
        val parts = mutableListOf<String>()
        if (Settings.ConnectionMode.USB in modes) parts.add(getString(R.string.connection_kind_usb))
        if (Settings.ConnectionMode.WIFI in modes) parts.add(getString(R.string.connection_kind_wifi))
        if (settings.showsAndroidAuto() && Settings.ConnectionMode.SELF in modes) parts.add(getString(R.string.self_mode))
        return if (parts.isEmpty()) getString(R.string.connection_kind_all) else parts.joinToString(", ")
    }

    private fun showResolutionDialog() {
        val (pw, ph) = realPanelResolution()
        val recommended = com.andrerinas.openheadunit.utils.SystemOptimizer.recommendedResolution(pw, ph)
        val labels = Settings.Resolution.allResolutions.map { r ->
            when {
                r.id == recommended.id -> getString(R.string.resolution_recommended_format, r.resName)
                r.width >= HIGH_BANDWIDTH_WIDTH -> getString(R.string.resolution_high_bandwidth_format, r.resName)
                else -> r.resName
            }
        }.toTypedArray()
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.change_resolution)
            .setSingleChoiceItems(labels, pendingResolution ?: 0) { dialog, which ->
                dialog.dismiss()
                val picked = Settings.Resolution.fromId(which)
                val panelKnown = pw > 0 && ph > 0
                when {
                    picked == null || picked == Settings.Resolution.AUTO -> applyResolution(which)
                    // "Higher than the panel" now means the same thing everywhere: it exceeds the
                    // shared panel ceiling (recommended), which is also what the runtime cap and the
                    // DPI use (issue #767).
                    panelKnown && (picked.width > recommended.width || picked.height > recommended.height) ->
                        showResolutionTooHighDialog(which, recommended.id, recommended.resName)
                    picked.width >= HIGH_BANDWIDTH_WIDTH ->
                        showResolutionBandwidthDialog(which, recommended.id)
                    else -> applyResolution(which)
                }
            }
            .show()
    }

    private fun showResolutionTooHighDialog(pickedId: Int, recommendedId: Int, recommendedName: String) {
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.resolution_too_high_title)
            .setMessage(getString(R.string.resolution_too_high_message, recommendedName))
            .setPositiveButton(R.string.resolution_use_recommended) { _, _ -> applyResolution(recommendedId) }
            .setNegativeButton(R.string.resolution_use_anyway) { _, _ -> applyResolution(pickedId) }
            .show()
    }

    private fun showResolutionBandwidthDialog(pickedId: Int, recommendedId: Int) {
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.resolution_high_bandwidth_title)
            .setMessage(R.string.resolution_high_bandwidth_message)
            .setPositiveButton(R.string.resolution_use_recommended) { _, _ -> applyResolution(recommendedId) }
            .setNegativeButton(R.string.resolution_use_anyway) { _, _ -> applyResolution(pickedId) }
            .show()
    }

    private fun applyResolution(id: Int) {
        pendingResolution = id
        checkChanges()
        updateSettingsList()
    }

    /** The row shows what Android Auto and/or Apple CarPlay receive. */
    private fun dpiRowValue(): String {
        val showAa = settings.showsAndroidAuto()
        val showCp = settings.showsCarPlay()
        val aaValue = if (showAa) androidAutoDpiRowValue() else null
        val cpValue = if (showCp) carPlayDpiRowValue() else null
        return when {
            aaValue != null && cpValue != null -> getString(R.string.dpi_row_both_format, aaValue, cpValue)
            cpValue != null -> cpValue
            else -> aaValue ?: getString(R.string.auto)
        }
    }

    private fun carPlayDpiRowValue(): String {
        val stored = settings.carPlayDpi
        if (stored > 0) return getString(R.string.carplay_dpi_row_value_format, stored)
        val (pw, ph) = realPanelResolution()
        val preset = com.andrerinas.openheadunit.utils.CarPlayScreenSize.preset(requireContext(), settings)
        val rec = com.andrerinas.openheadunit.utils.CarPlayDpiPolicy.recommendedDpi(pw, ph, preset)
        return getString(R.string.carplay_dpi_row_auto_format, rec)
    }

    private fun androidAutoDpiRowValue(): String {
        val stored = pendingDpi ?: 0
        val chosen = Settings.Resolution.fromId(pendingResolution ?: settings.resolutionId)
        val (pw, ph) = realPanelResolution()
        val res = if (chosen == null || chosen == Settings.Resolution.AUTO) {
            com.andrerinas.openheadunit.utils.SystemOptimizer.recommendedResolution(pw, ph)
        } else chosen
        val preset = com.andrerinas.openheadunit.utils.OnboardingDisplayPolicy.initialPreset(
            settings.displaySizePreset, com.andrerinas.openheadunit.utils.SystemOptimizer.DisplaySizePreset.SMALL_7_8
        )
        val portrait = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.previewPortrait(
            pendingScreenOrientation ?: settings.screenOrientation, android.os.Build.VERSION.SDK_INT,
            resources.configuration.smallestScreenWidthDp,
            com.andrerinas.openheadunit.utils.HeadUnitScreenConfig.isSplitOrFreeform(requireActivity()),
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT,
        )
        val (ow, oh) = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.orientPanel(pw, ph, portrait)
        val fit = pendingVideoFitMode ?: settings.videoFitMode
        val (vw, vh) = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.visibleSize(fit, ow, oh, res.width, res.height)
        val par = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.pixelAspectE4(
            fit, ow, oh, res.width, res.height, pendingPixelAspectRatioE4 ?: settings.pixelAspectRatioE4
        )
        val d = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.decide(
            stored, preset, vw, vh, par, settings.dpiFloorOverride, ow, oh, settings.dpiAutoLayoutPane,
            portraitOverride = settings.dpiPortraitOverride
        )
        val (sw, sh) = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.phoneCanvas(vw, vh, par)
        val cw = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.canvasDp(sw, d.announced)
        val ch = com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.canvasDp(sh, d.announced)
        val value = when {
            res.width <= 0 -> return if (stored == 0) getString(R.string.auto) else stored.toString()
            stored == 0 -> getString(R.string.dpi_row_auto_format, d.announced, cw, ch)
            d.announced != stored -> getString(R.string.dpi_row_clamped_format, stored, d.announced, cw, ch)
            else -> getString(R.string.dpi_row_value_format, stored, cw, ch)
        }
        val name = com.andrerinas.openheadunit.utils.DisplayLayoutPolicy.nameFor(
            sw, sh, d.announced, com.andrerinas.openheadunit.utils.AnnouncedDensityPolicy.clampDpi(vw, vh, par)
        ).let { com.andrerinas.openheadunit.view.DpiLayoutPickerView.describe(requireContext(), it) }
        return if (name == null) value else getString(R.string.dpi_row_named_format, value, name)
    }

    private fun realPanelResolution(): Pair<Int, Int> {
        val m = android.util.DisplayMetrics()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                requireActivity().display?.getRealMetrics(m)
            } else {
                @Suppress("DEPRECATION")
                (requireContext().getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager)
                    .defaultDisplay.getRealMetrics(m)
            }
        } catch (_: Exception) {
        }
        return m.widthPixels to m.heightPixels
    }

    private fun showConnectionModeDialog() {
        val order = buildList {
            add(Settings.ConnectionMode.USB)
            add(Settings.ConnectionMode.WIFI)
            if (settings.showsAndroidAuto()) add(Settings.ConnectionMode.SELF)
        }
        val labels = order.map { mode ->
            when (mode) {
                Settings.ConnectionMode.USB -> getString(R.string.connection_kind_usb)
                Settings.ConnectionMode.WIFI -> getString(R.string.connection_kind_wifi)
                Settings.ConnectionMode.SELF -> getString(R.string.self_mode)
            }
        }.toTypedArray()
        val current = settings.connectionModes
        // An empty set means "All", which the label says out loud: the options start checked
        // so the dialog does not read as "none chosen".
        val all = current.isEmpty()
        val checked = BooleanArray(order.size) { all || order[it] in current }
        var touched = false
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.connection_mode)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
                touched = true
            }
            .setPositiveButton(android.R.string.ok) { dialog, _ ->
                // Left alone, "All" stays "All" instead of becoming explicit modes.
                if (!(all && !touched)) {
                    // This dialog saves immediately, so the toolbar's later Save snapshot
                    // cannot detect the change. Apply wireless routing when it changes here.
                    val before = wirelessRearmConfig()
                    settings.connectionModes = order.filterIndexed { i, _ -> checked[i] }.toSet()
                    if (WirelessRearmPolicy.requiresRearm(before, wirelessRearmConfig())) {
                        AapService.applyWirelessSettings(
                            requireContext(),
                            startWireless = settings.showsAndroidAuto() &&
                                settings.wifiConnectionMode != WifiLauncherMode.MANUAL &&
                                settings.showsWifi(),
                        )
                    }
                    AapService.instance?.startCarPlayWireless(StartTrigger.USER)
                }
                dialog.dismiss()
                updateSettingsList()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun startExportSettings() {
        val options = mutableListOf<Pair<String, () -> Unit>>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            options.add(getString(R.string.export_settings_choose_location) to { launchExportSettingsPicker() })
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            options.add(getString(R.string.export_settings_downloads) to { exportSettingsDownloadsWithPermission() })
        }
        options.add(getString(R.string.export_settings_app_folder) to { exportSettingsLegacy() })
        options.add(getString(R.string.share_settings_backup) to { shareNewSettingsBackup() })

        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.export_settings)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                options[which].second.invoke()
            }
            .show()
    }

    private fun launchExportSettingsPicker() {
        try {
            exportSettingsLauncher.launch(SettingsBackupManager.defaultFileName())
        } catch (e: ActivityNotFoundException) {
            showNoFilePickerDialog(R.string.export_settings_app_folder) { exportSettingsLegacy() }
        }
    }

    private fun exportSettingsToUri(uri: Uri) {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SettingsBackupManager.exportToUri(appContext, uri)
                }
                ToastUtils.showToast(requireContext(), R.string.settings_exported, Toast.LENGTH_LONG, force = true)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ToastUtils.showToast(requireContext(), getString(R.string.settings_export_failed, e.localizedMessage ?: ""), Toast.LENGTH_LONG, force = true)
            }
        }
    }

    private fun exportSettingsLegacy() {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    SettingsBackupManager.exportToLegacyFile(appContext)
                }
                showSettingsExportedDialog(file)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ToastUtils.showToast(requireContext(), getString(R.string.settings_export_failed, e.localizedMessage ?: ""), Toast.LENGTH_LONG, force = true)
            }
        }
    }

    private fun exportSettingsDownloadsWithPermission() {
        runWithDownloadsStoragePermission {
            exportSettingsDownloads()
        }
    }

    private fun runWithDownloadsStoragePermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingStorageAction = action
            storagePermissionLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            action()
        }
    }

    private fun exportSettingsDownloads() {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    SettingsBackupManager.exportToDownloadsFile(appContext)
                }
                showSettingsExportedDialog(file)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ToastUtils.showToast(requireContext(), getString(R.string.settings_export_failed, e.localizedMessage ?: ""), Toast.LENGTH_LONG, force = true)
            }
        }
    }

    private fun showSettingsExportedDialog(file: File) {
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.settings_exported)
            .setMessage(getString(R.string.settings_backup_saved_to, file.absolutePath))
            .setPositiveButton(R.string.share) { _, _ -> shareSettingsBackup(file) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun shareNewSettingsBackup() {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    SettingsBackupManager.exportToLegacyFile(appContext)
                }
                shareSettingsBackup(file)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ToastUtils.showToast(requireContext(), getString(R.string.settings_export_failed, e.localizedMessage ?: ""), Toast.LENGTH_LONG, force = true)
            }
        }
    }

    private fun shareSettingsBackup(file: File) {
        val context = requireContext()
        // getUriForFile is inside the try: a file outside the provider's declared roots throws
        // IllegalArgumentException, and out of a click handler that kills the app. Naming the path
        // is the same answer as having no app to share with, so both land in the one dialog.
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = SettingsBackupManager.MIME_TYPE
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, getString(R.string.share_settings_backup)))
        } catch (e: Exception) {
            if (e !is ActivityNotFoundException && e !is IllegalArgumentException) throw e
            AppLog.w("SettingsFragment: could not share ${file.absolutePath}: ${e.message}")
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.settings_exported)
                .setMessage(getString(R.string.settings_backup_saved_to, file.absolutePath))
                .setNegativeButton(R.string.close, null)
                .show()
        }
    }

    private fun startResetSettings() {
        if (hasChanges) {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.reset_settings)
                .setMessage(R.string.reset_settings_discard_pending)
                .setPositiveButton(R.string.discard) { _, _ ->
                    hasChanges = false
                    requiresRestart = false
                    requiresServiceRestart = false
                    reloadPendingStateFromSettings()
                    updateSaveButtonState()
                    updateSettingsList()
                    showResetSettingsConfirmation()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            showResetSettingsConfirmation()
        }
    }

    private fun showResetSettingsConfirmation() {
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.reset_settings)
            .setMessage(R.string.reset_settings_confirm_message)
            .setPositiveButton(R.string.reset) { _, _ -> resetSettingsToDefaults() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun resetSettingsToDefaults() {
        val appContext = requireContext().applicationContext
        val snapshot = createImportSnapshot()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SettingsBackupManager.resetFromContext(appContext, applyTheme = false)
                }
                handleResetSettings(snapshot, result)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ToastUtils.showToast(appContext, appContext.getString(R.string.settings_reset_failed, e.localizedMessage ?: ""), Toast.LENGTH_LONG, force = true)
            }
        }
    }

    private fun handleResetSettings(snapshot: SettingsRestoreHandler.Snapshot, result: SettingsBackupManager.ResetResult) {
        val ctx = context ?: return
        settings = App.provide(ctx).settings
        val recreate = SettingsRestoreHandler.apply(ctx, settings, snapshot, result.changedKeys)

        hasChanges = false
        requiresRestart = false
        requiresServiceRestart = false
        reloadPendingStateFromSettings()
        updateSaveButtonState()
        updateSettingsList()

        ToastUtils.showToast(ctx, R.string.settings_reset, Toast.LENGTH_LONG, force = true)

        if (recreate) {
            activity?.recreate()
        }
    }

    /** Checks the imported file, and searches for a chip when asked or expected, off the main thread. Then redraws the status row. */
    private fun checkCarPlayNative(userAsked: Boolean = false) {
        if (userAsked) {
            if (carPlayChipSearching) return
            carPlayChipSearching = true
            updateSettingsList()
        }
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            var cancelled = false
            try {
                val (verdict, valid) = withContext(Dispatchers.IO) {
                    MfiChipSearch.run(appContext, userAsked) to CarPlayIdentityFile.isValid(appContext, androidBase64)
                }
                if (verdict != null) mfiVerdict = verdict
                carPlayIdentityValid = valid
                if (verdict is MfiChipLocationPolicy.Verdict.Found) {
                    AapService.instance?.startCarPlayWireless(if (userAsked) StartTrigger.USER else StartTrigger.SEARCH)
                }
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            } catch (e: Exception) {
                AppLog.e("CarPlayNative: the signer check failed", e)
            } finally {
                if (userAsked) carPlayChipSearching = false
                // A cancelled check is not done: the redraw makes a view that is up start a new one.
                carPlayNativeChecked = !cancelled
                carPlayNativeLoaded = !cancelled
                if (isAdded && view != null) {
                    if (!cancelled) AppLog.i("CarPlayNative: signer ${carPlaySignerChoice().label}")
                    else AppLog.i("CarPlayNative: the signer check was cancelled; the new view checks again")
                    updateSettingsList()
                }
            }
        }
    }

    /** The first reason this unit cannot run native CarPlay, or null. The attach path asks the same rule. */
    private fun carPlayNativeUnavailable(): CarPlayNativeAvailability.Unavailable? = CarPlayNativeAvailability.check(
        sdk = Build.VERSION.SDK_INT,
        signerChoice = carPlaySignerChoice(),
    )

    // No code reaches a Link yet.
    private fun carPlaySignerChoice(): CarPlaySignerPolicy.Choice = CarPlaySignerPolicy.choose(
        chipConfirmed = MfiChipFile.read(requireContext()) != null,
        linkReachable = false,
        identityFileValid = carPlayIdentityValid,
        chipSignFailed = CarPlaySigners.chipSignFailed,
    )

    private fun carPlayNativeUnavailableRes(reason: CarPlayNativeAvailability.Unavailable): Int = when (reason) {
        CarPlayNativeAvailability.Unavailable.BelowApiFloor -> R.string.carplay_native_unavailable_floor
        CarPlayNativeAvailability.Unavailable.NoSigner -> R.string.carplay_native_unavailable_signer
    }

    /** Turns native CarPlay on (uses the userspace IPv6 stack over USB CDC-NCM, no VPN consent required). */
    private fun enableCarPlayNative() {
        pendingCarPlayNativeEnabled = true
        checkChanges()
        updateSettingsList()
    }

    private fun carPlayNativeStatusText(): String {
        if (!carPlayNativeChecked) {
            carPlayNativeChecked = true
            checkCarPlayNative()
        }
        if (carPlayChipSearching || !carPlayNativeLoaded) return getString(R.string.carplay_native_checking)
        val choice = carPlaySignerChoice()
        val signer = when (choice) {
            CarPlaySignerPolicy.Choice.CHIP -> getString(R.string.carplay_native_signer_chip)
            CarPlaySignerPolicy.Choice.LINK -> getString(R.string.carplay_native_signer_link)
            CarPlaySignerPolicy.Choice.FILE -> getString(R.string.carplay_native_signer_file)
            CarPlaySignerPolicy.Choice.NONE -> getString(R.string.carplay_native_signer_none)
        }
        val chipText = MfiChipLocationPolicy.chipText(mfiVerdict, chipSaved = MfiChipFile.read(requireContext()) != null)
        // "Signer: MFi chip" already says that one was found.
        val chip = chipText.takeUnless { it == MfiChipLocationPolicy.ChipText.FOUND && choice == CarPlaySignerPolicy.Choice.CHIP }
            ?.let { getString(MfiChipSearch.textRes(it)) }
        val wireless = com.andrerinas.openheadunit.aap.AapService.instance?.carPlayWirelessManagerIfMade
        val wirelessStatus = when {
            wireless == null -> null
            wireless.isLive -> getString(R.string.carplay_native_wireless_connected)
            wireless.isListening && !wireless.hasRealBluetoothMac -> getString(R.string.carplay_native_wireless_bt_mac_hint)
            wireless.isListening -> getString(R.string.carplay_native_wireless_listening)
            else -> null
        }
        return listOfNotNull(signer, chip, wirelessStatus).joinToString(". ")
    }

    private fun launchCarPlayIdentityPicker() {
        val ctx = requireContext()
        val strategy = com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityLocalFiles.chooseStrategy(
            Build.VERSION.SDK_INT,
            com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityLocalFiles.canResolveOpenDocument(ctx),
        )
        if (strategy == com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityLocalFiles.PickerStrategy.OPEN_DOCUMENT) {
            try {
                identityImportLauncher.launch("*/*")
                return
            } catch (_: ActivityNotFoundException) {
                // Fall through to the built-in local folder picker.
            }
        }
        launchCarPlayIdentityLocalFallback()
    }

    private fun launchCarPlayIdentityLocalFallback() {
        val ctx = requireContext()
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.M..Build.VERSION_CODES.S_V2 &&
            ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            identityStoragePermissionLauncher.launch(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        } else {
            openLocalCarPlayIdentityPicker()
        }
    }

    private fun openLocalCarPlayIdentityPicker() {
        if (!isAdded) return
        com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityLocalPickerDialog.show(
            context = requireContext(),
            onFilesSelected = { uris -> importCarPlayIdentity(uris) },
            onTryGetContent = {
                try {
                    identityGetContentLauncher.launch("*/*")
                } catch (_: ActivityNotFoundException) {
                    ToastUtils.showToast(requireContext(), getString(R.string.carplay_native_import_no_picker), Toast.LENGTH_LONG, force = true)
                }
            },
        )
    }

    private fun importCarPlayIdentity(uris: List<Uri>) {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            // The file content is never logged, only the verdict.
            val result = withContext(Dispatchers.IO) {
                val files = uris.map { uri -> appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
                if (files.any { it == null || it.size > 64 * 1024 }) CarPlayIdentityImport.Result.WrongFormat
                else CarPlayIdentityImport.parseFiles(files.filterNotNull(), androidBase64).also {
                    if (it is CarPlayIdentityImport.Result.Ok) CarPlayIdentityFile.save(appContext, it)
                }
            }
            val message = when (result) {
                is CarPlayIdentityImport.Result.Ok -> R.string.carplay_native_import_ok
                CarPlayIdentityImport.Result.WrongKey -> R.string.carplay_native_import_wrong_key
                CarPlayIdentityImport.Result.Corrupt -> R.string.carplay_native_import_corrupt
                CarPlayIdentityImport.Result.WrongFormat -> R.string.carplay_native_import_wrong_format
            }
            AppLog.i("CarPlayNative: identity import ${result::class.java.simpleName}")
            if (result is CarPlayIdentityImport.Result.Ok) AapService.instance?.startCarPlayWireless(StartTrigger.USER)
            ToastUtils.showToast(requireContext(), message, Toast.LENGTH_LONG, force = true)
            checkCarPlayNative()
        }
    }

    private fun startImportSettings() {
        if (hasChanges) {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.import_settings)
                .setMessage(R.string.import_settings_discard_pending)
                .setPositiveButton(R.string.discard) { _, _ ->
                    hasChanges = false
                    requiresRestart = false
                    requiresServiceRestart = false
                    reloadPendingStateFromSettings()
                    updateSaveButtonState()
                    updateSettingsList()
                    showImportSettingsOptions()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            showImportSettingsOptions()
        }
    }

    private fun showImportSettingsOptions() {
        val options = mutableListOf<Pair<String, () -> Unit>>()
        options.add(getString(R.string.import_settings_choose_file) to { launchImportSettingsPicker() })
        if (SettingsBackupManager.canAccessDownloadsDirectory()) {
            options.add(getString(R.string.import_settings_downloads) to { showDownloadsBackupFilePickerWithPermission() })
        }
        options.add(getString(R.string.import_settings_app_folder) to { showAppBackupFilePicker() })

        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.import_settings)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                options[which].second.invoke()
            }
            .show()
    }

    private fun launchImportSettingsPicker() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                importSettingsLauncher.launch(SettingsBackupManager.IMPORT_MIME_TYPES.copyOf())
            } else {
                legacyImportSettingsLauncher.launch(SettingsBackupManager.MIME_TYPE)
            }
        } catch (e: ActivityNotFoundException) {
            if (SettingsBackupManager.canAccessDownloadsDirectory()) {
                showNoFilePickerDialog(R.string.import_settings_downloads) {
                    showDownloadsBackupFilePickerWithPermission()
                }
            } else {
                showNoFilePickerDialog(R.string.import_settings_app_folder) { showAppBackupFilePicker() }
            }
        }
    }

    private fun showNoFilePickerDialog(fallbackLabelRes: Int, onFallback: () -> Unit) {
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.no_file_picker_title)
            .setMessage(R.string.no_file_picker_message)
            .setPositiveButton(fallbackLabelRes) { _, _ -> onFallback() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAppBackupFilePicker() {
        val backupFiles = SettingsBackupManager.findBackupFiles(appBackupDirectories())
        if (backupFiles.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.no_settings_backups_title)
                .setMessage(R.string.no_settings_backups_message)
                .setPositiveButton(R.string.export_settings_app_folder) { _, _ -> exportSettingsLegacy() }
                .setNegativeButton(R.string.close, null)
                .show()
            return
        }

        val labels = backupFiles.map { file ->
            "${file.name}\n${file.parent ?: ""}"
        }.toTypedArray()

        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.import_settings_app_folder)
            .setItems(labels) { _, which ->
                importSettingsFromFile(backupFiles[which])
            }
            .show()
    }

    private fun showDownloadsBackupFilePickerWithPermission() {
        runWithDownloadsStoragePermission {
            showDownloadsBackupFilePicker()
        }
    }

    private fun showDownloadsBackupFilePicker() {
        val backupFiles = SettingsBackupManager.findBackupFiles(listOf(SettingsBackupManager.downloadsDirectory()))
        if (backupFiles.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.no_settings_backups_title)
                .setMessage(R.string.no_settings_backups_downloads_message)
                .setPositiveButton(R.string.export_settings_downloads) { _, _ -> exportSettingsDownloadsWithPermission() }
                .setNegativeButton(R.string.close, null)
                .show()
            return
        }

        val labels = backupFiles.map { file ->
            "${file.name}\n${file.parent ?: ""}"
        }.toTypedArray()

        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.import_settings_downloads)
            .setItems(labels) { _, which ->
                importSettingsFromFile(backupFiles[which])
            }
            .show()
    }

    private fun appBackupDirectories(): List<File?> {
        return SettingsBackupManager.backupSearchDirectories(
            requireContext().getExternalFilesDir(null),
            requireContext().cacheDir,
            null
        )
    }

    private fun importSettingsFromUri(uri: Uri) {
        val appContext = requireContext().applicationContext
        val snapshot = createImportSnapshot()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SettingsBackupManager.importFromUri(appContext, uri, applyTheme = false)
                }
                handleImportedSettings(snapshot, result)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ToastUtils.showToast(requireContext(), getString(R.string.settings_import_failed, e.localizedMessage ?: ""), Toast.LENGTH_LONG, force = true)
            }
        }
    }

    private fun importSettingsFromFile(file: File) {
        val appContext = requireContext().applicationContext
        val snapshot = createImportSnapshot()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SettingsBackupManager.importFromFile(appContext, file, applyTheme = false)
                }
                handleImportedSettings(snapshot, result)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                ToastUtils.showToast(requireContext(), getString(R.string.settings_import_failed, e.localizedMessage ?: ""), Toast.LENGTH_LONG, force = true)
            }
        }
    }

    private fun createImportSnapshot() = SettingsRestoreHandler.capture(requireContext(), settings)

    private fun handleImportedSettings(snapshot: SettingsRestoreHandler.Snapshot, result: SettingsBackupManager.ImportResult) {
        val ctx = context ?: return
        settings = App.provide(ctx).settings
        val recreate = SettingsRestoreHandler.apply(ctx, settings, snapshot, result.changedKeys)

        hasChanges = false
        requiresRestart = false
        requiresServiceRestart = false
        reloadPendingStateFromSettings()
        updateSaveButtonState()
        updateSettingsList()

        ToastUtils.showToast(
            ctx,
            getString(R.string.settings_imported, result.importedKeys, result.skippedKeys),
            Toast.LENGTH_LONG,
            force = true
        )

        if (recreate) {
            activity?.recreate()
        }
    }

    /** What a launcher reads once at construction, for [WirelessRearmPolicy]. */
    private fun wirelessRearmConfig(context: Context = requireContext()) = WirelessRearmPolicy.capture(
        settings, Esp32RelaySession.hasSavedEsp32Relay(context)
    )

    private fun showAudioOffsetsDialog() {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_audio_offsets, null)

        val seekMedia = dialogView.findViewById<android.widget.SeekBar>(R.id.seek_media)
        val seekGuidance = dialogView.findViewById<android.widget.SeekBar>(R.id.seek_guidance)
        val seekSystem = dialogView.findViewById<android.widget.SeekBar>(R.id.seek_system)

        val textMedia = dialogView.findViewById<android.widget.TextView>(R.id.text_media_val)
        val textGuidance = dialogView.findViewById<android.widget.TextView>(R.id.text_guidance_val)
        val textSystem = dialogView.findViewById<android.widget.TextView>(R.id.text_system_val)

        // Mapping: 0 to 250 on SeekBar -> 0% to 250% Gain. Default is 100 (100% Gain, 0 Offset)
        // Offset = seekValue - 100
        // seekValue = offset + 100

        seekMedia.progress = (pendingMediaVolumeOffset ?: 0) + 100
        seekGuidance.progress = (pendingGuidanceVolumeOffset ?: 0) + 100
        seekSystem.progress = (pendingSystemVolumeOffset ?: 0) + 100

        val updateLabels = {
            textMedia.text = "${seekMedia.progress}%"
            textGuidance.text = "${seekGuidance.progress}%"
            textSystem.text = "${seekSystem.progress}%"
        }
        updateLabels()

        val listener = object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                updateLabels()
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        }

        seekMedia.setOnSeekBarChangeListener(listener)
        seekGuidance.setOnSeekBarChangeListener(listener)
        seekSystem.setOnSeekBarChangeListener(listener)

        val promptValue = { seek: android.widget.SeekBar ->
            showNumericInputDialog(
                requireContext(),
                getString(R.string.enter_audio_offset_value),
                null,
                seek.progress
            ) { typed ->
                seek.progress = typed.coerceIn(0, seek.max)
                updateLabels()
            }
        }
        textMedia.setOnClickListener { promptValue(seekMedia) }
        textGuidance.setOnClickListener { promptValue(seekGuidance) }
        textSystem.setOnClickListener { promptValue(seekSystem) }

        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.audio_volume_offset)
            .setView(dialogView)
            .setPositiveButton(android.R.string.ok) { dialog, _ ->
                pendingMediaVolumeOffset = seekMedia.progress - 100
                pendingGuidanceVolumeOffset = seekGuidance.progress - 100
                pendingSystemVolumeOffset = seekSystem.progress - 100
                checkChanges()
                updateSettingsList()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showPermissionDialog() {
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.hotspot_permission_title)
            .setMessage(R.string.hotspot_permission_message)
            .setPositiveButton(R.string.open_settings) { dialog, _ ->
                try {
                    val intent = Intent(SystemSettings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                        data = Uri.parse("package:${requireContext().packageName}")
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(SystemSettings.ACTION_MANAGE_WRITE_SETTINGS))
                    } catch (e2: Exception) {
                        try {
                            startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.parse("package:${requireContext().packageName}")
                            })
                        } catch (_: Exception) {}
                    }
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel) { _, _ ->
                pendingAutoEnableHotspot = false
                checkChanges()
                updateSettingsList()
            }
            .show()
    }

    private fun showExperimentalWarning() {
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.hotspot_warning_title)
            .setMessage(R.string.hotspot_warning_message)
            .setPositiveButton(android.R.string.ok) { dialog, _ ->
                pendingAutoEnableHotspot = true
                checkChanges()
                updateSettingsList()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                pendingAutoEnableHotspot = false
                checkChanges()
                updateSettingsList()
            }
            .show()
    }

    private fun showCustomInsetsDialog() {
        val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_custom_insets, null)

        val inputLeft = dialogView.findViewById<EditText>(R.id.input_left)
        val inputTop = dialogView.findViewById<EditText>(R.id.input_top)
        val inputRight = dialogView.findViewById<EditText>(R.id.input_right)
        val inputBottom = dialogView.findViewById<EditText>(R.id.input_bottom)

        // Set initial values from pending state
        inputLeft.setText((pendingInsetLeft ?: 0).toString())
        inputTop.setText((pendingInsetTop ?: 0).toString())
        inputRight.setText((pendingInsetRight ?: 0).toString())
        inputBottom.setText((pendingInsetBottom ?: 0).toString())

        // Helper to update pending values and UI preview
        fun updatePreview() {
            val l = inputLeft.text.toString().toIntOrNull() ?: 0
            val t = inputTop.text.toString().toIntOrNull() ?: 0
            val r = inputRight.text.toString().toIntOrNull() ?: 0
            val b = inputBottom.text.toString().toIntOrNull() ?: 0

            pendingInsetLeft = l
            pendingInsetTop = t
            pendingInsetRight = r
            pendingInsetBottom = b

            // Live Preview: Set padding on the root view of the Activity
            val root = requireActivity().findViewById<View>(R.id.settings_nav_host)
            root?.setPadding(l, t, r, b)
        }

        // Helper to bind buttons
        fun bindButton(btnId: Int, input: EditText, delta: Int) {
            dialogView.findViewById<View>(btnId).setOnClickListener {
                val current = input.text.toString().toIntOrNull() ?: 0
                val newVal = (current + delta).coerceAtLeast(0)
                input.setText(newVal.toString())
                updatePreview()
            }
        }

        bindButton(R.id.btn_left_minus, inputLeft, -10)
        bindButton(R.id.btn_left_plus, inputLeft, 10)
        bindButton(R.id.btn_top_minus, inputTop, -10)
        bindButton(R.id.btn_top_plus, inputTop, 10)
        bindButton(R.id.btn_right_minus, inputRight, -10)
        bindButton(R.id.btn_right_plus, inputRight, 10)
        bindButton(R.id.btn_bottom_minus, inputBottom, -10)
        bindButton(R.id.btn_bottom_plus, inputBottom, 10)

        // Text Watchers? Maybe overkill, buttons are safer.
        // Let's add simple focus change listener to update preview on manual entry
        val focusListener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) updatePreview()
        }
        inputLeft.onFocusChangeListener = focusListener
        inputTop.onFocusChangeListener = focusListener
        inputRight.onFocusChangeListener = focusListener
        inputBottom.onFocusChangeListener = focusListener

        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.custom_insets)
            .setView(dialogView)
            .setPositiveButton(android.R.string.ok) { dialog, _ ->
                val l = inputLeft.text.toString().toIntOrNull() ?: 0
                val t = inputTop.text.toString().toIntOrNull() ?: 0
                val r = inputRight.text.toString().toIntOrNull() ?: 0
                val b = inputBottom.text.toString().toIntOrNull() ?: 0

                // PERSIST IMMEDIATELY (Rescue Mode)
                settings.insetLeft = l
                settings.insetTop = t
                settings.insetRight = r
                settings.insetBottom = b
                settings.commit()

                // Update pending to keep UI in sync
                pendingInsetLeft = l
                pendingInsetTop = t
                pendingInsetRight = r
                pendingInsetBottom = b

                checkChanges()
                updateSettingsList()
                dialog.dismiss()

                // Refresh activity to apply padding immediately
                requireActivity().recreate()
            }
            .setNegativeButton(android.R.string.cancel) { dialog, _ ->
                // Revert Preview immediately
                val root = requireActivity().findViewById<View>(R.id.settings_nav_host)
                root?.setPadding(
                    settings.insetLeft, settings.insetTop,
                    settings.insetRight, settings.insetBottom
                )
                // Reset pending to old values
                pendingInsetLeft = settings.insetLeft
                pendingInsetTop = settings.insetTop
                pendingInsetRight = settings.insetRight
                pendingInsetBottom = settings.insetBottom

                dialog.dismiss()
            }
            .setOnDismissListener {
                val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE)
                        as? android.view.inputmethod.InputMethodManager
                imm?.hideSoftInputFromWindow(inputLeft.windowToken, 0)
            }
            .create()

        dialog.window?.clearFlags(
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        )
        dialog.show()
    }



    private fun wifiScanSummary(): String =
        com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl.summaryText(
            requireContext(),
            nativeHost = (pendingWifiConnectionMode ?: settings.wifiConnectionMode) == WifiLauncherMode.NATIVE,
            hotspot = (pendingNativeApTransport ?: settings.nativeApStrategy) == NativeStrategy.HOTSPOT)

    /** The label of one "Lock again when idle" choice: Disabled, seconds below a minute, minutes above. */
    private fun relockIdleLabel(seconds: Int): String = when {
        seconds <= 0 -> getString(R.string.disabled)
        seconds < 60 -> getString(R.string.external_power_delay_value, seconds)
        else -> getString(R.string.night_overlay_duration_minutes, seconds / 60)
    }

    override fun onResume() {
        super.onResume()
        // Refresh settings list when returning from sub-screens (e.g. AutoConnectFragment, DarkModeFragment)
        if (::settingsAdapter.isInitialized) {
            settings = App.provide(requireContext()).settings
            updateSettingsList()
        }

        // A probe started before the vendor's projection app took the screen is still running. Pick
        // its row back up, so coming back here shows where it got to rather than a stale line.
        if (zbtProbeJob?.isActive == true) followZbtProbe()
    }

    private fun getKillOnDisconnectConflicts(): List<String> {
        val conflicts = mutableListOf<String>()
        // Only reconnection-related settings conflict with close-on-disconnect.
        // Initial connection settings (auto-connect last session, single USB,
        // self mode, auto-start on USB) should keep working when the car starts.
        if (settings.reopenOnReconnection) {
            conflicts.add(getString(R.string.reopen_on_reconnection_label))
        }
        return conflicts
    }

    private fun showKillOnDisconnectWarning(conflicts: List<String>, hasAutoStartOnBoot: Boolean, hasAutoStartOnScreenOn: Boolean = false) {
        val message = buildString {
            if (conflicts.isNotEmpty()) {
                val conflictList = conflicts.joinToString("\n") { "• $it" }
                append(getString(R.string.kill_on_disconnect_warning, conflictList))
            }
            if (hasAutoStartOnBoot) {
                if (conflicts.isNotEmpty()) append("\n\n")
                append(getString(R.string.kill_on_disconnect_boot_warning))
            }
            if (hasAutoStartOnScreenOn) {
                if (conflicts.isNotEmpty() || hasAutoStartOnBoot) append("\n\n")
                append(getString(R.string.kill_on_disconnect_screen_on_warning))
            }
        }

        var confirmed = false

        val hasDisableableConflicts = conflicts.isNotEmpty()
        val positiveTextRes = if (hasDisableableConflicts) {
            R.string.kill_on_disconnect_disable_and_enable
        } else {
            R.string.kill_on_disconnect_enable_anyway
        }

        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.kill_on_disconnect_warning_title)
            .setMessage(message)
            .setPositiveButton(positiveTextRes) { _, _ ->
                confirmed = true
                if (hasDisableableConflicts) {
                    disableKillOnDisconnectConflicts()
                    ToastUtils.showToast(context, getString(R.string.kill_on_disconnect_conflicts_disabled), Toast.LENGTH_LONG, force = true)
                }
                pendingKillOnDisconnect = true
                checkChanges()
                updateSettingsList()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.show()

        // Disable the positive button and show a countdown
        val positiveButton = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        positiveButton.isEnabled = false
        positiveButton.alpha = 0.4f
        val baseText = getString(positiveTextRes)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var remaining = 4

        val countdownRunnable = object : Runnable {
            override fun run() {
                if (remaining > 0) {
                    positiveButton.text = "$baseText (${remaining}s)"
                    remaining--
                    handler.postDelayed(this, 1000)
                } else {
                    positiveButton.text = baseText
                    positiveButton.isEnabled = true
                    positiveButton.alpha = 1.0f
                }
            }
        }
        handler.post(countdownRunnable)

        dialog.setOnDismissListener {
            handler.removeCallbacks(countdownRunnable)
            if (!confirmed) {
                pendingKillOnDisconnect = false
                checkChanges()
                updateSettingsList()
            }
        }
    }

    private fun disableKillOnDisconnectConflicts() {
        // Only disable reconnection-related settings.
        // Initial connection settings are kept so they work when the car starts.
        settings.reopenOnReconnection = false
    }

    private fun showHotspotPermissionDialog() {
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.hotspot_permission_title)
            .setMessage(R.string.hotspot_permission_message)
            .setPositiveButton(R.string.open_settings) { dialog, _ ->
                try {
                    val intent = Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                        data = Uri.parse("package:${requireContext().packageName}")
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS))
                    } catch (e2: Exception) {
                        try {
                            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.parse("package:${requireContext().packageName}")
                            })
                        } catch (_: Exception) {}
                    }
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel) { _, _ ->
                pendingAutoEnableHotspot = false
                checkChanges()
                updateSettingsList()
            }
            .show()
    }

    /** The transport the Native AA block is currently showing settings for. */
    private fun pendingHotspotSource(): LocalHotspotPolicy.Source =
        LocalHotspotPolicy.source(Build.VERSION.SDK_INT, pendingUseSystemHotspot ?: settings.useSystemHotspot)

    private fun pendingNativeTransport(): NativeTransport =
        pendingNativeApTransport ?: NativeStrategy.DEFAULT

    /** The Bluetooth route represented by the unsaved controls currently on screen. */
    /** One route switch changed; the others follow, because only one route runs. */
    private fun pendingExternalBtRoute(): ExternalBtTransportPolicy.Route =
        ExternalBtTransportPolicy.route(
            ZbtDiscovery.snapshot(),
            pendingExternalBtZbtTransport ?: settings.externalBtZbtTransport,
            pendingNativeAaIgnoreExternalBt ?: settings.nativeAaIgnoreExternalBt,
            blinkTransportEnabled = pendingExternalBtBlinkTransport ?: settings.externalBtBlinkTransport,
            fytModuleEvidence = BluetoothHelper.fytModuleEvidence,
            hctServiceAvailable = HctServiceObserver.available(requireContext()),
            zjSocketEnabled = pendingExternalBtZjSocketTransport ?: settings.externalBtZjSocketTransport,
            zjSocketConnects = ZjSocketProbe.answer(),
            sudingEnabled = pendingExternalBtSudingTransport ?: settings.externalBtSudingTransport,
            sudingSocketConnects = SudingProbe.answer()
        )

    /** The WiFi Direct band the block is currently showing settings for. */
    private fun pendingP2pBandPreference(): P2pBandPreference =
        P2pBandPreference.fromSetting(pendingWifiDirectBand ?: 0)

    /** The hotspot band the block is currently showing settings for. */
    private fun pendingHotspotBandPreference(): HotspotBandPreference =
        HotspotBandPreference.fromSetting(pendingHotspotBand ?: 0)

    /**
     * Which 5 GHz channel to ask for, on whichever transport this block is showing.
     *
     * One setting shown in three places rather than one per transport: which channels a phone will
     * join is decided by its own regulatory domain, so the answer follows the user's phone and
     * country and not the transport, and somebody who switches transport to work around the problem
     * must not silently lose the choice.
     *
     * A dialog rather than the segmented buttons the two band settings use, because there are five
     * channels and that layout holds three.
     */
    private fun addFiveGhzChannelSetting(items: MutableList<SettingItem>) {
        val current = FiveGhzChannelPolicy.pinnedChannel(pendingFiveGhzChannel ?: 0)
        val values = listOf(FiveGhzChannelPolicy.AUTOMATIC) + FiveGhzChannelPolicy.CHANNELS
        val labels = values.map { channel ->
            if (channel == FiveGhzChannelPolicy.AUTOMATIC) getString(R.string.five_ghz_channel_auto)
            else getString(
                R.string.five_ghz_channel_option,
                channel,
                FiveGhzChannelPolicy.frequencyMhz(channel),
            )
        }.toTypedArray()
        items.add(SettingItem.SettingEntry(
            stableId = "fiveGhzChannel",
            nameResId = R.string.five_ghz_channel,
            helpResId = R.string.five_ghz_channel_hint,
            value = labels[values.indexOf(current)],
            searchKeywords = "channel 36 40 44 48 149 unii 5ghz region country band",
            onClick = { _ ->
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.five_ghz_channel)
                    .setSingleChoiceItems(labels, values.indexOf(current)) { dialog, which ->
                        pendingFiveGhzChannel = values[which]
                        checkChanges()
                        dialog.dismiss()
                        updateSettingsList()
                    }
                    .show()
            }
        ))
    }

    /**
     * Whether this unit leaves its own WiFi network for the bring-up. Only where the platform would
     * honour it: below Android 10 anything may ask, from 10 to 14 the overlay permission gets past
     * the framework's check and the hint says so, and from 15 there is no route, so no row.
     */
    private fun addStationStandDownSetting(items: MutableList<SettingItem>) {
        if (!StationStandDownPolicy.isAvailable(Build.VERSION.SDK_INT, true)) return
        items.add(SettingItem.SegmentedButtonSettingEntry(
            stableId = "stationStandDownMode",
            nameResId = R.string.stand_down_station,
            options = listOf(
                getString(R.string.stand_down_station_auto),
                getString(R.string.stand_down_station_always),
                getString(R.string.stand_down_station_never)
            ),
            selectedIndex = (pendingStationStandDownMode ?: 0).coerceIn(0, 2),
            helpResId = R.string.stand_down_station_hint,
            onOptionSelected = { index ->
                pendingStationStandDownMode = index
                checkChanges()
                updateSettingsList()
            }
        ))
        val overlayGranted = AppPermissions.isOverlayGranted(requireContext())
        if (!StationStandDownPolicy.isAvailable(Build.VERSION.SDK_INT, overlayGranted)) {
            items.add(SettingItem.InfoBanner(
                stableId = "stationStandDownOverlay",
                textResId = R.string.stand_down_station_needs_overlay
            ))
        }
    }

    /**
     * Whether the group keeps its name and passphrase between bring-ups, and what can change them.
     *
     * Only where the group is ours to name: the hotspot's identity is the access point's own. From
     * API 29 one row owns the pair, typed or drawn. Below it nothing can name a group, so the rotate
     * row is the only lever and it works by purging the platform's stored profile.
     */
    private fun addWifiDirectIdentitySettings(items: MutableList<SettingItem>) {
        // Below API 29 the app cannot name the group at all: the platform picks the name and keeps
        // its own profile, so the toggle and the rows describe that arrangement instead of this one.
        val appNamesGroup = Build.VERSION.SDK_INT >= P2pIdentityRotationPolicy.NAMED_CREATE_SDK
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "wifiDirectStableIdentity",
            nameResId = R.string.wifi_direct_stable_identity,
            descriptionResId = if (appNamesGroup) R.string.wifi_direct_stable_identity_summary
                else R.string.wifi_direct_stable_identity_legacy_summary,
            helpResId = if (appNamesGroup) R.string.wifi_direct_stable_identity_description
                else R.string.wifi_direct_stable_identity_description_legacy,
            isChecked = pendingWifiDirectStableIdentity ?: settings.wifiDirectStableIdentity,
            searchKeywords = "persistent group ssid passphrase password same network reconnect faster",
            onCheckedChanged = { isChecked ->
                pendingWifiDirectStableIdentity = isChecked
                checkChanges()
                updateSettingsList()
            }
        ))
        // Above the early return below: what the last group actually was is worth reading whether or
        // not its identity is kept, and below API 29 it is the only place the pair is ever legible.
        addWifiDirectLastNetworkRow(items)
        if (pendingWifiDirectStableIdentity == false) return
        if (appNamesGroup) {
            // One row owns the pair here, and its "pick new ones" button is what the separate
            // rotate row below does, so that row would be a second way to do the same thing.
            addWifiDirectIdentityEditRow(items)
            return
        }
        items.add(SettingItem.InfoBanner(
            stableId = "wifiDirectIdentityLegacy",
            textResId = R.string.wifi_direct_group_identity_legacy
        ))
        // Below API 29 this is the only rename lever there is: nothing can name a group, so the
        // platform's stored profile has to be purged for it to pick a different one.
        items.add(SettingItem.SettingEntry(
            stableId = "wifiDirectNewIdentity",
            nameResId = R.string.wifi_direct_new_identity,
            helpResId = R.string.wifi_direct_new_identity_help,
            // The read-back record, not the stability yardstick: that one is only written on an
            // assessed create, so it can name a group older than the one on the air.
            value = settings.wifiDirectLastReadBack?.networkName
                ?: getString(R.string.wifi_direct_new_identity_none),
            searchKeywords = "forget reset ssid passphrase password group name",
            onClick = { _ ->
                MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                    .setTitle(R.string.wifi_direct_new_identity)
                    .setMessage(R.string.wifi_direct_new_identity_confirm)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        settings.wifiDirectRotationPending = true
                        rotateWifiDirectIdentityNow()
                        updateSettingsList()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        ))
    }

    /**
     * Fires the rotate, which the service applies now or defers, and says which it did.
     *
     * The saved mode, not the pending one: the running launcher is what the service asks. A
     * handshake is invisible from here, so the toast can only be hopeful.
     */
    private fun rotateWifiDirectIdentityNow() {
        requireContext().startService(
            Intent(requireContext(), AapService::class.java).apply {
                action = AapService.ACTION_ROTATE_WIFI_DIRECT_IDENTITY
            }
        )
        val appliesNow = P2pIdentityRotationPolicy.applyNow(
            sessionLive = App.provide(requireContext()).commManager.isConnected,
            handshakeInFlight = false,
            nativeWifiDirectActive = settings.wifiConnectionMode == WifiLauncherMode.NATIVE &&
                settings.nativeApStrategy == NativeStrategy.WIFI_DIRECT,
        )
        ToastUtils.showToast(
            requireContext(),
            if (appliesNow) R.string.wifi_direct_new_identity_applied
            else R.string.wifi_direct_new_identity_done,
            Toast.LENGTH_LONG,
            force = true
        )
    }

    /**
     * The name, password and address the last group actually came up with, whatever named it.
     *
     * Read from a persisted record rather than the live group, because this screen stops the
     * wireless stack before it draws. The row never shows the password; the dialog does.
     */
    private fun addWifiDirectLastNetworkRow(items: MutableList<SettingItem>) {
        val onAir = settings.wifiDirectLastReadBack
        items.add(SettingItem.SettingEntry(
            stableId = "wifiDirectLastNetwork",
            nameResId = R.string.wifi_direct_last_network,
            helpResId = R.string.wifi_direct_last_network_help,
            value = onAir?.networkName ?: getString(R.string.wifi_direct_last_network_none),
            searchKeywords = "wifi direct ssid passphrase password bssid mac address show see what is my network",
            onClick = { _ -> showWifiDirectLastNetworkDialog(onAir) }
        ))
    }

    private fun showWifiDirectLastNetworkDialog(onAir: ObservedP2pCredentials?) {
        val body = StringBuilder()
        if (onAir == null) {
            body.append(getString(R.string.wifi_direct_last_network_none))
        } else {
            body.append(
                getString(
                    R.string.wifi_direct_last_network_details,
                    onAir.networkName,
                    onAir.passphrase,
                    onAir.bssid.ifEmpty { getString(R.string.wifi_direct_last_network_address_unknown) },
                )
            )
            // The one failure this dialog is most often opened for, named in the user's terms.
            if (!SoftApBssidPolicy.isUsable(onAir.bssid)) {
                body.append("\n\n").append(getString(R.string.wifi_direct_last_network_no_bssid))
            }
            val asked = settings.wifiDirectGroupIdentity
            if (Build.VERSION.SDK_INT >= P2pIdentityRotationPolicy.NAMED_CREATE_SDK && asked != null &&
                (asked.networkName != onAir.networkName || asked.passphrase != onAir.passphrase)
            ) {
                body.append("\n\n").append(getString(R.string.wifi_direct_last_network_differs))
            }
        }
        body.append("\n\n").append(getString(R.string.wifi_direct_last_network_hint))
        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.wifi_direct_last_network_title)
            .setMessage(body.toString())
            .setPositiveButton(android.R.string.ok, null)
        if (onAir != null) {
            builder.setNeutralButton(R.string.copy) { _, _ ->
                val clipboard = requireContext()
                    .getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText(onAir.networkName, onAir.passphrase))
                ToastUtils.showToast(
                    requireContext(), R.string.wifi_direct_credentials_copied,
                    Toast.LENGTH_SHORT, force = true
                )
            }
        }
        builder.show()
    }

    /** The typed pair. Both fields in one dialog, because a password moves the name with it. */
    private fun addWifiDirectIdentityEditRow(items: MutableList<SettingItem>) {
        val userSet = pendingWifiDirectIdentityUserSet ?: settings.wifiDirectIdentityUserSet
        val pair = pendingWifiDirectGroupIdentity
        items.add(SettingItem.SettingEntry(
            stableId = "wifiDirectGroupIdentity",
            nameResId = R.string.wifi_direct_group_identity,
            helpResId = R.string.wifi_direct_group_identity_help,
            value = if (userSet && pair != null)
                pair.networkName + "  ·  " + "•".repeat(pair.passphrase.length)
            else getString(R.string.wifi_direct_group_identity_auto),
            searchKeywords = "wifi direct ssid network name passphrase password set change custom own known",
            onClick = { _ ->
                DialogUtils.showTwoFieldDialog(
                    requireContext(),
                    R.string.wifi_direct_group_identity,
                    R.string.wifi_direct_group_identity_message,
                    R.string.wifi_direct_group_identity_name_hint,
                    if (userSet) pair?.networkName else null,
                    R.string.wifi_direct_group_identity_passphrase_hint,
                    if (userSet) pair?.passphrase else null,
                    neutralResId = R.string.wifi_direct_group_identity_pick_new,
                    onNeutral = { clearWifiDirectIdentity() },
                ) { typedName, typedPassphrase ->
                    applyWifiDirectIdentityEdit(typedName, typedPassphrase)
                }
            }
        ))
    }

    /**
     * Hands the pair back to the app, which draws a fresh one at the next create. Unlike an empty
     * OK this always applies: asking for new values is a request even when none were typed.
     */
    private fun clearWifiDirectIdentity() {
        pendingWifiDirectGroupIdentity = null
        pendingWifiDirectIdentityUserSet = false
        checkChanges()
        updateSettingsList()
    }

    private fun applyWifiDirectIdentityEdit(typedName: String, typedPassphrase: String) {
        when (val outcome = P2pIdentityEditPolicy.edit(
            current = pendingWifiDirectGroupIdentity,
            typedName = typedName,
            typedPassphrase = typedPassphrase,
            deviceName = AapService.wifiDirectName.value,
        )) {
            is P2pIdentityEdit.Rejected -> {
                // Rejected at the dialog, like the static BSSID row: a pair the platform refuses
                // fails much later, at createGroup, where nothing points back at what was typed.
                ToastUtils.showToast(
                    requireContext(),
                    when (outcome.why) {
                        P2pIdentityRejection.NAME_SHAPE ->
                            R.string.wifi_direct_group_identity_invalid_name
                        P2pIdentityRejection.PASSPHRASE_LENGTH ->
                            R.string.wifi_direct_group_identity_invalid_passphrase_length
                        P2pIdentityRejection.PASSPHRASE_CHARSET ->
                            R.string.wifi_direct_group_identity_invalid_passphrase_charset
                    },
                    Toast.LENGTH_LONG, force = true
                )
                return
            }
            P2pIdentityEdit.Unchanged -> return
            P2pIdentityEdit.Cleared -> {
                // OK on an untouched dialog must not read as "discard the pair": clearing is only a
                // change where there was typing to clear, and otherwise renames the group for nothing.
                // The neutral button is the deliberate ask and goes through clearWifiDirectIdentity.
                if (pendingWifiDirectIdentityUserSet != true) return
                pendingWifiDirectGroupIdentity = null
                pendingWifiDirectIdentityUserSet = false
            }
            is P2pIdentityEdit.Accepted -> {
                pendingWifiDirectGroupIdentity = outcome.identity
                pendingWifiDirectIdentityUserSet = true
                if (outcome.recoded) {
                    ToastUtils.showToast(
                        requireContext(),
                        getString(
                            R.string.wifi_direct_group_identity_recoded,
                            outcome.identity.networkName
                        ),
                        Toast.LENGTH_LONG, force = true
                    )
                }
            }
        }
        checkChanges()
        updateSettingsList()
    }

    /** Who carries the Bluetooth half of Native AA: the relay, a module, or this unit's radio. */
    /** Which phone, and how it is woken: the Native rows that read this unit's own Bluetooth. */
    private fun addNativeBluetoothRows(items: MutableList<SettingItem>) {
        items.add(SettingItem.SubHeader("bluetooth", R.string.settings_bluetooth))

        if (ExternalBtTransportPolicy.usesExternalModule(pendingExternalBtRoute())) {
            items.add(SettingItem.InfoBanner(
                stableId = "externalBtModuleControlsHint",
                textResId = R.string.external_bt_module_controls_hint
            ))
            settings.lastExternalModulePhoneMac.takeIf { it.isNotBlank() }?.let { phoneMac ->
                items.add(SettingItem.SettingEntry(
                    stableId = "externalBtModuleLastPhone",
                    nameResId = R.string.external_bt_module_last_phone,
                    value = phoneMac,
                    onClick = { }
                ))
            }
        } else {
            // Multi-Driver Selection settings for Native AA
            val currentDriverMode = pendingNativeDriverSelectionMode ?: NativeDriverSelectionPolicy.Mode.AUTO
            items.add(SettingItem.SegmentedButtonSettingEntry(
                stableId = "nativeDriverSelectionMode",
                nameResId = R.string.native_driver_selection_title,
                helpResId = R.string.native_driver_selection_help,
                options = listOf(
                    getString(R.string.native_driver_selection_mode_off),
                    getString(R.string.native_driver_selection_mode_auto),
                    getString(R.string.native_driver_selection_mode_always)
                ),
                selectedIndex = currentDriverMode.id,
                onOptionSelected = { index ->
                    pendingNativeDriverSelectionMode = NativeDriverSelectionPolicy.Mode.fromId(index)
                    checkChanges()
                    updateSettingsList()
                }
            ))

            if (currentDriverMode != NativeDriverSelectionPolicy.Mode.DISABLED) {
                val currentTimeout = pendingNativeDriverSelectionTimeout ?: NativeDriverSelectionPolicy.DEFAULT_TIMEOUT_SEC
                items.add(SettingItem.SliderSettingEntry(
                    stableId = "nativeDriverSelectionTimeout",
                    nameResId = R.string.native_driver_selection_timeout,
                    helpResId = R.string.native_driver_selection_timeout_help,
                    value = "${currentTimeout}s",
                    sliderValue = currentTimeout.toFloat(),
                    valueFrom = NativeDriverSelectionPolicy.MIN_TIMEOUT_SEC.toFloat(),
                    valueTo = NativeDriverSelectionPolicy.MAX_TIMEOUT_SEC.toFloat(),
                    stepSize = 1f,
                    onValueChanged = { newVal ->
                        pendingNativeDriverSelectionTimeout = newVal.toInt()
                        checkChanges()
                    }
                ))
            }

            // Which phones the wake reaches, in order. Beside driver selection, since both choose the phone.
            val phonesList = pendingNativePhonesList ?: settings.nativePhonesList
            items.add(SettingItem.SettingEntry(
                stableId = "nativePhones",
                nameResId = R.string.native_phones_label,
                helpResId = R.string.native_phones_help,
                value = if (phonesList.isEmpty()) getString(R.string.native_phones_all)
                else phonesList.joinToString { phoneLabel(it) },
                onClick = { _ -> showPhonesEditor() }
            ))

            // Only asked when phones are listed: with an empty list it has nothing to narrow.
            if (phonesList.isNotEmpty()) {
                items.add(SettingItem.ToggleSettingEntry(
                    stableId = "nativeOnlyListedPhones",
                    nameResId = R.string.native_phones_only_label,
                    descriptionResId = R.string.native_phones_only_summary,
                    helpResId = R.string.native_phones_only_help,
                    isChecked = pendingNativeOnlyListedPhones ?: settings.nativeOnlyListedPhones,
                    onCheckedChanged = { isChecked ->
                        pendingNativeOnlyListedPhones = isChecked
                        checkChanges()
                    }
                ))
            }

            val currentServiceName = pendingBluetoothManagerServiceName ?: "bluetooth_manager"
            items.add(SettingItem.SettingEntry(
                stableId = "bluetoothAdapterServiceName",
                nameResId = R.string.bluetooth_adapter_label,
                helpResId = R.string.bluetooth_adapter_description,
                value = BluetoothHelper.getAdapterDescription(requireContext(), currentServiceName),
                onClick = { _ ->
                    val serviceNames = BluetoothHelper.listBluetoothServices()
                    val displayNames = serviceNames.map { name ->
                        BluetoothHelper.getAdapterDescription(requireContext(), name)
                    }.toTypedArray()

                    val selectedIndex = serviceNames.indexOf(currentServiceName).coerceAtLeast(0)

                    MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                        .setTitle(R.string.select_bt_adapter)
                        .setSingleChoiceItems(displayNames, selectedIndex) { dialog, which ->
                            dialog.dismiss()
                            pendingBluetoothManagerServiceName = serviceNames[which]
                            checkChanges()
                            updateSettingsList()
                        }
                        .show()
                }
            ))

            if (Build.VERSION.SDK_INT <= 32) {
                items.add(SettingItem.ToggleSettingEntry(
                    stableId = "nativeAaEnableBluetooth",
                    nameResId = R.string.native_aa_enable_bluetooth,
                    descriptionResId = R.string.native_aa_enable_bluetooth_description,
                    isChecked = pendingNativeAaEnableBluetooth ?: settings.nativeAaEnableBluetooth,
                    searchKeywords = "topway ts9 dual bluetooth data service radio enable startup",
                    onCheckedChanged = { isChecked ->
                        pendingNativeAaEnableBluetooth = isChecked
                        checkChanges()
                        updateSettingsList()
                    }
                ))
            }

            // An action, not a switch: the wake's cost is a property of this unit's own Bluetooth
            // stack, which is measured rather than asked. What a user can do is ask for the
            // measurement again, which is the only way back for a unit condemned by one reading.
            items.add(SettingItem.SettingEntry(
                stableId = "nativeAaWakeRemeasure",
                nameResId = R.string.native_aa_wake_remeasure,
                helpResId = R.string.native_aa_wake_remeasure_help,
                value = getString(
                    when (NativeAaWakeDamagePolicy.Verdict.of(settings.nativeAaWakeDamageVerdict)) {
                        NativeAaWakeDamagePolicy.Verdict.UNKNOWN -> R.string.native_aa_wake_verdict_unmeasured
                        NativeAaWakeDamagePolicy.Verdict.SAFE -> R.string.native_aa_wake_verdict_safe
                        NativeAaWakeDamagePolicy.Verdict.DESTRUCTIVE -> R.string.native_aa_wake_verdict_destructive
                    }
                ),
                searchKeywords = "bluetooth wake poke hands-free handsfree link reset measure again",
                onClick = { _ ->
                    MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                        .setTitle(R.string.native_aa_wake_remeasure)
                        .setMessage(R.string.native_aa_wake_remeasure_confirm)
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            settings.nativeAaWakeDamageVerdict = 0
                            settings.nativeAaRadioCycleVerdict = 0
                            settings.nativeAaWakeArmingsWithoutSession = 0
                            ToastUtils.showToast(
                                requireContext(),
                                R.string.native_aa_wake_remeasure_done,
                                Toast.LENGTH_LONG,
                                force = true
                            )
                            updateSettingsList()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            ))
        }
    }

    private fun addBluetoothRouteRows(items: MutableList<SettingItem>) {
        val discovery = ZbtDiscovery.snapshot()
        val fyt = BluetoothHelper.fytModuleEvidence
        val hct = HctServiceObserver.available(requireContext())
        val current = ExternalBtTransportPolicy.choiceOf(pendingRouteSwitches())
        // Not on FYT module units, which have no ZLink daemon; the route refuses ZBT there.
        val zbtOffered = discovery.decision.available && fyt == null
        val choices = ExternalBtTransportPolicy.routeChoices(
            current,
            moduleDetected = ExternalBtTransportPolicy.externalModuleDetected(
                discovery, fyt, hct, ZjSocketProbe.answer(), SudingProbe.answer()
            ),
            zbtOffered = zbtOffered,
            zjOffered = ExternalBtTransportPolicy.showZjSocketToggle(
                discovery, fyt, ExternalBtPolicy.ZJ_SOCKET_PATHS.any { File(it).exists() }, false),
            blinkOffered = ExternalBtTransportPolicy.showBlinkToggle(fyt, false),
            esp32Supported = Esp32RelaySession.isSupported(),
            sudingOffered = ExternalBtTransportPolicy.showSudingToggle(
                fyt,
                controlNodePresent = File(ExternalBtPolicy.SUDING_CONTROL_NODE).exists(),
                socketFilePresent = ExternalBtPolicy.SUDING_SOCKET_PATHS.any { File(it).exists() },
                enabled = false
            ),
        )
        // One option is no choice: below API 23 with no module there is only Automatic.
        if (choices.size > 1) items.add(SettingItem.SettingEntry(
            stableId = "bluetoothLink",
            nameResId = R.string.bt_link_title,
            value = routeChoiceLabel(current),
            descriptionResId = R.string.bt_link_summary,
            helpResId = routeChoiceHelp(current, discovery.decision.requiresIdentity || hct, fyt),
            searchKeywords = "route external bluetooth module zlink zbt zj socket suding carlinkit goc_rfcom rf_serial fyt blink duduauto esp32 relay board android radio",
            onClick = { showRouteChoiceDialog(choices, current) }
        ))

        if (current == ExternalBtTransportPolicy.RouteChoice.ESP32) {
            val store = Esp32RelayStore(requireContext())
            items.add(SettingItem.SettingEntry(
                stableId = "Esp32Relay",
                nameResId = R.string.esp32_relay_settings_title,
                value = store.deviceName ?: store.deviceAddress ?: getString(R.string.esp32_relay_settings_summary),
                searchKeywords = "bluetooth relay board esp32 pair disconnect ble openhu",
                onClick = {
                    // That page saves at once, so it must open on the relay this row chose.
                    applyPendingEsp32Relay()
                    try {
                        findNavController().navigate(R.id.action_settingsFragment_to_esp32RelaySettingsFragment)
                    } catch (_: Exception) { }
                }
            ))
        }

        // Beside the choice, since its help says to run the test before choosing the module.
        if (zbtOffered || current == ExternalBtTransportPolicy.RouteChoice.ZBT) {
            items.add(SettingItem.SettingEntry(
                stableId = "zbtProbe",
                nameResId = R.string.zbt_probe_title,
                helpResId = R.string.zbt_probe_help,
                value = zbtProbeResult ?: getString(R.string.zbt_probe_idle),
                searchKeywords = "zbt zlink external bluetooth module probe test vendor daemon rfcomm",
                onClick = { _ -> confirmAndRunZbtProbe() }
            ))
        }
    }

    /** The route switches as this screen holds them, the relay's included. */
    private fun pendingRouteSwitches() = ExternalBtTransportPolicy.RouteSwitches(
        blink = pendingExternalBtBlinkTransport ?: settings.externalBtBlinkTransport,
        zjSocket = pendingExternalBtZjSocketTransport ?: settings.externalBtZjSocketTransport,
        suding = pendingExternalBtSudingTransport ?: settings.externalBtSudingTransport,
        zbt = pendingExternalBtZbtTransport ?: settings.externalBtZbtTransport,
        androidRadio = pendingNativeAaIgnoreExternalBt ?: settings.nativeAaIgnoreExternalBt,
        esp32 = Esp32RelaySession.isSupported() &&
            (pendingEsp32RelayEnabled ?: Esp32RelayStore(requireContext()).enabled),
    )

    private fun routeChoiceLabel(choice: ExternalBtTransportPolicy.RouteChoice): String = getString(when (choice) {
        ExternalBtTransportPolicy.RouteChoice.AUTOMATIC -> R.string.bt_link_automatic
        ExternalBtTransportPolicy.RouteChoice.ANDROID_RADIO -> R.string.bt_link_this_unit
        ExternalBtTransportPolicy.RouteChoice.ZBT -> R.string.bt_link_zlink
        ExternalBtTransportPolicy.RouteChoice.ZJ_SOCKET -> R.string.bt_link_zj
        ExternalBtTransportPolicy.RouteChoice.SUDING -> R.string.bt_link_suding
        ExternalBtTransportPolicy.RouteChoice.BLINK -> R.string.bt_link_blink
        ExternalBtTransportPolicy.RouteChoice.ESP32 ->
            if (Esp32RelayStore(requireContext()).deviceAddress == null) R.string.bt_link_esp32_unpaired
            else R.string.bt_link_esp32
    })

    /** The (?) explains the choice in force, so each choice keeps its own warning. */
    private fun routeChoiceHelp(choice: ExternalBtTransportPolicy.RouteChoice, candidate: Boolean, fyt: String?): Int = when (choice) {
        ExternalBtTransportPolicy.RouteChoice.AUTOMATIC -> R.string.bt_link_help
        ExternalBtTransportPolicy.RouteChoice.ANDROID_RADIO ->
            if (candidate && fyt == null) R.string.native_aa_candidate_android_radio_description
            else R.string.native_aa_ignore_external_bt_description
        ExternalBtTransportPolicy.RouteChoice.ZBT ->
            if (ZbtDiscovery.snapshot().decision.requiresIdentity) R.string.external_bt_candidate_transport_description
            else R.string.external_bt_transport_description
        ExternalBtTransportPolicy.RouteChoice.ZJ_SOCKET -> R.string.external_bt_zj_socket_transport_description
        ExternalBtTransportPolicy.RouteChoice.SUDING -> R.string.external_bt_suding_transport_description
        ExternalBtTransportPolicy.RouteChoice.BLINK -> R.string.external_bt_blink_transport_description
        ExternalBtTransportPolicy.RouteChoice.ESP32 -> R.string.esp32_relay_enabled_help
    }

    private fun showRouteChoiceDialog(
        choices: List<ExternalBtTransportPolicy.RouteChoice>,
        current: ExternalBtTransportPolicy.RouteChoice,
    ) {
        val labels = choices.map { routeChoiceLabel(it) }.toTypedArray()
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.bt_link_title)
            .setSingleChoiceItems(labels, choices.indexOf(current).coerceAtLeast(0)) { dialog, which ->
                dialog.dismiss()
                setRouteChoice(choices[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** One choice, because only one route runs: every other switch goes off with it. */
    private fun setRouteChoice(choice: ExternalBtTransportPolicy.RouteChoice) {
        val next = ExternalBtTransportPolicy.switchesFor(choice)
        pendingExternalBtBlinkTransport = next.blink
        pendingExternalBtZjSocketTransport = next.zjSocket
        pendingExternalBtSudingTransport = next.suding
        pendingExternalBtZbtTransport = next.zbt
        pendingNativeAaIgnoreExternalBt = next.androidRadio
        if (Esp32RelaySession.isSupported()) pendingEsp32RelayEnabled = next.esp32
        checkChanges()
        updateSettingsList()
    }

    /** Writes the relay's master switch the way its own page does. */
    private fun applyPendingEsp32Relay() {
        val on = pendingEsp32RelayEnabled ?: return
        pendingEsp32RelayEnabled = null
        val store = Esp32RelayStore(requireContext())
        if (on == store.enabled) return
        store.enabled = on
        if (!on) Esp32RelaySession.close()
        Esp32RelaySession.syncWatchdog(requireContext())
    }

    private fun esp32RelayChangePending(): Boolean {
        val on = pendingEsp32RelayEnabled ?: return false
        return on != Esp32RelayStore(context ?: return false).enabled
    }

    /**
     * The band to ask for when this app creates the WiFi Direct group, plus what that choice costs.
     *
     * The mirror of [addHotspotBandSetting] on the other transport, and it replaces two toggles
     * that asked the same question in pieces - one that forced 2.4 GHz and one that opted a pre-Q
     * unit into asking for 5 GHz. Rendered only on the Native AA WiFi Direct arm, because
     * WifiDirectManager.createQuietGroup() is the single place it is read.
     *
     * Basic rather than Advanced, like the hotspot band beside it: this is the first thing to try
     * when a wireless session connects and shows no picture.
     */
    private fun addWifiDirectBandSetting(items: MutableList<SettingItem>) {
        items.add(SettingItem.SegmentedButtonSettingEntry(
            stableId = "wifiDirectBand",
            nameResId = R.string.wifi_direct_band,
            helpResId = R.string.wifi_direct_band_hint,
            options = listOf(
                getString(R.string.wifi_direct_band_auto),
                getString(R.string.wifi_direct_band_5ghz),
                getString(R.string.wifi_direct_band_24ghz)
            ),
            selectedIndex = (pendingWifiDirectBand ?: 0).coerceIn(0, 2),
            onOptionSelected = { index ->
                pendingWifiDirectBand = index
                checkChanges()
                // The channel row below appears and disappears with this choice, so the list is
                // rebuilt rather than only the row redrawn.
                updateSettingsList()
            }
        ))
    }

    /** A recovery for a stuck WiFi Direct stack, so it sits below the band and channel choices. */
    private fun addAutoRestartWifiSetting(items: MutableList<SettingItem>) {
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "autoRestartWifiWhenP2pStuck",
            nameResId = R.string.auto_restart_wifi_title,
            descriptionResId = R.string.auto_restart_wifi_summary,
            helpResId = R.string.auto_restart_wifi_description,
            isChecked = pendingAutoRestartWifi ?: settings.autoRestartWifiWhenP2pStuck,
            onCheckedChanged = { isChecked ->
                pendingAutoRestartWifi = isChecked
                checkChanges()
                updateSettingsList()
                if (isChecked) probeWifiRestartRoute()
            }
        ))
    }

    private fun addHotspotWifiOffSetting(items: MutableList<SettingItem>) {
        val checked = pendingHotspotWifiOff ?: settings.hotspotWifiOff
        val byHand = Build.VERSION.SDK_INT < HotspotWifiOffPolicy.COMMAND_SDK
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "hotspotWifiOff",
            nameResId = R.string.hotspot_wifi_off,
            // SettingsStringLimitsTest reads this line and the next, so the checked keys stay there.
            descriptionResId = when {
                !byHand && !checked -> R.string.hotspot_wifi_off_summary
                byHand -> R.string.hotspot_wifi_off_by_hand
                settings.wifiRestartRootGranted -> R.string.hotspot_wifi_off_root
                settings.wifiRestartAdbVerified -> R.string.hotspot_wifi_off_adb
                else -> R.string.hotspot_wifi_off_manual
            },
            // With "Wi-Fi scanning" on, the unit can still scan with Wi-Fi off.
            helpResId = if (byHand) R.string.hotspot_wifi_off_help_by_hand else when (ScanSourceProbe.read(requireContext()).wifiScanAlwaysAvailable) {
                true -> R.string.hotspot_wifi_off_help_scanning_on
                false -> R.string.hotspot_wifi_off_help_scanning_off
                null -> R.string.hotspot_wifi_off_help_scanning_unknown
            },
            isChecked = checked,
            onCheckedChanged = { isChecked ->
                pendingHotspotWifiOff = isChecked
                checkChanges()
                updateSettingsList()
                if (isChecked) {
                    if (Build.VERSION.SDK_INT >= HotspotWifiOffPolicy.COMMAND_SDK) proveWifiOffRoute() else openWifiSettings()
                }
            }
        ))
    }

    /** The setup moment. With no route the panel opens from this tap, and the user owns Wi-Fi. */
    private fun proveWifiOffRoute() {
        viewLifecycleOwner.lifecycleScope.launch {
            val ctx = context ?: return@launch
            val route = WifiStackRecovery.proveRoute(ctx.applicationContext)
            updateSettingsList()
            if (route == OemAppManager.ExecutionBackend.NONE) openWifiSettings()
        }
    }

    private fun openWifiSettings() {
        try {
            startActivity(WifiStackRecovery.wifiPanelIntent())
        } catch (e: Exception) {
            AppLog.w("SettingsFragment: could not open the Wi-Fi panel: ${e.message}")
        }
    }

    /** The route is proven now, while the user is at the settings screen. */
    private fun probeWifiRestartRoute() {
        viewLifecycleOwner.lifecycleScope.launch {
            val ctx = context ?: return@launch
            val message = when (WifiStackRecovery.proveRoute(ctx.applicationContext)) {
                OemAppManager.ExecutionBackend.ROOT -> R.string.auto_restart_wifi_root_granted
                OemAppManager.ExecutionBackend.ADB -> R.string.auto_restart_wifi_adb
                OemAppManager.ExecutionBackend.NONE -> R.string.auto_restart_wifi_unavailable
            }
            ToastUtils.showToast(ctx, message, Toast.LENGTH_LONG, force = true)
        }
    }

    /**
     * The band to ask for when this app brings the hotspot up, plus what that choice costs.
     *
     * Rendered wherever the hotspot is switched on by us: the Native AA hotspot transport and
     * wireless mode 2 strategy 4. Deliberately not offered where nothing calls
     * HotspotManager.setHotspotEnabled(), since a control that changes nothing is worse than none.
     */
    private fun addHotspotBandSetting(items: MutableList<SettingItem>, picksSource: Boolean = false) {
        val shown = if (picksSource) {
            LocalHotspotPolicy.shownBand(Build.VERSION.SDK_INT, pendingHotspotSource(), pendingHotspotBandPreference())
        } else {
            pendingHotspotBandPreference()
        }
        items.add(SettingItem.SegmentedButtonSettingEntry(
            stableId = "hotspotBand",
            nameResId = R.string.hotspot_band,
            helpResId = when {
                !picksSource -> R.string.hotspot_band_hint
                Build.VERSION.SDK_INT >= LocalHotspotPolicy.BAND_REQUEST_SDK -> R.string.hotspot_band_source_hint_a16
                else -> R.string.hotspot_band_source_hint
            },
            options = listOf(
                getString(R.string.hotspot_band_auto),
                getString(R.string.hotspot_band_5ghz),
                getString(R.string.hotspot_band_24ghz)
            ),
            selectedIndex = shown.ordinal,
            onOptionSelected = { index ->
                pendingHotspotBand = index
                val sourceChanged = picksSource && applyHotspotSourceForBand()
                checkChanges()
                updateSettingsList()
                // The band alone needs no credentials preflight: it changes what we ask the radio
                // for, not what this unit can tell a phone. A changed source does change that.
                if (sourceChanged) onHotspotSourceChangedByBand()
            }
        ))
    }

    /** Moves "Use the system hotspot" to the source that can run on the picked band. True when it moved. */
    private fun applyHotspotSourceForBand(): Boolean {
        val before = pendingUseSystemHotspot ?: settings.useSystemHotspot
        val after = LocalHotspotPolicy.useSystemAfterBandChoice(
            Build.VERSION.SDK_INT, pendingHotspotBandPreference(), before
        )
        pendingUseSystemHotspot = after
        // The local hotspot started by itself. Keep that when the choice moves to the system one.
        if (after && !before) pendingAutoEnableHotspot = true
        return before != after
    }

    /** One dialog at a time: the start permission first, else what the new source still needs. */
    private fun onHotspotSourceChangedByBand() {
        if (pendingUseSystemHotspot == true && !AppPermissions.isWriteSettingsGranted(requireContext())) {
            showPermissionDialog()
        } else {
            runCredentialsPreflight()
        }
    }

    private fun addHotspotToggle(items: MutableList<SettingItem>) {
        items.add(SettingItem.ToggleSettingEntry(
            stableId = "autoEnableHotspot",
            nameResId = R.string.auto_enable_hotspot,
            descriptionResId = R.string.auto_enable_hotspot_summary,
            helpResId = R.string.auto_enable_hotspot_description,
            isChecked = pendingAutoEnableHotspot ?: false,
            onCheckedChanged = { isChecked ->
                if (isChecked) {
                    if (!AppPermissions.isWriteSettingsGranted(requireContext())) {
                        showPermissionDialog()
                    } else {
                        showExperimentalWarning()
                    }
                } else {
                    pendingAutoEnableHotspot = false
                    checkChanges()
                    updateSettingsList()
                }
            }
        ))
    }


    private fun headunitServerNetworkLabel(network: HeadunitServerNetwork): Int = when (network) {
        HeadunitServerNetwork.PHONE_HOTSPOT -> R.string.headunit_server_network_phone
        HeadunitServerNetwork.UNIT_HOTSPOT -> R.string.headunit_server_network_unit
        HeadunitServerNetwork.SHARED -> R.string.headunit_server_network_shared
    }

    private fun getAutoConnectSummary(): String {
        val order = settings.autoConnectPriorityOrder
        val enabledNames = order.mapNotNull { id ->
            val isEnabled = when (id) {
                Settings.AUTO_CONNECT_LAST_SESSION -> settings.autoConnectLastSession
                Settings.AUTO_CONNECT_SELF_MODE -> settings.autoStartSelfMode
                Settings.AUTO_CONNECT_SINGLE_USB -> settings.autoConnectSingleUsbDevice
                else -> false
            }
            if (isEnabled) {
                when (id) {
                    Settings.AUTO_CONNECT_LAST_SESSION -> getString(R.string.auto_connect_last_session)
                    Settings.AUTO_CONNECT_SELF_MODE -> getString(R.string.auto_start_self_mode)
                    Settings.AUTO_CONNECT_SINGLE_USB -> getString(R.string.auto_connect_single_usb)
                    else -> null
                }
            } else null
        }
        val delay = settings.autoConnectDelaySeconds
        val baseSummary = if (enabledNames.isEmpty()) {
            getString(R.string.auto_connect_all_disabled)
        } else {
            enabledNames.joinToString(" → ")
        }
        return if (enabledNames.isNotEmpty() && delay > 0) {
            getString(R.string.auto_connect_delay_summary_format, baseSummary, delay)
        } else {
            baseSummary
        }
    }

    private fun handleNativeAaSelection() {
        // Retain the existing marker-specific explanation: the phone may be bonded to a chip
        // outside Android's paired-device list, so a generic compatibility dialog is insufficient.
        // Known external-module markers and firmware candidates both justify checking ZBT.
        // Candidates get the normal Android compatibility dialog if the bridge is unconfirmed;
        // only established external-module evidence can justify the module-specific refusal.
        val discovery = ZbtDiscovery.snapshot()
        val measurement = ZbtDiscovery.measurement(discovery.decision)
        val externalBtEvidence = measurement.decision.evidence
        if (externalBtEvidence != null) {
            // Unless there is a route to that chip, in which case the flat refusal below would be
            // wrong: either the user turned the transport on, or the daemon answered when asked.
            // The dial is a socket connect, so it never happens on this thread.
            // ZBT only counts off FYT module units, where the route can actually take it.
            val chosen = ((pendingExternalBtZbtTransport ?: settings.externalBtZbtTransport) &&
                BluetoothHelper.fytModuleEvidence == null) ||
                (pendingExternalBtBlinkTransport ?: settings.externalBtBlinkTransport) ||
                (pendingExternalBtZjSocketTransport ?: settings.externalBtZjSocketTransport) ||
                (pendingExternalBtSudingTransport ?: settings.externalBtSudingTransport)
            externalBtRouteJob?.cancel()
            externalBtRouteJob = viewLifecycleOwner.lifecycleScope.launch {
                val viaModule = if (chosen) true else if (BluetoothHelper.fytModuleEvidence != null) false else {
                    (discovery.reachable
                        ?: withContext(Dispatchers.IO) {
                            measurement.resolve(
                                cacheIdentityRefusal = false
                            )
                        }) || SudingProbe.answer() == true
                }
                if (!isAdded) return@launch
                if (measurement.fallsBackToAndroid && !viaModule) {
                    showAndroidNativeAaCompatibility()
                } else showExternalBtNativeAaDialog(externalBtEvidence, viaModule)
            }
            return
        }
        showAndroidNativeAaCompatibility()
    }

    // Extracted from the no-external-marker branch of handleNativeAaSelection. An unconfirmed
    // firmware candidate needs that same Android check and dialog, not the module refusal.
    // Keep both callers on this implementation so their compatibility advice stays identical.
    private fun showAndroidNativeAaCompatibility() {
        if (NativeAaHandshakeManager.checkCompatibility(requireContext())) {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.supported_nativeaa)
                .setMessage(R.string.supported_nativeaa_desc)
                .setPositiveButton(android.R.string.ok) { dialog, _ ->
                    acceptNativeAaMode()
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
                .setTitle(R.string.not_supported_nativeaa)
                .setMessage(R.string.not_supported_nativeaa_desc)
                .setPositiveButton(android.R.string.ok) { dialog, _ ->
                    acceptNativeAaMode()
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /** The external-module dialog, once the route it should describe is known. */
    private fun showExternalBtNativeAaDialog(externalBtEvidence: String, viaModule: Boolean) {
        MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(if (viaModule) R.string.external_bt_module_nativeaa else R.string.external_bt_nativeaa)
            .setMessage(
                if (viaModule) getString(R.string.external_bt_module_nativeaa_desc, externalBtEvidence)
                else getString(R.string.external_bt_nativeaa_desc, externalBtEvidence)
            )
            // Selecting the mode is still allowed either way. With a route to the module it is a
            // real choice; without one the mode is stored but the route stays switched off at
            // connection time, so turning the transport on later needs no second visit here.
            .setPositiveButton(android.R.string.ok) { dialog, _ ->
                acceptNativeAaMode()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Take the mode, then check whether this unit can actually run it.
     *
     * All three branches of [handleNativeAaSelection] end here. Selecting the mode is never blocked,
     * which is the behaviour those branches already had: they warn and let the user through, because
     * the app's own compatibility read is a prediction and the user's hardware is not.
     */
    private fun acceptNativeAaMode() {
        pendingWifiConnectionMode = WifiLauncherMode.NATIVE
        checkChanges()
        updateSettingsList()
        runCredentialsPreflight()
    }

    /**
     * Ask what this unit can tell a phone about its own network, and prompt for whatever it cannot.
     *
     * The reason this exists at the moment of *selection* rather than at connect time: every one of
     * these verdicts was already produced, correctly, during the handshake, and reported as a log
     * line and a toast over the projection screen. Users read neither, so the route gets reported as
     * broken while the two fields that would fix it sit unset a few rows below. Here the user is
     * already in Settings with a keyboard.
     *
     * Silent unless something is certain. See [NativeCredentialsPreflightPolicy].
     */
    private fun runCredentialsPreflight() {
        // The dialogs that reach here are not lifecycle-aware and are not dismissed with the view,
        // so this can be called after the view is gone — where viewLifecycleOwner throws rather
        // than returning null, before any isAdded check inside could help.
        val owner = view?.let { viewLifecycleOwner } ?: return
        val transport = pendingNativeTransport()
        val localHotspot = pendingHotspotSource() == LocalHotspotPolicy.Source.LOCAL_ONLY
        // One probe at a time. The transport control fires this on every change, and each run costs
        // up to ~1.5 s waiting on requestDeviceInfo plus an `ip link` subprocess — so toggling back
        // and forth would otherwise stack coroutines and show a dialog on top of a dialog.
        preflightJob?.cancel()
        preflightJob = owner.lifecycleScope.launch {
            val report = try {
                val probe = NativeCredentialsPreflight.probe(
                    context = requireContext().applicationContext,
                    transport = transport,
                    // The pending values, not the saved ones: the user may have typed an override
                    // in this session and not saved yet, and asking for it again would be absurd.
                    manualSsid = pendingHotspotSsid.orEmpty(),
                    manualPassword = pendingHotspotPassword.orEmpty(),
                    // The value for the transport being probed: the two addresses are different
                    // interfaces and one is never an answer for the other.
                    staticBssid = if (transport == NativeTransport.WIFI_DIRECT) pendingStaticP2pBSSID
                    else pendingStaticBSSID,
                    hotspotInterface = pendingHotspotInterface.orEmpty(),
                    localHotspot = localHotspot
                )
                NativeCredentialsPreflightPolicy.evaluate(transport, probe, localHotspot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A pre-flight that fails is not a finding. Saying nothing is the same outcome the
                // user had before this existed.
                AppLog.w("SettingsFragment: the credentials pre-flight could not run: ${e.message}")
                return@launch
            }
            if (!isAdded || !report.hasFindings) return@launch

            AppLog.i("SettingsFragment: credentials pre-flight for $transport: ${report.verdicts}")
            showPreflightReport(report)
        }
    }

    /**
     * Names everything the probe is sure of, in one dialog, and offers the remedy for each.
     *
     * One dialog rather than a chain of them. Both findings can apply at once, and the entry dialogs
     * only call back when the user confirms - a cancelled one would leave a chained follow-up
     * unreachable, which is how the location advice would get lost on exactly the unit that needs
     * both.
     */
    private fun showPreflightReport(report: PreflightReport) {
        if (!isAdded) return
        val body = StringBuilder(getString(R.string.preflight_intro))
        report.mustEnter.forEach { body.append("\n\n\u2022 ").append(getString(labelFor(it))) }
        if (report.locationServicesOff) {
            body.append("\n\n\u2022 ").append(getString(R.string.preflight_item_location))
        }

        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(R.string.preflight_title)
            .setMessage(body.toString())
            // Never blocking. The mode is already selected and stays selected: the user may know
            // something the probe does not, or may simply want to try it and see.
            .setNegativeButton(R.string.preflight_later, null)

        if (report.mustEnter.isNotEmpty()) {
            builder.setPositiveButton(R.string.preflight_enter_now) { dialog, _ ->
                dialog.dismiss()
                promptForField(report.mustEnter, 0)
            }
            if (report.locationServicesOff) {
                builder.setNeutralButton(R.string.preflight_open_location) { dialog, _ ->
                    dialog.dismiss()
                    openLocationSettings()
                }
            }
        } else {
            // Location is the only finding, so the toggle is the whole remedy and gets the main
            // button. Nothing here is worth typing by hand while it is off.
            builder.setPositiveButton(R.string.open_settings) { dialog, _ ->
                dialog.dismiss()
                openLocationSettings()
            }
        }
        builder.show()
    }

    private fun labelFor(field: CredentialField): Int = when (field) {
        CredentialField.HOTSPOT_NAME -> R.string.preflight_item_hotspot_name
        CredentialField.HOTSPOT_PASSWORD -> R.string.preflight_item_hotspot_password
        CredentialField.BSSID -> R.string.preflight_item_bssid
    }

    /**
     * Walks the missing fields one dialog at a time, reusing the same entry dialogs and the same
     * explanatory copy as the settings rows themselves, so the two routes cannot drift apart.
     *
     * Recursive on [index] rather than a loop, because each dialog resolves on a callback.
     */
    private fun promptForField(missing: List<CredentialField>, index: Int) {
        if (!isAdded || index >= missing.size) return
        val next = { promptForField(missing, index + 1) }

        when (missing[index]) {
            CredentialField.HOTSPOT_NAME -> DialogUtils.showTextInputDialogWithMessage(
                requireContext(),
                R.string.hotspot_ssid_override,
                R.string.hotspot_ssid_override_message,
                pendingHotspotSsid.orEmpty()
            ) { newVal ->
                pendingHotspotSsid = newVal.trim()
                checkChanges()
                updateSettingsList()
                next()
            }

            CredentialField.HOTSPOT_PASSWORD -> DialogUtils.showTextInputDialogWithMessage(
                requireContext(),
                R.string.hotspot_password_override,
                R.string.hotspot_password_override_message,
                pendingHotspotPassword.orEmpty()
            ) { newVal ->
                pendingHotspotPassword = newVal.trim()
                checkChanges()
                updateSettingsList()
                next()
            }

            // The field for the transport the probe ran on. The two addresses are different
            // interfaces, so writing the access point's here would be the mismatch this flow exists
            // to repair.
            CredentialField.BSSID -> {
                val forP2p = pendingNativeTransport() == NativeTransport.WIFI_DIRECT
                val current = if (forP2p) pendingStaticP2pBSSID else pendingStaticBSSID
                fun store(value: String) {
                    if (forP2p) pendingStaticP2pBSSID = value else pendingStaticBSSID = value
                }
                DialogUtils.showTextInputDialogWithMessage(
                requireContext(),
                if (forP2p) R.string.static_p2p_bssid_title else R.string.static_bssid_title,
                if (forP2p) R.string.static_p2p_bssid_desc else R.string.static_bssid_desc,
                current?.takeIf { SoftApBssidPolicy.isUsable(it) }.orEmpty()
            ) { newVal ->
                // Checked here as well as at the row, because a value that is not MAC-shaped is
                // worse than none: it beats every automatic source and fails much later, at Type 3
                // time, with a message that blames location services.
                val trimmed = newVal.trim()
                when {
                    trimmed.isEmpty() -> {
                        store("0")
                        checkChanges()
                        updateSettingsList()
                        next()
                    }
                    SoftApBssidPolicy.isUsable(trimmed) -> {
                        store(trimmed)
                        checkChanges()
                        updateSettingsList()
                        next()
                    }
                    else -> {
                        ToastUtils.showToast(requireContext(), R.string.preflight_invalid_bssid, Toast.LENGTH_LONG, force = true)
                        // Ask again rather than move on: this is the field where a wrong value does
                        // more harm than no value.
                        promptForField(missing, index)
                    }
                }
            }
            }
        }
    }

    /** The same deep-link shape as [showPermissionDialog], including its refusal to crash. */
    private fun openLocationSettings() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } catch (e: Exception) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            } catch (e2: Exception) {
                AppLog.w("SettingsFragment: could not open the location settings: ${e2.message}")
            }
        }
    }

    companion object {
        private val SAVE_ITEM_ID = 1001

        /**
         * A second recreate with a sub-screen open saves no position, since this view was never built.
         * This carries it over. SettingsActivity clears it on a normal open.
         */
        @JvmStatic
        var carriedScroll: android.os.Parcelable? = null

        /**
         * The external-Bluetooth probe runs here rather than on the fragment's scope, and its
         * verdict lives here rather than on the instance.
         *
         * Its listening phase asks the user to start a wireless connection, which on these units
         * means the vendor's projection app taking the display and destroying this fragment's view.
         * A view-scoped job would die with it and report that nothing arrived during a run it was
         * never allowed to finish, which is exactly the answer the probe exists to distinguish.
         *
         * Nothing here holds a Context, so outliving the screen leaks nothing.
         */
        private val zbtProbeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var zbtProbeJob: Job? = null

        /** Latest probe verdict or progress line, or null if it has never been run. */
        @Volatile
        private var zbtProbeResult: String? = null
    }

    private fun showOemAppManagementDialog() {
        val context = requireContext()
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_oem_app_manager, null)

        val tvBackendStatus = dialogView.findViewById<TextView>(R.id.tvBackendStatus)
        val switchAutoKill = dialogView.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.switchAutoKill)
        val progressLoading = dialogView.findViewById<ProgressBar>(R.id.progressLoading)
        val appsContainer = dialogView.findViewById<LinearLayout>(R.id.appsContainer)
        val tvEmptyState = dialogView.findViewById<TextView>(R.id.tvEmptyState)

        val currentAutoKill = pendingAutoKillOemApps ?: settings.autoKillOemApps
        switchAutoKill.isChecked = currentAutoKill
        switchAutoKill.setOnCheckedChangeListener { _, isChecked ->
            pendingAutoKillOemApps = isChecked
            settings.autoKillOemApps = isChecked
            checkChanges()
            updateSettingsList()
        }

        val alertDialog = MaterialAlertDialogBuilder(context, R.style.DarkAlertDialog)
            .setTitle(R.string.oem_app_management)
            .setView(dialogView)
            .setPositiveButton(R.string.close) { dialog, _ -> dialog.dismiss() }
            .create()

        var updateUI: ((List<OemAppManager.OemAppStatus>, OemAppManager.ExecutionBackend) -> Unit)? = null

        val loadStatus: () -> Unit = {
            progressLoading.visibility = View.VISIBLE
            viewLifecycleOwner.lifecycleScope.launch {
                val backend = OemAppManager.checkAvailableBackend()
                val statuses = OemAppManager.detectApps(context, checkDaemons = true)
                progressLoading.visibility = View.GONE
                updateUI?.invoke(statuses, backend)
            }
        }

        updateUI = { statuses, backend ->
            when (backend) {
                OemAppManager.ExecutionBackend.ROOT -> {
                    tvBackendStatus.setText(R.string.oem_app_backend_root)
                    tvBackendStatus.setTextColor(ContextCompat.getColor(context, R.color.brand_primary))
                }
                OemAppManager.ExecutionBackend.ADB -> {
                    tvBackendStatus.setText(R.string.oem_app_backend_adb)
                    tvBackendStatus.setTextColor(ContextCompat.getColor(context, R.color.brand_primary))
                }
                OemAppManager.ExecutionBackend.NONE -> {
                    tvBackendStatus.setText(R.string.oem_app_backend_none)
                    tvBackendStatus.setTextColor(ContextCompat.getColor(context, R.color.material_orange_700))
                }
            }

            appsContainer.removeAllViews()
            var anyFound = false

            for (status in statuses) {
                val itemView = LayoutInflater.from(context).inflate(R.layout.item_oem_app, appsContainer, false)
                val tvAppName = itemView.findViewById<TextView>(R.id.tvAppName)
                val tvPackageName = itemView.findViewById<TextView>(R.id.tvPackageName)
                val tvStatusBadge = itemView.findViewById<TextView>(R.id.tvStatusBadge)
                val btnShowCommands = itemView.findViewById<MaterialButton>(R.id.btnShowCommands)
                val btnRestore = itemView.findViewById<MaterialButton>(R.id.btnRestore)
                val btnDisable = itemView.findViewById<MaterialButton>(R.id.btnDisable)

                tvAppName.text = status.target.displayName
                tvPackageName.text = status.installedPackage ?: status.target.packageCandidates.first()

                val installedStr = if (status.isInstalled) getString(R.string.oem_app_state_installed) else getString(R.string.oem_app_state_not_installed)
                val enabledStr = if (status.isEnabled) getString(R.string.oem_app_state_enabled) else getString(R.string.oem_app_state_disabled)
                val runningStr = if (status.isRunning) getString(R.string.oem_app_state_running) else getString(R.string.oem_app_state_stopped)

                tvStatusBadge.text = getString(R.string.oem_app_status_format, installedStr, enabledStr, runningStr)

                if (status.isInstalled) {
                    anyFound = true
                }

                btnDisable.isEnabled = backend != OemAppManager.ExecutionBackend.NONE && status.isInstalled
                btnRestore.isEnabled = backend != OemAppManager.ExecutionBackend.NONE && status.isInstalled

                btnShowCommands.setOnClickListener {
                    val disableCmds = OemAppManager.getDisableCommands(status).joinToString("\n")
                    val restoreCmds = OemAppManager.getRestoreCommands(status).joinToString("\n")
                    val fullMsg = "--- " + getString(R.string.oem_app_btn_disable) + " ---\n" + disableCmds + "\n\n--- " + getString(R.string.oem_app_btn_restore) + " ---\n" + restoreCmds

                    MaterialAlertDialogBuilder(context, R.style.DarkAlertDialog)
                        .setTitle(R.string.oem_app_commands_title)
                        .setMessage(fullMsg)
                        .setPositiveButton(android.R.string.ok) { d, _ -> d.dismiss() }
                        .setNeutralButton(R.string.copy_to_clipboard) { _, _ ->
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("ADB Commands", fullMsg))
                            ToastUtils.showToast(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT, force = true)
                        }
                        .show()
                }

                btnDisable.setOnClickListener {
                    progressLoading.visibility = View.VISIBLE
                    viewLifecycleOwner.lifecycleScope.launch {
                        val (success, out) = OemAppManager.disableTarget(context, status)
                        progressLoading.visibility = View.GONE
                        if (success) {
                            ToastUtils.showToast(context, R.string.oem_app_action_success, Toast.LENGTH_SHORT, force = true)
                        } else {
                            ToastUtils.showToast(context, getString(R.string.oem_app_action_failed, out), Toast.LENGTH_LONG, force = true)
                        }
                        loadStatus()
                    }
                }

                btnRestore.setOnClickListener {
                    progressLoading.visibility = View.VISIBLE
                    viewLifecycleOwner.lifecycleScope.launch {
                        val (success, out) = OemAppManager.restoreTarget(context, status)
                        progressLoading.visibility = View.GONE
                        if (success) {
                            ToastUtils.showToast(context, R.string.oem_app_action_success, Toast.LENGTH_SHORT, force = true)
                        } else {
                            ToastUtils.showToast(context, getString(R.string.oem_app_action_failed, out), Toast.LENGTH_LONG, force = true)
                        }
                        loadStatus()
                    }
                }

                appsContainer.addView(itemView)
            }

            tvEmptyState.visibility = if (anyFound) View.GONE else View.VISIBLE
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val initialStatuses = OemAppManager.detectApps(context, checkDaemons = false)
            updateUI?.invoke(initialStatuses, OemAppManager.ExecutionBackend.NONE)
            loadStatus()
        }

        alertDialog.show()
    }

    private fun handleCheckForUpdates() {
        val ctx = context ?: return
        ToastUtils.showToast(ctx, R.string.checking_for_updates, Toast.LENGTH_SHORT, force = true)

        viewLifecycleOwner.lifecycleScope.launch {
            val result = UpdateChecker.check(ctx)
            if (!isAdded) return@launch

            result.fold(
                onSuccess = { info ->
                    if (info.isUpdateAvailable) {
                        val message = if (info.isPlayStore) {
                            getString(R.string.update_available_playstore_message, info.latestVersionName)
                        } else {
                            getString(R.string.update_available_github_message, info.latestVersionName)
                        }

                        val builder = MaterialAlertDialogBuilder(ctx, R.style.DarkAlertDialog)
                            .setTitle(R.string.update_available_title)
                            .setMessage(message)
                            .setNegativeButton(R.string.cancel, null)

                        if (info.isPlayStore) {
                            builder.setPositiveButton(R.string.open_play_store) { _, _ ->
                                UpdateChecker.openPlayStore(ctx)
                            }
                        } else {
                            val (primary, secondary) = UpdateLinkPolicy.choices(info.apkUrl)
                            val open = { choice: UpdateLinkPolicy.Choice ->
                                val apk = choice == UpdateLinkPolicy.Choice.APK
                                val link = if (apk) info.apkUrl ?: info.releaseUrl else info.releaseUrl
                                AppLog.i("SettingsFragment: opening update link (${if (apk) "apk" else "release page"}) $link")
                                UpdateChecker.openGitHubReleases(ctx, link)
                            }
                            val label = { choice: UpdateLinkPolicy.Choice ->
                                if (choice == UpdateLinkPolicy.Choice.APK) R.string.download_apk else R.string.open_github_releases
                            }
                            builder.setPositiveButton(label(primary)) { _, _ -> open(primary) }
                            if (secondary != null) {
                                builder.setNeutralButton(label(secondary)) { _, _ -> open(secondary) }
                            }
                        }
                        builder.show()
                    } else {
                        MaterialAlertDialogBuilder(ctx, R.style.DarkAlertDialog)
                            .setTitle(R.string.update_not_available_title)
                            .setMessage(getString(R.string.update_not_available_message, info.currentVersionName))
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                },
                onFailure = {
                    MaterialAlertDialogBuilder(ctx, R.style.DarkAlertDialog)
                        .setTitle(R.string.check_for_updates)
                        .setMessage(R.string.update_check_failed)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            )
        }
    }
}

/** One picker for every API level: `OpenDocument` needs API 19 and `minSdk` is 16. It returns one or more files. */
internal class OpenAnyFiles(
    private val forceGetContent: Boolean = false,
) : androidx.activity.result.contract.ActivityResultContract<String, List<Uri>>() {
    override fun createIntent(context: Context, input: String): Intent {
        val action = if (!forceGetContent && Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            Intent.ACTION_OPEN_DOCUMENT
        } else {
            Intent.ACTION_GET_CONTENT
        }
        return Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(input).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != android.app.Activity.RESULT_OK || intent == null) return emptyList()
        val clip = intent.clipData
        if (clip != null && clip.itemCount > 0) return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        return listOfNotNull(intent.data)
    }
}
