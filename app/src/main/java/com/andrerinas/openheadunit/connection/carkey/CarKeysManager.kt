package com.andrerinas.openheadunit.connection.carkey

import android.content.Context
import com.andrerinas.openheadunit.utils.AppLog

open class CarKeysManager(
    private val all: Array<CarKeyReceiver> = CarKeyReceiver.newDefaultReceivers(),
) {

    private val registered: MutableSet<CarKeyReceiver> = mutableSetOf()

    @Volatile private var isSessionActive = false
    @Volatile private var isCarPlayKind = false
    @Volatile private var isLearningActive = false
    private var projectionFront: ProjectionFront? = null

    val isLearning: Boolean get() = isLearningActive

    /** A CarPlay session, box or native, is live. */
    val isCarPlaySession: Boolean get() = isSessionActive && isCarPlayKind

    @Volatile private var assignDialogOpen = false
    val isAssignDialogOpen: Boolean get() = assignDialogOpen

    /** Tells the service to reach, or release, the media button route. */
    var onLearnStateChanged: (() -> Unit)? = null

    /**
     * Registers baseline (non-session-scoped) receivers like CarKeyBroadcastReceiver and CarBydReceiver.
     * Safe to run throughout AapService lifecycle because they do not hijack system focus.
     */
    fun registerIdleReceivers(context: Context) {
        try {
            for (r in all) {
                if (r.isSessionScoped || !r.isSupportedOn(context))
                    continue

                if (!registered.contains(r)) {
                    register(r, context)
                }
            }
            AppLog.d("CarKeysManager: ${registered.size} idle CarKeyReceivers registered")
        } catch (e: Exception) {
            AppLog.e("CarKeysManager: Failed to register idle CarKeyReceivers", e)
        }
    }

    /**
     * Called when projection session connects. Registers session-scoped receivers (e.g. CarFYTReceiver).
     * A receiver left from an earlier session kind that this kind does not want is released first.
     */
    open fun onSessionStarted(context: Context, carPlay: Boolean) {
        isSessionActive = true
        isCarPlayKind = carPlay
        unregisterSessionReceivers()
        registerSessionReceivers(context)
    }

    /**
     * Called when projection session disconnects. Unregisters session-scoped receivers unless key learning is active.
     */
    open fun onSessionEnded() {
        isSessionActive = false
        isCarPlayKind = false
        unregisterSessionReceivers()
    }

    /**
     * Called by KeymapFragment onResume to allow learning keys from session-scoped receivers (like FYT)
     * while in the settings screen.
     */
    fun startLearning(context: Context) {
        isLearningActive = true
        registerIdleReceivers(context)
        registerSessionReceivers(context)
        onLearnStateChanged?.invoke()
    }

    /**
     * Called by KeymapFragment onPause to release session-scoped receivers when leaving the key learning screen.
     */
    fun stopLearning() {
        isLearningActive = false
        unregisterSessionReceivers()
        onLearnStateChanged?.invoke()
    }

    fun setAssignDialogOpen(open: Boolean) {
        assignDialogOpen = open
        onLearnStateChanged?.invoke()
    }

    /** The projection in front, or null. A receiver that registers later gets it too. */
    fun setProjectionFront(front: ProjectionFront?) {
        projectionFront = front
        registered.forEach { it.onProjectionFront(front) }
    }

    /** Not kept for a later receiver: a replay could take a source the driver chose since. */
    fun reclaimRan() {
        registered.forEach { it.onReclaimRan() }
    }

    private fun register(receiver: CarKeyReceiver, context: Context) {
        receiver.register(context)
        registered.add(receiver)
        projectionFront?.let { receiver.onProjectionFront(it) }
    }

    private fun registerSessionReceivers(context: Context) {
        try {
            for (r in all) {
                if (!r.isSessionScoped || !wantsSessionReceiver(r.servesLearning, isSessionActive, isLearningActive, r.servesCarPlay, isCarPlayKind) ||
                    !r.isSupportedOn(context))
                    continue

                if (!registered.contains(r)) {
                    register(r, context)
                    AppLog.i("CarKeysManager: Registered session-scoped receiver ${r.javaClass.simpleName}")
                }
            }
        } catch (e: Exception) {
            AppLog.e("CarKeysManager: Failed to register session-scoped CarKeyReceivers", e)
        }
    }

    /** Unregisters each session-scoped receiver that neither the session nor the keymap screen wants now. */
    private fun unregisterSessionReceivers() {
        val toRemove = registered.filter {
            it.isSessionScoped && !wantsSessionReceiver(it.servesLearning, isSessionActive, isLearningActive, it.servesCarPlay, isCarPlayKind)
        }
        for (r in toRemove) {
            try {
                r.unregister()
                AppLog.i("CarKeysManager: Unregistered session-scoped receiver ${r.javaClass.simpleName}")
            } catch (e: Exception) {
                AppLog.e("CarKeysManager: Failed to unregister session-scoped receiver ${r.javaClass.simpleName}", e)
            }
            registered.remove(r)
        }
    }

    /**
     * Full teardown on AapService destroy.
     */
    fun unregisterAll() {
        isSessionActive = false
        try {
            for (r in registered) {
                try {
                    r.unregister()
                } catch (e: Exception) {
                    AppLog.e("CarKeysManager: Failed to unregister ${r.javaClass.simpleName}", e)
                }
            }
        } finally {
            registered.clear()
        }
    }

    /** Backward compatibility alias */
    fun registerReceivers(context: Context) {
        registerIdleReceivers(context)
    }

    /** Backward compatibility alias */
    fun unregisterReceivers() {
        unregisterAll()
    }

    fun isSUNeeded(): Boolean {
        return registered.any { it.isSUNeeded }
    }

    companion object {
        /**
         * A session-scoped receiver runs during a session, unless it is a CarPlay session and the
         * receiver does not serve CarPlay. It runs for the keymap screen if it serves learning.
         */
        internal fun wantsSessionReceiver(
            servesLearning: Boolean, sessionActive: Boolean, learning: Boolean,
            servesCarPlay: Boolean, carPlaySession: Boolean,
        ): Boolean = (sessionActive && (servesCarPlay || !carPlaySession)) || (learning && servesLearning)
    }
}
