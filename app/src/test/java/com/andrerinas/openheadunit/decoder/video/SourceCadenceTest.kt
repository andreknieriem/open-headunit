package com.andrerinas.openheadunit.decoder.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceCadenceTest {

    private val ms = 1_000_000L
    private val frameUs = 33_333L

    @Test
    fun `an output whose input carried no sender time gets no deadline`() {
        val c = SourceCadence()
        assertEquals(0L, c.deadline(pts = 5, nowNs = 1_000 * ms))
        assertNull(c.takeStats())
    }

    @Test
    fun `frames decoded in a burst are released at the sender's spacing`() {
        val c = SourceCadence(marginNs = 20 * ms)
        c.register(1, 0); c.register(2, frameUs); c.register(3, 2 * frameUs)
        val now = 1_000 * ms
        assertEquals(now + 20 * ms, c.deadline(1, now))
        assertEquals(now + 20 * ms + frameUs * 1000, c.deadline(2, now + 1 * ms))
        assertEquals(now + 20 * ms + 2 * frameUs * 1000, c.deadline(3, now + 2 * ms))
    }

    @Test
    fun `a late frame goes out at once and the frames after it keep their slots`() {
        val c = SourceCadence(marginNs = 20 * ms)
        for (k in 1..3) c.register(k.toLong(), (k - 1) * frameUs)
        val now = 1_000 * ms
        c.deadline(1, now)
        val late = now + 100 * ms
        assertEquals(late, c.deadline(2, late))
        assertEquals(now + 20 * ms + 2 * frameUs * 1000, c.deadline(3, now + 50 * ms))
        val stats = c.takeStats()!!
        assertEquals(3, stats.frames)
        assertEquals(1, stats.late)
    }

    @Test
    fun `a window with a late frame moves the mapping forward by the lateness`() {
        val c = SourceCadence(marginNs = 20 * ms, window = 3)
        val start = 1_000 * ms
        fun slot(k: Int) = start + 20 * ms + (k - 1) * frameUs * 1000
        for (k in 1..4) c.register(k.toLong(), (k - 1) * frameUs)
        c.deadline(1, slot(1) - 20 * ms)
        c.deadline(2, slot(2) + 30 * ms)
        c.deadline(3, slot(3) - 20 * ms)
        assertEquals(slot(4) + 30 * ms, c.deadline(4, slot(4) - 20 * ms))
    }

    @Test
    fun `a window with spare slack moves the mapping back by half of it`() {
        val c = SourceCadence(marginNs = 20 * ms, window = 3)
        val start = 1_000 * ms
        fun slot(k: Int) = start + 20 * ms + (k - 1) * frameUs * 1000
        for (k in 1..7) c.register(k.toLong(), (k - 1) * frameUs)
        c.deadline(1, slot(1) - 20 * ms)
        // From here each frame decodes 60 ms before its slot, 40 ms more than the margin asks for.
        for (k in 2..6) c.deadline(k.toLong(), slot(k) - 60 * ms)
        assertEquals(slot(7) - 20 * ms, c.deadline(7, slot(7) - 60 * ms))
    }

    @Test
    fun `a jump in the sender's clock starts a new mapping`() {
        val c = SourceCadence(marginNs = 20 * ms)
        c.register(1, 0); c.register(2, 10_000_000)
        val now = 1_000 * ms
        c.deadline(1, now)
        assertEquals(now + 21 * ms, c.deadline(2, now + 1 * ms))
    }
}
