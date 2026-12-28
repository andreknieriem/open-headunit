package com.andrerinas.openheadunit.decoder.audio

import org.junit.Assert.*
import org.junit.Test

class PlaybackFocusLeaseTest {
    private val owner = Any()
    private fun lease() = PlaybackFocusLease().apply { register(4, owner); register(5, owner) }
    private fun PlaybackFocusLease.activity(channel: Int, nowMs: Long) = activity(channel, owner, nowMs)

    @Test fun `replacement retires old demand and rejects delayed old activity`() {
        val lease = lease()
        lease.complete(lease.activity(5, 0)!!)
        val old = lease.snapshot().getValue(5)
        val nextOwner = Any()
        val release = lease.register(5, nextOwner)!!
        assertTrue(lease.acceptsRelease(release))
        assertNull(lease.activity(5, owner, 1))
        assertNull(lease.retire(5, owner))
        val next = lease.activity(5, nextOwner, 2)!!
        assertFalse(lease.acceptsRelease(release))
        assertFalse(lease.release(5, old))
        assertTrue(lease.complete(next))
        assertSame(nextOwner, lease.snapshot().getValue(5).owner)
    }

    @Test fun `retirement cannot remove another channel or a replacement's demand`() {
        val lease = lease()
        lease.complete(lease.activity(4, 0)!!)
        lease.activity(5, 1)
        assertNull(lease.retire(4, owner))
        assertTrue(lease.canRender(1))
        assertEquals(setOf(5), lease.snapshot().keys)
        val nextOwner = Any()
        lease.register(4, nextOwner)
        lease.activity(4, nextOwner, 2)
        assertNull(lease.retire(4, owner))
        assertEquals(setOf(4, 5), lease.snapshot().keys)
        assertTrue(lease.canRender(2))
    }
    @Test fun `sleep release cannot cancel a newer successfully acquired lease`() {
        val lease = lease()
        lease.complete(lease.activity(4, 0)!!)
        val release = lease.clear()
        assertTrue(lease.acceptsRelease(release))
        val next = lease.activity(4, 10)!!
        lease.complete(next)
        assertFalse(lease.acceptsRelease(release))
        assertTrue(lease.canRender(10))
    }
    @Test fun `late PCM invalidates a queued release and waits for focus after a quiet park`() {
        val lease = lease()
        val first = lease.activity(5, 0)!!
        assertFalse(lease.canRender(0))
        assertTrue(lease.complete(first))
        val old = lease.snapshot().getValue(5)
        lease.activity(5, 10)
        assertFalse(lease.release(5, old))
        assertTrue(lease.canRender(10))
        assertTrue(lease.release(5, lease.snapshot().getValue(5)))
        val late = lease.activity(5, 2000)!!
        assertFalse(lease.canRender(2000))
        assertTrue(lease.complete(late))
        assertTrue(lease.canRender(2001))
    }

    @Test fun `connection teardown invalidates both queued and in flight focus acquisitions`() {
        val lease = lease()
        val request = lease.activity(4, 0)!!
        lease.close()
        assertFalse(lease.accepts(request))
        assertFalse(lease.complete(request))
        assertNull(lease.activity(4, 100))
        assertFalse(lease.canRender(1000))
    }

    @Test fun `stalled main thread permits audio after a bounded wait and invalidates late acquire`() {
        val lease = lease()
        val request = lease.activity(5, 0)!!
        assertFalse(lease.canRender(499))
        assertTrue(lease.canRender(500))
        assertFalse(lease.accepts(request))
        assertFalse(lease.complete(request))
    }

    @Test fun `one channel cannot abandon focus held for another`() {
        val lease = lease()
        lease.complete(lease.activity(4, 0)!!)
        lease.activity(5, 1)
        assertFalse(lease.release(5, lease.snapshot().getValue(5)))
        assertTrue(lease.canRender(1))
        assertTrue(lease.release(4, lease.snapshot().getValue(4)))
    }

    @Test fun `forceAcquire requests focus again while ordinary packet activity stays quiet`() {
        val lease = lease()
        assertTrue(lease.complete(lease.activity(4, 0)!!))
        assertNull(lease.activity(4, owner, 10, forceAcquire = false))
        val reacquire = lease.activity(5, owner, 20, forceAcquire = true)
        assertNotNull(reacquire)
        assertFalse(lease.canRender(20))
        assertTrue(lease.complete(reacquire!!))
        assertTrue(lease.canRender(21))
    }

    @Test fun `transient suspension blocks rendering and mid-call focus grabs then holds across resume grace`() {
        val lease = lease()
        assertTrue(lease.complete(lease.activity(4, 0)!!))
        assertTrue(lease.canRender(10))

        // Incoming phone call (AUDIOFOCUS_LOSS_TRANSIENT).
        assertTrue(lease.suspendTransient())
        assertTrue(lease.isTransientlySuspended())
        assertTrue(lease.isHeldForTransientResume(100))
        assertFalse(lease.canRender(100))

        // In-flight packets or recovery retries during the call must NOT trigger new focus requests.
        assertNull(lease.activity(4, owner, 200, forceAcquire = false))
        assertNull(lease.activity(4, owner, 300, forceAcquire = true))
        assertFalse(lease.canRender(300))

        // Call hangs up (AUDIOFOCUS_GAIN): rendering resumes and focus is held across the 4s grace window.
        assertTrue(lease.resumeTransient(nowMs = 1_000L, holdMs = 4_000L))
        assertFalse(lease.isTransientlySuspended())
        assertTrue(lease.canRender(1_000L))
        assertTrue(lease.isHeldForTransientResume(4_999L))
        assertFalse(lease.isHeldForTransientResume(5_000L))

        // New media start clears the grace hold early and keeps rendering enabled,
        // while a non-media prompt does NOT clear the grace hold.
        assertTrue(lease.suspendTransient(nowMs = 5_500L))
        assertTrue(lease.resumeTransient(nowMs = 6_000L, holdMs = 4_000L))
        assertNull(lease.activity(5, owner, 6_200L, forceAcquire = false, isMediaChannel = false))
        assertTrue(lease.isHeldForTransientResume(6_200L))
        assertNull(lease.activity(4, owner, 6_500L, forceAcquire = false, isMediaChannel = true))
        assertFalse(lease.isHeldForTransientResume(6_500L))
        assertTrue(lease.canRender(6_500L))
    }

    @Test fun `suspended recovery probe ends suspension only when granted and tracks retry timeout`() {
        val lease = lease()
        assertTrue(lease.complete(lease.activity(4, 0)!!))
        assertTrue(lease.suspendTransient(nowMs = 1_000L))

        // Non-media channels still render during suspension; media is blocked.
        assertFalse(lease.canRender(1_000L, isMediaChannel = true))
        assertTrue(lease.canRender(1_000L, isMediaChannel = false))

        // Retry probe timer fires only once TRANSIENT_SUSPEND_RETRY_MS elapses.
        assertFalse(lease.shouldProbeSuspended(1_000L + PlaybackFocusPolicy.TRANSIENT_SUSPEND_RETRY_MS - 1))
        assertTrue(lease.shouldProbeSuspended(1_000L + PlaybackFocusPolicy.TRANSIENT_SUSPEND_RETRY_MS))

        // Denied recovery probe keeps suspension active and resets the retry timer.
        val deniedProbe = lease.activity(
            4, owner, 16_000L, forceAcquire = true, isMediaChannel = true, recoverSuspended = true
        )
        assertNotNull(deniedProbe)
        assertFalse(lease.shouldProbeSuspended(16_000L))
        assertTrue(lease.complete(deniedProbe!!, granted = false))
        assertTrue(lease.isTransientlySuspended())
        assertFalse(lease.canRender(16_001L, isMediaChannel = true))
        assertFalse(lease.shouldProbeSuspended(16_000L + PlaybackFocusPolicy.TRANSIENT_SUSPEND_RETRY_MS - 1))
        assertTrue(lease.shouldProbeSuspended(16_000L + PlaybackFocusPolicy.TRANSIENT_SUSPEND_RETRY_MS))

        // Granted recovery probe clears suspension and re-enables media rendering.
        val grantedProbe = lease.activity(
            4, owner, 31_000L, forceAcquire = true, isMediaChannel = true, recoverSuspended = true
        )
        assertNotNull(grantedProbe)
        assertTrue(lease.complete(grantedProbe!!, granted = true))
        assertFalse(lease.isTransientlySuspended())
        assertTrue(lease.canRender(31_001L, isMediaChannel = true))
    }
}
