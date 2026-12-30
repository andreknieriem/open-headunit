package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.SparseIntArray
import androidx.annotation.RequiresApi
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.LocalHotspotPolicy.RestartCause
import com.andrerinas.openheadunit.utils.AppLog
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The Android shell around `WifiManager.startLocalOnlyHotspot`: the call, its callback on a
 * main-looper handler, the reservation and its close. Every decision lives in [LocalHotspotPolicy].
 * Its own class so API 16 to 25 never load it.
 */
@RequiresApi(Build.VERSION_CODES.O)
class LocalOnlyHotspotHost(
    private val context: Context,
    private val ledger: LocalHotspotLedger<LocalOnlyHotspotHost> = processLedger,
) {

    sealed class Event {
        data class Started(
            val ssid: String?,
            val passphrase: String?,
            val securityType: Int,
            val bssid: String?,
            /** The band bits the reservation asked for, 0 when none could be read. */
            val bandMask: Int = 0,
        ) : Event()
        data class Failed(val reason: Int) : Event()
        object Stopped : Event()
        /** A 5 GHz request with no answer: given up, and its budget stamp taken back. */
        object Unanswered5Ghz : Event()
        data class Threw(val error: RuntimeException) : Event()
    }

    private val handler = Handler(Looper.getMainLooper())
    /** [close] and the platform's answer run on different threads: one of them must see the other. */
    private val stateLock = Any()
    @Volatile private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    @Volatile private var started = false
    /** A [LocalHotspotFrequencyWatch], as `Any` so API 26 to 32 never load it. Guarded by [stateLock]. */
    private var watch: Any? = null
    @Volatile private var closed = false
    /** True while the 5 GHz request, or the hotspot it started, is the current one. */
    @Volatile private var asking5Ghz = false
    private var startedAtMs = 0L
    private var onRefused: () -> Unit = {}

    /** True while a reservation is held and nothing has ended it. */
    val isLive: Boolean get() = reservation != null && !closed

    /**
     * Asks for a hotspot. [onEvent] runs on the main thread, so it must not block. [currentPair] names
     * the interface that is up and new now, so the next start knows which pair this hotspot held.
     * [onFrequencies] gets the frequencies it runs on, on the main thread, from API 33.
     * [ask5Ghz] (API 36): a refusal, or an end at once, calls [onRefused]. A refusal makes the plain call.
     */
    @SuppressLint("MissingPermission")
    fun start(
        currentPair: () -> Pair<String, String>?,
        onFrequencies: (List<Int>) -> Unit = {},
        ask5Ghz: Boolean = false,
        onRefused: () -> Unit = {},
        onEvent: (Event) -> Unit,
    ) {
        val call = ledger.called(SystemClock.elapsedRealtime(), this)
        try {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            watchFrequency(wifi, onFrequencies)
            this.onRefused = onRefused
            val callback = object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                    // Before any close: a late answer still tells the next start which pair to wait out.
                    ledger.recordPair(currentPair())
                    if (!take(res)) {
                        ledger.lateAnswer(this@LocalOnlyHotspotHost) { closeQuietly(res) }
                        return
                    }
                    startedAtMs = SystemClock.elapsedRealtime()
                    ledger.answered(this@LocalOnlyHotspotHost)
                    onEvent(read(res))
                }

                override fun onStopped() {
                    ledger.answered(this@LocalOnlyHotspotHost)
                    if (closed) return
                    refusedIfEndedEarly()
                    ended(RestartCause.PLATFORM_STOP)
                    onEvent(Event.Stopped)
                }

                override fun onFailed(reason: Int) {
                    if (asking5Ghz && !started && !closed) {
                        refused("reason $reason")
                        try {
                            wifi.startLocalOnlyHotspot(this, handler)
                        } catch (e: RuntimeException) {
                            threw(call, e, onEvent)
                        }
                        return
                    }
                    ledger.answered(this@LocalOnlyHotspotHost)
                    if (closed) return
                    // After a start the platform took the hotspot down: nothing is left to close.
                    if (started) {
                        refusedIfEndedEarly()
                        ended(RestartCause.PLATFORM_STOP)
                    }
                    onEvent(Event.Failed(reason))
                }
            }
            if (ask5Ghz && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                asking5Ghz = true
                try {
                    request5Ghz(wifi, callback)
                    ledger.accepted()
                    return
                } catch (e: RuntimeException) {
                    refused(e.javaClass.simpleName)
                }
            }
            wifi.startLocalOnlyHotspot(callback, handler)
            ledger.accepted()
        } catch (e: RuntimeException) {
            threw(call, e, onEvent)
        }
    }

    /** IllegalStateException while an earlier request of this app is open; never let it reach the scope. */
    private fun threw(call: LocalHotspotLedger.Call<LocalOnlyHotspotHost>, e: RuntimeException, onEvent: (Event) -> Unit) {
        ledger.threw(call, SystemClock.elapsedRealtime())
        stopWatch()
        onEvent(Event.Threw(e))
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    @SuppressLint("MissingPermission")
    private fun request5Ghz(wifi: WifiManager, callback: WifiManager.LocalOnlyHotspotCallback) {
        val channels = SparseIntArray().apply { put(SoftApConfiguration.BAND_5GHZ, 0) }
        val config = SoftApConfiguration.Builder().setChannels(channels).build()
        AppLog.i(LocalHotspotPolicy.ASK_5GHZ_LINE)
        wifi.startLocalOnlyHotspotWithConfiguration(config, { handler.post(it) }, callback)
    }

    /**
     * The platform's first answer, or null when none came in time. A plain call made after a late
     * refusal gets a full wait of its own, and an unanswered 5 GHz request is given up here.
     */
    suspend fun awaitAnswer(events: ReceiveChannel<Event>, timeoutMs: Long): Event? {
        val asked5Ghz = asking5Ghz
        var answer = withTimeoutOrNull(timeoutMs) { events.receive() }
        if (answer == null && asked5Ghz && !asking5Ghz) answer = withTimeoutOrNull(timeoutMs) { events.receive() }
        if (answer != null || !asking5Ghz) return answer
        // No answer is no failure: the next refresh makes the plain call.
        refused("no answer")
        close()
        ledger.forgive()
        return Event.Unanswered5Ghz
    }

    private fun refused(why: String) {
        asking5Ghz = false
        AppLog.i(LocalHotspotPolicy.refused5GhzLine(why))
        onRefused()
    }

    /** A 5 GHz hotspot whose interface or address never came counts as refused. */
    fun noUsableInterface() {
        if (asking5Ghz) refused("no usable interface")
    }

    private fun refusedIfEndedEarly() {
        if (asking5Ghz && started && SystemClock.elapsedRealtime() - startedAtMs <= LocalHotspotPolicy.EARLY_END_MS) {
            refused("ended at once")
        }
    }

    /** Releases the reservation. Safe to call twice. */
    fun close() {
        val held = synchronized(stateLock) {
            if (closed) return
            closed = true
            reservation.also { reservation = null }
        }
        stopWatch()
        held?.let { closeQuietly(it) }
        ledger.closed(this)
    }

    /** Keeps [res], or answers false when the host is already closed and the caller must close it. */
    private fun take(res: WifiManager.LocalOnlyHotspotReservation): Boolean = synchronized(stateLock) {
        if (closed) return false
        reservation = res
        started = true
        true
    }

    private fun ended(cause: RestartCause) {
        synchronized(stateLock) {
            closed = true
            reservation = null
        }
        stopWatch()
        ledger.ended(this, cause)
    }

    private fun watchFrequency(wifi: WifiManager, onFrequencies: (List<Int>) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val new = LocalHotspotFrequencyWatch(wifi) { handler.post(it) }
        synchronized(stateLock) { watch = new }
        new.start { if (!closed) onFrequencies(it) }
    }

    private fun stopWatch() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val held = synchronized(stateLock) { watch.also { watch = null } }
        (held as? LocalHotspotFrequencyWatch)?.stop()
    }

    private fun closeQuietly(res: WifiManager.LocalOnlyHotspotReservation) {
        try {
            res.close()
        } catch (e: Exception) {
            AppLog.w("LocalOnlyHotspotHost: closing the reservation threw: ${e.message}")
        }
    }

    // WPA2_PSK is bit 4 on every level this runs on; only its public name came in API 34.
    @SuppressLint("InlinedApi")
    @Suppress("DEPRECATION")
    private fun read(res: WifiManager.LocalOnlyHotspotReservation): Event.Started {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = res.softApConfiguration
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                config.wifiSsid?.toString() ?: config.ssid
            } else {
                config.ssid
            }
            return Event.Started(
                LocalHotspotPolicy.cleanSsid(ssid), config.passphrase, config.securityType, config.bssid?.toString(),
                bandMask(config),
            )
        }
        val config = res.wifiConfiguration
        val keys = config?.allowedKeyManagement
        return Event.Started(
            LocalHotspotPolicy.cleanSsid(config?.SSID),
            config?.preSharedKey,
            LocalHotspotPolicy.legacySecurityType(
                wpa2Psk = keys?.get(WifiConfiguration.KeyMgmt.WPA2_PSK) == true,
                open = keys?.get(WifiConfiguration.KeyMgmt.NONE) == true,
            ),
            config?.BSSID,
        )
    }

    /** `getChannels()` is public from API 36. API 30 to 35 read the config text; a failed read gives 0. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun bandMask(config: SoftApConfiguration): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            try {
                val channels = config.channels
                val mask = LocalHotspotPolicy.bandMaskFromChannelKeys(List(channels.size()) { channels.keyAt(it) })
                if (mask > 0) return mask
            } catch (e: RuntimeException) {
                AppLog.w("LocalOnlyHotspotHost: getChannels threw: ${e.message}")
            }
        }
        return try {
            LocalHotspotPolicy.bandMaskFromConfigText(config.toString())
        } catch (e: RuntimeException) {
            0
        }
    }

    companion object {
        /** The one ledger of this process: a launcher swap does not reset it. */
        val processLedger = LocalHotspotLedger<LocalOnlyHotspotHost>()
    }
}
