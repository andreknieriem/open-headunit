package com.andrerinas.openheadunit.connection.carplaynative.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenFrameTimeTest {

    @Test
    fun `an NTP time converts to microseconds`() {
        val ntp = (5L shl 32) or 0x8000_0000L
        assertEquals(5_500_000L, ScreenPacketReader.ntpMicros(ntp))
    }

    @Test
    fun `a zero time means the sender gave none`() {
        assertNull(ScreenPacketReader.ntpMicros(0L))
    }

    @Test
    fun `a 30 fps step is 33333 microseconds`() {
        val step = (0x1_0000_0000L / 30)
        val a = ScreenPacketReader.ntpMicros(100L shl 32)!!
        val b = ScreenPacketReader.ntpMicros((100L shl 32) + step)!!
        assertEquals(33_333L, b - a)
    }
}
