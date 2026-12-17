package com.andrerinas.openheadunit.main

/** What Exit on the home screen and Stop in the projection dialog send to the service. */
object ExitActionPolicy {
    enum class Action { STOP_SERVICE, DISCONNECT }

    fun homeExit(
        exitStopsEverything: Boolean,
        autoStartOnBoot: Boolean,
        autoStartOnScreenOn: Boolean,
        usbAutoStartWithReopen: Boolean,
    ): Action {
        val keepServiceAlive = autoStartOnBoot || autoStartOnScreenOn || usbAutoStartWithReopen
        return if (!exitStopsEverything && keepServiceAlive) Action.DISCONNECT else Action.STOP_SERVICE
    }

    fun dialogStop(exitStopsEverything: Boolean): Action =
        if (exitStopsEverything) Action.STOP_SERVICE else Action.DISCONNECT

    /** Whether closing the app should also remove its task from Android's Recent Apps overview. */
    fun removeFromRecents(exitStopsEverything: Boolean): Boolean = exitStopsEverything

    /**
     * Whether `AapService.onTaskRemoved` should restart the service.
     * When the user exits with "Exit stops everything", `finishAndRemoveTask()` triggers
     * `onTaskRemoved()` while the service is shutting down — restarting it there would bring
     * back the "Open Headunit is running" notification (#1458).
     */
    fun shouldRestartOnTaskRemoved(isDestroying: Boolean, destroyIsUserStop: Boolean): Boolean =
        !isDestroying && !destroyIsUserStop
}
