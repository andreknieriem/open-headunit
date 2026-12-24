package com.andrerinas.openheadunit.connection.carplaynative.wireless

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import com.andrerinas.openheadunit.BuildConfig
import com.andrerinas.openheadunit.connection.carplaybox.BoxAudioSink
import com.andrerinas.openheadunit.connection.carplaybox.BoxVideoSink
import com.andrerinas.openheadunit.connection.carplaynative.BoxGate
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayIdentityFile
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeInfo
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeManager
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeProduct
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession.Phase
import com.andrerinas.openheadunit.connection.carplaynative.CarPlaySigner
import com.andrerinas.openheadunit.connection.carplaynative.CarPlaySignerSource
import com.andrerinas.openheadunit.connection.carplaynative.CarPlaySigners
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayStatusTracker
import com.andrerinas.openheadunit.connection.carplaynative.SignerException
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayServer
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayStorage
import com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayTouchReport
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Csm
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2FormatException
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Frame
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Link
import com.andrerinas.openheadunit.connection.carplaynative.iap2.Iap2Messages
import com.andrerinas.openheadunit.connection.carplaynative.usb.BlockingDuplexByteStream
import com.andrerinas.openheadunit.utils.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Native Wireless CarPlay controller:
 * - Listens for Bluetooth RFCOMM iAP2 from a paired iPhone ([CarPlayBluetoothIap2])
 * - Runs iAP2 MFi auth, wireless identification, Wi-Fi info (0x5703), and wireless StartSession (0x4301)
 * - Advertises `_airplay._tcp.local` via [CarPlayMdnsResponder] on the active Wi-Fi/AP interface
 * - Serves AirPlay video/audio/touch over normal Android TCP/UDP sockets ([AirPlayServer]) on port 7000
 */
class CarPlayWirelessManager(
    private val context: Context,
    private val video: BoxVideoSink,
    private val audio: BoxAudioSink,
    private val gate: BoxGate,
    private val aaSessionLive: () -> Boolean,
    private val displaySize: () -> Pair<Int, Int>,
    private val densityDpi: () -> Int,
    private val onRaiseScreen: () -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val options: () -> com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeOptions = {
        com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeOptions()
    },
    private val link: () -> LinkConfig = { LinkConfig(CarPlayWirelessLink.DEFAULT, "", "") },
    private val nativeWifiDirectActive: () -> Boolean = { false },
) : Closeable {

    /** The link the user chose, read at each [start]. */
    class LinkConfig(val link: CarPlayWirelessLink, val ssid: String, val password: String)

    private val appContext = context.applicationContext
    private val storage = AirPlayStorage(
        File(CarPlayIdentityFile.privateDir(appContext), "carplay/airplay"),
    )
    private val product = CarPlayNativeProduct("Open Headunit", "OpenHeadunit1,1", "Open Headunit", BuildConfig.VERSION_NAME, "1.0")
    private val base64: (String) -> ByteArray = { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }

    private val running = AtomicBoolean(false)

    /** Advanced by [stopAll]. A [start] that a stop overtook during its waits builds nothing, so no listener is orphaned. */
    private val generation = java.util.concurrent.atomic.AtomicInteger()
    private val sessionLock = Any()

    private val phaseFlow = MutableStateFlow<Phase>(Phase.Idle)
    val phase: StateFlow<Phase> = phaseFlow.asStateFlow()

    private val endsFlow = MutableStateFlow(0)
    val ends: StateFlow<Int> = endsFlow.asStateFlow()

    private val hostUiRequestsFlow = MutableStateFlow(0)
    /** Incremented when the user taps the OEM "Return to Car" icon inside CarPlay (`requestUI`). */
    val hostUiRequests: StateFlow<Int> = hostUiRequestsFlow.asStateFlow()

    private val videoSizeFlow = MutableStateFlow<Pair<Int, Int>?>(null)
    val videoSize: StateFlow<Pair<Int, Int>?> = videoSizeFlow.asStateFlow()

    @Volatile var isLive: Boolean = false
        private set

    val isListening: Boolean get() = running.get()

    @Volatile private var signerRevision = 0

    /** A listener that signs with what was there before the last import or chip search. */
    val signerStale: Boolean get() = running.get() && signerRevision != CarPlaySigners.revision.get()

    @Volatile var hasRealBluetoothMac: Boolean = true
        private set

    private var server: AirPlayServer? = null
    private var mdns: CarPlayMdnsResponder? = null
    private var bluetooth: CarPlayBluetoothIap2? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var p2pManager: WifiP2pManager? = null
    private var p2pChannel: WifiP2pManager.Channel? = null
    @Volatile private var ownsP2pGroup: Boolean = false
    @Volatile private var hotspotSsid: String? = null
    @Volatile private var hotspotFrequencyMhz: Int? = null
    @Volatile private var hotspotPassphrase: String? = null
    private var activeIap2Runner: WirelessIap2Runner? = null
    private var airPlayPort: Int = 7000
    private var sessionActive = false
    @Volatile private var promptHeld: Boolean = false
    // Apart from promptHeld, so that releasing it cannot lift a prompt's or a driver switch's hold.
    @Volatile private var startHeld: Boolean = false
    @Volatile private var holdUntilMs: Long = 0L
    @Volatile private var targetPhoneMac: String? = null
    @Volatile private var targetPhoneUntilMs: Long = 0L
    @Volatile private var activeConfig: LinkConfig = LinkConfig(CarPlayWirelessLink.DEFAULT, "", "")

    /** Set by a user exit, cleared by the next [start]: a WiFi join must not bring back what the user closed. */
    @Volatile var stoppedByUser: Boolean = false
        private set

    /** Lets the service drop a start it still owes. */
    var onUserStop: () -> Unit = {}

    private fun isDeferred(): Boolean =
        com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.DriverPlatformPolicy.shouldDeferCarPlay(
            promptHeld = promptHeld || startHeld,
            nowMs = clock(),
            holdUntilMs = holdUntilMs,
        )

    /** Pauses background CarPlay probing while the driver selection dialog is on screen. */
    fun setPromptHold(held: Boolean) {
        promptHeld = held
        if (held) {
            AppLog.i("CarPlayWireless: background probe held (driver selection prompt visible)")
        } else {
            startHeld = false
        }
    }

    /** A start's hold for a driver prompt that is still to come. */
    fun holdForStartPrompt() {
        startHeld = true
        AppLog.i("CarPlayWireless: background probe held until the driver prompt check")
    }

    fun releaseStartPromptHold() {
        if (!startHeld) return
        startHeld = false
        AppLog.i("CarPlayWireless: no driver prompt came; background probe released")
    }

    /** Defers background CarPlay probing/AirPlay for [durationMs] (e.g. after AA pick or Cancel). */
    fun deferBackground(durationMs: Long) {
        val until = clock() + durationMs.coerceAtLeast(0L)
        if (until > holdUntilMs) holdUntilMs = until
        activeIap2Runner?.stop()
        activeIap2Runner = null
        if (!isLive) CarPlayStatusTracker.clearConnecting()
        AppLog.i("CarPlayWireless: background probe deferred for ${durationMs}ms")
    }

    /**
     * Explicitly connects to a chosen iPhone [mac] from the driver selector: clears any hold,
     * ensures the wireless listener is started, and immediately dials the phone over BT iAP2.
     */
    @SuppressLint("MissingPermission")
    fun connectToPhone(mac: String): Boolean {
        promptHeld = false
        startHeld = false
        holdUntilMs = 0L
        targetPhoneMac = mac
        targetPhoneUntilMs = clock() + com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy.CHOSEN_EXCLUSIVE_MS
        val adapter = BluetoothAdapter.getDefaultAdapter()
        val initialName = runCatching {
            adapter?.bondedDevices.orEmpty().firstOrNull { it.address.equals(mac, ignoreCase = true) }?.name
        }.getOrNull() ?: "iPhone"
        CarPlayStatusTracker.beginConnecting(initialName)
        if (!running.get()) {
            if (!start()) {
                CarPlayStatusTracker.clearConnecting()
                return false
            }
        } else {
            if (activeConfig.link == CarPlayWirelessLink.WIFI_DIRECT) ensureWifiDirectApReady()
            nudgeReconnect()
        }
        if (adapter == null) return true
        val bt = bluetooth ?: return true
        Thread({
            val dev = runCatching {
                adapter.bondedDevices.orEmpty().firstOrNull { it.address.equals(mac, ignoreCase = true) }
            }.getOrNull()
            if (dev != null && running.get() && !isLive && !aaSessionLive() && !isDeferred()) {
                val devName = runCatching { dev.name }.getOrNull() ?: "iPhone"
                CarPlayStatusTracker.beginConnecting(devName)
                AppLog.i("CarPlayWireless: explicit BT iAP2 dial to ${dev.name ?: dev.address}")
                if (bt.connectTo(dev)) {
                    recordKnownPhone(appContext, dev.address)
                } else if (activeIap2Runner == null && !isLive) {
                    CarPlayStatusTracker.clearConnecting()
                }
            } else if (!isLive && activeIap2Runner == null) {
                CarPlayStatusTracker.clearConnecting()
            }
        }, "carplay-bt-explicit").apply { isDaemon = true; start() }
        return true
    }

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) {
            if (!isLive && !aaSessionLive()) nudgeReconnect()
            return true
        }
        signerRevision = CarPlaySigners.revision.get()
        val signer = CarPlaySigners.create(appContext, base64)
        if (signer == null) {
            AppLog.i("CarPlayWireless: not started (no MFi signer is set up)")
            running.set(false)
            return false
        }
        stoppedByUser = false
        val startedAt = generation.get()
        val config = link()
        activeConfig = config
        val wifi = if (config.link == CarPlayWirelessLink.WIFI_DIRECT) {
            startLocalHotspotIfSupported()
            waitForWifiNetwork().also { if (it == null) stopLocalHotspot() }
        } else {
            waitForNamedNetwork(config)
        }
        if (generation.get() != startedAt) {
            AppLog.i("CarPlayWireless: start overtaken by a stop; this one builds nothing")
            return false
        }
        if (wifi == null) {
            AppLog.w("CarPlayWireless: not started (no active Wi-Fi/AP IPv4 address, link ${config.link})")
            running.set(false)
            return false
        }
        val (btMacBytes, hasRealBtMac) = resolveBluetoothMac()
        hasRealBluetoothMac = hasRealBtMac
        val macText = formatMac(btMacBytes)
        val identity = storage.identity()
        val publicKeyHex = hex(identity.publicKey)
        val (width, height) = displaySize()

        return try {
            val wildcard = InetAddress.getByName("0.0.0.0")
            val airPlay = AirPlayServer(
                bindAddress = wildcard,
                info = CarPlayNativeInfo.config(product, macText, width, height, densityDpi(), options(), wireless = true),
                identity = identity,
                pairings = storage.pairings(),
                signer = signer,
                video = video,
                audio = audio,
                listener = WirelessAirPlayEvents(),
                elapsed = clock,
                acceptsPeer = { peer -> !peer.isLoopbackAddress },
            )
            airPlayPort = airPlay.start()
            server = airPlay
            AppLog.i("CarPlayWireless: AirPlay listening on port $airPlayPort (wifi=${wifi.ipv4.hostAddress}, ssid='${wifi.ssid}', wpa=${wifi.passphrase != null}, ch=${wifi.channel}, id=$macText, realBtMac=$hasRealBtMac)")

            acquireMulticastLock()
            val responder = CarPlayMdnsResponder(
                config = CarPlayMdnsResponder.Config(
                    displayName = product.name,
                    deviceIdMac = macText,
                    model = product.modelIdentifier,
                    pairingId = identity.pairingId,
                    publicKeyHex = publicKeyHex,
                    airPlayPort = airPlayPort,
                ),
                bindAddress = wifi.ipv4,
                onPhoneService = { svc ->
                    AppLog.i("CarPlayWireless: discovered iPhone mDNS service ${svc.instanceName} at ${svc.address.hostAddress}:${svc.port}")
                },
            )
            responder.start()
            mdns = responder

            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter != null) {
                val bt = CarPlayBluetoothIap2(
                    adapter = adapter,
                    isBusy = { isLive || aaSessionLive() || isDeferred() },
                    onIap2Connected = { device, stream ->
                        onBluetoothIap2Connected(device, stream, signer, btMacBytes, hasRealBtMac, macText, identity.pairingId, publicKeyHex)
                    },
                )
                if (bt.start()) {
                    bluetooth = bt
                    startBondedProbe(adapter, bt)
                }
            } else {
                AppLog.w("CarPlayWireless: no Bluetooth adapter available; mDNS/AirPlay only")
            }
            CarPlayStatusTracker.setListening(true)
            true
        } catch (e: Exception) {
            AppLog.e("CarPlayWireless: start failed (${e.javaClass.simpleName}: ${e.message})", e)
            stopAll()
            false
        }
    }

    fun onSurfaceReady(width: Int, height: Int) {
        AppLog.i("CarPlayWireless: surface ready ${width}x$height")
        server?.requestKeyframe("new surface")
    }

    fun sendTouch(contacts: List<AirPlayTouchReport.Contact>): Boolean {
        val size = videoSizeFlow.value ?: return false
        return server?.sendTouch(contacts, size.first, size.second) == true
    }

    fun sendHidReport(uid: Long, report: ByteArray): Boolean =
        server?.sendHidReport(uid, report) == true

    /** Ends the current active wireless CarPlay projection session without stopping the background listener. */
    fun stopSession(reason: String) {
        val wasActive: Boolean
        synchronized(sessionLock) {
            wasActive = sessionActive
            sessionActive = false
            isLive = false
        }
        if (wasActive) {
            AppLog.i("CarPlayWireless: session ended ($reason)")
            runCatching { server?.disconnectCurrent(reason) }
            activeIap2Runner?.stop()
            activeIap2Runner = null
            runCatching { video.unhookKeyframeRequests() }
            runCatching { video.stop("CarPlay wireless ended") }
            runCatching { audio.close() }
            runCatching { gate.end() }
            videoSizeFlow.value = null
            phaseFlow.value = Phase.Idle
            endsFlow.value = endsFlow.value + 1
            mdns?.resetDiscovery()
        }
        CarPlayStatusTracker.setLive(false)
        if (reason == CarPlayNativeManager.USER_EXIT) {
            // Fully disconnect on user exit: close AirPlay, Bluetooth iAP2, mDNS, and the P2P AP
            // so the iPhone does not auto-reconnect 2 seconds later and can rejoin normal Wi-Fi.
            // Tapping "Start Wireless CarPlay" on the Home screen calls start() again cleanly.
            stoppedByUser = true
            onUserStop()
            close()
        }
    }

    fun stopAll() {
        generation.incrementAndGet()
        running.set(false)
        stopSession("wireless manager stopped")
        CarPlayStatusTracker.clear()
        activeIap2Runner?.stop()
        activeIap2Runner = null
        runCatching { bluetooth?.close() }
        bluetooth = null
        runCatching { mdns?.close() }
        mdns = null
        runCatching { server?.close() }
        server = null
        stopLocalHotspot()
        releaseMulticastLock()
    }

    /** Clears any stale BT iAP2 handoff and refreshes mDNS discovery so an idle iPhone reconnects. */
    fun nudgeReconnect() {
        AppLog.i("CarPlayWireless: nudging idle reconnect")
        activeIap2Runner?.stop()
        activeIap2Runner = null
        mdns?.resetDiscovery()
    }

    override fun close() = stopAll()

    @SuppressLint("MissingPermission")
    private fun onBluetoothIap2Connected(
        device: BluetoothDevice,
        stream: BlockingDuplexByteStream,
        signer: CarPlaySignerSource,
        btMacBytes: ByteArray,
        hasRealBtMac: Boolean,
        macText: String,
        pairingId: String,
        publicKeyHex: String,
    ) {
        activeIap2Runner?.stop()
        if (aaSessionLive() || isDeferred()) {
            AppLog.i("CarPlayWireless: BT iAP2 from ${device.address} ignored (AA active or CarPlay deferred)")
            runCatching { stream.close() }
            return
        }
        recordKnownPhone(appContext, device.address)
        CarPlayStatusTracker.beginConnecting(runCatching { device.name }.getOrNull() ?: "iPhone")
        val config = activeConfig
        // Native AA can rebuild the shared group on another band: read it again so the channel is current.
        if (config.link == CarPlayWirelessLink.WIFI_DIRECT) refreshExistingP2pGroup()
        var wifi = CarPlayWirelessLinkPolicy.networkFor(config.link, ::resolveWifiNetwork) { currentNamedNetwork(config) }
        if (wifi == null && config.link == CarPlayWirelessLink.WIFI_DIRECT) {
            ensureWifiDirectApReady()
            wifi = resolveWifiNetwork()
        }
        if (wifi == null) {
            AppLog.w("CarPlayWireless: BT iAP2 from ${device.address} dropped (no active Wi-Fi)")
            runCatching { stream.close() }
            return
        }
        val runner = WirelessIap2Runner(
            stream = stream,
            signers = signer,
            product = product,
            serialNumber = pairingId,
            btMacBytes = btMacBytes,
            includeBluetoothComponent = true,
            deviceIdMac = macText,
            publicKeyHex = publicKeyHex,
            airPlayPort = airPlayPort,
            wifi = wifi,
            clock = clock,
        )
        activeIap2Runner = runner
        runner.start()
    }

    private inner class WirelessAirPlayEvents : AirPlayServer.Listener {
        override fun onControlConnectionAccepted(peer: String): Boolean {
            synchronized(sessionLock) {
                if (sessionActive) return true
                if (aaSessionLive() || isDeferred() || !gate.begin("wireless $peer", aaSessionLive())) {
                    AppLog.w("CarPlayWireless: AirPlay connection from $peer refused (AA active or deferred)")
                    activeIap2Runner?.stop()
                    activeIap2Runner = null
                    return false
                }
                sessionActive = true
                video.hookKeyframeRequests { reason -> server?.requestKeyframe(reason) }
                audio.open()
                isLive = true
                phaseFlow.value = Phase.AirPlay
                CarPlayStatusTracker.setLive(
                    true,
                    CarPlayStatusTracker.state.value.deviceName ?: "iPhone",
                )
            }
            return true
        }

        override fun onControlConnection(peer: String) {
            AppLog.i("CarPlayWireless: AirPlay control connection from $peer")
            onRaiseScreen()
        }

        override fun onVideoSize(width: Int, height: Int) {
            videoSizeFlow.value = width to height
        }

        override fun onStreaming() {
            AppLog.i("CarPlayWireless: streaming live!")
            phaseFlow.value = Phase.Streaming
        }

        override fun onRequestUi() {
            hostUiRequestsFlow.value = hostUiRequestsFlow.value + 1
        }

        override fun onEnded(reason: String) {
            stopSession(reason)
        }

        override fun onEndedBeforeSetup(reason: String) {
            stopSession(reason)
        }
    }

    private data class WifiNetworkInfo(
        val ipv4: Inet4Address,
        val addresses: List<String>,
        val ssid: String,
        val passphrase: String?,
        val channel: Int,
    )

    /**
     * Re-creates (or re-reads) the Wi-Fi Direct AP if the P2P group was torn down or recreated
     * externally (for example by Native AA or when the Settings screen stopped the wireless stack)
     * while [CarPlayWirelessManager] stayed armed.
     */
    private fun ensureWifiDirectApReady() {
        if (resolveWifiNetwork() != null) return
        if (refreshExistingP2pGroup() && resolveWifiNetwork() != null) return
        AppLog.i("CarPlayWireless: Wi-Fi Direct AP missing (ssid='${hotspotSsid ?: "none"}', wpa=${!hotspotPassphrase.isNullOrEmpty()}); ensuring P2P group before dialing")
        hotspotSsid = null
        hotspotFrequencyMhz = null
        hotspotPassphrase = null
        startLocalHotspotIfSupported()
        waitForWifiNetwork()
    }

    @SuppressLint("MissingPermission")
    private fun ensureP2pHandle(): Pair<WifiP2pManager, WifiP2pManager.Channel>? {
        val existingMgr = p2pManager
        val existingCh = p2pChannel
        if (existingMgr != null && existingCh != null) return existingMgr to existingCh
        val mgr = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager ?: return null
        val ch = mgr.initialize(appContext, Looper.getMainLooper(), null) ?: return null
        p2pManager = mgr
        p2pChannel = ch
        return mgr to ch
    }

    @SuppressLint("MissingPermission")
    private fun refreshExistingP2pGroup(): Boolean {
        val (mgr, ch) = ensureP2pHandle() ?: return false
        val latch = java.util.concurrent.CountDownLatch(1)
        var found = false
        try {
            mgr.requestGroupInfo(ch) { group ->
                if (group != null && !group.networkName.isNullOrEmpty() && !group.passphrase.isNullOrEmpty()) {
                    hotspotFrequencyMhz = groupFrequencyOf(group)
                    hotspotSsid = group.networkName
                    hotspotPassphrase = group.passphrase
                    found = true
                    AppLog.i("CarPlayWireless: refreshed Wi-Fi Direct AP (ssid='${hotspotSsid}', hasPass=true)")
                }
                latch.countDown()
            }
            latch.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            return false
        }
        return found
    }

    @SuppressLint("MissingPermission")
    private fun startLocalHotspotIfSupported() {
        hotspotSsid = null
        hotspotFrequencyMhz = null
        hotspotPassphrase = null
        val (mgr, ch) = ensureP2pHandle() ?: return

        // When Native AA is already managing Wi-Fi Direct, wait for its group instead of calling
        // createGroup() concurrently (which causes BUSY + removeGroup() thrashing between the two).
        if (nativeWifiDirectActive()) {
            AppLog.i("CarPlayWireless: Native AA manages Wi-Fi Direct; waiting for shared P2P group")
            repeat(20) {
                if (!running.get()) return
                if (refreshExistingP2pGroup()) {
                    ownsP2pGroup = false
                    return
                }
                try { Thread.sleep(300) } catch (_: InterruptedException) { return }
            }
            AppLog.i("CarPlayWireless: shared Wi-Fi Direct group not ready after wait; creating group directly")
        }

        val latch = java.util.concurrent.CountDownLatch(1)
        fun readGroup() {
            mgr.requestGroupInfo(ch) { group ->
                if (group != null && !group.networkName.isNullOrEmpty()) {
                    hotspotFrequencyMhz = groupFrequencyOf(group)
                    hotspotSsid = group.networkName
                    hotspotPassphrase = group.passphrase
                    AppLog.i("CarPlayWireless: Wi-Fi Direct AP ready (ssid='${hotspotSsid}', hasPass=${!hotspotPassphrase.isNullOrEmpty()})")
                }
                latch.countDown()
            }
        }
        try {
            // Check if a P2P group already exists, otherwise create a fresh Group Owner AP.
            mgr.requestGroupInfo(ch) { existing ->
                if (existing != null && !existing.networkName.isNullOrEmpty() && !existing.passphrase.isNullOrEmpty()) {
                    hotspotFrequencyMhz = groupFrequencyOf(existing)
                    hotspotSsid = existing.networkName
                    hotspotPassphrase = existing.passphrase
                    ownsP2pGroup = false
                    AppLog.i("CarPlayWireless: reusing Wi-Fi Direct AP (ssid='${hotspotSsid}')")
                    latch.countDown()
                } else {
                    ownsP2pGroup = true
                    mgr.createGroup(
                        ch,
                        object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                Thread({
                                    repeat(12) {
                                        if (!hotspotSsid.isNullOrEmpty()) return@Thread
                                        try { Thread.sleep(250) } catch (_: InterruptedException) { return@Thread }
                                        mgr.requestGroupInfo(ch) { g ->
                                            if (g != null && !g.networkName.isNullOrEmpty()) {
                                                hotspotFrequencyMhz = groupFrequencyOf(g)
                                                hotspotSsid = g.networkName
                                                hotspotPassphrase = g.passphrase
                                                AppLog.i("CarPlayWireless: Wi-Fi Direct AP created (ssid='${hotspotSsid}', hasPass=${!hotspotPassphrase.isNullOrEmpty()})")
                                                latch.countDown()
                                            }
                                        }
                                    }
                                    latch.countDown()
                                }, "carplay-p2p-wait").apply { isDaemon = true; start() }
                            }

                            override fun onFailure(reason: Int) {
                                ownsP2pGroup = false
                                AppLog.w("CarPlayWireless: Wi-Fi Direct createGroup failed (reason=$reason); checking existing group")
                                readGroup()
                            }
                        },
                    )
                }
            }
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) {
            ownsP2pGroup = false
            AppLog.w("CarPlayWireless: Wi-Fi Direct unavailable (${e.javaClass.simpleName}: ${e.message})")
        }
    }

    private fun stopLocalHotspot() {
        val mgr = p2pManager
        val ch = p2pChannel
        val owned = ownsP2pGroup
        p2pManager = null
        p2pChannel = null
        ownsP2pGroup = false
        if (mgr != null && ch != null && CarPlayWirelessLinkPolicy.shouldRemoveP2pGroupOnStop(owned, nativeWifiDirectActive())) {
            runCatching { mgr.removeGroup(ch, null) }
        }
        hotspotSsid = null
        hotspotFrequencyMhz = null
        hotspotPassphrase = null
    }

    private fun waitForWifiNetwork(): WifiNetworkInfo? {
        repeat(15) {
            resolveWifiNetwork()?.let { return it }
            try { Thread.sleep(300) } catch (_: InterruptedException) { return null }
        }
        return null
    }

    /** Waits for the named network as [waitForWifiNetwork] does; any refusal but a missing address ends it at once. */
    private fun waitForNamedNetwork(config: LinkConfig): WifiNetworkInfo? {
        var refusal = CarPlayWirelessLinkPolicy.Refusal.NO_ADDRESS
        repeat(15) {
            when (val pick = resolveNamedNetwork(config)) {
                is CarPlayWirelessLinkPolicy.Pick.Use -> return namedNetworkInfo(pick)
                is CarPlayWirelessLinkPolicy.Pick.Refuse -> {
                    refusal = pick.refusal
                    if (refusal != CarPlayWirelessLinkPolicy.Refusal.NO_ADDRESS) {
                        AppLog.w(refusal.line)
                        return null
                    }
                }
            }
            try { Thread.sleep(300) } catch (_: InterruptedException) { return null }
        }
        AppLog.w(refusal.line)
        return null
    }

    /** The named network as it is now, for an iAP2 connect after start; a refusal is logged and drops the connect. */
    private fun currentNamedNetwork(config: LinkConfig): WifiNetworkInfo? =
        when (val pick = resolveNamedNetwork(config)) {
            is CarPlayWirelessLinkPolicy.Pick.Use -> namedNetworkInfo(pick)
            is CarPlayWirelessLinkPolicy.Pick.Refuse -> { AppLog.w(pick.refusal.line); null }
        }

    @Suppress("DEPRECATION")
    private fun resolveNamedNetwork(config: LinkConfig): CarPlayWirelessLinkPolicy.Pick {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .mapNotNull { iface ->
                iface.inetAddresses.toList().filterIsInstance<Inet4Address>().firstOrNull { !it.isLoopbackAddress }?.hostAddress
                    ?.let { CarPlayWirelessLinkPolicy.Interface(iface.name, it) }
            }
        val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val info = runCatching { wifiManager?.connectionInfo }.getOrNull()
        val stationSsid = CarPlayWirelessLinkPolicy.stationSsid(info?.ssid)
        val stationIpv4 = info?.let { CarPlayWirelessLinkPolicy.ipv4Text(it.ipAddress) }
        return CarPlayWirelessLinkPolicy.pick(config.ssid, config.password, stationSsid, stationIpv4, interfaces)
    }

    /** Only the IPv4 address goes out: the iPhone dials it on a shared network, where a scope-less link-local IPv6 is ambiguous. */
    @Suppress("DEPRECATION")
    private fun namedNetworkInfo(pick: CarPlayWirelessLinkPolicy.Pick.Use): WifiNetworkInfo {
        val ipv4 = InetAddress.getByName(pick.ipv4) as Inet4Address
        val channel = if (pick.station) {
            val info = runCatching { (appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.connectionInfo }.getOrNull()
            channelOf(Build.VERSION.SDK_INT) { info?.frequency }
        } else 0
        AppLog.i("CarPlayWireless: named network '${pick.ssid}' on ${pick.interfaceName} (${pick.ipv4}, ch=$channel)")
        return WifiNetworkInfo(ipv4, listOf(pick.ipv4), pick.ssid, pick.passphrase, channel)
    }

    private fun resolveWifiNetwork(): WifiNetworkInfo? {
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull() ?: return null
        val interfaces = ifaces
            .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }
            .mapNotNull { iface ->
                iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress }
                    ?.hostAddress
                    ?.let { CarPlayWirelessLinkPolicy.Interface(iface.name, it) }
            }
        val pick = CarPlayWirelessLinkPolicy.pickWifiDirect(hotspotSsid, hotspotPassphrase, interfaces) ?: return null
        val ipv4 = InetAddress.getByName(pick.ipv4) as Inet4Address
        return WifiNetworkInfo(ipv4, listOf(pick.ipv4), pick.ssid, passphrase = pick.passphrase, channel = groupChannelOf(hotspotFrequencyMhz))
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private fun resolveBluetoothMac(): Pair<ByteArray, Boolean> {
        val configured = runCatching { com.andrerinas.openheadunit.App.provide(appContext).settings.bluetoothAddress }.getOrNull()
        parseMac(configured)?.takeIf { !it.contentEquals(FAKE_BT_MAC) }?.let { return it to true }

        val helperMac = runCatching {
            com.andrerinas.openheadunit.utils.BluetoothHelper.getBluetoothMacAddress(appContext)
        }.getOrNull()
        parseMac(helperMac)?.takeIf { !it.contentEquals(FAKE_BT_MAC) }?.let { return it to true }

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_BT_MAC, null)
        parseMac(saved)?.let { return it to false }

        val generated = ByteArray(6)
        SecureRandom().nextBytes(generated)
        generated[0] = ((generated[0].toInt() and 0xFC) or 0x02).toByte()
        prefs.edit().putString(KEY_BT_MAC, formatMac(generated)).apply()
        return generated to false
    }

    @SuppressLint("MissingPermission")
    private fun startBondedProbe(adapter: BluetoothAdapter, bt: CarPlayBluetoothIap2) {
        Thread({
            while (running.get()) {
                if (!isLive && !aaSessionLive() && !isDeferred() && !bt.isIap2Connected && runCatching { adapter.isEnabled }.getOrDefault(false)) {
                    val exclusiveTarget = targetPhoneMac?.takeIf { clock() < targetPhoneUntilMs }
                    val lastPhone = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LAST_PHONE_BT, null)
                    val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
                        .let { all ->
                            if (exclusiveTarget != null) all.filter { it.address.equals(exclusiveTarget, ignoreCase = true) }
                            else all
                        }
                        .sortedByDescending { dev ->
                            val name = runCatching { dev.name }.getOrNull().orEmpty().lowercase(Locale.ROOT)
                            when {
                                dev.address.equals(lastPhone, ignoreCase = true) -> 3
                                "iphone" in name -> 2
                                else -> 1
                            }
                        }
                    for (dev in bonded) {
                        if (!running.get() || isLive || aaSessionLive() || isDeferred() || bt.isIap2Connected) break
                        if (bt.connectTo(dev)) {
                            recordKnownPhone(appContext, dev.address)
                            break
                        }
                    }
                }
                try {
                    Thread.sleep(6_000L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "carplay-bt-probe").apply { isDaemon = true; start() }
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val lock = wifiManager.createMulticastLock("openhu-carplay-mdns")
            lock.setReferenceCounted(false)
            lock.acquire()
            multicastLock = lock
        }
    }

    private fun releaseMulticastLock() {
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        multicastLock = null
    }

    /**
     * Drives iAP2 over a Bluetooth RFCOMM stream for Wireless CarPlay:
     * MFi Auth + Identification (Bluetooth + VehicleInfo + CarPlay components) + WiFiInformation (0x5703) + StartSession (0x4301).
     */
    private class WirelessIap2Runner(
        private val stream: BlockingDuplexByteStream,
        private val signers: CarPlaySignerSource,
        private val product: CarPlayNativeProduct,
        private val serialNumber: String,
        private val btMacBytes: ByteArray,
        private val includeBluetoothComponent: Boolean,
        private val deviceIdMac: String,
        private val publicKeyHex: String,
        private val airPlayPort: Int,
        private val wifi: WifiNetworkInfo,
        private val clock: () -> Long,
    ) {
        private val link = Iap2Link()
        private val framer = Iap2Csm.Framer()
        private val stopped = AtomicBoolean(false)
        private var thread: Thread? = null
        private var omitted: Set<Int> = emptySet()
        private var retriedIdentify = false
        private var wifiInfoSent = 0
        private var startSent = false
        /** The identity the last certificate came from; its signature answers the challenge. */
        private var signer: CarPlaySigner? = null

        fun start() {
            thread = Thread({ run() }, "carplay-bt-iap2-ctrl").apply { isDaemon = true; start() }
        }

        fun stop() {
            if (!stopped.compareAndSet(false, true)) return
            runCatching { stream.close() }
            thread?.interrupt()
        }

        private fun run() {
            try {
                // On Bluetooth RFCOMM, send the detect marker and negotiate as accessory.
                link.start(initiateNegotiate = true, clock())
                flush()
                while (!stopped.get()) {
                    val chunk = stream.recv(4096, 250L)
                    if (stopped.get()) break
                    val now = clock()
                    when {
                        chunk == null -> Unit
                        chunk.isEmpty() -> { link.feedEof(); break }
                        else -> link.feed(chunk, now)
                    }
                    link.advanceTime(now)
                    drain()
                    flush()
                }
            } catch (e: IOException) {
                if (!stopped.get()) AppLog.w("CarPlayWireless: BT iAP2 ended (${e.message})")
            } catch (e: RuntimeException) {
                if (!stopped.get()) AppLog.w("CarPlayWireless: BT iAP2 failed (${e.javaClass.simpleName}: ${e.message})")
            } finally {
                runCatching { stream.close() }
            }
        }

        private fun drain() {
            while (true) {
                val event = link.pollEvent() ?: return
                when (event) {
                    is Iap2Link.Event.Control -> {
                        val frames = try { framer.offer(event.bytes) } catch (e: Iap2FormatException) {
                            AppLog.w("CarPlayWireless: iAP2 framing error (${e.message})")
                            stop()
                            return
                        }
                        for (frame in frames) onFrame(frame)
                    }
                    is Iap2Link.Event.FileTransfer -> Unit
                    is Iap2Link.Event.Dead -> {
                        AppLog.i("CarPlayWireless: BT iAP2 link closed (${event.error?.text ?: "eof"})")
                        stop()
                        return
                    }
                }
            }
        }

        private fun onFrame(frame: Iap2Frame) {
            when (frame.messageId) {
                Iap2Messages.REQUEST_CERTIFICATE -> {
                    val cert = try { signers.identity().also { signer = it }.certificate() } catch (e: SignerException) {
                        AppLog.w("CarPlayWireless: MFi cert failed (${e.message})")
                        stop()
                        return
                    }
                    sendFrame(Iap2Messages.certificate(cert))
                }
                Iap2Messages.REQUEST_CHALLENGE -> {
                    val challenge = Iap2Messages.challenge(frame) ?: return
                    val sig = try {
                        (signer ?: throw SignerException("no certificate was read")).sign(challenge)
                    } catch (e: SignerException) {
                        AppLog.w("CarPlayWireless: MFi sign failed (${e.message})")
                        stop()
                        return
                    }
                    sendFrame(Iap2Messages.response(sig))
                }
                Iap2Messages.AUTHENTICATION_SUCCEEDED -> AppLog.i("CarPlayWireless: BT iAP2 authentication succeeded")
                Iap2Messages.AUTHENTICATION_FAILED -> {
                    AppLog.w("CarPlayWireless: BT iAP2 authentication failed")
                    stop()
                }
                Iap2Messages.START_IDENTIFICATION -> sendFrame(buildWirelessIdentification())
                Iap2Messages.IDENTIFICATION_ACCEPTED -> AppLog.i("CarPlayWireless: BT iAP2 identification accepted")
                Iap2Messages.IDENTIFICATION_REJECTED -> {
                    val rej = runCatching { Iap2Messages.rejection(frame) }.getOrNull()
                    if (!retriedIdentify && rej != null && rej.messageIds.isNotEmpty() && rej.otherParams.isEmpty()) {
                        retriedIdentify = true
                        omitted = rej.messageIds
                        AppLog.i("CarPlayWireless: retrying BT identification without ${omitted.joinToString(",") { Iap2Messages.hexId(it) }}")
                        sendFrame(buildWirelessIdentification())
                    } else {
                        AppLog.w("CarPlayWireless: BT iAP2 identification rejected")
                    }
                }
                Iap2Messages.REQUEST_WIFI_INFORMATION -> sendWifiInformation()
                Iap2Messages.PHONE_TRANSPORT_INFO -> {
                    val phoneBt = Iap2Messages.phoneBluetoothAddress(frame)
                    AppLog.i("CarPlayWireless: phone BT transport info ($phoneBt)")
                    if (wifiInfoSent < 2) {
                        wifiInfoSent++
                        sendWifiInformation()
                    }
                }
                Iap2Messages.CARPLAY_AVAILABILITY -> {
                    val wireless = runCatching { Iap2Messages.wirelessAvailable(frame) }.getOrNull()
                    AppLog.i("CarPlayWireless: CarPlay availability (wireless=$wireless)")
                    sendStartWirelessSession(force = true)
                }
                Iap2Messages.WIRELESS_CARPLAY_UPDATE -> {
                    val avail = runCatching { Iap2Messages.wirelessUpdateAvailable(frame) }.getOrNull()
                    AppLog.i("CarPlayWireless: WirelessCarPlayUpdate available=$avail")
                    if (avail == true) sendStartWirelessSession(force = false)
                }
            }
        }

        private fun buildWirelessIdentification(): Iap2Frame = Iap2Csm.build(Iap2Messages.IDENTIFICATION_INFORMATION) {
            string(0, product.name)
            string(1, product.modelIdentifier)
            string(2, product.manufacturer)
            string(3, serialNumber)
            string(4, product.firmwareVersion)
            string(5, product.hardwareVersion)
            u16List(6, WIRELESS_SENT.filter { it !in omitted })
            u16List(7, WIRELESS_RECEIVED.filter { it !in omitted })
            u8(8, 0)
            u16(9, 0)
            string(12, "en")
            string(13, "en")
            if (includeBluetoothComponent) {
                group(17) {
                    u16(0, 0xF0F1)
                    string(1, "Bluetooth")
                    void(2)
                    bytes(3, btMacBytes)
                }
            }
            group(20) {
                u16(0, 0xF0F2)
                string(1, "VehicleInfo")
                u8(2, 0)
                bytes(3, btMacBytes)
                string(6, product.name)
            }
            group(24) {
                u16(0, 0xF0F0)
                string(1, "CarPlay")
                void(2)
                void(4)
            }
        }

        private fun sendWifiInformation() {
            AppLog.i("CarPlayWireless: sending WiFiInformation (ssid='${wifi.ssid}', ch=${wifi.channel})")
            sendFrame(Iap2Messages.wifiInformation(wifi.ssid, wifi.passphrase, wifi.channel))
        }

        private var lastStartSentMs = 0L

        private fun sendStartWirelessSession(force: Boolean = false) {
            val now = clock()
            if (!force && startSent && now - lastStartSentMs < 2_000L) return
            startSent = true
            lastStartSentMs = now
            val msg = Iap2Messages.StartWirelessSession(
                addresses = wifi.addresses,
                port = airPlayPort,
                ssid = wifi.ssid,
                passphrase = wifi.passphrase,
                deviceIdentifier = deviceIdMac,
                publicKey = publicKeyHex,
                sourceVersion = "320.17",
                channel = wifi.channel,
            )
            AppLog.i("CarPlayWireless: sending wireless StartSession (${wifi.addresses.joinToString(",")}:$airPlayPort, ssid='${wifi.ssid}')")
            sendFrame(msg.frame())
        }

        private fun sendFrame(frame: Iap2Frame) {
            link.send(Iap2Link.CONTROL_SESSION_ID, frame.encode(), clock())
        }

        private fun flush() {
            val out = link.takeOutput()
            if (out.isNotEmpty()) stream.send(out)
        }
    }

    companion object {
        const val PREFS_NAME = "carplay_wireless"
        const val KEY_BT_MAC = "generated_bt_mac"
        const val KEY_LAST_PHONE_BT = "last_phone_bt"
        const val KEY_PROVEN_PHONES = "proven_carplay_phones"
        val FAKE_BT_MAC = byteArrayOf(0x02, 0x00, 0x00, 0x00, 0x00, 0x00)

        fun lastPhoneMac(context: Context): String? =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LAST_PHONE_BT, null)

        fun knownPhoneMacs(context: Context): Set<String> {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val set = prefs.getStringSet(KEY_PROVEN_PHONES, emptySet()).orEmpty().toMutableSet()
            prefs.getString(KEY_LAST_PHONE_BT, null)?.takeIf { it.isNotBlank() }?.let { set.add(it) }
            return set
        }

        fun recordKnownPhone(context: Context, mac: String) {
            if (mac.isBlank()) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val updated = prefs.getStringSet(KEY_PROVEN_PHONES, emptySet()).orEmpty().toMutableSet()
            updated.add(mac)
            prefs.edit()
                .putString(KEY_LAST_PHONE_BT, mac)
                .putStringSet(KEY_PROVEN_PHONES, updated)
                .apply()
        }

        val WIRELESS_SENT = listOf(
            Iap2Messages.START_NOW_PLAYING, Iap2Messages.STOP_NOW_PLAYING,
            Iap2Messages.START_COMMUNICATIONS, Iap2Messages.STOP_COMMUNICATIONS,
            Iap2Messages.START_CALL_STATE, Iap2Messages.STOP_CALL_STATE,
            Iap2Messages.START_HID, Iap2Messages.ACCESSORY_HID_REPORT, Iap2Messages.STOP_HID,
            Iap2Messages.CARPLAY_START_SESSION,
            Iap2Messages.WIFI_INFORMATION,
        )

        val WIRELESS_RECEIVED = listOf(
            Iap2Messages.NOW_PLAYING_UPDATE,
            Iap2Messages.COMMUNICATIONS_UPDATE,
            Iap2Messages.CALL_STATE_UPDATE,
            Iap2Messages.DEVICE_HID_REPORT,
            Iap2Messages.CARPLAY_AVAILABILITY,
            Iap2Messages.WIRELESS_CARPLAY_UPDATE,
            Iap2Messages.PHONE_TRANSPORT_INFO,
            Iap2Messages.REQUEST_WIFI_INFORMATION,
        )

        fun formatMac(mac: ByteArray): String =
            mac.joinToString(":") { "%02X".format(Locale.US, it.toInt() and 0xff) }

        fun parseMac(text: String?): ByteArray? {
            if (text.isNullOrBlank()) return null
            val parts = text.trim().split(':', '-')
            if (parts.size != 6) return null
            return try {
                ByteArray(6) { parts[it].toInt(16).toByte() }
            } catch (_: NumberFormatException) {
                null
            }
        }

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }

        /** `WifiInfo.getFrequency` is API 21; below it the channel is unknown and goes out as 0. */
        fun channelOf(sdk: Int, frequencyMhz: () -> Int?): Int =
            if (sdk >= Build.VERSION_CODES.LOLLIPOP) frequencyToChannel(frequencyMhz() ?: 5180) else 0

        /** Below API 29 no API reads the group frequency, so the channel is 0 (unknown). */
        fun groupChannelOf(frequencyMhz: Int?): Int = when (frequencyMhz) {
            null -> 0
            in 2412..2472, 2484, in 5170..5825 -> frequencyToChannel(frequencyMhz)
            else -> 0
        }

        private fun groupFrequencyOf(group: android.net.wifi.p2p.WifiP2pGroup): Int? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) group.frequency else null

        fun frequencyToChannel(freqMhz: Int): Int = when {
            freqMhz in 2412..2472 -> (freqMhz - 2407) / 5
            freqMhz == 2484 -> 14
            freqMhz in 5170..5825 -> (freqMhz - 5000) / 5
            else -> 36
        }
    }
}
