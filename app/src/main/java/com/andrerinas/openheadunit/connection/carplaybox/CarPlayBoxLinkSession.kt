package com.andrerinas.openheadunit.connection.carplaybox

/**
 * The box link as a reducer: events and a clock in, state and actions out. Silence from the box
 * ends nothing, because no source names a periodic box message; only a closed link, an unplug of
 * the box or the user ends it. Times are `elapsedRealtime` milliseconds.
 */
object CarPlayBoxLinkSession {

    const val HEARTBEAT_MS = 2000L
    const val OPEN_RETRY_MS = 1000L
    const val KEYFRAME_MIN_MS = 1000L
    const val NO_SCREEN_MS = 16000L

    const val BOX_CMD_MIC_START = 1
    const val BOX_CMD_MIC_STOP = 2
    const val BOX_CMD_REQUEST_HOST_UI = 3
    const val BOX_CMD_LINK_UP = 4
    const val BOX_CMD_USE_CAR_MIC = CarPlayBoxMessages.CMD_MIC_CAR
    const val BOX_CMD_USE_BOX_MIC = 8

    private const val NEVER = Long.MIN_VALUE / 2

    sealed class Phase {
        object Idle : Phase()
        object Opening : Phase()
        data class Linked(val phoneConnected: Boolean) : Phase()
        data class Ended(val reason: String) : Phase()
    }

    data class State(
        val phase: Phase = Phase.Idle,
        val nextHeartbeatAt: Long = 0,
        val nextOpenAt: Long = 0,
        val echoedAt: Long = NEVER,
        val surfaceReady: Boolean = false,
        val lastKeyframeAt: Long = NEVER,
        /** The phone left once in this session, so its next connect needs a new screen. */
        val phoneWasGone: Boolean = false,
        /** A phone connected and its link is not up yet: a keyframe ask now ends the link. */
        val awaitingLink: Boolean = false,
        /** A background start: no screen yet, until the first phone connect. */
        val raiseOnPhone: Boolean = false,
        /** Which mic the box wants: a source choice, not a request to record. */
        val carMic: Boolean = true,
        /** When a background session asked for its screen; the no-screen limit counts from here. */
        val raisedAt: Long = NEVER,
    )

    sealed class Event {
        object Started : Event()
        object Tick : Event()
        object OpenEchoed : Event()
        data class VersionSeen(val version: String) : Event()
        object PhoneConnected : Event()
        object PhoneGone : Event()
        object FrameSeen : Event()
        object SurfaceReady : Event()
        object DecoderAskedKeyframe : Event()
        data class BoxCommand(val n: Int) : Event()
        data class StreamEnded(val reason: String) : Event()
        object UserExit : Event()
    }

    sealed class Action {
        object SendHeartBeat : Action()
        /** SendFile for the DPI, then Command 7, then Command 23. */
        object SendInit : Action()
        object SendOpen : Action()
        /** The set-up AutoKit sends to a box that is open. Once per session. */
        object SendConfig : Action()
        object SendKeyframeRequest : Action()
        object MicOn : Action()
        object MicOff : Action()
        object RequestHostUi : Action()
        /** Open the box screen: the phone came back after its unplug, or reached a background session. */
        object RaiseScreen : Action()
        /** Forget the old picture size, so the new screen waits for the new phone's first frame. */
        object ClearPicture : Action()
        data class End(val reason: String) : Action()
        data class Log(val line: String) : Action()
    }

    data class Result(val state: State, val actions: List<Action>)

    /**
     * Whether the projection activity should close. Besides the box link ending, unplugging the
     * phone from a still-plugged box transitions `Linked(true)` -> `Linked(false)` (`PhoneGone`),
     * which would otherwise leave the last decoded frame frozen on screen.
     */
    fun shouldFinishScreen(phase: Phase, sawPhoneConnected: Boolean): Boolean = when (phase) {
        is Phase.Ended -> true
        is Phase.Linked -> !phase.phoneConnected && sawPhoneConnected
        else -> false
    }

    enum class WaitPanel { PLUG_PHONE, CONNECTING, NONE }

    /** What covers the box screen until the phone's first picture, so the screen is never blank. */
    fun waitPanel(phase: Phase, videoSeen: Boolean): WaitPanel = when {
        videoSeen -> WaitPanel.NONE
        (phase as? Phase.Linked)?.phoneConnected == true -> WaitPanel.CONNECTING
        else -> WaitPanel.PLUG_PHONE
    }

    /** The box's Bluetooth name to show under the wait text: only while the panel asks for the phone. */
    fun waitBtName(panel: WaitPanel, boxBtName: String?): String? =
        if (panel == WaitPanel.PLUG_PHONE) boxBtName else null

    fun reduce(state: State, event: Event, nowMs: Long): Result {
        if (state.phase is Phase.Ended) return Result(state, emptyList())
        if (state.phase is Phase.Idle && event != Event.Started) return Result(state, emptyList())
        return when (event) {
            Event.Started -> Result(
                state.copy(
                    phase = Phase.Opening,
                    nextHeartbeatAt = nowMs + HEARTBEAT_MS,
                    nextOpenAt = nowMs + OPEN_RETRY_MS,
                ),
                listOf(Action.SendHeartBeat, Action.SendInit, Action.SendOpen),
            )
            Event.Tick -> tick(state, nowMs)
            Event.OpenEchoed -> {
                if (state.echoedAt != NEVER) Result(state, emptyList())
                else Result(
                    state.copy(phase = Phase.Linked(false), echoedAt = nowMs),
                    listOf(Action.Log("open echoed by the box"), Action.SendConfig),
                )
            }
            is Event.VersionSeen -> Result(state, listOf(Action.Log("box version ${event.version}")))
            Event.PhoneConnected -> Result(
                state.copy(
                    phase = Phase.Linked(true),
                    echoedAt = if (state.echoedAt == NEVER) nowMs else state.echoedAt,
                    phoneWasGone = false,
                    awaitingLink = state.awaitingLink || (state.phase as? Phase.Linked)?.phoneConnected != true,
                    raiseOnPhone = false,
                    raisedAt = if (state.raiseOnPhone) nowMs else state.raisedAt,
                ),
                listOfNotNull(
                    // A phone can beat the echo, which then sends nothing.
                    Action.SendConfig.takeIf { state.echoedAt == NEVER },
                    Action.Log("phone connected"),
                    Action.RaiseScreen.takeIf { state.phoneWasGone || state.raiseOnPhone },
                ),
            )
            Event.PhoneGone -> {
                val linked = state.phase as? Phase.Linked
                if (linked == null || !linked.phoneConnected) Result(state, emptyList())
                else Result(
                    state.copy(phase = Phase.Linked(false), phoneWasGone = true, awaitingLink = false),
                    // A phone that leaves during a call sends no stop.
                    listOf(Action.Log("phone gone"), Action.ClearPicture, Action.MicOff),
                )
            }
            Event.FrameSeen -> Result(state.copy(awaitingLink = false), emptyList())
            Event.SurfaceReady -> keyframe(state.copy(surfaceReady = true), nowMs)
            Event.DecoderAskedKeyframe -> keyframe(state, nowMs)
            is Event.BoxCommand -> when (event.n) {
                BOX_CMD_LINK_UP -> Result(state.copy(awaitingLink = false), emptyList())
                BOX_CMD_REQUEST_HOST_UI -> Result(state, listOf(Action.RequestHostUi))
                // The box quits if it gets mic audio it did not ask for before the phone's session.
                BOX_CMD_MIC_START -> Result(state, listOfNotNull(Action.MicOn.takeIf { state.carMic }))
                BOX_CMD_MIC_STOP -> Result(state, listOf(Action.MicOff))
                BOX_CMD_USE_CAR_MIC -> Result(state.copy(carMic = true), emptyList())
                BOX_CMD_USE_BOX_MIC -> Result(state.copy(carMic = false), listOf(Action.MicOff))
                else -> Result(state, emptyList())
            }
            is Event.StreamEnded -> end(state, event.reason)
            Event.UserExit -> end(state, "user exit")
        }
    }

    private fun tick(state: State, nowMs: Long): Result {
        // A background session has no screen to wait for until its phone connects.
        if (!state.raiseOnPhone && state.echoedAt != NEVER && !state.surfaceReady &&
            nowMs - maxOf(state.echoedAt, state.raisedAt) >= NO_SCREEN_MS
        ) {
            return end(state, "no screen")
        }
        var next = state
        val actions = ArrayList<Action>()
        if (nowMs >= state.nextHeartbeatAt) {
            actions.add(Action.SendHeartBeat)
            next = next.copy(nextHeartbeatAt = nowMs + HEARTBEAT_MS)
        }
        if (state.echoedAt == NEVER && nowMs >= state.nextOpenAt) {
            actions.add(Action.SendOpen)
            next = next.copy(nextOpenAt = nowMs + OPEN_RETRY_MS)
        }
        return Result(next, actions)
    }

    private fun keyframe(state: State, nowMs: Long): Result {
        if (state.awaitingLink) return Result(state, listOf(Action.Log("keyframe ask held until the phone link is up")))
        if (nowMs - state.lastKeyframeAt < KEYFRAME_MIN_MS) return Result(state, emptyList())
        return Result(state.copy(lastKeyframeAt = nowMs), listOf(Action.SendKeyframeRequest))
    }

    private fun end(state: State, reason: String): Result =
        Result(state.copy(phase = Phase.Ended(reason)), listOf(Action.End(reason)))
}
