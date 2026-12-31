package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.wifi.direct.ScanStallPolicy
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOffPolicy.State
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOffPolicy.Step
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.BootCount
import com.andrerinas.openheadunit.utils.HotspotManager
import com.andrerinas.openheadunit.utils.OemAppManager
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.WifiStackRecovery
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns Wi-Fi off while our hotspot is up and back on when the route ends ([HotspotWifiOffPolicy]).
 * Its own scope: AapService cancels its scope in onDestroy, and a restore must outlive that.
 */
object HotspotWifiOff {

    private const val POLL_MS = 200L
    private const val JOINED = "joined"

    /** What the object touches, so a test can stand in for the radio. */
    internal open class Io {
        open fun settings(context: Context): Settings = App.provide(context).settings
        open fun wifiOn(app: Context): Boolean = try {
            (app.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled
        } catch (e: Exception) {
            true
        }
        open fun apUp(app: Context): Boolean = HotspotManager.isApUp(app) ||
            // The platform's state leaves out our own local hotspot.
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && LocalOnlyHotspotHost.processLedger.isUp())
        open fun now(): Long = SystemClock.elapsedRealtime()
        open suspend fun proveRoute(app: Context): OemAppManager.ExecutionBackend = WifiStackRecovery.proveRoute(app)
        open fun usbSession(app: Context): Boolean = App.provide(app).commManager.isUsbSession
        open suspend fun route(app: Context, reason: String): OemAppManager.ExecutionBackend =
            WifiStackRecovery.provenRoute(app, reason)
        open suspend fun setWifi(app: Context, on: Boolean, reason: String, unless: () -> Boolean) {
            WifiStackRecovery.setWifi(app, on, reason, unless)
        }
    }

    private var io = Io()
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var main: CoroutineDispatcher = Dispatchers.Main
    /** Puts the commands in order. */
    private var mutex = Mutex()
    /** Guards [generation], [exited] and the write of the mark, so no off command follows an exit. */
    private val gate = Any()
    private var generation = 0
    private var exited = false
    @Volatile private var state: State = State.Idle
    @Volatile private var commandAtMs: Long? = null
    private var readBackJob: Job? = null

    /** Forgets the memory state, as a new process does. */
    internal fun resetForTest(io: Io = Io(), dispatcher: CoroutineDispatcher = Dispatchers.IO, main: CoroutineDispatcher = Dispatchers.Main) {
        scope.cancel()
        this.io = io
        this.main = main
        scope = CoroutineScope(SupervisorJob() + dispatcher)
        mutex = Mutex()
        synchronized(gate) { exited = false }
        state = State.Idle
        commandAtMs = null
        readBackJob = null
    }

    /** Whether Wi-Fi is off because this app switched it off. */
    fun isMarked(context: Context): Boolean = try {
        io.settings(context).hotspotWifiOffByApp
    } catch (e: Exception) {
        false
    }

    /** Whether Wi-Fi may be off on purpose, by the app or by hand as the row asks. */
    fun offOnPurpose(context: Context): Boolean =
        isMarked(context) || try { wantsOff(io.settings(context)) } catch (e: Exception) { false }

    /** A hotspot bring-up: the route is in use again after a user exit. */
    fun onBringUp(context: Context) {
        synchronized(gate) { exited = false }
        // The route can be proven since the last run.
        locked(context) { _, _ -> if (state == State.StoodDown(HotspotWifiOffPolicy.Reason.NO_ROUTE)) state = State.Idle }
        // The new run owns Wi-Fi, so an earlier exit is owed nothing.
        try {
            val settings = io.settings(context)
            if (settings.hotspotWifiRestoreOwed && wantsOff(settings)) settings.hotspotWifiRestoreOwed = false
        } catch (e: Exception) {
            AppLog.w("HotspotWifiOff: ${e.message}")
        }
    }

    private fun current(asked: Int): Boolean = synchronized(gate) { !exited && asked == generation }

    fun onHotspotPublished(context: Context): Job {
        val asked = synchronized(gate) { generation }
        return locked(context) { app, settings ->
            if (!current(asked) || state != State.Idle) return@locked
            if (!wantsOff(settings) || Build.VERSION.SDK_INT < HotspotWifiOffPolicy.COMMAND_SDK) return@locked
            if (!io.wifiOn(app)) return@locked
            val route = io.route(app, "hotspot up")
            if (!current(asked)) return@locked
            val next = HotspotWifiOffPolicy.onPublished(
                state, true, Build.VERSION.SDK_INT, true, route != OemAppManager.ExecutionBackend.NONE
            )
            state = next.state
            when (next.step) {
                Step.SEND_OFF -> sendOff(app, settings, 1, route.name, asked)
                Step.NO_ROUTE -> AppLog.i(HotspotWifiOffPolicy.NO_ROUTE_LINE)
                else -> {}
            }
        }
    }

    /** A setup check found a route: a publish that stood down for the lack of one runs again. */
    fun onRouteProven(context: Context): Job = locked(context) { app, settings ->
        if (!HotspotWifiOffPolicy.retriesWithRoute(state, wantsOff(settings), io.apUp(app))) return@locked
        state = State.Idle
        onHotspotPublished(app)
    }

    fun onWifiEnabled(context: Context) = locked(context) { app, settings ->
        // Read again: the broadcast can be older than our own command.
        if (!io.wifiOn(app)) return@locked
        val next = HotspotWifiOffPolicy.onWifiEnabled(state)
        state = next.state
        if (next.step == Step.USER_ON) {
            settings.hotspotWifiOffByApp = false
            AppLog.i(HotspotWifiOffPolicy.USER_ON_LINE)
        } else if (next.step == Step.CLEAR_MARK && settings.hotspotWifiOffByApp && readsOnSteadily(app)) {
            settings.hotspotWifiOffByApp = false
        }
    }

    /** Whether the Wi-Fi join in progress is the one our own restore caused. */
    fun ignoresJoin(context: Context): Boolean = ownJoin(context) != null

    /** A join that ends after it began takes the stamp with it, so the next one is the user's. */
    fun onWifiLink(context: Context, connected: Boolean) {
        val (settings, stamp) = ownJoin(context) ?: return
        if (connected) {
            settings.hotspotWifiRestoreStamp = "${stamp[0]} ${stamp[1]} $JOINED"
        } else if (stamp.getOrNull(2) == JOINED) {
            settings.hotspotWifiRestoreStamp = null
        }
    }

    private fun ownJoin(context: Context): Pair<Settings, List<String>>? = try {
        val app = context.applicationContext ?: context
        val settings = io.settings(app)
        val stamp = settings.hotspotWifiRestoreStamp?.split(' ')
        val at = stamp?.getOrNull(1)?.toLongOrNull()
        if (at != null && HotspotWifiOffPolicy.isOwnJoin(io.now() - at, stamp[0] == "${BootCount.read(app)}")) {
            settings to stamp
        } else {
            null
        }
    } catch (e: Exception) {
        AppLog.w("HotspotWifiOff: ${e.message}")
        null
    }

    fun onHotspotLost(context: Context) {
        val since = commandAtMs?.let { io.now() - it }
        locked(context) { app, settings ->
            val next = HotspotWifiOffPolicy.onHotspotLost(state, since)
            if (next.step != Step.RESTORE) return@locked
            AppLog.w(HotspotWifiOffPolicy.HOTSPOT_LOST_LINE)
            readBackJob?.cancel()
            state = next.state
            if (settings.hotspotWifiOffByApp) restore(app, settings, "hotspot lost")
        }
    }

    /**
     * A settle point. Restores only what the app switched off, and resets the state where the policy
     * says so. [turnOffNow]: a Save turned the row on. No exit waits for the returned job: a process
     * that dies before the on command restores at its next start.
     */
    fun settle(context: Context, point: String, userExit: Boolean = false, turnOffNow: Boolean = false): Job {
        // On the caller's thread: older publish work is void, and a death from here on still restores.
        try {
            val settings = io.settings(context.applicationContext ?: context)
            synchronized(gate) {
                if (userExit || !wantsOff(settings)) generation++
                if (userExit) {
                    exited = true
                    if (settings.hotspotWifiOffByApp) settings.hotspotWifiRestoreOwed = true
                }
                if (turnOffNow) exited = false
            }
            // A close ends in System.exit, so the disk write does not wait behind the mutex.
            if (userExit) scope.launch { settings.flush() }
        } catch (e: Exception) {
            AppLog.w("HotspotWifiOff: ${e.message}")
        }
        return locked(context) { app, settings ->
            val wants = wantsOff(settings)
            val after = HotspotWifiOffPolicy.afterSettle(state, wants, userExit, rowTurnedOn = turnOffNow)
            if (after == State.Idle) {
                readBackJob?.cancel()
                commandAtMs = null
            }
            // Idle before the command, so our own enable does not read as the user's.
            state = after
            if (HotspotWifiOffPolicy.shouldRestore(settings.hotspotWifiOffByApp, wants, userExit)) {
                restore(app, settings, point)
            }
            if (turnOffNow && wants && io.apUp(app)) onHotspotPublished(app)
        }
    }

    /**
     * The scan banner's fix: the hotspot with Wi-Fi off. It runs in this scope, so a screen that goes
     * away during the root or ADB prompt cannot leave it half done. [done] is true when the user
     * now has to turn Wi-Fi off by hand.
     */
    fun switchFromScanStall(context: Context, done: (noRoute: Boolean) -> Unit) {
        val app = context.applicationContext ?: context
        val settings = io.settings(app)
        val useSystem = ScanStallPolicy.useSystemHotspotAfterRemedy(settings.nativeApStrategy, settings.useSystemHotspot)
        if (useSystem != settings.useSystemHotspot) settings.useSystemHotspot = useSystem
        if (settings.nativeApStrategy != NativeStrategy.HOTSPOT) settings.nativeApStrategy = NativeStrategy.HOTSPOT
        if (!settings.hotspotWifiOff) settings.hotspotWifiOff = true
        val asked = synchronized(gate) { generation }
        scope.launch(main) {
            val noRoute = Build.VERSION.SDK_INT < HotspotWifiOffPolicy.COMMAND_SDK ||
                io.proveRoute(app) == OemAppManager.ExecutionBackend.NONE
            // The prompt can take 30 s: an exit or a USB session in that time wins.
            val overtaken = synchronized(gate) { asked != generation } || io.usbSession(app)
            if (!overtaken) AapService.applyWirelessSettings(app, startWireless = true, turnWifiOffNow = true)
            done(noRoute && !overtaken)
        }
    }

    fun onServiceCreated(context: Context): Job {
        // Read now: the bring-up that follows in onCreate clears the flag.
        val owed = try { io.settings(context).hotspotWifiRestoreOwed } catch (e: Exception) { false }
        return locked(context) { app, settings -> resume(app, settings, owed) }
    }

    private suspend fun resume(app: Context, settings: Settings, owed: Boolean) {
        // An exit that did not finish its restore goes first.
        if (owed && settings.hotspotWifiOffByApp) {
            state = State.Idle
            restore(app, settings, "owed from the last exit")
            return
        }
        if (state != State.Idle) return
        val next = HotspotWifiOffPolicy.onProcessStart(
            settings.hotspotWifiOffByApp, wantsOff(settings), io.wifiOn(app)
        )
        state = next.state
        when (next.step) {
            Step.HOLD -> AppLog.i(HotspotWifiOffPolicy.HOLD_LINE)
            Step.CLEAR_MARK -> if (readsOnSteadily(app)) {
                settings.hotspotWifiOffByApp = false
            } else {
                state = State.Off
                AppLog.i(HotspotWifiOffPolicy.HOLD_LINE)
            }
            Step.RESTORE -> restore(app, settings, "app start")
            else -> {}
        }
    }

    fun wantsOff(settings: Settings): Boolean = HotspotWifiOffPolicy.wantsOff(
        settings.hotspotWifiOff,
        Build.VERSION.SDK_INT,
        // CarPlay only runs no hotspot, and its Wi-Fi Direct needs Wi-Fi.
        settings.showsWifi() && settings.showsAndroidAuto(),
        settings.wifiConnectionMode == WifiLauncherMode.NATIVE,
        settings.nativeApStrategy == NativeStrategy.HOTSPOT,
    )

    /** [delayMs] passes before the lock is taken. */
    private fun locked(context: Context, delayMs: Long = 0L, block: suspend (Context, Settings) -> Unit): Job {
        val app = context.applicationContext ?: context
        return scope.launch {
            try {
                delay(delayMs)
                mutex.withLock { block(app, io.settings(app)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w("HotspotWifiOff: ${e.message}")
            }
        }
    }

    private suspend fun sendOff(app: Context, settings: Settings, attempt: Int, route: String, asked: Int) {
        synchronized(gate) {
            if (!current(asked)) return
            // The mark first, so a process killed now still restores.
            settings.hotspotWifiOffByApp = true
            settings.hotspotWifiRestoreOwed = false
        }
        commandAtMs = io.now()
        AppLog.i(HotspotWifiOffPolicy.switchingOffLine(route, attempt))
        io.setWifi(app, false, "hotspot up") { !current(asked) }
        // A job of its own, so the wait does not hold the lock.
        readBackJob = locked(app, HotspotWifiOffPolicy.READ_BACK_MS) { context, fresh ->
            if (current(asked)) readBack(context, fresh, route, asked)
        }
    }

    private suspend fun readBack(app: Context, settings: Settings, route: String, asked: Int) {
        val next = HotspotWifiOffPolicy.onReadBack(state, io.wifiOn(app))
        state = next.state
        when (next.step) {
            Step.CONFIRMED -> AppLog.i(HotspotWifiOffPolicy.OFF_LINE)
            Step.SEND_OFF -> {
                AppLog.i(HotspotWifiOffPolicy.BACK_ON_BY_ITSELF_LINE)
                sendOff(app, settings, (next.state as State.Switching).attempt, route, asked)
            }
            Step.GIVE_UP -> {
                settings.hotspotWifiOffByApp = false
                AppLog.w(HotspotWifiOffPolicy.GIVE_UP_LINE)
            }
            else -> {}
        }
    }

    /**
     * Holds the lock. Sends the command even when Wi-Fi reads on, since an off command can still be
     * on its way. The mark stays when Wi-Fi does not come back, for the next settle point.
     */
    private suspend fun restore(app: Context, settings: Settings, point: String) {
        AppLog.i(HotspotWifiOffPolicy.restoringLine(point))
        // Before the command: the join it causes can reach a new process.
        settings.hotspotWifiRestoreStamp = "${BootCount.read(app)} ${io.now()}"
        io.setWifi(app, true, point) { false }
        if (readsOnSteadily(app)) {
            settings.hotspotWifiOffByApp = false
            settings.hotspotWifiRestoreOwed = false
            AppLog.i(HotspotWifiOffPolicy.RESTORED_LINE)
        } else {
            AppLog.w(HotspotWifiOffPolicy.RESTORE_FAILED_LINE)
        }
    }

    /** True once Wi-Fi has read on for a short unbroken time, so a late off command shows. */
    private suspend fun readsOnSteadily(app: Context): Boolean {
        val deadline = io.now() + HotspotWifiOffPolicy.RESTORE_WAIT_MS
        var since: Long? = null
        while (true) {
            val now = io.now()
            since = if (io.wifiOn(app)) since ?: now else null
            if (since != null && now - since >= HotspotWifiOffPolicy.STEADY_ON_MS) return true
            if (now >= deadline) return false
            delay(POLL_MS)
        }
    }
}
