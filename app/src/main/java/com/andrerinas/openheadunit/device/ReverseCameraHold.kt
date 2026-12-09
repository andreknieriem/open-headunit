package com.andrerinas.openheadunit.device

import com.andrerinas.openheadunit.utils.AppLog

/**
 * Holds automatic raises of our screens while the rear camera owns the screen, and remembers what
 * it held. Pure state on a caller-supplied clock. One process instance, a fresh one per test.
 */
class ReverseCameraHold {
    enum class Owed { NONE, HOME, BLUETOOTH_HOME, PROJECTION }
    enum class ReturnCause { OURS, USER, UNIT }

    var armed = false
        private set
    var owed = Owed.NONE
        private set
    var lastValue: Int? = null
        private set
    var onRaiseOwed: ((Owed, String) -> Unit)? = null
    var projectionInFront: (() -> Boolean)? = null

    private var armedAtMs = 0L
    private var lastValueAtMs = 0L
    private var zeroSinceMs: Long? = null
    private var preArmSinceMs: Long? = null
    private var preArmLogged = false
    private var preArmHeldAtMs: Long? = null
    private var lastStartAtMs: Long? = null
    private var lastAutoRaiseAtMs: Long? = null

    fun arm(nowMs: Long) {
        // A raise held before the arm is owed for the pre-arm window only.
        preArmHeldAtMs?.let { if (nowMs - it >= PRE_ARM_LIMIT_MS) owed = Owed.NONE }
        preArmHeldAtMs = null
        armed = true
        armedAtMs = nowMs
        lastValue = null
        lastValueAtMs = 0L
        zeroSinceMs = null
        preArmSinceMs = null
        preArmLogged = false
    }

    /** Back to the initial state with no replay. The stamps belong to other callers and stay. */
    fun disarm() {
        armed = false
        armedAtMs = 0L
        lastValue = null
        lastValueAtMs = 0L
        zeroSinceMs = null
        preArmSinceMs = null
        preArmLogged = false
        preArmHeldAtMs = null
        owed = Owed.NONE
    }

    /** A reading with a value. A missed answer never reaches here, so it keeps the last value and its time. */
    fun record(value: Int, nowMs: Long) {
        if (value == 0 && lastValue == 1) zeroSinceMs = nowMs
        if (value != 0) zeroSinceMs = null
        lastValue = value
        lastValueAtMs = nowMs
    }

    fun holds(nowMs: Long): Boolean {
        if (!armed) return false
        val value = lastValue ?: return nowMs - armedAtMs < FIRST_READING_LIMIT_MS
        return when (value) {
            0 -> zeroSinceMs?.let { nowMs - it < RELEASE_SETTLE_MS } ?: false
            else -> nowMs - lastValueAtMs < STALE_MS
        }
    }

    /** Covers a receiver that starts the service before the hack arms. Bounded, once per arm or disarm. */
    fun heldBeforeArm(configured: Boolean, nowMs: Long): Boolean {
        if (!configured || armed) return false
        val since = preArmSinceMs ?: nowMs.also { preArmSinceMs = it }
        if (nowMs - since < PRE_ARM_LIMIT_MS) {
            preArmHeldAtMs = nowMs
            return true
        }
        if (!preArmLogged) {
            preArmLogged = true
            AppLog.i("ProjectionRaiseGate: the Tengshi hold did not start, raising as today")
        }
        return false
    }

    /** PROJECTION wins over BLUETOOTH_HOME, which wins over HOME. */
    fun markOwed(opensProjection: Boolean, bluetooth: Boolean = false) {
        if (opensProjection) owed = Owed.PROJECTION
        else if (bluetooth && owed != Owed.PROJECTION) owed = Owed.BLUETOOTH_HOME
        else if (owed == Owed.NONE) owed = Owed.HOME
    }

    fun takeOwed(): Owed = owed.also { owed = Owed.NONE }

    fun noteStart(nowMs: Long) { lastStartAtMs = nowMs }

    fun noteAutoRaise(nowMs: Long) { lastAutoRaiseAtMs = nowMs }

    fun returnCause(nowMs: Long): ReturnCause = when {
        lastAutoRaiseAtMs?.let { nowMs - it <= CAUSE_WINDOW_MS } == true -> ReturnCause.OURS
        lastStartAtMs?.let { nowMs - it <= CAUSE_WINDOW_MS } == true -> ReturnCause.USER
        else -> ReturnCause.UNIT
    }

    companion object {
        const val FIRST_READING_LIMIT_MS = 2_000L
        const val STALE_MS = 1_000L
        const val RELEASE_SETTLE_MS = 1_000L
        const val PRE_ARM_LIMIT_MS = 5_000L
        private const val CAUSE_WINDOW_MS = 2_000L

        val process = ReverseCameraHold()

        fun replayFor(owed: Owed, sessionLive: Boolean, projectionInFront: Boolean): Owed = when {
            owed == Owed.NONE -> Owed.NONE
            sessionLive -> if (projectionInFront) Owed.NONE else Owed.PROJECTION
            owed == Owed.HOME || owed == Owed.BLUETOOTH_HOME -> owed
            else -> Owed.NONE
        }
    }
}
