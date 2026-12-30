package com.andrerinas.openheadunit.connection.carplaynative

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.BuildConfig
import com.andrerinas.openheadunit.connection.carplaybox.AudioDecoderBoxSink
import com.andrerinas.openheadunit.connection.carplaybox.VideoDecoderBoxSink
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayStorage
import com.andrerinas.openheadunit.connection.carplaynative.lockdown.LockdownClient
import com.andrerinas.openheadunit.connection.carplaynative.lockdown.PairRecordStore
import com.andrerinas.openheadunit.connection.carplaynative.usb.AndroidIphoneUsb
import com.andrerinas.openheadunit.connection.carplaynative.usb.AndroidNcm
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneConfiguration
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneModeAnswer
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneUsbException
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneUsbPipe
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneUsbPolicy
import com.andrerinas.openheadunit.connection.carplaynative.usb.LegacyIphoneLink
import com.andrerinas.openheadunit.connection.carplaynative.usb.LibusbIphoneHandle
import com.andrerinas.openheadunit.connection.carplaynative.usb.UsbRawDescriptors
import com.andrerinas.openheadunit.connection.carplaynative.usb.MuxConnector
import java.io.File

/**
 * The Android side of the session: the `UsbDevice` calls, the lockdown client and the tunnel address. It holds no
 * rule, so the JVM tests cover the session through fakes of [IphoneUsbPort] and [CarkitOpener].
 */
class AndroidIphoneDevice(val usb: UsbDevice) : IphoneDevice {
    override val id: String get() = usb.deviceName
    override val vendorId: Int get() = usb.vendorId
    override val productId: Int get() = usb.productId
    override val productName: String? get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) usb.productName else null
    override val label: String get() = productName ?: "iPhone"
}

/** [ask] is the launcher's own permission request, so one rule dedups every ask. */
@RequiresApi(Build.VERSION_CODES.LOLLIPOP)
class AndroidIphoneUsbPort(
    private val manager: UsbManager,
    private val ask: (UsbDevice) -> Unit,
) : IphoneUsbPort {

    private fun raw(device: IphoneDevice) = (device as AndroidIphoneDevice).usb

    override fun hasPermission(device: IphoneDevice) = manager.hasPermission(raw(device))

    override fun isPresent(device: IphoneDevice) = manager.deviceList?.values?.any { it.deviceName == raw(device).deviceName } == true

    override fun configurationCount(device: IphoneDevice) = raw(device).configurationCount

    override fun askPermission(device: IphoneDevice) = ask(raw(device))

    override fun requestMode(device: IphoneDevice): IphoneModeAnswer = AndroidIphoneUsb.requestMode(manager, raw(device))

    /** `getSerialNumber` throws on API 29 and later without permission, so this runs only after the grant. */
    override fun serial(device: IphoneDevice): String? = try { raw(device).serialNumber } catch (_: SecurityException) { null }

    override fun open(device: IphoneDevice): OpenedIphone {
        val opened = AndroidIphoneUsb.open(manager, raw(device))
        return object : OpenedIphone {
            override val pipe: IphoneUsbPipe get() = opened.pipe
            override val configurationId: Int get() = opened.configuration.id
            override val usbmuxEndpoints: Pair<Int, Int>
                get() = IphoneConfiguration.usbmuxInterface(opened.configuration)?.let { IphoneConfiguration.usbmuxEndpoints(it) }
                    ?.let { it.first.address to it.second.address } ?: (0 to 0)
            override val ncmControlInterface: Int get() = 0

            override fun openNcm(): NcmOpened = AndroidNcm.open(opened) { SystemClock.elapsedRealtime() }.let { NcmOpened(it.link, it.hostMac) }

            override fun close() = opened.close()
        }
    }
}

/**
 * The port below API 21, where Android shows one configuration and cannot set another: the raw descriptors and
 * libusb on the connection fd do it ([LegacyIphoneLink]). Each read of the descriptors opens a short connection.
 */
class LegacyIphoneUsbPort(
    private val manager: UsbManager,
    private val ask: (UsbDevice) -> Unit,
) : IphoneUsbPort {

    private fun raw(device: IphoneDevice) = (device as AndroidIphoneDevice).usb

    override fun hasPermission(device: IphoneDevice) = manager.hasPermission(raw(device))

    override fun isPresent(device: IphoneDevice) = manager.deviceList?.values?.any { it.deviceName == raw(device).deviceName } == true

    /** 0 without the permission: the attach rules ask for it before they look at the count. */
    override fun configurationCount(device: IphoneDevice): Int =
        if (!hasPermission(device)) 0 else withConnection(device) { it.rawDescriptors?.let(UsbRawDescriptors::configurationCount) } ?: 0

    override fun askPermission(device: IphoneDevice) = ask(raw(device))

    override fun requestMode(device: IphoneDevice): IphoneModeAnswer = AndroidIphoneUsb.requestMode(manager, raw(device))

    override fun serial(device: IphoneDevice): String? = withConnection(device) { it.serial }

    override fun open(device: IphoneDevice): OpenedIphone {
        val connection = manager.openDevice(raw(device)) ?: throw IphoneUsbException.DeviceUnavailable("the iPhone could not be opened")
        val descriptors = connection.rawDescriptors
        val handle = descriptors?.let { LibusbIphoneHandle.open(connection.fileDescriptor) }
        if (descriptors == null || handle == null) {
            connection.close()
            throw IphoneUsbException.DeviceUnavailable(if (descriptors == null) "the iPhone gave no raw descriptors" else "libusb could not open the iPhone")
        }
        val link = LegacyIphoneLink(descriptors, handle, connection::controlTransfer, connection::close)
        val opened = link.open()
        return object : OpenedIphone {
            override val pipe: IphoneUsbPipe get() = opened.pipe
            override val configurationId: Int get() = opened.configuration.id
            override val usbmuxEndpoints: Pair<Int, Int> get() = opened.usbmuxEndpoints
            override val ncmControlInterface: Int get() = 0

            override fun openNcm(): NcmOpened = link.openNcm(opened.configuration) { SystemClock.elapsedRealtime() }

            override fun close() = opened.pipe.close()
        }
    }

    private fun <T> withConnection(device: IphoneDevice, read: (UsbDeviceConnection) -> T?): T? {
        val connection = runCatching { manager.openDevice(raw(device)) }.getOrNull() ?: return null
        return try { read(connection) } finally { connection.close() }
    }
}

/** Runs the lockdown client and tells a saved record from a new one by the host id it ends with. */
class LockdownCarkitOpener(private val pairDirectory: File) : CarkitOpener {
    override fun open(connector: MuxConnector, serial: String, label: String, isCancelled: () -> Boolean): Carkit {
        val store = PairRecordStore(pairDirectory)
        val before = store.load(serial)?.hostId
        val stream = LockdownClient(connector, store, { SystemClock.elapsedRealtime() }, Thread::sleep).open(serial, label, isCancelled)
        return Carkit(stream, before != null && store.load(serial)?.hostId == before)
    }
}

/** Builds the production pieces of native CarPlay from a context. */
object CarPlayNativeWiring {
    internal val base64: (String) -> ByteArray = { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }

    /**
     * Resolves the active signer: user-imported PKCS#7 identity under `no_backup/carplay/` first,
     * else the local / offline-MFi P-256 fallback under `no_backup/offline-mfi/` (loaded or generated).
     */
    fun resolveSigner(context: Context, base64: (String) -> ByteArray = this.base64): CarPlaySigner? =
        CarPlayIdentityFile.signer(context, base64) ?: CarPlayLocalIdentity.loadOrCreate(context, base64)

    /**
     * The one manager of a service, or null below [IphoneUsbPolicy.API_FLOOR]. Below API 21 the iPhone opens through
     * [LegacyIphoneUsbPort]. [ask] is the launcher's permission request.
     */
    fun manager(service: Context, aaSessionLive: () -> Boolean, ask: (UsbDevice) -> Unit): CarPlayNativeManager? {
        if (Build.VERSION.SDK_INT < IphoneUsbPolicy.API_FLOOR) return null
        val context = service.applicationContext
        val app = App.provide(context)
        val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val metrics = context.resources.displayMetrics
        return CarPlayNativeManager(
            usb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) AndroidIphoneUsbPort(usbManager, ask) else LegacyIphoneUsbPort(usbManager, ask),
            // Both hold private keys, so both live outside Android backup.
            carkit = LockdownCarkitOpener(File(CarPlayIdentityFile.privateDir(context), "carplay/pair")),
            storage = AirPlayStorage(File(CarPlayIdentityFile.privateDir(context), "carplay/airplay")),
            video = VideoDecoderBoxSink(app.videoDecoder),
            audio = AudioDecoderBoxSink(app.audioDecoder, app.settings, com.andrerinas.openheadunit.connection.carplaybox.AndroidBoxAudioFocus(context)),
            gate = ArbiterBoxGate,
            // Read at each attach, so a setting or an identity changed mid-session counts at the next one.
            inputs = {
                CarPlayNativeInputs(
                    enabled = enabled(context),
                    sdk = Build.VERSION.SDK_INT,
                    // Userspace IPv6/TCP/UDP stack runs directly over USB CDC-NCM without VpnService.
                    tunAvailable = true,
                    signer = resolveSigner(context, base64),
                    aaSessionLive = aaSessionLive(),
                )
            },
            product = CarPlayNativeProduct("Open Headunit", "OpenHeadunit1,1", "Open Headunit", BuildConfig.VERSION_NAME, "1.0"),
            displaySize = { com.andrerinas.openheadunit.utils.CarPlayScreenSize.display(context, app.settings) },
            densityDpi = { metrics.densityDpi },
            options = { optionsFor(context, app.settings) },
        )
    }

    /** Builds the wireless CarPlay manager, or null below [IphoneUsbPolicy.API_FLOOR]. */
    fun wirelessManager(
        service: Context,
        aaSessionLive: () -> Boolean,
        onRaiseScreen: () -> Unit,
    ): com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessManager? {
        if (Build.VERSION.SDK_INT < IphoneUsbPolicy.API_FLOOR) return null
        val context = service.applicationContext
        val app = App.provide(context)
        val metrics = context.resources.displayMetrics
        return com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessManager(
            context = context,
            video = VideoDecoderBoxSink(app.videoDecoder),
            audio = AudioDecoderBoxSink(app.audioDecoder, app.settings, com.andrerinas.openheadunit.connection.carplaybox.AndroidBoxAudioFocus(context)),
            gate = ArbiterBoxGate,
            aaSessionLive = aaSessionLive,
            displaySize = { com.andrerinas.openheadunit.utils.CarPlayScreenSize.display(context, app.settings) },
            densityDpi = { metrics.densityDpi },
            onRaiseScreen = onRaiseScreen,
            options = { optionsFor(context, app.settings) },
            link = {
                com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessManager.LinkConfig(
                    app.settings.carPlayWirelessLink, app.settings.carPlayNetworkSsid, app.settings.carPlayNetworkPassword,
                )
            },
            nativeWifiDirectActive = {
                com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.shouldWaitForNativeWifiDirect(
                    showsAndroidAuto = app.settings.showsAndroidAuto(),
                    showsWifi = app.settings.showsWifi(),
                    wifiModeIsNative = app.settings.wifiConnectionMode == com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode.NATIVE,
                    nativeStrategyIsWifiDirect = app.settings.nativeApStrategy == com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy.WIFI_DIRECT,
                )
            },
        )
    }

    internal fun optionsFor(context: Context, settings: com.andrerinas.openheadunit.utils.Settings): CarPlayNativeOptions {
        val uiMode = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        var systemNight = uiMode == android.content.res.Configuration.UI_MODE_NIGHT_YES
        if (settings.nightMode == com.andrerinas.openheadunit.utils.Settings.NightMode.SYSTEM_SIGNAL) {
            // The unit's own theme key, not the Android night mode, which it never changes.
            val profile = settings.themeSignalProfile
            profile?.resolve(profile.read(context.contentResolver))?.let { systemNight = it }
        }
        val icons = if (settings.hideExitButton) emptyList() else CarPlayOemIcons.load(context)
        return CarPlayNativeOptions.fromSettings(
            settings, systemNight, com.andrerinas.openheadunit.utils.CarPlayScreenSize.preset(context, settings), icons
        )
    }

    /** The Android Auto test the service gives the manager, for the callers that have no service at hand. */
    fun aaSessionLive(context: Context): () -> Boolean {
        val comm = com.andrerinas.openheadunit.App.provide(context).commManager
        return { comm.isConnected || comm.connectionState.value is com.andrerinas.openheadunit.connection.CommManager.ConnectionState.Connecting }
    }

    /** The setting as every reader takes it: off while this unit cannot run native CarPlay. Cheap enough for the main thread. */
    fun enabled(context: Context): Boolean {
        val settings = com.andrerinas.openheadunit.App.provide(context).settings
        if (!settings.showsCarPlay() || !settings.carPlayNativeEnabled) return false
        val sdk = android.os.Build.VERSION.SDK_INT
        // A file stat and backup-policy check, not a parse: the session resolves the signer when it starts.
        val signer = CarPlaySignerPolicy.choose(
            chipConfirmed = false,
            linkReachable = false,
            identityFileValid = CarPlayIdentityFile.present(context, sdk),
            localIdentityAvailable = CarPlayLocalIdentity.available(context, sdk),
        )
        val unavailable = CarPlayNativeAvailability.check(sdk, tunAvailable = true, signerChoice = signer)
        return CarPlayNativeAvailability.effectiveEnabled(true, unavailable)
    }
}
