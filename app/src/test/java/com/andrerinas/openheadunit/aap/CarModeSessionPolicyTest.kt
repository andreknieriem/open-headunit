package com.andrerinas.openheadunit.aap

import com.andrerinas.openheadunit.aap.CarModeSessionPolicy.Action
import com.andrerinas.openheadunit.aap.CarModeSessionPolicy.State
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxLinkSession.Phase as B
import com.andrerinas.openheadunit.connection.carplaynative.CarPlayNativeSession.Phase as N
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarModeSessionPolicyTest {

    private fun live(s: State, launcher: Boolean = false) =
        CarModeSessionPolicy.step(s, aaLive = true, carPlayLive = false, ended = false, carLauncherActive = launcher)

    private fun end(s: State, carPlay: Boolean = false, launcher: Boolean = false) =
        CarModeSessionPolicy.step(s, aaLive = false, carPlayLive = carPlay, ended = true, carLauncherActive = launcher)

    @Test fun `an idle start with no hold of ours clears nothing`() {
        assertEquals(Action.NONE, CarModeSessionPolicy.atCreate(heldByUs = false))
    }

    @Test fun `a stale hold of ours is cleared at start`() {
        assertEquals(Action.DISABLE, CarModeSessionPolicy.atCreate(heldByUs = true))
    }

    @Test fun `first live step enables once`() {
        val first = live(State())
        assertEquals(Action.ENABLE, first.action)
        assertTrue(first.state.enabled)
        assertEquals(Action.NONE, live(first.state).action)
    }

    @Test fun `end with enabled disables and resets, end without it does nothing`() {
        val on = live(State()).state
        val off = end(on)
        assertEquals(Action.DISABLE, off.action)
        assertEquals(State(), off.state)
        assertEquals(Action.NONE, end(State()).action)
    }

    @Test fun `a state that is neither live nor ended keeps the flag`() {
        val on = live(State()).state
        val s = CarModeSessionPolicy.step(on, aaLive = false, carPlayLive = false, ended = false, carLauncherActive = false)
        assertEquals(Action.NONE, s.action)
        assertTrue(s.state.enabled)
    }

    @Test fun `launcher active skips the enable once per session`() {
        val a = live(State(), launcher = true)
        assertEquals(Action.SKIP_FOR_LAUNCHER, a.action)
        assertFalse(a.state.enabled)
        val b = live(a.state, launcher = true)
        assertEquals(Action.NONE, b.action)
        val gone = end(b.state, launcher = true)
        assertEquals(Action.NONE, gone.action)
        assertEquals(Action.SKIP_FOR_LAUNCHER, live(gone.state, launcher = true).action)
    }

    @Test fun `launcher active at the end still disables`() {
        val on = live(State()).state
        assertEquals(Action.DISABLE, end(on, launcher = true).action)
    }

    @Test fun `live ended live gives enable disable enable`() {
        val a = live(State())
        val b = end(a.state)
        val c = live(b.state)
        assertEquals(listOf(Action.ENABLE, Action.DISABLE, Action.ENABLE), listOf(a.action, b.action, c.action))
    }

    @Test fun `a failed attempt never toggles`() {
        var s = State()
        repeat(3) {
            val r = CarModeSessionPolicy.step(s, aaLive = false, carPlayLive = false, ended = false, carLauncherActive = false)
            assertEquals(Action.NONE, r.action); s = r.state
        }
        assertEquals(Action.NONE, end(s).action)
    }

    @Test fun `aa end while carplay is live keeps the hold`() {
        val on = live(State()).state
        val r = end(on, carPlay = true)
        assertEquals(Action.NONE, r.action)
        assertTrue(r.state.enabled)
    }

    @Test fun `carplay alone enables`() {
        val r = CarModeSessionPolicy.step(State(), aaLive = false, carPlayLive = true, ended = false, carLauncherActive = false)
        assertEquals(Action.ENABLE, r.action)
    }

    @Test fun `destroy always disables`() {
        assertEquals(Action.DISABLE, CarModeSessionPolicy.atDestroy())
    }

    @Test fun `aaSync defers enable on TransportStarted and cancels immediately on disconnect or reconnect`() {
        assertEquals(
            CarModeSessionPolicy.AaSyncAction.DEFER_ENABLE,
            CarModeSessionPolicy.aaSync(
                transportStarted = true,
                disconnected = false,
                connecting = false,
                currentlyEnabled = false,
            ),
        )
        assertEquals(
            CarModeSessionPolicy.AaSyncAction.KEEP,
            CarModeSessionPolicy.aaSync(
                transportStarted = true,
                disconnected = false,
                connecting = false,
                currentlyEnabled = true,
            ),
        )
        assertEquals(
            CarModeSessionPolicy.AaSyncAction.CANCEL_AND_END,
            CarModeSessionPolicy.aaSync(
                transportStarted = false,
                disconnected = true,
                connecting = false,
                currentlyEnabled = true,
            ),
        )
        assertEquals(
            CarModeSessionPolicy.AaSyncAction.CANCEL,
            CarModeSessionPolicy.aaSync(
                transportStarted = false,
                disconnected = false,
                connecting = true,
                currentlyEnabled = false,
            ),
        )
        // HandshakeComplete / idle neither enables early nor cancels an existing state.
        assertEquals(
            CarModeSessionPolicy.AaSyncAction.KEEP,
            CarModeSessionPolicy.aaSync(
                transportStarted = false,
                disconnected = false,
                connecting = false,
                currentlyEnabled = false,
            ),
        )
    }

    @Test fun `carPlaySyncEnded stays false while AA is active or CarPlay is live`() {
        assertTrue(CarModeSessionPolicy.carPlaySyncEnded(aaActive = false, carPlayLive = false))
        assertFalse(CarModeSessionPolicy.carPlaySyncEnded(aaActive = true, carPlayLive = false))
        assertFalse(CarModeSessionPolicy.carPlaySyncEnded(aaActive = false, carPlayLive = true))
        assertFalse(CarModeSessionPolicy.carPlaySyncEnded(aaActive = true, carPlayLive = true))
    }

    @Test fun `carplay secured phases`() {
        assertTrue(CarModeSessionPolicy.carPlaySecured(N.AirPlay, null, null))
        assertTrue(CarModeSessionPolicy.carPlaySecured(N.Streaming, null, null))
        assertTrue(CarModeSessionPolicy.carPlaySecured(null, N.AirPlay, null))
        assertTrue(CarModeSessionPolicy.carPlaySecured(null, N.Streaming, null))
        for (p in listOf(N.Idle, N.Opening, N.Authenticating, N.Ended("unplugged"))) {
            assertFalse(CarModeSessionPolicy.carPlaySecured(p, null, null))
            assertFalse(CarModeSessionPolicy.carPlaySecured(null, p, null))
        }
        assertTrue(CarModeSessionPolicy.carPlaySecured(null, null, B.Linked(true)))
        assertFalse(CarModeSessionPolicy.carPlaySecured(null, null, B.Linked(false)))
        assertFalse(CarModeSessionPolicy.carPlaySecured(null, null, B.Opening))
        assertFalse(CarModeSessionPolicy.carPlaySecured(null, null, null))
    }
}
