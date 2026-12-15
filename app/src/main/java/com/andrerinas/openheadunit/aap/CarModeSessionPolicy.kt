package com.andrerinas.openheadunit.aap

import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxLinkSession
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession

/**
 * Car Mode follows a live projection session, not the service lifetime.
 * The Car Launcher gates only the enable, never a disable.
 */
object CarModeSessionPolicy {
    enum class Action { ENABLE, DISABLE, SKIP_FOR_LAUNCHER, NONE }

    data class State(val enabled: Boolean = false, val skipLogged: Boolean = false)

    data class Step(val state: State, val action: Action)

    fun atCreate(heldByUs: Boolean): Action = if (heldByUs) Action.DISABLE else Action.NONE

    fun atDestroy(): Action = Action.DISABLE

    fun step(state: State, aaLive: Boolean, carPlayLive: Boolean, ended: Boolean, carLauncherActive: Boolean): Step =
        when {
            aaLive || carPlayLive -> when {
                state.enabled -> Step(state, Action.NONE)
                !carLauncherActive -> Step(State(enabled = true), Action.ENABLE)
                state.skipLogged -> Step(state, Action.NONE)
                else -> Step(State(skipLogged = true), Action.SKIP_FOR_LAUNCHER)
            }
            ended -> Step(State(), if (state.enabled) Action.DISABLE else Action.NONE)
            else -> Step(state, Action.NONE)
        }

    fun carPlaySecured(
        native: CarPlayNativeSession.Phase?,
        wireless: CarPlayNativeSession.Phase?,
        box: CarPlayBoxLinkSession.Phase?,
    ): Boolean = native.isSecured() || wireless.isSecured() ||
        (box is CarPlayBoxLinkSession.Phase.Linked && box.phoneConnected)

    private fun CarPlayNativeSession.Phase?.isSecured() =
        this === CarPlayNativeSession.Phase.AirPlay || this === CarPlayNativeSession.Phase.Streaming
}
