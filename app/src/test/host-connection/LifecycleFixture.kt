package com.andrerinas.openheadunit.decoder.audio

import android.content.Context
import android.content.Intent
import android.app.Application
import android.media.AudioManager
import android.os.*
import com.andrerinas.openheadunit.aap.AapAudio
import com.andrerinas.openheadunit.connection.bluetooth.xyauto.XyAutoMediaSession
import com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl
import com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherNative
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOff
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.CarLink
import com.andrerinas.openheadunit.utils.Settings
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private enum class DisconnectReason { CONNECTION_ENDED, SETTINGS_RESTART, PROJECTION_UNRAISED }
// PRODUCTION END_CAUSE
private class ProjectionConnection { val type: Type? = null; enum class Type { USB, WIFI } }
private sealed class ConnectionState {
    object Connecting : ConnectionState()
    object Connected : ConnectionState()
    object StartingTransport : ConnectionState()
    object HandshakeComplete : ConnectionState()
    object TransportStarted : ConnectionState()
    class Error(val message: String) : ConnectionState() { override fun toString() = "Error(message=$message)" }
    // PRODUCTION DISCONNECTED_STATE

}
private object DummyVpnPolicy { enum class Reason { SELF_MODE_SESSION_LIVE } }
private object HeadUnitScreenConfig { fun unlockResolution() {} }
private class QueuedCleanup : CoroutineDispatcher() {
    val tasks = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
    override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { tasks.add(block) }
}
private class AapTransport(
    decoder: AudioDecoder, video: Any, manager: AudioManager, settings: Settings, notification: Any,
    context: Context, externalSsl: Any, onAaMediaMetadata: (Any, Any) -> Unit, onAaPlaybackStatus: (Any, Any) -> Unit,
    onAaPresentationClosed: (Any) -> Unit, nightOverlayState: Any? = null
) {
    fun retirePresentation() {}
    val aapAudio = AapAudio(decoder, manager, settings)
    var onQuit: ((Boolean) -> Unit)? = null
    var onAudioFocusStateChanged: ((Boolean) -> Unit)? = null
    var onUpdateUiConfigReplyReceived: (() -> Unit)? = null
    var wasUserExit = false
    @Volatile private var projectionVideoFocusSuppressed = false
    private val lifecycleLock = Any()
    private var pendingVideoFocus: Any? = null
    val isProjectionVideoFocusSuppressed get() = projectionVideoFocusSuppressed
    // PRODUCTION TRANSPORT_FOCUS_SUPPRESSION
    init { constructionHook?.invoke() }
    companion object { var constructionHook: (() -> Unit)? = null }
}

/** Only the network, UI side effects and scheduling are doubled; injected decisions are production. */
private class ConnectionFixture(val settings: Settings = Settings()) {
    private val transportLifecycleLock = Any()
    private var connectionAttempt: Any? = Any()
    private var usbRecoveryOwner: Any = Any()
    private var settingsUsbRestartInFlight: ConnectionState.Disconnected? = null
    private var usbSaveOwner: ConnectionState.Disconnected? = null
    private fun dropOwedScans() {}
    private var disconnectRequested = false
    private var physicalConnectionReached = true
    private var outgoingEndpoint: Pair<String, Int>? = null
    private val isLoopbackSession = false
    private val audioDecoder = AudioDecoder()
    private val videoDecoder = Unit
    private val _backgroundNotification = Unit
    private val aapSslContext = Unit
    val context = Context()
    private val queue = QueuedCleanup()
    private val _scope = CoroutineScope(SupervisorJob() + queue)
    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Connected)
    private var _connection: ProjectionConnection? = ProjectionConnection()
    private var _transport: AapTransport? = null
    @Volatile private var projectionVideoFocusSuppressed = false
    private var _disconnectJob: Job? = null
    private var onAaMediaMetadata: ((Any, Any) -> Unit)? = null
    private var onAaPlaybackStatus: ((Any, Any) -> Unit)? = null
    private var onAaPresentationClosed: ((Any) -> Unit)? = null
    private var onAudioFocusStateChanged: ((Boolean) -> Unit)? = null
    private var onUpdateUiConfigReplyReceived: (() -> Unit)? = null
    val disconnected get() = _connectionState.value is ConnectionState.Disconnected
    val audio get() = checkNotNull(_transport).aapAudio
    val isProjectionVideoFocusSuppressed get() = checkNotNull(_transport).isProjectionVideoFocusSuppressed
    fun quitCallback() = checkNotNull(_transport?.onQuit)
    fun publish() = runBlocking {
        withContext(Dispatchers.Default) {
            val conn = _connection ?: return@withContext
            // PRODUCTION PUBLICATION
        }
    }
    fun reachSsl() { _connectionState.value = ConnectionState.HandshakeComplete }
    fun lateHandshake() = _transport?.let { source ->
        withLiveTransport(source, ConnectionState.StartingTransport) {
            _connectionState.value = ConnectionState.HandshakeComplete
        }
    }
    // PRODUCTION ADVANCE
    // PRODUCTION APPLY
    // PRODUCTION DISCONNECT
    // PRODUCTION CANCEL_SETTINGS
    // PRODUCTION REACHED_SSL
    // PRODUCTION QUIT
    // PRODUCTION MANAGER_FOCUS_SUPPRESSION
    private fun doDisconnect(sendByeBye: Boolean,
        byeByeReason: com.andrerinas.openheadunit.aap.protocol.proto.Control.ByeByeReason =
            com.andrerinas.openheadunit.aap.protocol.proto.Control.ByeByeReason.USER_SELECTION,
        reason: DisconnectReason = DisconnectReason.CONNECTION_ENDED) {}
    fun nextConnection() {
        _transport?.aapAudio?.releaseAllFocus(); Handler.runAll()
        _transport = null; disconnectRequested = false; _connection = ProjectionConnection(); _connectionState.value = ConnectionState.Connected
    }
    fun close() { _transport?.aapAudio?.releaseAllFocus(); audioDecoder.stop(); Handler.runAll(); _scope.cancel() }
}

private object SessionStateIntent {
    const val STATE_CONNECTING=1; const val STATE_CONNECTED=2; const val STATE_PROJECTING=3; const val STATE_DISCONNECTED=4
    const val REASON_SETTINGS_RESTART=4; const val REASON_USER_EXIT=1; const val REASON_LINK_LOST=2; const val REASON_PHONE_LEFT=3
}
private object StationStandDown { fun onSessionLive(context: Any, held: Long?) {} }
private object Esp32RelaySession { fun shouldNotifyProjection(context: Any) = false; fun notifyProjection(up: Boolean) {} }
private class ObserverFixture(
    wireless: Boolean = false,
    loopback: Boolean = false,
    native: Boolean = true,
    strategy: NativeStrategy = NativeStrategy.WIFI_DIRECT,
    accepted: Any? = Any(),
    audioEnabled: Boolean = true,
) {
    private fun wifiLockHeldForMs(): Long? = null
    private class Connection(
        val isWirelessSession: Boolean,
        val isLoopbackSession: Boolean,
        var acceptedWirelessSession: Any?,
        audioEnabled: Boolean,

    ) {
        val connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected())
        private val transportLifecycleLock = Any()
        private val _connectionState get() = connectionState
        data class Config(val enabled: Boolean)
        data class Audio(val sessionConfig: Config)
        data class Output(val aapAudio: Audio)
        private val _transport = Output(Audio(Config(audioEnabled)))
        // PRODUCTION XYAUTO_SESSION
        val attemptUserRequested = false
        var isProjectionVideoFocusSuppressed = false
        val videoFocus = mutableListOf<com.andrerinas.openheadunit.aap.protocol.messages.VideoFocusEvent>()
        fun send(event: com.andrerinas.openheadunit.aap.protocol.messages.VideoFocusEvent) {
            videoFocus.add(event)
        }
    }
    private class Usb { var projectionHandshakeFailures=0; fun onHandshakeFailed() {} }
    private val commManager = Connection(wireless, loopback, accepted, audioEnabled)
    private class Wifi(val active: Any?)
    private val wifiLauncherManager = Wifi(if (native) WifiLauncherNative(strategy) else Any())
    private class Self { fun onConnectionEstablished() {}; fun onConnectionEnded(state: ConnectionState.Disconnected) {} }
    private val selfLauncherManager = Self()
    private class ReconnectTimer { fun onStateChanged() {} }
    private val automaticReconnect = ReconnectTimer()
    private val usbReconnect = ReconnectTimer()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val usbLauncherManager = Usb()
    private var hasEverConnected = false
    private var projectingSinceMs = 0L
    private var projectionRaisesThisSession = 0
    private var unprojectedEndsInARow = 0
    private var sessionEndedByHand = false
    private val packageName = "test"
    private val ACTION_REQUEST_NIGHT_MODE_UPDATE = "night"
    var resourcesHeld = false
    private fun onConnected() { resourcesHeld = true }
    private fun onDisconnected(state: ConnectionState.Disconnected) { resourcesHeld = false }
    private fun askOwedCarPlayWireless(state: ConnectionState.Disconnected) {}
    private fun emitSessionState(state: Int, reason: Int = 0) {}
    private fun quiesceWirelessForWiredSession() {}
    private fun quiesceCarPlayForAaConnect() {}
    private fun clearConnectionStagePeerName() {}
    private fun cancelProjectionRaiseDeadline() {}
    private fun raiseProjectionOrRunScreenless() {}
    private fun sendBroadcast(intent: Intent) {}
    private var isDestroying = false
    // PRODUCTION XYAUTO
    private fun maybeAutoResumePlaybackOnReconnect() {}
    val carModeCalls = mutableListOf<ConnectionState>()
    private fun syncCarMode(state: ConnectionState) { carModeCalls.add(state) }
    private fun stopDummyVpn(reason: DummyVpnPolicy.Reason) {}
    // Records each call the production observer makes; the hold's own rules are unit-tested.
    class HoldStub { val calls = mutableListOf<String>(); fun begin(peer: String?) { calls.add("begin") }; fun end(reason: String, afterSsl: Boolean?) { calls.add("end:$afterSsl") } }
    val handsFreeHold = HoldStub()
    private fun beginHandsFreeHold() { handsFreeHold.begin(null) }
    private fun endHandsFreeHold(reason: String, disconnectReachedSsl: Boolean? = null) { handsFreeHold.end(reason, disconnectReachedSsl) }
    fun start() { observeConnectionState() }
    fun connected() { transition(ConnectionState.Connected) }
    fun transition(state: ConnectionState) { commManager.connectionState.value = state }
    fun stopMediaPolicy() { isDestroying = true; refreshXyAutoMediaPolicy(commManager.connectionState.value) }
    fun replaceAccepted(connection: Any) { commManager.acceptedWirelessSession = connection }
    fun suppressVideo(value: Boolean) { commManager.isProjectionVideoFocusSuppressed = value }
    fun videoFocusEvents() = commManager.videoFocus.toList()
    fun disconnected() { commManager.connectionState.value = ConnectionState.Disconnected() }
    fun close() { serviceScope.cancel() }
    // PRODUCTION OBSERVER
}

/** The production observer must end the hold on Connecting and Disconnected, and begin it once SSL is up. */
private fun handsFreeHoldWiringRegression() {
    val observer = ObserverFixture(wireless = true)
    try {
        observer.start()
        val calls = observer.handsFreeHold.calls
        observer.transition(ConnectionState.Connecting)
        check(calls == listOf("end:null")) { "no end on Connecting, or it cleared the record: $calls" }
        observer.transition(ConnectionState.Connected)
        check(calls == listOf("end:null")) { "hold began before SSL: $calls" }
        observer.transition(ConnectionState.HandshakeComplete)
        check(calls == listOf("end:null", "begin")) { "no begin on HandshakeComplete: $calls" }
        observer.disconnected()
        check(calls == listOf("end:null", "begin", "end:false")) { "Disconnected without SSL must pass reachedSsl=false: $calls" }
        observer.transition(ConnectionState.Disconnected(reachedSsl = true))
        check(calls.last() == "end:true") { "Disconnected after SSL must pass reachedSsl=true: $calls" }
        observer.transition(ConnectionState.TransportStarted)
        check(calls.last() == "begin") { "no begin when HandshakeComplete is skipped: $calls" }
    } finally { observer.close() }
    println("PASS the observer begins the hands-free hold at SSL and ends it on Connecting and Disconnected")
}

/** Exercise the extracted production observer, including phases a conflated flow can skip. */
private fun scanControlObserverRegression() {
    val originalSdk = Build.VERSION.SDK_INT
    val liveStates = listOf(ConnectionState.Connected, ConnectionState.StartingTransport,
        ConnectionState.HandshakeComplete, ConnectionState.TransportStarted)
    try {
        for (sdk in listOf(26, 29, 30, 32, 33, 36)) {
            Build.VERSION.SDK_INT = sdk
            for (strategy in NativeStrategy.entries) {
                // A collector can first see any live phase, not necessarily Connected.
                for (firstLive in liveStates) {
                    val accepted = Any()
                    val observer = ObserverFixture(wireless = true, strategy = strategy, accepted = accepted)
                    WifiScanControl.calls.clear()
                    XyAutoMediaSession.calls.clear()
                    try {
                        observer.start()
                        check(WifiScanControl.calls.single() == WifiScanControl.Call(observer))
                        check(observer.carModeCalls.single() is ConnectionState.Disconnected) { "Car Mode sync skipped the initial state" }
                        observer.transition(firstLive)
                        val xyExpected = if (firstLive == ConnectionState.HandshakeComplete ||
                            firstLive == ConnectionState.TransportStarted) accepted else null
                        check(XyAutoMediaSession.calls.last() == XyAutoMediaSession.Call(observer, xyExpected))
                        check(WifiScanControl.calls.last() == WifiScanControl.Call(observer, accepted,
                            strategy == NativeStrategy.HOTSPOT)) { "scan start missing: SDK=$sdk phase=$firstLive" }
                        observer.disconnected()
                        check(observer.carModeCalls.last() is ConnectionState.Disconnected) { "Car Mode sync missed the end" }
                        check(XyAutoMediaSession.calls.last().session == null)
                        check(WifiScanControl.calls.last() == WifiScanControl.Call(observer))
                        val replacement = Any()
                        observer.replaceAccepted(replacement)
                        observer.transition(ConnectionState.TransportStarted)
                        check(XyAutoMediaSession.calls.last().session === replacement)
                        check(WifiScanControl.calls.last().connection === replacement) { "old connection identity reused" }
                        observer.transition(ConnectionState.Error("handshake failed"))
                        check(WifiScanControl.calls.last() == WifiScanControl.Call(observer))
                        check(WifiScanControl.calls.size == 5)
                    } finally { observer.close() }
                }
            }
        }
        Build.VERSION.SDK_INT = 33
        // Unsupported routes must release any old lease, never acquire a new one.
        val excluded = listOf(
            "USB" to ObserverFixture(wireless = false),
            "loopback" to ObserverFixture(wireless = true, loopback = true),
            "non-native" to ObserverFixture(wireless = true, native = false),
            "no accepted connection" to ObserverFixture(wireless = true, accepted = null),
        )
        for ((name, observer) in excluded) {
            WifiScanControl.calls.clear()
            XyAutoMediaSession.calls.clear()
            try {
                observer.start()
                observer.transition(ConnectionState.Connecting)
                liveStates.forEach(observer::transition)
                observer.disconnected()
                if (name != "non-native") check(XyAutoMediaSession.calls.all { it.session == null }) {
                    "XYAuto policy acquired for $name"
                }
                check(WifiScanControl.calls.size == 7)
                check(WifiScanControl.calls.all { it == WifiScanControl.Call(observer) }) { "scan control acquired for $name" }
            } finally { observer.close() }
        }
        val silent = ObserverFixture(wireless = true, audioEnabled = false)
        XyAutoMediaSession.calls.clear()
        try {
            silent.start(); liveStates.forEach(silent::transition)
            check(XyAutoMediaSession.calls.all { it.session == null }) {
                "Audio Sink disabled must preserve the phone's alternate Bluetooth audio route"
            }
        } finally { silent.close() }
        val retiring = ObserverFixture(wireless = true)
        XyAutoMediaSession.calls.clear()
        try {
            retiring.start(); retiring.transition(ConnectionState.TransportStarted)
            check(XyAutoMediaSession.calls.last().session != null)
            retiring.stopMediaPolicy()
            check(XyAutoMediaSession.calls.last().session == null)
        } finally { retiring.close() }
        Build.VERSION.SDK_INT = 25
        val legacy = ObserverFixture(wireless = true)
        WifiScanControl.calls.clear()
        try {
            legacy.start(); liveStates.forEach(legacy::transition); legacy.disconnected()
            check(WifiScanControl.calls.isEmpty()) { "scan API called below Android 8" }
        } finally { legacy.close() }
    } finally {
        Build.VERSION.SDK_INT = originalSdk
        WifiScanControl.calls.clear()
    }
    println("PASS scan observer: Direct/Hotspot, skipped live phases, disconnect/error, new connection identity, excluded routes and SDK gate")
}

internal fun audioLifecycleBoundaryRegression() {
    scanControlObserverRegression()
    handsFreeHoldWiringRegression()
    val suppressedObserver = ObserverFixture()
    try {
        suppressedObserver.start()
        suppressedObserver.suppressVideo(true)
        suppressedObserver.transition(ConnectionState.TransportStarted)
        check(suppressedObserver.videoFocusEvents().single().let { !it.gain && !it.unsolicited })
        suppressedObserver.disconnected()
        suppressedObserver.transition(ConnectionState.TransportStarted)
        check(suppressedObserver.videoFocusEvents().size == 2)
        suppressedObserver.suppressVideo(false)
        suppressedObserver.disconnected()
        suppressedObserver.transition(ConnectionState.TransportStarted)
        check(suppressedObserver.videoFocusEvents().size == 2)
    } finally { suppressedObserver.close() }
    println("PASS service observer reapplies video suppression on replacement transport without an Activity")
    Handler.reset()
    val focus = ConnectionFixture()
    try {
        focus.setProjectionVideoFocusSuppressed(true)
        focus.publish()
        check(focus.isProjectionVideoFocusSuppressed)
        focus.setProjectionVideoFocusSuppressed(false)
        check(!focus.isProjectionVideoFocusSuppressed)
        focus.setProjectionVideoFocusSuppressed(true)
        focus.nextConnection(); focus.publish()
        check(focus.isProjectionVideoFocusSuppressed)
        focus.setProjectionVideoFocusSuppressed(false)
        check(!focus.isProjectionVideoFocusSuppressed)
    } finally { focus.close(); Handler.reset() }
    println("PASS audio lifecycle fixture preserves projection focus suppression across transport publication and replacement")

    val observer = ObserverFixture()
    try {
        observer.start(); check(!observer.resourcesHeld)
        observer.connected(); check(observer.resourcesHeld)
        observer.disconnected(); check(!observer.resourcesHeld) { "first handshake resources survived disconnect" }
    } finally { observer.close() }
    println("PASS first Connected -> Disconnected cleans connection resources without a TransportStarted event")

    val fixture = ConnectionFixture()
    val captured = CountDownLatch(1); val publish = CountDownLatch(1)
    val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
    AapTransport.constructionHook = { captured.countDown(); check(publish.await(3, TimeUnit.SECONDS)) }
    val creator = Thread { try { fixture.publish() } catch (t: Throwable) { errors.add(t) } }
    val applying = Thread { try { fixture.applyAudioSettings() } catch (t: Throwable) { errors.add(t) } }
    try {
        creator.start(); check(captured.await(2, TimeUnit.SECONDS))
        fixture.settings.useAacAudio = true
        applying.start()
        val until = System.nanoTime() + 2_000_000_000L
        while (applying.state != Thread.State.BLOCKED && applying.isAlive && System.nanoTime() < until) Thread.sleep(1)
        check(applying.state == Thread.State.BLOCKED) { "settings apply escaped transport publication" }
        publish.countDown(); creator.join(3000); applying.join(3000)
        check(!creator.isAlive && !applying.isAlive && errors.isEmpty()) { errors.toString() }
        check(fixture.disconnected) { "saved AAC change was lost before publication" }
    } finally {
        publish.countDown(); creator.join(3000); applying.join(3000)
        AapTransport.constructionHook = null; fixture.close(); Handler.reset()
    }
    println("PASS settings save between snapshot capture and publication is serialized and requests renegotiation")

    val before = ConnectionFixture()
    try {
        before.settings.useAacAudio = true; before.applyAudioSettings(); before.publish()
        check(!before.disconnected && !before.audio.needsSessionRestart())
    } finally { before.close(); Handler.reset() }
    println("PASS settings saved before construction are captured by the next transport")

    for (honor in listOf(false, true)) {
        com.andrerinas.openheadunit.aap.AapService.killProcessOnDestroy = false
        val closing = ConnectionFixture(Settings().apply { killOnDisconnect = true })
        try {
            closing.publish(); closing.reachSsl(); val oldQuit = closing.quitCallback()
            closing.disconnect(isUserExit = false, honorKillOnDisconnect = honor)
            check(closing.lateHandshake() == false)
            oldQuit(false); oldQuit(false)
            check(closing.context.broadcasts.size == if (honor) 1 else 0)
            check(Handler.delayed.size == if (honor) 1 else 0)
            while (Handler.delayed.isNotEmpty()) Handler.delayed.poll().run()
            check(com.andrerinas.openheadunit.aap.AapService.killProcessOnDestroy == honor)
            closing.nextConnection(); closing.publish(); val fresh = closing.audio
            oldQuit(false)
            check(!closing.disconnected && closing.audio === fresh)
            check(closing.context.broadcasts.size == if (honor) 1 else 0)
        } finally { closing.close(); Handler.reset() }
    }
    val natural = ConnectionFixture(Settings().apply { killOnDisconnect = true })
    try {
        HotspotWifiOff.settled.clear()
        natural.publish(); natural.reachSsl(); val quit = natural.quitCallback(); quit(false); quit(false)
        check(natural.disconnected && natural.context.broadcasts.size == 1 && Handler.delayed.size == 1)
        check(HotspotWifiOff.settled == listOf("close on disconnect")) { "close: ${HotspotWifiOff.settled}" }
    } finally { natural.close(); Handler.reset() }
    val preSsl = ConnectionFixture(Settings().apply { killOnDisconnect = true })
    try {
        HotspotWifiOff.settled.clear()
        preSsl.publish(); val quit = preSsl.quitCallback(); quit(false)
        check(preSsl.disconnected && preSsl.context.broadcasts.isEmpty() && Handler.delayed.isEmpty())
        check(HotspotWifiOff.settled.isEmpty()) { "failed attempt moved Wi-Fi: ${HotspotWifiOff.settled}" }
    } finally { preSsl.close(); Handler.reset() }
    com.andrerinas.openheadunit.aap.AapService.killProcessOnDestroy = false
    println("PASS first disconnect owns app-exit policy; duplicate and retired quit callbacks cannot override it")
}
