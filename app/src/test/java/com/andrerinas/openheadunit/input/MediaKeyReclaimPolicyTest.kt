package com.andrerinas.openheadunit.input

import com.andrerinas.openheadunit.input.MediaKeyReclaimPolicy.APP_ID_READBACK_MS
import com.andrerinas.openheadunit.input.MediaKeyReclaimPolicy.FRONT_SETTLE_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaKeyReclaimPolicyTest {
    private fun reclaim(sdk: Int = 34, sink: Boolean = true, outputs: Int = 1, self: Boolean = false,
                        keepAlive: Boolean = false) =
        MediaKeyReclaimPolicy.shouldReclaim(sdk, sink, outputs, self, keepAlive)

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
        assertTrue(reclaim(sdk = 26))
        assertTrue(reclaim(sdk = 34))
    }

    @Test fun `never reclaims below API 26`() {
        assertFalse(reclaim(sdk = 25))
        assertFalse(reclaim(sdk = 19))
    }

    @Test fun `never reclaims with the sink off, even with an output`() {
        assertFalse(reclaim(sink = false, outputs = 1))
    }

    @Test fun `never reclaims without an output`() {
        assertFalse(reclaim(outputs = 0))
    }

    @Test fun `never reclaims in Self Mode`() {
        assertFalse(reclaim(self = true))
    }

    @Test fun `never reclaims with keep-alive`() {
        assertFalse(reclaim(keepAlive = true))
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
