package com.andrerinas.openheadunit.connection.wifi.direct

/**
 * What to do about a group create that failed because the unit was locked.
 *
 * From Android 10 on, a create is answered only for an app that may use location at that moment.
 * Behind the lock screen an app allowed it "while in use" may not, so every create comes back as an
 * internal error and says nothing about the unit. Measured on an Android 10 unit: no group for the
 * two minutes it stayed locked, and a normal one as soon as it was asked for after the unlock.
 */
object LockedCreateRetryPolicy {

    /** The app has to be back in front before the create is asked for, and that trails the unlock. */
    const val RETRY_DELAY_MS = 1_500L

    /** A create asked for behind the lock screen can still fail this long after the unlock. */
    const val UNLOCK_SETTLE_MS = 4_000L

    enum class Action { NONE, RETRY_ON_UNLOCK, RETRY_SOON }

    /** [unlockedAtMs] is 0 when no unlock was seen; [locked] is null when it cannot be read. */
    fun afterFailure(locked: Boolean?, unlockedAtMs: Long, nowMs: Long): Action = when {
        locked == true -> Action.RETRY_ON_UNLOCK
        unlockedAtMs != 0L && nowMs - unlockedAtMs in 0 until UNLOCK_SETTLE_MS -> Action.RETRY_SOON
        else -> Action.NONE
    }
}
