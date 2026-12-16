package com.andrerinas.openheadunit.connection.bluetooth

import android.annotation.SuppressLint
import android.content.Context
import com.andrerinas.openheadunit.aap.GalHandsFreeLink
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtService
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy.Dialect
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy.Failure
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy.Marker
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import kotlinx.coroutines.CoroutineScope
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The one entry for calls during a session. On a unit with the hzbhd Bluetooth service it asks
 * that service for the call bubble and for the hands-free; any other unit, or any failure, runs [HandsFreeHold].
 */
class CallControl(
    private val context: Context,
    scope: CoroutineScope,
    private val settings: Settings,
    isSessionLive: () -> Boolean,
    private val isSelfMode: () -> Boolean
) {
    private val hold = HandsFreeHold(context, scope, settings, isSessionLive, isSelfMode)
    private val vendor = HzbhdBtService(context)
    private val lock = Any()

    // Every field below is set by begin() and restored by end().
    private var begun = false
    private var generation = 0
    private var sessionId = ""
    private var watch: ScheduledFuture<*>? = null
    private var pending: Request? = null
    private var noted = false
    private var summary: ScheduledFuture<*>? = null

    /** What this session does about calls, for the log and the cover lines. A report: nothing decides on it. */
    @Volatile var verdict = VERDICT_NONE
        private set

    private class Request(val peer: String?, val raise: Boolean, val keep: Boolean)

    // One thread, so a begin, an end and a repair run in the order they were asked.
    private val worker = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "CallControl").apply { isDaemon = true }
    }

    fun begin(sessionPeer: String?) {
        val raise = settings.raiseProjectionDuringCall
        val keep = settings.keepCallsOnPhone
        // With both settings off, the package check is for the log only, so it runs on the worker.
        val hzbhd = (raise || keep) && vendor.isHzbhdUnit()
        val first = synchronized(lock) { !noted.also { noted = true } }
        if (first) {
            val text = HzbhdBtServicePolicy.settingsText(raise, keep)
            if (raise || keep) printSettings(text, hzbhd) else submit { printSettings(text, vendor.isHzbhdUnit()) }
        }
        if (!hzbhd) {
            synchronized(lock) { verdict = if (raise || keep) "not an hzbhd unit" else "call settings off" }
            hold.begin(sessionPeer)
            return
        }
        val id = UUID.randomUUID().toString()
        val gen = synchronized(lock) {
            if (begun) return
            begun = true
            sessionId = id
            verdict = "hzbhd pending"
            val next = ++generation
            summary = worker.scheduleWithFixedDelay(
                { printSummary(next) }, SUMMARY_MS, SUMMARY_MS, TimeUnit.MILLISECONDS)
            next
        }
        submit {
            readRoutes(gen)
            beginVendor(gen, id, sessionPeer, raise, keep)
        }
    }

    /** Undoes what this session changed, even when called from onDestroy: the worker is no coroutine. */
    fun end(reason: String) {
        var id = ""
        val wasBegun = synchronized(lock) {
            val was = begun
            begun = false
            generation++
            id = sessionId
            pending = null
            watch?.cancel(false)
            watch = null
            summary?.cancel(false)
            summary = null
            noted = false
            verdict = VERDICT_NONE
            was
        }
        hold.end(reason)
        if (wasBegun) submit { endVendor(reason, id) }
    }

    /** At app start: undo what a session that never ended left on the unit. */
    fun repairStale() {
        if (!prefs().contains(MARKER_KEY)) return
        submit {
            val marker = loadMarker()
            val live = synchronized(lock) { if (begun) sessionId else null }
            if (marker == null) {
                clearMarker(null)
            } else if (HzbhdBtServicePolicy.isStale(marker, live)) {
                repair(marker)
            }
            vendor.close()
        }
    }

    /** Clears the marker when the repair went out or no later start can make it go out. */
    private fun repair(marker: Marker) {
        val failure = if (!vendor.isHzbhdUnit()) Failure.UNSUPPORTED else vendor.open(undo = true)
            ?: vendor.send(HzbhdBtServicePolicy.staleRepair(marker), undo = true).failure
        if (failure == null) {
            AppLog.i("CallControl: repaired a session that never ended for ${HzbhdBtServicePolicy.mask(marker.address)}.")
        }
        if (HzbhdBtServicePolicy.clearAfterRepair(failure)) {
            clearMarker(marker.session)
        } else {
            AppLog.w("CallControl: repair did not run (${failure?.text}); the next start tries again.")
        }
    }

    /** Call after the last [end]. Tasks already queued still run. */
    fun shutdown() {
        runCatching { worker.shutdown() }
    }

    private fun current(gen: Int) = synchronized(lock) { begun && gen == generation }

    /** Sets the verdict in the same lock hold as the session check, so an ended session leaves none. */
    private fun setVerdict(gen: Int, text: String): Boolean = synchronized(lock) {
        if (!begun || gen != generation) return false
        verdict = text
        true
    }

    private fun printSettings(text: String, hzbhd: Boolean) =
        AppLog.i("CallControl: session start: $text, hzbhd unit ${if (hzbhd) "yes" else "no"}.")

    /** Reads each route's descriptor before the phone address check, so a log names an unknown interface. */
    private fun readRoutes(gen: Int) {
        if (!current(gen)) return
        val routes = vendor.readDescriptors()
        setVerdict(gen, "hzbhd pending${HzbhdBtServicePolicy.routesText(routes)}")
    }

    private fun printSummary(gen: Int) {
        if (!current(gen)) return
        val now = HzbhdBtServicePolicy.settingsText(settings.raiseProjectionDuringCall, settings.keepCallsOnPhone)
        AppLog.i("CallControl: this session: $verdict; $now; vendor ${vendor.vendorBuild}.")
    }

    private fun beginVendor(gen: Int, id: String, peer: String?, raise: Boolean, keep: Boolean) {
        if (!current(gen)) return
        val failure = tryVendor(gen, id, peer, raise, keep)
        val holdOn = HzbhdBtServicePolicy.startHold(keep, failure, vendor.lastDialect)
        val text = HzbhdBtServicePolicy.verdict(failure, vendor.lastRoutes, holdOn)
        if (!setVerdict(gen, text)) return
        if (failure != null) AppLog.i("CallControl: $text.")
        if (HzbhdBtServicePolicy.retryBegin(failure)) {
            synchronized(lock) { if (begun && gen == generation) pending = Request(peer, raise, keep) }
            scheduleWatch(gen, id)
        }
        if (holdOn) {
            if (!current(gen)) {
                AppLog.i("CallControl: the session ended before the silent hold began.")
                return
            }
            AppLog.i("CallControl: keeping calls on the phone with the silent hold.")
            hold.begin(peer)
            // end() bumps the generation before it asks the hold to end, so a miss shows here.
            if (!current(gen)) hold.end("the session ended")
        } else if (keep) {
            AppLog.i("CallControl: keeping calls on the phone with the hzbhd service.")
        }
    }

    /** Null when every action went through. [HandsFreeHold.canConnect] checks BLUETOOTH_CONNECT first. */
    @SuppressLint("MissingPermission")
    private fun tryVendor(gen: Int, id: String, peer: String?, raise: Boolean, keep: Boolean): Failure? {
        val adapter = hold.adapterOrNull()
        val refusal = HandsFreeHoldPolicy.decide(enabled = true, selfMode = isSelfMode(), canConnect = hold.canConnect(adapter))
        if (refusal != null || adapter == null) {
            AppLog.i("CallControl: no call control: ${(refusal ?: HandsFreeHoldPolicy.Refusal.NO_BLUETOOTH).text}.")
            return Failure.REFUSED
        }
        val phones = try { GalHandsFreeLink().connectedPhones(context, adapter) } catch (e: Exception) { null }
        val bonded = try { adapter.bondedDevices.map { it.address }.toSet() } catch (e: Exception) { emptySet() }
        val target = HandsFreeHoldPolicy.target(peer, phones, bonded)
        val phone = HzbhdBtServicePolicy.normalizeAddress(target.address)
        if (phone == null) {
            AppLog.i("CallControl: no call control: ${target.refusal?.text}.")
            return Failure.NO_TARGET
        }
        saveMarker(Marker(phone, raise, keep, id))
        val openFailure = vendor.open()
        if (openFailure != null) {
            clearMarker(id)
            vendor.close()
            return openFailure
        }
        if (!current(gen)) return null // end() queued its restore behind this task and reads the marker.
        val outcome = vendor.send(HzbhdBtServicePolicy.beginActions(raise, keep, phone, vendor.lastDialect ?: Dialect.NAMES))
        val marker = HzbhdBtServicePolicy.markerFor(phone, outcome.sent, id)
        if (marker == null) { clearMarker(id); vendor.close() } else saveMarker(marker)
        if (outcome.failure != null) {
            if (marker != null && marker.hfp) undoHfp(marker)
            return outcome.failure
        }
        if (marker != null && marker.hfp) scheduleWatch(gen, id)
        return null
    }

    /** Gives the hands-free back and returns the marker for what is still changed, or null. */
    private fun undoHfp(marker: Marker): Marker? {
        if (vendor.open(undo = true) != null) return marker
        val outcome = vendor.send(HzbhdBtServicePolicy.endActions(false, true, marker.address), undo = true)
        if (outcome.failure != null) return marker
        val rest = if (marker.bubble) marker.copy(hfp = false) else null
        if (rest == null) clearMarker(marker.session) else saveMarker(rest)
        return rest
    }

    private fun scheduleWatch(gen: Int, id: String) {
        synchronized(lock) {
            if (!begun || gen != generation || watch != null) return
            watch = worker.scheduleWithFixedDelay(
                { watchTick(gen, id) }, HandsFreeHoldPolicy.TICK_MS, HandsFreeHoldPolicy.TICK_MS, TimeUnit.MILLISECONDS)
        }
    }

    /** One tick: try the vendor route again if it had no target, and undo the hands-free if keep went off. */
    private fun watchTick(gen: Int, id: String) {
        if (!current(gen)) return
        val request = synchronized(lock) { pending }
        if (request != null) retryVendor(gen, id, request)
        if (!current(gen)) return
        val marker = loadMarker()
        if (marker == null || marker.session != id) {
            if (request == null) stopWatch()
            return
        }
        if (!HzbhdBtServicePolicy.undoHfpNow(marker.hfp, settings.keepCallsOnPhone)) {
            if (!marker.hfp && request == null) stopWatch()
            return
        }
        AppLog.i("CallControl: keep calls was turned off, giving the hands-free back.")
        undoHfp(marker)
        if (synchronized(lock) { pending } == null) stopWatch()
    }

    private fun stopWatch() = synchronized(lock) { watch?.cancel(false); watch = null }

    private fun retryVendor(gen: Int, id: String, request: Request) {
        val failure = tryVendor(gen, id, request.peer, request.raise, request.keep)
        if (HzbhdBtServicePolicy.retryBegin(failure)) return
        val holdOn = HzbhdBtServicePolicy.startHold(request.keep, failure, vendor.lastDialect)
        val text = HzbhdBtServicePolicy.verdict(failure, vendor.lastRoutes, holdOn)
        synchronized(lock) {
            if (!begun || gen != generation) return
            pending = null
            verdict = text
        }
        if (failure == null) {
            AppLog.i("CallControl: the hzbhd service took over on a later try.")
            if (request.keep && !holdOn) hold.end("the hzbhd service took over")
        } else {
            AppLog.i("CallControl: $text.")
        }
    }

    private fun endVendor(reason: String, id: String) {
        val marker = loadMarker()
        if (marker != null && marker.session != id) {
            AppLog.i("CallControl: the marker belongs to another session, left as it is.")
        } else if (marker != null) {
            val failure = vendor.open(undo = true)
            val outcome = if (failure == null) {
                vendor.send(HzbhdBtServicePolicy.endActions(marker.bubble, marker.hfp, marker.address), undo = true)
            } else null
            if (outcome != null && outcome.failure == null) {
                clearMarker(id)
                AppLog.i("CallControl: gave the unit back to ${HzbhdBtServicePolicy.mask(marker.address)}: $reason.")
            } else {
                AppLog.w("CallControl: could not undo the hzbhd change (${failure?.text ?: outcome?.failure?.text}); the next start repairs it.")
            }
        }
        vendor.close()
    }

    private fun submit(task: () -> Unit) {
        try {
            worker.execute {
                try { task() } catch (e: Exception) { AppLog.w("CallControl: vendor task failed: ${e.message}") }
            }
        } catch (e: Exception) {
            AppLog.w("CallControl: vendor task rejected: ${e.message}")
        }
    }

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun loadMarker(): Marker? = HzbhdBtServicePolicy.parseMarker(prefs().getString(MARKER_KEY, null))

    // commit(), not apply(): the marker must be on disk before the first action goes out.
    private fun saveMarker(marker: Marker) = synchronized(MARKER_LOCK) {
        prefs().edit().putString(MARKER_KEY, HzbhdBtServicePolicy.formatMarker(marker)).commit()
    }

    /** Removes the marker only when [session] owns it. Null removes any marker, a garbled one included. */
    private fun clearMarker(session: String?) = synchronized(MARKER_LOCK) {
        if (session == null || HzbhdBtServicePolicy.mayClear(loadMarker(), session)) {
            prefs().edit().remove(MARKER_KEY).commit()
        }
    }

    private companion object {
        // Two instances can overlap across a service restart, and both write one key.
        val MARKER_LOCK = Any()
        const val SUMMARY_MS = 60_000L
        const val VERDICT_NONE = "no session"
        const val PREFS = "call_control"
        const val MARKER_KEY = "hzbhd_marker"
    }
}
