package com.andrerinas.openheadunit.connection.usb

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.aap.AapTransport
import com.andrerinas.openheadunit.connection.AutoConnectHoldPolicy
import com.andrerinas.openheadunit.connection.UsbRecoveryAdmission
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.connection.ConnectionArbiter
import com.andrerinas.openheadunit.connection.ConnectionPriorityPolicy.Owner
import com.andrerinas.openheadunit.connection.ConnectionPriorityPolicy.Tier
import com.andrerinas.openheadunit.connection.ConnectionStage
import com.andrerinas.openheadunit.connection.ConnectionStageTracker
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxPolicy
import com.andrerinas.openheadunit.connection.carplaynative.AndroidIphoneDevice
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeWiring
import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneUsbPolicy
import com.andrerinas.openheadunit.connection.projection.StandardUsbProjectionConnection
import com.andrerinas.openheadunit.main.SettingsActivity
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.ConnectionIssue
import com.andrerinas.openheadunit.utils.ConnectionIssues
import com.andrerinas.openheadunit.utils.ToastUtils
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Master class for USB-related connection functionality.
 */
class UsbLauncherManager(val service: AapService) {

    var isRegistered = false
    private lateinit var receiver: UsbReceiver
    private var noUsbServiceLogged = false

    /**
     * Guards against duplicate [UsbAccessoryMode.connectAndSwitch] calls AND duplicate
     * [connectWithRetry] calls for devices already in accessory mode.
     *
     * Set to `true` synchronously on the main thread before launching any background
     * USB connect/switch coroutine. Checked in [checkAlreadyConnected] to prevent
     * multiple concurrent connection attempts on the same device.
     * Cleared when the owning attempt completes. A failed open inside its retry loop
     * does not free the slot; a disconnect may clear it when no launcher job owns it.
     */
    private val isSwitchingToProjection = AtomicBoolean(false)

    private val attemptLock = Any()
    private data class PendingCheck(
        val force: Boolean,
        val userRequested: Boolean,
        val settingsRestart: CommManager.ConnectionState.Disconnected?,
        val recoveryOwner: Any,
        val accessoryOnly: Boolean,
        // The Save came from the running attempt, not from this scan's own request.
        val inheritedSave: Boolean = false,
        val trigger: UsbPlugInPolicy.Trigger = UsbPlugInPolicy.Trigger.APP_START,
    )
    private var pendingCheck: PendingCheck? = null
    private var accessorySwitchRequested = false
    private var switchesAtBegin = 0L

    fun isSwitchingToProjection() = this.isSwitchingToProjection.get()

    /**
     * True while `UsbAttachedActivity` is running its own AOA switch, so the attach fallback does
     * not start a second one. Deliberately not folded into [isSwitchingToProjection]: that would
     * also silence the accessory-attach connect and the detach re-sync, which are this path's
     * recovery rather than its competition.
     */
    fun isActivitySwitchInFlight() = UsbSwitchClaim.isLive()

    /** Clears an idle launcher slot; a running job releases its own slot on completion. */
    fun setSwitchingToProjection(value: Boolean) {
        val ended = synchronized(attemptLock) {
            if (value) {
                isSwitchingToProjection.set(true)
                return
            }
            // A Disconnected event can be one failed open inside a still-running retry loop.
            // Only that loop's completion may free its slot or drain a re-enumeration check.
            if (attemptJob != null) return
            isSwitchingToProjection.set(false)
            val claim = attemptClaim
            attemptClaim = null
            claim to pendingCheck
        }
        releaseAttempt(ended.first, ended.second)
    }

    private fun releaseAttempt(claim: ConnectionArbiter.Claim?, pending: PendingCheck?) {
        ConnectionArbiter.release(claim, sessionFormed = false)
        if (pending == null) return
        service.serviceScope.launch {
            if (service.isStopping) return@launch
            val request = synchronized(attemptLock) {
                if (pendingCheck !== pending || isSwitchingToProjection.get()) return@launch
                pendingCheck = null
                pending
            }
            val manager = App.provide(service).commManager
            // Exit, Save and a completed handshake revoke the old recovery interval even if
            // their StateFlow events were skipped. Never let a queued manual flag undo Exit.
            if (cancelledByUser || !manager.ownsUsbRecheck(request.recoveryOwner)) return@launch
            var restart = request.settingsRestart
            if (restart != null && (!restart.acceptsSettingsRestart(manager.connectionState.value) ||
                    SystemClock.elapsedRealtime() >= restart.settingsRestartUntilMs)) {
                // A scan that only inherited an expired Save falls back to ordinary admission.
                if (!request.inheritedSave || restart.isSettingsRestartCancelled) return@launch
                restart = null
            }
            // A switch the activity is still running already sent ACC_REQ_START.
            val accessoryOnly = request.accessoryOnly || isActivitySwitchInFlight()
            // AOA changes UsbDevice identity and permission. Replay the scan, not the old
            // connect(device), so the current device list and permission path are used again.
            AppLog.i("UsbLauncher: replaying the USB scan queued during the attempt (accessoryOnly=$accessoryOnly)")
            checkAlreadyConnected(request.force, request.userRequested, restart, accessoryOnly, request.trigger)
        }
    }

    private fun deferCheckWhileSwitching(force: Boolean, userRequested: Boolean,
        settingsRestart: CommManager.ConnectionState.Disconnected?, recoveryOwner: Any,
        accessoryOnly: Boolean, trigger: UsbPlugInPolicy.Trigger): Boolean =
        synchronized(attemptLock) {
            if (!isSwitchingToProjection.get()) {
                pendingCheck = null // A fresh scan consumes any older queued completion scan.
                return@synchronized false
            }
            val previous = pendingCheck?.takeIf { it.recoveryOwner === recoveryOwner }
            val earlierExplicit = previous?.settingsRestart != null && !previous.inheritedSave
            pendingCheck = PendingCheck(force || previous?.force == true,
                userRequested || previous?.userRequested == true,
                settingsRestart ?: attemptSettingsOwner ?: previous?.settingsRestart, recoveryOwner,
                accessoryOnly && previous?.accessoryOnly != false,
                inheritedSave = settingsRestart == null && attemptSettingsOwner != null && !earlierExplicit,
                // A merged scan stays a plug-in only if every scan in it was one.
                trigger = if (previous == null || previous.trigger == UsbPlugInPolicy.Trigger.PLUG_IN) trigger else previous.trigger)
            true
        }

    @Volatile private var attemptClaim: ConnectionArbiter.Claim? = null

    /** Claims the arbiter and marks an attempt in flight; false means a higher attempt holds it. */
    fun beginAttempt(tier: Tier, what: String, settingsRestart: CommManager.ConnectionState.Disconnected? = null): Boolean {
        if (settingsRestart != null && SystemClock.elapsedRealtime() >= settingsRestart.settingsRestartUntilMs) return false
        val claim = if (settingsRestart == null) ConnectionArbiter.claim(tier, Owner.USB, what)
            else App.provide(service).commManager.claimUsb(tier, what, settingsRestart)
        if (claim == null) return false
        synchronized(attemptLock) {
            attemptClaim = claim
            attemptSettingsOwner = settingsRestart
            accessorySwitchRequested = false
            switchesAtBegin = UsbSwitchClaim.switches()
            isSwitchingToProjection.set(true)
        }
        return true
    }

    /** ACC_REQ_START succeeded, but the old normal-mode device may remain on the bus briefly. */
    internal suspend fun noteAccessorySwitchRequested() {
        val job = kotlinx.coroutines.currentCoroutineContext()[Job]
        synchronized(attemptLock) {
            if (attemptJob === job) accessorySwitchRequested = true
        }
    }

    /** A higher attempt took over: end this one without the status pill's X semantics. */
    fun preemptAttempt() {
        // Keep the owner until completion releases its busy flag and claim. A suspended
        // job finishes cancellation later; replacing its identity here would skip cleanup.
        val job = synchronized(attemptLock) { pendingCheck = null; attemptJob }
        job?.cancel()
    }

    /** The status pill's X during a USB attempt: no automatic USB connection until one is asked for. */
    @Volatile var cancelledByUser = false
        private set

    /** The attempt this manager launched last, so the X can end its retry loop too. */
    internal var attemptJob: Job? = null
    private var attemptSettingsOwner: CommManager.ConnectionState.Disconnected? = null
    private var attemptFinished: CompletableDeferred<Unit>? = null

    fun stopForUser() {
        val job = synchronized(attemptLock) {
            cancelledByUser = true
            pendingCheck = null
            attemptJob
        }
        // Keep the owner until completion releases its busy flag and claim.
        job?.cancel()
    }

    /** An explicit ask for USB. No-op unless the X is holding. */
    fun liftUserCancel(reason: String) {
        if (!cancelledByUser) return
        AppLog.i("UsbLauncher: $reason, so the stop from the status pill is lifted.")
        cancelledByUser = false
    }

    fun register() {
        if (isRegistered)
            return

        isRegistered = true
        receiver = UsbReceiver(UsbLauncherListener(this))

        ContextCompat.registerReceiver(
            service, receiver,
            UsbReceiver.createFilter(),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(service, receiver, UsbReceiver.createPermissionFilter(),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun unregister() {
        if (!isRegistered)
            return

        isRegistered = false

        // The record outlives the service: a dialog still on screen answers into UsbPermissionResultReceiver.
        try { service.unregisterReceiver(receiver) } catch (_: Exception) {}
    }

    /**
     * A USB attempt ended with no session. The wireless stack used to clear the pill on its way up
     * or down, and on a cable-only unit it never runs, so the last USB step would stay on screen.
     */
    private fun endUsbAttemptStage() {
        if (App.provide(service).commManager.isConnected) return
        ConnectionStageTracker.clear()
    }

    // Permission dialogs outlive their launch coroutine. Keep Save's original owner until
    // the reply so a cancelled Save cannot return as an unrestricted automatic connection.
    private val permissionOwners = java.util.concurrent.ConcurrentHashMap<String, CommManager.ConnectionState.Disconnected>()

    internal fun takePermissionOwner(device: UsbDevice): CommManager.ConnectionState.Disconnected? =
        permissionOwners.remove(device.deviceName) ?: pendingSettingsRestart()

    private fun sourceOf(tier: Tier, settingsRestart: CommManager.ConnectionState.Disconnected?) =
        UsbPermissionAskPolicy.sourceFor(tier == Tier.USER, settingsRestart != null)

    /**
     * The only place the service decides whether to put up its own permission dialog. It returns
     * ASK only when the path is now marked as asked; the caller then raises the request.
     */
    private fun decideAsk(
        usbManager: UsbManager, device: UsbDevice, source: UsbPermissionAskPolicy.Source, token: String,
    ): UsbPermissionAskPolicy.Action {
        val present = usbManager.deviceList.values.map { it.deviceName }
        val inputs = UsbDeviceCompat.permissionDecisionInputs(
            service, App.provide(service).settings, device, source, present,
        )
        val decision = UsbPermissionAskPolicy.decide(inputs)
        AppLog.i("UsbLauncher: permission for ${UsbDeviceCompat(device).uniqueName} at ${device.deviceName}: $decision")
        if (decision.action != UsbPermissionAskPolicy.Action.ASK) return decision.action
        if (UsbPermissionAsks.claim(device.deviceName, present, source, token)) return UsbPermissionAskPolicy.Action.ASK
        AppLog.i("UsbLauncher: a dialog for ${device.deviceName} is already open; not opening a second")
        return UsbPermissionAskPolicy.Action.ASKED
    }

    private fun askOrWait(
        device: UsbDevice,
        source: UsbPermissionAskPolicy.Source,
        settingsRestart: CommManager.ConnectionState.Disconnected? = null,
        onAsk: () -> Unit = {},
    ): UsbPermissionAskPolicy.Action {
        val usbManager = UsbDeviceCompat.usbManager(service) ?: return UsbPermissionAskPolicy.Action.HOLD
        val token = UsbPermissionAsks.newToken()
        val action = decideAsk(usbManager, device, source, token)
        if (action == UsbPermissionAskPolicy.Action.ASK) {
            onAsk()
            requestPermission(device, token, settingsRestart)
        }
        return action
    }

    private fun requestPermission(
        device: UsbDevice, token: String, settingsRestart: CommManager.ConnectionState.Disconnected? = null,
    ) {
        val usbManager = UsbDeviceCompat.usbManager(service) ?: run {
            UsbPermissionAsks.complete(device.deviceName, token)
            return
        }
        val permissionIntent = UsbReceiver.createPermissionPendingIntent(service, token)
        if (settingsRestart == null) permissionOwners.remove(device.deviceName)
        else permissionOwners[device.deviceName] = settingsRestart

        AppLog.i("Requesting USB permission for ${UsbDeviceCompat(device).uniqueName}")
        ConnectionStageTracker.report(ConnectionStage.USB_SWITCHING)

        try {
            ToastUtils.showToast(service, service.getString(R.string.requesting_usb_permission), Toast.LENGTH_SHORT)
            usbManager.requestPermission(device, permissionIntent)
        } catch (e: Exception) {
            UsbPermissionAsks.complete(device.deviceName, token)
            AppLog.e("Failed to request USB permission: ${e.message}. This device might not support USB permission dialogs.", e)
            ToastUtils.showToast(service, service.getString(R.string.error_usb_permission_failed), Toast.LENGTH_LONG)
        }
    }

    internal fun hasSettingsAttempt(saved: CommManager.ConnectionState.Disconnected): Boolean =
        synchronized(attemptLock) { attemptSettingsOwner === saved && attemptJob != null }

    /** At the recovery deadline, await only this Save's already-admitted physical work. */
    internal suspend fun awaitSettingsAttempt(saved: CommManager.ConnectionState.Disconnected) {
        while (true) {
            val finished = synchronized(attemptLock) {
                if (attemptSettingsOwner !== saved) return
                attemptFinished ?: return
            }
            // Job.join() may return as soon as completion begins, before an IO completion
            // handler frees the slot. Save's fallback must wait for that handoff as well.
            finished.await()
        }
    }

    internal fun pendingSettingsRestart() = App.provide(service).commManager.pendingUsbSettingsRestart()

    private data class RecoveryObservation(
        val deviceName: String, val vendorId: Int, val productId: Int,
        val bus: StaleAccessoryRecoveryPolicy.BusObservation,
        @Volatile var target: UsbRecoveryTarget? = null,
    )
    private val recoveryObservation = AtomicReference<RecoveryObservation?>(null)

    internal fun noteRecoveryDeviceDetached(device: UsbDevice) {
        // The process observer also clears this, but in no fixed order, and recovery reads it next.
        UsbPermissionAsks.noteDetach(device.deviceName)
        val observation = recoveryObservation.get() ?: return
        observation.target?.let { target ->
            target.noteDetach(device.deviceName, device.vendorId, device.productId)
            if (!target.canFollowEnumeration && !target.canRetryUnchangedWithoutIdentity) observation.bus.noteDetach()
        }
        // An unrelated peripheral does not imply re-enumeration. A relevant companion's
        // detach does invalidate identity confidence, including between snapshot checks.
        if (device.deviceName == observation.deviceName && device.vendorId == observation.vendorId &&
            device.productId == observation.productId) observation.bus.noteDetach()
    }

    internal fun describeRecoveryDevice(device: UsbDevice): UsbRecoveryDevice = UsbRecoveryDevice.capture(device)

    internal fun recoveryNowMs(): Long = System.nanoTime() / 1_000_000L

    internal fun recoveryPermissionIntent(token: String): android.app.PendingIntent =
        UsbReceiver.createRecoveryPermissionPendingIntent(service, token)

    private data class RecoveryPermission(val token: String, val path: String,
        val result: CompletableDeferred<Boolean> = CompletableDeferred())
    private val recoveryPermission = AtomicReference<RecoveryPermission?>(null)

    internal fun onRecoveryPermission(token: String, granted: Boolean, device: UsbDevice) {
        val pending = recoveryPermission.get() ?: return
        if (pending.token == token && pending.path == device.deviceName) pending.result.complete(granted)
    }

    private enum class RecoveryPermissionResult { GRANTED, REJECTED, LOST_CANDIDATE }

    /** Permission results only wake the owning recovery; they never launch a general scan. */
    private suspend fun awaitRecoveryPermission(manager: UsbManager, device: UsbDevice,
        deadline: Long, claim: ConnectionArbiter.Claim, stillOwned: () -> Boolean): RecoveryPermissionResult {
        if (manager.hasPermission(device)) return RecoveryPermissionResult.GRANTED
        val request = RecoveryPermission(java.util.UUID.randomUUID().toString(), device.deviceName)
        if (!ConnectionArbiter.runIfHeld(claim) { recoveryPermission.set(request) }) return RecoveryPermissionResult.LOST_CANDIDATE
        try {
            while (SettingsActivity.isVisible && recoveryNowMs() < deadline && stillOwned()) delay(100)
            if (SettingsActivity.isVisible || recoveryNowMs() >= deadline || !stillOwned()) return RecoveryPermissionResult.LOST_CANDIDATE
            val intent = recoveryPermissionIntent(request.token)
            if (decideAsk(manager, device, UsbPermissionAskPolicy.Source.RECOVERY, request.token) == UsbPermissionAskPolicy.Action.ASK) {
                try {
                    manager.requestPermission(device, intent)
                } catch (error: Exception) {
                    UsbPermissionAsks.complete(device.deviceName, request.token)
                    throw error
                }
            }
            while (recoveryNowMs() < deadline && stillOwned()) {
                if (request.result.isCompleted) {
                    if (!request.result.await()) return RecoveryPermissionResult.REJECTED
                    return if (manager.hasPermission(device)) RecoveryPermissionResult.GRANTED
                        else RecoveryPermissionResult.LOST_CANDIDATE
                }
                if (manager.hasPermission(device)) return RecoveryPermissionResult.GRANTED // Manifest auto-grant without a reply.
                delay(100)
            }
            // A denial delivered before candidate invalidation still ends this recovery.
            if (request.result.isCompleted && !request.result.await()) return RecoveryPermissionResult.REJECTED
            return RecoveryPermissionResult.LOST_CANDIDATE
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.w("UsbLauncher: recovery permission request failed: ${error.message}")
            return RecoveryPermissionResult.REJECTED
        } finally {
            // The intent stays live: the dialog can outlive this recovery, and its answer must still end
            // the entry. A late recovery answer is dropped here once the token no longer matches.
            recoveryPermission.compareAndSet(request, null)
        }
    }

    /**
     * Poll for only the failed accessory, including when a ROM omits attach notifications.
     * The original claim remains held through selection and permission; a newer attempt wins.
     */
    private suspend fun reconnectRecoveryTarget(manager: UsbManager, target: UsbRecoveryTarget,
        owner: Any, claim: ConnectionArbiter.Claim, deadline: Long) {
        if (!target.canFollowEnumeration) {
            AppLog.i("UsbLauncher: recovery target has missing or ambiguous identity; not selecting another accessory")
            return
        }
        val comm = App.provide(service).commManager
        val episodeObservation = recoveryObservation.get()
        fun owned() = !cancelledByUser && !service.isStopping &&
            comm.ownsUsbRecheck(owner) && ConnectionArbiter.holds(claim)
        fun select(): UsbDevice? {
            val list = manager.deviceList.values.toList()
            // Binder/descriptor reads must not hold the identity monitor used by detach.
            val permissions = list.associate { it.deviceName to manager.hasPermission(it) }
            val chosen = target.select(list.map(::describeRecoveryDevice)) { permissions[it] == true } ?: return null
            return list.singleOrNull { it.deviceName == chosen.path }?.takeIf {
                UsbDeviceCompat.isInAccessoryMode(it) && UsbDeviceCompat.isConnectable(service, it)
            }
        }
        while (recoveryNowMs() < deadline && owned()) {
            if (SettingsActivity.isVisible) { delay(100); continue }
            val candidate = select()
            if (candidate == null) { delay(100); continue }
            var identity = describeRecoveryDevice(candidate)
            target.retainKnownFields(identity)
            val bus = StaleAccessoryRecoveryPolicy.BusObservation()
            val observation = RecoveryObservation(candidate.deviceName, candidate.vendorId, candidate.productId, bus, target)
            // Arm before permission and re-read after arming, so no cached selection can cross
            // a detach. A late detach for a reused path is conservatively treated as invalidation.
            if (!ConnectionArbiter.runIfHeld(claim) { recoveryObservation.set(observation) }) return
            try {
                fun current(): UsbDevice? = select()?.takeIf { identity.agreesWith(describeRecoveryDevice(it)) }
                if (current() == null) continue
                when (awaitRecoveryPermission(manager, candidate, deadline, claim) {
                    owned() && !bus.hasDetached && current() != null
                }) {
                    RecoveryPermissionResult.REJECTED -> return // Do not retry a user's denial.
                    RecoveryPermissionResult.LOST_CANDIDATE -> {
                        // A disappearing enumeration may return. Conflicting known identity
                        // at its address is not permission to adopt a different device.
                        val atPath = manager.deviceList[candidate.deviceName]
                        if (atPath != null && identity.conflictsWith(describeRecoveryDevice(atPath))) return
                        continue
                    }
                    RecoveryPermissionResult.GRANTED -> Unit
                }
                // Permission may reveal a serial hidden on Android 10+. Pin that additional
                // evidence too, so a later same-path replacement cannot discard it again.
                val fresh = current()
                if (fresh == null) {
                    val atPath = manager.deviceList[candidate.deviceName]
                    if (atPath != null && identity.conflictsWith(describeRecoveryDevice(atPath))) return
                    continue
                }
                identity = describeRecoveryDevice(fresh)
                target.retainKnownFields(identity)
                while (SettingsActivity.isVisible && owned() && recoveryNowMs() < deadline) delay(100)
                if (SettingsActivity.isVisible || recoveryNowMs() >= deadline) return
                if (!owned()) return
                if (bus.hasDetached || !manager.hasPermission(fresh)) continue
                val identityAdmission = target.guard(bus)
                val admission = object : UsbRecoveryAdmission {
                    override fun resolve(manager: UsbManager): UsbDevice? {
                        val device = current()?.takeIf { manager.hasPermission(it) }
                        if (device == null) bus.noteDetach()
                        return device
                    }
                    override fun run(action: () -> Unit): Boolean {
                        if (cancelledByUser || service.isStopping || SettingsActivity.isVisible ||
                            recoveryNowMs() >= deadline) return false
                        // CommManager checks the recovery owner and transferred claim. Do not
                        // test the old claim here: successful admission replaces it deliberately.
                        return identityAdmission.run(action)
                    }
                }
                AppLog.i("UsbLauncher: targeted recovery found ${fresh.deviceName}; reconnecting the matching accessory")
                comm.reconnectUsb(fresh, owner, claim, admission)
                return
            } finally {
                // Keep tracking companion detach events between candidate attempts. The
                // enclosing recovery owns this observer and removes it when the job ends.
                recoveryObservation.compareAndSet(observation, episodeObservation)
            }
        }
        AppLog.i("UsbLauncher: targeted recovery ended without one identifiable accessory")
    }

    private var staleSteps = 0
    private var staleLastStepAtMs = 0L
    private var staleGaveUpOn: String? = null

    /**
     * A USB handshake ended. A failure on a phone still in accessory mode starts the bounded
     * recovery ladder; a success resets it.
     */
    fun onUsbHandshakeEnded(outcome: CommManager.UsbHandshakeOutcome) {
        val commManager = App.provide(service).commManager
        if (outcome.failure == AapTransport.HandshakeFailure.NONE) UsbUserAsk.clear()
        if (!commManager.ownsUsbRecheck(outcome.recoveryOwner)) return
        val failure = outcome.failure
        if (failure == AapTransport.HandshakeFailure.NONE) {
            staleGaveUpOn = null
            staleSteps = 0
            staleLastStepAtMs = 0L
            ConnectionIssues.clear(service, ConnectionIssue.STALE_USB_ACCESSORY)
            return
        }
        val usbManager = UsbDeviceCompat.usbManager(service) ?: return
        // The failure may reach Main after detach or another attachment. Never reset the
        // first accessory on the bus just because the failed device has already disappeared.
        val failedIdentity = outcome.identity ?: describeRecoveryDevice(outcome.device)
        val device = usbManager.deviceList[outcome.device.deviceName]?.takeIf {
            it.vendorId == outcome.device.vendorId && it.productId == outcome.device.productId &&
                UsbDeviceCompat.isInAccessoryMode(it) && UsbDeviceCompat.isConnectable(service, it) &&
                failedIdentity.agreesWith(describeRecoveryDevice(it))
        }
        val now = SystemClock.elapsedRealtime()
        val steps = StaleAccessoryRecoveryPolicy.stepsInEpisode(
            staleSteps, now - staleLastStepAtMs, staleGaveUpOn, device?.deviceName
        )
        if (steps == 0 && staleGaveUpOn != null) {
            AppLog.i("UsbLauncher: the accessory that recovery gave up on has left the bus; recovery can run again")
            staleGaveUpOn = null
            // The next plug-in starts a new episode; old step counts would give it up at once.
            staleSteps = 0
            staleLastStepAtMs = 0L
        }
        val step = StaleAccessoryRecoveryPolicy.decide(failure, device != null, cancelledByUser, steps)
        if (step == StaleAccessoryRecoveryPolicy.Step.GIVE_UP) staleGaveUpOn = device?.deviceName
        val name = device?.let { UsbDeviceCompat(it).uniqueName } ?: "(none)"
        when (step) {
            StaleAccessoryRecoveryPolicy.Step.NONE -> {
                if (cancelledByUser) {
                    AppLog.i("UsbLauncher: stale accessory recovery for $name refused: the status pill's X holds USB")
                } else if (device != null) {
                    AppLog.i("UsbLauncher: handshake failed ($failure) on accessory $name; " +
                        "not a stale-accessory failure, no recovery")
                }
            }
            StaleAccessoryRecoveryPolicy.Step.GIVE_UP -> {
                AppLog.i("UsbLauncher: stale accessory $name: recovery used both steps; a replug is needed")
                // The 3 s reconnect check fails here again and again; a moved stamp would defeat a dismissal.
                ConnectionIssues.raiseOnce(service, ConnectionIssue.STALE_USB_ACCESSORY)
            }
            else -> {
                if (device == null) return
                if (isSwitchingToProjection()) {
                    AppLog.i("UsbLauncher: stale accessory recovery for $name refused: the USB attempt slot is busy")
                    return
                }
                if (!beginAttempt(Tier.USB, "USB recovery of $name")) {
                    AppLog.i("UsbLauncher: stale accessory recovery for $name refused: another attempt holds the arbiter")
                    return
                }
                staleSteps = steps + 1
                staleLastStepAtMs = now
                AppLog.i("UsbLauncher: stale accessory $name: handshake failed ($failure), " +
                    "step $staleSteps of ${StaleAccessoryRecoveryPolicy.MAX_STEPS}: $step")
                runRecoveryStep(usbManager, device, name, step, outcome.recoveryOwner, failedIdentity)
            }
        }
    }

    /** One job, so its completion frees the slot and claim and replays the queued scan. */
    private fun runRecoveryStep(
        usbManager: UsbManager,
        device: UsbDevice,
        name: String,
        step: StaleAccessoryRecoveryPolicy.Step,
        recoveryOwner: Any,
        failedIdentity: UsbRecoveryDevice,
    ) {
        val app = App.provide(service)
        val commManager = app.commManager
        val usbMode = UsbAccessoryMode(usbManager)
        // Exit/Save or a newer connection revokes this owner. Do not acquire a fresh owner
        // after waiting: that would make work from the cancelled recovery valid again.
        val recoveryClaim = checkNotNull(attemptClaim)
        launchAttempt(null, Dispatchers.IO) {
            commManager.awaitDisconnectComplete()
            currentCoroutineContext().ensureActive()
            if (cancelledByUser || service.isStopping || !commManager.ownsUsbRecheck(recoveryOwner) ||
                !ConnectionArbiter.holds(recoveryClaim)) return@launchAttempt
            val busObservation = StaleAccessoryRecoveryPolicy.BusObservation()
            val observationOwner = RecoveryObservation(device.deviceName, device.vendorId, device.productId, busObservation)
            // Arm before the blocking USB request, not after it returns: firmware can
            // detach and reattach entirely inside that call or between two list polls.
            if (!ConnectionArbiter.runIfHeld(recoveryClaim) {
                recoveryObservation.set(observationOwner)
            }) return@launchAttempt
            try {
                ConnectionStageTracker.report(ConnectionStage.USB_SWITCHING)
                val before = usbManager.deviceList
                val current = before[device.deviceName] ?: return@launchAttempt
                if (current.vendorId != device.vendorId || current.productId != device.productId ||
                    !UsbDeviceCompat.isInAccessoryMode(current) || !UsbDeviceCompat.isConnectable(service, current)) return@launchAttempt
                if (busObservation.hasDetached ||
                    !failedIdentity.agreesWith(describeRecoveryDevice(current))) return@launchAttempt
                val target = UsbRecoveryTarget(failedIdentity, before.values.map(::describeRecoveryDevice),
                    before.values.filter { UsbDeviceCompat.isConnectable(service, it) }.map { it.deviceName }.toSet())
                observationOwner.target = target
                val issued = if (step == StaleAccessoryRecoveryPolicy.Step.RESWITCH) {
                    usbMode.connectAndSwitch(current, app.settings.useLibusb).also { if (it) noteAccessorySwitchRequested() }
                } else {
                    usbMode.resetDevice(current)
                }
                val startedAt = recoveryNowMs()
                val deadline = startedAt + StaleAccessoryRecoveryPolicy.DETACH_WAIT_MS + StaleAccessoryRecoveryPolicy.REATTACH_WAIT_MS
                AppLog.i("UsbLauncher: stale accessory $name: $step returned $issued; observing the USB bus")
                // A failed request can still be followed by a delayed detach. Keep the same
                // bounded observation window for both results, rather than reopening stale USB.
                var observation = StaleAccessoryRecoveryPolicy.Observation.WAITING
                while (observation == StaleAccessoryRecoveryPolicy.Observation.WAITING) {
                    delay(100)
                    if (cancelledByUser || service.isStopping || !commManager.ownsUsbRecheck(recoveryOwner) ||
                        !ConnectionArbiter.holds(recoveryClaim)) return@launchAttempt
                    val list = usbManager.deviceList
                    target.observe(list.values.map(::describeRecoveryDevice))
                    val original = list[device.deviceName]
                    val originalPresent = original != null && original.vendorId == device.vendorId &&
                        original.productId == device.productId
                    val reattached = list.any { (key, d) ->
                        (key !in before || key == device.deviceName) && UsbDeviceCompat.isConnectable(service, d)
                    }
                    val elapsed = recoveryNowMs() - startedAt
                    observation = busObservation.update(
                        originalPresent, reattached, elapsed
                    )
                }
                currentCoroutineContext().ensureActive()
                if (cancelledByUser || service.isStopping || !commManager.ownsUsbRecheck(recoveryOwner) ||
                    !ConnectionArbiter.holds(recoveryClaim)) return@launchAttempt
                val elapsed = recoveryNowMs() - startedAt
                when (observation) {
                    StaleAccessoryRecoveryPolicy.Observation.REENUMERATED ->
                        AppLog.i("UsbLauncher: stale accessory $name: $step observed detach and a connectable bus entry after ${elapsed}ms")
                    StaleAccessoryRecoveryPolicy.Observation.NO_CHANGE ->
                        AppLog.i("UsbLauncher: stale accessory $name: no re-enumeration within ${elapsed}ms " +
                            "of $step; trying the handshake once more")
                    else ->
                        AppLog.i("UsbLauncher: stale accessory $name: the phone left the bus after $step " +
                            "and did not come back")
                }
                when (StaleAccessoryRecoveryPolicy.afterObservation(observation)) {
                    // The fallback resolves only the captured target. Ordinary attach requests
                    // stay queued independently and are not converted into recovery authority.
                    StaleAccessoryRecoveryPolicy.FollowUp.RECONNECT_ON_ATTACH ->
                        reconnectRecoveryTarget(usbManager, target, recoveryOwner, recoveryClaim, deadline)
                    StaleAccessoryRecoveryPolicy.FollowUp.RETRY_HANDSHAKE -> {
                        // The last observation and the open are separate operations. Re-read the
                        // bus and permissions; never reuse the pre-reset UsbDevice. Re-enumerated
                        // devices go through the target resolver and its own permission request.
                        val fresh = usbManager.deviceList[device.deviceName]
                        if (target.canFollowEnumeration) {
                            reconnectRecoveryTarget(usbManager, target, recoveryOwner, recoveryClaim, deadline)
                        } else if (target.canRetryUnchangedWithoutIdentity && !busObservation.hasDetached && fresh != null && fresh.vendorId == device.vendorId && fresh.productId == device.productId &&
                            UsbDeviceCompat.isInAccessoryMode(fresh) && UsbDeviceCompat.isConnectable(service, fresh) &&
                            usbManager.hasPermission(fresh) && !SettingsActivity.isVisible) {
                            commManager.reconnectUsb(fresh, recoveryOwner, recoveryClaim, target.guard(busObservation))
                        } else {
                            reconnectRecoveryTarget(usbManager, target, recoveryOwner, recoveryClaim, deadline)
                        }
                    }
                    StaleAccessoryRecoveryPolicy.FollowUp.STOP -> Unit
                }
            } finally {
                // A cancelled step must not remove a newer step's observation window.
                recoveryObservation.compareAndSet(observationOwner, null)
            }
        }
    }

    /** Save may wait for transport retirement; an X pressed meanwhile remains authoritative. */
    fun restartForSettings(state: CommManager.ConnectionState.Disconnected) {
        if (!cancelledByUser) checkAlreadyConnected(force = true, settingsRestart = state)
    }

    internal fun usbChosen(): Boolean = App.provide(service).settings.showsUsb()

    /** A scan sent to the service, such as the attach screen's hand-off. An open Save still owns it. */
    fun checkOnRequest(
        userRequested: Boolean,
        trigger: UsbPlugInPolicy.Trigger = UsbPlugInPolicy.Trigger.APP_START,
        usbNamed: Boolean = false,
    ) {
        if (UsbSelectionPolicy.refusesRequest(usbChosen(), userRequested, usbNamed)) {
            AppLog.i("UsbLauncher: a connect that named no USB device is refused: ${UsbSelectionPolicy.SELECTION_REFUSAL}")
            return
        }
        checkAlreadyConnected(
            force = true,
            userRequested = userRequested,
            settingsRestart = if (userRequested) null else pendingSettingsRestart(),
            trigger = if (userRequested) UsbPlugInPolicy.Trigger.USER else trigger,
        )
    }

    /**
     * Scans currently connected USB devices and connects to any that are already in
     * Android Open Accessory (AOA) mode, or attempts to switch a known device into AOA mode.
     *
     * @param force When `true`, bypasses the [autoConnectLastSession] guard. Use `true` when
     *              called in response to an actual USB attach event or from [UsbAttachedActivity],
     *              because the user has explicitly plugged in a device. Use `false` (default)
     *              for the startup scan in [onCreate].
     * @param userRequested The user asked for this by hand, which lifts the status pill's X.
     * @param accessoryOnly A completed AOA switch already sent ACC_REQ_START. Its deferred scan
     *                      may connect the new accessory, but must not switch the old device again.
     * @param trigger What started the scan. A plug-in switches a normal-mode phone only when
     *                [UsbPlugInPolicy] allows it; an accessory identity is always connected.
     *                The connection type selection is asked first, for every trigger.
     */
    /**
     * Opens, asks for or refuses a CarPlay box. False when [device] is not a box, or the setting
     * is off and the device falls through to the Android Auto rules.
     */
    internal fun handleCarPlayBox(device: UsbDevice, userRequested: Boolean = false): Boolean {
        if (!CarPlayBoxPolicy.isBox(UsbDeviceCompat.describe(device))) return false
        val settings = App.provide(service).settings
        val id = CarPlayBoxPolicy.label(device.vendorId, device.productId)
        AppLog.i("CarPlayBox: box $id attached; setting ${if (settings.carPlayBoxEnabled) "on" else "off"}")
        val usbManager = UsbDeviceCompat.usbManager(service) ?: return false
        val box = service.carPlayBoxManager
        val commManager = App.provide(service).commManager
        val verdict = CarPlayBoxPolicy.attach(
            isBox = true,
            enabled = settings.carPlayBoxEnabled,
            boxSessionLive = box.isLive,
            boxUserExited = box.boxUserExited,
            aaSessionLive = commManager.isConnected ||
                commManager.connectionState.value is CommManager.ConnectionState.Connecting,
            hasPermission = usbManager.hasPermission(device),
            userRequested = userRequested,
        )
        when (verdict) {
            CarPlayBoxPolicy.Attach.NotABox, CarPlayBoxPolicy.Attach.Disabled -> return false
            CarPlayBoxPolicy.Attach.AlreadyLive, CarPlayBoxPolicy.Attach.UserExited ->
                AppLog.i("CarPlayBox: box $id not opened ($verdict)")
            CarPlayBoxPolicy.Attach.RefusedAaLive ->
                AppLog.i("CarPlayBox: refused, an Android Auto session is live")
            CarPlayBoxPolicy.Attach.AskPermission -> askUsbPermission(device, "CarPlayBox")
            CarPlayBoxPolicy.Attach.Open -> {
                val background = CarPlayBoxPolicy.startsInBackground(
                    backgroundBox, device.deviceName, userRequested, box.userExitAgeMs(),
                )
                if (box.start(id, StandardUsbProjectionConnection(usbManager, device), raiseOnPhone = background)) {
                    backgroundBox = null
                    if (background) AppLog.i("CarPlayBox: box $id waits for a phone with no screen")
                    else service.raiseCarPlayBox()
                }
            }
        }
        return true
    }

    /**
     * Hands an iPhone to the native CarPlay session. False when it is no iPhone, or when the setting is off or this unit
     * cannot run native CarPlay (below API 17, no identity), so the device keeps today's handling.
     */
    internal fun handleCarPlayNative(device: UsbDevice): Boolean {
        if (!IphoneUsbPolicy.isIphone(device.vendorId, device.productId, null)) return false
        // The setting comes first: with it off, or unable to run here, no manager is made and nothing of native CarPlay runs.
        if (!CarPlayNativeWiring.enabled(service)) return false
        val native = service.carPlayNativeManager ?: return false
        return native.onAttach(AndroidIphoneDevice(device))
    }

    /** An iPhone's permission answer goes to the native session while the setting is on. False leaves it to the old rules. */
    internal fun handleCarPlayNativePermission(device: UsbDevice, granted: Boolean): Boolean {
        if (!IphoneUsbPolicy.isIphone(device.vendorId, device.productId, null)) return false
        if (!CarPlayNativeWiring.enabled(service)) return false
        val native = service.carPlayNativeManager ?: return false
        native.onPermissionResult(AndroidIphoneDevice(device), granted)
        return true
    }

    /** Only a manager that already exists hears a detach: a detach never makes one, and with none it prints nothing. */
    internal fun handleCarPlayNativeDetach(device: UsbDevice) {
        if (!IphoneUsbPolicy.isIphone(device.vendorId, device.productId, null)) return
        service.carPlayNativeManagerIfMade?.onDetach(AndroidIphoneDevice(device))
    }

    /** One ask for the box and the native session, deduplicated by [UsbPermissionAsks]. [who] prefixes the log. */
    internal fun askUsbPermission(device: UsbDevice, who: String) {
        val usbManager = UsbDeviceCompat.usbManager(service) ?: return
        val present = usbManager.deviceList.values.map { it.deviceName }
        val token = UsbPermissionAsks.newToken()
        if (!UsbPermissionAsks.tryMark(device.deviceName, present, token)) {
            AppLog.i("$who: permission for ${device.deviceName} already asked")
            return
        }
        try {
            usbManager.requestPermission(device, UsbReceiver.createPermissionPendingIntent(service, token))
        } catch (e: Exception) {
            UsbPermissionAsks.complete(device.deviceName, token)
            AppLog.w("$who: the permission request failed: ${e.message}")
        }
    }

    fun checkAlreadyConnected(
        force: Boolean = false,
        userRequested: Boolean = false,
        settingsRestart: CommManager.ConnectionState.Disconnected? = null,
        accessoryOnly: Boolean = false,
        trigger: UsbPlugInPolicy.Trigger = UsbPlugInPolicy.Trigger.APP_START,
    ) {
        val settings = App.provide(service).settings
        val commManager = App.provide(service).commManager
        if (settingsRestart != null && !settingsRestart.acceptsSettingsRestart(commManager.connectionState.value)) return
        // A box is asked for before the AA gates: they would all reject it.
        if (settings.carPlayBoxEnabled) {
            UsbDeviceCompat.usbManager(service)?.deviceList?.values
                ?.filter { CarPlayBoxPolicy.isBox(UsbDeviceCompat.describe(it)) }
                ?.forEach { handleCarPlayBox(it) }
            if (service.carPlayBoxManager.isLive) return
        }
        // An iPhone too: some firmware sends its attach to its own app only, so the list is scanned as well.
        if (CarPlayNativeWiring.enabled(service)) {
            UsbDeviceCompat.usbManager(service)?.deviceList?.values
                ?.filter { it.vendorId == IphoneUsbPolicy.APPLE_VENDOR_ID }
                ?.forEach { handleCarPlayNative(it) }
            if (service.carPlayNativeManager?.isLive == true) return
        }
        val lastSession = settings.autoConnectLastSession
        val singleUsb = settings.autoConnectSingleUsbDevice
        val usbAutoStart = settings.effectiveAutoStartOnUsb

        if (!force && !lastSession && !singleUsb && !usbAutoStart) return
        // A new button press may lift an earlier X even while cancelled work is unwinding.
        // A later X clears the pending request again before it can replay.
        if (userRequested) liftUserCancel("a USB connection was asked for")
        val askAgeMs = UsbUserAsk.ageMs()
        val selection = UsbSelectionPolicy.automaticVerdict(settings.showsUsb(), userRequested, askAgeMs)
        logSelectionVerdict(trigger, selection, askAgeMs)
        if (selection == UsbSelectionPolicy.AutoVerdict.REFUSE) return
        // Refused before any deferral: a held plug-in would come back as an ungated check.
        if (refusesPlugIn(trigger, settings)) return
        if (commManager.isConnected) {
            commManager.deferUsbCheckForConnectionAttempt()
            return
        }
        if (deferCheckWhileSwitching(force, userRequested, settingsRestart, commManager.usbRecheckOwner(), accessoryOnly, trigger)) return
        if (commManager.deferUsbCheckForConnectionAttempt()) return

        val tier = if (userRequested) Tier.USER else Tier.USB
        when (AutoConnectHoldPolicy.decide(
            settingsVisible = SettingsActivity.isVisible,
            sessionLive = false, // Returned above.
            cancelledByUser = cancelledByUser,
            userRequested = userRequested,
            // Save already requested this reconnection. Keep the ordinary cancel check and
            // foreground policy; only the settings-screen hold is lifted for this scan.
            settingsRestart = settingsRestart != null,
        )) {
            AutoConnectHoldPolicy.Verdict.HOLD_FOR_SETTINGS -> {
                AppLog.i("UsbLauncher: USB auto-connect held while the settings screen is open; " +
                    "checking again when it closes.")
                service.holdUsbCheckForSettings(trigger)
                return
            }
            AutoConnectHoldPolicy.Verdict.CANCELLED_BY_USER -> {
                AppLog.i("UsbLauncher: USB auto-connect refused: the status pill's X holds it " +
                    "until the USB button.")
                return
            }
            AutoConnectHoldPolicy.Verdict.PROCEED -> Unit
        }

        val usbManager = UsbDeviceCompat.usbManager(service) ?: run {
            if (!noUsbServiceLogged) AppLog.i("UsbLauncher: this unit has no USB service; USB connections are unavailable")
            noUsbServiceLogged = true
            return
        }
        UsbDeviceDiagnostics.logDeviceList(service, usbManager, "service scan (force=$force)")
        val deviceList = usbManager.deviceList.values.filter { UsbDeviceCompat.isConnectable(service, it) }

        // Check for devices already in accessory mode first.
        // After AOA switch the device re-enumerates and appears as a new USB device — we must
        // request permission for this new device before openDevice(), or SecurityException occurs.
        val dead = DeadUsbEntries.snapshot()
        val picked = DeadUsbEntryPolicy.pickAccessory(usbEntries(deviceList), dead)
        deviceList.filter { it.deviceName in dead && it.deviceName != picked?.path }
            .forEach { AppLog.i("UsbLauncher: passing over the dead entry ${it.deviceName}") }
        for (device in deviceList) {
            if (device.deviceName == picked?.path) {
                val deviceName = UsbDeviceCompat(device).uniqueName
                AppLog.i("Found device already in accessory mode: $deviceName")
                if (!beginAttempt(tier, "USB $deviceName", settingsRestart)) return
                ConnectionStageTracker.beginAttempt(ConnectionStage.USB_ATTACHED)
                launchAttempt(settingsRestart) {
                    if (awaitAccessoryPermission(usbManager, device, deviceName, settingsRestart, tier)) {
                        connectWithRetry(device, tier = tier, settingsRestart = settingsRestart)
                    }
                }
                return
            }
        }

        // ACC_REQ_START can return before USB detach/attach updates deviceList. A successful
        // switch's pending scan may connect an accessory already visible, but must wait for the
        // attach event if only the old normal-mode device remains. No second switch is sent.
        if (accessoryOnly) return

        // Last-session mode: reconnect to a known/allowed device
        if (lastSession) {
            for (device in deviceList) {
                val deviceCompat = UsbDeviceCompat(device)
                if (settings.isConnectingDevice(deviceCompat)) {
                    if (usbManager.hasPermission(device)) {
                        AppLog.i("Found known USB device with permission: ${deviceCompat.uniqueName}. Switching to accessory mode.")
                        if (!beginAttempt(tier, "USB switch of ${deviceCompat.uniqueName}", settingsRestart)) return
                        ConnectionStageTracker.beginAttempt(ConnectionStage.USB_ATTACHED)
                        ConnectionStageTracker.report(ConnectionStage.USB_SWITCHING)
                        val usbMode = UsbAccessoryMode(usbManager)
                        launchAttempt(settingsRestart, Dispatchers.IO) {
                            if (usbMode.connectAndSwitch(device, settings.useLibusb)) {
                                noteAccessorySwitchRequested()
                                AppLog.i("Successfully requested switch to accessory mode for ${deviceCompat.uniqueName}")
                            } else {
                                AppLog.w("connectAndSwitch failed for ${deviceCompat.uniqueName}")
                            }
                        }
                        return
                    } else {
                        AppLog.i("Found known USB device but no permission: ${deviceCompat.uniqueName}")
                        askOrWait(device, sourceOf(tier, settingsRestart), settingsRestart)
                        return
                    }
                }
            }
        }

        // USB auto-start mode: attempt AOA switch for any single non-accessory device
        if (usbAutoStart) {
            val nonAccessoryDevices = deviceList.filter { !UsbDeviceCompat.isInAccessoryMode(it) }
            if (nonAccessoryDevices.size == 1) {
                performSingleConnect(nonAccessoryDevices[0], tier, settingsRestart)
                return
            }
        }

        // Single-USB mode: connect if there's exactly one candidate device.
        // If the user has marked specific devices as "Allowed" in the USB list,
        // only count those — so non-AA peripherals (dashcams, USB audio, etc.)
        // don't prevent auto-connect. Falls back to counting all devices when
        // no devices have been explicitly allowed (fresh install).
        if (singleUsb) {
            val nonAccessoryDevices = deviceList.filter { !UsbDeviceCompat.isInAccessoryMode(it) }
            val allowed = settings.allowedDevices
            val candidates = if (allowed.isNotEmpty()) {
                nonAccessoryDevices.filter { allowed.contains(UsbDeviceCompat(it).uniqueName) }
            } else {
                nonAccessoryDevices
            }
            if (allowed.isNotEmpty() && candidates.size != nonAccessoryDevices.size) {
                AppLog.i("Single USB auto-connect: ${nonAccessoryDevices.size} USB device(s) present, ${candidates.size} allowed")
            }
            if (candidates.size == 1) {
                performSingleConnect(candidates[0], tier, settingsRestart)
                return
            }
        }

        // Fallback: if force=true and exactly one Android phone is attached in normal mode,
        // switch it to accessory mode. This handles cases where UsbAttachedActivity didn't fire.
        //
        // [BUG_FIX] This used to require vendor id 0x18D1, so it fired for a Pixel and for nothing
        // else; every other make reached the end of this function having done nothing and could
        // only be connected by hand. deviceList is already isAndroidDevice()-filtered.
        if (force) {
            val nonAccessoryDevices = deviceList.filter { !UsbDeviceCompat.isInAccessoryMode(it) }
            val allowList = settings.allowedDevices
            val candidates = nonAccessoryDevices.filter {
                val isGoogleOrDongle = UsbAttachPolicy.isGoogleOrDongleVendor(
                    vendorId = it.vendorId,
                    productName = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) it.productName else null,
                    manufacturerName = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) it.manufacturerName else null,
                )
                UsbAttachPolicy.shouldAttemptAoaSwitch(
                    isGoogleVendor = isGoogleOrDongle,
                    autoStartOnUsb = settings.autoStartOnUsb,
                    allowListConfigured = allowList.isNotEmpty(),
                    deviceAllowed = settings.isConnectingDevice(UsbDeviceCompat(it)),
                )
            }
            if (candidates.size == 1) {
                AppLog.i("Fallback: force=true and found single normal-mode Android device ${UsbDeviceCompat(candidates[0]).uniqueName}. Switching to accessory mode.")
                performSingleConnect(candidates[0], tier, settingsRestart)
            } else if (candidates.isNotEmpty()) {
                AppLog.i("Fallback: force=true but ${candidates.size} candidate USB devices are attached; not guessing which is the phone")
            }
        }
    }

    /** Logs one line per connectable device when the connection type selection refused or let through a check. */
    private fun logSelectionVerdict(trigger: UsbPlugInPolicy.Trigger, verdict: UsbSelectionPolicy.AutoVerdict, ageMs: Long?) {
        if (verdict == UsbSelectionPolicy.AutoVerdict.PASS) return
        val devices = UsbDeviceCompat.usbManager(service)?.deviceList?.values
            ?.filter { UsbDeviceCompat.isConnectable(service, it) }.orEmpty()
        for (device in devices) {
            val name = UsbDeviceCompat(device).uniqueName
            if (verdict == UsbSelectionPolicy.AutoVerdict.REFUSE) {
                AppLog.i("UsbLauncher: not connecting $name ($trigger): ${UsbSelectionPolicy.SELECTION_REFUSAL}")
            } else {
                AppLog.i("UsbLauncher: $name ($trigger) ${UsbSelectionPolicy.SELECTION_ASK_PASS} ($ageMs ms ago)")
            }
        }
    }

    /** A plug-in with Connect when plugged in off and no accessory identity present switches nothing. */
    private fun refusesPlugIn(trigger: UsbPlugInPolicy.Trigger, settings: Settings): Boolean {
        if (UsbPlugInPolicy.maySwitchNormal(trigger, settings.usbConnectOnPlugIn, settings.listenForUsbDevices,
                service.uncleanSessionEndAgoMs())) return false
        val devices = UsbDeviceCompat.usbManager(service)?.deviceList?.values
            ?.filter { UsbDeviceCompat.isConnectable(service, it) } ?: return true
        if (DeadUsbEntryPolicy.pickAccessory(usbEntries(devices), DeadUsbEntries.snapshot()) != null) return false
        val reason = if (settings.listenForUsbDevices) "Connect when plugged in is off"
            else "Detect plugged-in phones/AA dongles is off"
        for (device in devices) {
            AppLog.i("UsbLauncher: not switching ${UsbDeviceCompat(device).uniqueName} on a plug-in: $reason")
        }
        return true
    }

    /** A seam: a JVM test has no device names below API 21. */
    internal var describeEntry: (UsbDevice) -> DeadUsbEntryPolicy.Entry = UsbDeviceCompat::entry

    private fun usbEntries(devices: Collection<UsbDevice>) = devices.map(describeEntry)

    /** The accessory a retry opens next. Null when the round ends here. */
    private fun retryTarget(usbManager: UsbManager, device: UsbDevice,
        settingsRestart: CommManager.ConnectionState.Disconnected?): UsbDevice? {
        val connectable = usbManager.deviceList.values.filter { UsbDeviceCompat.isConnectable(service, it) }
        val matches = connectable.filter {
            UsbDeviceCompat.isInAccessoryMode(it) &&
                UsbDeviceCompat.getUniqueName(it) == UsbDeviceCompat.getUniqueName(device)
        }
        val dead = DeadUsbEntries.snapshot()
        val entries = usbEntries(matches)
        if (DeadUsbEntryPolicy.standsDown(entries, usbEntries(connectable), dead)) {
            AppLog.i("UsbLauncher: stopping USB retry, ${device.deviceName} is a dead entry and the device is " +
                "listed in normal mode; scanning again")
            // Queued behind this attempt and replayed when it ends.
            checkAlreadyConnected(force = true, settingsRestart = settingsRestart,
                trigger = UsbPlugInPolicy.Trigger.RECONNECT)
            return null
        }
        val usable = DeadUsbEntryPolicy.liveOrAll(entries, dead).map { it.path }.toSet()
        val candidates = matches.filter { it.deviceName in usable }
        return candidates.firstOrNull { it.deviceName == device.deviceName }
            ?: candidates.singleOrNull()
            ?: run {
                AppLog.i("UsbLauncher: stopping USB retry — ${UsbDeviceCompat.getUniqueName(device)} is no longer in accessory mode")
                null
            }
    }

    /** Bind before dispatch so revoking Save also cancels a queued permission wait or retry. */
    internal fun launchAttempt(
        settingsRestart: CommManager.ConnectionState.Disconnected?,
        context: CoroutineContext = EmptyCoroutineContext,
        block: suspend CoroutineScope.() -> Unit,
    ) {
        val claim = attemptClaim
        val job = service.serviceScope.launch(context, start = CoroutineStart.LAZY) {
            val manager = App.provide(service).commManager
            if (settingsRestart == null || (settingsRestart.acceptsSettingsRestart(manager.connectionState.value) &&
                SystemClock.elapsedRealtime() < settingsRestart.settingsRestartUntilMs)) block()
        }
        val finished = CompletableDeferred<Unit>()
        synchronized(attemptLock) {
            attemptSettingsOwner = settingsRestart
            attemptJob = job
            attemptFinished = finished
        }
        job.invokeOnCompletion {
            try {
                // Cancellation may run before the body starts. Release only this attempt's claim;
                // an old completion must not clear a replacement USB attempt's busy flag.
                val pending = synchronized(attemptLock) {
                    if (attemptJob !== job || attemptClaim !== claim) return@invokeOnCompletion
                    attemptJob = null
                    attemptSettingsOwner = null
                    attemptFinished = null
                    attemptClaim = null
                    isSwitchingToProjection.set(false)
                    if (accessorySwitchRequested || UsbSwitchClaim.switches() != switchesAtBegin) {
                        pendingCheck = pendingCheck?.copy(accessoryOnly = true)
                    }
                    accessorySwitchRequested = false
                    pendingCheck
                }
                endUsbAttemptStage()
                releaseAttempt(claim, pending)
            } finally { finished.complete(Unit) }
        }
        settingsRestart?.trackSettingsLaunch(job)
        job.start()
    }

    private fun performSingleConnect(device: UsbDevice, tier: Tier, settingsRestart: CommManager.ConnectionState.Disconnected? = null) {
        val settings = App.provide(service).settings
        val usbManager = UsbDeviceCompat.usbManager(service) ?: return

        if (usbManager.hasPermission(device)) {
            val deviceName = UsbDeviceCompat(device).uniqueName
            AppLog.i("Single USB auto-connect: connecting to $deviceName")
            if (!beginAttempt(tier, "USB switch of $deviceName", settingsRestart)) return
            val usbMode = UsbAccessoryMode(usbManager)
            launchAttempt(settingsRestart, Dispatchers.IO) {
                if (usbMode.connectAndSwitch(device, settings.useLibusb)) {
                    noteAccessorySwitchRequested()
                    AppLog.i("Successfully requested switch to accessory mode for single USB device. Waiting for re-enumeration...")
                } else {
                    AppLog.w("Single USB auto-connect: connectAndSwitch failed for $deviceName")
                }
            }
        } else {
            AppLog.i("Single USB auto-connect: device found but no permission")
            askOrWait(device, sourceOf(tier, settingsRestart), settingsRestart)
        }
    }

    /**
     * Wait briefly for the manifest auto-grant on a freshly re-enumerated 0x2D00 before falling
     * back to a dialog. The grant arrives with the activity the system launches for the attach, so
     * the service's own receiver reaches this a few hundred ms early and used to raise a prompt the
     * dongle did not stay in accessory mode long enough to answer.
     */
    private suspend fun awaitAccessoryPermission(
        usbManager: UsbManager,
        device: UsbDevice,
        deviceName: String,
        settingsRestart: CommManager.ConnectionState.Disconnected?,
        tier: Tier = Tier.USB,
    ): Boolean {
        if (usbManager.hasPermission(device)) return true

        val startedAt = System.currentTimeMillis()
        while (UsbAccessoryHandoffPolicy.shouldKeepPollingForPermission(System.currentTimeMillis() - startedAt)) {
            delay(UsbAccessoryHandoffPolicy.PERMISSION_POLL_INTERVAL_MS)
            if (usbManager.hasPermission(device)) {
                AppLog.i("Accessory-mode permission arrived after ${System.currentTimeMillis() - startedAt}ms: $deviceName")
                ConnectionStageTracker.report(ConnectionStage.PHONE_ANSWERED)
                return true
            }
        }

        val action = askOrWait(device, sourceOf(tier, settingsRestart), settingsRestart) {
            AppLog.i("UsbLauncher: Accessory-mode device has no permission (re-enumerated); requesting permission: $deviceName")
        }
        if (action == UsbPermissionAskPolicy.Action.DEFER) {
            AppLog.i("UsbLauncher: Accessory-mode device has no permission yet; the ask is deferred to Android (its chooser or another app's default): $deviceName")
        }
        return false
    }

    /**
     * Attempts a USB connection up to [maxRetries] times with a 1.5 s delay between attempts.
     *
     * USB accessories occasionally fail on the first attach (the device hasn't fully
     * enumerated yet), so retrying is necessary for reliability.
     */
    suspend fun connectWithRetry(
        device: UsbDevice,
        maxRetries: Int = 3,
        tier: Tier = Tier.USB,
        settingsRestart: CommManager.ConnectionState.Disconnected? = null,
    ) {
        val commManager = App.provide(service).commManager
        var retryCount = 0
        var success = false

        while (retryCount <= maxRetries && !success) {
            if (retryCount > 0) {
                AppLog.i("Retrying USB connection (attempt ${retryCount + 1}/$maxRetries)...")
                delay(1500)
                // A USB reattach during the delay could have already started a new connection;
                // bail out to avoid two parallel retry loops competing on the same device.
                if (commManager.isConnected ||
                    commManager.connectionState.value is CommManager.ConnectionState.Connecting) return
            }
            if (settingsRestart != null && !settingsRestart.acceptsSettingsRestart(commManager.connectionState.value)) return
            val currentDevice = if (settingsRestart == null) {
                if (retryCount == 0) device else {
                    val usbManager = UsbDeviceCompat.usbManager(service)
                    if (usbManager?.deviceList == null) {
                        device
                    } else {
                        val fresh = retryTarget(usbManager, device, null) ?: return
                        if (fresh !== device && !usbManager.hasPermission(fresh)) {
                            AppLog.i("UsbLauncher: stopping USB retry — re-enumerated ${fresh.deviceName} awaits permission")
                            return
                        }
                        fresh
                    }
                }
            } else {
                if (SystemClock.elapsedRealtime() >= settingsRestart.settingsRestartUntilMs) return
                val usbManager = UsbDeviceCompat.usbManager(service) ?: return
                // AOA re-enumeration changes UsbDevice and permission even for the same phone.
                // Prefer the same bus entry; accept a unique identity match, never guess between
                // two identical devices. If it vanished, the next attach owns the retry.
                val fresh = retryTarget(usbManager, device, settingsRestart) ?: return
                if (!awaitAccessoryPermission(usbManager, fresh, UsbDeviceCompat.getUniqueName(fresh), settingsRestart, tier)) return
                if (SystemClock.elapsedRealtime() >= settingsRestart.settingsRestartUntilMs ||
                    !settingsRestart.acceptsSettingsRestart(commManager.connectionState.value)) return
                fresh
            }
            commManager.connect(currentDevice, tier, expectedState = settingsRestart)
            success = commManager.connectionState.value is CommManager.ConnectionState.Connected
            retryCount++
        }
    }


    companion object {

        /** Delay before AapService tries to handle a normal-mode USB attach as a fallback
         *  when UsbAttachedActivity doesn't fire (common on Chinese MediaTek headunits). */
        const val ATTACH_FALLBACK_DELAY_MS = 2000L

        /** The box the attach screen handed to a stopped service, until its session starts. */
        @Volatile var backgroundBox: String? = null

        /** The user stopped the service with a phone in the box; cleared when a service starts. */
        @Volatile var boxPhoneLeftPlugged = false
    }
}
