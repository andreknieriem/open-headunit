package com.andrerinas.openheadunit.input

import com.andrerinas.openheadunit.input.MediaKeyReclaimPolicy.APP_ID_READBACK_MS
import com.andrerinas.openheadunit.input.MediaKeyReclaimPolicy.FRONT_SETTLE_MS
import com.andrerinas.openheadunit.input.MediaKeyReclaimPolicy.Skip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaKeyReclaimPolicyTest {
    private fun reclaim(sdk: Int = 34, sink: Boolean = true, outputs: Int = 1, self: Boolean = false) =
        MediaKeyReclaimPolicy.skipReason(sdk, sink, outputs, self)

    @Test fun `waits the full settle time right after the return`() {
        assertEquals(1000L, MediaKeyReclaimPolicy.remainingMs(5000, 5000, FRONT_SETTLE_MS))
    }

    @Test fun `waits only the remainder when the runnable runs early`() {
        assertEquals(1L, MediaKeyReclaimPolicy.remainingMs(5000, 5999, FRONT_SETTLE_MS))
    }

    @Test fun `does not wait once the projection has been in front for a second`() {
        assertEquals(0L, MediaKeyReclaimPolicy.remainingMs(5000, 6000, FRONT_SETTLE_MS))
        assertEquals(0L, MediaKeyReclaimPolicy.remainingMs(5000, 60000, FRONT_SETTLE_MS))
    }

    @Test fun `a clock before the start waits the full time`() {
        assertEquals(1000L, MediaKeyReclaimPolicy.remainingMs(5000, 4000, FRONT_SETTLE_MS))
    }

    @Test fun `the app id readback waits its own time`() {
        assertEquals(500L, MediaKeyReclaimPolicy.remainingMs(5000, 5500, APP_ID_READBACK_MS))
    }

    @Test fun `reclaims on API 26 and later with the sink on, an output and no Self Mode`() {
        assertNull(reclaim(sdk = 26))
        assertNull(reclaim(sdk = 34))
    }

    @Test fun `never reclaims below API 26`() {
        assertEquals(Skip.BELOW_API_26, reclaim(sdk = 25))
        assertEquals(Skip.BELOW_API_26, reclaim(sdk = 19))
    }

    @Test fun `never reclaims with the sink off, even with an output`() {
        assertEquals(Skip.SINK_OFF, reclaim(sink = false, outputs = 1))
    }

    @Test fun `never reclaims without an output`() {
        assertEquals(Skip.NO_OUTPUT, reclaim(outputs = 0))
    }

    @Test fun `never reclaims in Self Mode`() {
        assertEquals(Skip.SELF_MODE, reclaim(self = true))
    }

    @Test fun `names the first reason when several hold`() {
        assertEquals(Skip.BELOW_API_26, reclaim(sdk = 25, sink = false))
        assertEquals(Skip.SINK_OFF, reclaim(sink = false, outputs = 0, self = true))
    }

    @Test fun `every skip label is one distinct token`() {
        val labels = Skip.values().map { it.label }
        assertEquals(labels.size, labels.toSet().size)
        labels.forEach { assertFalse(it.contains(' ')) }
    }

    @Test fun `opens an output only for a readable app id that is not ours`() {
        assertFalse(MediaKeyReclaimPolicy.mayOpenOutput(null))
        assertFalse(MediaKeyReclaimPolicy.mayOpenOutput(""))
        assertFalse(MediaKeyReclaimPolicy.mayOpenOutput("10"))
        assertTrue(MediaKeyReclaimPolicy.mayOpenOutput("0"))
        assertTrue(MediaKeyReclaimPolicy.mayOpenOutput("8"))
    }

    @Test fun `opens an output at id 10 only at the call end`() {
        assertTrue(MediaKeyReclaimPolicy.mayOpenOutput("10", callEnd = true))
        assertFalse(MediaKeyReclaimPolicy.mayOpenOutput("10"))
        assertFalse(MediaKeyReclaimPolicy.mayOpenOutput("", callEnd = true))
        assertFalse(MediaKeyReclaimPolicy.mayOpenOutput(null, callEnd = true))
    }

    @Test fun `allows an app id request only past the sink and Self Mode checks`() {
        assertTrue(MediaKeyReclaimPolicy.mayRequestAppId(null))
        assertTrue(MediaKeyReclaimPolicy.mayRequestAppId(Skip.NO_OUTPUT))
        assertFalse(MediaKeyReclaimPolicy.mayRequestAppId(Skip.NO_TRANSPORT))
        assertFalse(MediaKeyReclaimPolicy.mayRequestAppId(Skip.NOT_IN_FRONT))
        assertFalse(MediaKeyReclaimPolicy.mayRequestAppId(Skip.BELOW_API_26))
        assertFalse(MediaKeyReclaimPolicy.mayRequestAppId(Skip.SINK_OFF))
        assertFalse(MediaKeyReclaimPolicy.mayRequestAppId(Skip.SELF_MODE))
    }

    @Test fun `leaves a player picked after the keys were ours in this visit`() {
        for (id in listOf("1", "3", "8")) {
            assertTrue(id, MediaKeyReclaimPolicy.leavesDriverSource(keysMet = true, rawAppId = id))
            assertFalse(id, MediaKeyReclaimPolicy.leavesDriverSource(keysMet = false, rawAppId = id))
        }
        for (id in listOf("0", "2", "10", "", null)) {
            assertFalse("$id", MediaKeyReclaimPolicy.leavesDriverSource(keysMet = true, rawAppId = id))
        }
        assertFalse(MediaKeyReclaimPolicy.mayRequestAppId(Skip.DRIVER_SOURCE))
    }

    @Test fun `labels a missing app id as unreadable`() {
        assertEquals("unreadable", MediaKeyReclaimPolicy.appIdLabel(null))
        assertEquals("unreadable", MediaKeyReclaimPolicy.appIdLabel(""))
    }

    @Test fun `keeps a readable app id as it is`() {
        assertEquals("8", MediaKeyReclaimPolicy.appIdLabel("8"))
        assertEquals("10", MediaKeyReclaimPolicy.appIdLabel("10"))
    }
}
