package com.andrerinas.openheadunit.app

import com.andrerinas.openheadunit.app.ProjectionCoverPolicy.CoverVerdict
import com.andrerinas.openheadunit.app.ProjectionCoverPolicy.EXIT_COVER_MS
import com.andrerinas.openheadunit.app.ProjectionCoverPolicy.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionCoverPolicyTest {

    private val start = 10_000L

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
        assertFalse(ProjectionCoverPolicy.exitCounts(0L, covered = false, nowMs = exitAt))
        assertTrue(ProjectionCoverPolicy.exitCounts(exitAt, covered = false, nowMs = exitAt + EXIT_COVER_MS))
        assertFalse(ProjectionCoverPolicy.exitCounts(exitAt, covered = false, nowMs = exitAt + EXIT_COVER_MS + 1))
        assertTrue(ProjectionCoverPolicy.exitCounts(exitAt, covered = true, nowMs = exitAt + 60_000))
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
            ProjectionCoverPolicy.raisesAfterSettingsPause(session, covered, self, callRaise)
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
    ) = ProjectionCoverPolicy.isForeignCover(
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
    ): CoverVerdict = ProjectionCoverPolicy.coverVerdict(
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
