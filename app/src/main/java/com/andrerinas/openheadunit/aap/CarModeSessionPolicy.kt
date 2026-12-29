package com.andrerinas.openheadunit.aap

import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxLinkSession
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession

/**
 * Car Mode follows a live projection session, not the service lifetime.
 * The Car Launcher gates only the enable, never a disable.
 */
object CarModeSessionPolicy {
    enum class Action { ENABLE, DISABLE, SKIP_FOR_LAUNCHER, NONE }

    enum class AaSyncAction { DEFER_ENABLE, CANCEL_AND_END, CANCEL, KEEP }

    data class State(val enabled: Boolean = false, val skipLogged: Boolean = false)

    data class Step(val state: State, val action: Action)

    /**
     * Delay after Android Auto reaches `TransportStarted` before enabling Car Mode.
     *
     * Enabling Car Mode triggers a system-wide `uiMode=car` configuration change (`Config
     * changes=200`). Running that right at `HandshakeComplete` collides with projection activity
     * inflation and immersive-bar hiding during cold boot, causing a ~2 s WindowManager display
     * freeze while SystemUI is still settling. Disabling on disconnect stays immediate.
     */
    const val AA_ENABLE_SETTLE_MS = 2_500L

    fun atCreate(heldByUs: Boolean): Action = if (heldByUs) Action.DISABLE else Action.NONE

    fun atDestroy(): Action = Action.DISABLE

    fun aaSync(
        transportStarted: Boolean,
        disconnected: Boolean,
        connecting: Boolean,
        currentlyEnabled: Boolean,
    ): AaSyncAction = when {
        transportStarted -> if (currentlyEnabled) AaSyncAction.KEEP else AaSyncAction.DEFER_ENABLE
        disconnected -> AaSyncAction.CANCEL_AND_END
        connecting -> AaSyncAction.CANCEL
        else -> AaSyncAction.KEEP
    }

    /** CarPlay ending only ends the Car Mode session when Android Auto is not active either. */
    fun carPlaySyncEnded(aaActive: Boolean, carPlayLive: Boolean): Boolean =
        !carPlayLive && !aaActive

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
