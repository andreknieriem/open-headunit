package com.andrerinas.openheadunit.connection.carkey.fyt

/**
 * When to ask an FYT unit for app id 10 (a third-party player) while the projection is in front.
 * The firmware drops each request made in a call, and can restore an older id when the call ends.
 */
internal object FytAppIdHoldPolicy {
    const val OUR_ID = 10
    const val MAX_SENDS = 3
    const val RESEND_MS = 200L

    /** Dial, ring, talk and a call that the unit merged. */
    private val CALL_STATES = setOf(3, 4, 5, 7)

    /** No source and the phone channel: nobody chose these, so to take them takes nothing away. */
    private val NO_PLAYER = setOf(0, 2)

    /** [met]: the id read 10 in this visit to the front, so a later player is the driver's choice. */
    data class State(
        val front: Boolean = false, val connected: Boolean = false, val inCall: Boolean = false,
        val wanted: Boolean = false, val met: Boolean = false, val sends: Int = 0,
    )

    enum class Event { FRONT, LEFT, RECLAIM_RAN, CONNECTED, DISCONNECTED, APP_ID, CALL_STATE, POWER_ON, CHECK }

    enum class Action { NONE, RECLAIM, CHECK_LATER, SEND }

    data class Step(val state: State, val action: Action = Action.NONE)

    /** [id] is `sys.app_id` now, null when unreadable. [value] is the new call state or app id, and for
     *  [Event.FRONT] it is [OUR_ID] when the id already read 10 in this visit, before a reconnect. */
    fun next(state: State, event: Event, id: Int?, value: Int = 0): Step = when (event) {
        Event.FRONT -> Step(state.copy(front = true, wanted = false, met = value == OUR_ID || id == OUR_ID, sends = 0))
        Event.LEFT -> Step(state.copy(front = false, wanted = false, met = false, sends = 0))
        Event.RECLAIM_RAN ->
            if (state.front) Step(state.copy(wanted = true, sends = 0), Action.CHECK_LATER) else Step(state)
        Event.CONNECTED -> Step(
            state.copy(connected = true, inCall = false, met = state.met || (state.front && id == OUR_ID), sends = 0),
            if (state.wanted) Action.CHECK_LATER else Action.NONE)
        Event.DISCONNECTED -> Step(state.copy(connected = false, inCall = false))
        Event.APP_ID -> Step(if (state.front && value == OUR_ID) state.copy(wanted = false, met = true) else state)
        Event.CALL_STATE -> {
            val ended = state.inCall && value !in CALL_STATES
            val now = state.copy(inCall = value in CALL_STATES)
            if (ended) reclaim(now, id) else Step(now)
        }
        Event.POWER_ON -> if (state.wanted && !state.inCall && id != OUR_ID) reclaim(state, id) else Step(state)
        Event.CHECK -> check(state, id)
    }

    private fun mayTake(state: State, id: Int) = id in NO_PLAYER || !state.met

    /** Our output plays first. The request follows only if the id is still not ours. */
    private fun reclaim(state: State, id: Int?): Step = when {
        !state.front || id == null -> Step(state)
        id == OUR_ID -> Step(state.copy(met = true), Action.RECLAIM)
        mayTake(state, id) -> Step(state, Action.RECLAIM)
        else -> Step(state.copy(wanted = false))
    }

    private fun check(state: State, id: Int?): Step = when {
        !state.front || !state.connected || state.inCall || !state.wanted || id == null -> Step(state)
        id == OUR_ID -> Step(state.copy(wanted = false, met = true))
        !mayTake(state, id) -> Step(state.copy(wanted = false))
        state.sends < MAX_SENDS -> Step(state.copy(sends = state.sends + 1), Action.SEND)
        else -> Step(state)
    }
}
