package com.andrerinas.openheadunit.connection.wifi.direct

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.connection.wifi.scan.ScanSourceProbe
import com.andrerinas.openheadunit.connection.wifi.scan.WifiScanControl
import com.andrerinas.openheadunit.utils.AppLog

/**
 * Counts this unit's own WiFi scans and summarises them into the log.
 *
 * Its own receiver rather than a case in AapService's wake receiver, whose `else` arm treats any
 * unrecognised action as an OEM ignition intent and would start acting on scan results.
 */
class StationScanMonitor {

    private val scanTimes = mutableListOf<Long>()
    private var windowStartMs = 0L
    private var registered = false
    @Volatile
    private var appContext: Context? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) return
            ScanStallWatch.noteScan(SystemClock.elapsedRealtime())
            record(System.currentTimeMillis())
        }
    }

    fun start(context: Context) {
        if (registered) return
        try {
            val app = context.applicationContext
            // EXPORTED, like the other system WiFi broadcast this service listens for: from
            // API 34 an unflagged registration throws, and NOT_EXPORTED would not hear the
            // platform.
            ContextCompat.registerReceiver(
                app,
                receiver,
                IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
                ContextCompat.RECEIVER_EXPORTED
            )
            appContext = app
            registered = true
            windowStartMs = System.currentTimeMillis()
            scanTimes.clear()
        } catch (e: Exception) {
            AppLog.w("StationScanMonitor: could not watch for WiFi scans: ${e.message}")
        }
    }

    fun stop(context: Context) {
        if (!registered) return
        try {
            context.applicationContext.unregisterReceiver(receiver)
        } catch (e: Exception) {
            AppLog.d("StationScanMonitor: receiver was already gone: ${e.message}")
        }
        appContext = null
        registered = false
        scanTimes.clear()
        windowStartMs = 0L
    }

    /** Split out from [receiver] so the windowing can be exercised without a broadcast. */
    @Synchronized
    fun record(nowMs: Long) {
        if (windowStartMs == 0L) windowStartMs = nowMs
        scanTimes.add(nowMs)

        val elapsed = nowMs - windowStartMs
        if (elapsed < StationScanCadencePolicy.WINDOW_MS) return

        val sources = appContext?.let(::readScanSourceContext)
            ?: StationScanCadencePolicy.ScanSourceContext()
        StationScanCadencePolicy.summarise(
            scanTimes.toList(), elapsed, StationStandDown.lastOutcome, sources,
            joinedNow = appContext?.let(WifiBandCapability::stationAssociated)
        )?.let { AppLog.i("StationScanMonitor: $it") }
        scanTimes.clear()
        windowStartMs = nowMs
    }

    private fun readScanSourceContext(
        context: Context
    ): StationScanCadencePolicy.ScanSourceContext {
        val observed = ScanSourceProbe.read(context)
        val scanControlActive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WifiScanControl.state.value == WifiScanControl.State.ACTIVE
        } else {
            null
        }
        return StationScanCadencePolicy.ScanSourceContext(
            networkLocationEnabled = observed.networkLocationEnabled,
            wifiScanAlwaysAvailable = observed.wifiScanAlwaysAvailable,
            scanControlActive = scanControlActive
        )
    }
}
