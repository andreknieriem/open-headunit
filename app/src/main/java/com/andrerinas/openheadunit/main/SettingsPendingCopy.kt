package com.andrerinas.openheadunit.main

import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLink
import com.andrerinas.openheadunit.aap.protocol.messages.BluetoothAnnouncePolicy
import com.andrerinas.openheadunit.connection.wifi.HeadunitServerNetwork
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.direct.StoredP2pIdentity
import com.andrerinas.openheadunit.connection.wifi.modes.helper.HelperStrategy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.decoder.audio.PlaybackFocusPolicy
import com.andrerinas.openheadunit.input.MediaKeyRoutingPolicy
import com.andrerinas.openheadunit.location.SpeedVolumePolicy
import com.andrerinas.openheadunit.utils.Settings

/**
 * The settings screen's only copy of the settings before Save. Load and compare live together
 * so the two lists cannot drift apart.
 */
class SettingsPendingCopy {
    var useGps: Boolean? = null
    var showNavigationNotifications: Boolean? = null
    var navigationUpdateSharePackages: Set<String>? = null
    var syncMediaSessionAaMetadata: Boolean? = null
    var autoResumePlaybackOnReconnect: Boolean? = null
    var resolution: Int? = null
    var dpi: Int? = null
    var pixelAspectRatioE4: Int? = null
    var staticBSSID: String? = null
    var staticP2pBSSID: String? = null
    var fullscreenMode: Settings.FullscreenMode? = null
    var viewMode: Settings.ViewMode? = null
    var forceSoftware: Boolean? = null
    var softwareVideoDecoder: Settings.SoftwareVideoDecoder? = null
    var videoCodec: String? = null
    var galCompatibilityMode: Boolean? = null
    var fpsLimit: Int? = null
    var bluetoothAddress: String? = null
    var bluetoothAnnounceSkip: Boolean? = null
    var enableAudioSink: Boolean? = null
    var mapsAudioOnly: Boolean? = null
    var staticAudioFocus: Boolean? = null
    var playbackFocusMode: PlaybackFocusPolicy.Mode? = null
    var useAacAudio: Boolean? = null
    var useAAudioOutput: Boolean? = null
    var attachHwDspEqualizer: Boolean? = null
    var micInputSource: Int? = null
    var enableRotary: Boolean? = null
    var mediaKeyRouting: MediaKeyRoutingPolicy.Mode? = null
    var volumeKeysToPhone: Boolean? = null
    var speedVolumeMode: SpeedVolumePolicy.Mode? = null
    var audioLatencyMultiplier: Int? = null
    var audioMatchingMode: com.andrerinas.openheadunit.decoder.audio.AudioTimeCorrectionMode? = null
    var useLibusb: Boolean? = null
    var listenForUsbDevices: Boolean? = null
    var autoRequestUsbPermission: Boolean? = null
    var usbWirelessDongle: Boolean? = null
    var audioQueueCapacity: Int? = null
    var showToastMessages: Boolean? = null
    var screenOrientation: Settings.ScreenOrientation? = null
    var appLanguage: String? = null
    var autoRestartWifi: Boolean? = null
    var narrowBandProfileCap: Boolean? = null
    var debugVideoLowLatency: Boolean? = null
    var allowExternalConfiguration: Boolean? = null
    var keepDummyVpnDuringSession: Boolean? = null
    var carPlayBoxEnabled: Boolean? = null
    var carPlayNativeEnabled: Boolean? = null
    var carPlayWirelessLink: CarPlayWirelessLink? = null
    var carPlayNetworkSsid: String? = null
    var carPlayNetworkPassword: String? = null
    var wifiConnectionMode: WifiLauncherMode? = null
    var helperConnectionStrategy: HelperStrategy? = null
    var autoEnableHotspot: Boolean? = null
    var useSystemHotspot: Boolean? = null
    var hotspotWifiOff: Boolean? = null
    var headunitServerNetwork: HeadunitServerNetwork? = null
    var headunitServerAutoWifiScan: Boolean? = null
    var waitForWifi: Boolean? = null
    var waitForWifiTimeout: Int? = null
    var bluetoothManagerServiceName: String? = null
    var nativeAaIgnoreExternalBt: Boolean? = null
    var nativeAaEnableBluetooth: Boolean? = null
    var externalBtZbtTransport: Boolean? = null
    var externalBtBlinkTransport: Boolean? = null
    var externalBtZjSocketTransport: Boolean? = null
    var externalBtSudingTransport: Boolean? = null
    var nativeApTransport: NativeStrategy? = null
    var nativeDriverSelectionMode: NativeDriverSelectionPolicy.Mode? = null
    var nativeDriverSelectionTimeout: Int? = null
    var nativePhonesList: List<String>? = null
    var nativeOnlyListedPhones: Boolean? = null
    var wifiDirectBand: Int? = null
    var wifiDirectStableIdentity: Boolean? = null
    var wifiDirectGroupIdentity: StoredP2pIdentity? = null
    var wifiDirectIdentityUserSet: Boolean? = null
    var stationStandDownMode: Int? = null
    var hotspotBand: Int? = null
    var fiveGhzChannel: Int? = null
    var hotspotSsid: String? = null
    var hotspotPassword: String? = null
    var hotspotInterface: String? = null
    var enableCarLauncher: Boolean? = null
    var enableFloatingButton: Boolean? = null
    var floatingButtonConnectionStatusMode: Boolean? = null
    var floatingButtonDisconnectedOpacityPercent: Int? = null
    var floatingButtonSizeDp: Int? = null
    var floatingButtonOpacityPercent: Int? = null
    var floatingButtonXPercent: Int? = null
    var floatingButtonYPercent: Int? = null
    var aaExitAction: Settings.ExitAction? = null
    var exitStopsEverything: Boolean? = null
    var videoFitMode: Settings.VideoFitMode? = null
    var hudMirroring: Boolean? = null
    var killOnDisconnect: Boolean? = null
    var autoKillOemApps: Boolean? = null
    var raiseProjectionDuringCall: Boolean? = null
    var keepCallsOnPhone: Boolean? = null
    var showOverLockScreen: Boolean? = null
    var nightOverlayWhileLocked: Boolean? = null
    var lockedGestures: Boolean? = null
    var relockIdleSeconds: Int? = null
    var insetLeft: Int? = null
    var insetTop: Int? = null
    var insetRight: Int? = null
    var insetBottom: Int? = null
    var mediaVolumeOffset: Int? = null
    var guidanceVolumeOffset: Int? = null
    var systemVolumeOffset: Int? = null
    var hideBatteryLevel: Boolean? = null
    var hidePhoneSignal: Boolean? = null
    var hideClock: Boolean? = null
    var hideExitButton: Boolean? = null

    fun loadFrom(settings: Settings) {
        useGps = settings.useGpsForNavigation
        showNavigationNotifications = settings.showNavigationNotifications
        navigationUpdateSharePackages = settings.navigationUpdateSharePackages
        syncMediaSessionAaMetadata = settings.syncMediaSessionWithAaMetadata
        autoResumePlaybackOnReconnect = settings.autoResumePlaybackOnReconnect
        resolution = settings.resolutionId
        dpi = settings.dpiPixelDensity
        pixelAspectRatioE4 = settings.pixelAspectRatioE4
        staticBSSID = settings.staticBSSID
        staticP2pBSSID = settings.staticP2pBSSID
        fullscreenMode = settings.fullscreenMode
        viewMode = settings.viewMode
        forceSoftware = settings.forceSoftwareDecoding
        softwareVideoDecoder = settings.softwareVideoDecoder
        videoCodec = settings.videoCodec
        galCompatibilityMode = settings.galCompatibilityMode
        fpsLimit = settings.fpsLimit
        bluetoothAddress = settings.bluetoothAddress
        bluetoothAnnounceSkip = BluetoothAnnouncePolicy.isSkip(settings.bluetoothAnnounceMode)
        enableAudioSink = settings.enableAudioSink
        mapsAudioOnly = settings.mapsAudioOnly
        staticAudioFocus = settings.staticAudioFocus
        playbackFocusMode = settings.playbackFocusMode
        useAacAudio = settings.useAacAudio
        useAAudioOutput = settings.useAAudioOutput
        attachHwDspEqualizer = settings.attachHwDspEqualizer
        micInputSource = settings.micInputSource
        enableRotary = settings.enableRotary
        mediaKeyRouting = settings.mediaKeyRouting
        volumeKeysToPhone = settings.volumeKeysToPhone
        speedVolumeMode = settings.speedVolumeMode
        audioLatencyMultiplier = settings.audioLatencyMultiplier
        audioMatchingMode = settings.audioMatchingMode
        useLibusb = settings.useLibusb
        listenForUsbDevices = settings.listenForUsbDevices
        autoRequestUsbPermission = settings.autoRequestUsbPermission
        usbWirelessDongle = settings.usbWirelessDongle
        audioQueueCapacity = settings.audioQueueCapacity
        showToastMessages = settings.showToastMessages
        screenOrientation = settings.screenOrientation
        appLanguage = settings.appLanguage
        autoRestartWifi = settings.autoRestartWifiWhenP2pStuck
        narrowBandProfileCap = settings.narrowBandProfileCap
        debugVideoLowLatency = settings.debugVideoLowLatency
        allowExternalConfiguration = settings.allowExternalConfiguration
        keepDummyVpnDuringSession = settings.keepDummyVpnDuringSession
        carPlayBoxEnabled = settings.carPlayBoxEnabled
        carPlayNativeEnabled = settings.carPlayNativeEnabled
        carPlayWirelessLink = settings.carPlayWirelessLink
        carPlayNetworkSsid = settings.carPlayNetworkSsid
        carPlayNetworkPassword = settings.carPlayNetworkPassword
        wifiConnectionMode = settings.wifiConnectionMode
        helperConnectionStrategy = settings.helperConnectionStrategy
        autoEnableHotspot = settings.autoEnableHotspot
        useSystemHotspot = settings.useSystemHotspot
        hotspotWifiOff = settings.hotspotWifiOff
        headunitServerNetwork = settings.headunitServerNetwork
        headunitServerAutoWifiScan = settings.headunitServerAutoWifiScan
        waitForWifi = settings.waitForWifiBeforeWifiDirect
        waitForWifiTimeout = settings.waitForWifiTimeout
        bluetoothManagerServiceName = settings.bluetoothManagerServiceName
        nativeAaIgnoreExternalBt = settings.nativeAaIgnoreExternalBt
        nativeAaEnableBluetooth = settings.nativeAaEnableBluetooth
        externalBtZbtTransport = settings.externalBtZbtTransport
        externalBtBlinkTransport = settings.externalBtBlinkTransport
        externalBtZjSocketTransport = settings.externalBtZjSocketTransport
        externalBtSudingTransport = settings.externalBtSudingTransport
        nativeApTransport = settings.nativeApStrategy
        nativeDriverSelectionMode = settings.nativeDriverSelectionMode
        nativeDriverSelectionTimeout = settings.nativeDriverSelectionTimeoutSec
        nativePhonesList = settings.nativePhonesList
        nativeOnlyListedPhones = settings.nativeOnlyListedPhones
        wifiDirectBand = settings.wifiDirectBand
        wifiDirectStableIdentity = settings.wifiDirectStableIdentity
        wifiDirectGroupIdentity = settings.wifiDirectGroupIdentity
        wifiDirectIdentityUserSet = settings.wifiDirectIdentityUserSet
        stationStandDownMode = settings.stationStandDownMode
        hotspotBand = settings.hotspotBand
        fiveGhzChannel = settings.fiveGhzChannel
        hotspotSsid = settings.hotspotSsid
        hotspotPassword = settings.hotspotPassword
        hotspotInterface = settings.hotspotInterface
        enableCarLauncher = settings.enableCarLauncher
        enableFloatingButton = settings.enableFloatingButton
        floatingButtonConnectionStatusMode = settings.floatingButtonConnectionStatusMode
        floatingButtonDisconnectedOpacityPercent = settings.floatingButtonDisconnectedOpacityPercent
        floatingButtonSizeDp = settings.floatingButtonSizeDp
        floatingButtonOpacityPercent = settings.floatingButtonOpacityPercent
        floatingButtonXPercent = settings.floatingButtonXPercent
        floatingButtonYPercent = settings.floatingButtonYPercent
        aaExitAction = settings.rawAaExitAction
        exitStopsEverything = settings.exitStopsEverything
        videoFitMode = settings.videoFitMode
        hudMirroring = settings.hudMirroring
        killOnDisconnect = settings.rawKillOnDisconnect
        autoKillOemApps = settings.autoKillOemApps
        raiseProjectionDuringCall = settings.raiseProjectionDuringCall
        keepCallsOnPhone = settings.keepCallsOnPhone
        showOverLockScreen = settings.showOverLockScreen
        nightOverlayWhileLocked = settings.nightOverlayWhileLocked
        lockedGestures = settings.lockedGestures
        relockIdleSeconds = settings.relockIdleSeconds
        insetLeft = settings.insetLeft
        insetTop = settings.insetTop
        insetRight = settings.insetRight
        insetBottom = settings.insetBottom
        mediaVolumeOffset = settings.mediaVolumeOffset
        guidanceVolumeOffset = settings.guidanceVolumeOffset
        systemVolumeOffset = settings.systemVolumeOffset
        hideBatteryLevel = settings.hideBatteryLevel
        hidePhoneSignal = settings.hidePhoneSignal
        hideClock = settings.hideClock
        hideExitButton = settings.hideExitButton
    }

    /**
     * Writes the native CarPlay switch and the wireless link only when the user changed them, so a default stays live
     * (ADR 0001). True when the link changed, so the caller restarts the wireless listener.
     */
    /** True when the row changed, so the caller settles Wi-Fi. */
    fun saveHotspotWifiOffTo(settings: Settings): Boolean {
        val on = hotspotWifiOff ?: return false
        if (on == settings.hotspotWifiOff) return false
        settings.hotspotWifiOff = on
        return true
    }

    fun saveCarPlayNativeTo(settings: Settings): Boolean {
        carPlayNativeEnabled?.let { if (it != settings.carPlayNativeEnabled) settings.carPlayNativeEnabled = it }
        var linkChanged = false
        carPlayWirelessLink?.let { if (it != settings.carPlayWirelessLink) { settings.carPlayWirelessLink = it; linkChanged = true } }
        carPlayNetworkSsid?.let { if (it != settings.carPlayNetworkSsid) { settings.carPlayNetworkSsid = it; linkChanged = true } }
        carPlayNetworkPassword?.let { if (it != settings.carPlayNetworkPassword) { settings.carPlayNetworkPassword = it; linkChanged = true } }
        return linkChanged
    }

    fun differsFrom(settings: Settings): Boolean =
        useGps != settings.useGpsForNavigation ||
        showNavigationNotifications != settings.showNavigationNotifications ||
        navigationUpdateSharePackages != settings.navigationUpdateSharePackages ||
        syncMediaSessionAaMetadata != settings.syncMediaSessionWithAaMetadata ||
        autoResumePlaybackOnReconnect != settings.autoResumePlaybackOnReconnect ||
        resolution != settings.resolutionId ||
        dpi != settings.dpiPixelDensity ||
        pixelAspectRatioE4 != settings.pixelAspectRatioE4 ||
        staticBSSID != settings.staticBSSID ||
        staticP2pBSSID != settings.staticP2pBSSID ||
        fullscreenMode != settings.fullscreenMode ||
        viewMode != settings.viewMode ||
        forceSoftware != settings.forceSoftwareDecoding ||
        softwareVideoDecoder != settings.softwareVideoDecoder ||
        videoCodec != settings.videoCodec ||
        galCompatibilityMode != settings.galCompatibilityMode ||
        fpsLimit != settings.fpsLimit ||
        bluetoothAddress != settings.bluetoothAddress ||
        bluetoothAnnounceSkip != BluetoothAnnouncePolicy.isSkip(settings.bluetoothAnnounceMode) ||
        enableAudioSink != settings.enableAudioSink ||
        mapsAudioOnly != settings.mapsAudioOnly ||
        staticAudioFocus != settings.staticAudioFocus ||
        playbackFocusMode != settings.playbackFocusMode ||
        useAacAudio != settings.useAacAudio ||
        useAAudioOutput != settings.useAAudioOutput ||
        attachHwDspEqualizer != settings.attachHwDspEqualizer ||
        micInputSource != settings.micInputSource ||
        enableRotary != settings.enableRotary ||
        mediaKeyRouting != settings.mediaKeyRouting ||
        volumeKeysToPhone != settings.volumeKeysToPhone ||
        speedVolumeMode != settings.speedVolumeMode ||
        audioLatencyMultiplier != settings.audioLatencyMultiplier ||
        audioMatchingMode != settings.audioMatchingMode ||
        useLibusb != settings.useLibusb ||
        listenForUsbDevices != settings.listenForUsbDevices ||
        autoRequestUsbPermission != settings.autoRequestUsbPermission ||
        usbWirelessDongle != settings.usbWirelessDongle ||
        audioQueueCapacity != settings.audioQueueCapacity ||
        showToastMessages != settings.showToastMessages ||
        screenOrientation != settings.screenOrientation ||
        appLanguage != settings.appLanguage ||
        autoRestartWifi != settings.autoRestartWifiWhenP2pStuck ||
        narrowBandProfileCap != settings.narrowBandProfileCap ||
        debugVideoLowLatency != settings.debugVideoLowLatency ||
        allowExternalConfiguration != settings.allowExternalConfiguration ||
        keepDummyVpnDuringSession != settings.keepDummyVpnDuringSession ||
        carPlayBoxEnabled != settings.carPlayBoxEnabled ||
        carPlayNativeEnabled != settings.carPlayNativeEnabled ||
        carPlayWirelessLink != settings.carPlayWirelessLink ||
        carPlayNetworkSsid != settings.carPlayNetworkSsid ||
        carPlayNetworkPassword != settings.carPlayNetworkPassword ||
        wifiConnectionMode != settings.wifiConnectionMode ||
        helperConnectionStrategy != settings.helperConnectionStrategy ||
        autoEnableHotspot != settings.autoEnableHotspot ||
        useSystemHotspot != settings.useSystemHotspot ||
        hotspotWifiOff != settings.hotspotWifiOff ||
        headunitServerNetwork != settings.headunitServerNetwork ||
        headunitServerAutoWifiScan != settings.headunitServerAutoWifiScan ||
        waitForWifi != settings.waitForWifiBeforeWifiDirect ||
        waitForWifiTimeout != settings.waitForWifiTimeout ||
        bluetoothManagerServiceName != settings.bluetoothManagerServiceName ||
        nativeAaIgnoreExternalBt != settings.nativeAaIgnoreExternalBt ||
        nativeAaEnableBluetooth != settings.nativeAaEnableBluetooth ||
        externalBtZbtTransport != settings.externalBtZbtTransport ||
        externalBtBlinkTransport != settings.externalBtBlinkTransport ||
        externalBtZjSocketTransport != settings.externalBtZjSocketTransport ||
        externalBtSudingTransport != settings.externalBtSudingTransport ||
        nativeApTransport != settings.nativeApStrategy ||
        nativeDriverSelectionMode != settings.nativeDriverSelectionMode ||
        nativeDriverSelectionTimeout != settings.nativeDriverSelectionTimeoutSec ||
        nativePhonesList != settings.nativePhonesList ||
        nativeOnlyListedPhones != settings.nativeOnlyListedPhones ||
        wifiDirectBand != settings.wifiDirectBand ||
        wifiDirectStableIdentity != settings.wifiDirectStableIdentity ||
        wifiDirectGroupIdentity != settings.wifiDirectGroupIdentity ||
        wifiDirectIdentityUserSet != settings.wifiDirectIdentityUserSet ||
        stationStandDownMode != settings.stationStandDownMode ||
        hotspotBand != settings.hotspotBand ||
        fiveGhzChannel != settings.fiveGhzChannel ||
        hotspotSsid != settings.hotspotSsid ||
        hotspotPassword != settings.hotspotPassword ||
        hotspotInterface != settings.hotspotInterface ||
        enableCarLauncher != settings.enableCarLauncher ||
        enableFloatingButton != settings.enableFloatingButton ||
        floatingButtonConnectionStatusMode != settings.floatingButtonConnectionStatusMode ||
        floatingButtonDisconnectedOpacityPercent != settings.floatingButtonDisconnectedOpacityPercent ||
        floatingButtonSizeDp != settings.floatingButtonSizeDp ||
        floatingButtonOpacityPercent != settings.floatingButtonOpacityPercent ||
        floatingButtonXPercent != settings.floatingButtonXPercent ||
        floatingButtonYPercent != settings.floatingButtonYPercent ||
        aaExitAction != settings.rawAaExitAction ||
        exitStopsEverything != settings.exitStopsEverything ||
        videoFitMode != settings.videoFitMode ||
        hudMirroring != settings.hudMirroring ||
        killOnDisconnect != settings.rawKillOnDisconnect ||
        autoKillOemApps != settings.autoKillOemApps ||
        raiseProjectionDuringCall != settings.raiseProjectionDuringCall ||
        keepCallsOnPhone != settings.keepCallsOnPhone ||
        showOverLockScreen != settings.showOverLockScreen ||
        nightOverlayWhileLocked != settings.nightOverlayWhileLocked ||
        lockedGestures != settings.lockedGestures ||
        relockIdleSeconds != settings.relockIdleSeconds ||
        insetLeft != settings.insetLeft ||
        insetTop != settings.insetTop ||
        insetRight != settings.insetRight ||
        insetBottom != settings.insetBottom ||
        mediaVolumeOffset != settings.mediaVolumeOffset ||
        guidanceVolumeOffset != settings.guidanceVolumeOffset ||
        systemVolumeOffset != settings.systemVolumeOffset ||
        hideBatteryLevel != settings.hideBatteryLevel ||
        hidePhoneSignal != settings.hidePhoneSignal ||
        hideClock != settings.hideClock ||
        hideExitButton != settings.hideExitButton
}
