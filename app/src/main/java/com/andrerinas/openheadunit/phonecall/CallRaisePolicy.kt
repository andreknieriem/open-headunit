package com.andrerinas.openheadunit.phonecall

import android.media.AudioManager
import com.andrerinas.openheadunit.decoder.audio.CallState

/**
 * Decides when to put the projection back on top of a call screen, in Self Mode or on any
 * connected session. The raise is bounded: a few attempts, then silence, so a user who
 * left for the Dialer on purpose stays there.
 */
object CallRaisePolicy {

    /** How long to let the call screen settle before the first attempt. */
    const val FIRST_ATTEMPT_DELAY_MS = 600L

    /** Spacing between attempts while the call is up. */
    const val RETRY_INTERVAL_MS = 1_200L

    /**
     * Attempts allowed per call.
     *
     * The limit is what keeps this from becoming a fight. Once it is spent we stop pushing for the
     * rest of the call, so switching to the Dialer by hand sticks.
     */
    const val MAX_ATTEMPTS_PER_CALL = 3

    /**
     * How long after the call ends to wait before the final attempt.
     *
     * Android normally reveals the still-paused projection the instant the call screen finishes
     * itself, measured at 17 ms. This window lets that happen on its own; the attempt is only for
     * the devices where it does not.
     */
    const val POST_CALL_SETTLE_MS = 1_000L

    /**
     * How long an episode may wait for the audio mode to report a call.
     *
     * The cover and the call race, and the cover usually wins: the call screen is up as soon as the
     * call is added, while the audio mode only reports one once the call is dialling, which on an
     * outgoing call is seconds later. If no call shows up in this window, something else covered us
     * and we leave it alone.
     */
    const val CALL_CONFIRM_WINDOW_MS = 5_000L

    /**
     * How long an attempt keeps counting after the projection came back.
     *
     * A call screen that relaunches itself over us would otherwise get a fresh budget each time it
     * did, which is the one way this could turn into a loop.
     */
    const val ATTEMPT_CARRY_WINDOW_MS = 5_000L

    /** How long a ring raise stays spent for a new episode, on units that report no audio mode change. */
    const val RING_CARRY_WINDOW_MS = 60_000L

    /** Tick spacing while attempts remain. */
    const val TICK_MS = 400L

    /** Tick spacing once the attempts are spent and the only thing left to notice is the call ending. */
    const val IDLE_TICK_MS = 2_000L

    enum class Action {
        /** Nothing to do yet. Keep ticking. */
        WAIT,

        /** Put the projection back on top. */
        RAISE,

        /** We are back, or there is nothing here to fix. Stop ticking. */
        DONE,
    }

    // Call-related audio modes above MODE_IN_COMMUNICATION, from API 29 and 30.
    private const val MODE_CALL_SCREENING = 4
    private const val MODE_CALL_REDIRECT = 5
    private const val MODE_COMMUNICATION_REDIRECT = 6

    /**
     * Whether the audio mode says a call is up. Self Mode keeps [CallState.isCallActive]; another
     * session also counts screening and redirect modes, which a unit's own hands-free stack sets.
     * Ringing is no live call in either: it has its own single raise, so the answer keeps its attempts.
     */
    fun isCallMode(audioMode: Int, appHoldsCommunicationMode: Boolean, selfMode: Boolean): Boolean {
        if (selfMode) return CallState.isCallActive(audioMode, appHoldsCommunicationMode)
        return when (audioMode) {
            AudioManager.MODE_IN_CALL,
            MODE_CALL_SCREENING,
            MODE_CALL_REDIRECT -> true
            AudioManager.MODE_IN_COMMUNICATION,
            MODE_COMMUNICATION_REDIRECT -> !appHoldsCommunicationMode
            else -> false
        }
    }

    /** A mode change worth opening an episode for: a call, or a ringing call. */
    fun isCallish(audioMode: Int, appHoldsCommunicationMode: Boolean, selfMode: Boolean): Boolean =
        isCallMode(audioMode, appHoldsCommunicationMode, selfMode) || CallState.isCallStarting(audioMode)

    /** Outside Self Mode an episode needs a connected session; Self Mode keeps its own rule. */
    fun sessionEnded(selfMode: Boolean, sessionConnected: Boolean): Boolean = !selfMode && !sessionConnected

    /**
     * What the caller carries between ticks.
     *
     * @param startedAtMs when the projection was covered.
     * @param sawCallActive whether a call has been observed at all during this episode.
     * @param attempts attempts made while the call was up.
     * @param lastAttemptAtMs when the last attempt was made, or 0 if none.
     * @param callEndedAtMs when the call was first observed to have ended, or 0 while it is up.
     * @param postCallAttemptUsed whether the one attempt after the call has been made.
     * @param lastRingAtMs when the phone was last seen ringing, or 0.
     * @param ringRaiseUsed whether the one raise for this ring has been made.
     */
    data class Episode(
        val startedAtMs: Long,
        val sawCallActive: Boolean = false,
        val attempts: Int = 0,
        val lastAttemptAtMs: Long = 0L,
        val callEndedAtMs: Long = 0L,
        val postCallAttemptUsed: Boolean = false,
        val lastRingAtMs: Long = 0L,
        val ringRaiseUsed: Boolean = false,
    )

    /** Folds this tick's observation of the call into [episode]. Call before [decide]. */
    fun observe(episode: Episode, nowMs: Long, callActive: Boolean, ringing: Boolean = false): Episode {
        val seen = if (ringing) episode.copy(lastRingAtMs = nowMs) else episode
        return when {
            callActive -> seen.copy(sawCallActive = true, callEndedAtMs = 0L)
            seen.sawCallActive && seen.callEndedAtMs == 0L -> seen.copy(callEndedAtMs = nowMs)
            else -> seen
        }
    }

    /**
     * @param nowMs monotonic clock, `SystemClock.elapsedRealtime()` at the call site.
     * @param isForeground whether the projection activity is resumed again.
     * @param pipActive whether picture-in-picture owns the screen, in which case being covered is
     *   the point.
     * @param ringing whether the phone rings and is not answered yet. Only Self Mode raises for it,
     *   once: elsewhere the unit's own call page may be the only place to answer.
     */
    fun decide(
        nowMs: Long,
        episode: Episode,
        callActive: Boolean,
        isForeground: Boolean,
        pipActive: Boolean,
        selfMode: Boolean,
        sessionConnected: Boolean,
        ringing: Boolean = false,
        ringMayRaise: Boolean = true,
    ): Action {
        if (isForeground || pipActive || sessionEnded(selfMode, sessionConnected)) return Action.DONE

        if (callActive) {
            if (episode.attempts >= MAX_ATTEMPTS_PER_CALL) return Action.WAIT
            val dueAtMs = if (episode.attempts == 0) {
                episode.startedAtMs + FIRST_ATTEMPT_DELAY_MS
            } else {
                episode.lastAttemptAtMs + RETRY_INTERVAL_MS
            }
            return if (nowMs >= dueAtMs) Action.RAISE else Action.WAIT
        }

        if (ringing) {
            val due = selfMode && ringMayRaise && !episode.ringRaiseUsed && nowMs >= episode.startedAtMs + FIRST_ATTEMPT_DELAY_MS
            return if (due) Action.RAISE else Action.WAIT
        }

        if (!episode.sawCallActive) {
            val sinceMs = nowMs - maxOf(episode.startedAtMs, episode.lastRingAtMs)
            return if (sinceMs >= CALL_CONFIRM_WINDOW_MS) Action.DONE else Action.WAIT
        }

        if (episode.postCallAttemptUsed) return Action.DONE
        val endedAtMs = if (episode.callEndedAtMs > 0L) episode.callEndedAtMs else nowMs
        return if (nowMs - endedAtMs >= POST_CALL_SETTLE_MS) Action.RAISE else Action.WAIT
    }

    /** The episode to carry forward after an attempt at [nowMs]. */
    fun onRaised(episode: Episode, nowMs: Long, callActive: Boolean, ringing: Boolean = false): Episode =
        if (ringing && !callActive) {
            episode.copy(ringRaiseUsed = true)
        } else {
            episode.copy(
                attempts = if (callActive) episode.attempts + 1 else episode.attempts,
                lastAttemptAtMs = nowMs,
                postCallAttemptUsed = episode.postCallAttemptUsed || !callActive,
            )
        }

    /**
     * Attempts to start a new episode with, given what the last one spent.
     *
     * Zero once the window has passed, so a call an hour later is never talked out of trying.
     */
    fun carriedAttempts(previousAttempts: Int, lastAttemptAtMs: Long, nowMs: Long): Int =
        if (lastAttemptAtMs > 0L && nowMs - lastAttemptAtMs <= ATTEMPT_CARRY_WINDOW_MS) previousAttempts else 0

    /** A ring may raise only on a lit, unlocked screen: a locked phone shows its call page on its own. Unknown does not raise. */
    fun ringScreenAllows(interactive: Boolean?, keyguardLocked: Boolean?): Boolean =
        interactive == true && keyguardLocked == false

    /** Whether a ring raise made at [ringRaiseAtMs] still counts as spent for a new episode. */
    fun ringRaiseCarried(ringRaiseAtMs: Long, nowMs: Long): Boolean =
        ringRaiseAtMs > 0L && nowMs - ringRaiseAtMs <= RING_CARRY_WINDOW_MS

    /** How long until the next tick. */
    fun nextTickDelayMs(episode: Episode): Long =
        if (episode.attempts >= MAX_ATTEMPTS_PER_CALL && episode.callEndedAtMs == 0L) IDLE_TICK_MS else TICK_MS

    /** Why a decision came out the way it did, for the log. */
    fun describe(
        action: Action,
        episode: Episode,
        callActive: Boolean,
        isForeground: Boolean,
        sessionEnded: Boolean = false,
        ringing: Boolean = false,
        ringMayRaise: Boolean = true,
    ): String =
        when (action) {
            Action.WAIT -> when {
                callActive && episode.attempts >= MAX_ATTEMPTS_PER_CALL ->
                    "attempts spent, leaving the call screen alone"
                callActive -> "waiting for the next attempt"
                ringing && !ringMayRaise -> "the phone is ringing, the screen is off or locked"
                ringing -> "the phone is ringing, waiting for the answer"
                !episode.sawCallActive -> "no call yet"
                else -> "waiting for the call screen to close on its own"
            }
            Action.RAISE ->
                if (ringing && !callActive) "the phone is ringing"
                else if (callActive) "attempt ${episode.attempts + 1} of $MAX_ATTEMPTS_PER_CALL during the call"
                else "the call ended and the projection is still covered"
            Action.DONE -> when {
                isForeground -> "the projection is back in front"
                sessionEnded -> "the session ended"
                !episode.sawCallActive && episode.lastRingAtMs > 0L -> "the phone stopped ringing and no call followed"
                !episode.sawCallActive -> "whatever covered the projection was not a call"
                else -> "nothing left to do"
            }
        }
}
