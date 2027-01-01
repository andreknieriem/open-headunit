package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.utils.HotspotRestartPolicy.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotRestartPolicyTest {

    @Test
    fun `up and still up after the hold is confirmed`() {
        assertEquals(Outcome.CONFIRMED, HotspotRestartPolicy.afterHold(true, true, false))
    }

    @Test
    fun `up then down is asked again once`() {
        assertEquals(Outcome.ASK_AGAIN, HotspotRestartPolicy.afterHold(true, false, false))
    }

    @Test
    fun `up then down with the second ask spent gives up, never a third ask`() {
        assertEquals(Outcome.GIVE_UP, HotspotRestartPolicy.afterHold(true, false, true))
    }

    @Test
    fun `never up after the first ask keeps the single-ask rule`() {
        assertEquals(Outcome.GIVE_UP, HotspotRestartPolicy.afterHold(false, false, false))
        assertEquals(Outcome.GIVE_UP, HotspotRestartPolicy.afterHold(false, true, false))
    }

    @Test
    fun `up with no private address is a failed restart, not a confirmed one`() {
        assertEquals(Outcome.NO_ADDRESS, HotspotRestartPolicy.afterHold(true, true, false, addressed = false))
        assertEquals(Outcome.NO_ADDRESS, HotspotRestartPolicy.afterHold(true, true, true, addressed = false))
    }

    @Test
    fun `an address read that failed does not fail the restart`() {
        assertEquals(Outcome.CONFIRMED, HotspotRestartPolicy.afterHold(true, true, false, addressed = null))
        assertEquals(Outcome.CONFIRMED, HotspotRestartPolicy.afterHold(true, true, false, addressed = true))
    }

    @Test
    fun `a missing address does not change the down cases`() {
        assertEquals(Outcome.ASK_AGAIN, HotspotRestartPolicy.afterHold(true, false, false, addressed = false))
        assertEquals(Outcome.GIVE_UP, HotspotRestartPolicy.afterHold(false, true, false, addressed = false))
    }

    @Test
    fun `a restart leaves a hotspot alone only when the app cannot start tethering`() {
        assertTrue(HotspotRestartPolicy.leavesAlone(HotspotDispatchPolicy.StartAbility.CANNOT))
        assertFalse(HotspotRestartPolicy.leavesAlone(HotspotDispatchPolicy.StartAbility.NOT_KNOWN))
    }
}
