package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOffPolicy.Reason
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOffPolicy.State
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HotspotWifiOffPolicy.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotWifiOffPolicyTest {

    private val policy = HotspotWifiOffPolicy

    private fun published(state: State, wifiOn: Boolean = true, wants: Boolean = true, proven: Boolean = true) =
        policy.onPublished(state, wants, 34, wifiOn, proven)

    @Test
    fun `the feature is wanted only on the hotspot route from API 26`() {
        assertTrue(policy.wantsOff(true, 26, true, true, true))
        assertFalse(policy.wantsOff(false, 34, true, true, true))
        assertFalse(policy.wantsOff(true, 25, true, true, true))
        assertFalse(policy.wantsOff(true, 34, false, true, true))
        assertFalse(policy.wantsOff(true, 34, true, false, true))
        assertFalse(policy.wantsOff(true, 34, true, true, false))
    }

    @Test
    fun `one revert is tried again and the second one ends it`() {
        val first = published(State.Idle)
        assertEquals(State.Switching(1), first.state)
        assertEquals(Step.SEND_OFF, first.step)
        val second = policy.onReadBack(first.state, wifiOn = true)
        assertEquals(State.Switching(2), second.state)
        assertEquals(Step.SEND_OFF, second.step)
        val end = policy.onReadBack(second.state, wifiOn = true)
        assertEquals(State.StoodDown(Reason.REVERTED), end.state)
        assertEquals(Step.GIVE_UP, end.step)
        assertEquals(Step.NONE, published(end.state).step)
        assertEquals(State.Off, policy.onReadBack(first.state, wifiOn = false).state)
    }

    @Test
    fun `a user who turns Wi-Fi on wins until the next reset`() {
        val user = policy.onWifiEnabled(State.Off)
        assertEquals(State.StoodDown(Reason.USER_ON), user.state)
        assertEquals(Step.USER_ON, user.step)
        assertEquals(Step.NONE, published(user.state).step)
        assertEquals(State.Switching(1), policy.onWifiEnabled(State.Switching(1)).state)
        // No command under way, so a mark still set is stale.
        assertEquals(Step.CLEAR_MARK, policy.onWifiEnabled(State.Idle).step)
        assertEquals(Step.CLEAR_MARK, policy.onWifiEnabled(user.state).step)
        for (reason in Reason.values()) {
            assertEquals(State.Idle, policy.afterSettle(State.StoodDown(reason), wantsOff = true, userExit = true))
            assertEquals(State.Idle, policy.afterSettle(State.StoodDown(reason), wantsOff = false, userExit = false))
            assertEquals(State.Idle, policy.afterSettle(State.StoodDown(reason), true, false, rowTurnedOn = true))
            assertEquals(State.StoodDown(reason), policy.afterSettle(State.StoodDown(reason), true, false))
        }
    }

    @Test
    fun `a published hotspot with Wi-Fi already off sets no mark`() {
        val next = published(State.Idle, wifiOn = false)
        assertEquals(State.Idle, next.state)
        assertEquals(Step.NONE, next.step)
        assertEquals(Step.NONE, published(State.Idle, wants = false).step)
        assertEquals(Step.NONE, policy.onPublished(State.Idle, true, 28, true, true).step)
        assertEquals(Step.NONE, published(State.Off).step)
        assertEquals(State.StoodDown(Reason.NO_ROUTE), published(State.Idle, proven = false).state)
    }

    @Test
    fun `a session end with the hotspot up restores nothing`() {
        assertFalse(policy.shouldRestore(marked = true, wantsOff = true, userExit = false))
    }

    @Test
    fun `a user exit restores only what the app switched off`() {
        assertTrue(policy.shouldRestore(marked = true, wantsOff = true, userExit = true))
        assertFalse(policy.shouldRestore(marked = false, wantsOff = true, userExit = true))
        assertTrue(policy.shouldRestore(marked = true, wantsOff = false, userExit = false))
        assertFalse(policy.shouldRestore(marked = false, wantsOff = false, userExit = false))
    }

    @Test
    fun `a new process holds Wi-Fi off while the route still wants it and restores it when not`() {
        val hold = policy.onProcessStart(marked = true, wantsOff = true, wifiOn = false)
        assertEquals(State.Off, hold.state)
        assertEquals(Step.HOLD, hold.step)
        assertEquals(Step.CLEAR_MARK, policy.onProcessStart(true, true, wifiOn = true).step)
        assertEquals(Step.RESTORE, policy.onProcessStart(true, false, wifiOn = false).step)
        assertEquals(Step.NONE, policy.onProcessStart(false, true, wifiOn = false).step)
    }

    @Test
    fun `a hotspot that dies after our command stands the feature down`() {
        for (state in listOf(State.Switching(1), State.Off)) {
            val lost = policy.onHotspotLost(state, sinceCommandMs = 10_000L)
            assertEquals(State.StoodDown(Reason.HOTSPOT_LOST), lost.state)
            assertEquals(Step.RESTORE, lost.step)
        }
        assertEquals(Step.NONE, policy.onHotspotLost(State.Off, sinceCommandMs = 10_001L).step)
        assertEquals(Step.NONE, policy.onHotspotLost(State.Idle, sinceCommandMs = null).step)
    }

    @Test
    fun `every log line carries the class prefix`() {
        val lines = listOf(
            policy.switchingOffLine("ADB", 1), policy.OFF_LINE, policy.BACK_ON_BY_ITSELF_LINE,
            policy.GIVE_UP_LINE, policy.USER_ON_LINE, policy.NO_ROUTE_LINE,
            policy.restoringLine("user exit"), policy.RESTORED_LINE, policy.RESTORE_FAILED_LINE,
            policy.HOLD_LINE, policy.HOTSPOT_LOST_LINE,
        )
        lines.forEach { assertTrue(it, it.startsWith("HotspotWifiOff: ")) }
    }

    @Test
    fun `a join is ours only for 30 s after our restore in the same boot`() {
        assertTrue(HotspotWifiOffPolicy.isOwnJoin(ageMs = 0, sameBoot = true))
        assertTrue(HotspotWifiOffPolicy.isOwnJoin(ageMs = 30_000, sameBoot = true))
        assertFalse(HotspotWifiOffPolicy.isOwnJoin(ageMs = 30_001, sameBoot = true))
        assertFalse(HotspotWifiOffPolicy.isOwnJoin(ageMs = -1, sameBoot = true))
        assertFalse(HotspotWifiOffPolicy.isOwnJoin(ageMs = 5_000, sameBoot = false))
    }
}
