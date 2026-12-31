package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

/**
 * Every decision of the "Wi-Fi off while the hotspot is on" setting, so no station scan takes the
 * radio off the phone's link. [HotspotWifiOff] holds the state and does the I/O.
 */
object HotspotWifiOffPolicy {

    /** `startLocalOnlyHotspot` and the system route both exist from here. */
    const val MIN_SDK = 26

    /** From here `setWifiEnabled` is refused, so the command goes out after the hotspot is up. */
    const val COMMAND_SDK = 29

    const val READ_BACK_MS = 8_000L
    const val HOTSPOT_LOSS_WINDOW_MS = 10_000L
    const val RESTORE_WAIT_MS = 8_000L
    const val STEADY_ON_MS = 2_000L
    const val MAX_TRIES = 2
    const val OWN_JOIN_WINDOW_MS = 30_000L

    enum class Reason { USER_ON, REVERTED, NO_ROUTE, HOTSPOT_LOST }

    sealed class State {
        object Idle : State()
        data class Switching(val attempt: Int) : State()
        object Off : State()
        /** No more commands until a reset. */
        data class StoodDown(val reason: Reason) : State()
    }

    enum class Step { NONE, SEND_OFF, CONFIRMED, GIVE_UP, USER_ON, NO_ROUTE, RESTORE, HOLD, CLEAR_MARK }

    data class Next(val state: State, val step: Step = Step.NONE)

    fun wantsOff(enabled: Boolean, sdkInt: Int, wirelessChosen: Boolean, nativeMode: Boolean, hotspotTransport: Boolean): Boolean =
        enabled && sdkInt >= MIN_SDK && wirelessChosen && nativeMode && hotspotTransport

    /** Below [COMMAND_SDK] the app sends no command: the user turns Wi-Fi off by hand. */
    fun onPublished(state: State, wantsOff: Boolean, sdkInt: Int, wifiOn: Boolean, routeProven: Boolean): Next = when {
        state != State.Idle || !wantsOff || sdkInt < COMMAND_SDK || !wifiOn -> Next(state)
        !routeProven -> Next(State.StoodDown(Reason.NO_ROUTE), Step.NO_ROUTE)
        else -> Next(State.Switching(1), Step.SEND_OFF)
    }

    /** [wantsOff] comes from the saved row, so a row not yet saved turns nothing off. */
    fun retriesWithRoute(state: State, wantsOff: Boolean, apUp: Boolean): Boolean =
        state == State.StoodDown(Reason.NO_ROUTE) && wantsOff && apUp

    fun onReadBack(state: State, wifiOn: Boolean): Next = when {
        state !is State.Switching -> Next(state)
        !wifiOn -> Next(State.Off, Step.CONFIRMED)
        state.attempt < MAX_TRIES -> Next(State.Switching(state.attempt + 1), Step.SEND_OFF)
        else -> Next(State.StoodDown(Reason.REVERTED), Step.GIVE_UP)
    }

    /** While a command is out, the read back answers instead. With none out, a mark left over is stale. */
    fun onWifiEnabled(state: State): Next = when (state) {
        State.Off -> Next(State.StoodDown(Reason.USER_ON), Step.USER_ON)
        is State.Switching -> Next(state)
        else -> Next(state, Step.CLEAR_MARK)
    }

    /** [sinceCommandMs] is null when no command went out. */
    fun onHotspotLost(state: State, sinceCommandMs: Long?): Next =
        if (state !is State.StoodDown && sinceCommandMs != null && sinceCommandMs in 0..HOTSPOT_LOSS_WINDOW_MS) {
            Next(State.StoodDown(Reason.HOTSPOT_LOST), Step.RESTORE)
        } else {
            Next(state)
        }

    /** Asked at a settle point: a user exit, a Save, a Wi-Fi Direct start. */
    fun shouldRestore(marked: Boolean, wantsOff: Boolean, userExit: Boolean): Boolean =
        marked && (userExit || !wantsOff)

    /** Whether a Wi-Fi join comes from our own restore. Another boot has another clock. */
    fun isOwnJoin(ageMs: Long, sameBoot: Boolean): Boolean = sameBoot && ageMs in 0..OWN_JOIN_WINDOW_MS

    /** A user exit, a route that no longer wants it, or the row turned on again reset the state. */
    fun afterSettle(state: State, wantsOff: Boolean, userExit: Boolean, rowTurnedOn: Boolean = false): State =
        if (userExit || !wantsOff || rowTurnedOn) State.Idle else state

    /** A killed process or a reboot can leave the mark set. */
    fun onProcessStart(marked: Boolean, wantsOff: Boolean, wifiOn: Boolean): Next = when {
        !marked -> Next(State.Idle)
        !wantsOff -> Next(State.Idle, Step.RESTORE)
        wifiOn -> Next(State.Idle, Step.CLEAR_MARK)
        else -> Next(State.Off, Step.HOLD)
    }

    fun switchingOffLine(route: String, attempt: Int) =
        "HotspotWifiOff: switching Wi-Fi off via $route (try $attempt of $MAX_TRIES)"
    const val OFF_LINE = "HotspotWifiOff: Wi-Fi is off, the hotspot stays up"
    const val BACK_ON_BY_ITSELF_LINE = "HotspotWifiOff: Wi-Fi came back on by itself"
    const val GIVE_UP_LINE = "HotspotWifiOff: giving up, Wi-Fi did not stay off after $MAX_TRIES tries"
    const val USER_ON_LINE = "HotspotWifiOff: Wi-Fi was switched on by hand, leaving it on"
    const val NO_ROUTE_LINE = "HotspotWifiOff: no proven route, leaving Wi-Fi alone"
    fun restoringLine(point: String) = "HotspotWifiOff: switching Wi-Fi back on ($point)"
    const val RESTORED_LINE = "HotspotWifiOff: Wi-Fi is back on"
    const val RESTORE_FAILED_LINE = "HotspotWifiOff: Wi-Fi did not come back, trying again later"
    const val HOLD_LINE = "HotspotWifiOff: holding Wi-Fi off after a restart of the app"
    const val HOTSPOT_LOST_LINE = "HotspotWifiOff: the hotspot was lost after Wi-Fi went off, standing down"
}
