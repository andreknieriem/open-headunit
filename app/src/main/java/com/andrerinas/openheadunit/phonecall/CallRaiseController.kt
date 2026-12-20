package com.andrerinas.openheadunit.phonecall

import android.media.AudioManager
import com.andrerinas.openheadunit.app.ProjectionCoverPolicy
import com.andrerinas.openheadunit.decoder.audio.CallState
import com.andrerinas.openheadunit.phonecall.fyt.FytCallScreenPolicy

/**
 * Runs the call raise for the projection screen: opens an episode when the screen is covered,
 * ticks it, raises the projection, and repeats the FYT call screen ask while the screen is in front.
 * The activity reports its lifecycle and supplies what only it can read through [Host].
 */
class CallRaiseController(private val host: Host) {

    interface Host {
        fun nowMs(): Long
        fun post(delayMs: Long, task: Runnable)
        fun cancel(task: Runnable)
        fun audioMode(): Int
        fun holdsCommunicationMode(): Boolean
        fun selfMode(): Boolean
        fun sessionConnected(): Boolean
        fun pipActive(): Boolean
        fun raiseEnabled(): Boolean
        fun isForeground(): Boolean
        fun userLeft(): Boolean

        /** Whether the screen is on, or null when unknown. */
        fun interactive(): Boolean?

        /** Whether the keyguard is up, or null when unknown. */
        fun keyguardLocked(): Boolean?

        /** Whether a noted exit action explains this cover. Marks the exit as covered when it does. */
        fun exitCounts(): Boolean
        fun callControlVerdict(): String
        fun raiseProjection()

        /** Asks the FYT unit to keep its call screen off. False when there is nothing to repeat. */
        fun suppressFytCallScreen(): Boolean
        fun restoreFytCallScreen()
        fun log(message: String)
    }

    /** The open episode, or null when the projection is not covered by a call. */
    private var episode: CallRaisePolicy.Episode? = null

    /** What the last episode spent, so a call screen that relaunches cannot keep buying more. */
    private var lastAttempts = 0
    private var lastAttemptAtMs = 0L

    /** When the ring raise was made, so a relaunched call page cannot buy a second one. */
    private var ringRaiseAtMs = 0L

    private val tickTask = Runnable { tick() }

    // The unit forgets the ask at every call end, so it repeats while the projection is in front.
    private val fytTask = object : Runnable {
        override fun run() {
            if (!host.suppressFytCallScreen()) return
            host.post(FytCallScreenPolicy.REPEAT_MS, this)
        }
    }

    val isEpisodeOpen: Boolean get() = episode != null

    /**
     * Opens a call-raise episode when something covers the projection, in Self Mode or on any
     * connected session. The audio mode is the first observation, not a condition, because the
     * call screen covers us before the call registers.
     */
    fun onCovered(fromModeChange: Boolean = false) {
        if (!fromModeChange) close("covered again")

        val appExit = host.exitCounts()
        val verdict = ProjectionCoverPolicy.coverVerdict(
            userLeft = host.userLeft(),
            selfMode = host.selfMode(),
            sessionConnected = host.sessionConnected(),
            pipActive = host.pipActive(),
            enabled = host.raiseEnabled(),
            episodeOpen = episode != null,
            appExit = appExit,
        )
        val callControl = host.callControlVerdict()
        if (verdict != ProjectionCoverPolicy.CoverVerdict.OPEN) {
            // Every cover accounts for itself, or a raise that never happens leaves nothing to read
            // in the log. A later look at the same cover has nothing new to say.
            if (!fromModeChange) {
                host.log("CallRaiseController: leaving this cover alone - ${verdict.reason} (callControl=$callControl)")
            }
            return
        }

        val audioMode = host.audioMode()
        val callActive = CallRaisePolicy.isCallMode(audioMode, host.holdsCommunicationMode(), host.selfMode())
        val nowMs = host.nowMs()
        val carried = CallRaisePolicy.carriedAttempts(lastAttempts, lastAttemptAtMs, nowMs)
        val ringUsed = CallRaisePolicy.ringRaiseCarried(ringRaiseAtMs, nowMs)
        val what = when {
            callActive -> "covered during a call"
            CallState.isCallStarting(audioMode) -> "covered while the phone rings"
            else -> "covered, watching for a call"
        }
        host.log("CallRaiseController: $what (audioMode=$audioMode, $carried attempts already spent, callControl=$callControl)")
        episode = CallRaisePolicy.Episode(
            startedAtMs = nowMs,
            sawCallActive = callActive,
            attempts = carried,
            lastAttemptAtMs = if (carried > 0) lastAttemptAtMs else 0L,
            ringRaiseUsed = ringUsed,
        )
        host.post(CallRaisePolicy.TICK_MS, tickTask)
    }

    /** The second way into an episode: a call that only registers after the cover. */
    fun onAudioModeChanged(mode: Int) {
        // A mode that is not a ring ends that ring, even while the projection is in front.
        if (!CallState.isCallStarting(mode) && !(mode == AudioManager.MODE_IN_COMMUNICATION && host.holdsCommunicationMode())) {
            ringRaiseAtMs = 0L
        }
        val callish = CallRaisePolicy.isCallish(mode, host.holdsCommunicationMode(), host.selfMode())
        if (!host.isForeground() && callish) onCovered(fromModeChange = true)
    }

    /**
     * Ends an open episode. The reason is logged only when there was one, because a successful raise
     * ends the episode from onResume before the tick that would otherwise have reported it can run.
     */
    fun close(reason: String) {
        if (episode != null) {
            host.log("CallRaiseController: call raise finished - $reason")
        }
        episode = null
        host.cancel(tickTask)
    }

    fun startFytRepeat() {
        host.cancel(fytTask)
        host.post(0L, fytTask)
    }

    fun stopFytRepeat() = host.cancel(fytTask)

    fun restoreFytCallScreen() = host.restoreFytCallScreen()

    private fun tick() {
        val current = episode ?: return
        val nowMs = host.nowMs()
        val selfMode = host.selfMode()
        val sessionConnected = host.sessionConnected()
        val audioMode = host.audioMode()
        val callActive = CallRaisePolicy.isCallMode(audioMode, host.holdsCommunicationMode(), selfMode)
        val ringing = CallState.isCallStarting(audioMode)
        val observed = CallRaisePolicy.observe(current, nowMs, callActive, ringing)
        val foreground = host.isForeground()
        val ringMayRaise = !ringing || CallRaisePolicy.ringScreenAllows(host.interactive(), host.keyguardLocked())
        val action = CallRaisePolicy.decide(
            nowMs = nowMs,
            episode = observed,
            callActive = callActive,
            isForeground = foreground,
            pipActive = host.pipActive(),
            selfMode = selfMode,
            sessionConnected = sessionConnected,
            ringing = ringing,
            ringMayRaise = ringMayRaise,
        )
        val reason = CallRaisePolicy.describe(
            action, observed, callActive, foreground,
            CallRaisePolicy.sessionEnded(selfMode, sessionConnected), ringing, ringMayRaise,
        )

        val next = when (action) {
            CallRaisePolicy.Action.DONE -> {
                host.log("CallRaiseController: call raise finished - $reason")
                episode = null
                return
            }
            CallRaisePolicy.Action.RAISE -> {
                host.log("CallRaiseController: raising the projection - $reason (audioMode=$audioMode)")
                host.raiseProjection()
                CallRaisePolicy.onRaised(observed, nowMs, callActive, ringing).also {
                    if (ringing && !callActive) {
                        ringRaiseAtMs = nowMs
                    } else {
                        lastAttempts = it.attempts
                        lastAttemptAtMs = nowMs
                    }
                }
            }
            CallRaisePolicy.Action.WAIT -> observed
        }
        episode = next
        host.post(CallRaisePolicy.nextTickDelayMs(next), tickTask)
    }
}
