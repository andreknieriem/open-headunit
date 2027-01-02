package selflaunch

import com.andrerinas.openheadunit.connection.bluetooth.xyauto.XyAutoMediaSession
import com.andrerinas.openheadunit.utils.CarLink

import com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl
import com.andrerinas.openheadunit.connection.wifi.modes.WifiLauncherNative
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

// This queue holds Main entry and resumed network waits independently of cancellation.
@OptIn(InternalCoroutinesApi::class)
class QueuedMain : MainCoroutineDispatcher(), Delay {
    override val immediate get() = this
    val tasks = ConcurrentLinkedQueue<Runnable>()
    private data class Timer(val at: Long, val run: Runnable)
    private val timers = mutableListOf<Timer>()
    private var now = 0L
    override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.add(block) }
    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val timer = Timer(now + timeMillis, Runnable { continuation.resume(Unit) })
        timers.add(timer)
        continuation.invokeOnCancellation { timers.remove(timer) }
    }
    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle {
        val timer = Timer(now + timeMillis, block)
        timers.add(timer)
        return object : DisposableHandle { override fun dispose() { timers.remove(timer) } }
    }
    fun advanceBy(ms: Long) {
        now += ms
        val due = timers.filter { it.at <= now }.sortedBy { it.at }
        timers.removeAll(due.toSet())
        due.forEach { it.run.run() }
    }
    fun runOne(): Boolean { val next = tasks.poll() ?: return false; next.run(); return true }
    fun drain() { while (runOne()) {} }
    fun awaitTask() { if (tasks.isEmpty()) advanceBy(checkNotNull(timers.minOfOrNull { it.at }) - now) }
}
class CommManager {
    val attemptUserRequested = false
    var isProjectionVideoFocusSuppressed = false
    val videoFocus = mutableListOf<com.andrerinas.openheadunit.aap.protocol.messages.VideoFocusEvent>()
    fun send(event: com.andrerinas.openheadunit.aap.protocol.messages.VideoFocusEvent) {
        videoFocus.add(event)
    }
    enum class DisconnectReason { CONNECTION_ENDED, SETTINGS_RESTART, PROJECTION_UNRAISED }
    // END_CAUSE
    class ProjectionConnection { enum class Type { USB, WIFI } }
    sealed class ConnectionState {
        // STATE
        object Connecting : ConnectionState()
        object Connected : ConnectionState()
        object StartingTransport : ConnectionState()
        object HandshakeComplete : ConnectionState()
        object TransportStarted : ConnectionState()
        class Error(val message: String) : ConnectionState() { override fun toString() = "Error(message=$message)" }
    }
    private val transportLifecycleLock = Any()
    private var settingsUsbRestartInFlight: ConnectionState.Disconnected? = null
    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected())
    val connectionState get() = _connectionState
    val isConnected get() = _connectionState.value.let {
        it === ConnectionState.Connected || it === ConnectionState.StartingTransport ||
            it === ConnectionState.HandshakeComplete || it === ConnectionState.TransportStarted
    }
    val isUsbSession = false
    var isWirelessSession = false
    var acceptedWirelessSession: Any? = null
    val acceptedWirelessAudioSession get() = acceptedWirelessSession
    var isLoopbackSession = false
    var reports = 0
    var metadata = "old"
    // CANCEL
    fun reportError(message: String, state: ConnectionState.Disconnected? = null) { reports++ }
    fun emitError(message: String) { reports++ }
    val disconnects = mutableListOf<Pair<Boolean, Boolean>>()
    fun disconnect(isUserExit: Boolean = true, honorKillOnDisconnect: Boolean = true) {
        disconnects.add(isUserExit to honorKillOnDisconnect)
        cancelPendingSettingsRestart()
    }
    var teardown: CompletableDeferred<Unit>? = null
    suspend fun awaitDisconnectComplete() { teardown?.await() }
}
class SelfLauncherManager(private val service: Service, private val wifiLauncherManager: WifiLauncherManager) {
    var isActive = false
    private var launchInFlight = false
    private var launchJob: Job? = null
    private var launchTimeoutJob: Job? = null
    private var launchConnected = false
    private var settingsLaunchOwner: CommManager.ConnectionState.Disconnected? = null
    private var retiredSettingsTerminal: CommManager.ConnectionState.Disconnected? = null
    private var selfModeVpnWatchdog: Job? = null
    private fun logAaCdmReads(service: Service) {}
    private fun installedPath(service: Service) = if (service.modern) SelfLaunchPath.HEADUNIT_SERVER else SelfLaunchPath.LEGACY
    private val VPN_TIMEOUT_MS = 120_000L
    // ADOPT_VPN
    fun stopDummyVpnWatchdog() { selfModeVpnWatchdog?.cancel(); selfModeVpnWatchdog = null }
    fun handleNeverConnect() { service.resolvePrompts++ }
    fun currentLaunch() = launchJob
    fun isLaunchInFlight() = launchInFlight
    fun clearLaunchInFlight() { launchInFlight = false }
    fun inFlight() = launchInFlight
    // START
    // STOP
    // ENDED
    // ESTABLISHED
    // STOP_CURRENT
}
class SelfLauncherServices(val aap: Service, val wifiLauncherManager: WifiLauncherManager,
                           val settingsRestart: CommManager.ConnectionState.Disconnected?) {
    val connectivityManager get() = aap.network
    val fakeNetwork = Any()
    val fakeWifiInfo = Any()
    // ALLOW_LAUNCH
}
open class SelfLauncher(val manager: SelfLauncherManager, val services: SelfLauncherServices) {
    open val name = "fixture"
    open suspend fun run(): Boolean { services.aap.fallbacks++; return false }
}
class SelfLauncherLegacy(manager: SelfLauncherManager, services: SelfLauncherServices) : SelfLauncher(manager, services) {
    // LEGACY_RUN
    // LEGACY_WAIT
}
class SelfLauncherV17_4(manager: SelfLauncherManager, services: SelfLauncherServices) : SelfLauncher(manager, services) {
    override suspend fun run(): Boolean { services.aap.directConnects++; services.aap.directLaunchHook?.invoke(); return true }
}
class SelfLauncherBroadcast(manager: SelfLauncherManager, services: SelfLauncherServices) : SelfLauncher(manager, services)
class SelfLauncherBTDiscovery(manager: SelfLauncherManager, services: SelfLauncherServices) : SelfLauncher(manager, services)

// Android effects are observable at the same calls made by production methods.
object App { fun provide(service: Service) = service }
object AppLog { fun i(s: String) {}; fun w(s: String) {}; fun w(s: String, e: Throwable) {}; fun w(tag: String, s: String) {}; fun e(s: String) {} }
object VpnControl {
    fun isVpnAvailable() = true
    fun isPrepared(service: Service) = service.vpnPrepared
    fun startVpn(service: Service, excludeSelf: Boolean) {
        service.vpnExcludeSelfRequests.add(excludeSelf)
        service.vpnCommands.add(service.vpnRequests.issue())
    }
}
class ConnectivityManager { var activeNetwork: Any? = null }
object Context { const val CONNECTIVITY_SERVICE = "connectivity" }
object Build { object VERSION { var SDK_INT = 23 }; object VERSION_CODES { const val M = 23 } }
const val AA_PACKAGE = "fixture.gearhead"
class Intent(var action: String? = null) {
    constructor(context: Service, target: Class<*>) : this()
    private val extras = mutableMapOf<String, Any>()
    fun setPackage(name: String) {}
    fun setClassName(pkg: String, name: String) {}
    fun addFlags(flags: Int) {}
    fun putExtra(key: String, value: Any) { extras[key] = value }
    fun getBooleanExtra(key: String, default: Boolean) = extras[key] as? Boolean ?: default
    fun getStringExtra(key: String) = extras[key] as? String
    companion object { const val FLAG_ACTIVITY_NEW_TASK = 1 }
}
object ContextCompat {
    fun startForegroundService(service: Service, intent: Intent) { service.homeCommands.add(intent) }
}
object HomeFragment { var forceSelfModeLaunch = false }
class Main(private val service: Service) {
    fun requestSelf() = forceSelfModeLaunch()
    // MAIN_COMMAND
}
class Home(private val service: Service) {
    private fun requireContext() = service
    fun requestSelf(needsVpn: Boolean) = startSelfModeInternal(needsVpn)
    // HOME_COMMAND
}
class FixtureMedia { var isActive = false; fun setMetadata(value: Any?) {} }
class WifiLauncherManual(manager: WifiLauncherManager)
enum class ArbiterOwner { USB, WIRELESS_STACK, MANUAL }
class ArbiterClaim(val owner: ArbiterOwner, val what: String)
object Looper { private val main = Any(); fun myLooper(): Any? = main; fun getMainLooper(): Any = main }
class WifiLauncherManager {
    var activeIsStarted = true
    private val generation = WirelessCleanupGeneration()
    fun cleanupTicket() = generation.capture()
    fun isCleanupCurrent(ticket: Any) = generation.isCurrent(ticket)
    var cancelledByUser = false
    fun noteRearm() { cancelledByUser = false; generation.advance() }
    var active: Any? = null
    var listenerStarts = 0
    var stops = 0
    val sharedServices get() = this
    fun startWirelessServer(launcher: Any) { listenerStarts++ }
    fun stopForUser() { stops++ }
    fun stop() { stops++ }
}
class UsbLauncherManager { fun checkAlreadyConnected(force: Boolean = false) {}; var projectionHandshakeFailures = 0; fun onHandshakeFailed() {}; fun isSwitchingToProjection() = false; fun stopForUser() {} }
enum class ConnectionStage { IDLE, USB_ATTACHED, USB_SWITCHING }
object ConnectionStageTracker {
    val stage = MutableStateFlow(ConnectionStage.IDLE)
    val holds = mutableListOf<Boolean>()
    fun holdWake(held: Boolean) { holds.add(held) }
    var endedAsks = 0
    fun noteWirelessAskEnded() { endedAsks++ }
    fun clear() {}
}
object SessionStateIntent {
    const val STATE_CONNECTING = 1; const val STATE_CONNECTED = 2; const val STATE_PROJECTING = 3; const val STATE_DISCONNECTED = 4
    const val REASON_SETTINGS_RESTART = 4; const val REASON_USER_EXIT = 1; const val REASON_LINK_LOST = 2; const val REASON_PHONE_LEFT = 3
}
object StationStandDown { fun onSessionLive(service: Any, held: Long?) {} }
object Esp32RelaySession { fun shouldNotifyProjection(service: Any) = false; fun notifyProjection(up: Boolean) {} }
object ToastUtils { fun showToast(context: Any, text: String, length: Int) {} }
object Toast { const val LENGTH_LONG = 1 }
object R { object string { const val failed_aa_not_installed = 1 } }
object SystemClock { fun elapsedRealtime() = 0L }
class Service(private var hasEverConnected: Boolean = true, val commManager: CommManager = CommManager()) : AutoCloseable {
    private class ReconnectTimer { fun onStateChanged() {} }
    private val automaticReconnect = ReconnectTimer()
    private val usbReconnect = ReconnectTimer()
    val main = QueuedMain()
    val serviceScope = CoroutineScope(SupervisorJob() + main)
    val wifiLauncherManager = WifiLauncherManager()
    val usbLauncherManager = UsbLauncherManager()
    val manager = SelfLauncherManager(this, wifiLauncherManager)
    val selfLauncherManager get() = manager
    private var projectingSinceMs = 0L
    private var projectionRaisesThisSession = 0
    private var unprojectedEndsInARow = 0
    private var sessionEndedByHand = false
    private val packageName = "fixture"
    fun getString(id: Int) = "fixture"
    private val ACTION_REQUEST_NIGHT_MODE_UPDATE = "night"
    var isDestroying = false
    var connectedCallbacks = 0
    var ordinaryDisconnects = 0
    fun startObserver() { observeConnectionState() }
    private fun onConnected() { connectedCallbacks++ }
    private fun onDisconnected(state: CommManager.ConnectionState.Disconnected) {
        if (!manager.isActive) ordinaryDisconnects++
    }
    private fun askOwedCarPlayWireless(state: CommManager.ConnectionState.Disconnected) {}
    private fun emitSessionState(state: Int, reason: Int = 0) {}
    private fun quiesceWirelessForWiredSession() {}
    private fun quiesceCarPlayForAaConnect() {}
    private fun clearConnectionStagePeerName() {}
    // Records each call the production observer makes; the hold's own rules are unit-tested.
    class HoldStub { val calls = mutableListOf<String>(); fun begin(peer: String?) { calls.add("begin") }; fun end(reason: String, afterSsl: Boolean?) { calls.add("end:$afterSsl") } }
    val handsFreeHold = HoldStub()
    private fun beginHandsFreeHold() { handsFreeHold.begin(null) }
    private fun endHandsFreeHold(reason: String, disconnectReachedSsl: Boolean? = null) { handsFreeHold.end(reason, disconnectReachedSsl) }
    private fun wifiLockHeldForMs(): Long? = null
    private fun cancelProjectionRaiseDeadline() {}
    private fun raiseProjectionOrRunScreenless() {}
    private fun sendBroadcast(intent: Intent) {}
    // XYAUTO
    private fun maybeAutoResumePlaybackOnReconnect() {}
    private fun syncCarMode(state: CommManager.ConnectionState) {}
    // SELF_END_POLICY
    // WAKE_ASKED
    val armAsks = mutableListOf<Boolean>()
    var cancelPokeCalls = 0
    var wirelessStarts = 0
    fun initWifiModeWithOptionalWait() { armAsks.add(wakeAsked) }
    var rearm: () -> Unit = {}
    fun startWirelessForSettings() { wirelessStarts++; rearm() }
    private fun commandPokeTarget(intent: Intent?): String? = intent?.getStringExtra(EXTRA_MAC)
    // STAND_DOWN
    var destroyIsUserStop = false
    private fun stopForegroundForShutdown() {}
    fun stopAction(intent: Intent?) {
        // STOP_HEAD
    }
    // GIVE_BACK
    fun startWirelessAction(intent: Intent?): Int {
        when (ACTION_START_WIRELESS) {
            // START_WIRELESS_ACTION
        }
        return START_STICKY
    }
    fun pokeAction(intent: Intent?): Int {
        when (ACTION_NATIVE_AA_POKE) {
            // POKE_HEAD
        }
        return START_STICKY
    }
    // OBSERVER
    val network = ConnectivityManager()
    var modern = false
    var activities = 0
    var directConnects = 0
    var directLaunchHook: (suspend () -> Unit)? = null
    var fallbacks = 0
    val homeCommands = mutableListOf<Intent>()
    internal val vpnRequests = DummyVpnStartRequests()
    val vpnCommands = mutableListOf<String>()
    var tunnel = false
    fun deliverVpn() { vpnCommands.toList().forEach { vpnRequests.runIfCurrent(it) { tunnel = true } }; vpnCommands.clear() }
    private fun safeMediaSessionCall(action: (FixtureMedia) -> Unit) { action(FixtureMedia()) }
    private fun updateMediaSessionState(connected: Boolean) {}
    private fun applyKeyLearnState() {}
    fun deliverHomeCommand() {
        val intent = homeCommands.removeAt(0)
        when (intent.action) {
            // START_ACTION
        }
    }
    var dummyVpnOwner: DummyVpnPolicy.Owner? = null
    var vpnPrepared = true
    val vpnExcludeSelfRequests = mutableListOf<Boolean>()
    var vpnReleases = 0
    var vpnStops = 0
    var liveVpnReleases = 0
    var resolvePrompts = 0
    var usbCheckPendingForSettings = false
    var bluetoothLaunchPendingForSettings = false
    var wirelessRearmPendingForSettings = false
    fun getSystemService(name: String): Any = network
    fun startActivity(intent: Intent) { activities++ }
    fun stopDummyVpn(reason: DummyVpnPolicy.Reason) {
        if (reason == DummyVpnPolicy.Reason.SELF_MODE_SESSION_LIVE) liveVpnReleases++ else vpnStops++
        if (DummyVpnPolicy.shouldStop(dummyVpnOwner, reason)) {
            vpnReleases++
            vpnRequests.stop { tunnel = false }
            dummyVpnOwner = null
            manager.stopDummyVpnWatchdog()
        }
    }
    fun cancelAction(intent: Intent? = null): Int {
        when (ACTION_CANCEL_WIRELESS) {
            // CANCEL_ACTION
        }
        return START_STICKY
    }
    fun save(): CommManager.ConnectionState.Disconnected {
        val saved = CommManager.ConnectionState.Disconnected(
            reason = CommManager.DisconnectReason.SETTINGS_RESTART,
            settingsRestartUntilMs = Long.MAX_VALUE)
        commManager.connectionState.value = saved
        return saved
    }
    override fun close() { serviceScope.cancel(); main.drain() }
    companion object {
        const val ACTION_START_SELF_MODE = "start-self"
        const val EXTRA_SELF_MODE_VPN = "needs-vpn"
        const val ACTION_CANCEL_WIRELESS = "cancel"
        const val ACTION_STOP_SERVICE = "stop"
        const val EXTRA_USB_ATTEMPT = "usb"
        const val START_STICKY = 1
        const val ACTION_START_WIRELESS = "start-wireless"
        const val ACTION_NATIVE_AA_POKE = "poke"
        const val EXTRA_BY_COMMAND = "by-command"
        const val EXTRA_MAC = "mac"
    }
}

fun sessionClearsWakeAsk() {
    for (formed in listOf(CommManager.ConnectionState.HandshakeComplete, CommManager.ConnectionState.TransportStarted)) {
        Service().use { s ->
            s.startObserver(); s.main.drain()
            s.wakeAsked = true
            s.commManager.connectionState.value = CommManager.ConnectionState.Connecting; s.main.drain()
            check(s.wakeAsked) { "an attempt cleared the ask before a session formed" }
            s.commManager.connectionState.value = formed; s.main.drain()
            check(!s.wakeAsked) { "the ask outlived the session at $formed" }
        }
    }
}
fun requestsSetTheAsk() {
    val seen = mutableListOf<String>()
    val lifts = mutableListOf<List<Boolean>>()
    fun service(block: (Service) -> Unit) = Service().use {
        ConnectionStageTracker.holds.clear()
        block(it); seen += it.wakeAsked.toString(); lifts += ConnectionStageTracker.holds.toList()
    }
    service { it.pokeAction(Intent(Service.ACTION_NATIVE_AA_POKE).apply { putExtra(Service.EXTRA_MAC, "A0") }) }   // WiFi tap or pick
    service { it.pokeAction(Intent(Service.ACTION_NATIVE_AA_POKE)) }                                                // module-route tap
    service { it.pokeAction(Intent(Service.ACTION_NATIVE_AA_POKE).apply { putExtra(Service.EXTRA_BY_COMMAND, true); putExtra(Service.EXTRA_MAC, "A0") }) }
    service { it.pokeAction(Intent(Service.ACTION_NATIVE_AA_POKE).apply { putExtra(Service.EXTRA_BY_COMMAND, true) }) } // names no phone: no ask
    service { it.startWirelessAction(Intent(Service.ACTION_START_WIRELESS).apply { putExtra(Service.EXTRA_BY_COMMAND, true) }) }
    service { it.startWirelessAction(Intent(Service.ACTION_START_WIRELESS)) }                                       // Settings Save: no ask
    check(seen == listOf("true", "true", "true", "false", "true", "false")) { "asks after tap, module tap, command poke, unnamed command, command start, Save: $seen" }
    val lifted = listOf(false)
    check(lifts == listOf(lifted, lifted, lifted, emptyList(), lifted, emptyList())) { "each ask lifts the held arm's display, nothing else does: $lifts" }
}
fun commandWakesTheArm() {
    fun pokes(byCommand: Boolean, started: Boolean = true, rebuilt: Boolean = false): Int = Service().use { s ->
        val arm = WifiLauncherNative(NativeStrategy.HOTSPOT)
        s.wifiLauncherManager.active = arm
        s.wifiLauncherManager.activeIsStarted = started
        if (rebuilt) s.rearm = { s.wifiLauncherManager.active = WifiLauncherNative(NativeStrategy.HOTSPOT) }
        s.startWirelessAction(Intent(Service.ACTION_START_WIRELESS).apply { if (byCommand) putExtra(Service.EXTRA_BY_COMMAND, true) })
        arm.handshakeManager!!.pokes
    }
    check(pokes(byCommand = true) == 1) { "the command left the started arm listening only" }
    check(pokes(byCommand = false) == 0) { "a Settings Save poked the phone" }
    check(pokes(byCommand = true, started = false) == 0) { "the command poked through a stopped arm" }
    check(pokes(byCommand = true, rebuilt = true) == 0) { "the command poked the replaced arm" }
}
fun cableAttemptEndsTheAsk() {
    Service().use { s ->
        s.wakeAsked = true // a WiFi tap whose phone never joined
        val ended = ConnectionStageTracker.endedAsks
        check(s.standDownWireless(ArbiterClaim(ArbiterOwner.USB, "USB switch of phone")))
        s.giveBack(wireless = true, usb = false) // the plug formed no session
        check(ConnectionStageTracker.endedAsks == ended + 1) { "the USB stand-down did not report the ended ask" }
        s.main.drain(); s.main.advanceBy(1500); s.main.drain()
        check(s.armAsks == listOf(false)) { "the give-back after a failed plug still carried the ask: ${s.armAsks}" }
    }
    Service().use { s ->
        s.wakeAsked = true
        val ended = ConnectionStageTracker.endedAsks
        s.standDownWireless(ArbiterClaim(ArbiterOwner.MANUAL, "a manual connect"))
        check(s.wakeAsked) { "a manual claim dropped the user's ask" }
        check(ConnectionStageTracker.endedAsks == ended) { "a manual claim reported an ended ask" }
    }
}
fun userStopEndsTheAsk() {
    Service().use { s ->
        val ended = ConnectionStageTracker.endedAsks
        s.stopAction(Intent(Service.ACTION_CANCEL_WIRELESS))
        check(ConnectionStageTracker.endedAsks == ended) { "another action reported an ended ask" }
        s.stopAction(Intent(Service.ACTION_STOP_SERVICE))
        check(ConnectionStageTracker.endedAsks == ended + 1) { "the user's Stop did not report the ended ask" }
    }
}
fun main() {
    requestsSetTheAsk()
    println("PASS: gh-1434 each request entry sets the wake ask")
    commandWakesTheArm()
    println("PASS: gh-1434 the start wireless command wakes the phone through a started arm")
    cableAttemptEndsTheAsk()
    println("PASS: gh-1434 a USB stand-down ends the wake ask")
    userStopEndsTheAsk()
    println("PASS: gh-1434 the user's Stop ends the wireless ask")
    sessionClearsWakeAsk()
    println("PASS: gh-1434 a session clears the wake ask")
    Service().use { s ->
        s.startObserver()
        val calls = s.handsFreeHold.calls
        s.commManager.connectionState.value = CommManager.ConnectionState.Connecting; s.main.drain()
        s.commManager.connectionState.value = CommManager.ConnectionState.HandshakeComplete; s.main.drain()
        s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected(); s.main.drain()
        check(calls == listOf("end:null", "begin", "end:false")) { "hold calls on Connecting, SSL, Disconnected: $calls" }
    }
    Service().use { s ->
        Main(s).requestSelf(); s.deliverHomeCommand(); s.main.drain()
        val originalJob = s.manager.currentLaunch()
        check(s.manager.inFlight() && s.wifiLauncherManager.listenerStarts == 1)
        check(s.vpnCommands.isEmpty() && s.activities == 0)
        Home(s).requestSelf(true); s.deliverHomeCommand()
        check(s.manager.currentLaunch() === originalJob)
        check(s.vpnExcludeSelfRequests == listOf(false))
        s.deliverVpn(); check(s.tunnel)
        s.network.activeNetwork = Any()
        s.main.advanceBy(100); s.main.drain()
        check(s.activities == 1 && s.wifiLauncherManager.listenerStarts == 1)
    }
    Service().use { s ->
        s.dummyVpnOwner = DummyVpnPolicy.Owner.SESSION
        VpnControl.startVpn(s, true)
        val oldRequest = s.vpnCommands.single()
        Home(s).requestSelf(true)
        check(s.vpnCommands.size == 1) { "Home must not start VPN before admission" }
        // Current old terminal cleanup wins before the service receives the Self command.
        s.stopDummyVpn(DummyVpnPolicy.Reason.SESSION_ENDED)
        s.deliverHomeCommand()
        check(s.dummyVpnOwner == DummyVpnPolicy.Owner.SELF_MODE)
        check(!s.vpnRequests.runIfCurrent(oldRequest) { error("old request survived cleanup") })
        s.deliverVpn()
        check(s.tunnel && s.vpnExcludeSelfRequests == listOf(true, false))
    }
    for (needsVpn in listOf(false, true)) Service().use { s ->
        s.commManager.connectionState.value = CommManager.ConnectionState.Connected
        Home(s).requestSelf(needsVpn); s.deliverHomeCommand()
        check(s.vpnCommands.isEmpty()) { "rejected launch requested VPN" }
    }
    Service().use { s ->
        s.modern = true
        Home(s).requestSelf(false); s.deliverHomeCommand()
        check(s.vpnCommands.isEmpty()) { "online/5277 launch gained an unrequested VPN" }
    }
    Service().use { s ->
        s.dummyVpnOwner = DummyVpnPolicy.Owner.SESSION
        s.manager.start()
        // Old terminal cleanup may already have preserved this newly accepted Self launch.
        // Cancelling before its queued body runs must still release the transferred VPN.
        check(s.dummyVpnOwner == DummyVpnPolicy.Owner.SELF_MODE)
        s.manager.stop()
        s.main.drain()
        check(s.dummyVpnOwner == null && s.vpnReleases == 1)
        check(s.activities == 0 && s.wifiLauncherManager.listenerStarts == 0)
    }
    for (prepared in listOf(true, false)) Service().use { s ->
        // The old Native session owns a VPN when a new Self launch overtakes its observer.
        s.modern = true
        s.vpnPrepared = prepared
        s.dummyVpnOwner = DummyVpnPolicy.Owner.SESSION
        s.manager.start()
        s.main.drain()
        check(s.dummyVpnOwner == DummyVpnPolicy.Owner.SELF_MODE)
        check(s.vpnExcludeSelfRequests == if (prepared) listOf(false) else emptyList<Boolean>())
        s.main.advanceBy(120_000L)
        s.main.drain()
        check(s.dummyVpnOwner == null && s.vpnReleases == 1) { "Self timeout left old SESSION VPN alive" }
    }
    Service().use { s ->
        s.modern = true
        s.dummyVpnOwner = DummyVpnPolicy.Owner.SESSION
        s.manager.start()
        s.main.drain()
        s.stopDummyVpn(DummyVpnPolicy.Reason.SELF_MODE_SESSION_LIVE)
        check(s.dummyVpnOwner == null && s.vpnReleases == 1)
    }
    val originalSdk = Build.VERSION.SDK_INT
    try {
        for (sdk in listOf(23, 33)) {
            Build.VERSION.SDK_INT = sdk
            WifiScanControl.calls.clear()
            XyAutoMediaSession.calls.clear()
            Service(false).use { s ->
                // A local socket is still Self even when a Native launcher remains selected.
                s.commManager.isWirelessSession = true
                s.commManager.isLoopbackSession = true
                s.commManager.acceptedWirelessSession = Any()
                s.wifiLauncherManager.active = WifiLauncherNative(NativeStrategy.HOTSPOT)
                s.startObserver(); s.main.drain()
                s.commManager.connectionState.value = CommManager.ConnectionState.TransportStarted
                s.main.drain()
                check(XyAutoMediaSession.calls.all { it.session == null }) { "Self loopback acquired XYAuto policy" }
                check(WifiScanControl.calls.size == if (sdk >= 26) 2 else 0)
                check(WifiScanControl.calls.all { it == WifiScanControl.Call(s) }) {
                    "Self loopback acquired wireless scan control"
                }
            }
        }
    } finally {
        Build.VERSION.SDK_INT = originalSdk
        WifiScanControl.calls.clear()
    }
    println("PASS Self observer excludes loopback scan control on Android 13 and skips it below Android 8")

    // A manual launch can connect before its launcher returns or after its deadline is
    // armed. Save at t=8 must not be timed out by that launch's t=10 deadline in either order.
    for (beforeReturn in listOf(false, true)) for (conflated in listOf(false, true)) Service().use { s ->
        s.modern = true
        fun arriveAndSave() {
            s.commManager.isLoopbackSession = true
            s.commManager.connectionState.value = CommManager.ConnectionState.Connected
            if (!conflated) s.manager.onConnectionEstablished()
            val saved = CommManager.ConnectionState.Disconnected(
                reason = CommManager.DisconnectReason.SETTINGS_RESTART, wasLoopbackSession = true,
                settingsRestartUntilMs = Long.MAX_VALUE)
            s.commManager.connectionState.value = saved
            s.commManager.isLoopbackSession = false
            s.manager.onConnectionEnded(saved)
        }
        if (beforeReturn) s.directLaunchHook = { arriveAndSave() }
        s.manager.start()
        s.main.drain()
        if (!beforeReturn) {
            s.main.advanceBy(8_000); s.main.drain()
            arriveAndSave(); s.main.drain()
        }
        s.main.advanceBy(SelfLaunchTimeoutPolicy.HEADUNIT_SERVER_DEADLINE_MS)
        s.main.drain()
        check(s.commManager.reports == 0 && s.resolvePrompts == 0 && s.manager.isActive)
        check(checkNotNull(s.manager.currentLaunch()).children.none())
    }
    println("PASS manual Self deadline stays retired across Save, including completion before timer publication")

    // A different route winning a manual Self launch must retire Self's audio policy too.
    Service().use { s ->
        s.modern = true
        s.manager.start(); s.main.drain()
        s.commManager.isLoopbackSession = false
        s.commManager.connectionState.value = CommManager.ConnectionState.Connected
        s.manager.onConnectionEstablished(); s.main.drain()
        check(!s.manager.isActive && s.manager.currentLaunch() == null && s.vpnStops == 0)
        s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected()
        s.main.advanceBy(SelfLaunchTimeoutPolicy.HEADUNIT_SERVER_DEADLINE_MS); s.main.drain()
        check(s.commManager.reports == 0 && s.resolvePrompts == 0)
    }
    // Process-scoped manager survives an Exit and a fresh service subscription.
    val sharedManager = CommManager()
    Service(false, sharedManager).use { old ->
        old.startObserver(); old.main.drain()
        sharedManager.connectionState.value = CommManager.ConnectionState.Disconnected(
            isUserExit = true, hadPhysicalConnection = true)
        old.main.drain()
        check(old.ordinaryDisconnects == 1)
    }
    for (newEndBeforeCollector in listOf(false, true)) {
        Service(false, sharedManager).use { fresh ->
            fresh.startObserver()
            if (!newEndBeforeCollector) {
                fresh.main.drain()
                check(fresh.ordinaryDisconnects == 0) { "old Exit replayed into new service" }
            }
            sharedManager.connectionState.value = CommManager.ConnectionState.Connecting
            sharedManager.connectionState.value = CommManager.ConnectionState.Disconnected(hadPhysicalConnection = true)
            fresh.main.drain()
            check(fresh.ordinaryDisconnects == 1) { "new end before collector startup was skipped" }
        }
    }

    // The first terminal snapshot must be sufficient even when StateFlow skips all live states.
    for (phase in listOf(null, CommManager.ConnectionState.Connected,
            CommManager.ConnectionState.StartingTransport, CommManager.ConnectionState.HandshakeComplete,
            CommManager.ConnectionState.TransportStarted)) {
        Service(false).use { s ->
            s.startObserver(); s.main.drain()
            check(s.ordinaryDisconnects == 0) // Initial replay is not an ended session.
            s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected()
            s.main.drain()
            check(s.ordinaryDisconnects == 0) // A failed physical open is not a first session.
            if (phase != null) { s.commManager.connectionState.value = phase; s.main.drain() }
            val ended = CommManager.ConnectionState.Disconnected(hadPhysicalConnection = true)
            s.commManager.connectionState.value = ended; s.main.drain()
            check(s.ordinaryDisconnects == 1) { "lost first disconnect after $phase" }
            s.commManager.connectionState.value = ended; s.main.drain()
            check(s.ordinaryDisconnects == 1) // Replaying the same instance adds no callback.
            s.commManager.connectionState.value = CommManager.ConnectionState.Connecting
            s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected(hadPhysicalConnection = true)
            s.main.drain()
            check(s.ordinaryDisconnects == 2) // Another fast session has its own terminal identity.
        }
    }

    // Cancel before Main has started either the legacy or direct launcher.
    for (modern in listOf(false, true)) Service().use { s ->
        s.modern = modern
        val saved = s.save()
        s.manager.start(saved)
        val job = checkNotNull(s.manager.currentLaunch())
        s.cancelAction()
        s.main.drain()
        check(job.isCancelled)
        check(s.wifiLauncherManager.listenerStarts == 0 && s.activities == 0 && s.directConnects == 0)
        check(s.dummyVpnOwner == null && !s.manager.isActive && !s.manager.inFlight())
        check(!saved.holdsSettingsWake(0))
    }
    // The pill's X on a USB attempt stays a user exit but must not close the app on kill-on-disconnect.
    Service().use { s ->
        s.cancelAction(Intent().apply { putExtra(Service.EXTRA_USB_ATTEMPT, true) })
        check(s.commManager.disconnects == listOf(true to false)) { "USB cancel disconnect: ${s.commManager.disconnects}" }
    }
    // Cancel while the actual legacy launcher is suspended in its network wait.
    Service().use { s ->
        s.manager.start(s.save())
        s.main.drain()
        check(s.wifiLauncherManager.listenerStarts == 1 && s.activities == 0)
        val job = checkNotNull(s.manager.currentLaunch())
        s.cancelAction()
        s.network.activeNetwork = Any()
        s.main.drain()
        check(job.isCancelled && s.activities == 0 && !s.manager.isActive)
    }
    // The actual legacy delay resumes after a different connection publishes its state.
    for (replacement in listOf(CommManager.ConnectionState.Connecting, CommManager.ConnectionState.Connected)) {
        Service().use { s ->
            s.manager.start(s.save())
            s.main.drain()
            check(s.wifiLauncherManager.listenerStarts == 1 && s.activities == 0)
            val old = checkNotNull(s.manager.currentLaunch())
            s.commManager.connectionState.value = replacement
            s.commManager.metadata = "new USB"
            s.network.activeNetwork = Any()
            s.main.awaitTask() // Resume the real delay, not an explicit cancellation.
            s.main.drain()
            check(old.isCancelled && s.activities == 0 && s.fallbacks == 0)
            check(s.commManager.connectionState.value === replacement && s.commManager.metadata == "new USB")
            check(!s.manager.isActive && !s.manager.inFlight())
            check(s.vpnStops == 0 && s.commManager.reports == 0 && s.resolvePrompts == 0)
        }
    }
    // An old ownership-loss cleanup queued on Main must not clear a replacement Self launch.
    Service().use { s ->
        s.manager.start(s.save())
        s.main.drain()
        s.commManager.connectionState.value = CommManager.ConnectionState.Connecting
        s.network.activeNetwork = Any()
        s.main.awaitTask()
        check(s.main.runOne()) // Legacy guard cancels old Job; its completion cleanup is still queued.
        s.manager.stop(wasConnected = true)
        s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected()
        s.manager.start()
        val replacement = checkNotNull(s.manager.currentLaunch())
        s.main.drain()
        check(s.manager.currentLaunch() === replacement && replacement.isActive && s.manager.isActive)
        check(s.activities == 1 && s.fallbacks == 0 && s.vpnStops == 0)
    }
    // Permission can already be revoked when a queued start finally runs.
    Service().use { s ->
        val saved = s.save()
        s.manager.start(saved)
        s.commManager.connectionState.value = CommManager.ConnectionState.Connected
        s.main.drain()
        check(s.activities == 0 && s.wifiLauncherManager.listenerStarts == 0)
        check(!s.manager.isActive && s.vpnStops == 0)
    }
    // A successfully sent legacy intent keeps its timeout bound to Save cancellation.
    Service().use { s ->
        s.network.activeNetwork = Any()
        s.manager.start(s.save())
        s.main.drain()
        check(s.activities == 1 && !s.manager.inFlight())
        val job = checkNotNull(s.manager.currentLaunch())
        check(job.isActive && job.children.count() == 1)
        s.cancelAction()
        s.main.drain()
        check(job.isCancelled && job.children.none())
        check(s.commManager.reports == 0 && s.resolvePrompts == 0 && !s.manager.isActive)
    }
    // Once the intent has been sent, a different connection can cross the old deadline.
    for (replacement in listOf(CommManager.ConnectionState.Connecting, CommManager.ConnectionState.Connected)) {
        Service().use { s ->
            s.network.activeNetwork = Any()
            s.manager.start(s.save())
            s.main.drain()
            check(s.activities == 1)
            val old = checkNotNull(s.manager.currentLaunch())
            s.commManager.connectionState.value = replacement
            s.commManager.metadata = "replacement IP"
            s.main.advanceBy(SelfLaunchTimeoutPolicy.LEGACY_DEADLINE_MS)
            s.main.drain()
            check(old.isCancelled && !s.manager.isActive && !s.manager.inFlight())
            check(s.commManager.connectionState.value === replacement && s.commManager.metadata == "replacement IP")
            check(s.vpnStops == 0 && s.commManager.reports == 0 && s.resolvePrompts == 0)
            s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected()
            check(!s.manager.isActive) // The service will take its ordinary reconnect branch.
        }
    }
    // A successful loopback connection keeps Self session state when Save's deadline ends.
    Service().use { s ->
        s.network.activeNetwork = Any()
        s.manager.start(s.save())
        s.main.drain()
        s.commManager.isLoopbackSession = true
        s.commManager.connectionState.value = CommManager.ConnectionState.Connected
        s.main.advanceBy(SelfLaunchTimeoutPolicy.LEGACY_DEADLINE_MS)
        s.main.drain()
        check(s.manager.isActive && s.commManager.isConnected && s.vpnStops == 0)
        check(s.commManager.reports == 0 && s.resolvePrompts == 0)
    }
    // The service's Connected callback retires the old Save before an early new disconnect.
    for (loopback in listOf(false, true)) Service().use { s ->
        s.network.activeNetwork = Any()
        s.manager.start(s.save())
        s.main.drain()
        s.commManager.isLoopbackSession = loopback
        s.commManager.connectionState.value = CommManager.ConnectionState.Connected
        s.manager.onConnectionEstablished()
        s.main.drain()
        check(s.manager.isActive == loopback && s.vpnStops == 0)
        check(s.commManager.reports == 0 && s.resolvePrompts == 0)
        if (!loopback) {
            s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected()
            check(!s.manager.isActive) // No stale Self branch before the old deadline either.
        }
        s.main.advanceBy(SelfLaunchTimeoutPolicy.LEGACY_DEADLINE_MS)
        s.main.drain()
        check(s.manager.isActive == loopback && s.resolvePrompts == 0)
    }
    // Real service collection is held while the producer advances past Connected. This models
    // the Activity/IO handshake publication at the StateFlow boundary, without Android UI doubles
    // pretending to execute the whole Activity. The host lifecycle runner covers the real handshake.
    for (observed in listOf(CommManager.ConnectionState.Connected, CommManager.ConnectionState.StartingTransport,
        CommManager.ConnectionState.HandshakeComplete, CommManager.ConnectionState.TransportStarted)) {
        for (loopback in listOf(false, true)) Service().use { s ->
            s.network.activeNetwork = Any()
            s.manager.start(s.save())
            s.main.drain()
            s.startObserver()
            s.main.drain()
            val baseline = s.ordinaryDisconnects
            s.commManager.isLoopbackSession = loopback
            s.commManager.connectionState.value = CommManager.ConnectionState.Connected
            s.commManager.connectionState.value = observed
            s.main.drain() // Only the latest phase reaches the actual extracted observer.
            check(s.connectedCallbacks == if (observed === CommManager.ConnectionState.Connected) 1 else 0)
            check(s.manager.isActive == loopback && s.vpnStops == 0)
            if (!loopback) {
                s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected()
                s.main.drain()
                check(s.ordinaryDisconnects == baseline + 1)
            }
            s.main.advanceBy(SelfLaunchTimeoutPolicy.LEGACY_DEADLINE_MS)
            s.main.drain()
            check(s.resolvePrompts == 0 && s.commManager.reports == 0)
        }
    }
    // A late live-state notification must not cancel a currently Connecting Save job.
    Service().use { s ->
        s.network.activeNetwork = Any()
        s.manager.start(s.save())
        s.main.drain()
        val job = checkNotNull(s.manager.currentLaunch())
        s.commManager.connectionState.value = CommManager.ConnectionState.Connecting
        s.manager.onConnectionEstablished()
        check(job.isActive && s.manager.isActive)
    }
    // Terminal state and the old deadline can both be queued before Main runs. Their order
    // must not change which session's disconnect policy is selected after socket cleanup.
    for (deadlineFirst in listOf(false, true)) for (loopback in listOf(false, true)) Service().use { s ->
        s.network.activeNetwork = Any()
        s.manager.start(s.save())
        s.main.drain()
        s.startObserver()
        s.main.drain()
        val before = s.ordinaryDisconnects
        if (deadlineFirst) s.main.advanceBy(SelfLaunchTimeoutPolicy.LEGACY_DEADLINE_MS)
        s.commManager.isLoopbackSession = loopback
        s.commManager.connectionState.value = CommManager.ConnectionState.Connected
        s.commManager.connectionState.value = CommManager.ConnectionState.StartingTransport
        s.commManager.connectionState.value = CommManager.ConnectionState.Error("handshake failed")
        s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected(wasLoopbackSession = loopback)
        s.commManager.isLoopbackSession = false // Physical cleanup finished before the collector.
        if (!deadlineFirst) s.main.advanceBy(SelfLaunchTimeoutPolicy.LEGACY_DEADLINE_MS)
        s.main.drain()
        check(s.connectedCallbacks == 0 && s.manager.isActive == loopback) {
            "terminal policy changed: deadlineFirst=$deadlineFirst, loopback=$loopback"
        }
        check(s.ordinaryDisconnects == before + if (loopback) 0 else 1)
        check(s.vpnStops == 0 && s.manager.currentLaunch() == null)
        check(s.resolvePrompts == 0 && s.commManager.reports == 0)
    }
    // IO can publish the replacement after obsolete deadline cleanup but before Main collects
    // the retired terminal. A manual IP connection does not create a new Self launch Job.
    for (liveObserved in listOf(false, true)) Service().use { s ->
        s.network.activeNetwork = Any()
        s.manager.start(s.save())
        s.main.drain()
        s.startObserver()
        s.main.drain()
        val before = s.ordinaryDisconnects
        s.main.advanceBy(SelfLaunchTimeoutPolicy.LEGACY_DEADLINE_MS)
        val retired = CommManager.ConnectionState.Disconnected(wasLoopbackSession = true)
        s.commManager.connectionState.value = retired
        s.commManager.isLoopbackSession = false
        check(s.main.runOne()) // Deadline, leaving the terminal collector queued.
        s.commManager.connectionState.value = CommManager.ConnectionState.Connecting
        s.commManager.connectionState.value = CommManager.ConnectionState.Connected
        if (liveObserved) s.main.drain()
        s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected()
        s.main.drain()
        check(!s.manager.isActive && s.ordinaryDisconnects == before + 1) {
            "retired Self policy leaked into next IP session: liveObserved=$liveObserved"
        }
        s.manager.onConnectionEnded(retired) // Superseded terminal callback stays inert.
        check(!s.manager.isActive && s.manager.currentLaunch() == null)
        check(s.resolvePrompts == 0 && s.vpnStops == 0)
    }
    // Explicit stop consumes pending policy; a new manual launch owns its own active flag.
    for (manual in listOf(false, true)) Service().use { s ->
        s.network.activeNetwork = Any()
        s.manager.start(s.save())
        s.main.drain()
        s.main.advanceBy(SelfLaunchTimeoutPolicy.LEGACY_DEADLINE_MS)
        val retired = CommManager.ConnectionState.Disconnected(wasLoopbackSession = !manual)
        s.commManager.connectionState.value = retired
        check(s.main.runOne())
        if (manual) s.manager.start() else s.manager.stop(wasConnected = true)
        val replacement = s.manager.currentLaunch()
        s.manager.onConnectionEnded(retired)
        s.main.drain()
        check(s.manager.isActive == manual && s.manager.currentLaunch() === replacement)
        if (manual) check(checkNotNull(replacement).isActive)
    }
    // Entry or cancellation cleanup can also precede terminal observation. Both must retain
    // the retired route without dispatching an obsolete Activity or stopping its VPN.
    for (cancelled in listOf(false, true)) for (loopback in listOf(false, true)) Service().use { s ->
        val saved = s.save()
        s.manager.start(saved)
        s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected(wasLoopbackSession = loopback)
        if (cancelled) saved.cancelSettingsRestart()
        s.startObserver()
        s.main.drain()
        check(s.manager.isActive == loopback && s.manager.currentLaunch() == null)
        check(s.activities == 0 && s.vpnStops == 0 && s.resolvePrompts == 0)
    }
    // A superseded terminal notification cannot retire a newer manual or Save launch.
    for (manual in listOf(false, true)) Service().use { s ->
        val old = s.save()
        s.manager.start(old)
        s.manager.stop(wasConnected = true)
        s.commManager.connectionState.value = CommManager.ConnectionState.Disconnected()
        val current = s.save()
        if (manual) s.manager.start() else s.manager.start(current)
        val job = checkNotNull(s.manager.currentLaunch())
        s.manager.onConnectionEnded(old)
        check(s.manager.currentLaunch() === job && job.isActive && s.manager.isActive)
    }
    // A second Save after an unobserved loopback session keeps the legacy relaunch route.
    Service().use { s ->
        s.network.activeNetwork = Any()
        s.manager.start(s.save())
        s.main.drain()
        val next = CommManager.ConnectionState.Disconnected(
            reason = CommManager.DisconnectReason.SETTINGS_RESTART, wasLoopbackSession = true)
        s.commManager.connectionState.value = next
        s.manager.onConnectionEnded(next)
        check(s.manager.isActive && s.manager.currentLaunch() == null)
        s.manager.start(next)
        s.main.drain()
        check(s.manager.isActive && s.activities == 2)
    }
    // A genuinely unanswered current Save still runs the existing failure UI at its deadline.
    Service().use { s ->
        s.network.activeNetwork = Any()
        s.manager.start(s.save())
        s.main.drain()
        s.main.advanceBy(SelfLaunchTimeoutPolicy.LEGACY_DEADLINE_MS)
        s.main.drain()
        check(!s.manager.isActive && s.commManager.reports == 1 && s.resolvePrompts == 1)
    }
    // Completion of an old cancelled launch must not retire a new manual launch.
    Service().use { s ->
        s.manager.start(s.save())
        val old = checkNotNull(s.manager.currentLaunch())
        s.manager.stop()
        s.network.activeNetwork = Any()
        s.manager.start()
        val replacement = checkNotNull(s.manager.currentLaunch())
        s.main.drain()
        check(old.isCancelled && replacement.isActive)
        check(s.manager.currentLaunch() === replacement && s.manager.isActive)
        check(s.activities == 1 && s.wifiLauncherManager.listenerStarts == 1)
    }
    // Revocation before binding cancels a lazy job without letting it enter.
    Service().use { s ->
        val saved = s.save()
        saved.cancelSettingsRestart()
        var entered = false
        val job = s.serviceScope.launch(start = CoroutineStart.LAZY) { entered = true }
        saved.trackSettingsLaunch(job)
        job.start()
        s.main.drain()
        check(job.isCancelled && !entered)
        s.manager.start(saved)
        check(s.manager.currentLaunch() == null && !s.manager.isActive)
    }
    // Actual Self start publishes its cleanup ownership before the queued launcher runs.
    Service().use { s ->
        val old = s.wifiLauncherManager.cleanupTicket()
        s.manager.start()
        check(!s.wifiLauncherManager.isCleanupCurrent(old))
    }
    // The actual service X action must not stop a same-instance re-arm after its await.
    for (rearmed in listOf(false, true)) Service().use { s ->
        s.commManager.connectionState.value = CommManager.ConnectionState.Connecting
        s.commManager.teardown = CompletableDeferred()
        s.cancelAction()
        s.main.drain()
        check(s.wifiLauncherManager.stops == 0)
        if (rearmed) s.wifiLauncherManager.noteRearm()
        s.commManager.teardown!!.complete(Unit)
        s.main.drain()
        check(s.wifiLauncherManager.stops == if (rearmed) 0 else 1)
    }
    Service().use { s ->
        s.commManager.connectionState.value = CommManager.ConnectionState.Connecting
        s.commManager.teardown = CompletableDeferred()
        s.cancelAction()
        s.main.drain()
        // Automatic socket progress is not an explicit replacement for the user's X.
        s.commManager.connectionState.value = CommManager.ConnectionState.Connected
        s.commManager.teardown!!.complete(Unit)
        s.main.drain()
        check(s.wifiLauncherManager.stops == 1)
    }
    // The physical live state can be conflated away while a manual legacy launch waits.
    // Execute the production service Self-end branch, not a flag-only test double.
    for (physical in listOf(false, true)) Service().use { s ->
        s.commManager.connectionState.value = CommManager.ConnectionState.Connecting
        s.manager.start(); s.main.drain()
        val first = checkNotNull(s.manager.currentLaunch())
        s.commManager.connectionState.value = CommManager.ConnectionState.Connected
        val ended = CommManager.ConnectionState.Disconnected(hadPhysicalConnection = physical)
        s.commManager.connectionState.value = ended
        s.manager.onConnectionEnded(ended)
        s.applySelfEndPolicy(ended)
        check(first.isCancelled == physical)
        check(s.wifiLauncherManager.stops == 0) { "in-flight wireless decision changed" }
        if (physical) {
            s.manager.start(); s.main.drain()
            s.network.activeNetwork = Any()
            s.main.advanceBy(100); s.main.drain()
            check(s.activities == 1) { "retired Self launch ran alongside its replacement" }
        }
    }
    println("PASS: real Self queued entry, legacy network wait, ownership takeover, stale permission, owned deadline and timeout takeover, conflated live/terminal delivery, replacement launch and bind-after-cancel")
}
