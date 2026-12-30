package com.andrerinas.openheadunit.app

import android.content.Intent

/**
 * Decides when the boot/wake-up partial WakeLock (`HeadunitRevived::BootAutoStart`) must be
 * released so quick-boot head units can enter sleep cleanly instead of timing out into a hard
 * MCU power cut and cold boot on the next ignition-on.
 */
object BootWakeLockPolicy {

    /**
     * Returns `true` when [action] signals that the head unit is going to sleep or shutting down
     * (ignition / ACC off, screen off, or device shutdown) and the boot WakeLock must be released
     * immediately.
     */
    fun shouldReleaseOnWakeDetect(action: String, accOffActions: Set<String>): Boolean =
        action == Intent.ACTION_SCREEN_OFF ||
            action == Intent.ACTION_SHUTDOWN ||
            action in accOffActions
}
