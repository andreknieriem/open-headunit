package cleanup
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext

@OptIn(InternalCoroutinesApi::class)
class Queued : CoroutineDispatcher(), Delay {
    val queue = ConcurrentLinkedQueue<Runnable>()
    private class Timer(val at: Long, val resume: () -> Unit)
    private val timers = mutableListOf<Timer>()
    private var now = 0L
    override fun dispatch(context: CoroutineContext, block: Runnable) { queue.add(block) }
    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val timer = Timer(now + timeMillis) { continuation.resume(Unit) {} }
        timers.add(timer)
        continuation.invokeOnCancellation { timers.remove(timer) }
    }
    fun advanceBy(ms: Long) {
        now += ms
        val due = timers.filter { it.at <= now }.sortedBy { it.at }
        timers.removeAll(due.toSet()); due.forEach { it.resume() }
        drain()
    }
    fun drain() { while (true) (queue.poll() ?: return).run() }
}
class CommManager {
    sealed class ConnectionState {
        class Disconnected(val isUserExit: Boolean = true, val isClean: Boolean = false,
            val isSettingsRestart: Boolean = false, val holdsRecovery: Boolean = false,
            val hadPhysicalConnection: Boolean = true, val endedAttempt: Any? = null,
            val restartEndpoint: Pair<String, Int>? = null, val wasLoopbackSession: Boolean = false,
            val settingsRestartUntilMs: Long = 0L) : ConnectionState() {
            val settingsRetryOwner: Disconnected? = null
            var cancelled = false
            fun acceptsSettingsRestart(current: ConnectionState) = current === this && isSettingsRestart && !cancelled
            var wakeReleased = false
            fun releaseSettingsWake() { wakeReleased = true }
            var redialWaitStarted = false
            fun startServerRedialWait(nowMs: Long) { redialWaitStarted = true }
        }
        object Connecting : ConnectionState()
        object Connected : ConnectionState()
    }
    val connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected())
    // Production reads both under transportLifecycleLock; run.py exercises that method itself.
    var attempt: Any? = null
    fun rearmSnapshot(): Pair<ConnectionState.Disconnected?, Any?> {
        val terminal = connectionState.value as? ConnectionState.Disconnected
        return terminal to (if (terminal == null) attempt else null)
    }
    val isConnected get() = connectionState.value is ConnectionState.Connected
    var gate = CompletableDeferred<Unit>()
    suspend fun awaitDisconnectComplete() { gate.await() }
    val connects = mutableListOf<String>()
    suspend fun connect(ip: String, port: Int, expectedState: ConnectionState.Disconnected) { connects.add("$ip:$port") }
}
object SystemClock { fun elapsedRealtime() = 100L }
object android { object os { val SystemClock = cleanup.SystemClock } }
val logs = mutableListOf<String>()
val did = mutableListOf<String>()
object AppLog { fun i(s: String) { logs.add(s) }; fun w(s: String) {} }
object ConnectionStageTracker { var ends=0; fun endAttempt() { ends++ }; fun notePhoneLeft(t: Long) {} }
object GpsLocationService { fun intent(s: Service) = Unit }
object DummyVpnPolicy { enum class Reason { SESSION_ENDED } }
object ConnectionArbiter {
    var usbHasIt = false
    fun sessionEnded(wirelessAlreadyRearmed: Boolean, userExit: Boolean) {}
    fun refusesBackground(userRequested: Boolean) = usbHasIt
    fun tryRearmWireless(): Boolean { did.add("fallback"); return false }
}
object SessionEndGroupPolicy {
    enum class Action { STOP, KEEP_AND_REARM, NONE }
    fun decide(activeModeIsNative: Boolean,isUserExit: Boolean,rearmedAfterWiredSession: Boolean) =
        if (activeModeIsNative && isUserExit && !rearmedAfterWiredSession) Action.STOP else Action.NONE
    fun wakesPhoneAfterSessionEnd(clean: Boolean, hand: Boolean) = !clean && !hand
}
enum class WifiLauncherMode { NATIVE, AUTO }
enum class WifiLauncherStopSequence { LAST, BEFORE_HOTSPOT_DISABLE }
enum class HotspotExitAction { NONE, DISABLE, WARN_LEFT_UP, RELEASE_LOCAL }
object UserExitHotspotPolicy { var action=HotspotExitAction.NONE; fun onUserExit(a: Any,b: Any,c: Any,d: Any,e: Any,f: Boolean) = action }
object LocalHotspotPolicy { enum class Source { LOCAL_ONLY, SYSTEM }; fun source(sdkInt: Int, useSystemHotspot: Boolean) = Source.SYSTEM }
object Build { object VERSION { const val SDK_INT = 0 } }
enum class WiredRearm { NOW, ON_POWER_BACK, DROP }
object ExternalPowerDisconnectPolicy {
    fun standDownHolds(powerBack: Boolean, pluggedNow: Boolean) = !powerBack || !pluggedNow
    fun wiredRearm(holds: Boolean, endedByPower: Boolean) = WiredRearm.DROP
}
object ScreenPower { fun turnOff(s: Service) = true }
object HotspotRestartPolicy { enum class Result { RESTARTED, SKIPPED, FAILED } }
object HotspotManager { var result=HotspotRestartPolicy.Result.RESTARTED; fun restart(s: Service) = result }
object Esp32RelaySession { fun hasSavedEsp32Relay(context: Any) = false; fun notifyProjection(up: Boolean) {} }
class Settings {
    val wifiConnectionMode=WifiLauncherMode.NATIVE; val helperConnectionStrategy=0; val nativeApStrategy=0
    val autoEnableHotspot=false; val useSystemHotspot=false; var hotspotTeardownProvenUnsafe=false
    var lastConnectionType=""
    fun showsWifi() = true
    companion object { const val CONNECTION_TYPE_USB="usb"; const val CONNECTION_TYPE_NEARBY="nearby" }
}
open class WifiLauncher {
    open fun hasWifiDirect() = true
}
class NearbyManager { fun restartForSettings(untilMs: Long) { did.add("nearby") } }
class WifiLauncherHelper : WifiLauncher() {
    val nearbyManager: NearbyManager? = NearbyManager()
    fun refreshAfterSettingsRestart() { did.add("helper") }
}
class WifiLauncherNative : WifiLauncher() {
    val handshakeManager: WifiLauncherNative? = null
    val strategy="Direct"
    fun refreshAfterWake() {}
    fun noteSessionEnded(b: Boolean) {}
    fun onSessionSecured() {}
    fun rearmAfterSessionEnd(wakePhone: Boolean) { did.add("native") }
    fun noteUserExit() {}
}
class WifiManager(val service: Service) {
    private val cleanupGeneration=WirelessCleanupGeneration()
    var active: WifiLauncher? = WifiLauncherNative()
    var activeMode=WifiLauncherMode.NATIVE
    val isActive get() = active != null
    var cancelledByUser=false
    var stops=0
    val sharedServices=this
    val wifiDirectManager: WifiManager?=null
    fun cleanupTicket()=cleanupGeneration.capture()
    fun isCleanupCurrent(ticket: Any)=cleanupGeneration.isCurrent(ticket)
    // LAUNCHER_ARM
    fun stop(seq: WifiLauncherStopSequence?=null) { stops++; active=null }
    fun restartDiscovery() {}
}
class UnitManager {
    fun stop() {}; fun onSessionEnded() {}; fun setSwitchingToProjection(b: Boolean) {}
    fun restartForSettings(state: CommManager.ConnectionState.Disconnected) { did.add("usb") }
    fun awaitSettingsAttempt(state: CommManager.ConnectionState.Disconnected) {}
    fun hasSettingsAttempt(state: CommManager.ConnectionState.Disconnected) = false
    fun checkAlreadyConnected(force: Boolean) {}
}
class MediaSession { var isActive=true }
class ReconnectPlayback { var records=0; fun onDisconnected(b: Boolean?, now: Long, deliberate: Boolean) { records++ } }
class MediaNotification { fun cancel() {} }
object App { fun provide(s: Service)=s }
class VideoDecoder { var stops=0; fun stop(reason: String) { stops++ } }
class SelfManager {
    var isActive=false
    var launch: Any = Any()
    fun currentLaunch() = launch
    fun start(settingsRestart: CommManager.ConnectionState.Disconnected) { did.add("selfStart") }
    fun stopIfCurrent(launch: Any) {}
}
class Service {
    var hctParks=0
    private fun parkRetainedHct(onlyCompleted: Boolean) { hctParks++ }
    val main=Queued()
    val serviceScope=CoroutineScope(SupervisorJob()+main)
    val commManager=CommManager()
    val selfLauncherManager=SelfManager()
    val wifiLauncherManager=WifiManager(this)
    val settings=Settings()
    val videoDecoder=VideoDecoder()
    var sessionEndedByHand=false; var pendingStandDown: Any?=null; var pendingStandDownLabel: String?=null; var wirelessQuiescedForWiredSession=false
    var exitTeardownDone: CompletableDeferred<Unit>?=null
    var lastUncleanSessionEndAt=0L
    var exitTeardownState: CommManager.ConnectionState.Disconnected?=null
    val externalPowerLock=Any(); var externalPowerEndReached=false; var externalPowerBackWhileEnding=false
    var screenOffAfterStandDown=false; var externalPowerTurnedScreenOff=false; var powerEndsFinished=0
    val EXTERNAL_POWER_STAND_DOWN="external-power disconnect"
    fun finishExternalPowerEnd() { powerEndsFinished++ }
    var wiredRearmHeldForStandDown=false; var wiredRearmOwedToPowerBack=false
    fun isExternalPowerPresent()=false
    fun launchWiredSessionRearm() {}
    var isDestroying=false; var userExitedAA=false; var userExitCooldownUntil=0L
    val USER_EXIT_COOLDOWN_MS=5000L
    val usbLauncherManager=UnitManager(); val nightModeManager: UnitManager?=UnitManager(); val carKeysManager=UnitManager()
    var autoResumePlaybackJob: Job?=null; var carModeEnableJob: Job?=null; var mediaMetadataDecodeJob: Job?=null
    var lastAaMediaMetadata: Any?=null; var lastAaPlaybackPositionMs=0L; var lastAaPlaybackIsPlaying: Boolean?=null; var lastAaPlaybackPaused=false
    var cachedAaAlbumArtBitmap: Any?=null
    val reconnectPlayback=ReconnectPlayback(); val mediaNotification=MediaNotification()
    var gpsStops=0; var wifiReleases=0; var vpnStops=0; var reconnects=0; var deadlineCancels=0
    fun cancelProjectionRaiseDeadline() { deadlineCancels++ }
    fun cancelAllBtAutoDisconnects() {}
    fun releaseWifiLock() { wifiReleases++ }
    fun stopDummyVpn(r: DummyVpnPolicy.Reason) { vpnStops++ }
    fun stopService(intent: Unit) { gpsStops++ }
    fun updateNotification() {}
    fun applyPlaceholderMediaMetadata() {}
    fun safeMediaSessionCall(action: (MediaSession)->Unit) { action(MediaSession()) }
    fun updateMediaSessionState(active: Boolean) {}
    fun applyKeyLearnState() {}
    fun scheduleReconnectIfNeeded(state: CommManager.ConnectionState.Disconnected) { reconnects++ }
    var wirelessPausedForSettings=false
    fun initWifiModeWithOptionalWait() {}
    fun rearmWirelessAfterWiredSession(quiesced: Boolean, standDownPending: Boolean=false)=false
    // Launcher stops seen by each ask: an ask before the teardown could reuse a group that it removes.
    val owedAsks=mutableListOf<Int>()
    fun askOwedCarPlayWireless(state: CommManager.ConnectionState.Disconnected) { owedAsks.add(wifiLauncherManager.stops) }
    fun notifyEnd(state: CommManager.ConnectionState.Disconnected) { onDisconnected(state) }
    // CALLBACK
}
fun main() {
    // Explicit arm before observer: session resources still retire, new attempt state survives.
    Service().apply {
        val ended=commManager.connectionState.value as CommManager.ConnectionState.Disconnected
        wifiLauncherManager.noteRearm()
        notifyEnd(ended); commManager.gate.complete(Unit); main.drain()
        check(gpsStops==1 && wifiReleases==1 && hctParks==0)
        check(vpnStops==1 && deadlineCancels==1 && reconnects==0)
        check(!userExitedAA && userExitCooldownUntil==0L && wifiLauncherManager.stops==0)
        serviceScope.cancel()
    }
    Service().apply {
        val ended=commManager.connectionState.value as CommManager.ConnectionState.Disconnected
        wifiLauncherManager.noteRearm(); selfLauncherManager.isActive=true
        exitTeardownState=ended; exitTeardownDone=CompletableDeferred()
        notifyEnd(ended); main.drain()
        check(vpnStops==0 && !exitTeardownDone!!.isCompleted)
        commManager.gate.complete(Unit); main.drain()
        check(exitTeardownDone!!.isCompleted)
        serviceScope.cancel()
    }
    // Explicit arm after observer but before teardown: old asynchronous stop is discarded.
    Service().apply {
        val ended=commManager.connectionState.value as CommManager.ConnectionState.Disconnected
        notifyEnd(ended); main.drain(); wifiLauncherManager.noteRearm()
        commManager.gate.complete(Unit); main.drain()
        check(wifiLauncherManager.stops==0)
        serviceScope.cancel()
    }
    // A separate terminal event still performs normal policy and completes only its own waiter.
    Service().apply {
        wifiLauncherManager.noteRearm()
        val ended=CommManager.ConnectionState.Disconnected()
        commManager.connectionState.value=ended
        exitTeardownState=ended; exitTeardownDone=CompletableDeferred()
        notifyEnd(ended); main.drain()
        check(owedAsks.isEmpty()) { "wireless CarPlay asked before the teardown" }
        commManager.gate.complete(Unit); main.drain()
        check(owedAsks==listOf(1)) { "wireless CarPlay must be asked once, after the launcher stop: $owedAsks" }
        check(wifiLauncherManager.stops==1 && gpsStops==1 && userExitedAA && hctParks==1)
        check(exitTeardownDone!!.isCompleted)
        serviceScope.cancel()
    }
    // An old queued terminal must neither touch a new attempt's policy nor complete its Stop
    // waiter. The new state's onConnected follows on this same collector, so the old session's
    // own resources are released now rather than leaked until the new session ends.
    Service().apply {
        val old=commManager.connectionState.value as CommManager.ConnectionState.Disconnected
        exitTeardownState=CommManager.ConnectionState.Disconnected(); exitTeardownDone=CompletableDeferred()
        commManager.connectionState.value=CommManager.ConnectionState.Connected
        val stageEnds=ConnectionStageTracker.ends
        notifyEnd(old); main.drain()
        check(gpsStops==1 && wifiReleases==1 && deadlineCancels==1 && reconnectPlayback.records==1)
        check(vpnStops==0 && reconnects==0 && userExitCooldownUntil==0L && ConnectionStageTracker.ends==stageEnds)
        check(!exitTeardownDone!!.isCompleted)
        commManager.gate.complete(Unit); main.drain()
        check(!exitTeardownDone!!.isCompleted && wifiLauncherManager.stops==0 && videoDecoder.stops==0)
        check(owedAsks.size==1) { "a superseded end must ask for wireless CarPlay once: $owedAsks" }
        serviceScope.cancel()
    }
    // Self is admitted while an earlier attempt is still Connecting (isConnected is false). That
    // attempt's failure is created after the arm and must not end the new launch: no VPN stop,
    // Self clear (scheduleReconnectIfNeeded's Self branch), cooldown, stage end or deferred stop.
    for (userExit in listOf(false, true)) Service().apply {
        val attempt=Any()
        commManager.attempt=attempt; commManager.connectionState.value=CommManager.ConnectionState.Connecting
        selfLauncherManager.isActive=true; wifiLauncherManager.noteRearm()
        val failed=CommManager.ConnectionState.Disconnected(isUserExit=userExit, hadPhysicalConnection=false, endedAttempt=attempt)
        commManager.attempt=null; commManager.connectionState.value=failed
        val stageEnds=ConnectionStageTracker.ends
        notifyEnd(failed); commManager.gate.complete(Unit); main.drain()
        check(vpnStops==0 && reconnects==0 && selfLauncherManager.isActive) { "old Connecting end cleared new Self" }
        check(!userExitedAA && userExitCooldownUntil==0L && ConnectionStageTracker.ends==stageEnds)
        check(wifiLauncherManager.stops==0 && videoDecoder.stops==0)
        check(gpsStops==1 && wifiReleases==1)
        // Self's own later attempt is not fenced and ends with the ordinary policy.
        val own=Any()
        commManager.attempt=own; commManager.connectionState.value=CommManager.ConnectionState.Connecting
        val selfEnd=CommManager.ConnectionState.Disconnected(isUserExit=false, endedAttempt=own)
        commManager.attempt=null; commManager.connectionState.value=selfEnd
        notifyEnd(selfEnd); main.drain()
        check(vpnStops==1 && reconnects==1)
        serviceScope.cancel()
    }
    // The same Connecting attempt reaching a physical connection after the arm superseded it.
    Service().apply {
        val attempt=Any()
        commManager.attempt=attempt; commManager.connectionState.value=CommManager.ConnectionState.Connecting
        selfLauncherManager.isActive=true; wifiLauncherManager.noteRearm()
        val ended=CommManager.ConnectionState.Disconnected(isUserExit=false, hadPhysicalConnection=true, endedAttempt=attempt)
        commManager.attempt=null; commManager.connectionState.value=ended
        notifyEnd(ended); commManager.gate.complete(Unit); main.drain()
        check(vpnStops==1 && reconnects==1)
        serviceScope.cancel()
    }
    // Bluetooth stand-down belongs to the ended session. A socket that only publishes a newer
    // state, before or during teardown, does not withdraw it; a launcher arm since then does.
    for (supersededAtCallback in listOf(true, false)) for (armed in listOf(false, true)) Service().apply {
        val ended=CommManager.ConnectionState.Disconnected(isUserExit=true)
        commManager.connectionState.value=ended
        pendingStandDown=wifiLauncherManager.cleanupTicket(); pendingStandDownLabel="Bluetooth auto-disconnect"
        if (supersededAtCallback) commManager.connectionState.value=CommManager.ConnectionState.Connecting
        notifyEnd(ended); main.drain()
        check(pendingStandDown==null && pendingStandDownLabel==null && gpsStops==1 && wifiReleases==1 && reconnectPlayback.records==1)
        check(wifiLauncherManager.stops==0) // Not before CommManager finishes ByeBye/close.
        if (!supersededAtCallback) commManager.connectionState.value=CommManager.ConnectionState.Connecting
        if (armed) {
            wifiLauncherManager.noteRearm()
            userExitedAA = false // Explicit Start clears the exit hold before re-arming.
        }
        commManager.gate.complete(Unit); main.drain()
        check(wifiLauncherManager.stops==(if (armed) 0 else 1) && userExitedAA==!armed) {
            "stand-down supersededAtCallback=$supersededAtCallback armed=$armed"
        }
        serviceScope.cancel()
    }
    // The original BT terminal may never reach this callback (first failed open or
    // StateFlow conflation). Explicit rearm revokes that pending intent before any new end.
    for (rearmed in listOf(false, true)) Service().apply {
        commManager.connectionState.value=CommManager.ConnectionState.Connecting
        pendingStandDown=wifiLauncherManager.cleanupTicket(); pendingStandDownLabel="Bluetooth auto-disconnect"
        val skipped=CommManager.ConnectionState.Disconnected(hadPhysicalConnection=false)
        commManager.connectionState.value=skipped
        if (rearmed) wifiLauncherManager.noteRearm()
        commManager.connectionState.value=CommManager.ConnectionState.Connected
        val ended=CommManager.ConnectionState.Disconnected(isUserExit=false)
        commManager.connectionState.value=ended
        notifyEnd(ended); commManager.gate.complete(Unit); main.drain()
        check(pendingStandDown==null && pendingStandDownLabel==null)
        check(wifiLauncherManager.stops==(if (rearmed) 0 else 1))
        check(userExitedAA==!rearmed)
        serviceScope.cancel()
    }
    // A Save dials a saved server only after the phone had time to end the old session.
    fun saved(loopback: Boolean = false, endpoint: Pair<String, Int>? = "host" to 5277) =
        CommManager.ConnectionState.Disconnected(isUserExit=false, isSettingsRestart=true, restartEndpoint=endpoint,
            wasLoopbackSession=loopback, settingsRestartUntilMs=30_100L)
    fun Service.end(ended: CommManager.ConnectionState.Disconnected) {
        did.clear(); logs.clear(); ConnectionArbiter.usbHasIt=false
        commManager.connectionState.value=ended
        notifyEnd(ended); commManager.gate.complete(Unit); main.drain()
    }
    for (loopback in listOf(false, true)) Service().apply {
        val route=if (loopback) "Self" else "Server"
        val state=saved(loopback)
        end(state)
        check(state.redialWaitStarted) { "$route did not restart the hold with its wait" }
        main.advanceBy(2_999L)
        check(!state.wakeReleased) { "$route let discovery in during the wait" }
        check(commManager.connects.isEmpty()) { "$route dialled before the wait ended" }
        main.advanceBy(1L)
        check(commManager.connects==listOf("host:5277")) { "$route ${commManager.connects}" }
        check(state.wakeReleased) { "$route keeps discovery off after its dial" }
        check("SettingsRestart: route=$route dial=run waited=3000ms" in logs) { "$logs" }
        main.advanceBy(30_000L)
        check(commManager.connects.size==1) { "$route dialled twice" }
        serviceScope.cancel()
    }
    for (change in listOf("exit", "newer", "usb", "destroy", "self")) Service().apply {
        val state=saved()
        end(state)
        main.advanceBy(1_000L)
        when (change) {
            "exit" -> state.cancelled=true
            "newer" -> commManager.connectionState.value=CommManager.ConnectionState.Connecting
            "usb" -> ConnectionArbiter.usbHasIt=true
            "destroy" -> isDestroying=true
            "self" -> selfLauncherManager.launch=Any()
        }
        main.advanceBy(2_000L)
        check(commManager.connects.isEmpty()) { "$change did not stop the dial" }
        if (change=="usb") check(state.wakeReleased) { "a USB hold keeps discovery off" }
        main.advanceBy(30_000L)
        // A USB hold leaves the Save current, so its fallback must still ask.
        check(commManager.connects.isEmpty() && did==(if (change=="usb") listOf("fallback") else emptyList())) { "$change $did" }
        serviceScope.cancel()
    }
    // Every other route starts at once.
    for (route in listOf("usb", "nearby", "native", "selfStart", "helper")) Service().apply {
        when (route) {
            "usb" -> settings.lastConnectionType=Settings.CONNECTION_TYPE_USB
            "nearby" -> { settings.lastConnectionType=Settings.CONNECTION_TYPE_NEARBY; wifiLauncherManager.active=WifiLauncherHelper() }
            "helper" -> { wifiLauncherManager.activeMode=WifiLauncherMode.AUTO; wifiLauncherManager.active=WifiLauncherHelper() }
        }
        end(saved(loopback=route=="selfStart", endpoint=null))
        check(did==listOf(route) && commManager.connects.isEmpty()) { "$route did not start at once: $did" }
        serviceScope.cancel()
    }
    ConnectionArbiter.usbHasIt=false
    println("PASS actual Save restart: a saved server is dialled once after the wait, a change in the wait stops it, other routes do not wait")
    // A pending deferred Car Mode enable job must be cancelled immediately when the session ends.
    Service().apply {
        val pendingCarMode = serviceScope.launch { CompletableDeferred<Unit>().await() }
        main.drain()
        check(pendingCarMode.isActive)
        carModeEnableJob = pendingCarMode
        val ended = commManager.connectionState.value as CommManager.ConnectionState.Disconnected
        notifyEnd(ended); commManager.gate.complete(Unit); main.drain()
        check(pendingCarMode.isCancelled && carModeEnableJob == null) {
            "onDisconnected left carModeEnableJob running"
        }
        serviceScope.cancel()
    }
    println("PASS actual disconnect callback: stale policy vs session resources, rearm across await, separate terminal and captured Stop waiter")
    println("PASS actual disconnect callback: Connecting attempt older than Self arm, superseded resource release, Bluetooth stand-down ownership, carModeEnableJob cancel")
    // Only a restart that failed marks the unit. A hotspot left alone says nothing about it.
    UserExitHotspotPolicy.action=HotspotExitAction.DISABLE
    for (result in HotspotRestartPolicy.Result.values()) Service().apply {
        HotspotManager.result=result
        wifiLauncherManager.active=null
        val ended=CommManager.ConnectionState.Disconnected(isUserExit=true)
        commManager.connectionState.value=ended
        notifyEnd(ended); commManager.gate.complete(Unit); main.drain()
        // The restart runs on Dispatchers.IO and resumes on this queue.
        runBlocking { withTimeout(5000) { while (serviceScope.coroutineContext[Job]!!.children.any()) { main.drain(); delay(5) } } }
        check(settings.hotspotTeardownProvenUnsafe==(result==HotspotRestartPolicy.Result.FAILED)) { "hotspot restart $result" }
        serviceScope.cancel()
    }
    UserExitHotspotPolicy.action=HotspotExitAction.NONE
    println("PASS actual disconnect callback: only a failed hotspot restart marks the unit unsafe")
}
