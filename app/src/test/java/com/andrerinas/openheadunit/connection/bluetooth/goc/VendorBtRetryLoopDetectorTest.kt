package com.andrerinas.openheadunit.connection.bluetooth.goc

import com.andrerinas.openheadunit.connection.bluetooth.goc.VendorBtRetryLoopDetector.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class VendorBtRetryLoopDetectorTest {

    private val d = VendorBtRetryLoopDetector()
    private fun s(seconds: Double) = (seconds * 1000).toLong()

    @Test
    fun `the 1 Dec loop raises on its fourth bare release`() {
        // Release gaps measured on the T3 unit: 24 s and 72 s, then 96 s.
        assertEquals(Verdict.NONE, d.onRelease(s(0.0)))
        assertEquals(Verdict.NONE, d.onRelease(s(24.0)))
        assertEquals(Verdict.NONE, d.onRelease(s(96.0)))
        assertEquals(Verdict.RAISE, d.onRelease(s(192.0)))
    }

    @Test
    fun `the 7 Nov pages that ended in a connection raise nothing`() {
        // 13:16:32, 13:18:08, 13:19:44, then the moto connected at 13:20:44.
        assertEquals(Verdict.NONE, d.onRelease(s(0.0)))
        assertEquals(Verdict.NONE, d.onRelease(s(96.0)))
        assertEquals(Verdict.NONE, d.onRelease(s(192.0)))
        assertEquals(Verdict.CLEAR, d.onConnectionChange(1, s(252.0)))
        assertEquals(Verdict.NONE, d.onRelease(s(300.0)))
    }

    @Test
    fun `releases that come with a disconnect are not counted, in either order`() {
        for (i in 0 until 3) {
            val t = s(i * 60.0)
            d.onConnectionChange(0, t)
            assertEquals(Verdict.NONE, d.onRelease(t + 500))
        }
        for (i in 3 until 6) {
            val t = s(i * 60.0)
            assertEquals(Verdict.NONE, d.onRelease(t))
            d.onConnectionChange(0, t + 500)
        }
        assertEquals(Verdict.NONE, d.onRelease(s(400.0)))
    }

    @Test
    fun `releases spread past the window do not add up`() {
        for (i in 0 until 6) assertEquals(Verdict.NONE, d.onRelease(s(i * 250.0)))
    }

    @Test
    fun `a connection clears and a disconnect does not`() {
        assertEquals(Verdict.CLEAR, d.onConnectionChange(1, 0L))
        assertEquals(Verdict.NONE, d.onConnectionChange(0, 0L))
    }
}
