package com.andrerinas.openheadunit.phonecall

import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.Action
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.ATTEMPT_CARRY_WINDOW_MS
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.CALL_CONFIRM_WINDOW_MS
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.Episode
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.FIRST_ATTEMPT_DELAY_MS
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.IDLE_TICK_MS
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.MAX_ATTEMPTS_PER_CALL
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.POST_CALL_SETTLE_MS
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.RETRY_INTERVAL_MS
import com.andrerinas.openheadunit.phonecall.CallRaisePolicy.TICK_MS
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRaisePolicyTest {

    private val start = 10_000L

    private fun decide(
        nowMs: Long,
        episode: Episode,
        callActive: Boolean = true,
        isForeground: Boolean = false,
        pipActive: Boolean = false,
        selfMode: Boolean = true,
        sessionConnected: Boolean = false,
    ): Action = CallRaisePolicy.decide(
        nowMs = nowMs,
        episode = CallRaisePolicy.observe(episode, nowMs, callActive),
        callActive = callActive,
        isForeground = isForeground,
        pipActive = pipActive,
        selfMode = selfMode,
        sessionConnected = sessionConnected,
    )

    /** One tick of the loop the activity runs, so a whole call can be played out in a test. */
    private fun tick(
        episode: Episode,
        nowMs: Long,
        callActive: Boolean,
        selfMode: Boolean = true,
        sessionConnected: Boolean = false,
    ): Pair<Action, Episode> {
        val observed = CallRaisePolicy.observe(episode, nowMs, callActive)
        val action = CallRaisePolicy.decide(
            nowMs = nowMs,
            episode = observed,
            callActive = callActive,
            isForeground = false,
            pipActive = false,
            selfMode = selfMode,
            sessionConnected = sessionConnected,
        )
        val next = if (action == Action.RAISE) {
            CallRaisePolicy.onRaised(observed, nowMs, callActive)
        } else {
            observed
        }
        return action to next
    }

    @Test
    fun `the first attempt waits for the call screen to settle`() {
        val episode = Episode(startedAtMs = start)
        assertEquals(Action.WAIT, decide(nowMs = start + FIRST_ATTEMPT_DELAY_MS - 1, episode = episode))
        assertEquals(Action.RAISE, decide(nowMs = start + FIRST_ATTEMPT_DELAY_MS, episode = episode))
    }

    @Test
    fun `attempts are spaced by the retry interval`() {
        val episode = Episode(startedAtMs = start, sawCallActive = true, attempts = 1, lastAttemptAtMs = start + 600)
        assertEquals(Action.WAIT, decide(nowMs = start + 600 + RETRY_INTERVAL_MS - 1, episode = episode))
        assertEquals(Action.RAISE, decide(nowMs = start + 600 + RETRY_INTERVAL_MS, episode = episode))
    }

    @Test
    fun `a call gets exactly three attempts and then silence`() {
        var episode = Episode(startedAtMs = start)
        var now = start
        var raises = 0
        repeat(120) {
            now += TICK_MS
            val (action, next) = tick(episode, now, callActive = true)
            if (action == Action.RAISE) raises++
            episode = next
        }
        assertEquals(MAX_ATTEMPTS_PER_CALL, raises)
        assertEquals(Action.WAIT, tick(episode, now + TICK_MS, callActive = true).first)
    }

    @Test
    fun `the projection coming back closes the episode`() {
        val episode = Episode(startedAtMs = start, sawCallActive = true, attempts = 1, lastAttemptAtMs = start)
        assertEquals(Action.DONE, decide(nowMs = start + 5_000, episode = episode, isForeground = true))
    }

    @Test
    fun `picture-in-picture closes the episode`() {
        val episode = Episode(startedAtMs = start, sawCallActive = true)
        assertEquals(Action.DONE, decide(nowMs = start + 5_000, episode = episode, pipActive = true))
    }

    @Test
    fun `something that is not a call is left alone`() {
        val episode = Episode(startedAtMs = start)
        assertEquals(
            Action.WAIT,
            decide(nowMs = start + CALL_CONFIRM_WINDOW_MS - 1, episode = episode, callActive = false)
        )
        assertEquals(
            Action.DONE,
            decide(nowMs = start + CALL_CONFIRM_WINDOW_MS, episode = episode, callActive = false)
        )
    }

    @Test
    fun `a call that registers late still opens the episode`() {
        var episode = Episode(startedAtMs = start)
        val (early, afterEarly) = tick(episode, start + TICK_MS, callActive = false)
        assertEquals(Action.WAIT, early)
        episode = afterEarly

        val (late, _) = tick(episode, start + FIRST_ATTEMPT_DELAY_MS, callActive = true)
        assertEquals(Action.RAISE, late)
    }

    @Test
    fun `the call ending gets one attempt, and only one`() {
        var episode = Episode(startedAtMs = start, sawCallActive = true, attempts = MAX_ATTEMPTS_PER_CALL)
        val endedAt = start + 30_000

        assertEquals(Action.WAIT, tick(episode, endedAt, callActive = false).first)
        episode = tick(episode, endedAt, callActive = false).second

        val (action, afterRaise) = tick(episode, endedAt + POST_CALL_SETTLE_MS, callActive = false)
        assertEquals(Action.RAISE, action)
        assertEquals(
            Action.DONE,
            tick(afterRaise, endedAt + POST_CALL_SETTLE_MS + TICK_MS, callActive = false).first
        )
    }

    @Test
    fun `the post-call attempt never happens when the projection came back on its own`() {
        val episode = Episode(
            startedAtMs = start,
            sawCallActive = true,
            attempts = MAX_ATTEMPTS_PER_CALL,
            callEndedAtMs = start + 30_000,
        )
        assertEquals(
            Action.DONE,
            decide(
                nowMs = start + 30_000 + POST_CALL_SETTLE_MS,
                episode = episode,
                callActive = false,
                isForeground = true,
            )
        )
    }

    @Test
    fun `the post-call attempt does not spend a call attempt`() {
        val episode = Episode(startedAtMs = start, sawCallActive = true, attempts = 1, callEndedAtMs = start + 5_000)
        val raised = CallRaisePolicy.onRaised(episode, start + 6_000, callActive = false)
        assertEquals(1, raised.attempts)
        assertTrue(raised.postCallAttemptUsed)
    }

    @Test
    fun `a call screen that relaunches does not buy a second budget`() {
        val spentAtMs = start + 3_000
        assertEquals(
            MAX_ATTEMPTS_PER_CALL,
            CallRaisePolicy.carriedAttempts(
                previousAttempts = MAX_ATTEMPTS_PER_CALL,
                lastAttemptAtMs = spentAtMs,
                nowMs = spentAtMs + ATTEMPT_CARRY_WINDOW_MS,
            )
        )
        assertEquals(
            Action.WAIT,
            decide(
                nowMs = spentAtMs + ATTEMPT_CARRY_WINDOW_MS,
                episode = Episode(
                    startedAtMs = spentAtMs + ATTEMPT_CARRY_WINDOW_MS,
                    sawCallActive = true,
                    attempts = MAX_ATTEMPTS_PER_CALL,
                    lastAttemptAtMs = spentAtMs,
                ),
            )
        )
    }

    @Test
    fun `a later call starts with a full budget`() {
        assertEquals(
            0,
            CallRaisePolicy.carriedAttempts(
                previousAttempts = MAX_ATTEMPTS_PER_CALL,
                lastAttemptAtMs = start,
                nowMs = start + ATTEMPT_CARRY_WINDOW_MS + 1,
            )
        )
        assertEquals(
            0,
            CallRaisePolicy.carriedAttempts(
                previousAttempts = MAX_ATTEMPTS_PER_CALL,
                lastAttemptAtMs = 0L,
                nowMs = start,
            )
        )
    }

    @Test
    fun `ticking slows down once the attempts are spent`() {
        val spending = Episode(startedAtMs = start, sawCallActive = true, attempts = MAX_ATTEMPTS_PER_CALL - 1)
        assertEquals(TICK_MS, CallRaisePolicy.nextTickDelayMs(spending))

        val spent = spending.copy(attempts = MAX_ATTEMPTS_PER_CALL)
        assertEquals(IDLE_TICK_MS, CallRaisePolicy.nextTickDelayMs(spent))

        val ended = spent.copy(callEndedAtMs = start + 30_000)
        assertEquals(TICK_MS, CallRaisePolicy.nextTickDelayMs(ended))
    }

    /**
     * The reporter's cover: the call screen was up 82 ms after the tap and the audio mode did not
     * report the call for seconds. The episode has to survive that wait and then still raise.
     */
    @Test
    fun `a cover that becomes a call seconds later still raises`() {
        var episode = Episode(startedAtMs = start)

        var nowMs = start + TICK_MS
        while (nowMs < start + 3_000) {
            val (action, next) = tick(episode, nowMs, callActive = false)
            assertEquals(Action.WAIT, action)
            episode = next
            nowMs += TICK_MS
        }

        val (raise, after) = tick(episode, nowMs, callActive = true)
        assertEquals(Action.RAISE, raise)
        assertEquals(1, after.attempts)
        assertTrue(after.sawCallActive)
    }

    /** Pins the Self Mode answers: the same modes as CallState, ringing only as "starting". */
    @Test
    fun `Self Mode call test is unchanged`() {
        val expected = mapOf(0 to false, 1 to false, 2 to true, 3 to true, 4 to false, 5 to false, 6 to false)
        for ((mode, call) in expected) {
            assertEquals("mode $mode", call, CallRaisePolicy.isCallMode(mode, false, selfMode = true))
            assertEquals("mode $mode held", call && mode != 3, CallRaisePolicy.isCallMode(mode, true, selfMode = true))
        }
        assertTrue(CallRaisePolicy.isCallish(AudioManager.MODE_RINGTONE, false, selfMode = true))
        assertFalse(CallRaisePolicy.isCallish(AudioManager.MODE_NORMAL, false, selfMode = true))
    }

    @Test
    fun `another session counts modes 1 2 5 and 3 4 6 unless the microphone holds them`() {
        val free = mapOf(0 to false, 1 to false, 2 to true, 3 to true, 4 to true, 5 to true, 6 to true)
        val held = mapOf(0 to false, 1 to false, 2 to true, 3 to false, 4 to false, 5 to true, 6 to false)
        for (mode in 0..6) {
            assertEquals("mode $mode", free[mode], CallRaisePolicy.isCallMode(mode, false, selfMode = false))
            assertEquals("mode $mode held", held[mode], CallRaisePolicy.isCallMode(mode, true, selfMode = false))
            assertEquals("mode $mode callish", free[mode] == true || mode == 1, CallRaisePolicy.isCallish(mode, false, selfMode = false))
            assertEquals("mode $mode callish held", held[mode] == true || mode == 1, CallRaisePolicy.isCallish(mode, true, selfMode = false))
        }
    }

    @Test
    fun `a ring opens the watch and raises nothing until the call is live`() {
        assertTrue(CallRaisePolicy.isCallish(AudioManager.MODE_RINGTONE, false, selfMode = false))
        var episode = Episode(startedAtMs = start)
        var now = start
        while (now < start + 3_000L) {
            val (action, next) = tick(episode, now, callActive = false, selfMode = false, sessionConnected = true)
            assertEquals(Action.WAIT, action)
            episode = next
            now += TICK_MS
        }
        assertEquals(0, episode.attempts)
        val (action, next) = tick(episode, now, callActive = true, selfMode = false, sessionConnected = true)
        assertEquals(Action.RAISE, action)
        assertEquals(1, next.attempts)
    }

    @Test
    fun `a dropped session ends an open episode with no raise`() {
        val episode = Episode(startedAtMs = start, sawCallActive = true)
        val now = start + FIRST_ATTEMPT_DELAY_MS
        assertEquals(Action.RAISE, decide(now, episode, selfMode = false, sessionConnected = true))
        assertEquals(Action.DONE, decide(now, episode, selfMode = false, sessionConnected = false))
        assertEquals(Action.RAISE, decide(now, episode, selfMode = true, sessionConnected = false))
        assertEquals("the session ended", CallRaisePolicy.describe(Action.DONE, episode, true, false, true))
    }

    private fun ringDecide(now: Long, episode: Episode, selfMode: Boolean = true) = CallRaisePolicy.decide(
        nowMs = now, episode = episode, callActive = false, isForeground = false, pipActive = false,
        selfMode = selfMode, sessionConnected = true, ringing = true,
    )

    @Test
    fun `a ring in Self Mode raises once after the settle delay and never ends the watch`() {
        val episode = Episode(startedAtMs = start, lastRingAtMs = start)
        assertEquals(Action.WAIT, ringDecide(start + FIRST_ATTEMPT_DELAY_MS - 1, episode))
        assertEquals(Action.RAISE, ringDecide(start + FIRST_ATTEMPT_DELAY_MS, episode))
        val raised = CallRaisePolicy.onRaised(episode, start + 700, callActive = false, ringing = true)
        assertTrue(raised.ringRaiseUsed)
        assertEquals(0, raised.attempts)
        assertFalse(raised.postCallAttemptUsed)
        assertEquals(Action.WAIT, ringDecide(start + CALL_CONFIRM_WINDOW_MS + 60_000L, raised))
    }

    @Test
    fun `a ring outside Self Mode never raises`() {
        assertEquals(Action.WAIT, ringDecide(start + 30_000L, Episode(startedAtMs = start), selfMode = false))
    }

    @Test
    fun `the confirm window counts from the last ring`() {
        val episode = Episode(startedAtMs = start, lastRingAtMs = start + 8_000L, ringRaiseUsed = true)
        val now = start + 8_000L + CALL_CONFIRM_WINDOW_MS
        assertEquals(Action.WAIT, decide(now - 1, episode, callActive = false))
        assertEquals(Action.DONE, decide(now, episode, callActive = false))
    }

    @Test
    fun `a ring raise is carried up to its window and not past it`() {
        val at = start + 700
        assertFalse(CallRaisePolicy.ringRaiseCarried(0L, start))
        assertTrue(CallRaisePolicy.ringRaiseCarried(at, at + 1))
        assertTrue(CallRaisePolicy.ringRaiseCarried(at, at + CallRaisePolicy.RING_CARRY_WINDOW_MS))
        assertFalse(CallRaisePolicy.ringRaiseCarried(at, at + CallRaisePolicy.RING_CARRY_WINDOW_MS + 1))
    }

    @Test
    fun `the log texts name the ring`() {
        val episode = Episode(startedAtMs = start, lastRingAtMs = start)
        assertEquals("the phone is ringing", CallRaisePolicy.describe(Action.RAISE, episode, false, false, ringing = true))
        assertEquals(
            "the phone is ringing, waiting for the answer",
            CallRaisePolicy.describe(Action.WAIT, episode, false, false, ringing = true),
        )
        assertEquals(
            "the phone stopped ringing and no call followed",
            CallRaisePolicy.describe(Action.DONE, episode, false, false),
        )
    }

    @Test
    fun `a ring raises only on a lit unlocked screen`() {
        assertTrue(CallRaisePolicy.ringScreenAllows(interactive = true, keyguardLocked = false))
        assertFalse(CallRaisePolicy.ringScreenAllows(interactive = true, keyguardLocked = true))
        assertFalse(CallRaisePolicy.ringScreenAllows(interactive = false, keyguardLocked = false))
        assertFalse(CallRaisePolicy.ringScreenAllows(interactive = null, keyguardLocked = false))
        assertFalse(CallRaisePolicy.ringScreenAllows(interactive = true, keyguardLocked = null))
        val episode = Episode(startedAtMs = start, lastRingAtMs = start)
        val now = start + FIRST_ATTEMPT_DELAY_MS
        val barred = CallRaisePolicy.decide(now, episode, false, false, false, true, true, ringing = true, ringMayRaise = false)
        assertEquals(Action.WAIT, barred)
        assertEquals(
            "the phone is ringing, the screen is off or locked",
            CallRaisePolicy.describe(Action.WAIT, episode, false, false, ringing = true, ringMayRaise = false),
        )
    }
}
