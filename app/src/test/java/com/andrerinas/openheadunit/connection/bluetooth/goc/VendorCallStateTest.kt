package com.andrerinas.openheadunit.connection.bluetooth.goc

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorCallStateTest {

    private val s = VendorCallState()

    @Test fun `a ring or a dial is a call, from time zero on`() {
        assertFalse(s.isUp(0))
        for (action in listOf(VendorCallState.ACTION_INCOMING, VendorCallState.ACTION_OUTGOING)) {
            s.onAction(action, 0)
            assertTrue(action, s.isUp(0))
            s.onAction(VendorCallState.ACTION_END, 1)
            assertFalse(action, s.isUp(1))
        }
    }

    @Test fun `an answer marks the call again, so its limit starts there`() {
        s.onAction(VendorCallState.ACTION_INCOMING, 1_000)
        s.onAction(VendorCallState.ACTION_ONLINE, 31_000)
        assertTrue(s.isUp(31_000 + VendorCallState.MAX_MS - 1))
    }

    @Test fun `each end event clears the call`() {
        for (end in listOf(VendorCallState.ACTION_END, VendorCallState.ACTION_HFP_ESTABLISHED,
                VendorCallState.ACTION_HFP_RELEASE)) {
            s.onAction(VendorCallState.ACTION_INCOMING, 1_000)
            assertTrue(end, s.isUp(2_000))
            s.onAction(end, 2_000)
            assertFalse(end, s.isUp(2_000))
        }
    }

    @Test fun `a lost end event expires after two minutes, and a new ring counts again`() {
        s.onAction(VendorCallState.ACTION_INCOMING, 1_000)
        assertTrue(s.isUp(120_999))
        assertFalse(s.isUp(121_000))
        s.onAction(VendorCallState.ACTION_INCOMING, 200_000)
        assertTrue(s.isUp(200_000))
    }

    @Test fun `an unknown action changes nothing`() {
        for (action in listOf(null, "com.bt.ACTION_BT_CONNECTION_CHANGE")) {
            s.onAction(action, 1_000)
            assertFalse(s.isUp(1_000))
        }
        s.onAction(VendorCallState.ACTION_INCOMING, 1_000)
        s.onAction("com.bt.ACTION_BT_CONNECTION_CHANGE", 2_000)
        assertTrue(s.isUp(2_000))
    }
}
