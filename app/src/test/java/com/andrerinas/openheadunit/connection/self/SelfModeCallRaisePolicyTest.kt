package com.andrerinas.openheadunit.connection.self

import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.Action
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.ATTEMPT_CARRY_WINDOW_MS
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.CALL_CONFIRM_WINDOW_MS
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.CoverVerdict
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.Episode
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.EXIT_COVER_MS
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.FIRST_ATTEMPT_DELAY_MS
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.IDLE_TICK_MS
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.MAX_ATTEMPTS_PER_CALL
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.POST_CALL_SETTLE_MS
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.RETRY_INTERVAL_MS
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.TICK_MS
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.Trigger
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfModeCallRaisePolicyTest {

    private val start = 10_000L

    private fun decide(
        nowMs: Long,
        episode: Episode,
        callActive: Boolean = true,
        isForeground: Boolean = false,
        pipActive: Boolean = false,
        selfMode: Boolean = true,
        sessionConnected: Boolean = false,
    ): Action = SelfModeCallRaisePolicy.decide(
        nowMs = nowMs,
        episode = SelfModeCallRaisePolicy.observe(episode, nowMs, callActive),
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
        val observed = SelfModeCallRaisePolicy.observe(episode, nowMs, callActive)
        val action = SelfModeCallRaisePolicy.decide(
            nowMs = nowMs,
            episode = observed,
            callActive = callActive,
            isForeground = false,
            pipActive = false,
            selfMode = selfMode,
            sessionConnected = sessionConnected,
        )
        val next = if (action == Action.RAISE) {
            SelfModeCallRaisePolicy.onRaised(observed, nowMs, callActive)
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
        val raised = SelfModeCallRaisePolicy.onRaised(episode, start + 6_000, callActive = false)
        assertEquals(1, raised.attempts)
        assertTrue(raised.postCallAttemptUsed)
    }

    @Test
    fun `a call screen that relaunches does not buy a second budget`() {
        val spentAtMs = start + 3_000
        assertEquals(
            MAX_ATTEMPTS_PER_CALL,
            SelfModeCallRaisePolicy.carriedAttempts(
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
            SelfModeCallRaisePolicy.carriedAttempts(
                previousAttempts = MAX_ATTEMPTS_PER_CALL,
                lastAttemptAtMs = start,
                nowMs = start + ATTEMPT_CARRY_WINDOW_MS + 1,
            )
        )
        assertEquals(
            0,
            SelfModeCallRaisePolicy.carriedAttempts(
                previousAttempts = MAX_ATTEMPTS_PER_CALL,
                lastAttemptAtMs = 0L,
                nowMs = start,
            )
        )
    }

    @Test
    fun `ticking slows down once the attempts are spent`() {
        val spending = Episode(startedAtMs = start, sawCallActive = true, attempts = MAX_ATTEMPTS_PER_CALL - 1)
        assertEquals(TICK_MS, SelfModeCallRaisePolicy.nextTickDelayMs(spending))

        val spent = spending.copy(attempts = MAX_ATTEMPTS_PER_CALL)
        assertEquals(IDLE_TICK_MS, SelfModeCallRaisePolicy.nextTickDelayMs(spent))

        val ended = spent.copy(callEndedAtMs = start + 30_000)
        assertEquals(TICK_MS, SelfModeCallRaisePolicy.nextTickDelayMs(ended))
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

    @Test
    fun `a cover is watched unless something says otherwise`() {
        assertEquals(CoverVerdict.OPEN, coverVerdict())
        assertEquals(CoverVerdict.USER_LEFT, coverVerdict(userLeft = true))
        assertEquals(CoverVerdict.NO_SESSION, coverVerdict(selfMode = false))
        assertEquals(CoverVerdict.PIP, coverVerdict(pipActive = true))
        assertEquals(CoverVerdict.DISABLED, coverVerdict(enabled = false))
        assertEquals(CoverVerdict.ALREADY_OPEN, coverVerdict(episodeOpen = true))
        assertEquals(CoverVerdict.APP_EXIT, coverVerdict(appExit = true))
    }

    @Test
    fun `any connected session is watched without Self Mode`() {
        assertEquals(CoverVerdict.OPEN, coverVerdict(selfMode = false, sessionConnected = true))
        assertEquals(CoverVerdict.NO_SESSION, coverVerdict(selfMode = false, sessionConnected = false))
        assertEquals(CoverVerdict.DISABLED, coverVerdict(selfMode = false, sessionConnected = true, enabled = false))
        assertEquals(CoverVerdict.PIP, coverVerdict(selfMode = false, sessionConnected = true, pipActive = true))
        assertEquals(CoverVerdict.USER_LEFT, coverVerdict(selfMode = false, sessionConnected = true, userLeft = true))
        assertEquals(CoverVerdict.ALREADY_OPEN, coverVerdict(selfMode = false, sessionConnected = true, episodeOpen = true))
        assertEquals(CoverVerdict.APP_EXIT, coverVerdict(selfMode = false, sessionConnected = true, appExit = true))
    }

    @Test
    fun `an exit action counts for its own cover and until the user returns`() {
        val exitAt = start + 1_000
        assertFalse(SelfModeCallRaisePolicy.exitCounts(0L, covered = false, nowMs = exitAt))
        assertTrue(SelfModeCallRaisePolicy.exitCounts(exitAt, covered = false, nowMs = exitAt + EXIT_COVER_MS))
        assertFalse(SelfModeCallRaisePolicy.exitCounts(exitAt, covered = false, nowMs = exitAt + EXIT_COVER_MS + 1))
        assertTrue(SelfModeCallRaisePolicy.exitCounts(exitAt, covered = true, nowMs = exitAt + 60_000))
    }

    /** Pins the Self Mode answers: the same modes as CallState, ringing only as "starting". */
    @Test
    fun `Self Mode call test is unchanged`() {
        val expected = mapOf(0 to false, 1 to false, 2 to true, 3 to true, 4 to false, 5 to false, 6 to false)
        for ((mode, call) in expected) {
            assertEquals("mode $mode", call, SelfModeCallRaisePolicy.isCallMode(mode, false, selfMode = true))
            assertEquals("mode $mode held", call && mode != 3, SelfModeCallRaisePolicy.isCallMode(mode, true, selfMode = true))
        }
        assertTrue(SelfModeCallRaisePolicy.isCallish(AudioManager.MODE_RINGTONE, false, selfMode = true))
        assertFalse(SelfModeCallRaisePolicy.isCallish(AudioManager.MODE_NORMAL, false, selfMode = true))
    }

    @Test
    fun `another session counts modes 1 2 4 5 and 3 6 unless the microphone holds them`() {
        val free = mapOf(0 to false, 1 to false, 2 to true, 3 to true, 4 to true, 5 to true, 6 to true)
        val held = mapOf(0 to false, 1 to false, 2 to true, 3 to false, 4 to true, 5 to true, 6 to false)
        for (mode in 0..6) {
            assertEquals("mode $mode", free[mode], SelfModeCallRaisePolicy.isCallMode(mode, false, selfMode = false))
            assertEquals("mode $mode held", held[mode], SelfModeCallRaisePolicy.isCallMode(mode, true, selfMode = false))
            assertEquals("mode $mode callish", free[mode] == true || mode == 1, SelfModeCallRaisePolicy.isCallish(mode, false, selfMode = false))
            assertEquals("mode $mode callish held", held[mode] == true || mode == 1, SelfModeCallRaisePolicy.isCallish(mode, true, selfMode = false))
        }
    }

    @Test
    fun `a ring opens the watch and raises nothing until the call is live`() {
        assertTrue(SelfModeCallRaisePolicy.isCallish(AudioManager.MODE_RINGTONE, false, selfMode = false))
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
        assertEquals("the session ended", SelfModeCallRaisePolicy.describe(Action.DONE, episode, true, false, true))
    }

    /** An episode already running owns the cover, whatever else is true of it. */
    @Test
    fun `an open episode is never restarted`() {
        assertEquals(
            CoverVerdict.ALREADY_OPEN,
            coverVerdict(userLeft = true, pipActive = true, episodeOpen = true, appExit = true)
        )
    }

    @Test
    fun `a user leave is named before an exit action`() {
        assertEquals(CoverVerdict.USER_LEFT, coverVerdict(userLeft = true, appExit = true))
        assertEquals(CoverVerdict.APP_EXIT, coverVerdict(appExit = true, enabled = false, pipActive = true))
    }

    private val automaticTriggers = Trigger.values().filter {
        it != Trigger.COVER && it != Trigger.CALL_RAISE && it != Trigger.AUTOMATION
    }

    @Test
    fun `an automatic raise waits behind a foreign cover`() {
        automaticTriggers.forEach {
            assertEquals(it.name, CoverVerdict.FOREIGN_COVER, coverVerdict(trigger = it, covered = true))
        }
    }

    @Test
    fun `an automatic raise goes ahead with nothing in the way`() {
        automaticTriggers.forEach {
            assertEquals(it.name, CoverVerdict.OPEN, coverVerdict(trigger = it, covered = false))
        }
    }

    @Test
    fun `the call raise keeps its behaviour behind a foreign cover`() {
        assertEquals(CoverVerdict.OPEN, coverVerdict(trigger = Trigger.CALL_RAISE, covered = true))
        assertEquals(CoverVerdict.OPEN, coverVerdict(trigger = Trigger.AUTOMATION, covered = true))
    }

    @Test
    fun `a settings pause under a foreign cover raises only for a Self Mode call`() {
        val cover = foreignCover()
        assertTrue(cover)
        fun raises(session: Boolean, covered: Boolean, self: Boolean, callRaise: Boolean) =
            SelfModeCallRaisePolicy.raisesAfterSettingsPause(session, covered, self, callRaise)
        assertTrue(raises(session = true, covered = false, self = false, callRaise = false))
        assertFalse(raises(session = true, covered = cover, self = false, callRaise = true))
        assertFalse(raises(session = true, covered = cover, self = true, callRaise = false))
        assertTrue(raises(session = true, covered = cover, self = true, callRaise = true))
        for (covered in listOf(false, cover)) {
            assertFalse(raises(session = false, covered = covered, self = true, callRaise = true))
        }
    }

    @Test
    fun `the call episode's own check ignores the cover fact`() {
        assertEquals(CoverVerdict.OPEN, coverVerdict(covered = true))
        assertEquals(CoverVerdict.USER_LEFT, coverVerdict(userLeft = true, covered = true))
        assertEquals(CoverVerdict.ALREADY_OPEN, coverVerdict(episodeOpen = true, covered = true))
    }

    @Test
    fun `only a pause no one explains is a foreign cover`() {
        assertTrue(foreignCover())
        assertFalse(foreignCover(userLeft = true))
        assertFalse(foreignCover(interactive = false))
        assertFalse(foreignCover(interactive = null))
        assertFalse(foreignCover(keyguardLocked = true))
        assertFalse(foreignCover(keyguardLocked = null))
        assertFalse(foreignCover(pipOrMultiWindow = true))
        assertFalse(foreignCover(finishing = true))
        assertFalse(foreignCover(changingConfigurations = true))
    }

    @Test
    fun `a reverse hold stops every raise, the call raise included`() {
        Trigger.values().filter { it != Trigger.COVER }.forEach {
            assertEquals(it.name, CoverVerdict.REVERSE, coverVerdict(trigger = it, reverseHeld = true))
            assertEquals(it.name, CoverVerdict.REVERSE, coverVerdict(trigger = it, reverseHeld = true, covered = true))
        }
    }

    @Test
    fun `the call episode's own check ignores a reverse hold`() {
        assertEquals(CoverVerdict.OPEN, coverVerdict(reverseHeld = true))
        assertEquals(CoverVerdict.USER_LEFT, coverVerdict(userLeft = true, reverseHeld = true))
        assertEquals(CoverVerdict.ALREADY_OPEN, coverVerdict(episodeOpen = true, reverseHeld = true))
    }

    private fun foreignCover(
        userLeft: Boolean = false,
        interactive: Boolean? = true,
        keyguardLocked: Boolean? = false,
        pipOrMultiWindow: Boolean = false,
        finishing: Boolean = false,
        changingConfigurations: Boolean = false,
    ) = SelfModeCallRaisePolicy.isForeignCover(
        userLeft, interactive, keyguardLocked, pipOrMultiWindow, finishing, changingConfigurations
    )

    private fun coverVerdict(
        userLeft: Boolean = false,
        selfMode: Boolean = true,
        sessionConnected: Boolean = false,
        pipActive: Boolean = false,
        enabled: Boolean = true,
        episodeOpen: Boolean = false,
        appExit: Boolean = false,
        trigger: Trigger = Trigger.COVER,
        covered: Boolean = false,
        reverseHeld: Boolean = false,
    ): CoverVerdict = SelfModeCallRaisePolicy.coverVerdict(
        userLeft = userLeft,
        selfMode = selfMode,
        sessionConnected = sessionConnected,
        pipActive = pipActive,
        enabled = enabled,
        episodeOpen = episodeOpen,
        appExit = appExit,
        trigger = trigger,
        covered = covered,
        reverseHeld = reverseHeld,
    )
}
