package com.andrerinas.openheadunit.utils

import android.content.Context
import android.content.Intent
import android.os.Build
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.connection.wifi.direct.P2pStackWedgePolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOff
import com.andrerinas.openheadunit.utils.adb.AdbManager
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext

/**
 * Restarts WiFi to free a wedged WiFi Direct stack ([P2pStackWedgePolicy]). Android 10+ refuses
 * `setWifiEnabled` to apps, so this uses [OemAppManager]'s routes: root, or this unit's own ADB.
 * With neither, [wifiPanelIntent] is the one-tap fallback.
 */
object WifiStackRecovery {

    /** A user has to read the prompt and press Allow, and adbd drops an answer that comes late. */
    const val APPROVAL_WAIT_MS = 30_000L

    /** What a setup check touches, so a test can watch the wait and stand in for the unit. */
    internal open class Probe {
        open fun settings(context: Context): Settings = App.provide(context).settings
        open suspend fun root(): Boolean = requestRoot()
        open suspend fun backend(): OemAppManager.ExecutionBackend = availableRoute()
        /** A reference, so no adapter can lose the wait on the way. */
        open val adb: suspend (Context, String, Int, Long) -> Pair<Int, String> = AdbManager::exec
    }

    private var probe = Probe()
    /** Lives as long as the process, so a screen that closes cannot lose a late Allow. */
    private var proofScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var proof: Deferred<OemAppManager.ExecutionBackend>? = null

    internal fun resetForTest(probe: Probe = Probe(), dispatcher: CoroutineDispatcher = Dispatchers.IO) {
        proofScope.cancel()
        this.probe = probe
        proofScope = CoroutineScope(SupervisorJob() + dispatcher)
        proof = null
    }

    /** Which route a restart would take right now, without prompting for anything. */
    suspend fun availableRoute(): OemAppManager.ExecutionBackend = OemAppManager.checkAvailableBackend()

    /**
     * Ask for root once, so the prompt appears while the user is setting this up rather than on
     * the road. Returns true if root is now granted. Safe to call when it already is.
     */
    suspend fun requestRoot(): Boolean = withContext(Dispatchers.IO) {
        if (!LibsuAvailability.usable()) return@withContext false
        try {
            Shell.getShell()
            Shell.isAppGrantedRoot() == true
        } catch (e: Exception) {
            AppLog.w("WifiStackRecovery: root request failed: ${e.message}")
            false
        }
    }

    /**
     * Run one harmless command over local ADB, so an unpaired key raises "Allow USB debugging?" now,
     * at the settings screen, and not at the first automatic restart. True if the command ran.
     */
    suspend fun verifyAdb(context: Context): Boolean {
        return try {
            val (code, out) = probe.adb(context, "echo ok", AdbManager.DEFAULT_PORT, APPROVAL_WAIT_MS)
            code == 0 && out.contains("ok")
        } catch (e: Exception) {
            AppLog.w("WifiStackRecovery: ADB check failed: ${e.message}")
            false
        }
    }

    /**
     * The route a radio command may use now, or [OemAppManager.ExecutionBackend.NONE] and why.
     * [automatic] is true when no user is looking: then only a route already proven at setup counts.
     */
    private suspend fun usableRoute(
        context: Context,
        reason: String,
        automatic: Boolean,
    ): Pair<OemAppManager.ExecutionBackend, String> {
        var route = availableRoute()
        // A fresh process has not opened a root shell yet, so libsu cannot say root is granted
        // until it asks - and asking raises the superuser prompt when no grant is saved. So only
        // ask when the user already granted it from the settings switch; the superuser app then
        // answers from its saved policy without showing anything.
        val rootGrantedBefore = try { App.provide(context).settings.wifiRestartRootGranted } catch (e: Exception) { false }
        if (route != OemAppManager.ExecutionBackend.ROOT && rootGrantedBefore &&
            LibsuAvailability.usable() && Shell.isAppGrantedRoot() == null) {
            if (requestRoot()) {
                route = OemAppManager.ExecutionBackend.ROOT
            } else if (automatic) {
                // The grant was revoked or expired. Forget it, so no later command opens a shell and
                // puts the superuser prompt in front of a driver again.
                try { App.provide(context).settings.wifiRestartRootGranted = false } catch (e: Exception) { }
                AppLog.w("WifiStackRecovery: root is no longer granted; automatic commands will not ask for it again.")
            }
        }
        if (route == OemAppManager.ExecutionBackend.NONE) {
            AppLog.w("WifiStackRecovery: cannot switch WiFi ($reason): no root and no local ADB.")
            return route to "no root and no local ADB"
        }
        val adbVerified = try { App.provide(context).settings.wifiRestartAdbVerified } catch (e: Exception) { false }
        if (automatic && !P2pStackWedgePolicy.mayRestartAutomatically(
                viaRoot = route == OemAppManager.ExecutionBackend.ROOT,
                viaAdb = route == OemAppManager.ExecutionBackend.ADB,
                adbVerified = adbVerified,
            )
        ) {
            AppLog.w("WifiStackRecovery: not switching WiFi ($reason): the $route route was not proven when the switch was turned on.")
            return OemAppManager.ExecutionBackend.NONE to "route not proven at setup"
        }
        return route to ""
    }

    /** The route a command with no user looking may use, for a caller that names it. */
    suspend fun provenRoute(context: Context, reason: String): OemAppManager.ExecutionBackend =
        withContext(Dispatchers.IO) { usableRoute(context, reason, automatic = true).first }

    private suspend fun run(context: Context, command: String): Pair<Int, String> = try {
        OemAppManager.executeCommand(context, command)
    } catch (e: Exception) {
        -1 to (e.message ?: e.javaClass.simpleName)
    }

    /**
     * Switch WiFi off and on. Returns whether the command ran, and what it printed.
     * The WiFi Direct manager rebuilds its group by itself once the stack reports enabled again.
     * [automatic] is true when no user is looking: then only a route already proven at setup runs.
     */
    suspend fun restartWifi(context: Context, reason: String, automatic: Boolean = false): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val (route, why) = usableRoute(context, reason, automatic)
        if (route == OemAppManager.ExecutionBackend.NONE) return@withContext false to why
        AppLog.w("WifiStackRecovery: restarting WiFi via $route ($reason).")
        val (code, out) = run(context, P2pStackWedgePolicy.RESTART_COMMAND)
        val ok = code == 0
        if (ok) AppLog.i("WifiStackRecovery: WiFi restarted via $route.")
        else AppLog.w("WifiStackRecovery: WiFi restart via $route failed (code=$code): ${out.take(200)}")
        ok to out
    }

    /**
     * Switch WiFi one way, never with a prompt. A true result only says the command ran:
     * ADB answers 0 for any command, so the caller reads the state back.
     */
    suspend fun setWifi(
        context: Context,
        on: Boolean,
        reason: String,
        unless: () -> Boolean = { false },
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val (route, why) = usableRoute(context, reason, automatic = true)
        if (route == OemAppManager.ExecutionBackend.NONE) return@withContext false to why
        // Asked last: the route can take long, and the caller may no longer want the command.
        if (unless()) return@withContext false to "no longer wanted"
        val command = if (on) P2pStackWedgePolicy.ON_COMMAND else P2pStackWedgePolicy.OFF_COMMAND
        val (code, out) = run(context, command)
        if (code != 0) AppLog.w("WifiStackRecovery: '$command' via $route failed (code=$code): ${out.take(200)}")
        (code == 0) to out
    }

    /**
     * Ask for root, or run one ADB command, now, while the user is at the settings screen. Asking
     * later would put a root prompt or "Allow USB debugging?" in front of a driver.
     */
    suspend fun proveRoute(context: Context): OemAppManager.ExecutionBackend =
        joinCheck(context.applicationContext ?: context).await()

    /** One check at a time, so an older one cannot store "not proven" over a newer approval. */
    @Synchronized
    private fun joinCheck(app: Context): Deferred<OemAppManager.ExecutionBackend> =
        proof?.takeIf { it.isActive } ?: proofScope.async { checkRoute(app) }.also { proof = it }

    private suspend fun checkRoute(context: Context): OemAppManager.ExecutionBackend {
        val settings = probe.settings(context)
        val rootGranted = probe.root()
        settings.wifiRestartRootGranted = rootGranted
        val adbVerified = !rootGranted &&
            probe.backend() == OemAppManager.ExecutionBackend.ADB &&
            verifyAdb(context)
        settings.wifiRestartAdbVerified = adbVerified
        if (rootGranted || adbVerified) HotspotWifiOff.onRouteProven(context)
        return when {
            rootGranted -> OemAppManager.ExecutionBackend.ROOT
            adbVerified -> OemAppManager.ExecutionBackend.ADB
            else -> OemAppManager.ExecutionBackend.NONE
        }
    }

    /** The system WiFi panel on Android 10+, the WiFi settings page before it. */
    fun wifiPanelIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(android.provider.Settings.Panel.ACTION_WIFI)
        } else {
            Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
        }
}
