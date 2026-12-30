package com.andrerinas.openheadunit.phonecall

import android.annotation.SuppressLint
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.aap.GalHandsFreeLink
import com.andrerinas.openheadunit.phonecall.HandsFreeHoldPolicy.Step
import com.andrerinas.openheadunit.connection.wifi.MacAddressPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.BluetoothWakePolicy
import com.andrerinas.openheadunit.decoder.audio.MicRecorder
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.BluetoothHelper
import com.andrerinas.openheadunit.utils.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch

/**
 * One silent RFCOMM socket to the session's phone, so this unit's own hands-free client stays off
 * it and the call stays on the phone. It writes and reads no byte. All rules are in [HandsFreeHoldPolicy].
 */
class HandsFreeHold(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: Settings,
    private val isSessionLive: () -> Boolean,
    private val isSelfMode: () -> Boolean
) {
    private val lock = Any()

    // Every field below is set by begin() and restored by end().
    private var begun = false
    private var generation = 0
    private var job: Job? = null
    private var socket: BluetoothSocket? = null
    private var counters = HoldCounters.fresh()
    private var openedAt = 0L
    private var holdName: String? = null
    private var holdAddress: String? = null
    private var noTargetLogged = false
    private var sourceText = ""

    /** Starts the hold for this session. Does nothing while one is live or after it stopped itself. */
    fun begin(sessionPeer: String?) {
        // Binder calls stay outside the lock, so end() on the main thread never waits on them.
        if (synchronized(lock) { begun }) return
        val adapter = adapterOrNull()
        val refusal = HandsFreeHoldPolicy.decide(
            enabled = settings.keepCallsOnPhone,
            selfMode = isSelfMode(),
            canConnect = canConnect(adapter)
        )
        synchronized(lock) {
            if (begun) return
            if (refusal == HandsFreeHoldPolicy.Refusal.OFF) {
                AppLog.d("HandsFreeHold: not holding: ${refusal.text}.")
                return
            }
            begun = true
            generation++
            counters = HoldCounters.fresh()
            openedAt = 0L
            holdName = null
            holdAddress = null
            noTargetLogged = false
            sourceText = ""
            socket = null
            if (refusal != null || adapter == null) {
                AppLog.i("HandsFreeHold: not holding: ${(refusal ?: HandsFreeHoldPolicy.Refusal.NO_BLUETOOTH).text}.")
                job = null
                return
            }
            val gen = generation
            job = scope.launch(Dispatchers.IO) { run(gen, adapter, sessionPeer) }
        }
    }

    /** Ends the hold and closes its socket, even one still inside connect(). Does nothing with no hold. */
    fun end(reason: String) {
        val toClose: BluetoothSocket?
        synchronized(lock) {
            if (!begun) return
            logReleased(reason)
            begun = false
            generation++
            job?.cancel()
            job = null
            toClose = socket
            socket = null
            counters = HoldCounters.fresh()
            openedAt = 0L
            holdName = null
            holdAddress = null
            noTargetLogged = false
            sourceText = ""
        }
        closeOffThread(toClose)
    }

    /** Close can block, and end() runs on the main thread. An executor, not the scope: onDestroy cancels the scope. */
    private fun closeOffThread(s: BluetoothSocket?) {
        if (s == null) return
        Dispatchers.IO.asExecutor().execute { closeQuietly(s) }
    }

    private suspend fun run(gen: Int, adapter: BluetoothAdapter, sessionPeer: String?) {
        val link = GalHandsFreeLink()
        var address: String? = null
        while (true) {
            if (!stillWanted(gen)) return
            if (address == null) {
                address = resolveTarget(gen, adapter, link, sessionPeer)
                if (address == null) {
                    delay(HandsFreeHoldPolicy.TICK_MS)
                    continue
                }
            }
            if (!isHolding(gen)) {
                val mode = audioMode()
                if (!HandsFreeHoldPolicy.mayDial(mode, MicRecorder.holdsAudioMode(mode))) {
                    delay(HandsFreeHoldPolicy.CALL_WAIT_MS)
                    continue
                }
                if (!dial(gen, adapter, address)) return
                continue
            }
            delay(HandsFreeHoldPolicy.TICK_MS)
            if (!stillWanted(gen)) return
            if (clientIsBack(link, adapter, address) && !onClientBack(gen)) return
        }
    }

    /** Ends the loop and the hold for this session when the session, the setting or the generation says so. */
    private fun stillWanted(gen: Int): Boolean {
        val reason = synchronized(lock) {
            when {
                gen != generation -> return false
                !isSessionLive() -> "the session ended"
                !settings.keepCallsOnPhone -> "the setting was turned off"
                else -> return true
            }
        }
        stopSelf(gen, reason, failed = false)
        return false
    }

    private fun isHolding(gen: Int) = synchronized(lock) { gen == generation && socket != null }

    @SuppressLint("MissingPermission") // runs only after canConnect checked BLUETOOTH_CONNECT
    private fun resolveTarget(gen: Int, adapter: BluetoothAdapter, link: GalHandsFreeLink, peer: String?): String? {
        val phones = try { link.connectedPhones(context, adapter) } catch (e: Exception) { null }
        val bonded = try { adapter.bondedDevices.map { it.address }.toSet() } catch (e: Exception) { emptySet() }
        val target = HandsFreeHoldPolicy.target(peer, phones, bonded)
        val address = target.address
        val name = if (address != null) deviceName(adapter, address) else null
        synchronized(lock) {
            if (gen != generation) return null
            if (address == null) {
                if (!noTargetLogged) {
                    noTargetLogged = true
                    AppLog.i("HandsFreeHold: not holding: ${target.refusal?.text}.")
                }
                return null
            }
            holdAddress = address
            holdName = name
            openedAt = 0L
            sourceText = target.source.text
        }
        return address
    }

    /** One connect(). False when the loop must end: the hold was ended or hit a bound. */
    private suspend fun dial(gen: Int, adapter: BluetoothAdapter, address: String): Boolean {
        synchronized(lock) {
            if (gen != generation) return false
            counters = counters.copy(connects = counters.connects + 1)
        }
        val s = try {
            adapter.getRemoteDevice(address).createRfcommSocketToServiceRecord(BluetoothWakePolicy.HFP_AG_UUID)
        } catch (e: Exception) {
            return failed(gen, e.message ?: e.javaClass.simpleName)
        }
        synchronized(lock) {
            if (gen != generation) { closeQuietly(s); return false }
            socket = s
        }
        try {
            s.connect()
        } catch (e: Exception) {
            val stale = synchronized(lock) {
                if (socket === s) socket = null
                gen != generation
            }
            closeQuietly(s)
            return if (stale) false else failed(gen, e.message ?: e.javaClass.simpleName)
        }
        // end() closed the socket during connect(): do not keep a socket of an ended session.
        val first: Boolean
        synchronized(lock) {
            if (gen != generation) { socket = null; closeQuietly(s); return false }
            first = openedAt == 0L
            val now = SystemClock.elapsedRealtime()
            if (first) openedAt = now
            counters = counters.copy(failuresInARow = 0, lastConnectAt = now)
        }
        if (first) {
            AppLog.i("HandsFreeHold: holding the hands-free connection of ${label()}, from $sourceText, " +
                "so calls stay on the phone for this session.")
        }
        return true
    }

    private suspend fun failed(gen: Int, message: String): Boolean {
        val step: Step
        val failures: Int
        synchronized(lock) {
            if (gen != generation) return false
            counters = counters.copy(failuresInARow = counters.failuresInARow + 1)
            failures = counters.failuresInARow
            step = HandsFreeHoldPolicy.afterConnectFailed(failures, counters.connects)
        }
        if (step is Step.Stop) {
            AppLog.w("HandsFreeHold: could not hold ${label()}: $message.")
            stopSelf(gen, step.reason, failed = true)
            return false
        }
        val wait = (step as Step.Dial).afterMs
        AppLog.w("HandsFreeHold: could not hold ${label()}: $message. " +
            "Retry $failures of ${HandsFreeHoldPolicy.MAX_CONNECT_FAILURES - 1} in ${wait / 1000} s.")
        delay(wait)
        return true
    }

    private fun clientIsBack(link: GalHandsFreeLink, adapter: BluetoothAdapter, address: String): Boolean {
        val phones = try { link.connectedPhones(context, adapter) } catch (e: Exception) { null } ?: return false
        return phones.any { MacAddressPolicy.parse(it, allowBare = true) == address }
    }

    /** The unit's own client took the phone back: close our socket and let the loop dial again. */
    private fun onClientBack(gen: Int): Boolean {
        val step: Step
        val old: BluetoothSocket?
        val heldMs: Long
        val label: String
        val connects: Int
        synchronized(lock) {
            if (gen != generation) return false
            heldMs = SystemClock.elapsedRealtime() - counters.lastConnectAt
            step = HandsFreeHoldPolicy.afterClientBack(heldMs, counters.shortHolds, counters.connects)
            counters = counters.copy(shortHolds = HandsFreeHoldPolicy.shortHoldsAfter(heldMs, counters.shortHolds))
            old = socket
            socket = null
            label = label()
            connects = counters.connects
        }
        closeQuietly(old)
        if (step is Step.Stop) {
            stopSelf(gen, step.reason, failed = true)
            return false
        }
        AppLog.i("HandsFreeHold: this unit's hands-free took $label back after ${heldMs / 1000} s. " +
            "Holding again (${connects + 1} of ${HandsFreeHoldPolicy.MAX_CONNECTS}).")
        return true
    }

    /** The loop ends the hold itself. The session's own end() later finds nothing to release. */
    private fun stopSelf(gen: Int, reason: String, failed: Boolean) {
        val old: BluetoothSocket?
        synchronized(lock) {
            if (gen != generation) return
            logReleased(reason)
            if (failed) AppLog.w("HandsFreeHold: stopped for this session: $reason. Calls may go to this unit.")
            old = socket
            socket = null
            openedAt = 0L
        }
        closeQuietly(old)
    }

    private fun logReleased(reason: String) {
        if (openedAt == 0L) return
        // The app never reads this socket, so the phone may have closed it earlier. Say so.
        AppLog.i("HandsFreeHold: released ${label()}, ${(SystemClock.elapsedRealtime() - openedAt) / 1000} s after we opened it (the phone may have closed it sooner): $reason.")
    }

    private fun label() = "${holdName ?: "unnamed"} (${holdAddress ?: "?"})"

    @SuppressLint("MissingPermission") // runs only after canConnect checked BLUETOOTH_CONNECT
    private fun deviceName(adapter: BluetoothAdapter, address: String): String? =
        try { adapter.getRemoteDevice(address).name } catch (e: Exception) { null }

    private fun audioMode(): Int =
        try { (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode } catch (e: Exception) { AudioManager.MODE_NORMAL }

    internal fun adapterOrNull(): BluetoothAdapter? =
        try { BluetoothHelper.getBluetoothAdapter(context) } catch (e: Exception) { null }

    internal fun canConnect(adapter: BluetoothAdapter?): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        return try { adapter?.isEnabled == true } catch (e: Exception) { false }
    }

    private fun closeQuietly(s: BluetoothSocket?) {
        try { s?.close() } catch (_: Exception) { }
    }
}
