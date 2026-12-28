package com.andrerinas.openheadunit.connection.wifi.direct

import com.andrerinas.openheadunit.connection.wifi.direct.LockedCreateRetryPolicy.Action
import com.andrerinas.openheadunit.connection.wifi.direct.LockedCreateRetryPolicy.afterFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedCreateRetryPolicyTest {

    @Test
    fun `a create that fails behind the lock screen is asked again at the unlock`() {
        assertEquals(Action.RETRY_ON_UNLOCK, afterFailure(locked = true, unlockedAtMs = 0L, nowMs = 50_000L))
        // Locked again right after an unlock: still waits for the next one.
        assertEquals(Action.RETRY_ON_UNLOCK, afterFailure(locked = true, unlockedAtMs = 49_000L, nowMs = 50_000L))
    }

    @Test
    fun `a failure that lands just after the unlock is asked again without waiting for another`() {
        assertEquals(Action.RETRY_SOON, afterFailure(locked = false, unlockedAtMs = 50_000L, nowMs = 50_005L))
        assertEquals(Action.RETRY_SOON, afterFailure(locked = null, unlockedAtMs = 50_000L, nowMs = 51_000L))
    }

    @Test
    fun `an unlocked unit that refuses is left alone`() {
        assertEquals(Action.NONE, afterFailure(locked = false, unlockedAtMs = 0L, nowMs = 1_000L))
        assertEquals(Action.NONE, afterFailure(locked = null, unlockedAtMs = 0L, nowMs = 1_000L))
        assertEquals(
            Action.NONE,
            afterFailure(false, unlockedAtMs = 50_000L, nowMs = 50_000L + LockedCreateRetryPolicy.UNLOCK_SETTLE_MS)
        )
    }

    @Test
    fun `the retries after one unlock end by themselves`() {
        val unlockedAt = 50_000L
        var now = unlockedAt
        var retries = 0
        while (afterFailure(false, unlockedAt, now) == Action.RETRY_SOON) {
            retries++
            now += LockedCreateRetryPolicy.RETRY_DELAY_MS
        }
        assertTrue("$retries", retries in 1..3)
    }

    @Test
    fun `a retry is never dropped as a duplicate of the create that failed`() {
        assertTrue(LockedCreateRetryPolicy.RETRY_DELAY_MS >= NativeBringUpReentryPolicy.DUPLICATE_WINDOW_MS)
    }
}
