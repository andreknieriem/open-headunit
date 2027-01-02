package com.andrerinas.openheadunit.connection.usb

import com.andrerinas.openheadunit.connection.usb.DeadUsbEntryPolicy.Entry
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class DeadUsbEntryPolicyTest {
    private val ghost = Entry("ghost", true, "dongle")
    private val live = Entry("live", true, "dongle")
    private val idle = Entry("idle", false, "dongle")

    @After fun tearDown() = DeadUsbEntries.reset()

    @Test fun `a live accessory entry is picked over a dead one`() =
        assertEquals(live, DeadUsbEntryPolicy.pickAccessory(listOf(ghost, live), setOf("ghost")))

    @Test fun `a dead accessory entry yields to an idle normal-mode device`() =
        assertNull(DeadUsbEntryPolicy.pickAccessory(listOf(ghost, idle), setOf("ghost")))

    @Test fun `a dead accessory entry alone is still tried`() =
        assertEquals(ghost, DeadUsbEntryPolicy.pickAccessory(listOf(ghost), setOf("ghost")))

    @Test fun `the home counts a dead entry only when nothing live is listed`() {
        assertEquals(listOf(live), DeadUsbEntryPolicy.liveOrAll(listOf(ghost, live), setOf("ghost")))
        assertEquals(listOf(ghost), DeadUsbEntryPolicy.liveOrAll(listOf(ghost), setOf("ghost")))
    }

    @Test fun `a clean list gives the first accessory entry`() =
        assertEquals(ghost, DeadUsbEntryPolicy.pickAccessory(listOf(idle, ghost, live), emptySet()))

    @Test fun `a retry stands down only for a live normal-mode device of the same identity`() {
        val dead = setOf("ghost")
        assertTrue(DeadUsbEntryPolicy.standsDown(listOf(ghost), listOf(ghost, idle), dead))
        assertFalse(DeadUsbEntryPolicy.standsDown(listOf(ghost), listOf(ghost, idle.copy(identity = "phone")), dead))
        assertFalse(DeadUsbEntryPolicy.standsDown(listOf(ghost), listOf(ghost), dead))
        assertFalse(DeadUsbEntryPolicy.standsDown(listOf(ghost, live), listOf(ghost, live, idle), dead))
    }

    @Test fun `a path stays dead until it is cleared`() {
        assertTrue(DeadUsbEntries.mark("ghost"))
        assertFalse(DeadUsbEntries.mark("ghost"))
        assertEquals(setOf("ghost"), DeadUsbEntries.snapshot())
        DeadUsbEntries.clear("ghost")
        assertTrue(DeadUsbEntries.snapshot().isEmpty())
    }
}
